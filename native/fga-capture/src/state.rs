use crate::budget::Budget;
use crate::canon;
use crate::decode::SliceSource;
use crate::json;
use crate::meter::{Meter, Metered, Over, arc_heap, pushed};
use crate::response::Text;
use crate::store::{ARR, LIT, OBJ, Store, TAPE_STEP, index_need};
use crate::text;
use crate::view::{OTHER_PLAYER_TABLES, Selection};
use crate::write::{self, Count, Sink, Writer, emit, occurrences, tag};
use crate::{DEFAULT_READ_SIZE, MAX_NESTING, MAX_OUTPUT};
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

    fn texts(&self) -> impl Iterator<Item = &Text> {
        self.tables
            .iter()
            .flat_map(|(name, rows)| [name, rows])
            .chain(std::iter::once(&self.login_response))
            .chain(self.server_time.iter())
    }

    pub(crate) fn read_back(&self, memory: usize) -> Option<StateBack> {
        let mut count = Count(0);
        StateJson(self).write(&mut count);
        let file = usize::try_from(count.0).ok()?;
        let tables = self.tables.len();
        let boxes = 2 * tables + 1 + usize::from(self.server_time.is_some());
        let fixed = pushed::<(Text, Text)>(tables)
            .saturating_add(arc_heap::<Vec<u8>>().saturating_mul(boxes))
            .saturating_add(digits(self.snapshot_time))
            .saturating_add(digits(self.last_update_time));
        let plain = self
            .texts()
            .map(|t| t.len())
            .fold(0usize, usize::saturating_add);
        let rough = StateBack {
            file,
            tape: file.saturating_mul(3),
            charge: fixed.saturating_add(plain.saturating_mul(3)),
            need: decode_need(file.saturating_mul(3), file.saturating_mul(4), MAX_NESTING),
        };
        if rough.charge <= memory && rough.need <= memory {
            return Some(rough);
        }
        let charge = self
            .texts()
            .map(|t| text_charge(t))
            .fold(fixed, usize::saturating_add);
        let mut tape = 5 + 5 + b"tables".len() + 5;
        let mut inner = 0usize;
        let mut depth = STATE_DEPTH;
        for (name, rows) in &self.tables {
            let rows = scan(rows)?;
            tape = tape
                .saturating_add(5)
                .saturating_add(name.len())
                .saturating_add(rows.tape);
            inner = inner.max(rows.index);
            depth = depth.max(STATE_DEPTH.saturating_add(rows.depth));
        }
        let outside = [
            (b"loginResponse".len(), Some(&self.login_response)),
            (b"serverTime".len(), self.server_time.as_ref()),
        ];
        for (key, text) in outside {
            let Some(text) = text else {
                continue;
            };
            let value = scan(text)?;
            tape = tape.saturating_add(5 + key).saturating_add(value.tape);
            inner = inner.max(value.index);
            depth = depth.max(1usize.saturating_add(value.depth));
        }
        for (key, number) in [
            (b"snapshotTime".len(), self.snapshot_time),
            (b"lastUpdateTime".len(), self.last_update_time),
        ] {
            tape = tape
                .saturating_add(5 + key + 2)
                .saturating_add(digits(number));
        }
        Some(StateBack {
            file,
            tape,
            charge,
            need: decode_need(tape, index_need(tables).saturating_add(inner), depth),
        })
    }

    pub(crate) fn fits_read(&self, options: ReadOptions) -> bool {
        if self.texts().any(|t| t.len() > MAX_OUTPUT) || self.table_bytes() > options.cap {
            return false;
        }
        let Some(back) = self.read_back(options.memory) else {
            return false;
        };
        back.file as u64 <= options.read_limit
            && back.charge <= options.memory
            && back.need <= options.memory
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

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct StateBack {
    pub(crate) file: usize,
    pub(crate) tape: usize,
    pub(crate) charge: usize,
    pub(crate) need: usize,
}

const STATE_DEPTH: usize = 2;

pub(crate) fn digits(number: i64) -> usize {
    let width = number
        .unsigned_abs()
        .checked_ilog10()
        .map_or(1, |log| log as usize + 1);
    width + usize::from(number < 0)
}

pub(crate) fn text_charge(text: &[u8]) -> usize {
    if std::str::from_utf8(text).is_ok() {
        text.len()
    } else {
        text.len().saturating_mul(3)
    }
}

pub(crate) struct Scan {
    pub(crate) tape: usize,
    pub(crate) index: usize,
    pub(crate) depth: usize,
}

fn blank(b: u8) -> bool {
    matches!(b, b' ' | b'\t' | b'\n' | b'\r')
}

pub(crate) fn scan(text: &[u8]) -> Option<Scan> {
    let mut open: Vec<(bool, usize, usize)> = Vec::new();
    let mut out = Scan {
        tape: 0,
        index: 0,
        depth: 0,
    };
    let mut at = 0usize;
    while let Some(&b) = text.get(at) {
        match b {
            b'{' | b'[' => {
                if open.len() >= MAX_NESTING {
                    return None;
                }
                if open.len() == open.capacity() {
                    open.try_reserve_exact(open.len().max(8)).ok()?;
                }
                open.push((b == b'{', 0, 0));
                out.depth = out.depth.max(open.len());
                out.tape = out.tape.saturating_add(5);
                at += 1;
            }
            b'}' | b']' => {
                let (object, keys, inner) = open.pop()?;
                let own = if object { index_need(keys) } else { 0 };
                let held = own.saturating_add(inner);
                match open.last_mut() {
                    Some(parent) => parent.2 = parent.2.max(held),
                    None => out.index = out.index.max(held),
                }
                at += 1;
            }
            b'"' => {
                let mut end = at + 1;
                loop {
                    match *text.get(end)? {
                        b'\\' => end += 2,
                        b'"' => break,
                        _ => end += 1,
                    }
                }
                let content = end - at - 1;
                at = end + 1;
                let mut next = at;
                while text.get(next).copied().is_some_and(blank) {
                    next += 1;
                }
                let tape = if text.get(next) == Some(&b':') {
                    if let Some(parent) = open.last_mut() {
                        parent.1 += 1;
                    }
                    content.saturating_add(5)
                } else {
                    content.saturating_add(2)
                };
                out.tape = out.tape.saturating_add(tape);
            }
            b',' | b':' => at += 1,
            b if blank(b) => at += 1,
            _ => {
                let start = at;
                while let Some(&c) = text.get(at) {
                    if matches!(c, b',' | b':' | b']' | b'}') || blank(c) {
                        break;
                    }
                    at += 1;
                }
                out.tape = out.tape.saturating_add(at - start + 2);
            }
        }
    }
    open.is_empty().then_some(out)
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

pub(crate) fn decode_need(tape: usize, index: usize, depth: usize) -> usize {
    tape.saturating_add((tape / 4).max(TAPE_STEP))
        .saturating_add(index)
        .saturating_add(DEFAULT_READ_SIZE + 4)
        .saturating_add(json::frames_need(depth))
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
    for entry in occurrences(tape, 0) {
        let value = ValueAt {
            tape,
            at: entry.value,
        };
        match entry.key {
            b"tables" => {
                if tag(tape, entry.value) != OBJ {
                    return Err(Fault::Unreadable);
                }
                let mut list: Vec<(Text, Text)> = Vec::new();
                let mut held = 0usize;
                for table in occurrences(tape, entry.value) {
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
                    let earlier = list
                        .iter()
                        .position(|(n, _)| n.as_slice() == name.as_slice());
                    let replaced = earlier
                        .and_then(|at| list.get(at))
                        .map_or(0, |(_, rows)| rows.len());
                    held = held.saturating_sub(replaced).saturating_add(rows.len());
                    if held > cap {
                        return Ok(ReadState::TooLarge);
                    }
                    let rows = m.arc(rows)?;
                    match earlier.and_then(|at| list.get_mut(at)) {
                        Some(slot) => slot.1 = rows,
                        None => {
                            let name = m.arc(name)?;
                            m.push(&mut list, (name, rows))?;
                        }
                    }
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
    use crate::meter::vec_heap;
    use std::sync::Arc;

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

    #[derive(Clone, Copy, Debug)]
    enum Shape {
        Tiny,
        LongNames,
        EmptyRows,
        Numbers,
        RealRows,
        Wide,
        Deep,
        Login,
        Odd,
    }

    const SHAPES: [Shape; 9] = [
        Shape::Tiny,
        Shape::LongNames,
        Shape::EmptyRows,
        Shape::Numbers,
        Shape::RealRows,
        Shape::Wide,
        Shape::Deep,
        Shape::Login,
        Shape::Odd,
    ];

    const REAL_ROW: &str = r#"{"userId":"100000000","id":"12345678901","svtId":100100,"lv":90,"exp":12345678,"limitCount":4,"skillLv1":10,"skillLv2":10,"skillLv3":10,"hp":15000,"atk":12000,"isLock":1,"createdAt":1765000000,"updatedAt":1765000001,"name":"マシュ"}"#;

    fn text(t: String) -> Text {
        Arc::new(t.into_bytes())
    }

    fn joined(rows: usize, row: &str) -> String {
        let mut out = String::from("[");
        for i in 0..rows {
            if i > 0 {
                out.push(',');
            }
            out.push_str(row);
        }
        out.push(']');
        out
    }

    fn state_of(shape: Shape, n: usize) -> AccountState {
        let mut login = String::from(r#"[{"nid":"login","resCode":"00"}]"#);
        let tables: Vec<(Text, Text)> = match shape {
            Shape::Tiny => (0..n)
                .map(|i| (text(format!("t{i}")), text("[]".into())))
                .collect(),
            Shape::LongNames => (0..n)
                .map(|i| (text(format!("n{i}{}", "x".repeat(500))), text("[]".into())))
                .collect(),
            Shape::EmptyRows => vec![(text("userItem".into()), text(joined(n, "{}")))],
            Shape::Numbers => vec![(text("userItem".into()), text(joined(n, "0")))],
            Shape::RealRows => vec![(text("userSvt".into()), text(joined(n, REAL_ROW)))],
            Shape::Wide => {
                let mut row = String::from("{");
                for i in 0..n {
                    if i > 0 {
                        row.push(',');
                    }
                    row.push_str(&format!(r#""k{i}":0"#));
                }
                row.push('}');
                vec![(text("userGame".into()), text(joined(1, &row)))]
            }
            Shape::Deep => {
                let deep = format!("{}0{}", "[".repeat(40), "]".repeat(40));
                vec![(text("userDeck".into()), text(joined(n, &deep)))]
            }
            Shape::Odd => {
                let mut rows = b"[".to_vec();
                for i in 0..n {
                    if i > 0 {
                        rows.push(b',');
                    }
                    rows.extend_from_slice(b"\"a\xFEb\",{\"k\":\"\xED\xA0\x80\"}");
                }
                rows.push(b']');
                vec![(text("userItem".into()), Arc::new(rows))]
            }
            Shape::Login => {
                login = format!(
                    r#"[{{"nid":"login","resCode":"00","pad":"{}"}}]"#,
                    "p".repeat(n)
                );
                vec![(text("userGame".into()), text(r#"[{"userId":"1"}]"#.into()))]
            }
        };
        AccountState::new(
            tables,
            text(login),
            Some(text("1765000000".into())),
            -1_765_000_000,
            1_765_000_001,
        )
    }

    fn written(state: &AccountState) -> Vec<u8> {
        let mut out = Vec::new();
        state.write_to(&mut out).unwrap();
        out
    }

    fn read_both(bytes: &[u8], options: ReadOptions) -> (ReadState, ReadState) {
        (
            read_state_with(bytes, options),
            read_state_with(
                bytes,
                ReadOptions {
                    exact: true,
                    ..options
                },
            ),
        )
    }

    #[test]
    fn the_read_of_a_written_state_charges_no_more_than_it_counted() {
        for shape in SHAPES {
            for n in [0, 1, 16, 17, 100, 2_000] {
                let state = state_of(shape, n);
                let bytes = written(&state);
                let back = state.read_back(0).unwrap();
                let budget = Budget::new(usize::MAX);
                let tape = file_tape(&bytes, &budget).unwrap();
                let mut exact = Meter::new(usize::MAX);
                assert!(matches!(
                    read_tape(&mut exact, &tape, STATE_CAP),
                    Ok(ReadState::Loaded(_))
                ));
                let odd = matches!(shape, Shape::Odd) && n > 0;
                let mut fast = Meter::new(usize::MAX);
                assert_eq!(takes_fast_path(&bytes), !odd, "{shape:?} {n}");
                if !odd {
                    assert!(matches!(
                        read_members(&mut fast, &bytes, STATE_CAP),
                        Ok(ReadState::Loaded(_))
                    ));
                }
                assert_eq!(back.file, bytes.len(), "{shape:?} {n}");
                assert!(fast.used() <= exact.used(), "{shape:?} {n}");
                if odd {
                    assert!(back.tape >= tape.len(), "{shape:?} {n}");
                    assert!(back.charge >= exact.used(), "{shape:?} {n}");
                } else {
                    assert_eq!(back.tape, tape.len(), "{shape:?} {n}");
                    assert_eq!(back.charge, exact.used(), "{shape:?} {n}");
                }
                assert!(back.need >= budget.peak(), "{shape:?} {n}");
                assert!(
                    back.need - budget.peak()
                        <= (back.tape / 4).max(TAPE_STEP) + json::frames_need(MAX_NESTING),
                    "{shape:?} {n} need {} peak {}",
                    back.need,
                    budget.peak()
                );
                let rough = state.read_back(usize::MAX).unwrap();
                assert!(rough.charge >= exact.used(), "{shape:?} {n}");
                assert!(rough.need >= back.need, "{shape:?} {n}");
                let (fast, exact) = read_both(&bytes, ReadOptions::default());
                for read in [fast, exact] {
                    let ReadState::Loaded(read) = read else {
                        panic!("{shape:?} {n} did not read back");
                    };
                    if !odd {
                        assert_eq!(read.state, state, "{shape:?} {n}");
                    }
                }
            }
        }
    }

    fn largest_fitting(shape: Shape, options: ReadOptions) -> usize {
        let fits = |n: usize| state_of(shape, n).fits_read(options);
        let (mut low, mut high) = (0usize, 1usize);
        while fits(high) {
            low = high;
            high *= 2;
        }
        while high - low > 1 {
            let middle = low + (high - low) / 2;
            if fits(middle) {
                low = middle;
            } else {
                high = middle;
            }
        }
        low
    }

    #[test]
    fn every_state_that_fits_its_read_reads_back_on_both_paths_and_a_larger_one_does_not_fit() {
        let memory = 2 * 1024 * 1024;
        for (cap, read_limit) in [(memory / 2, memory as u64), (memory, memory as u64 / 2)] {
            let options = ReadOptions {
                cap,
                read_limit,
                exact: false,
                memory,
            };
            for shape in SHAPES {
                let n = largest_fitting(shape, options);
                assert!(n > 0, "{shape:?}");
                let state = state_of(shape, n);
                let bytes = written(&state);
                let (fast, exact) = read_both(&bytes, options);
                for read in [fast, exact] {
                    let ReadState::Loaded(read) = read else {
                        panic!("{shape:?} {n} {cap} read as {read:?}");
                    };
                    if !matches!(shape, Shape::Odd) {
                        assert_eq!(read.state, state, "{shape:?} {n}");
                    }
                }
                assert!(!state_of(shape, n + 1).fits_read(options), "{shape:?} {n}");
            }
        }
    }

    #[test]
    fn a_merge_that_would_not_read_back_on_the_exact_path_is_too_large() {
        let previous = Arc::new(state_of(Shape::Login, 0));
        let parsed = |rows: usize| crate::response::ParsedResponse {
            response_text: None,
            sections: Some(crate::response::Sections {
                replaced: vec![(text("userItem".into()), text(joined(rows, "{}")))],
                updated: Vec::new(),
                deleted: Vec::new(),
                server_time: None,
            }),
            replaces_account: false,
            facts: Default::default(),
            friends: None,
            friend_fields: None,
            battle: None,
        };
        let rows = (STATE_CAP - 64) / 3;
        let over = crate::merge::merge(Some(&previous), &parsed(rows), "home/top", 2, 0);
        assert_eq!(
            over.result,
            crate::merge::Merge::Failure(crate::merge::MergeFailure::TooLarge)
        );
        let crate::merge::Merge::Changed(half) =
            crate::merge::merge(Some(&previous), &parsed(rows / 2), "home/top", 2, 0).result
        else {
            panic!("half the rows did not merge");
        };
        assert!(half.table_bytes() <= STATE_CAP / 2 + 64);
    }

    fn decode_peak(bytes: &[u8]) -> usize {
        let budget = Budget::new(usize::MAX);
        assert!(file_tape(bytes, &budget).is_ok());
        budget.peak()
    }

    #[test]
    fn a_wide_object_counts_its_key_index() {
        let state = state_of(Shape::Wide, 100_000);
        let back = state.read_back(0).unwrap();
        let peak = decode_peak(&written(&state));
        assert!(back.need >= peak, "need {} peak {peak}", back.need);
        assert!(index_need(100_000) > (back.tape / 4).max(TAPE_STEP));
    }

    #[test]
    fn a_deep_row_counts_its_parser_frames() {
        let deep = format!("[{}0{}]", "[".repeat(300), "]".repeat(300));
        let state = AccountState::new(
            vec![(text("userDeck".into()), text(deep))],
            text("[]".into()),
            None,
            1,
            1,
        );
        let back = state.read_back(0).unwrap();
        let peak = decode_peak(&written(&state));
        assert!(back.need >= peak, "need {} peak {peak}", back.need);
        assert!(json::frames_need(303) > TAPE_STEP);
    }

    #[test]
    fn a_state_with_a_value_over_the_output_limit_does_not_fit() {
        let login = format!(r#"["{}"]"#, "p".repeat(MAX_OUTPUT - 3));
        let state = AccountState::new(Vec::new(), text(login), None, 1, 1);
        assert_eq!(state.login_response().len(), MAX_OUTPUT + 1);
        assert!(!state.fits_read(ReadOptions::default()));
        let fits = AccountState::new(
            Vec::new(),
            text(format!(r#"["{}"]"#, "p".repeat(MAX_OUTPUT - 4))),
            None,
            1,
            1,
        );
        assert!(fits.fits_read(ReadOptions::default()));
    }

    #[test]
    #[ignore]
    fn every_app_written_state_shape_reads_back_at_the_real_limits() {
        for shape in [
            Shape::Tiny,
            Shape::LongNames,
            Shape::EmptyRows,
            Shape::Numbers,
            Shape::RealRows,
            Shape::Wide,
            Shape::Deep,
        ] {
            let n = largest_fitting(shape, ReadOptions::default());
            let state = state_of(shape, n);
            let bytes = written(&state);
            let back = state.read_back(0).unwrap();
            let budget = Budget::new(usize::MAX);
            let tape = file_tape(&bytes, &budget).unwrap();
            let mut exact = Meter::new(usize::MAX);
            let _ = read_tape(&mut exact, &tape, STATE_CAP);
            drop(tape);
            let (fast, slow) = read_both(&bytes, ReadOptions::default());
            let loaded =
                matches!(fast, ReadState::Loaded(_)) && matches!(slow, ReadState::Loaded(_));
            let next = state_of(shape, n + 1);
            let next_back = next.read_back(0).unwrap();
            println!(
                "STATEBACK {shape:?} n={n} file={} tables={} charge={} read_charge={} tape={} need={} read_peak={} loaded={loaded} next_file={} next_tables={} next_charge={} next_need={}",
                bytes.len(),
                state.table_bytes(),
                back.charge,
                exact.used(),
                back.tape,
                back.need,
                budget.peak(),
                next_back.file,
                next.table_bytes(),
                next_back.charge,
                next_back.need
            );
            assert!(loaded);
        }
    }

    #[test]
    fn a_repeated_key_with_a_bad_earlier_value_is_unreadable_as_kotlin_reads_it() {
        for text in [
            r#"{"tables":{"userGame":1,"userGame":[]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":1}"#,
            r#"{"tables":{"userGame":[]},"loginResponse":[],"snapshotTime":"bad","snapshotTime":1,"lastUpdateTime":1}"#,
            r#"{"tables":{"userGame":1},"tables":{"userGame":[]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":1}"#,
            r#"{"tables":{"userGame":[],"userGame":[],"userGame":{}},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":1}"#,
            r#"{"tables":{"userGame":[],"userGame":1,"userGame":[]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":1}"#,
        ] {
            assert!(
                matches!(read_state(text.as_bytes()), ReadState::Unreadable),
                "{text}"
            );
        }
    }

    #[test]
    fn repeated_good_keys_keep_the_last_value_at_the_first_place() {
        let text = r#"{"tables":{"userGame":[1],"userGame":[2]},"tables":{"a":[1],"userFollower":[],"b":[2],"a":[3]},"loginResponse":[],"snapshotTime":5,"snapshotTime":6,"lastUpdateTime":1}"#;
        let ReadState::Loaded(loaded) = read_state(text.as_bytes()) else {
            panic!("the state did not read");
        };
        let names: Vec<(&[u8], &[u8])> = loaded
            .state
            .tables()
            .iter()
            .map(|(n, t)| (n.as_slice(), t.as_slice()))
            .collect();
        assert_eq!(
            names,
            [(b"a".as_slice(), b"[3]".as_slice()), (b"b", b"[2]")]
        );
        assert_eq!(loaded.state.snapshot_time(), 6);
        assert!(loaded.dropped_other_tables);
    }
}
