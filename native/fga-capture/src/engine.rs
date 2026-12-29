use crate::Refusal;
use crate::friend_fields;
use crate::legacy::{self, LegacyFolder};
use crate::merge::{self, Indexing, Merge, MergeFailure, StateIndex};
use crate::outside::{Collect, Effect, Outcome, OutsideSession, Restore, Servers};
use crate::period_file::{Pending, delete_period_file, write_period_file};
use crate::reply::{
    self, Diagnosed, FinishPart, Folder, Merged, Restored, RosterReply, RunReply, StateRead,
};
use crate::response::ParsedResponse;
use crate::roster::{self, FriendRoster, ROSTER_FILE, ReadRoster, RosterUpdate};
use crate::run::RunSession;
use crate::state::{AccountState, ReadState, STATE_CAP, STATE_FILE, read_state_file};
use crate::summary::safe_id;
use crate::wtf8::Wtf8;
use std::collections::HashMap;
use std::ops::{Deref, DerefMut};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

mod mission_rows;
mod name_ids;

pub const ENGINE_SCHEMA: u32 = 1;
pub const CODE_OUT_OF_MEMORY: u8 = Refusal::OutOfMemory.code();
pub const CODE_BAD_ARGUMENT: u8 = 101;
pub const CODE_UNAVAILABLE: u8 = 102;
pub const CODE_WAITING: u8 = 103;
pub const CODE_IO: u8 = 104;
pub const MAX_HANDLES: usize = 64;
pub const MAX_WAITING_BYTES: usize = 2 * STATE_CAP;

#[derive(Clone, Copy)]
pub enum EventQuery {
    Info,
    Missions,
    Names,
    MissionProgress,
    NamesKr,
    NamesJp,
}

impl EventQuery {
    fn includes(self, key: &[u8]) -> bool {
        match self {
            Self::Info => matches!(
                key,
                b"userEvent"
                    | b"userEventPoint"
                    | b"userEventRaid"
                    | b"userEventMission"
                    | b"userQuest"
                    | b"userItem"
                    | b"userBoxGacha"
            ),
            Self::Missions | Self::MissionProgress => matches!(
                key,
                b"userEventMission" | b"userEventMissionConditionDetail" | b"userQuest"
            ),
            Self::NamesJp => key != b"userSvt" && Self::Names.includes(key),
            Self::Names | Self::NamesKr => matches!(
                key,
                b"userSvtCoin"
                    | b"userItem"
                    | b"userSvtCollection"
                    | b"userEquip"
                    | b"userSvt"
                    | b"userCommandCodeCollection"
                    | b"userPresentBox"
                    | b"userClassBoardSquare"
                    | b"userGacha"
                    | b"userGachaDrawLog"
            ),
        }
    }

    fn select(self, state: &AccountState) -> Result<AccountState, EngineError> {
        let selected = state.tables().iter().filter(|(key, _)| self.includes(key));
        let mut tables = Vec::new();
        tables
            .try_reserve_exact(selected.clone().count())
            .map_err(|_| EngineError::OutOfMemory)?;
        tables.extend(selected.map(|(name, data)| {
            if matches!(self, Self::MissionProgress)
                && let Some(packed) = mission_rows::project(name, data)
            {
                return packed;
            }
            if matches!(self, Self::NamesKr)
                && name.as_slice() == b"userSvt"
                && let Some(ids) = name_ids::project(data)
            {
                return (name.clone(), ids);
            }
            (name.clone(), data.clone())
        }));
        Ok(AccountState::new(
            tables,
            Arc::default(),
            None,
            state.snapshot_time(),
            state.last_update_time(),
        ))
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EngineError {
    Refused(Refusal),
    OutOfMemory,
    BadArgument,
    Unavailable,
    Waiting,
    Io,
}

impl EngineError {
    pub const fn code(self) -> u8 {
        match self {
            EngineError::Refused(refusal) => refusal.code(),
            EngineError::OutOfMemory => CODE_OUT_OF_MEMORY,
            EngineError::BadArgument => CODE_BAD_ARGUMENT,
            EngineError::Unavailable => CODE_UNAVAILABLE,
            EngineError::Waiting => CODE_WAITING,
            EngineError::Io => CODE_IO,
        }
    }
}

pub type Reply = Result<Vec<u8>, EngineError>;

#[derive(Clone, Copy, Debug)]
pub struct Limits {
    pub handles: usize,
    pub waiting_bytes: usize,
    pub account: usize,
    pub run_cap: usize,
    pub outside_cap: usize,
}

impl Default for Limits {
    fn default() -> Limits {
        Limits {
            handles: MAX_HANDLES,
            waiting_bytes: MAX_WAITING_BYTES,
            account: STATE_CAP,
            run_cap: crate::gains::RUN_LIMIT,
            outside_cap: STATE_CAP,
        }
    }
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct IndexView {
    pub ids: Vec<String>,
    pub current: Vec<String>,
    pub server_current: Vec<(String, String)>,
}

impl IndexView {
    fn has(&self, id: &str) -> bool {
        self.ids.iter().any(|i| i == id)
    }

    fn is_current(&self, id: &str) -> bool {
        self.current.iter().any(|i| i == id)
    }

    fn current_of(&self, server: &str) -> Option<&str> {
        self.server_current
            .iter()
            .find(|(s, _)| s == server)
            .map(|(_, id)| id.as_str())
    }
}

pub(crate) struct Parked {
    pub(crate) parsed: ParsedResponse,
    pub(crate) path: String,
    bytes: usize,
}

#[derive(Clone)]
struct Resident {
    state: Arc<AccountState>,
    generation: u64,
    rows: Option<Arc<StateIndex>>,
}

struct Table {
    handles: HashMap<u64, Arc<Parked>>,
    waiting: usize,
    next_handle: u64,
    states: HashMap<String, Resident>,
    next_generation: u64,
}

struct Reserved {
    key: String,
    generation: u64,
}

struct Applied {
    id: String,
    previous: Option<Arc<AccountState>>,
    next: Option<Arc<AccountState>>,
    new_login: bool,
}

struct Step {
    handle: u64,
    parked: Arc<Parked>,
    roster: Option<(String, Arc<FriendRoster>)>,
    applied: Option<Arc<Applied>>,
    diagnostic: Option<Vec<u8>>,
}

enum Want {
    State { id: String, current: bool },
    Roster { id: String },
}

enum Loaded {
    State {
        id: String,
        state: Option<Arc<AccountState>>,
        unreadable: bool,
    },
    Roster {
        id: String,
        roster: Option<FriendRoster>,
    },
}

enum Lookup {
    Known(Option<Arc<AccountState>>, bool),
    OnDisk,
}

type RunState = (Option<Arc<AccountState>>, usize);

struct FolderRead {
    name: String,
    read: ReadState,
    roster: Option<(usize, i64)>,
}

struct Session {
    run: RunSession,
    outside: OutsideSession,
    step: Option<Step>,
    outcome: Option<Outcome>,
    restores: Vec<Restore>,
    wanted: Option<Want>,
    asked_by: Option<&'static str>,
    loaded: Vec<Loaded>,
}

pub struct Engine {
    limits: Limits,
    broken: Mutex<Option<&'static str>>,
    released: std::sync::atomic::AtomicBool,
    slot: Mutex<Option<Box<Session>>>,
    table: Mutex<Table>,
    root: Mutex<Option<PathBuf>>,
    folder: Mutex<Option<FolderRead>>,
    #[cfg(test)]
    panic_at: Mutex<Option<&'static str>>,
    #[cfg(test)]
    stop_at: Mutex<Option<(&'static str, StopHook)>>,
}

#[cfg(test)]
type StopHook = Box<dyn Fn(&Engine) + Send + Sync>;

impl Default for Engine {
    fn default() -> Engine {
        Engine::new()
    }
}

pub(crate) struct Locked<'a, T> {
    guard: MutexGuard<'a, T>,
}

pub(crate) fn lock<T>(mutex: &Mutex<T>) -> Locked<'_, T> {
    #[cfg(test)]
    order::enter();
    Locked {
        guard: mutex.lock().unwrap_or_else(PoisonError::into_inner),
    }
}

impl<T> Deref for Locked<'_, T> {
    type Target = T;

    fn deref(&self) -> &T {
        &self.guard
    }
}

impl<T> DerefMut for Locked<'_, T> {
    fn deref_mut(&mut self) -> &mut T {
        &mut self.guard
    }
}

#[cfg(test)]
impl<T> Drop for Locked<'_, T> {
    fn drop(&mut self) {
        order::leave();
    }
}

#[cfg(test)]
pub(crate) mod order {
    use std::cell::Cell;
    use std::sync::atomic::{AtomicUsize, Ordering};

    thread_local! {
        static DEPTH: Cell<usize> = const { Cell::new(0) };
        static FILE_WORK: Cell<usize> = const { Cell::new(0) };
    }

    pub(crate) static NESTED: AtomicUsize = AtomicUsize::new(0);
    pub(crate) static FILE_WORK_HOLDING: AtomicUsize = AtomicUsize::new(0);
    pub(crate) static TAKEN: AtomicUsize = AtomicUsize::new(0);

    pub(crate) fn enter() {
        DEPTH.with(|d| {
            if d.get() > 0 {
                NESTED.fetch_add(1, Ordering::SeqCst);
            }
            d.set(d.get() + 1);
        });
        TAKEN.fetch_add(1, Ordering::SeqCst);
    }

    pub(crate) fn leave() {
        DEPTH.with(|d| d.set(d.get().saturating_sub(1)));
    }

    pub(crate) fn depth() -> usize {
        DEPTH.with(Cell::get)
    }

    pub(crate) fn file_work() {
        FILE_WORK.with(|c| c.set(c.get() + 1));
        if depth() > 0 {
            FILE_WORK_HOLDING.fetch_add(1, Ordering::SeqCst);
        }
    }

    pub(crate) fn file_work_on_this_thread() -> usize {
        FILE_WORK.with(Cell::get)
    }
}

#[inline]
fn file_work() {
    #[cfg(test)]
    order::file_work();
}

struct Mark<'e> {
    broken: &'e Mutex<Option<&'static str>>,
    kind: &'static str,
}

impl Drop for Mark<'_> {
    fn drop(&mut self) {
        if std::thread::panicking() {
            *lock(self.broken) = Some(self.kind);
        }
    }
}

fn owned(text: &str) -> Result<String, EngineError> {
    let mut out = String::new();
    out.try_reserve_exact(text.len())
        .map_err(|_| EngineError::OutOfMemory)?;
    out.push_str(text);
    Ok(out)
}

fn checked_id(id: &str) -> Result<(), EngineError> {
    if safe_id(id) {
        Ok(())
    } else {
        Err(EngineError::BadArgument)
    }
}

enum PeriodWork {
    Write(PathBuf, Arc<Pending>),
    Delete(PathBuf),
}

impl Engine {
    pub fn new() -> Engine {
        Engine::with_limits(Limits::default())
    }

    pub fn with_limits(limits: Limits) -> Engine {
        Engine {
            limits,
            broken: Mutex::new(None),
            released: std::sync::atomic::AtomicBool::new(false),
            slot: Mutex::new(Some(Box::new(Session {
                run: RunSession::with_run_cap(limits.run_cap),
                outside: OutsideSession::with_cap(limits.outside_cap),
                step: None,
                outcome: None,
                restores: Vec::new(),
                wanted: None,
                asked_by: None,
                loaded: Vec::new(),
            }))),
            table: Mutex::new(Table {
                handles: HashMap::new(),
                waiting: 0,
                next_handle: 1,
                states: HashMap::new(),
                next_generation: 0,
            }),
            root: Mutex::new(None),
            folder: Mutex::new(None),
            #[cfg(test)]
            panic_at: Mutex::new(None),
            #[cfg(test)]
            stop_at: Mutex::new(None),
        }
    }

    #[cfg(test)]
    pub(crate) fn panic_in(&self, point: Option<&'static str>) {
        *lock(&self.panic_at) = point;
    }

    #[cfg(test)]
    pub(crate) fn stop_in(&self, point: &'static str, action: StopHook) {
        *lock(&self.stop_at) = Some((point, action));
    }

    #[inline]
    fn hook(&self, _point: &'static str) {
        #[cfg(test)]
        {
            let action = {
                let mut armed = lock(&self.stop_at);
                match armed.take() {
                    Some((point, action)) if point == _point => Some(action),
                    other => {
                        *armed = other;
                        None
                    }
                }
            };
            if let Some(action) = action {
                action(self);
            }
            let armed = *lock(&self.panic_at) == Some(_point);
            if armed {
                std::panic::panic_any(_point);
            }
        }
    }

    fn mark(&self, kind: &'static str) -> Result<Mark<'_>, EngineError> {
        if lock(&self.broken).is_some() {
            self.release_held();
            return Err(EngineError::Unavailable);
        }
        Ok(Mark {
            broken: &self.broken,
            kind,
        })
    }

    pub fn unavailable(&self) -> Option<&'static str> {
        *lock(&self.broken)
    }

    fn release_held(&self) {
        if self
            .released
            .swap(true, std::sync::atomic::Ordering::SeqCst)
        {
            return;
        }
        let session = lock(&self.slot).take();
        drop(session);
        let (handles, states) = {
            let mut table = lock(&self.table);
            table.waiting = 0;
            (
                std::mem::take(&mut table.handles),
                std::mem::take(&mut table.states),
            )
        };
        drop(handles);
        drop(states);
        let folder = lock(&self.folder).take();
        drop(folder);
    }

    fn with_session<T>(
        &self,
        kind: &'static str,
        work: impl FnOnce(&Engine, &mut Session) -> Result<T, EngineError>,
    ) -> Result<T, EngineError> {
        let _mark = self.mark(kind)?;
        let taken = lock(&self.slot).take();
        let mut session = taken.ok_or(EngineError::BadArgument)?;
        let mut before = Vec::new();
        if kind != "load" {
            session.wanted = None;
            if session.asked_by != Some(kind) {
                before = std::mem::take(&mut session.loaded);
            }
        }
        let result = work(self, &mut session);
        let mut after = Vec::new();
        if kind != "load" {
            if session.wanted.is_some() {
                session.asked_by = Some(kind);
            } else {
                session.asked_by = None;
                after = std::mem::take(&mut session.loaded);
            }
        }
        self.put_back(session);
        drop(before);
        drop(after);
        result
    }

    fn put_back(&self, session: Box<Session>) {
        self.hook("putBack");
        let held = session.step.as_ref().map(|step| step.handle);
        let refused = {
            let mut slot = lock(&self.slot);
            if self.released.load(std::sync::atomic::Ordering::SeqCst) {
                Some(session)
            } else {
                *slot = Some(session);
                None
            }
        };
        drop(refused);
        let Some(handle) = held else {
            return;
        };
        let released = !lock(&self.table).handles.contains_key(&handle);
        if released {
            let step = lock(&self.slot)
                .as_mut()
                .and_then(|s| s.step.take_if(|step| step.handle == handle));
            drop(step);
        }
    }

    fn accounts(&self) -> Option<PathBuf> {
        lock(&self.root).as_ref().map(|root| root.join("accounts"))
    }

    fn capture_root(&self) -> Option<PathBuf> {
        lock(&self.root).clone()
    }

    fn resident(&self, id: &str) -> Option<Resident> {
        lock(&self.table).states.get(id).cloned()
    }

    fn keep(&self, id: &str, state: Arc<AccountState>) -> Result<u64, EngineError> {
        let pending = self.reserve(id)?;
        let generation = pending.generation;
        self.commit(pending, state, None)?;
        Ok(generation)
    }

    fn reserve(&self, id: &str) -> Result<Reserved, EngineError> {
        let key = owned(id)?;
        let mut table = lock(&self.table);
        table.next_generation = table.next_generation.wrapping_add(1);
        Ok(Reserved {
            key,
            generation: table.next_generation,
        })
    }

    fn commit(
        &self,
        pending: Reserved,
        state: Arc<AccountState>,
        rows: Option<Arc<StateIndex>>,
    ) -> Result<(), EngineError> {
        self.hook("commit");
        let mut table = lock(&self.table);
        if self.released.load(std::sync::atomic::Ordering::SeqCst) {
            drop(table);
            return Err(EngineError::Unavailable);
        }
        table
            .states
            .try_reserve(1)
            .map_err(|_| EngineError::OutOfMemory)?;
        let old = table.states.insert(
            pending.key,
            Resident {
                state,
                generation: pending.generation,
                rows,
            },
        );
        drop(table);
        drop(old);
        Ok(())
    }

    fn attach(&self, id: &str, state: &Arc<AccountState>, rows: Option<Arc<StateIndex>>) {
        self.hook("attach");
        let mut table = lock(&self.table);
        if let Some(resident) = table.states.get_mut(id)
            && Arc::ptr_eq(&resident.state, state)
        {
            let old = std::mem::replace(&mut resident.rows, rows);
            drop(table);
            drop(old);
        }
    }

    fn drop_rows(&self, id: &str) {
        let mut table = lock(&self.table);
        let old = table.states.get_mut(id).and_then(|r| r.rows.take());
        drop(table);
        drop(old);
    }

    #[cfg(test)]
    fn resident_rows(&self, id: &str) -> Option<Arc<StateIndex>> {
        self.resident(id).and_then(|r| r.rows)
    }

    fn state_of(
        &self,
        session: &mut Session,
        id: &str,
        in_index: bool,
        current: bool,
    ) -> Result<Lookup, EngineError> {
        if !in_index {
            return Ok(Lookup::Known(None, false));
        }
        if let Some(resident) = self.resident(id) {
            return Ok(Lookup::Known(Some(resident.state), false));
        }
        if self.accounts().is_none() {
            return Ok(Lookup::Known(None, false));
        }
        let loaded = session.loaded.iter().find_map(|loaded| match loaded {
            Loaded::State {
                id: owner,
                state,
                unreadable,
            } if owner == id => Some((state.clone(), *unreadable)),
            _ => None,
        });
        if let Some((state, unreadable)) = loaded {
            return Ok(Lookup::Known(state, unreadable));
        }
        session.wanted = Some(Want::State {
            id: owned(id)?,
            current,
        });
        Ok(Lookup::OnDisk)
    }

    fn run_state(
        &self,
        session: &mut Session,
        view: &IndexView,
    ) -> Result<Option<RunState>, EngineError> {
        let mut unreadable = 0;
        if let Some(id) = session.run.account_id().map(owned).transpose()? {
            match self.state_of(session, &id, view.has(&id), view.is_current(&id))? {
                Lookup::OnDisk => return Ok(None),
                Lookup::Known(state, failed) => {
                    unreadable += usize::from(failed);
                    if state.is_some() {
                        return Ok(Some((state, unreadable)));
                    }
                }
            }
        }
        if let Some(id) = session
            .run
            .expected_server()
            .and_then(|server| view.current_of(server))
        {
            return Ok(match self.state_of(session, id, true, true)? {
                Lookup::OnDisk => None,
                Lookup::Known(state, failed) => Some((state, unreadable + usize::from(failed))),
            });
        }
        Ok(Some((None, unreadable)))
    }

    fn asked(session: &Session) -> Reply {
        match &session.wanted {
            Some(Want::State { id, .. }) => reply::needs_disk("state", id),
            Some(Want::Roster { id }) => reply::needs_disk("roster", id),
            None => Err(EngineError::BadArgument),
        }
    }

    fn battle_bytes(&self, session: &Session, id: &str) -> usize {
        if session.run.account_id() == Some(id) {
            session.run.held_bytes()
        } else {
            0
        }
    }

    fn end_bytes(&self, session: &Session, id: &str, state: Option<&AccountState>) -> usize {
        if session.run.account_id() != Some(id) {
            return 0;
        }
        let Some(end) = session.run.end_state() else {
            return 0;
        };
        end.tables()
            .iter()
            .filter(|(name, text)| {
                !state
                    .and_then(|s| s.table(name))
                    .is_some_and(|t| Arc::ptr_eq(t, text))
            })
            .map(|(_, text)| text.len())
            .fold(0usize, usize::saturating_add)
    }

    fn roster_bytes(&self, session: &Session, id: &str) -> usize {
        session
            .step
            .as_ref()
            .and_then(|step| step.roster.as_ref())
            .filter(|(owner, _)| owner == id)
            .map_or(0, |(_, roster)| roster.held_bytes())
    }

    fn cap_offset(&self) -> usize {
        STATE_CAP.saturating_sub(self.limits.account)
    }

    fn step<'s>(&self, session: &'s mut Session, handle: u64) -> Result<&'s mut Step, EngineError> {
        let parked = lock(&self.table).handles.get(&handle).cloned();
        let parked = parked.ok_or(EngineError::BadArgument)?;
        if session.step.as_ref().is_none_or(|s| s.handle != handle) {
            session.step = Some(Step {
                handle,
                parked,
                roster: None,
                applied: None,
                diagnostic: None,
            });
        }
        session.step.as_mut().ok_or(EngineError::BadArgument)
    }

    fn applied(
        &self,
        session: &mut Session,
        handle: u64,
    ) -> Result<(Arc<Parked>, Arc<Applied>), EngineError> {
        let step = self.step(session, handle)?;
        let applied = step.applied.clone().ok_or(EngineError::BadArgument)?;
        Ok((step.parked.clone(), applied))
    }

    fn activate(&self, session: &mut Session, outcome: Outcome) -> Reply {
        session.outcome = None;
        let built = reply::outcome(&outcome);
        session.outcome = Some(outcome);
        built
    }

    pub fn open(&self, capture_root: &Path) -> Reply {
        let _mark = self.mark("open")?;
        let root = capture_root.to_path_buf();
        self.hook("open");
        let old = lock(&self.root).replace(root);
        drop(old);
        reply::done()
    }

    pub fn parse(&self, path: &str, payload: &[u8], encoding: Option<&str>) -> Reply {
        let _mark = self.mark("parse")?;
        let (parsed, view) =
            crate::parse_response_viewed(path, payload, encoding).map_err(EngineError::Refused)?;
        self.hook("parse");
        let parked = Arc::new(Parked {
            bytes: parsed.held_bytes(),
            path: owned(path)?,
            parsed,
        });
        let handle = {
            let mut table = lock(&self.table);
            if self.released.load(std::sync::atomic::Ordering::SeqCst) {
                return Err(EngineError::Unavailable);
            }
            if table.handles.len() >= self.limits.handles
                || table.waiting.saturating_add(parked.bytes) > self.limits.waiting_bytes
            {
                return Err(EngineError::Waiting);
            }
            table
                .handles
                .try_reserve(1)
                .map_err(|_| EngineError::OutOfMemory)?;
            let handle = table.next_handle;
            table.next_handle = table.next_handle.wrapping_add(1).max(1);
            table.handles.insert(handle, parked.clone());
            table.waiting = table.waiting.saturating_add(parked.bytes);
            handle
        };
        let built = reply::parsed(handle, &parked.parsed, view.as_deref());
        if built.is_err() {
            let removed = {
                let mut table = lock(&self.table);
                let removed = table.handles.remove(&handle);
                if let Some(p) = &removed {
                    table.waiting = table.waiting.saturating_sub(p.bytes);
                }
                removed
            };
            drop(removed);
        }
        built
    }

    pub fn release(&self, handle: u64) -> Reply {
        let _mark = self.mark("release")?;
        let removed = {
            let mut table = lock(&self.table);
            let removed = table.handles.remove(&handle);
            if let Some(p) = &removed {
                table.waiting = table.waiting.saturating_sub(p.bytes);
            }
            removed
        };
        self.hook("release");
        let step = lock(&self.slot)
            .as_mut()
            .and_then(|s| s.step.take_if(|step| step.handle == handle));
        drop(step);
        match removed {
            Some(parked) => {
                drop(parked);
                reply::done()
            }
            None => Err(EngineError::BadArgument),
        }
    }

    pub fn diagnose(&self, handle: u64, server: &str, now: i64) -> Reply {
        self.with_session("diagnose", |e, s| {
            let step = e.step(s, handle)?;
            step.diagnostic = None;
            let parked = step.parked.clone();
            if e.capture_root().is_none() {
                return reply::diagnosed(Diagnosed::NoFolder);
            }
            let Some(bytes) =
                friend_fields::diagnostic_bytes(&parked.parsed, server.as_bytes(), now)
            else {
                return reply::diagnosed(Diagnosed::Nothing);
            };
            e.hook("diagnose");
            let built = reply::diagnosed(Diagnosed::Ready)?;
            e.step(s, handle)?.diagnostic = Some(bytes);
            Ok(built)
        })
    }

    pub fn write_diagnostic(&self, handle: u64) -> Reply {
        self.with_session("writeDiagnostic", |e, s| {
            let root = e.capture_root().ok_or(EngineError::BadArgument)?;
            let bytes = e
                .step(s, handle)?
                .diagnostic
                .take()
                .ok_or(EngineError::BadArgument)?;
            e.hook("writeDiagnostic");
            file_work();
            match friend_fields::write_diagnostic(&root, &bytes) {
                Ok(()) => reply::diagnosed(Diagnosed::Written),
                Err(_) => reply::diagnosed(Diagnosed::Failed),
            }
        })
    }

    pub fn load(&self) -> Reply {
        self.with_session("load", |e, s| {
            let wanted = s.wanted.take().ok_or(EngineError::BadArgument)?;
            let accounts = e.accounts().ok_or(EngineError::BadArgument)?;
            s.loaded
                .try_reserve(1)
                .map_err(|_| EngineError::OutOfMemory)?;
            match wanted {
                Want::State { id, current } => {
                    checked_id(&id)?;
                    file_work();
                    let read = read_state_file(&accounts.join(&id).join(STATE_FILE));
                    e.hook("load");
                    let (state, unreadable) = match read {
                        ReadState::Loaded(loaded) => (Some(Arc::new(loaded.state)), false),
                        ReadState::Unreadable | ReadState::TooLarge => (None, true),
                    };
                    let built = reply::done()?;
                    if current && let Some(state) = &state {
                        e.keep(&id, state.clone())?;
                    }
                    s.loaded.push(Loaded::State {
                        id,
                        state,
                        unreadable,
                    });
                    Ok(built)
                }
                Want::Roster { id } => {
                    checked_id(&id)?;
                    file_work();
                    let file = accounts.join(&id).join(ROSTER_FILE);
                    let roster = match roster::read_friends_file_capped(&file, e.limits.account) {
                        ReadRoster::Loaded(roster) => Some(roster),
                        ReadRoster::Unreadable | ReadRoster::TooLarge => None,
                    };
                    e.hook("load");
                    let built = reply::done()?;
                    s.loaded.push(Loaded::Roster { id, roster });
                    Ok(built)
                }
            }
        })
    }

    pub fn roster(
        &self,
        handle: u64,
        id: &str,
        has_roster: bool,
        allow_new: bool,
        now: i64,
    ) -> Reply {
        self.with_session("roster", |e, s| {
            checked_id(id)?;
            e.accounts().ok_or(EngineError::BadArgument)?;
            let parked = e.step(s, handle)?.parked.clone();
            let previous = if has_roster {
                let at = s.loaded.iter().position(
                    |loaded| matches!(loaded, Loaded::Roster { id: owner, .. } if owner == id),
                );
                let Some(at) = at else {
                    s.wanted = Some(Want::Roster { id: owned(id)? });
                    return Engine::asked(s);
                };
                match s.loaded.swap_remove(at) {
                    Loaded::Roster { roster, .. } => roster,
                    Loaded::State { .. } => None,
                }
            } else {
                None
            };
            e.step(s, handle)?.roster = None;
            let state = e.resident(id).map(|r| r.state);
            let held = e
                .battle_bytes(s, id)
                .saturating_add(e.end_bytes(s, id, state.as_deref()))
                .saturating_add(s.outside.held_bytes(id, state.as_deref()))
                .saturating_add(e.cap_offset());
            let update = roster::update(previous.as_ref(), &parked.parsed, now, allow_new, held);
            drop(previous);
            e.hook("roster");
            match update {
                RosterUpdate::NoChange => reply::roster(&RosterReply::NoChange),
                RosterUpdate::Failure(failure) => reply::roster(&RosterReply::Failure(failure)),
                RosterUpdate::Changed(changed) => {
                    let owner = owned(id)?;
                    let built = reply::roster(&RosterReply::Changed {
                        friend_count: changed.friend_count,
                        updated_at: changed.updated_at,
                    })?;
                    e.step(s, handle)?.roster = Some((owner, changed.roster));
                    Ok(built)
                }
            }
        })
    }

    pub fn write_roster(&self, handle: u64) -> Reply {
        self.with_session("writeRoster", |e, s| {
            let accounts = e.accounts().ok_or(EngineError::BadArgument)?;
            let (id, roster) = e
                .step(s, handle)?
                .roster
                .take()
                .ok_or(EngineError::BadArgument)?;
            e.hook("writeRoster");
            file_work();
            roster::write_friends_file(&accounts.join(&id).join(ROSTER_FILE), &roster)
                .map_err(|_| EngineError::Io)?;
            reply::done()
        })
    }

    pub fn merge(
        &self,
        handle: u64,
        id: &str,
        load_previous: bool,
        in_index: bool,
        current: bool,
        now: i64,
    ) -> Reply {
        self.merge_with(handle, id, load_previous, in_index, current, now, false)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn merge_with(
        &self,
        handle: u64,
        id: &str,
        load_previous: bool,
        in_index: bool,
        current: bool,
        now: i64,
        exact: bool,
    ) -> Reply {
        self.with_session("merge", |e, s| {
            checked_id(id)?;
            if exact {
                e.drop_rows(id);
            }
            let parked = e.step(s, handle)?.parked.clone();
            let (previous, unreadable) = if load_previous {
                match e.state_of(s, id, in_index, current)? {
                    Lookup::Known(state, unreadable) => (state, unreadable),
                    Lookup::OnDisk => return Engine::asked(s),
                }
            } else {
                (e.resident(id).filter(|_| in_index).map(|r| r.state), false)
            };
            let known = e.resident(id).filter(|_| in_index).and_then(|r| r.rows);
            let indexing = if exact {
                Indexing::Off
            } else {
                Indexing::On(known.as_deref())
            };
            let elsewhere = e.battle_bytes(s, id).saturating_add(e.roster_bytes(s, id));
            let (merged, rows) = merge::merge_indexed(
                previous.as_ref(),
                indexing,
                &parked.parsed,
                &parked.path,
                now,
                elsewhere,
                e.limits.account,
            );
            let rows = rows.map(Arc::new);
            let mut result = merged.result;
            if let Merge::Changed(next) = &result {
                let total = next
                    .table_bytes()
                    .saturating_add(elsewhere)
                    .saturating_add(e.end_bytes(s, id, Some(next)))
                    .saturating_add(s.outside.held_bytes(id, Some(next)));
                if total > e.limits.account {
                    result = Merge::Failure(MergeFailure::TooLarge);
                }
            }
            let new_login = merged.new_login && !matches!(result, Merge::Failure(_));
            let next = match &result {
                Merge::Changed(next) => Some(next.clone()),
                Merge::Unchanged => previous.clone(),
                _ => None,
            };
            let applied = if matches!(result, Merge::Failure(_)) {
                None
            } else {
                Some(Arc::new(Applied {
                    id: owned(id)?,
                    previous: previous.clone(),
                    next,
                    new_login,
                }))
            };
            let pending = match &result {
                Merge::Changed(next) => Some((e.reserve(id)?, next.clone())),
                _ => None,
            };
            let built = reply::merged(&Merged {
                result: &result,
                new_login,
                previous_unreadable: unreadable,
                generation: pending.as_ref().map(|(p, _)| p.generation),
                now,
                period_accounts: &s.outside,
            })?;
            match (pending, &result, previous.as_ref()) {
                (Some((pending, next)), _, _) => e.commit(pending, next, rows)?,
                (None, Merge::Unchanged, Some(previous)) => e.attach(id, previous, rows),
                _ => {}
            }
            e.hook("merge");
            if let Some(step) = s.step.as_mut() {
                step.applied = applied;
            }
            Ok(built)
        })
    }

    pub fn run(&self, handle: u64, server: Option<&str>, now: i64) -> Reply {
        self.with_session("run", |e, s| {
            let (parked, applied) = e.applied(s, handle)?;
            let responded = s.run.respond(
                &parked.path,
                server,
                &parked.parsed,
                applied.previous.as_ref(),
                applied.next.as_ref(),
                &applied.id,
                now,
            );
            e.hook("run");
            reply::ran(&responded, &s.run)
        })
    }

    pub fn outside(
        &self,
        handle: u64,
        server: Option<&str>,
        servers: &Servers,
        now: i64,
        period_id: &str,
    ) -> Reply {
        self.with_session("outside", |e, s| {
            let (parked, applied) = e.applied(s, handle)?;
            let outcome = s.outside.collect(&Collect {
                path: &parked.path,
                server,
                account: &applied.id,
                previous: applied.previous.as_deref(),
                next: applied.next.as_deref(),
                new_login: applied.new_login,
                servers,
                now,
                period_id,
            });
            e.hook("outside");
            e.activate(s, outcome)
        })
    }

    pub fn effect(&self, index: usize) -> Reply {
        self.with_session("effect", |e, s| {
            let outcome = s.outcome.as_ref().ok_or(EngineError::BadArgument)?;
            let work = match outcome.effects.get(index) {
                Some(Effect::WritePeriod { account, pending }) => PeriodWork::Write(
                    s.outside
                        .period_path(account)
                        .ok_or(EngineError::BadArgument)?,
                    pending.clone(),
                ),
                Some(Effect::DeletePeriod { account }) => PeriodWork::Delete(
                    s.outside
                        .period_path(account)
                        .ok_or(EngineError::BadArgument)?,
                ),
                _ => return Err(EngineError::BadArgument),
            };
            e.hook("effect");
            file_work();
            let done = match &work {
                PeriodWork::Write(path, pending) => write_period_file(path, pending),
                PeriodWork::Delete(path) => delete_period_file(path),
            };
            done.map_err(|_| EngineError::Io)?;
            reply::done()
        })
    }

    pub fn stopped_at(&self, index: usize) -> Reply {
        self.with_session("stoppedAt", |e, s| {
            let mut outcome = s.outcome.take().ok_or(EngineError::BadArgument)?;
            let stopped = s.outside.stopped_at(&mut outcome, index);
            let used = outcome.period_id_used;
            s.outcome = Some(outcome);
            e.hook("stoppedAt");
            reply::stopped(stopped.is_ok(), used)
        })
    }

    pub fn outside_load(&self, ids: &[String]) -> Reply {
        self.with_session("outsideLoad", |e, s| {
            let accounts = e.accounts().ok_or(EngineError::BadArgument)?;
            s.restores = Vec::new();
            file_work();
            let loaded = s.outside.load(&accounts, ids);
            e.hook("outsideLoad");
            let built = reply::loaded(&loaded.outcome, &loaded.restores, loaded.warnings.len());
            s.restores = loaded.restores;
            s.outcome = Some(loaded.outcome);
            built
        })
    }

    pub fn restore(&self, index: usize, summary_time: i64, current: bool) -> Reply {
        self.with_session("restore", |e, s| {
            let restore = s.restores.get(index).ok_or(EngineError::BadArgument)?;
            if !restore.applies(summary_time) {
                return reply::restored(&Restored::NotApplied);
            }
            let account = owned(&restore.account)?;
            let (state, unreadable) = match e.state_of(s, &account, true, current)? {
                Lookup::Known(state, unreadable) => (state, unreadable),
                Lookup::OnDisk => return Engine::asked(s),
            };
            let Some(state) = state else {
                return reply::restored(&Restored::NoState { unreadable });
            };
            let restore = s.restores.get(index).ok_or(EngineError::BadArgument)?;
            let restored = crate::outside::restore_resource_baseline(
                &state,
                summary_time,
                &restore.tables,
                restore.time,
            );
            match restored {
                Ok(None) => reply::restored(&Restored::NotApplied),
                Err(failure) => reply::restored(&Restored::Failed(failure)),
                Ok(Some(next)) => {
                    let next = Arc::new(next);
                    let pending = e.reserve(&account)?;
                    let built = reply::restored(&Restored::Applied {
                        state: &next,
                        generation: pending.generation,
                        time: restore.time,
                    })?;
                    e.commit(pending, next, None)?;
                    e.hook("restore");
                    Ok(built)
                }
            }
        })
    }

    pub fn outside_set_running(&self, value: bool, now: i64) -> Reply {
        self.with_session("outsideSetRunning", |e, s| {
            let outcome = s.outside.set_running(value, now);
            e.hook("outsideSetRunning");
            e.activate(s, outcome)
        })
    }

    pub fn outside_script_start(
        &self,
        battle: bool,
        server: &str,
        servers: &Servers,
        now: i64,
    ) -> Reply {
        self.with_session("outsideScriptStart", |e, s| {
            let outcome = s.outside.script_start(battle, server, servers, now);
            e.hook("outsideScriptStart");
            e.activate(s, outcome)
        })
    }

    pub fn outside_script_end(&self) -> Reply {
        self.with_session("outsideScriptEnd", |e, s| {
            s.outside.script_end();
            e.hook("outsideScriptEnd");
            reply::done()
        })
    }

    pub fn outside_service_stop(&self, now: i64) -> Reply {
        self.with_session("outsideServiceStop", |e, s| {
            let outcome = s.outside.service_stop(now);
            e.hook("outsideServiceStop");
            e.activate(s, outcome)
        })
    }

    pub fn outside_delete(&self, id: &str) -> Reply {
        self.with_session("outsideDelete", |e, s| {
            let outcome = s.outside.delete(id);
            e.hook("outsideDelete");
            e.activate(s, outcome)
        })
    }

    pub fn outside_clear(&self) -> Reply {
        self.with_session("outsideClear", |e, s| {
            let outcome = s.outside.clear();
            e.hook("outsideClear");
            e.activate(s, outcome)
        })
    }

    pub fn outside_delete_entry(&self, entry_id: &Wtf8) -> Reply {
        self.with_session("outsideDeleteEntry", |e, s| {
            let outcome = s.outside.delete_entry(entry_id);
            e.hook("outsideDeleteEntry");
            e.activate(s, outcome)
        })
    }

    pub fn outside_publish(&self) -> Reply {
        self.with_session("outsidePublish", |e, s| {
            let outcome = s.outside.publish();
            e.hook("outsidePublish");
            e.activate(s, outcome)
        })
    }

    pub fn outside_accounts(&self) -> Reply {
        self.with_session("outsideAccounts", |_, s| reply::accounts(&s.outside))
    }

    pub fn run_set_running(&self, value: bool, view: &IndexView) -> Reply {
        self.with_session("runSetRunning", |e, s| {
            let Some((state, unreadable)) = e.run_state(s, view)? else {
                return Engine::asked(s);
            };
            let result = s.run.set_running(value, state.as_ref());
            e.hook("runSetRunning");
            reply::run_call(&RunReply::of(&s.run, result.err(), unreadable))
        })
    }

    pub fn run_start(&self, vpn_running: bool, server: &str, view: &IndexView) -> Reply {
        self.with_session("runStart", |e, s| {
            let current = view.current_of(server);
            let (state, unreadable) = match current {
                Some(id) => match e.state_of(s, id, true, true)? {
                    Lookup::Known(state, unreadable) => (state, unreadable),
                    Lookup::OnDisk => return Engine::asked(s),
                },
                None => (None, false),
            };
            let result = s
                .run
                .start(vpn_running, state.as_ref(), current, Some(server));
            e.hook("runStart");
            reply::run_call(&RunReply::of(&s.run, result.err(), usize::from(unreadable)))
        })
    }

    pub fn run_stop_collection(&self, view: &IndexView) -> Reply {
        self.with_session("runStopCollection", |e, s| {
            let Some((state, unreadable)) = e.run_state(s, view)? else {
                return Engine::asked(s);
            };
            s.run.stop_collection(state.as_ref());
            e.hook("runStopCollection");
            reply::run_call(&RunReply::of(&s.run, None, unreadable))
        })
    }

    pub fn run_finish(&self, view: &IndexView, times_ran: Option<i32>) -> Reply {
        self.finish_run(view, times_ran, None)
    }

    pub fn run_finish_part(
        &self,
        view: &IndexView,
        times_ran: Option<i32>,
        part: FinishPart,
    ) -> Reply {
        self.finish_run(view, times_ran, Some(part))
    }

    fn finish_run(
        &self,
        view: &IndexView,
        times_ran: Option<i32>,
        part: Option<FinishPart>,
    ) -> Reply {
        self.with_session("runFinish", |e, s| {
            let Some((state, unreadable)) = e.run_state(s, view)? else {
                return Engine::asked(s);
            };
            let account = s.run.account_id().map(owned).transpose()?;
            let finished = s.run.finish(state.as_ref());
            e.hook("runFinish");
            match part {
                None => reply::finished(account.as_deref(), finished, times_ran, unreadable),
                Some(part) => {
                    reply::finished_part(account.as_deref(), finished, times_ran, unreadable, part)
                }
            }
        })
    }

    pub fn run_discard(&self) -> Reply {
        self.with_session("runDiscard", |e, s| {
            s.run.discard();
            e.hook("runDiscard");
            reply::done()
        })
    }

    pub fn load_folder(&self, name: &str) -> Reply {
        let _mark = self.mark("loadFolder")?;
        checked_id(name)?;
        let accounts = self.accounts().ok_or(EngineError::BadArgument)?;
        let folder = accounts.join(name);
        let owner = owned(name)?;
        file_work();
        let read = read_state_file(&folder.join(STATE_FILE));
        let roster = match &read {
            ReadState::Loaded(loaded) if legacy::names_folder(&loaded.state, name) => {
                match roster::read_friends_file(&folder.join(ROSTER_FILE)) {
                    ReadRoster::Loaded(roster) => Some((roster.friends.len(), roster.updated_at)),
                    ReadRoster::Unreadable | ReadRoster::TooLarge => None,
                }
            }
            _ => None,
        };
        self.hook("loadFolder");
        let built = reply::done()?;
        let refused = {
            let mut slot = lock(&self.folder);
            let value = FolderRead {
                name: owner,
                read,
                roster,
            };
            if self.released.load(std::sync::atomic::Ordering::SeqCst) {
                Some(value)
            } else {
                let old = slot.replace(value);
                drop(slot);
                drop(old);
                None
            }
        };
        if refused.is_some() {
            drop(refused);
            return Err(EngineError::Unavailable);
        }
        Ok(built)
    }

    pub fn adopt_folder(&self, name: &str, now: i64) -> Reply {
        let _mark = self.mark("adoptFolder")?;
        checked_id(name)?;
        let taken = lock(&self.folder).take();
        let loaded = taken
            .filter(|f| f.name == name)
            .ok_or(EngineError::BadArgument)?;
        let decision = legacy::folder_decision(loaded.read, name, now);
        let roster = match &decision {
            LegacyFolder::List(_) => loaded.roster,
            LegacyFolder::Drop(_) => None,
        };
        self.hook("adoptFolder");
        match decision {
            LegacyFolder::Drop(reason) => reply::folder(&Folder::Dropped(reason)),
            LegacyFolder::List(account) => {
                let built = reply::folder(&Folder::Listed {
                    account: &account,
                    roster,
                })?;
                if account.rewrite {
                    self.keep(name, Arc::new(account.state))?;
                }
                Ok(built)
            }
        }
    }

    pub fn prefetch(&self, id: &str) -> Reply {
        let _mark = self.mark("prefetch")?;
        let (state, unreadable) = match (self.resident(id), self.accounts()) {
            (Some(resident), _) => (Some(resident.state), false),
            (None, None) => (None, false),
            (None, Some(accounts)) => {
                checked_id(id)?;
                file_work();
                match read_state_file(&accounts.join(id).join(STATE_FILE)) {
                    ReadState::Loaded(loaded) => {
                        let state = Arc::new(loaded.state);
                        self.keep(id, state.clone())?;
                        (Some(state), false)
                    }
                    ReadState::Unreadable | ReadState::TooLarge => (None, true),
                }
            }
        };
        self.hook("prefetch");
        reply::prefetched(state.is_some(), unreadable)
    }

    pub fn save_state(&self, id: &str) -> Reply {
        let _mark = self.mark("saveState")?;
        checked_id(id)?;
        let accounts = self.accounts().ok_or(EngineError::BadArgument)?;
        let Some(resident) = self.resident(id) else {
            return reply::saved(None);
        };
        self.hook("saveState");
        file_work();
        crate::state::write_state_file(&accounts.join(id).join(STATE_FILE), &resident.state)
            .map_err(|_| EngineError::Io)?;
        reply::saved(Some(resident.generation))
    }

    pub fn retain(&self, keep: &[String]) -> Reply {
        let _mark = self.mark("retain")?;
        let mut dropped: Vec<Resident> = Vec::new();
        {
            let mut table = lock(&self.table);
            let gone = table
                .states
                .keys()
                .filter(|id| !keep.iter().any(|k| k == *id))
                .count();
            dropped
                .try_reserve_exact(gone)
                .map_err(|_| EngineError::OutOfMemory)?;
            let mut kept: HashMap<String, Resident> = HashMap::new();
            kept.try_reserve(table.states.len().saturating_sub(gone))
                .map_err(|_| EngineError::OutOfMemory)?;
            for (id, resident) in table.states.drain() {
                if keep.contains(&id) {
                    kept.insert(id, resident);
                } else {
                    dropped.push(resident);
                }
            }
            table.states = kept;
        }
        self.hook("retain");
        drop(dropped);
        reply::done()
    }

    pub fn drop_account(&self, id: &str) -> Reply {
        let _mark = self.mark("dropAccount")?;
        let removed = lock(&self.table).states.remove(id);
        self.hook("dropAccount");
        drop(removed);
        reply::done()
    }

    pub fn clear_accounts(&self) -> Reply {
        let _mark = self.mark("clearAccounts")?;
        let removed = std::mem::take(&mut lock(&self.table).states);
        self.hook("clearAccounts");
        drop(removed);
        reply::done()
    }

    pub fn read_summary(&self, id: &str, generation: u64) -> Reply {
        let _mark = self.mark("readSummary")?;
        checked_id(id)?;
        let Some(resident) = self.resident(id).filter(|r| r.generation == generation) else {
            return reply::state(&StateRead::None);
        };
        let state = &resident.state;
        let collection = state.table(b"userSvtCollection").is_some();
        let mut tables = Vec::new();
        tables
            .try_reserve_exact(4)
            .map_err(|_| EngineError::OutOfMemory)?;
        let mut remaining = 8 * 1024 * 1024usize;
        for (name, data) in state.tables() {
            if matches!(
                name.as_slice(),
                b"userGame" | b"userItem" | b"userSvtCollection"
            ) || (collection && name.as_slice() == b"userSvt")
            {
                let Some(left) = remaining.checked_sub(data.len()) else {
                    return reply::state(&StateRead::None);
                };
                remaining = left;
                tables.push((name.clone(), data.clone()));
            }
        }
        let summary = AccountState::new(
            tables,
            Arc::default(),
            None,
            state.snapshot_time(),
            state.last_update_time(),
        );
        reply::state(&StateRead::State(&summary, Some(generation)))
    }

    pub fn read_state(&self, id: &str, known: Option<u64>, disk: bool) -> Reply {
        self.read_state_for(id, known, disk, None)
    }

    pub fn read_event_state(
        &self,
        id: &str,
        known: Option<u64>,
        disk: bool,
        query: EventQuery,
    ) -> Reply {
        self.read_state_for(id, known, disk, Some(query))
    }

    fn read_state_for(
        &self,
        id: &str,
        known: Option<u64>,
        disk: bool,
        query: Option<EventQuery>,
    ) -> Reply {
        let _mark = self.mark("readState")?;
        let encode = |state: &AccountState, generation| match query {
            Some(query) => reply::state(&StateRead::State(&query.select(state)?, generation)),
            None => reply::state(&StateRead::State(state, generation)),
        };
        if let Some(resident) = self.resident(id) {
            self.hook("readState");
            if known == Some(resident.generation) {
                return reply::state(&StateRead::Same(resident.generation));
            }
            return encode(&resident.state, Some(resident.generation));
        }
        if !disk {
            return reply::state(&StateRead::None);
        }
        checked_id(id)?;
        let Some(accounts) = self.accounts() else {
            return reply::state(&StateRead::None);
        };
        file_work();
        let read = read_state_file(&accounts.join(id).join(STATE_FILE));
        self.hook("readState");
        match read {
            ReadState::Loaded(loaded) => encode(&loaded.state, None),
            ReadState::Unreadable | ReadState::TooLarge => reply::state(&StateRead::Unreadable),
        }
    }

    pub fn status(&self) -> Reply {
        let reason = self.unavailable();
        if reason.is_some() {
            self.release_held();
        }
        let table = lock(&self.table);
        let mut resident: Vec<(String, u64)> = Vec::new();
        resident
            .try_reserve_exact(table.states.len())
            .map_err(|_| EngineError::OutOfMemory)?;
        for (id, r) in &table.states {
            resident.push((owned(id)?, r.generation));
        }
        let handles = table.handles.len();
        let waiting = table.waiting;
        drop(table);
        resident.sort();
        reply::status(reason, handles, waiting, &resident)
    }
}

#[cfg(test)]
#[path = "engine/tests.rs"]
mod tests;
