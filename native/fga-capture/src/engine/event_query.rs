use super::{AccountState, EngineError, mission_rows, name_ids};
use std::sync::Arc;

#[derive(Clone, Copy)]
pub enum EventQuery {
    Info,
    Missions,
    Names,
    MissionProgress,
    NamesKr,
    NamesJp,
    Running,
    RunningMissions,
}

impl EventQuery {
    fn includes(self, key: &[u8]) -> bool {
        match self {
            Self::Running => key != b"userQuest" && Self::Info.includes(key),
            Self::RunningMissions => Self::Info.includes(key) || Self::Missions.includes(key),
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

    pub(super) fn select(self, state: &AccountState) -> Result<AccountState, EngineError> {
        let selected = state.tables().iter().filter(|(key, _)| self.includes(key));
        let mut tables = Vec::new();
        tables
            .try_reserve_exact(selected.clone().count())
            .map_err(|_| EngineError::OutOfMemory)?;
        tables.extend(selected.map(|(name, data)| {
            if matches!(self, Self::MissionProgress | Self::RunningMissions) {
                let column = if matches!(self, Self::RunningMissions)
                    && name.as_slice() == b"userEventMission"
                {
                    b"userEventMissionStamp".as_slice()
                } else {
                    name.as_slice()
                };
                if let Some(packed) = mission_rows::project(column, data) {
                    return packed;
                }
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

#[cfg(test)]
mod tests;
