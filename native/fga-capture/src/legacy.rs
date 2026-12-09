use crate::state::{AccountState, ReadState, STATE_FILE, read_state_file};
use crate::summary::{AccountSummary, game_name, snapshot_id};
use std::path::Path;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DropReason {
    Unreadable,
    TooLarge,
    IdDiffers,
}

#[derive(Debug, PartialEq, Eq)]
pub struct FolderAccount {
    pub state: AccountState,
    pub summary: AccountSummary,
    pub game_name: Option<String>,
    pub rewrite: bool,
}

#[derive(Debug, PartialEq, Eq)]
pub enum LegacyFolder {
    List(Box<FolderAccount>),
    Drop(DropReason),
}

pub fn folder_without_summary(folder: &Path, name: &str, now: i64) -> LegacyFolder {
    folder_decision(read_state_file(&folder.join(STATE_FILE)), name, now)
}

pub fn folder_decision(read: ReadState, name: &str, now: i64) -> LegacyFolder {
    let loaded = match read {
        ReadState::Loaded(loaded) => loaded,
        ReadState::Unreadable => return LegacyFolder::Drop(DropReason::Unreadable),
        ReadState::TooLarge => return LegacyFolder::Drop(DropReason::TooLarge),
    };
    match snapshot_id(&loaded.state) {
        Ok(Some(id)) if id == name => {}
        Ok(_) => return LegacyFolder::Drop(DropReason::IdDiffers),
        Err(_) => return LegacyFolder::Drop(DropReason::Unreadable),
    }
    folder_account(loaded.state, loaded.dropped_other_tables, now)
}

pub fn names_folder(state: &AccountState, name: &str) -> bool {
    matches!(snapshot_id(state), Ok(Some(id)) if id == name)
}

fn folder_account(state: AccountState, rewrite: bool, now: i64) -> LegacyFolder {
    let (Ok(summary), Ok(game)) = (AccountSummary::from(&state, now), game_name(&state)) else {
        return LegacyFolder::Drop(DropReason::Unreadable);
    };
    LegacyFolder::List(Box::new(FolderAccount {
        state,
        summary,
        game_name: game,
        rewrite,
    }))
}
