use super::*;
use crate::fallible::inject::counted;

#[test]
fn keeps_first_seen_signed_ids_only() {
    let rows = br#"[{"svtId":9,"id":12},{"id":3,"svtId":-9223372036854775808},{"svtId":9,"lv":1},{"svtId":9223372036854775807,"x":"a,b}"},{"svtId":0},{"svtId":-0}]"#;
    assert_eq!(
        project(rows).unwrap().as_slice(),
        br#"[{"svtId":9},{"svtId":-9223372036854775808},{"svtId":9223372036854775807},{"svtId":0}]"#
    );
}

#[test]
fn duplicate_id_field_rejects_the_entire_projection() {
    let ambiguous = br#"[{"svtId":7,"id":2},{"svtId":8,"svtId":19}]"#;
    assert!(project(ambiguous).is_none());
}

#[test]
fn unsupported_rows_never_return_a_partial_list() {
    for tail in [
        r#"{}]"#,
        r#"{"id":7}]"#,
        r#"{"svtId":"12"}]"#,
        r#"{"svtId":null}]"#,
        r#"{"svtId":true}]"#,
        r#"{"svtId":+1}]"#,
        r#"{"svtId":02}]"#,
        r#"{"svtId":-01}]"#,
        r#"{"svtId":2.3}]"#,
        r#"{"svtId":3e4}]"#,
        r#"{"svtId":9223372036854775808}]"#,
        r#"{"svtId":-9223372036854775809}]"#,
        r#"{"svtId":2,"svt\u0049d":12}]"#,
        r#"{"svtId":2,"extra":[1]}]"#,
        r#"{"svtId":12,}]"#,
        r#"{"svtId":12},]"#,
        r#"{"svtId":12]"#,
        r#"{"svtId":12}"#,
        "null]",
    ] {
        let rows = format!(r#"[{{"id":4,"svtId":1,"level":3}},{tail}"#);
        assert!(project(rows.as_bytes()).is_none(), "{tail}");
    }
}

#[test]
fn bounds_input_rows_even_when_all_ids_are_identical() {
    let rows = |n| format!("[{}]", vec![r#"{"id":1,"svtId":7}"#; n].join(","));
    assert_eq!(
        project(rows(MAX_ROWS).as_bytes()).unwrap().as_slice(),
        br#"[{"svtId":7}]"#
    );
    assert!(project(rows(MAX_ROWS + 1).as_bytes()).is_none());
}

#[test]
fn keeps_the_original_if_no_space_is_saved_or_reservation_fails() {
    assert!(project(b"[]").is_none());
    assert!(project(br#"[{"svtId":1}]"#).is_none());
    let rows = br#"[{"id":7,"svtId":2},{"svtId":3,"id":4}]"#;
    let (result, allocations) = counted(None, || project(rows));
    assert!(result.is_some());
    assert!(allocations > 0);
    for i in 0..allocations {
        assert!(counted(Some(i), || project(rows)).0.is_none());
    }
}
