use super::*;
use crate::response::Text;

fn account() -> AccountState {
    let input: &[(&[u8], &[u8])] = &[
        (b"userEvent", br#"[{"eventId":7}]"#),
        (
            b"userEventMission",
            br#"[{"missionId":7001,"missionProgressType":3,"updatedAt":99}]"#,
        ),
        (
            b"userEventMissionConditionDetail",
            br#"[{"conditionDetailId":85,"progressNum":2}]"#,
        ),
        (
            b"userQuest",
            br#"[{"questId":31,"clearNum":4,"questPhase":6}]"#,
        ),
        (b"userItem", b"[]"),
        (b"userSvt", b"[]"),
    ];
    AccountState::new(
        input
            .iter()
            .map(|(key, value)| (Arc::new(key.to_vec()), Arc::new(value.to_vec())))
            .collect(),
        Arc::new(b"login".to_vec()),
        Some(Arc::new(b"23".to_vec())),
        11,
        17,
    )
}

fn keys(state: &AccountState) -> Vec<&str> {
    state
        .tables()
        .iter()
        .map(|(key, _)| std::str::from_utf8(key).unwrap())
        .collect()
}

#[test]
fn running_detail_skips_quest_and_condition_tables() {
    let state = account();
    let detail = EventQuery::Running.select(&state).unwrap();
    assert_eq!(keys(&detail), ["userEvent", "userEventMission", "userItem"]);
    assert!(
        EventQuery::Info
            .select(&state)
            .unwrap()
            .table(b"userQuest")
            .is_some()
    );
}

#[test]
fn shared_mission_table_keeps_the_original_timestamps() {
    let state = account();
    let both = EventQuery::RunningMissions.select(&state).unwrap();
    let mut expected = 1_u32.to_le_bytes().to_vec();
    for value in [7001_i64, 3, 99] {
        expected.extend_from_slice(&value.to_le_bytes());
    }
    assert_eq!(
        both.table(b"i64le1.userEventMissionStamp")
            .map(|b| b.as_slice()),
        Some(expected.as_slice())
    );
    assert!(both.table(b"userEventMission").is_none());
    assert!(both.table(b"i64le1.userEventMission").is_none());
    assert!(
        EventQuery::MissionProgress
            .select(&state)
            .unwrap()
            .table(b"i64le1.userEventMission")
            .is_some()
    );
}

#[test]
fn combined_reply_contains_only_requested_tables_and_projects_numeric_rows() {
    let state = account();
    let before = state.clone();
    let both = EventQuery::RunningMissions.select(&state).unwrap();
    assert_eq!(
        keys(&both),
        [
            "userEvent",
            "i64le1.userEventMissionStamp",
            "i64le1.userEventMissionConditionDetail",
            "i64le1.userQuest",
            "userItem",
        ]
    );
    let progress = EventQuery::MissionProgress.select(&state).unwrap();
    for key in [
        b"i64le1.userQuest".as_slice(),
        b"i64le1.userEventMissionConditionDetail",
    ] {
        assert_eq!(both.table(key), progress.table(key));
    }
    assert!(both.login_response().is_empty());
    assert!(both.server_time().is_none());
    assert_eq!((both.snapshot_time(), both.last_update_time()), (11, 17));
    assert_eq!(state, before);
}

#[test]
fn an_unsupported_quest_does_not_discard_the_other_projection() {
    let state = account();
    let mut tables = state.tables().to_vec();
    let odd: Text = Arc::new(br#"[{"questId":31,"clearNum":"4","questPhase":6}]"#.to_vec());
    tables
        .iter_mut()
        .find(|(key, _)| key.as_slice() == b"userQuest")
        .unwrap()
        .1 = odd.clone();
    let both = EventQuery::RunningMissions
        .select(&state.with_tables(tables, 33))
        .unwrap();
    assert_eq!(both.table(b"userQuest"), Some(&odd));
    assert!(both.table(b"i64le1.userQuest").is_none());
    assert!(
        both.table(b"i64le1.userEventMissionConditionDetail")
            .is_some()
    );
    assert_eq!(both.last_update_time(), 33);
}

#[test]
fn an_unrepresentable_timestamp_keeps_the_entire_mission_table() {
    let state = account();
    let mut tables = state.tables().to_vec();
    for tail in [
        r#""100""#,
        "null",
        "9223372036854775808",
        "9.5",
        r#"0,"updatedAt":3"#,
    ] {
        let raw = format!(
            r#"[{{"missionId":7001,"updatedAt":99}},{{"missionId":7002,"updatedAt":{tail}}}]"#
        );
        let original = Arc::new(raw.into_bytes());
        tables
            .iter_mut()
            .find(|(key, _)| key.as_slice() == b"userEventMission")
            .unwrap()
            .1 = original.clone();
        let both = EventQuery::RunningMissions
            .select(&state.with_tables(tables.clone(), 42))
            .unwrap();
        assert_eq!(both.table(b"userEventMission"), Some(&original));
        assert!(both.table(b"i64le1.userEventMissionStamp").is_none());
        assert!(both.table(b"i64le1.userQuest").is_some());
    }
}
