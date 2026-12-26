use crate::captured::CapturedBattle;
use crate::engine::{ENGINE_SCHEMA, EngineError, Reply};
use crate::gains::{BattleFailure, Gained, OUTPUT_LIMIT, RunGains};
use crate::legacy::{DropReason, FolderAccount};
use crate::merge::{Merge, MergeFailure};
use crate::outside::{Effect, OpenEntry, Outcome, OutsideFailure, OutsideSession, Restore};
use crate::period::{Fields, long, period_json, string};
use crate::response::ParsedResponse;
use crate::roster::RosterFailure;
use crate::routing::OwnUserId;
use crate::run::{Responded, RunSession};
use crate::state::AccountState;
use crate::summary::{AccountSummary, game_name};
use crate::write::{Count, Sink, Units, Writer, units_text};

type Dyn<'a> = &'a mut dyn Sink;

impl Sink for &mut dyn Sink {
    #[inline]
    fn put(&mut self, bytes: &[u8]) {
        (**self).put(bytes);
    }

    #[inline]
    fn units(&self) -> bool {
        (**self).units()
    }
}

struct Json<F: Fn(&mut Dyn<'_>)>(F);

impl<F: Fn(&mut Dyn<'_>)> Writer for Json<F> {
    fn write<S: Sink>(&self, sink: &mut S) {
        let mut out: &mut dyn Sink = sink;
        (self.0)(&mut out);
    }
}

#[cfg(test)]
thread_local! {
    static REFUSE: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

#[cfg(test)]
pub(crate) fn refuse_next_encode() {
    REFUSE.with(|r| r.set(true));
}

fn encode<F: Fn(&mut Dyn<'_>)>(body: F) -> Reply {
    #[cfg(test)]
    if REFUSE.with(|r| r.replace(false)) {
        return Err(EngineError::OutOfMemory);
    }
    let writer = Json(body);
    let mut count = Units(Count(0));
    writer.write(&mut count);
    let size = usize::try_from(count.0.0).map_err(|_| EngineError::OutOfMemory)?;
    let mut out: Vec<u8> = Vec::new();
    out.try_reserve_exact(size)
        .map_err(|_| EngineError::OutOfMemory)?;
    let mut sink = Units(out);
    writer.write(&mut sink);
    Ok(sink.0)
}

fn open<'s, 'a>(out: &'s mut Dyn<'a>) -> Fields<'s, Dyn<'a>> {
    let mut f = Fields::open(out);
    f.long("schema", i64::from(ENGINE_SCHEMA));
    f
}

fn boolean(out: &mut Dyn<'_>, value: bool) {
    out.put(if value { b"true" } else { b"false" });
}

fn null(out: &mut Dyn<'_>) {
    out.put(b"null");
}

fn size(out: &mut Dyn<'_>, value: usize) {
    long(out, i64::try_from(value).unwrap_or(i64::MAX));
}

fn unit_string(out: &mut Dyn<'_>, bytes: &[u8]) {
    out.put(b"\"");
    units_text(bytes, out);
    out.put(b"\"");
}

fn opt_string(out: &mut Dyn<'_>, value: Option<&str>) {
    match value {
        Some(text) => string(out, text),
        None => null(out),
    }
}

fn battle_failure(failure: BattleFailure) -> &'static str {
    match failure {
        BattleFailure::TooLarge => "tooLarge",
        BattleFailure::OutOfMemory => "outOfMemory",
        BattleFailure::Malformed => "malformed",
    }
}

fn outside_failure(failure: OutsideFailure) -> &'static str {
    match failure {
        OutsideFailure::UnsafeId => "unsafeId",
        OutsideFailure::TooLarge => "tooLarge",
        OutsideFailure::OutOfMemory => "outOfMemory",
    }
}

pub(crate) fn summary_json(out: &mut Dyn<'_>, s: &AccountSummary) {
    let mut f = Fields::open(out);
    string(f.key("masterName"), &s.master_name);
    for (name, value) in [
        ("level", s.level),
        ("ap", s.ap),
        ("apMax", s.ap_max),
        ("carryOverActPoint", s.carry_over_act_point),
        ("stone", s.stone),
        ("freeStone", s.free_stone),
        ("chargeStone", s.charge_stone),
        ("fragments", s.fragments),
        ("goldenApples", s.golden_apples),
        ("silverApples", s.silver_apples),
        ("bronzeApples", s.bronze_apples),
        ("copperApples", s.copper_apples),
        ("bronzeSaplings", s.bronze_saplings),
        ("tickets", s.tickets),
        ("manaPrisms", s.mana_prisms),
        ("rarePrisms", s.rare_prisms),
        ("qp", s.qp),
        ("snapshotTime", s.snapshot_time),
        ("lastUpdateTime", s.last_update_time),
        ("actRecoverAt", s.act_recover_at),
    ] {
        f.long(name, value);
    }
    f.close();
}

fn index_fields(f: &mut Fields<'_, Dyn<'_>>, state: &AccountState, now: i64) {
    match AccountSummary::from(state, now) {
        Ok(summary) => summary_json(f.key("summary"), &summary),
        Err(_) => null(f.key("summary")),
    }
    match game_name(state) {
        Ok(name) => {
            opt_string(f.key("gameName"), name.as_deref());
            boolean(f.key("gameNameMalformed"), false);
        }
        Err(_) => {
            null(f.key("gameName"));
            boolean(f.key("gameNameMalformed"), true);
        }
    }
}

pub(crate) fn battle_json(out: &mut Dyn<'_>, battle: &CapturedBattle) {
    let mut f = Fields::open(out);
    match &battle.drops {
        None => null(f.key("drops")),
        Some(drops) => {
            let out = f.key("drops");
            out.put(b"{");
            for (i, (id, num)) in drops.iter().enumerate() {
                if i > 0 {
                    out.put(b",");
                }
                out.put(b"\"");
                long(out, *id);
                out.put(b"\":");
                long(out, *num);
            }
            out.put(b"}");
        }
    }
    match &battle.bond {
        None => null(f.key("bond")),
        Some(rows) => {
            let out = f.key("bond");
            out.put(b"[");
            for (i, row) in rows.iter().enumerate() {
                if i > 0 {
                    out.put(b",");
                }
                let mut g = Fields::open(out);
                g.long("slot", i64::from(row.slot));
                for (name, value) in [
                    ("svtId", row.svt_id),
                    ("oldRank", row.old_rank.map(i64::from)),
                    ("newRank", row.new_rank.map(i64::from)),
                    ("cap", row.cap.map(i64::from)),
                    ("gained", row.gained),
                    ("initPos", row.init_pos.map(i64::from)),
                ] {
                    match value {
                        Some(v) => g.long(name, v),
                        None => null(g.key(name)),
                    }
                }
                g.close();
            }
            out.put(b"]");
        }
    }
    f.close();
}

fn entry_json(out: &mut Dyn<'_>, entry: &OpenEntry) {
    let mut f = Fields::open(out);
    entry.id.write_json(f.key("id"));
    entry.account_id.write_json(f.key("accountId"));
    f.long("startedAt", entry.started_at);
    f.long("endedAt", entry.ended_at);
    period_json(f.key("period"), &entry.period);
    f.close();
}

fn effect_json(out: &mut Dyn<'_>, effect: &Effect) {
    let mut f = Fields::open(out);
    match effect {
        Effect::Save {
            account,
            unless_state_file,
        } => {
            string(f.key("save"), account);
            boolean(f.key("unlessStateFile"), *unless_state_file);
        }
        Effect::WritePeriod { account, .. } => string(f.key("write"), account),
        Effect::DeletePeriod { account } => string(f.key("delete"), account),
        Effect::HandOver(entry) => entry_json(f.key("handOver"), entry),
        Effect::Publish(entries) => {
            let out = f.key("publish");
            out.put(b"[");
            for (i, entry) in entries.iter().enumerate() {
                if i > 0 {
                    out.put(b",");
                }
                entry_json(out, entry);
            }
            out.put(b"]");
        }
    }
    f.close();
}

fn outcome_fields(f: &mut Fields<'_, Dyn<'_>>, outcome: &Outcome) {
    opt_string(f.key("failure"), outcome.failure.map(outside_failure));
    boolean(f.key("periodIdUsed"), outcome.period_id_used);
    let out = f.key("effects");
    out.put(b"[");
    for (i, effect) in outcome.effects.iter().enumerate() {
        if i > 0 {
            out.put(b",");
        }
        effect_json(out, effect);
    }
    out.put(b"]");
}

pub fn done() -> Reply {
    encode(|out| open(out).close())
}

pub fn parse_handle(reply: &[u8]) -> Option<u64> {
    let rest = reply.strip_prefix(b"{\"schema\":")?;
    let digits = rest.iter().take_while(|b| b.is_ascii_digit()).count();
    let rest = rest.get(digits..)?.strip_prefix(b",\"handle\":")?;
    let digits = rest.iter().take_while(|b| b.is_ascii_digit()).count();
    let number = std::str::from_utf8(rest.get(..digits)?)
        .ok()?
        .parse()
        .ok()?;
    rest.get(digits..)?.first().filter(|b| **b == b',')?;
    Some(number)
}

pub(crate) fn parsed(handle: u64, parsed: &ParsedResponse, view: Option<&[u8]>) -> Reply {
    encode(|out| {
        let mut f = open(out);
        long(f.key("handle"), i64::try_from(handle).unwrap_or(i64::MAX));
        match &parsed.facts.user_id {
            OwnUserId::One(id) => unit_string(f.key("userId"), id),
            OwnUserId::None | OwnUserId::Conflict => null(f.key("userId")),
        }
        boolean(
            f.key("conflict"),
            matches!(parsed.facts.user_id, OwnUserId::Conflict),
        );
        match &parsed.facts.friend_owner {
            Some(owner) => unit_string(f.key("friendOwner"), owner),
            None => null(f.key("friendOwner")),
        }
        boolean(f.key("hasFollowerInfo"), parsed.facts.has_follower_info);
        boolean(f.key("replacesAccount"), parsed.replaces_account);
        match view {
            Some(view) => f.key("view").put(view),
            None => null(f.key("view")),
        }
        f.close();
    })
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Diagnosed {
    Nothing,
    NoFolder,
    Ready,
    Written,
    Failed,
}

pub(crate) fn diagnosed(diagnosed: Diagnosed) -> Reply {
    let name = match diagnosed {
        Diagnosed::Nothing => "nothing",
        Diagnosed::NoFolder => "noFolder",
        Diagnosed::Ready => "ready",
        Diagnosed::Written => "written",
        Diagnosed::Failed => "failed",
    };
    encode(|out| {
        let mut f = open(out);
        string(f.key("diagnostic"), name);
        f.close();
    })
}

pub(crate) enum RosterReply {
    NoChange,
    Changed {
        friend_count: usize,
        updated_at: i64,
    },
    Failure(RosterFailure),
}

pub(crate) fn roster(roster: &RosterReply) -> Reply {
    encode(|out| {
        let mut f = open(out);
        match roster {
            RosterReply::NoChange => string(f.key("roster"), "noChange"),
            RosterReply::Changed {
                friend_count,
                updated_at,
            } => {
                string(f.key("roster"), "changed");
                size(f.key("friendCount"), *friend_count);
                f.long("updatedAt", *updated_at);
            }
            RosterReply::Failure(RosterFailure::TooLarge) => string(f.key("roster"), "tooLarge"),
            RosterReply::Failure(RosterFailure::OutOfMemory) => {
                string(f.key("roster"), "outOfMemory")
            }
        }
        f.close();
    })
}

pub(crate) struct Merged<'a> {
    pub(crate) result: &'a Merge,
    pub(crate) new_login: bool,
    pub(crate) previous_unreadable: bool,
    pub(crate) generation: Option<u64>,
    pub(crate) now: i64,
    pub(crate) period_accounts: &'a OutsideSession,
}

pub(crate) fn merged(merged: &Merged<'_>) -> Reply {
    encode(|out| {
        let mut f = open(out);
        let name = match merged.result {
            Merge::Failure(MergeFailure::Malformed) => "malformed",
            Merge::Failure(MergeFailure::TooLarge) => "tooLarge",
            Merge::Failure(MergeFailure::OutOfMemory) => "outOfMemory",
            Merge::NoState => "noState",
            Merge::Unchanged => "unchanged",
            Merge::Changed(_) => "changed",
        };
        string(f.key("result"), name);
        boolean(f.key("newLogin"), merged.new_login);
        boolean(f.key("previousUnreadable"), merged.previous_unreadable);
        match merged.generation {
            Some(g) => long(f.key("generation"), i64::try_from(g).unwrap_or(i64::MAX)),
            None => null(f.key("generation")),
        }
        if let Merge::Changed(next) = merged.result {
            index_fields(&mut f, next, merged.now);
        }
        let out = f.key("periodAccounts");
        out.put(b"[");
        for (i, account) in merged.period_accounts.accounts().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            string(out, account);
        }
        out.put(b"]");
        f.close();
    })
}

pub(crate) fn ran(responded: &Responded, run: &RunSession) -> Reply {
    encode(|out| {
        let mut f = open(out);
        opt_string(f.key("failure"), responded.failure.map(battle_failure));
        opt_string(f.key("accountId"), run.account_id());
        opt_string(f.key("expectedServer"), run.expected_server());
        boolean(f.key("delivered"), responded.delivered.is_some());
        match &responded.delivered {
            Some(Some(battle)) => battle_json(f.key("battle"), battle),
            _ => null(f.key("battle")),
        }
        f.close();
    })
}

pub(crate) fn outcome(outcome: &Outcome) -> Reply {
    encode(|out| {
        let mut f = open(out);
        outcome_fields(&mut f, outcome);
        f.close();
    })
}

pub(crate) fn loaded(outcome: &Outcome, restores: &[Restore], warnings: usize) -> Reply {
    encode(|out| {
        let mut f = open(out);
        outcome_fields(&mut f, outcome);
        let out = f.key("restores");
        out.put(b"[");
        for (i, restore) in restores.iter().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            let mut g = Fields::open(out);
            string(g.key("account"), &restore.account);
            g.long("time", restore.time);
            g.close();
        }
        out.put(b"]");
        size(f.key("warnings"), warnings);
        f.close();
    })
}

pub(crate) enum Restored<'a> {
    NotApplied,
    NoState {
        unreadable: bool,
    },
    Failed(OutsideFailure),
    Applied {
        state: &'a AccountState,
        generation: u64,
        time: i64,
    },
}

pub(crate) fn restored(restored: &Restored<'_>) -> Reply {
    encode(|out| {
        let mut f = open(out);
        match restored {
            Restored::NotApplied => string(f.key("restore"), "notApplied"),
            Restored::NoState { unreadable } => {
                string(f.key("restore"), "noState");
                boolean(f.key("previousUnreadable"), *unreadable);
            }
            Restored::Failed(failure) => string(f.key("restore"), outside_failure(*failure)),
            Restored::Applied {
                state,
                generation,
                time,
            } => {
                string(f.key("restore"), "restored");
                long(
                    f.key("generation"),
                    i64::try_from(*generation).unwrap_or(i64::MAX),
                );
                index_fields(&mut f, state, *time);
            }
        }
        f.close();
    })
}

pub(crate) fn stopped(ok: bool, period_id_used: bool) -> Reply {
    encode(|out| {
        let mut f = open(out);
        boolean(f.key("ok"), ok);
        boolean(f.key("periodIdUsed"), period_id_used);
        f.close();
    })
}

pub(crate) fn accounts(session: &OutsideSession) -> Reply {
    encode(|out| {
        let mut f = open(out);
        let out = f.key("accounts");
        out.put(b"[");
        for (i, account) in session.accounts().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            string(out, account);
        }
        out.put(b"]");
        f.close();
    })
}

pub(crate) struct RunReply<'a> {
    failure: Option<BattleFailure>,
    account: Option<&'a str>,
    expected_server: Option<&'a str>,
    unreadable: usize,
}

impl<'a> RunReply<'a> {
    pub(crate) fn of(
        run: &'a RunSession,
        failure: Option<BattleFailure>,
        unreadable: usize,
    ) -> RunReply<'a> {
        RunReply {
            failure,
            account: run.account_id(),
            expected_server: run.expected_server(),
            unreadable,
        }
    }
}

pub(crate) fn run_call(call: &RunReply<'_>) -> Reply {
    encode(|out| {
        let mut f = open(out);
        opt_string(f.key("failure"), call.failure.map(battle_failure));
        opt_string(f.key("accountId"), call.account);
        opt_string(f.key("expectedServer"), call.expected_server);
        size(f.key("unreadable"), call.unreadable);
        f.close();
    })
}

pub(crate) struct Finished {
    pub(crate) finished: Vec<u8>,
    pub(crate) gains: Vec<u8>,
    pub(crate) stored: Vec<u8>,
    pub(crate) detail: Vec<u8>,
}

fn finish_texts(run: &RunGains, times_ran: i32) -> Gained<Finished> {
    finish_texts_within(run, times_ran, OUTPUT_LIMIT)
}

pub(crate) fn finish_texts_within(
    run: &RunGains,
    times_ran: i32,
    limit: usize,
) -> Gained<Finished> {
    let counted = run.with_run_count(times_ran)?;
    Ok(Finished {
        finished: run.to_kotlin_json_within(limit)?,
        gains: counted.to_kotlin_json_within(limit)?,
        stored: counted.summarized()?.to_kotlin_json_within(limit)?,
        detail: run.detail_json_within(limit)?,
    })
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FinishPart {
    Finished,
    Gains,
}

fn finish_part_text(run: &RunGains, times_ran: i32, part: FinishPart) -> Gained<Vec<u8>> {
    finish_part_text_within(run, times_ran, part, OUTPUT_LIMIT)
}

pub(crate) fn finish_part_text_within(
    run: &RunGains,
    times_ran: i32,
    part: FinishPart,
    limit: usize,
) -> Gained<Vec<u8>> {
    let counted = run.with_run_count(times_ran)?;
    let text = match part {
        FinishPart::Finished => {
            let text = run.to_kotlin_json_within(limit)?;
            counted.kotlin_json_fits_within(limit)?;
            text
        }
        FinishPart::Gains => {
            run.kotlin_json_fits_within(limit)?;
            counted.to_kotlin_json_within(limit)?
        }
    };
    counted.summarized()?.kotlin_json_fits_within(limit)?;
    Ok(text)
}

type FinishOutcome<T> = (Option<BattleFailure>, bool, Option<T>);

fn finish_outcome<T>(
    finished: Gained<Option<RunGains>>,
    times_ran: Option<i32>,
    texts: impl FnOnce(&RunGains, i32) -> Gained<T>,
) -> FinishOutcome<T> {
    match finished {
        Err(failure) => (Some(failure), false, None),
        Ok(None) => (None, false, None),
        Ok(Some(run)) => match times_ran {
            None => (None, true, None),
            Some(times) => match texts(&run, times) {
                Ok(texts) => (None, true, Some(texts)),
                Err(failure) => (Some(failure), true, None),
            },
        },
    }
}

pub(crate) fn finished_part(
    account: Option<&str>,
    finished: Gained<Option<RunGains>>,
    times_ran: Option<i32>,
    unreadable: usize,
    part: FinishPart,
) -> Reply {
    let (failure, had_run, text) = finish_outcome(finished, times_ran, |run, times| {
        finish_part_text(run, times, part)
    });
    encode(|out| {
        let mut f = open(out);
        opt_string(f.key("failure"), failure.map(battle_failure));
        opt_string(f.key("accountId"), account);
        boolean(f.key("hadRun"), had_run);
        let name = match part {
            FinishPart::Finished => "finished",
            FinishPart::Gains => "gains",
        };
        match &text {
            Some(text) => f.key(name).put(text),
            None => null(f.key(name)),
        }
        size(f.key("unreadable"), unreadable);
        f.close();
    })
}

pub(crate) fn finished(
    account: Option<&str>,
    finished: Gained<Option<RunGains>>,
    times_ran: Option<i32>,
    unreadable: usize,
) -> Reply {
    let (failure, had_run, texts) = finish_outcome(finished, times_ran, finish_texts);
    encode(|out| {
        let mut f = open(out);
        opt_string(f.key("failure"), failure.map(battle_failure));
        opt_string(f.key("accountId"), account);
        boolean(f.key("hadRun"), had_run);
        for name in ["finished", "gains", "stored", "detail"] {
            match &texts {
                Some(t) => f.key(name).put(match name {
                    "finished" => &t.finished,
                    "gains" => &t.gains,
                    "stored" => &t.stored,
                    _ => &t.detail,
                }),
                None => null(f.key(name)),
            }
        }
        size(f.key("unreadable"), unreadable);
        f.close();
    })
}

pub(crate) enum Folder<'a> {
    Dropped(DropReason),
    Listed {
        account: &'a FolderAccount,
        roster: Option<(usize, i64)>,
    },
}

pub(crate) fn folder(folder: &Folder<'_>) -> Reply {
    encode(|out| {
        let mut f = open(out);
        match folder {
            Folder::Dropped(reason) => string(
                f.key("folder"),
                match reason {
                    DropReason::Unreadable => "unreadable",
                    DropReason::TooLarge => "tooLarge",
                    DropReason::IdDiffers => "idDiffers",
                },
            ),
            Folder::Listed { account, roster } => {
                string(f.key("folder"), "listed");
                summary_json(f.key("summary"), &account.summary);
                opt_string(f.key("gameName"), account.game_name.as_deref());
                boolean(f.key("rewrite"), account.rewrite);
                match roster {
                    Some((count, updated_at)) => {
                        size(f.key("friendCount"), *count);
                        f.long("friendUpdatedAt", *updated_at);
                    }
                    None => {
                        null(f.key("friendCount"));
                        f.long("friendUpdatedAt", 0);
                    }
                }
            }
        }
        f.close();
    })
}

pub(crate) fn needs_disk(file: &str, id: &str) -> Reply {
    encode(|out| {
        let mut f = open(out);
        string(f.key("needsDisk"), file);
        string(f.key("id"), id);
        f.close();
    })
}

pub(crate) fn prefetched(loaded: bool, unreadable: bool) -> Reply {
    encode(|out| {
        let mut f = open(out);
        boolean(f.key("loaded"), loaded);
        boolean(f.key("unreadable"), unreadable);
        f.close();
    })
}

pub(crate) fn saved(generation: Option<u64>) -> Reply {
    encode(|out| {
        let mut f = open(out);
        if let Some(generation) = generation {
            string(f.key("saved"), "written");
            if let Ok(value) = i64::try_from(generation) {
                f.long("generation", value);
            }
        } else {
            string(f.key("saved"), "notHeld");
        }
        f.close();
    })
}

pub(crate) enum StateRead<'a> {
    Same(u64),
    None,
    Unreadable,
    State(&'a AccountState, Option<u64>),
}

pub(crate) fn state(read: &StateRead<'_>) -> Reply {
    let StateRead::State(state, generation) = read else {
        return encode(|out| {
            let mut f = open(out);
            match read {
                StateRead::Same(g) => {
                    string(f.key("state"), "same");
                    long(f.key("generation"), i64::try_from(*g).unwrap_or(i64::MAX));
                }
                StateRead::None => string(f.key("state"), "none"),
                _ => string(f.key("state"), "unreadable"),
            }
            f.close();
        });
    };
    let mut header = encode(|out| {
        let mut f = open(out);
        string(
            f.key("state"),
            if generation.is_some() {
                "resident"
            } else {
                "disk"
            },
        );
        match generation {
            Some(g) => long(f.key("generation"), i64::try_from(*g).unwrap_or(i64::MAX)),
            None => null(f.key("generation")),
        }
        f.long("snapshotTime", state.snapshot_time());
        f.long("lastUpdateTime", state.last_update_time());
        match state.server_time() {
            Some(time) => f.key("serverTime").put(time),
            None => null(f.key("serverTime")),
        }
        size(f.key("loginResponse"), state.login_response().len());
        let out = f.key("tables");
        out.put(b"[");
        for (i, (name, text)) in state.tables().iter().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            out.put(b"[\"");
            out.put(name);
            out.put(b"\",");
            size(out, text.len());
            out.put(b"]");
        }
        out.put(b"]");
        f.close();
    })?;
    let body = state
        .tables()
        .iter()
        .map(|(_, text)| text.len())
        .fold(state.login_response().len(), usize::saturating_add)
        .saturating_add(1);
    header
        .try_reserve_exact(body)
        .map_err(|_| EngineError::OutOfMemory)?;
    header.push(b'\n');
    header.extend_from_slice(state.login_response());
    for (_, text) in state.tables() {
        header.extend_from_slice(text);
    }
    Ok(header)
}

pub(crate) fn status(
    reason: Option<&str>,
    handles: usize,
    waiting: usize,
    resident: &[(String, u64)],
) -> Reply {
    encode(|out| {
        let mut f = open(out);
        opt_string(f.key("unavailable"), reason);
        size(f.key("handles"), handles);
        size(f.key("waitingBytes"), waiting);
        let out = f.key("resident");
        out.put(b"[");
        for (i, (id, generation)) in resident.iter().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            out.put(b"[");
            string(out, id);
            out.put(b",");
            long(out, i64::try_from(*generation).unwrap_or(i64::MAX));
            out.put(b"]");
        }
        out.put(b"]");
        f.close();
    })
}
