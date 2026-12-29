use super::*;

fn check(table: &[u8], json: &[u8], expected: &[&[i64]]) {
    let (key, bytes) = project(table, json).unwrap();
    assert_eq!(key.as_slice(), [b"i64le1.".as_slice(), table].concat());
    let mut wanted = u32::try_from(expected.len())
        .unwrap()
        .to_le_bytes()
        .to_vec();
    for row in expected {
        for n in *row {
            wanted.extend_from_slice(&n.to_le_bytes());
        }
    }
    assert_eq!(bytes.as_slice(), wanted);
}

#[test]
fn projects_each_table_in_source_order_with_zero_defaults() {
    check(
        b"userEventMission",
        br#"[{"missionProgressType":4,"missionId":11,"userId":"7"},{"missionId":11,"missionProgressType":5},{"missionId":13}]"#,
        &[&[11, 4], &[11, 5], &[13, 0]],
    );
    check(
        b"userEventMissionConditionDetail",
        br#"[{"missionTargetId":1234,"progressNum":-1,"conditionDetailId":3},{"conditionDetailId":3,"progressNum":9000000000}]"#,
        &[&[3, -1], &[3, 9000000000]],
    );
    check(
        b"userQuest",
        br#"[{"questId":-12,"questPhase":7,"clearNum":4},{"clearNum":0,"userId":8},{"questId":123,"clearNum":8}]"#,
        &[&[-12, 4, 7], &[0, 0, 0], &[123, 8, 0]],
    );
    assert!(project(b"userItem", br#"[{"itemId":3,"num":45}]"#).is_none());
}

#[test]
fn falls_back_for_the_whole_table_after_an_unsupported_row() {
    for tail in [
        r#"{"questId":"12","clearNum":5}]"#,
        r#"{"questId":12,"clearNum":null}]"#,
        r#"{"questId":12,"questId":13}]"#,
        r#"{"questId":12,"questPhase":9223372036854775808}]"#,
        r#"{"questId":12,"questPhase":-9223372036854775809}]"#,
        r#"{"questId":12,"questPhase":1e2}]"#,
        r#"{"questId":12,"clearNum":+7}]"#,
        r#"{"questId":12,"clearNum":false}]"#,
        r#"{"questId":12,"questPhase":3.5}]"#,
        r#"{"questId":12,"clearNum":"2","clearNum":4}]"#,
        r#"{"quest\u0049d":12,"clearNum":4}]"#,
        r#"{"questId":12,"clearNum":4,}]"#,
        r#"{"questId":12,"clearNum":4},]"#,
        r#"{"questId":12,"clearNum":4]"#,
        r#"{"questId":12,"clearNum":"#,
        r#"{"questId":12,"extra":[{"id":4}]}]"#,
        "null]",
    ] {
        let table = format!(r#"[{{"questId":1,"clearNum":5,"questPhase":3,"updatedAt":9}},{tail}"#);
        assert!(project(b"userQuest", table.as_bytes()).is_none(), "{tail}");
    }
    assert!(
        project(
            b"userEventMissionConditionDetail",
            br#"[{"conditionDetailId":8,"missionTargetId":"x","progressNum":4}]"#,
        )
        .is_none()
    );
}

#[test]
fn duplicate_selected_fields_do_not_replace_an_earlier_value() {
    let duplicate = br#"[{"missionId":12,"missionProgressType":4,"missionProgressType":5}]"#;
    assert!(project(b"userEventMission", duplicate).is_none());
    check(
        b"userEventMission",
        br#"[{"missionId":12,"missionProgressType":4}]"#,
        &[&[12, 4]],
    );
}

#[test]
fn keeps_empty_and_larger_encodings_raw_and_bounds_the_output() {
    for tiny in [b"[]".as_slice(), b"[{}]", br#"[{"questId":1}]"#] {
        assert!(project(b"userQuest", tiny).is_none());
    }
    let row = r#"{"questId":12,"clearNum":55,"questPhase":3}"#;
    let create = |n| format!("[{}]", vec![row; n].join(","));
    let limit = create(MAX_ROWS);
    let (_, bytes) = project(b"userQuest", limit.as_bytes()).unwrap();
    assert_eq!(bytes.len(), 4 + MAX_ROWS * 24);
    assert!(bytes.capacity() <= bytes.len());
    assert!(project(b"userQuest", create(MAX_ROWS + 1).as_bytes()).is_none());
}
