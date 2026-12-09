use crate::delta::AccountDelta;
use crate::meter::{Meter, Over};
use crate::period::{
    ChangeSource, Group, LoginBreakdown, OutsidePeriod, game_day, login_breakdown,
    login_friend_points,
};
use crate::period_file::{
    PERIOD_FILE, Pending, PeriodFailure, PeriodLimits, ReadPeriod, read_period_file_with,
};
use crate::response::Text;
use crate::state::{AccountState, ReadOptions, STATE_CAP};
use crate::summary::safe_id;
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
    pub id: String,
    pub account_id: String,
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

#[derive(Debug, Default)]
pub struct Outcome {
    pub effects: Vec<Effect>,
    pub failure: Option<OutsideFailure>,
    pub period_id_used: bool,
    before: Vec<Periods>,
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
}

type Step = Result<(), OutsideFailure>;

fn server_of<'s>(servers: &'s Servers, account: &str) -> Option<&'s str> {
    servers.get(account).map(String::as_str)
}

fn owned(text: &str) -> Result<String, OutsideFailure> {
    let mut out = String::new();
    out.try_reserve_exact(text.len())
        .map_err(|_| OutsideFailure::OutOfMemory)?;
    out.push_str(text);
    Ok(out)
}

fn copy_tables(tables: &[(Text, Text)]) -> Result<Vec<(Text, Text)>, OutsideFailure> {
    let mut out = Vec::new();
    out.try_reserve_exact(tables.len())
        .map_err(|_| OutsideFailure::OutOfMemory)?;
    out.extend(tables.iter().cloned());
    Ok(out)
}

fn baseline_of(state: &AccountState) -> Result<Vec<(Text, Text)>, OutsideFailure> {
    let wanted = state
        .tables()
        .iter()
        .filter(|(n, _)| RESOURCE_TABLES.contains(&n.as_slice()))
        .count();
    let mut out = Vec::new();
    out.try_reserve_exact(wanted)
        .map_err(|_| OutsideFailure::OutOfMemory)?;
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
    restore_resource_baseline_with(
        state,
        summary_last_update_time,
        tables,
        time,
        ReadOptions::default(),
    )
}

pub(crate) fn restore_resource_baseline_with(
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
    let mut next = Vec::new();
    next.try_reserve_exact(kept.saturating_add(added))
        .map_err(|_| OutsideFailure::OutOfMemory)?;
    next.extend(state.tables().iter().filter(|(n, _)| !resource(n)).cloned());
    next.extend(tables.iter().filter(|(n, _)| resource(n)).cloned());
    let restored = state.with_tables(next, time);
    if !restored.fits_read(options) {
        return Err(OutsideFailure::TooLarge);
    }
    Ok(Some(restored))
}

impl Outcome {
    fn emit(&mut self, periods: &Periods, effect: Effect) -> Step {
        let mut snapshot = Vec::new();
        snapshot
            .try_reserve_exact(periods.len())
            .map_err(|_| OutsideFailure::OutOfMemory)?;
        snapshot.extend(periods.iter().cloned());
        self.before
            .try_reserve(1)
            .map_err(|_| OutsideFailure::OutOfMemory)?;
        self.effects
            .try_reserve(1)
            .map_err(|_| OutsideFailure::OutOfMemory)?;
        self.before.push(snapshot);
        self.effects.push(effect);
        Ok(())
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

    pub fn with_limits(limits: PeriodLimits) -> OutsideSession {
        OutsideSession {
            limits,
            periods: Vec::new(),
            directory: None,
            running: false,
            script_active: false,
            script_made: false,
            script_server: None,
        }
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

    pub fn stopped_at(&mut self, outcome: &Outcome, index: usize) {
        if let Some(snapshot) = outcome.before.get(index) {
            self.periods = snapshot.clone();
        }
    }

    pub fn open_entries(&self) -> Result<Vec<OpenEntry>, OutsideFailure> {
        let count = self
            .periods
            .iter()
            .filter(|(_, p)| !p.period.is_empty())
            .count();
        let mut out = Vec::new();
        out.try_reserve_exact(count)
            .map_err(|_| OutsideFailure::OutOfMemory)?;
        for (_, pending) in &self.periods {
            if pending.period.is_empty() {
                continue;
            }
            out.push(OpenEntry {
                id: owned(&pending.id)?,
                account_id: owned(&pending.period.account_id)?,
                started_at: pending.period.started_at.wrapping_mul(1000),
                ended_at: pending.period.ended_at.wrapping_mul(1000),
                period: pending.period.clone(),
            });
        }
        Ok(out)
    }

    fn keep(&mut self, account: &str, pending: Pending) -> Step {
        if !pending.fits_read(self.limits) {
            return Err(OutsideFailure::TooLarge);
        }
        self.set(account, pending)
    }

    fn set(&mut self, account: &str, pending: Pending) -> Step {
        let pending = Arc::new(pending);
        match self.periods.iter_mut().find(|(id, _)| id == account) {
            Some(slot) => slot.1 = pending,
            None => {
                self.periods
                    .try_reserve(1)
                    .map_err(|_| OutsideFailure::OutOfMemory)?;
                self.periods.push((account.to_owned(), pending));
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
        let entries = self.open_entries()?;
        out.emit(&self.periods, Effect::Publish(entries))
    }

    fn persist(&self, account: &str, out: &mut Outcome) -> Step {
        if !self.has_file(account)? {
            return Ok(());
        }
        let Some(pending) = self.pending(account).cloned() else {
            return Ok(());
        };
        out.emit(
            &self.periods,
            Effect::Save {
                account: account.to_owned(),
                unless_state_file: true,
            },
        )?;
        out.emit(
            &self.periods,
            Effect::WritePeriod {
                account: account.to_owned(),
                pending,
            },
        )
    }

    fn remove(&mut self, account: &str, out: &mut Outcome) -> Step {
        if self.has_file(account)? {
            out.emit(
                &self.periods,
                Effect::DeletePeriod {
                    account: account.to_owned(),
                },
            )?;
        }
        self.periods.retain(|(id, _)| id != account);
        self.publish_into(out)
    }

    fn close(&mut self, account: &str, now: i64, out: &mut Outcome) -> Step {
        let Some(pending) = self.pending(account).cloned() else {
            return Ok(());
        };
        let period = if now > pending.period.ended_at {
            let mut m = Meter::new(self.limits.cap);
            let mut copy = pending.period.try_clone(&mut m)?;
            copy.ended_at = now;
            Arc::new(copy)
        } else {
            pending.period.clone()
        };
        out.emit(
            &self.periods,
            Effect::Save {
                account: account.to_owned(),
                unless_state_file: false,
            },
        )?;
        if !period.is_empty() {
            out.emit(
                &self.periods,
                Effect::HandOver(OpenEntry {
                    id: owned(&pending.id)?,
                    account_id: account.to_owned(),
                    started_at: period.started_at.wrapping_mul(1000),
                    ended_at: period.ended_at.wrapping_mul(1000),
                    period,
                }),
            )?;
        }
        self.remove(account, out)
    }

    fn close_where(&mut self, now: i64, out: &mut Outcome, close: impl Fn(&str) -> bool) -> Step {
        let accounts: Vec<String> = self
            .periods
            .iter()
            .filter(|(id, _)| close(id))
            .map(|(id, _)| id.clone())
            .collect();
        for account in accounts {
            self.close(&account, now, out)?;
        }
        Ok(())
    }

    pub fn load(&mut self, accounts_dir: &Path, ids: &[String]) -> LoadOutcome {
        let mut load = LoadOutcome::default();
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
                    load.warnings.push((id.clone(), LoadWarning::Read(failure)));
                    continue;
                }
                ReadPeriod::Loaded(pending) => pending,
            };
            let mut m = Meter::new(self.limits.cap);
            let period = match Arc::try_unwrap(pending.period) {
                Ok(period) => Ok(period),
                Err(shared) => shared.try_clone(&mut m),
            }
            .and_then(|period| period.merge_duplicate_sources_metered(&mut m));
            let period = match period {
                Ok(period) => period,
                Err(over) => {
                    load.warnings
                        .push((id.clone(), LoadWarning::Read(over.into())));
                    continue;
                }
            };
            if period.account_id != *id {
                load.warnings
                    .push((id.clone(), LoadWarning::AccountDiffers));
                continue;
            }
            let restore = if pending.baseline.is_empty() {
                None
            } else {
                match copy_tables(&pending.baseline) {
                    Ok(tables) => Some(Restore {
                        account: id.clone(),
                        tables,
                        time: pending.baseline_time,
                    }),
                    Err(failure) => {
                        load.outcome.failure = Some(failure);
                        return load;
                    }
                }
            };
            let saved = Pending {
                id: pending.id,
                period: Arc::new(period),
                baseline: pending.baseline,
                baseline_time: pending.baseline_time,
            };
            if let Err(failure) = self.set(id, saved) {
                load.outcome.failure = Some(failure);
                return load;
            }
            load.restores.extend(restore);
        }
        let mut outcome = std::mem::take(&mut load.outcome);
        let step = self.publish_into(&mut outcome);
        load.outcome = outcome.finish(step);
        load
    }

    pub fn set_running(&mut self, value: bool, now: i64) -> Outcome {
        self.running = value;
        let mut out = Outcome::default();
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
        self.script_server = Some(server.to_owned());
        self.script_made = true;
        self.script_active = battle;
        let mut out = Outcome::default();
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
        let mut out = Outcome::default();
        let step = self.close_where(now, &mut out, |_| true);
        out.finish(step)
    }

    pub fn delete(&mut self, account: &str) -> Outcome {
        let mut out = Outcome::default();
        let step = self.remove(account, &mut out);
        out.finish(step)
    }

    pub fn clear(&mut self) -> Outcome {
        let mut out = Outcome::default();
        let accounts: Vec<String> = self.periods.iter().map(|(id, _)| id.clone()).collect();
        let mut step = Ok(());
        for account in accounts {
            step = self.remove(&account, &mut out);
            if step.is_err() {
                break;
            }
        }
        out.finish(step)
    }

    pub fn delete_entry(&mut self, entry_id: &str) -> Outcome {
        let account = self
            .periods
            .iter()
            .find(|(_, p)| p.id == entry_id)
            .map(|(id, _)| id.clone());
        match account {
            Some(account) => self.delete(&account),
            None => Outcome::default(),
        }
    }

    pub fn publish(&self) -> Outcome {
        let mut out = Outcome::default();
        let step = self.publish_into(&mut out);
        out.finish(step)
    }

    pub fn collect(&mut self, c: &Collect<'_>) -> Outcome {
        let mut out = Outcome::default();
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
        let mut m = Meter::new(self.limits.cap);
        let delta = AccountDelta::between_metered(&mut m, c.previous, c.next)?;
        let Some(state) = c.next.filter(|_| !delta.is_empty()) else {
            return self.checkpoint(c.account, c.next, out);
        };
        let mut source = ChangeSource::of(c.path);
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
            None => Arc::new(Pending {
                id: c.period_id.to_owned(),
                period: Arc::new(OutsidePeriod::new(c.account, time)),
                baseline: Vec::new(),
                baseline_time: 0,
            }),
        };
        let mut m = Meter::new(self.limits.cap);
        let period = previous
            .period
            .add_metered(&mut m, source, delta, time)?
            .with_login(login)?;
        let next = Pending {
            id: owned(&previous.id)?,
            period: Arc::new(period),
            baseline: baseline_of(state)?,
            baseline_time: state.last_update_time(),
        };
        self.keep(c.account, next)?;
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
        self.keep(
            account,
            Pending {
                id: owned(&pending.id)?,
                period: pending.period.clone(),
                baseline: baseline_of(state)?,
                baseline_time: state.last_update_time(),
            },
        )?;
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
        let closed = session.set_running(false, 5);
        assert!(session.pending("7001").is_none());
        session.stopped_at(&closed, 1);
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
            restore_resource_baseline_with(&current, 10, &checkpoint, 12, tight),
            Err(OutsideFailure::TooLarge)
        );
        let exact = ReadOptions {
            cap: restored.table_bytes(),
            ..ReadOptions::default()
        };
        let again = restore_resource_baseline_with(&current, 10, &checkpoint, 12, exact)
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
}
