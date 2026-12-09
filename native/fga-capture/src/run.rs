use crate::canon;
use crate::captured::{CapturedBattle, captured_battle};
use crate::gains::{
    BattleFailure, BattleGains, Gained, RUN_LIMIT, RunGains, battle_gains, updated,
};
use crate::response::ParsedResponse;
use crate::rows::{find, first_item, number, object};
use crate::state::AccountState;
use std::sync::Arc;

pub const BATTLE_SETUP_PATH: &str = "battle/setup";
pub const BATTLE_RESULT_PATH: &str = crate::routing::BATTLE_RESULT_PATH;

#[derive(Debug, PartialEq, Eq)]
pub struct Responded {
    pub delivered: Option<Option<CapturedBattle>>,
    pub failure: Option<BattleFailure>,
}

#[derive(Debug)]
pub struct RunSession {
    run_cap: usize,
    start_limit: usize,
    script_active: bool,
    running: bool,
    run: Option<RunGains>,
    end_state: Option<Arc<AccountState>>,
    quest_id: Option<i64>,
    expected_server: Option<String>,
    account_id: Option<String>,
}

impl Default for RunSession {
    fn default() -> RunSession {
        RunSession::new()
    }
}

impl RunSession {
    pub fn new() -> RunSession {
        RunSession::with_run_cap(RUN_LIMIT)
    }

    pub fn with_run_cap(run_cap: usize) -> RunSession {
        RunSession {
            run_cap,
            start_limit: crate::gains::GAINS_LIMIT,
            script_active: false,
            running: false,
            run: None,
            end_state: None,
            quest_id: None,
            expected_server: None,
            account_id: None,
        }
    }

    #[cfg(test)]
    pub(crate) fn set_start_limit(&mut self, limit: usize) {
        self.start_limit = limit;
    }

    pub fn expected_server(&self) -> Option<&str> {
        self.expected_server.as_deref()
    }

    pub fn account_id(&self) -> Option<&str> {
        self.account_id.as_deref()
    }

    pub fn run(&self) -> Option<&RunGains> {
        self.run.as_ref()
    }

    pub fn end_state(&self) -> Option<&Arc<AccountState>> {
        self.end_state.as_ref()
    }

    pub fn quest_id(&self) -> Option<i64> {
        self.quest_id
    }

    pub fn held_bytes(&self) -> usize {
        self.run.as_ref().map_or(0, RunGains::held_bytes)
    }

    pub fn collecting_for(&self, id: &str) -> bool {
        self.script_active && self.running && self.account_id.as_deref() == Some(id)
    }

    pub fn delivers(&self, path: &str, server: Option<&str>, routed_id: &str) -> bool {
        path == BATTLE_RESULT_PATH
            && self.collecting_for(routed_id)
            && (self.expected_server.is_none() || server == self.expected_server.as_deref())
    }

    pub fn start(
        &mut self,
        vpn_running: bool,
        state: Option<&Arc<AccountState>>,
        current_id: Option<&str>,
        server: Option<&str>,
    ) -> Gained<()> {
        self.discard();
        self.script_active = true;
        self.expected_server = server.map(str::to_owned);
        self.account_id = current_id.map(str::to_owned);
        self.set_running(vpn_running, state)
    }

    pub fn set_running(&mut self, value: bool, state: Option<&Arc<AccountState>>) -> Gained<()> {
        self.running = value;
        if self.script_active && value && self.run.is_none() {
            self.run = Some(RunGains::start_within(
                state.map(Arc::as_ref),
                self.start_limit,
            )?);
        }
        if self.script_active && !value {
            self.end_state = state.cloned();
        }
        Ok(())
    }

    #[allow(clippy::too_many_arguments)]
    pub fn collect(
        &mut self,
        path: &str,
        server: Option<&str>,
        parsed: &ParsedResponse,
        previous: Option<&Arc<AccountState>>,
        next: Option<&Arc<AccountState>>,
        routed_id: Option<&str>,
        now: i64,
    ) -> Gained<()> {
        if !self.script_active || !self.running {
            return Ok(());
        }
        if self.expected_server.is_some() && server != self.expected_server.as_deref() {
            return Ok(());
        }
        if self.account_id.is_none() {
            self.account_id = routed_id.map(str::to_owned);
        }
        if self.account_id.as_deref() != routed_id {
            return Ok(());
        }
        if path == BATTLE_SETUP_PATH {
            self.quest_id = setup_quest(parsed)?;
        }
        if path == BATTLE_RESULT_PATH
            && let Some(battle) = battle_gains(parsed, previous.map(Arc::as_ref), now)?
        {
            let battle = BattleGains {
                quest_id: battle.quest_id.or(self.quest_id),
                ..battle
            };
            if let Some(run) = self.run.as_mut() {
                run.add_capped(battle, self.run_cap)?;
            }
        }
        self.end_state = next.cloned();
        Ok(())
    }

    #[allow(clippy::too_many_arguments)]
    pub fn respond(
        &mut self,
        path: &str,
        server: Option<&str>,
        parsed: &ParsedResponse,
        previous: Option<&Arc<AccountState>>,
        next: Option<&Arc<AccountState>>,
        routed_id: &str,
        now: i64,
    ) -> Responded {
        let collected = self.collect(path, server, parsed, previous, next, Some(routed_id), now);
        let mut failure = collected.err();
        let delivered = if self.delivers(path, server, routed_id) {
            match captured_battle(parsed, previous.map(Arc::as_ref)) {
                Ok(battle) => Some(battle),
                Err(e) => {
                    failure = failure.or(Some(e));
                    None
                }
            }
        } else {
            None
        };
        Responded { delivered, failure }
    }

    pub fn finish(&mut self, state: Option<&Arc<AccountState>>) -> Gained<Option<RunGains>> {
        let end = if self.script_active && self.running {
            state.map(Arc::as_ref)
        } else {
            self.end_state.as_deref()
        };
        let result = match &self.run {
            Some(run) => Some(run.finish(end)?),
            None => None,
        };
        self.discard();
        Ok(result)
    }

    pub fn stop_collection(&mut self, state: Option<&Arc<AccountState>>) {
        if self.running {
            self.end_state = state.cloned();
        }
        self.script_active = false;
        self.running = false;
    }

    pub fn discard(&mut self) {
        self.script_active = false;
        self.running = false;
        self.run = None;
        self.end_state = None;
        self.quest_id = None;
        self.expected_server = None;
        self.account_id = None;
    }
}

pub fn setup_quest(parsed: &ParsedResponse) -> Gained<Option<i64>> {
    let updated = updated(parsed);
    for name in [b"userQuest".as_slice(), b"battle", b"userBattle"] {
        let Some(text) = find(updated, name) else {
            continue;
        };
        let Some(row) = first_item(text)?.and_then(object) else {
            continue;
        };
        if let Some(id) = number(canon::member(row, b"questId")?) {
            return Ok(Some(id));
        }
    }
    Ok(None)
}
