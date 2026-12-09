use crate::budget::Budget;
use crate::canon;
use crate::decode::SliceSource;
use crate::json;
use crate::meter::{Meter, Metered, Over};
use crate::response::Text;
use crate::store::{ARR, LIT, OBJ, Store};
use crate::text;
use crate::view::{OTHER_PLAYER_TABLES, Selection};
use crate::write::{self, Count, Sink, Writer, emit, entries, tag};
use crate::{DEFAULT_READ_SIZE, MAX_OUTPUT};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};

pub const STATE_CAP: usize = 64 * 1024 * 1024;
pub const READ_LIMIT: u64 = 2 * STATE_CAP as u64;
pub const READ_MEMORY: usize = 2 * STATE_CAP;
pub const STATE_FILE: &str = "account-state.json";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AccountState {
    tables: Vec<(Text, Text)>,
    login_response: Text,
    server_time: Option<Text>,
    snapshot_time: i64,
    last_update_time: i64,
}

impl AccountState {
    pub fn new(
        tables: Vec<(Text, Text)>,
        login_response: Text,
        server_time: Option<Text>,
        snapshot_time: i64,
        last_update_time: i64,
    ) -> AccountState {
        AccountState {
            tables,
            login_response,
            server_time,
            snapshot_time,
            last_update_time,
        }
    }

    pub fn tables(&self) -> &[(Text, Text)] {
        &self.tables
    }

    pub fn table(&self, name: &[u8]) -> Option<&Text> {
        self.tables
            .iter()
            .find(|(n, _)| n.as_slice() == name)
            .map(|(_, t)| t)
    }

    pub fn login_response(&self) -> &Text {
        &self.login_response
    }

    pub fn server_time(&self) -> Option<&Text> {
        self.server_time.as_ref()
    }

    pub fn snapshot_time(&self) -> i64 {
        self.snapshot_time
    }

    pub fn last_update_time(&self) -> i64 {
        self.last_update_time
    }

    pub fn table_bytes(&self) -> usize {
        self.tables
            .iter()
            .map(|(_, t)| t.len())
            .fold(0usize, usize::saturating_add)
    }

    pub fn with_tables(&self, tables: Vec<(Text, Text)>, last_update_time: i64) -> AccountState {
        AccountState {
            tables,
            login_response: self.login_response.clone(),
            server_time: self.server_time.clone(),
            snapshot_time: self.snapshot_time,
            last_update_time,
        }
    }

    pub fn to_bytes(&self) -> Result<Vec<u8>, crate::Refusal> {
        emit(&Budget::new(usize::MAX), &StateJson(self))
    }

    pub fn write_to<W: Write>(&self, out: &mut W) -> io::Result<()> {
        let mut sink = IoSink { out, error: None };
        StateJson(self).write(&mut sink);
        match sink.error {
            Some(error) => Err(error),
            None => Ok(()),
        }
    }
}

struct IoSink<'w, W: Write> {
    out: &'w mut W,
    error: Option<io::Error>,
}

impl<W: Write> Sink for IoSink<'_, W> {
    fn put(&mut self, bytes: &[u8]) {
        if self.error.is_none()
            && let Err(error) = self.out.write_all(bytes)
        {
            self.error = Some(error);
        }
    }
}

struct StateJson<'s>(&'s AccountState);

impl Writer for StateJson<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        let state = self.0;
        sink.put(b"{\"tables\":{");
        for (i, (name, rows)) in state.tables.iter().enumerate() {
            if i > 0 {
                sink.put(b",");
            }
            sink.put(b"\"");
            sink.put(name);
            sink.put(b"\":");
            sink.put(rows);
        }
        sink.put(b"},\"loginResponse\":");
        sink.put(&state.login_response);
        if let Some(time) = &state.server_time {
            sink.put(b",\"serverTime\":");
            sink.put(time);
        }
        sink.put(b",\"snapshotTime\":");
        sink.put(state.snapshot_time.to_string().as_bytes());
        sink.put(b",\"lastUpdateTime\":");
        sink.put(state.last_update_time.to_string().as_bytes());
        sink.put(b"}");
    }
}

pub fn temp_path(target: &Path) -> PathBuf {
    let mut name = target.file_name().unwrap_or_default().to_os_string();
    name.push(".tmp");
    target.with_file_name(name)
}

pub fn write_state_file(target: &Path, state: &AccountState) -> io::Result<()> {
    if let Some(parent) = target.parent()
        && !parent.is_dir()
    {
        std::fs::create_dir_all(parent)?;
    }
    let temp = temp_path(target);
    {
        let mut out = io::BufWriter::new(std::fs::File::create(&temp)?);
        state.write_to(&mut out)?;
        out.flush()?;
    }
    std::fs::rename(&temp, target)
}

#[derive(Debug, PartialEq, Eq)]
pub struct Loaded {
    pub state: AccountState,
    pub dropped_other_tables: bool,
}

#[derive(Debug, PartialEq, Eq)]
pub enum ReadState {
    Loaded(Loaded),
    Unreadable,
    TooLarge,
}

#[derive(Clone, Copy, Debug)]
pub struct ReadOptions {
    pub cap: usize,
    pub read_limit: u64,
    pub exact: bool,
    pub memory: usize,
}

impl Default for ReadOptions {
    fn default() -> ReadOptions {
        ReadOptions {
            cap: STATE_CAP,
            read_limit: READ_LIMIT,
            exact: false,
            memory: READ_MEMORY,
        }
    }
}

pub fn read_state_file(path: &Path) -> ReadState {
    read_state_file_with(path, ReadOptions::default())
}

pub fn read_state_file_with(path: &Path, options: ReadOptions) -> ReadState {
    let Ok(file) = std::fs::File::open(path) else {
        return ReadState::Unreadable;
    };
    let Ok(meta) = file.metadata() else {
        return ReadState::Unreadable;
    };
    if !meta.is_file() {
        return ReadState::Unreadable;
    }
    read_state_from(file, meta.len(), options)
}

fn read_state_from<R: Read>(source: R, len: u64, options: ReadOptions) -> ReadState {
    match file_bytes(source, len, options.read_limit) {
        Ok(bytes) => read_state_with(&bytes, options),
        Err(fault) => outcome(Err(fault)),
    }
}

#[derive(Debug, PartialEq, Eq)]
pub(crate) enum Fault {
    Unreadable,
    Over,
}

impl From<Over> for Fault {
    fn from(_: Over) -> Fault {
        Fault::Over
    }
}

pub(crate) fn file_bytes<R: Read>(source: R, len: u64, read_limit: u64) -> Result<Vec<u8>, Fault> {
    if len > read_limit {
        return Err(Fault::Over);
    }
    let wanted = usize::try_from(len).map_err(|_| Fault::Over)?;
    let mut bytes = Vec::new();
    bytes.try_reserve_exact(wanted).map_err(|_| Fault::Over)?;
    match source
        .take(read_limit.saturating_add(1))
        .read_to_end(&mut bytes)
    {
        Ok(_) => Ok(bytes),
        Err(error) if error.kind() == io::ErrorKind::OutOfMemory => Err(Fault::Over),
        Err(_) => Err(Fault::Unreadable),
    }
}

pub(crate) fn file_tape(bytes: &[u8], budget: &Budget) -> Result<Vec<u8>, Fault> {
    let source = Box::new(SliceSource::new(bytes));
    let mut reader =
        text::Text::new(source, DEFAULT_READ_SIZE, true, budget).map_err(|_| Fault::Over)?;
    let mut store = Store::new(budget);
    let read = json::read(&mut reader, &mut store, &Selection::whole());
    reader.release(budget);
    match read {
        Ok(()) => Ok(std::mem::take(&mut store.tape)),
        Err(json::Fail::OutOfMemory) => Err(Fault::Over),
        Err(_) => Err(Fault::Unreadable),
    }
}

fn outcome(read: Result<ReadState, Fault>) -> ReadState {
    match read {
        Ok(read) => read,
        Err(Fault::Unreadable) => ReadState::Unreadable,
        Err(Fault::Over) => ReadState::TooLarge,
    }
}

pub fn read_state(bytes: &[u8]) -> ReadState {
    read_state_with(bytes, ReadOptions::default())
}

pub fn read_state_with(bytes: &[u8], options: ReadOptions) -> ReadState {
    if bytes.len() as u64 > options.read_limit {
        return ReadState::TooLarge;
    }
    if !options.exact && fast_path_within(bytes, options.memory) {
        let mut meter = Meter::new(options.memory);
        return outcome(read_members(&mut meter, bytes, options.cap));
    }
    let budget = Budget::new(options.memory);
    let tape = match file_tape(bytes, &budget) {
        Ok(tape) => tape,
        Err(fault) => return outcome(Err(fault)),
    };
    let mut meter = Meter::new(options.memory);
    outcome(read_tape(&mut meter, &tape, options.cap))
}

#[inline(never)]
fn copy(m: &mut Meter, bytes: &[u8]) -> Metered<Text> {
    let out = m.bytes(bytes)?;
    m.arc(out)
}

fn read_members(m: &mut Meter, bytes: &[u8], cap: usize) -> Result<ReadState, Fault> {
    let mut tables: Option<Vec<(Text, Text)>> = None;
    let mut dropped = false;
    let mut login: Option<Text> = None;
    let mut server_time: Option<Text> = None;
    let mut snapshot: Option<i64> = None;
    let mut updated: Option<i64> = None;
    for member in canon::members(bytes).map_err(|_| Fault::Unreadable)? {
        let (key, value) = member.map_err(|_| Fault::Unreadable)?;
        match key {
            b"tables" => {
                if canon::kind(value) != canon::Kind::Object {
                    return Err(Fault::Unreadable);
                }
                let mut list = Vec::new();
                let mut held = 0usize;
                for table in canon::members(value).map_err(|_| Fault::Unreadable)? {
                    let (name, rows) = table.map_err(|_| Fault::Unreadable)?;
                    if canon::kind(rows) != canon::Kind::Array {
                        return Err(Fault::Unreadable);
                    }
                    if OTHER_PLAYER_TABLES.contains(&name) {
                        dropped = true;
                        continue;
                    }
                    held = held.saturating_add(rows.len());
                    if held > cap {
                        return Ok(ReadState::TooLarge);
                    }
                    let name = copy(m, name)?;
                    let rows = copy(m, rows)?;
                    m.push(&mut list, (name, rows))?;
                }
                tables = Some(list);
            }
            b"loginResponse" => login = Some(copy(m, value)?),
            b"serverTime" => {
                server_time = if value == b"null" {
                    None
                } else {
                    Some(copy(m, value)?)
                };
            }
            b"snapshotTime" => {
                snapshot = Some(canon::element_long(value).ok_or(Fault::Unreadable)?);
            }
            b"lastUpdateTime" => {
                updated = Some(canon::element_long(value).ok_or(Fault::Unreadable)?);
            }
            _ => return Err(Fault::Unreadable),
        }
    }
    match (tables, login, snapshot, updated) {
        (Some(tables), Some(login), Some(snapshot), Some(updated)) => {
            Ok(ReadState::Loaded(Loaded {
                state: AccountState::new(tables, login, server_time, snapshot, updated),
                dropped_other_tables: dropped,
            }))
        }
        _ => Err(Fault::Unreadable),
    }
}

fn metered<W: Writer>(m: &mut Meter, writer: &W) -> Result<Vec<u8>, Fault> {
    let mut count = Count(0);
    writer.write(&mut count);
    if count.0 > MAX_OUTPUT as u64 {
        return Err(Fault::Unreadable);
    }
    let size = usize::try_from(count.0).map_err(|_| Fault::Unreadable)?;
    let mut out = m.exact(size)?;
    writer.write(&mut out);
    if out.len() != size {
        return Err(Fault::Unreadable);
    }
    Ok(out)
}

struct ValueAt<'t> {
    tape: &'t [u8],
    at: usize,
}

impl Writer for ValueAt<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        write::value(self.tape, self.at, sink);
    }
}

struct Name<'t>(&'t [u8]);

impl Writer for Name<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        write::text(self.0, sink);
    }
}

fn read_tape(m: &mut Meter, tape: &[u8], cap: usize) -> Result<ReadState, Fault> {
    if tag(tape, 0) != OBJ {
        return Err(Fault::Unreadable);
    }
    let mut tables: Option<Vec<(Text, Text)>> = None;
    let mut dropped = false;
    let mut login: Option<Text> = None;
    let mut server_time: Option<Text> = None;
    let mut snapshot: Option<i64> = None;
    let mut updated: Option<i64> = None;
    for entry in entries(tape, 0) {
        let value = ValueAt {
            tape,
            at: entry.value,
        };
        match entry.key {
            b"tables" => {
                if tag(tape, entry.value) != OBJ {
                    return Err(Fault::Unreadable);
                }
                let mut list = Vec::new();
                let mut held = 0usize;
                for table in entries(tape, entry.value) {
                    if tag(tape, table.value) != ARR {
                        return Err(Fault::Unreadable);
                    }
                    if OTHER_PLAYER_TABLES.contains(&table.key) {
                        dropped = true;
                        continue;
                    }
                    let name = metered(m, &Name(table.key))?;
                    let rows = metered(
                        m,
                        &ValueAt {
                            tape,
                            at: table.value,
                        },
                    )?;
                    held = held.saturating_add(rows.len());
                    if held > cap {
                        return Ok(ReadState::TooLarge);
                    }
                    let name = m.arc(name)?;
                    let rows = m.arc(rows)?;
                    m.push(&mut list, (name, rows))?;
                }
                tables = Some(list);
            }
            b"loginResponse" => {
                let text = metered(m, &value)?;
                login = Some(m.arc(text)?);
            }
            b"serverTime" => {
                let null = tag(tape, entry.value) == LIT && literal(tape, entry.value) == b"null";
                server_time = if null {
                    None
                } else {
                    let text = metered(m, &value)?;
                    Some(m.arc(text)?)
                };
            }
            b"snapshotTime" | b"lastUpdateTime" => {
                let text = metered(m, &value)?;
                let number = canon::element_long(&text).ok_or(Fault::Unreadable)?;
                if entry.key == b"snapshotTime" {
                    snapshot = Some(number);
                } else {
                    updated = Some(number);
                }
            }
            _ => return Err(Fault::Unreadable),
        }
    }
    match (tables, login, snapshot, updated) {
        (Some(tables), Some(login), Some(snapshot), Some(updated)) => {
            Ok(ReadState::Loaded(Loaded {
                state: AccountState::new(tables, login, server_time, snapshot, updated),
                dropped_other_tables: dropped,
            }))
        }
        _ => Err(Fault::Unreadable),
    }
}

fn literal(tape: &[u8], at: usize) -> &[u8] {
    let stop = crate::store::key_end(tape, at + 1);
    tape.get(at + 1..stop).unwrap_or_default()
}

pub fn takes_fast_path(bytes: &[u8]) -> bool {
    fast_path_within(bytes, READ_MEMORY)
}

fn fast_path_within(bytes: &[u8], memory: usize) -> bool {
    canon::kind(bytes) == canon::Kind::Object && canon::canonical(bytes, &Budget::new(memory))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::meter::{arc_heap, vec_heap};

    struct Spaces {
        read: usize,
        fail: Option<io::ErrorKind>,
    }

    impl Read for Spaces {
        fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
            if let Some(kind) = self.fail {
                return Err(kind.into());
            }
            let n = buf.len().min(4096);
            buf.iter_mut().take(n).for_each(|b| *b = b' ');
            self.read += n;
            Ok(n)
        }
    }

    fn spaces() -> Spaces {
        Spaces {
            read: 0,
            fail: None,
        }
    }

    fn text_heap(text: &Text) -> usize {
        arc_heap::<Vec<u8>>() + text.capacity()
    }

    fn held_heap(state: &AccountState) -> usize {
        vec_heap(&state.tables)
            + state
                .tables
                .iter()
                .map(|(name, rows)| text_heap(name) + text_heap(rows))
                .sum::<usize>()
            + text_heap(&state.login_response)
            + state.server_time.as_ref().map_or(0, text_heap)
    }

    const AMPLIFYING: usize = 1_400_000;

    fn tiny_tables(tables: usize, canonical: bool) -> Vec<u8> {
        let mut out = String::from(if canonical {
            r#"{"tables":{"#
        } else {
            r#"{ "tables":{"#
        });
        for i in 0..tables {
            if i > 0 {
                out.push(',');
            }
            out.push_str("\"t");
            out.push_str(&i.to_string());
            out.push_str("\":[]");
        }
        out.push_str(r#"},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":1}"#);
        out.into_bytes()
    }

    #[test]
    fn an_amplifying_state_file_is_refused_before_its_limit_on_the_exact_path() {
        let bytes = tiny_tables(AMPLIFYING, false);
        assert!(bytes.len() as u64 <= READ_LIMIT);
        assert!(!takes_fast_path(&bytes));
        let budget = Budget::new(READ_MEMORY);
        let tape = file_tape(&bytes, &budget).unwrap();
        assert!(budget.peak() <= READ_MEMORY);
        let mut full = Meter::new(usize::MAX);
        let Ok(ReadState::Loaded(loaded)) = read_tape(&mut full, &tape, STATE_CAP) else {
            panic!("the file did not read without a limit");
        };
        println!(
            "c2 read exact: file={} tape={} held={} metered={}",
            bytes.len(),
            budget.peak(),
            loaded.state.table_bytes(),
            full.used()
        );
        assert!(loaded.state.table_bytes() <= STATE_CAP);
        assert!(full.used() >= held_heap(&loaded.state));
        assert!(full.used() > READ_MEMORY, "used {}", full.used());
        drop(loaded);
        let mut limited = Meter::new(READ_MEMORY);
        assert_eq!(read_tape(&mut limited, &tape, STATE_CAP), Err(Fault::Over));
        assert!(limited.used() <= READ_MEMORY);
        assert_eq!(read_state(&bytes), ReadState::TooLarge);
    }

    #[test]
    fn an_amplifying_state_file_is_refused_before_its_limit_on_the_fast_path() {
        let bytes = tiny_tables(AMPLIFYING, true);
        assert!(bytes.len() as u64 <= READ_LIMIT);
        let check = Budget::new(READ_MEMORY);
        assert!(canon::canonical(&bytes, &check));
        assert!(takes_fast_path(&bytes));
        let mut full = Meter::new(usize::MAX);
        let Ok(ReadState::Loaded(loaded)) = read_members(&mut full, &bytes, STATE_CAP) else {
            panic!("the file did not read without a limit");
        };
        println!(
            "c2 read fast: file={} check={} held={} metered={}",
            bytes.len(),
            check.peak(),
            loaded.state.table_bytes(),
            full.used()
        );
        assert!(loaded.state.table_bytes() <= STATE_CAP);
        assert!(full.used() >= held_heap(&loaded.state));
        assert!(full.used() > READ_MEMORY, "used {}", full.used());
        drop(loaded);
        let mut limited = Meter::new(READ_MEMORY);
        assert_eq!(
            read_members(&mut limited, &bytes, STATE_CAP),
            Err(Fault::Over)
        );
        assert!(limited.used() <= READ_MEMORY);
        assert_eq!(read_state(&bytes), ReadState::TooLarge);
    }

    #[test]
    fn the_read_state_is_metered_while_it_is_built_on_both_paths() {
        let text = br#"{"tables":{"userGame":[{"userId":"7001","name":"A"}],"userItem":[{"itemId":1,"num":2},{"itemId":3,"num":4}],"userFollower":[{"a":1}]},"loginResponse":[{"nid":"login"}],"serverTime":5,"snapshotTime":1,"lastUpdateTime":2}"#;
        assert!(takes_fast_path(text));
        let mut fast = Meter::new(usize::MAX);
        let Ok(ReadState::Loaded(a)) = read_members(&mut fast, text, STATE_CAP) else {
            panic!("the fast path did not read");
        };
        assert!(fast.used() >= held_heap(&a.state), "used {}", fast.used());
        let tape = file_tape(text, &Budget::new(usize::MAX)).unwrap();
        let mut exact = Meter::new(usize::MAX);
        let Ok(ReadState::Loaded(b)) = read_tape(&mut exact, &tape, STATE_CAP) else {
            panic!("the exact path did not read");
        };
        assert!(exact.used() >= held_heap(&b.state), "used {}", exact.used());
        assert_eq!(a, b);
        assert!(a.dropped_other_tables);
        assert!(a.state.server_time().is_some());
    }

    #[test]
    fn a_decode_over_its_budget_is_too_large_and_stops_before_its_budget() {
        let mut text = br#"{ "tables":{"a":["#.to_vec();
        for i in 0..60_000 {
            if i > 0 {
                text.push(b',');
            }
            text.extend_from_slice(b"[]");
        }
        text.extend_from_slice(br#"]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#);
        let full = Budget::new(usize::MAX);
        assert!(file_tape(&text, &full).is_ok());
        let need = full.peak();
        let short = Budget::new(need - 1);
        assert_eq!(file_tape(&text, &short), Err(Fault::Over));
        assert!(short.peak() < need);
        let exact = ReadOptions {
            exact: true,
            ..ReadOptions::default()
        };
        assert!(matches!(
            read_state_with(&text, exact),
            ReadState::Loaded(_)
        ));
        let tight = ReadOptions {
            memory: need - 1,
            ..exact
        };
        assert_eq!(read_state_with(&text, tight), ReadState::TooLarge);
    }

    #[test]
    fn a_fast_path_check_over_its_budget_falls_back_to_the_exact_path() {
        let mut text = String::from(r#"{"tables":{"userItem":[{"#);
        for i in 0..10_000 {
            if i > 0 {
                text.push(',');
            }
            text.push_str("\"k");
            text.push_str(&i.to_string());
            text.push_str("\":0");
        }
        text.push_str(r#"}]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#);
        let text = text.into_bytes();
        let check = Budget::new(usize::MAX);
        assert!(canon::canonical(&text, &check));
        let need = check.peak();
        let decode = Budget::new(usize::MAX);
        let tape = file_tape(&text, &decode).unwrap();
        let mut result = Meter::new(usize::MAX);
        assert!(matches!(
            read_tape(&mut result, &tape, STATE_CAP),
            Ok(ReadState::Loaded(_))
        ));
        assert!(
            decode.peak() < need && result.used() < need,
            "check {need} decode {} result {}",
            decode.peak(),
            result.used()
        );
        assert!(takes_fast_path(&text));
        assert!(!fast_path_within(&text, need - 1));
        let short = ReadOptions {
            memory: need - 1,
            ..ReadOptions::default()
        };
        let read = read_state_with(&text, short);
        assert!(matches!(read, ReadState::Loaded(_)));
        assert_eq!(read, read_state(&text));
    }

    #[test]
    fn a_failed_allocation_in_a_read_is_too_large_and_not_unreadable() {
        assert_eq!(Fault::from(Over::OutOfMemory), Fault::Over);
        assert_eq!(Fault::from(Over::TooLarge), Fault::Over);
        assert_eq!(outcome(Err(Fault::Over)), ReadState::TooLarge);
        assert_eq!(outcome(Err(Fault::Unreadable)), ReadState::Unreadable);
        let mut source = spaces();
        assert_eq!(
            file_bytes(&mut source, isize::MAX as u64 + 1, u64::MAX),
            Err(Fault::Over)
        );
        assert_eq!(source.read, 0);
        let mut failing = Spaces {
            read: 0,
            fail: Some(io::ErrorKind::OutOfMemory),
        };
        assert_eq!(file_bytes(&mut failing, 10, 100), Err(Fault::Over));
        let mut broken = Spaces {
            read: 0,
            fail: Some(io::ErrorKind::Other),
        };
        assert_eq!(file_bytes(&mut broken, 10, 100), Err(Fault::Unreadable));
    }

    #[test]
    fn a_state_file_over_the_read_limit_is_refused_before_it_is_read() {
        let mut source = spaces();
        assert_eq!(
            read_state_from(&mut source, READ_LIMIT + 1, ReadOptions::default()),
            ReadState::TooLarge
        );
        assert_eq!(source.read, 0);
        let small = ReadOptions {
            read_limit: 64,
            ..ReadOptions::default()
        };
        let mut source = spaces();
        assert_eq!(read_state_from(&mut source, 65, small), ReadState::TooLarge);
        assert_eq!(source.read, 0);
        let text = br#"{"tables":{},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#;
        let fits = ReadOptions {
            read_limit: text.len() as u64,
            ..ReadOptions::default()
        };
        assert!(matches!(
            read_state_from(&text[..], text.len() as u64, fits),
            ReadState::Loaded(_)
        ));
    }
}
