use crate::state::{AccountState, ReadState, STATE_FILE, read_state_file};
use crate::summary::{AccountSummary, game_name, safe_id, snapshot_id};
use std::path::Path;

#[derive(Debug, PartialEq, Eq)]
pub enum LegacyRoot {
    NotAFile,
    Delete,
    Keep,
    Account { id: String, state: AccountState },
}

pub fn legacy_root(file: &Path) -> LegacyRoot {
    if !file.is_file() {
        return LegacyRoot::NotAFile;
    }
    root_decision(read_state_file(file))
}

pub fn root_decision(read: ReadState) -> LegacyRoot {
    match read {
        ReadState::TooLarge => LegacyRoot::Keep,
        ReadState::Unreadable => LegacyRoot::Delete,
        ReadState::Loaded(loaded) => match snapshot_id(&loaded.state) {
            Ok(Some(id)) if safe_id(&id) => LegacyRoot::Account {
                id,
                state: loaded.state,
            },
            _ => LegacyRoot::Delete,
        },
    }
}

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
    let (Ok(summary), Ok(game)) = (
        AccountSummary::from(&loaded.state, now),
        game_name(&loaded.state),
    ) else {
        return LegacyFolder::Drop(DropReason::Unreadable);
    };
    LegacyFolder::List(Box::new(FolderAccount {
        state: loaded.state,
        summary,
        game_name: game,
        rewrite: loaded.dropped_other_tables,
    }))
}
