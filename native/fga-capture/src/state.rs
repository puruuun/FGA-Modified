use crate::DEFAULT_READ_SIZE;
use crate::budget::Budget;
use crate::canon;
use crate::decode::SliceSource;
use crate::json;
use crate::response::Text;
use crate::store::{ARR, LIT, OBJ, Store};
use crate::text;
use crate::view::{OTHER_PLAYER_TABLES, Selection};
use crate::write::{self, Sink, Writer, emit, entries, tag};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::Arc;

pub const STATE_CAP: usize = 64 * 1024 * 1024;
pub const READ_LIMIT: u64 = 2 * STATE_CAP as u64;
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
}

impl Default for ReadOptions {
    fn default() -> ReadOptions {
        ReadOptions {
            cap: STATE_CAP,
            read_limit: READ_LIMIT,
            exact: false,
        }
    }
}

pub fn read_state_file(path: &Path) -> ReadState {
    read_state_file_with(path, ReadOptions::default())
}

pub fn read_state_file_with(path: &Path, options: ReadOptions) -> ReadState {
    let read_limit = options.read_limit;
    let Ok(mut file) = std::fs::File::open(path) else {
        return ReadState::Unreadable;
    };
    let Ok(meta) = file.metadata() else {
        return ReadState::Unreadable;
    };
    if !meta.is_file() {
        return ReadState::Unreadable;
    }
    if meta.len() > read_limit {
        return ReadState::TooLarge;
    }
    let mut bytes = Vec::new();
    let Ok(wanted) = usize::try_from(meta.len()) else {
        return ReadState::TooLarge;
    };
    if bytes.try_reserve_exact(wanted).is_err() {
        return ReadState::Unreadable;
    }
    if (&mut file)
        .take(read_limit.saturating_add(1))
        .read_to_end(&mut bytes)
        .is_err()
    {
        return ReadState::Unreadable;
    }
    read_state_with(&bytes, options)
}

pub fn read_state(bytes: &[u8]) -> ReadState {
    read_state_with(bytes, ReadOptions::default())
}

pub fn read_state_with(bytes: &[u8], options: ReadOptions) -> ReadState {
    if bytes.len() as u64 > options.read_limit {
        return ReadState::TooLarge;
    }
    if !options.exact
        && let Some(read) = read_canonical(bytes, options.cap)
    {
        return read;
    }
    let budget = Budget::new(usize::MAX);
    match read_tape(bytes, &budget, options.cap) {
        Ok(read) => read,
        Err(_) => ReadState::Unreadable,
    }
}

fn copy(bytes: &[u8]) -> Result<Text, Unreadable> {
    let mut out = Vec::new();
    out.try_reserve_exact(bytes.len()).map_err(|_| Unreadable)?;
    out.extend_from_slice(bytes);
    Ok(Arc::new(out))
}

fn read_canonical(bytes: &[u8], cap: usize) -> Option<ReadState> {
    if !takes_fast_path(bytes) {
        return None;
    }
    Some(match read_members(bytes, cap) {
        Ok(read) => read,
        Err(_) => ReadState::Unreadable,
    })
}

fn read_members(bytes: &[u8], cap: usize) -> Result<ReadState, Unreadable> {
    let mut tables: Option<Vec<(Text, Text)>> = None;
    let mut dropped = false;
    let mut login: Option<Text> = None;
    let mut server_time: Option<Text> = None;
    let mut snapshot: Option<i64> = None;
    let mut updated: Option<i64> = None;
    for member in canon::members(bytes).map_err(|_| Unreadable)? {
        let (key, value) = member.map_err(|_| Unreadable)?;
        match key {
            b"tables" => {
                if canon::kind(value) != canon::Kind::Object {
                    return Err(Unreadable);
                }
                let mut list = Vec::new();
                let mut held = 0usize;
                for table in canon::members(value).map_err(|_| Unreadable)? {
                    let (name, rows) = table.map_err(|_| Unreadable)?;
                    if canon::kind(rows) != canon::Kind::Array {
                        return Err(Unreadable);
                    }
                    if OTHER_PLAYER_TABLES.contains(&name) {
                        dropped = true;
                        continue;
                    }
                    held = held.saturating_add(rows.len());
                    if held > cap {
                        return Ok(ReadState::TooLarge);
                    }
                    list.push((copy(name)?, copy(rows)?));
                }
                tables = Some(list);
            }
            b"loginResponse" => login = Some(copy(value)?),
            b"serverTime" => {
                server_time = if value == b"null" {
                    None
                } else {
                    Some(copy(value)?)
                };
            }
            b"snapshotTime" => snapshot = Some(canon::element_long(value).ok_or(Unreadable)?),
            b"lastUpdateTime" => updated = Some(canon::element_long(value).ok_or(Unreadable)?),
            _ => return Err(Unreadable),
        }
    }
    match (tables, login, snapshot, updated) {
        (Some(tables), Some(login), Some(snapshot), Some(updated)) => {
            Ok(ReadState::Loaded(Loaded {
                state: AccountState::new(tables, login, server_time, snapshot, updated),
                dropped_other_tables: dropped,
            }))
        }
        _ => Err(Unreadable),
    }
}

struct Unreadable;

impl From<crate::Refusal> for Unreadable {
    fn from(_: crate::Refusal) -> Unreadable {
        Unreadable
    }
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

fn read_tape(bytes: &[u8], budget: &Budget, cap: usize) -> Result<ReadState, Unreadable> {
    let source = Box::new(SliceSource::new(bytes));
    let mut reader =
        text::Text::new(source, DEFAULT_READ_SIZE, true, budget).map_err(|_| Unreadable)?;
    let mut store = Store::new(budget);
    let selection = Selection::whole();
    let read = json::read(&mut reader, &mut store, &selection);
    reader.release(budget);
    if read.is_err() {
        return Err(Unreadable);
    }
    let tape = store.tape.as_slice();
    if tag(tape, 0) != OBJ {
        return Err(Unreadable);
    }
    let mut tables: Option<Vec<(Text, Text)>> = None;
    let mut dropped = false;
    let mut login: Option<Text> = None;
    let mut server_time: Option<Text> = None;
    let mut snapshot: Option<i64> = None;
    let mut updated: Option<i64> = None;
    for entry in entries(tape, 0) {
        match entry.key {
            b"tables" => {
                if tag(tape, entry.value) != OBJ {
                    return Err(Unreadable);
                }
                let mut list = Vec::new();
                let mut held = 0usize;
                for table in entries(tape, entry.value) {
                    if tag(tape, table.value) != ARR {
                        return Err(Unreadable);
                    }
                    if OTHER_PLAYER_TABLES.contains(&table.key) {
                        dropped = true;
                        continue;
                    }
                    let name = emit(budget, &Name(table.key))?;
                    let rows = emit(
                        budget,
                        &ValueAt {
                            tape,
                            at: table.value,
                        },
                    )?;
                    held = held.saturating_add(rows.len());
                    if held > cap {
                        return Ok(ReadState::TooLarge);
                    }
                    list.push((Arc::new(name), Arc::new(rows)));
                }
                tables = Some(list);
            }
            b"loginResponse" => {
                login = Some(Arc::new(emit(
                    budget,
                    &ValueAt {
                        tape,
                        at: entry.value,
                    },
                )?));
            }
            b"serverTime" => {
                let null = tag(tape, entry.value) == LIT && literal(tape, entry.value) == b"null";
                server_time = if null {
                    None
                } else {
                    Some(Arc::new(emit(
                        budget,
                        &ValueAt {
                            tape,
                            at: entry.value,
                        },
                    )?))
                };
            }
            b"snapshotTime" | b"lastUpdateTime" => {
                let text = emit(
                    budget,
                    &ValueAt {
                        tape,
                        at: entry.value,
                    },
                )?;
                let value = canon::element_long(&text).ok_or(Unreadable)?;
                if entry.key == b"snapshotTime" {
                    snapshot = Some(value);
                } else {
                    updated = Some(value);
                }
            }
            _ => return Err(Unreadable),
        }
    }
    match (tables, login, snapshot, updated) {
        (Some(tables), Some(login), Some(snapshot), Some(updated)) => {
            Ok(ReadState::Loaded(Loaded {
                state: AccountState::new(tables, login, server_time, snapshot, updated),
                dropped_other_tables: dropped,
            }))
        }
        _ => Err(Unreadable),
    }
}

fn literal(tape: &[u8], at: usize) -> &[u8] {
    let stop = crate::store::key_end(tape, at + 1);
    tape.get(at + 1..stop).unwrap_or_default()
}

pub fn takes_fast_path(bytes: &[u8]) -> bool {
    canon::kind(bytes) == canon::Kind::Object && canon::canonical(bytes)
}
