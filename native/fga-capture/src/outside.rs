use crate::delta::AccountDelta;
use crate::meter::{Meter, Over};
use crate::period::{
    ChangeSource, Group, LoginBreakdown, OutsidePeriod, game_day, login_breakdown,
    login_friend_points, text_copy,
};
use crate::period_file::{
    PERIOD_FILE, Pending, PeriodFailure, PeriodLimits, ReadPeriod, read_period_file_with,
};
use crate::response::Text;
use crate::state::{AccountState, ReadOptions, STATE_CAP};
use crate::summary::safe_id;
use crate::wtf8::Wtf8;
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;

pub const RESOURCE_TABLES: [&[u8]; 6] = [
    b"userGame",
    b"tblUserGame",
    b"userItem",
    b"userSvt",
    b"userSvtStorage",
    b"userCommandCode",
];

const ALWAYS_RESTORED: [&[u8]; 3] = [b"userGame", b"tblUserGame", b"userItem"];

pub type Servers = HashMap<String, String>;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OpenEntry {
    pub id: Wtf8,
    pub account_id: Wtf8,
    pub started_at: i64,
    pub ended_at: i64,
    pub period: Arc<OutsidePeriod>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Effect {
    Save {
        account: String,
        unless_state_file: bool,
    },
    WritePeriod {
        account: String,
        pending: Arc<Pending>,
    },
    DeletePeriod {
        account: String,
    },
    HandOver(OpenEntry),
    Publish(Vec<OpenEntry>),
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum OutsideFailure {
    UnsafeId,
    TooLarge,
    OutOfMemory,
}

impl From<Over> for OutsideFailure {
    fn from(over: Over) -> OutsideFailure {
        match over {
            Over::TooLarge => OutsideFailure::TooLarge,
            Over::OutOfMemory => OutsideFailure::OutOfMemory,
        }
    }
}

type Periods = Vec<(String, Arc<Pending>)>;

#[derive(Debug)]
enum Undo {
    Replaced {
        at: usize,
        old: Arc<Pending>,
    },
    Pushed,
    Removed {
        at: usize,
        entry: (String, Arc<Pending>),
    },
}

#[derive(Debug)]
pub struct Outcome {
    pub effects: Vec<Effect>,
    pub failure: Option<OutsideFailure>,
    pub period_id_used: bool,
    marks: Vec<usize>,
    undo: Vec<Undo>,
    meter: Meter,
}

impl Outcome {
    pub fn pushed(&self) -> usize {
        self.undo
            .iter()
            .filter(|u| matches!(u, Undo::Pushed))
            .count()
    }
}

impl Default for Outcome {
    fn default() -> Outcome {
        Outcome::with(Meter::new(STATE_CAP))
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Restore {
    pub account: String,
    pub tables: Vec<(Text, Text)>,
    pub time: i64,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LoadWarning {
    Read(PeriodFailure),
    AccountDiffers,
}

#[derive(Debug, Default)]
pub struct LoadOutcome {
    pub outcome: Outcome,
    pub restores: Vec<Restore>,
    pub warnings: Vec<(String, LoadWarning)>,
}

impl LoadOutcome {
    fn warn(&mut self, id: &str, warning: LoadWarning) -> Step {
        let id = self.outcome.text(id)?;
        self.outcome.meter.push(&mut self.warnings, (id, warning))?;
        Ok(())
    }
}

pub struct Collect<'a> {
    pub path: &'a str,
    pub server: Option<&'a str>,
    pub account: &'a str,
    pub previous: Option<&'a AccountState>,
    pub next: Option<&'a AccountState>,
    pub new_login: bool,
    pub servers: &'a Servers,
    pub now: i64,
    pub period_id: &'a str,
}

#[derive(Debug)]
pub struct OutsideSession {
    limits: PeriodLimits,
    periods: Periods,
    directory: Option<PathBuf>,
    running: bool,
    script_active: bool,
    script_made: bool,
    script_server: Option<String>,
    #[cfg(test)]
    refuse_at: Option<usize>,
}

type Step = Result<(), OutsideFailure>;

struct LoadedPeriod {
    period_id: Wtf8,
    period: OutsidePeriod,
    baseline: Vec<(Text, Text)>,
    baseline_time: i64,
}

fn server_of<'s>(servers: &'s Servers, account: &str) -> Option<&'s str> {
    servers.get(account).map(String::as_str)
}

fn copy_tables(m: &mut Meter, tables: &[(Text, Text)]) -> Result<Vec<(Text, Text)>, Over> {
    let mut out = m.exact(tables.len())?;
    out.extend(tables.iter().cloned());
    Ok(out)
}

fn baseline_of(m: &mut Meter, state: &AccountState) -> Result<Vec<(Text, Text)>, Over> {
    let wanted = state
        .tables()
        .iter()
        .filter(|(n, _)| RESOURCE_TABLES.contains(&n.as_slice()))
        .count();
    let mut out = m.exact(wanted)?;
    out.extend(
        state
            .tables()
            .iter()
            .filter(|(n, _)| RESOURCE_TABLES.contains(&n.as_slice()))
            .cloned(),
    );
    Ok(out)
}

fn restores(summary_last_update_time: i64, time: i64) -> bool {
    summary_last_update_time <= time
}

impl Restore {
    pub fn applies(&self, summary_last_update_time: i64) -> bool {
        restores(summary_last_update_time, self.time)
    }
}

pub fn restore_resource_baseline(
    state: &AccountState,
    summary_last_update_time: i64,
    tables: &[(Text, Text)],
    time: i64,
) -> Result<Option<AccountState>, OutsideFailure> {
    let options = ReadOptions::default();
    let mut m = Meter::new(options.cap);
    restore_resource_baseline_with(
        &mut m,
        state,
        summary_last_update_time,
        tables,
        time,
        options,
    )
}

pub(crate) fn restore_resource_baseline_with(
    m: &mut Meter,
    state: &AccountState,
    summary_last_update_time: i64,
    tables: &[(Text, Text)],
    time: i64,
    options: ReadOptions,
) -> Result<Option<AccountState>, OutsideFailure> {
    if !restores(summary_last_update_time, time) {
        return Ok(None);
    }
    let resource = |name: &[u8]| {
        ALWAYS_RESTORED.contains(&name)
            || (RESOURCE_TABLES.contains(&name) && tables.iter().any(|(n, _)| n.as_slice() == name))
    };
    let kept = state.tables().iter().filter(|(n, _)| !resource(n)).count();
    let added = tables.iter().filter(|(n, _)| resource(n)).count();
    let mut next = m.exact(kept.saturating_add(added))?;
    next.extend(state.tables().iter().filter(|(n, _)| !resource(n)).cloned());
    next.extend(tables.iter().filter(|(n, _)| resource(n)).cloned());
    let restored = state.with_tables(next, time);
    if !restored.fits_read(options) {
        return Err(OutsideFailure::TooLarge);
    }
    Ok(Some(restored))
}

impl Outcome {
    fn with(meter: Meter) -> Outcome {
        Outcome {
            effects: Vec::new(),
            failure: None,
            period_id_used: false,
            marks: Vec::new(),
            undo: Vec::new(),
            meter,
        }
    }

    fn emit(&mut self, effect: Effect) -> Step {
        self.meter.push(&mut self.marks, self.undo.len())?;
        self.meter.push(&mut self.effects, effect)?;
        Ok(())
    }

    fn text(&mut self, text: &str) -> Result<String, OutsideFailure> {
        Ok(text_copy(&mut self.meter, text)?)
    }

    fn room(&mut self) -> Step {
        Ok(self.meter.reserve(&mut self.undo, 1)?)
    }

    fn finish(mut self, step: Step) -> Outcome {
        if let Err(failure) = step {
            self.failure = Some(failure);
        }
        self
    }
}

impl Default for OutsideSession {
    fn default() -> OutsideSession {
        OutsideSession::new()
    }
}

impl OutsideSession {
    pub fn new() -> OutsideSession {
        OutsideSession::with_cap(STATE_CAP)
    }

    pub fn with_cap(cap: usize) -> OutsideSession {
        OutsideSession::with_limits(PeriodLimits {
            cap,
            ..PeriodLimits::default()
        })
    }

    fn outcome(&self) -> Outcome {
        Outcome::with(self.meter())
    }

    #[cfg(not(test))]
    fn meter(&self) -> Meter {
        Meter::new(self.limits.cap)
    }

    #[cfg(test)]
    fn meter(&self) -> Meter {
        Meter::refusing_at(self.limits.cap, self.refuse_at)
    }

    pub fn with_limits(limits: PeriodLimits) -> OutsideSession {
        OutsideSession {
            limits,
            periods: Vec::new(),
            directory: None,
            running: false,
            script_active: false,
            script_made: false,
            script_server: None,
            #[cfg(test)]
            refuse_at: None,
        }
    }

    #[cfg(test)]
    pub(crate) fn refuse_at(&mut self, allocation: Option<usize>) {
        self.refuse_at = allocation;
    }

    #[cfg(test)]
    pub(crate) fn shrink_periods(&mut self) {
        self.periods.shrink_to_fit();
    }

    pub fn directory(&self) -> Option<&Path> {
        self.directory.as_deref()
    }

    pub fn period_path(&self, account: &str) -> Option<PathBuf> {
        self.directory
            .as_ref()
            .map(|d| d.join(account).join(PERIOD_FILE))
    }

    pub fn accounts(&self) -> impl Iterator<Item = &str> {
        self.periods.iter().map(|(id, _)| id.as_str())
    }

    pub fn pending(&self, account: &str) -> Option<&Arc<Pending>> {
        self.periods
            .iter()
            .find(|(id, _)| id == account)
            .map(|(_, p)| p)
    }

    pub fn running(&self) -> bool {
        self.running
    }

    pub fn held_bytes(&self, account: &str, state: Option<&AccountState>) -> usize {
        let Some(pending) = self.pending(account) else {
            return 0;
        };
        let mut held = pending
            .period
            .held_bytes()
            .saturating_add(pending.id.capacity());
        for (name, text) in &pending.baseline {
            let shared = state
                .and_then(|s| s.table(name))
                .is_some_and(|t| Arc::ptr_eq(t, text));
            if !shared {
                held = held.saturating_add(text.len());
            }
        }
        held
    }

    pub fn stopped_at(&mut self, outcome: &mut Outcome, index: usize) -> Step {
        let Some(&mark) = outcome.marks.get(index) else {
            return Ok(());
        };
        while outcome.undo.len() > mark {
            match outcome.undo.pop() {
                Some(Undo::Replaced { at, old }) => {
                    if let Some(slot) = self.periods.get_mut(at) {
                        slot.1 = old;
                    }
                }
                Some(Undo::Pushed) => {
                    self.periods.pop();
                    outcome.period_id_used = false;
                }
                Some(Undo::Removed { at, entry }) => {
                    if let Err(over) = outcome.meter.reserve(&mut self.periods, 1) {
                        outcome.undo.truncate(mark);
                        return Err(over.into());
                    }
                    self.periods.insert(at.min(self.periods.len()), entry);
                }
                None => break,
            }
        }
        Ok(())
    }

    fn entries(&self, m: &mut Meter) -> Result<Vec<OpenEntry>, Over> {
        let count = self
            .periods
            .iter()
            .filter(|(_, p)| !p.period.is_empty())
            .count();
        let mut out = m.exact(count)?;
        for (_, pending) in &self.periods {
            if pending.period.is_empty() {
                continue;
            }
            out.push(OpenEntry {
                id: pending.id.copy(m)?,
                account_id: pending.period.account_id.copy(m)?,
                started_at: pending.period.started_at.wrapping_mul(1000),
                ended_at: pending.period.ended_at.wrapping_mul(1000),
                period: pending.period.clone(),
            });
        }
        Ok(out)
    }

    fn keep(&mut self, account: &str, pending: Pending, out: &mut Outcome) -> Step {
        if !pending.fits_read(self.limits) {
            return Err(OutsideFailure::TooLarge);
        }
        self.set(account, pending, out)
    }

    fn set(&mut self, account: &str, pending: Pending, out: &mut Outcome) -> Step {
        let pending = out.meter.arc(pending)?;
        out.room()?;
        match self.periods.iter().position(|(id, _)| id == account) {
            Some(at) => {
                if let Some(slot) = self.periods.get_mut(at) {
                    let old = std::mem::replace(&mut slot.1, pending);
                    out.undo.push(Undo::Replaced { at, old });
                }
            }
            None => {
                let id = out.text(account)?;
                out.meter.reserve(&mut self.periods, 1)?;
                self.periods.push((id, pending));
                out.undo.push(Undo::Pushed);
            }
        }
        Ok(())
    }

    fn has_file(&self, account: &str) -> Result<bool, OutsideFailure> {
        if self.directory.is_none() {
            return Ok(false);
        }
        if !safe_id(account) {
            return Err(OutsideFailure::UnsafeId);
        }
        Ok(true)
    }

    fn publish_into(&self, out: &mut Outcome) -> Step {
        let entries = self.entries(&mut out.meter)?;
        out.emit(Effect::Publish(entries))
    }

    fn persist(&self, account: &str, out: &mut Outcome) -> Step {
        if !self.has_file(account)? {
            return Ok(());
        }
        let Some(pending) = self.pending(account).cloned() else {
            return Ok(());
        };
        let name = out.text(account)?;
        out.emit(Effect::Save {
            account: name,
            unless_state_file: true,
        })?;
        let name = out.text(account)?;
        out.emit(Effect::WritePeriod {
            account: name,
            pending,
        })
    }

    fn remove(&mut self, account: &str, out: &mut Outcome) -> Step {
        if self.has_file(account)? {
            let name = out.text(account)?;
            out.emit(Effect::DeletePeriod { account: name })?;
        }
        if let Some(at) = self.periods.iter().position(|(id, _)| id == account) {
            out.room()?;
            let entry = self.periods.remove(at);
            out.undo.push(Undo::Removed { at, entry });
        }
        self.publish_into(out)
    }

    fn close(&mut self, account: &str, now: i64, out: &mut Outcome) -> Step {
        let Some(pending) = self.pending(account).cloned() else {
            return Ok(());
        };
        let period = if now > pending.period.ended_at {
            let mut copy = pending.period.try_clone(&mut out.meter)?;
            copy.ended_at = now;
            out.meter.arc(copy)?
        } else {
            pending.period.clone()
        };
        let name = out.text(account)?;
        out.emit(Effect::Save {
            account: name,
            unless_state_file: false,
        })?;
        if !period.is_empty() {
            let id = pending.id.copy(&mut out.meter)?;
            let account_id = Wtf8::copy_str(&mut out.meter, account)?;
            out.emit(Effect::HandOver(OpenEntry {
                id,
                account_id,
                started_at: period.started_at.wrapping_mul(1000),
                ended_at: period.ended_at.wrapping_mul(1000),
                period,
            }))?;
        }
        self.remove(account, out)
    }

    fn gather(
        &self,
        out: &mut Outcome,
        chosen: impl Fn(&str) -> bool,
    ) -> Result<Vec<String>, OutsideFailure> {
        let count = self.periods.iter().filter(|(id, _)| chosen(id)).count();
        let mut accounts = out.meter.exact(count)?;
        for (id, _) in self.periods.iter().filter(|(id, _)| chosen(id)) {
            accounts.push(out.text(id)?);
        }
        Ok(accounts)
    }

    fn close_where(&mut self, now: i64, out: &mut Outcome, close: impl Fn(&str) -> bool) -> Step {
        for account in self.gather(out, close)? {
            self.close(&account, now, out)?;
        }
        Ok(())
    }

    pub fn load(&mut self, accounts_dir: &Path, ids: &[String]) -> LoadOutcome {
        let mut load = LoadOutcome {
            outcome: self.outcome(),
            restores: Vec::new(),
            warnings: Vec::new(),
        };
        self.directory = Some(accounts_dir.to_path_buf());
        for id in ids {
            if !safe_id(id) {
                load.outcome.failure = Some(OutsideFailure::UnsafeId);
                return load;
            }
            let path = accounts_dir.join(id).join(PERIOD_FILE);
            let pending = match read_period_file_with(&path, self.limits) {
                ReadPeriod::Missing => continue,
                ReadPeriod::Failed(failure) => {
                    if let Err(failure) = load.warn(id, LoadWarning::Read(failure)) {
                        load.outcome.failure = Some(failure);
                        return load;
                    }
                    continue;
                }
                ReadPeriod::Loaded(pending) => pending,
            };
            let Pending {
                id: period_id,
                period: shared,
                baseline,
                baseline_time,
            } = pending;
            let m = &mut load.outcome.meter;
            let period = match Arc::try_unwrap(shared) {
                Ok(period) => Ok(period),
                Err(shared) => shared.try_clone(m),
            }
            .and_then(|period| period.merge_duplicate_sources_metered(m));
            let period = match period {
                Ok(period) => period,
                Err(over) => {
                    if let Err(failure) = load.warn(id, LoadWarning::Read(over.into())) {
                        load.outcome.failure = Some(failure);
                        return load;
                    }
                    continue;
                }
            };
            if period.account_id != id.as_str() {
                if let Err(failure) = load.warn(id, LoadWarning::AccountDiffers) {
                    load.outcome.failure = Some(failure);
                    return load;
                }
                continue;
            }
            let loaded = LoadedPeriod {
                period_id,
                period,
                baseline,
                baseline_time,
            };
            if let Err(failure) = self.open_loaded(id, loaded, &mut load) {
                load.outcome.failure = Some(failure);
                return load;
            }
        }
        if let Err(failure) = self.publish_into(&mut load.outcome) {
            load.outcome.failure = Some(failure);
        }
        load
    }

    fn open_loaded(&mut self, id: &str, loaded: LoadedPeriod, load: &mut LoadOutcome) -> Step {
        let restore = if loaded.baseline.is_empty() {
            None
        } else {
            Some(Restore {
                account: load.outcome.text(id)?,
                tables: copy_tables(&mut load.outcome.meter, &loaded.baseline)?,
                time: loaded.baseline_time,
            })
        };
        let saved = Pending {
            id: loaded.period_id,
            period: load.outcome.meter.arc(loaded.period)?,
            baseline: loaded.baseline,
            baseline_time: loaded.baseline_time,
        };
        self.set(id, saved, &mut load.outcome)?;
        if let Some(restore) = restore {
            load.outcome.meter.push(&mut load.restores, restore)?;
        }
        Ok(())
    }

    pub fn set_running(&mut self, value: bool, now: i64) -> Outcome {
        self.running = value;
        let mut out = self.outcome();
        let step = if value {
            Ok(())
        } else {
            self.close_where(now, &mut out, |_| true)
        };
        out.finish(step)
    }

    pub fn script_start(
        &mut self,
        battle: bool,
        server: &str,
        servers: &Servers,
        now: i64,
    ) -> Outcome {
        let mut out = self.outcome();
        let name = match out.text(server) {
            Ok(name) => name,
            Err(failure) => return out.finish(Err(failure)),
        };
        self.script_server = Some(name);
        self.script_made = true;
        self.script_active = battle;
        let step = if battle {
            self.close_where(now, &mut out, |id| {
                server_of(servers, id).unwrap_or(server) == server
            })
        } else {
            Ok(())
        };
        out.finish(step)
    }

    pub fn script_end(&mut self) {
        self.script_active = false;
        self.script_made = false;
        self.script_server = None;
    }

    pub fn service_stop(&mut self, now: i64) -> Outcome {
        self.script_end();
        let mut out = self.outcome();
        let step = self.close_where(now, &mut out, |_| true);
        out.finish(step)
    }

    pub fn delete(&mut self, account: &str) -> Outcome {
        let mut out = self.outcome();
        let step = self.remove(account, &mut out);
        out.finish(step)
    }

    pub fn clear(&mut self) -> Outcome {
        let mut out = self.outcome();
        let step = self.clear_into(&mut out);
        out.finish(step)
    }

    fn clear_into(&mut self, out: &mut Outcome) -> Step {
        for account in self.gather(out, |_| true)? {
            self.remove(&account, out)?;
        }
        Ok(())
    }

    pub fn delete_entry(&mut self, entry_id: &Wtf8) -> Outcome {
        let mut out = self.outcome();
        let step = match self.periods.iter().find(|(_, p)| p.id == *entry_id) {
            Some((id, _)) => match out.text(id) {
                Ok(account) => self.remove(&account, &mut out),
                Err(failure) => Err(failure),
            },
            None => Ok(()),
        };
        out.finish(step)
    }

    pub fn publish(&self) -> Outcome {
        let mut out = self.outcome();
        let step = self.publish_into(&mut out);
        out.finish(step)
    }

    pub fn collect(&mut self, c: &Collect<'_>) -> Outcome {
        let mut out = self.outcome();
        if !self.running {
            return out;
        }
        let step = self.collect_into(c, &mut out);
        out.finish(step)
    }

    fn collect_into(&mut self, c: &Collect<'_>, out: &mut Outcome) -> Step {
        let server = c.server.or_else(|| server_of(c.servers, c.account));
        self.close_where(c.now, out, |id| {
            id != c.account && (server.is_none() || server_of(c.servers, id) == server)
        })?;
        let matches_script =
            self.script_server.is_none() || server == self.script_server.as_deref();
        if self.script_active && matches_script {
            return Ok(());
        }
        if c.path == "login/top" {
            let new_day = self.pending(c.account).is_some_and(|p| {
                game_day(p.period.started_at.wrapping_mul(1000))
                    != game_day(c.now.wrapping_mul(1000))
            });
            if new_day {
                self.close(c.account, c.now, out)?;
            }
            self.checkpoint(c.account, c.next, out)?;
            let Some(state) = c.next.filter(|_| c.new_login) else {
                return Ok(());
            };
            let grant = login_friend_points(state.login_response());
            if grant > 0 {
                let delta = AccountDelta {
                    friend_point: grant,
                    ..AccountDelta::default()
                };
                let login = login_breakdown(state.login_response(), c.now);
                self.record(
                    c,
                    &ChangeSource::new(Group::Login),
                    &delta,
                    login,
                    state,
                    out,
                )?;
            }
            return Ok(());
        }
        let delta = AccountDelta::between_metered(&mut out.meter, c.previous, c.next)?;
        let Some(state) = c.next.filter(|_| !delta.is_empty()) else {
            return self.checkpoint(c.account, c.next, out);
        };
        let mut source = ChangeSource::of_metered(&mut out.meter, c.path)?;
        source.script = self.script_made && matches_script;
        self.record(c, &source, &delta, None, state, out)
    }

    fn record(
        &mut self,
        c: &Collect<'_>,
        source: &ChangeSource,
        delta: &AccountDelta,
        login: Option<LoginBreakdown>,
        state: &AccountState,
        out: &mut Outcome,
    ) -> Step {
        let time = c.now;
        let opens = self.pending(c.account).is_none();
        let previous = match self.pending(c.account) {
            Some(p) => p.clone(),
            None => {
                let mut fresh = OutsidePeriod::new("", time);
                fresh.account_id = Wtf8::copy_str(&mut out.meter, c.account)?;
                let period = out.meter.arc(fresh)?;
                let id = Wtf8::copy_str(&mut out.meter, c.period_id)?;
                out.meter.arc(Pending {
                    id,
                    period,
                    baseline: Vec::new(),
                    baseline_time: 0,
                })?
            }
        };
        let period = previous
            .period
            .add_metered(&mut out.meter, source, delta, time)?
            .with_login_metered(&mut out.meter, login)?;
        let next = Pending {
            id: previous.id.copy(&mut out.meter)?,
            period: out.meter.arc(period)?,
            baseline: baseline_of(&mut out.meter, state)?,
            baseline_time: state.last_update_time(),
        };
        self.keep(c.account, next, out)?;
        out.period_id_used |= opens;
        self.publish_into(out)?;
        self.persist(c.account, out)
    }

    fn checkpoint(
        &mut self,
        account: &str,
        next: Option<&AccountState>,
        out: &mut Outcome,
    ) -> Step {
        let Some(pending) = self.pending(account).cloned() else {
            return Ok(());
        };
        let Some(state) = next else {
            return Ok(());
        };
        let next = Pending {
            id: pending.id.copy(&mut out.meter)?,
            period: pending.period.clone(),
            baseline: baseline_of(&mut out.meter, state)?,
            baseline_time: state.last_update_time(),
        };
        self.keep(account, next, out)?;
        self.persist(account, out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn text(bytes: &str) -> Text {
        Arc::new(bytes.as_bytes().to_vec())
    }

    fn state(items: i64, svts: &str, update: i64) -> AccountState {
        AccountState::new(
            vec![
                (text("userQuest"), text("[]")),
                (
                    text("userItem"),
                    text(&format!(r#"[{{"itemId":100,"num":{items}}}]"#)),
                ),
                (text("userSvt"), text(svts)),
            ],
            text("[]"),
            None,
            1,
            update,
        )
    }

    fn temp(label: &str) -> PathBuf {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "fga-outside-{label}-{}-{nanos}",
            std::process::id()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn open_with(
        session: &mut OutsideSession,
        previous: &AccountState,
        next: &AccountState,
    ) -> Outcome {
        let servers = Servers::from([("7001".to_owned(), "KR".to_owned())]);
        session.collect(&Collect {
            path: "item/recover",
            server: Some("KR"),
            account: "7001",
            previous: Some(previous),
            next: Some(next),
            new_login: false,
            servers: &servers,
            now: 100,
            period_id: "period-1",
        })
    }

    fn kinds(outcome: &Outcome) -> Vec<&'static str> {
        outcome
            .effects
            .iter()
            .map(|e| match e {
                Effect::Save {
                    unless_state_file: true,
                    ..
                } => "save unless state file",
                Effect::Save { .. } => "save",
                Effect::WritePeriod { .. } => "write",
                Effect::DeletePeriod { .. } => "delete",
                Effect::HandOver(_) => "hand over",
                Effect::Publish(_) => "publish",
            })
            .collect()
    }

    #[test]
    fn a_new_period_publishes_then_saves_then_writes_its_file() {
        let dir = temp("order");
        let mut session = OutsideSession::new();
        session.load(&dir, &[]);
        session.set_running(true, 1);
        let outcome = open_with(&mut session, &state(3, "[]", 1), &state(2, "[]", 2));
        assert_eq!(
            kinds(&outcome),
            ["publish", "save unless state file", "write"]
        );
        assert!(outcome.period_id_used && outcome.failure.is_none());
        let closed = session.set_running(false, 200);
        assert_eq!(kinds(&closed), ["save", "hand over", "delete", "publish"]);
        let Some(Effect::HandOver(entry)) = closed.effects.get(1) else {
            panic!("no hand-over");
        };
        assert_eq!((entry.started_at, entry.ended_at), (100_000, 200_000));
        assert!(session.pending("7001").is_none());
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn without_a_directory_nothing_is_saved_written_or_deleted() {
        let mut session = OutsideSession::new();
        session.set_running(true, 1);
        let outcome = open_with(&mut session, &state(3, "[]", 1), &state(2, "[]", 2));
        assert_eq!(kinds(&outcome), ["publish"]);
        assert_eq!(
            kinds(&session.set_running(false, 5)),
            ["save", "hand over", "publish"]
        );
    }

    #[test]
    fn a_failed_effect_puts_the_periods_back_to_where_kotlin_stopped() {
        let mut session = OutsideSession::new();
        session.set_running(true, 1);
        open_with(&mut session, &state(3, "[]", 1), &state(2, "[]", 2));
        let mut closed = session.set_running(false, 5);
        assert!(session.pending("7001").is_none());
        session.stopped_at(&mut closed, 1).unwrap();
        assert!(session.pending("7001").is_some());
        assert_eq!(
            session.pending("7001").map(|p| p.period.ended_at),
            Some(100)
        );
        assert_eq!(
            kinds(&session.set_running(false, 5)),
            ["save", "hand over", "publish"]
        );
    }

    #[test]
    fn an_unsafe_id_fails_before_the_period_is_removed() {
        let dir = temp("unsafe");
        let mut session = OutsideSession::new();
        session.load(&dir, &[]);
        let outcome = session.delete("../x");
        assert_eq!(outcome.failure, Some(OutsideFailure::UnsafeId));
        assert!(outcome.effects.is_empty());
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn an_account_delta_over_the_cap_is_an_outside_failure_that_changes_nothing() {
        let mut session = OutsideSession::with_cap(0);
        session.set_running(true, 1);
        let outcome = open_with(&mut session, &state(3, "[]", 1), &state(2, "[]", 2));
        assert_eq!(outcome.failure, Some(OutsideFailure::TooLarge));
        assert!(outcome.effects.is_empty() && session.pending("7001").is_none());
        let unchanged = open_with(&mut session, &state(3, "[]", 1), &state(3, "[]", 2));
        assert_eq!(unchanged.failure, Some(OutsideFailure::TooLarge));
        assert_eq!(
            OutsideFailure::from(Over::OutOfMemory),
            OutsideFailure::OutOfMemory
        );
    }

    #[test]
    fn the_baseline_shares_the_state_text_and_only_unshared_text_is_held() {
        let mut session = OutsideSession::new();
        session.set_running(true, 1);
        let next = state(2, r#"[{"svtId":10}]"#, 2);
        open_with(&mut session, &state(3, "[]", 1), &next);
        let pending = session.pending("7001").unwrap().clone();
        let names: Vec<&[u8]> = pending.baseline.iter().map(|(n, _)| n.as_slice()).collect();
        assert_eq!(names, [b"userItem".as_slice(), b"userSvt"]);
        for (name, rows) in &pending.baseline {
            assert!(Arc::ptr_eq(next.table(name).unwrap(), rows));
        }
        let shared = session.held_bytes("7001", Some(&next));
        let later = state(1, r#"[{"svtId":10}]"#, 3);
        let unshared = session.held_bytes("7001", Some(&later));
        let baseline: usize = pending.baseline.iter().map(|(_, t)| t.len()).sum();
        assert_eq!(unshared - shared, baseline);
        assert_eq!(session.held_bytes("7002", None), 0);
    }

    #[test]
    fn the_period_id_is_used_only_when_a_period_opens() {
        let mut session = OutsideSession::new();
        session.set_running(true, 1);
        assert!(open_with(&mut session, &state(3, "[]", 1), &state(2, "[]", 2)).period_id_used);
        assert!(!open_with(&mut session, &state(2, "[]", 2), &state(1, "[]", 3)).period_id_used);
        assert!(!open_with(&mut session, &state(1, "[]", 3), &state(1, "[]", 4)).period_id_used);
    }

    #[test]
    fn a_period_that_would_not_read_back_is_too_large_and_changes_nothing() {
        let svts = r#"[{"svtId":10}]"#;
        let first = state(3, svts, 1);
        let opened = state(2, svts, 2);
        let mut free = OutsideSession::new();
        free.set_running(true, 1);
        open_with(&mut free, &first, &opened);
        let written = free.pending("7001").unwrap().to_bytes().unwrap().len() as u64;

        let mut refused = OutsideSession::with_limits(PeriodLimits {
            read_limit: written - 1,
            ..PeriodLimits::default()
        });
        refused.set_running(true, 1);
        let outcome = open_with(&mut refused, &first, &opened);
        assert_eq!(outcome.failure, Some(OutsideFailure::TooLarge));
        assert!(outcome.effects.is_empty() && !outcome.period_id_used);
        assert!(refused.pending("7001").is_none());

        let mut session = OutsideSession::with_limits(PeriodLimits {
            read_limit: written,
            ..PeriodLimits::default()
        });
        session.set_running(true, 1);
        let outcome = open_with(&mut session, &first, &opened);
        assert_eq!(outcome.failure, None);
        assert!(outcome.period_id_used);
        let before = session.pending("7001").unwrap().clone();
        let grown = state(2, r#"[{"svtId":10,"lv":1}]"#, 3);
        let outcome = open_with(&mut session, &opened, &grown);
        assert_eq!(outcome.failure, Some(OutsideFailure::TooLarge));
        assert!(outcome.effects.is_empty());
        assert!(Arc::ptr_eq(session.pending("7001").unwrap(), &before));
        let mut unlimited = OutsideSession::new();
        unlimited.set_running(true, 1);
        open_with(&mut unlimited, &first, &opened);
        let checkpoint = open_with(&mut unlimited, &opened, &grown);
        assert_eq!(checkpoint.failure, None);
        assert!(
            !checkpoint
                .effects
                .iter()
                .any(|e| matches!(e, Effect::HandOver(_)))
        );
        assert!(unlimited.pending("7001").unwrap().to_bytes().unwrap().len() as u64 > written);
    }

    #[test]
    fn a_load_reads_each_period_file_under_the_session_limits() {
        let dir = temp("load-limits");
        let file = dir.join("7001").join(PERIOD_FILE);
        std::fs::create_dir_all(file.parent().unwrap()).unwrap();
        let bytes = br#"{"id":"p","period":{"accountId":"7001","startedAt":1}}"#;
        std::fs::write(&file, bytes).unwrap();
        let ids = ["7001".to_owned()];
        let mut tight = OutsideSession::with_limits(PeriodLimits {
            read_limit: bytes.len() as u64 - 1,
            ..PeriodLimits::default()
        });
        let refused = tight.load(&dir, &ids);
        assert_eq!(
            refused.warnings,
            [(
                "7001".to_owned(),
                LoadWarning::Read(PeriodFailure::TooLarge)
            )]
        );
        assert!(tight.pending("7001").is_none());
        let mut session = OutsideSession::new();
        assert!(session.load(&dir, &ids).warnings.is_empty());
        assert!(session.pending("7001").is_some());
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_restore_that_would_not_read_back_is_too_large() {
        let current = state(5, r#"[{"svtId":10}]"#, 10);
        let rows = vec![r#"{"itemId":100,"num":1}"#; 50].join(",");
        let checkpoint = vec![(text("userItem"), text(&format!("[{rows}]")))];
        let restored = restore_resource_baseline(&current, 10, &checkpoint, 12)
            .unwrap()
            .unwrap();
        let tight = ReadOptions {
            cap: restored.table_bytes() - 1,
            ..ReadOptions::default()
        };
        assert!(current.fits_read(tight));
        assert_eq!(
            restore_resource_baseline_with(
                &mut Meter::new(STATE_CAP),
                &current,
                10,
                &checkpoint,
                12,
                tight
            ),
            Err(OutsideFailure::TooLarge)
        );
        let exact = ReadOptions {
            cap: restored.table_bytes(),
            ..ReadOptions::default()
        };
        let again = restore_resource_baseline_with(
            &mut Meter::new(STATE_CAP),
            &current,
            10,
            &checkpoint,
            12,
            exact,
        )
        .unwrap()
        .unwrap();
        assert_eq!(again.tables(), restored.tables());
    }

    #[test]
    fn a_restore_moves_the_resources_to_the_end_and_keeps_cards_the_checkpoint_lacks() {
        let current = state(5, r#"[{"svtId":10}]"#, 10);
        let checkpoint = vec![
            (text("userItem"), text("[]")),
            (text("userQuest"), text("[1]")),
        ];
        let restored = restore_resource_baseline(&current, 10, &checkpoint, 12)
            .unwrap()
            .unwrap();
        let names: Vec<&[u8]> = restored
            .tables()
            .iter()
            .map(|(n, _)| n.as_slice())
            .collect();
        assert_eq!(names, [b"userQuest".as_slice(), b"userSvt", b"userItem"]);
        assert_eq!(restored.last_update_time(), 12);
        assert_eq!(
            restore_resource_baseline(&current, 13, &checkpoint, 12),
            Ok(None)
        );
        let restore = Restore {
            account: "7001".into(),
            tables: checkpoint,
            time: 12,
        };
        assert!(restore.applies(12) && !restore.applies(13));
    }

    fn login_state(items: i64, update: i64) -> AccountState {
        AccountState::new(
            vec![(
                text("userItem"),
                text(&format!(r#"[{{"itemId":100,"num":{items}}}]"#)),
            )],
            text(r#"[{"nid":"login","resCode":"00","success":{"addFriendPoint":30}}]"#),
            None,
            1,
            update,
        )
    }

    fn servers_of(pairs: &[(&str, &str)]) -> Servers {
        pairs
            .iter()
            .map(|(a, s)| ((*a).to_owned(), (*s).to_owned()))
            .collect()
    }

    struct Response<'a> {
        account: &'a str,
        server: &'a str,
        servers: &'a [(&'a str, &'a str)],
        path: &'a str,
        new_login: bool,
        now: i64,
        period_id: &'a str,
    }

    fn respond(
        session: &mut OutsideSession,
        r: &Response<'_>,
        previous: &AccountState,
        next: &AccountState,
    ) -> Outcome {
        let servers = servers_of(r.servers);
        session.collect(&Collect {
            path: r.path,
            server: Some(r.server),
            account: r.account,
            previous: Some(previous),
            next: Some(next),
            new_login: r.new_login,
            servers: &servers,
            now: r.now,
            period_id: r.period_id,
        })
    }

    const APART: [(&str, &str); 2] = [("7001", "KR"), ("7002", "JP")];
    const TOGETHER: [(&str, &str); 2] = [("7001", "KR"), ("7002", "KR")];

    fn item(
        account: &'static str,
        server: &'static str,
        servers: &'static [(&'static str, &'static str)],
        now: i64,
        period_id: &'static str,
    ) -> Response<'static> {
        Response {
            account,
            server,
            servers,
            path: "item/recover",
            new_login: false,
            now,
            period_id,
        }
    }

    fn two_open(dir: &Path) -> OutsideSession {
        let mut session = OutsideSession::new();
        session.load(dir, &[]);
        session.set_running(true, 1);
        let first = item("7001", "KR", &APART, 100, "period-1");
        respond(&mut session, &first, &state(3, "[]", 1), &state(2, "[]", 2));
        let second = item("7002", "JP", &APART, 101, "period-2");
        respond(
            &mut session,
            &second,
            &state(3, "[]", 1),
            &state(2, "[]", 2),
        );
        session
    }

    fn moved(session: &mut OutsideSession) -> Outcome {
        let r = item("7002", "KR", &TOGETHER, 102, "period-3");
        respond(session, &r, &state(2, "[]", 2), &state(1, "[]", 3))
    }

    #[test]
    fn stopping_at_any_effect_leaves_the_periods_kotlin_held_there() {
        let dir = temp("undo");
        let reference = moved(&mut two_open(&dir));
        assert_eq!(
            kinds(&reference),
            [
                "save",
                "hand over",
                "delete",
                "publish",
                "publish",
                "save unless state file",
                "write"
            ]
        );
        for k in 0..reference.effects.len() {
            let mut session = two_open(&dir);
            let first = session.pending("7001").cloned().unwrap();
            let second = session.pending("7002").cloned().unwrap();
            let mut out = moved(&mut session);
            session.stopped_at(&mut out, k).unwrap();
            let ids: Vec<&str> = session.accounts().collect();
            if k < 3 {
                assert_eq!(ids, ["7001", "7002"], "effect {k}");
                assert!(Arc::ptr_eq(session.pending("7001").unwrap(), &first));
            } else {
                assert_eq!(ids, ["7002"], "effect {k}");
            }
            assert_eq!(
                Arc::ptr_eq(session.pending("7002").unwrap(), &second),
                k < 4,
                "effect {k}"
            );
        }
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_refused_keep_keeps_the_closes_before_it_and_leaves_its_own_account() {
        let dir = temp("refused-keep");
        let mut session = OutsideSession::with_limits(PeriodLimits {
            read_limit: 4_000,
            ..PeriodLimits::default()
        });
        session.load(&dir, &[]);
        session.set_running(true, 1);
        let first = item("7001", "KR", &TOGETHER, 100, "period-1");
        respond(&mut session, &first, &state(3, "[]", 1), &state(2, "[]", 2));
        let held = session.pending("7001").cloned().unwrap();
        let cards = (0..400)
            .map(|i| format!(r#"{{"svtId":{i}}}"#))
            .collect::<Vec<_>>()
            .join(",");
        let cards = format!("[{cards}]");
        let second = item("7002", "KR", &TOGETHER, 101, "period-2");
        let out = respond(
            &mut session,
            &second,
            &state(3, &cards, 1),
            &state(2, &cards, 2),
        );
        assert_eq!(out.failure, Some(OutsideFailure::TooLarge));
        assert!(!out.period_id_used);
        assert_eq!(kinds(&out), ["save", "hand over", "delete", "publish"]);
        let Some(Effect::HandOver(entry)) = out.effects.get(1) else {
            panic!("no hand-over");
        };
        assert_eq!(entry.id, held.id);
        assert_eq!((entry.started_at, entry.ended_at), (100_000, 101_000));
        assert!(session.pending("7001").is_none());
        assert!(session.pending("7002").is_none());
        assert_eq!(session.accounts().count(), 0);
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_refused_undo_stops_at_the_removal_it_could_not_put_back_and_drops_the_rest() {
        let dir = temp("refused-undo");
        let mut session = two_open(&dir);
        session.refuse_at = Some(33);
        let mut out = session.set_running(false, 200);
        assert_eq!(out.failure, None);
        assert_eq!(
            kinds(&out),
            [
                "save",
                "hand over",
                "delete",
                "publish",
                "save",
                "hand over",
                "delete",
                "publish"
            ]
        );
        session.periods.shrink_to_fit();
        assert_eq!(
            session.stopped_at(&mut out, 1),
            Err(OutsideFailure::OutOfMemory)
        );
        assert_eq!(session.accounts().count(), 0);
        assert!(out.undo.is_empty());
        assert_eq!(session.stopped_at(&mut out, 1), Ok(()));
        assert_eq!(session.accounts().count(), 0);
        session.refuse_at = None;
        let published = session.publish();
        assert_eq!(published.failure, None);
        assert!(
            matches!(published.effects.as_slice(), [Effect::Publish(entries)] if entries.is_empty())
        );
        std::fs::remove_dir_all(dir).unwrap();
    }

    fn allocations(
        setup: &dyn Fn() -> OutsideSession,
        call: &dyn Fn(&mut OutsideSession) -> Outcome,
    ) -> usize {
        let (count, warned) = load_allocations(setup, &|s| LoadOutcome {
            outcome: call(s),
            ..LoadOutcome::default()
        });
        assert_eq!(warned, 0);
        count
    }

    fn load_allocations(
        setup: &dyn Fn() -> OutsideSession,
        call: &dyn Fn(&mut OutsideSession) -> LoadOutcome,
    ) -> (usize, usize) {
        let out = call(&mut setup());
        assert_eq!(out.outcome.failure, None);
        let count = out.outcome.meter.allocations();
        let mut warned = 0;
        for n in 0..count {
            let mut session = setup();
            session.refuse_at = Some(n);
            let refused = call(&mut session);
            if refused.outcome.failure.is_none() {
                assert_eq!(
                    refused.warnings.len(),
                    out.warnings.len() + 1,
                    "allocation {n} of {count}"
                );
                warned += 1;
            } else {
                assert_eq!(
                    refused.outcome.failure,
                    Some(OutsideFailure::OutOfMemory),
                    "allocation {n} of {count}"
                );
            }
        }
        let mut session = setup();
        session.refuse_at = Some(count);
        assert_eq!(call(&mut session).outcome.failure, None);
        (count, warned)
    }

    #[test]
    fn every_allocation_of_a_call_is_counted_and_a_refused_one_is_out_of_memory() {
        let dir = temp("allocations");
        let files = temp("allocations-files");
        for (id, body) in [
            (
                "7001",
                r#"{"id":"p1","period":{"accountId":"7001","startedAt":1,"sources":[{"source":{"group":"Other","path":"odd/path"},"delta":{"qp":1}}]},"resourceBaseline":{"userItem":[{"itemId":100,"num":3}]},"baselineTime":5}"#,
            ),
            (
                "7002",
                r#"{"id":"p2","period":{"accountId":"7999","startedAt":1}}"#,
            ),
            ("7003", "{"),
        ] {
            std::fs::create_dir_all(files.join(id)).unwrap();
            std::fs::write(files.join(id).join(PERIOD_FILE), body).unwrap();
        }
        let ids = ["7001".to_owned(), "7002".to_owned(), "7003".to_owned()];
        let empty = || {
            let mut session = OutsideSession::new();
            session.load(&dir, &[]);
            session.set_running(true, 1);
            session
        };
        let one = || {
            let mut session = empty();
            let first = item("7001", "KR", &APART, 100, "period-1");
            respond(&mut session, &first, &state(3, "[]", 1), &state(2, "[]", 2));
            session
        };
        let two = || two_open(&dir);
        let login = |new_login| Response {
            account: "7001",
            server: "KR",
            servers: &APART,
            path: "login/top",
            new_login,
            now: 103,
            period_id: "period-9",
        };
        let counts = [
            allocations(&empty, &|s| {
                let r = item("7001", "KR", &APART, 100, "period-1");
                respond(s, &r, &state(3, "[]", 1), &state(2, "[]", 2))
            }),
            allocations(&one, &|s| {
                let r = Response {
                    path: "odd/path",
                    ..item("7001", "KR", &APART, 102, "period-9")
                };
                respond(s, &r, &state(2, "[]", 2), &state(1, "[]", 3))
            }),
            allocations(&one, &|s| {
                respond(s, &login(true), &state(2, "[]", 2), &login_state(2, 3))
            }),
            allocations(&one, &|s| {
                respond(s, &login(false), &state(2, "[]", 2), &state(2, "[]", 3))
            }),
            allocations(&two, &moved),
            allocations(&two, &|s| s.set_running(false, 200)),
            {
                let load = |s: &mut OutsideSession| s.load(&files, &ids);
                assert_eq!(load(&mut OutsideSession::new()).warnings.len(), 2);
                let (count, warned) = load_allocations(&OutsideSession::new, &load);
                assert_eq!(warned, 3);
                count
            },
            allocations(&two, &|s| {
                s.script_start(true, "KR", &servers_of(&APART), 200)
            }),
            allocations(&two, &|s| s.delete_entry(&Wtf8::from("period-1"))),
            allocations(&two, &OutsideSession::clear),
            allocations(&two, &|s| s.publish()),
        ];
        assert_eq!(counts, [35, 33, 29, 8, 53, 33, 19, 20, 8, 11, 7]);
        std::fs::remove_dir_all(dir).unwrap();
        std::fs::remove_dir_all(files).unwrap();
    }

    #[test]
    fn a_login_row_is_matched_on_its_canonical_text_without_a_copy() {
        let escaped =
            br#"[{"nid":"log\u0069n","resCode":"\u00300","success":{"addFriendPoint":30}}]"#;
        assert_eq!(login_friend_points(escaped), 30);
        let refused = br#"[{"nid":"login","resCode":"01","success":{"addFriendPoint":30}}]"#;
        assert_eq!(login_friend_points(refused), 0);
    }

    #[test]
    fn a_restore_counts_its_table_list_and_a_refused_one_is_out_of_memory() {
        let current = state(5, r#"[{"svtId":10}]"#, 10);
        let checkpoint = vec![(text("userItem"), text(r#"[{"itemId":100,"num":1}]"#))];
        let options = ReadOptions::default();
        let mut counted = Meter::refusing_at(STATE_CAP, None);
        let restored =
            restore_resource_baseline_with(&mut counted, &current, 10, &checkpoint, 12, options);
        assert!(matches!(restored, Ok(Some(_))));
        assert_eq!(counted.allocations(), 1);
        assert_eq!(counted.used(), 3 * std::mem::size_of::<(Text, Text)>());
        let mut refused = Meter::refusing_at(STATE_CAP, Some(0));
        assert_eq!(
            restore_resource_baseline_with(&mut refused, &current, 10, &checkpoint, 12, options),
            Err(OutsideFailure::OutOfMemory)
        );
    }
}
