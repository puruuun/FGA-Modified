#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::state::AccountState;
    use fga_capture::summary::{AccountSummary, ap_at};
    use std::sync::Arc;

    fn state_with(max: i64, recover: i64) -> AccountState {
        let row = format!(r#"[{{"userId":"7001","actMax":{max},"actRecoverAt":{recover}}}]"#);
        AccountState::new(
            vec![(Arc::new(b"userGame".to_vec()), Arc::new(row.into_bytes()))],
            Arc::new(b"[]".to_vec()),
            None,
            0,
            0,
        )
    }

    #[test]
    fn ap_recovery_equals_kotlin_on_every_row() {
        let rows = c2::read_json(&c2::c2_dir().join("calc").join("ap-recovery.json"));
        let rows = rows.as_array().unwrap();
        let mut differences = Vec::new();
        for (i, row) in rows.iter().enumerate() {
            let max = row["max"].as_i64().unwrap();
            let recover = row["recoverAt"].as_i64().unwrap();
            let now = row["now"].as_i64().unwrap();
            let at_time = ap_at(max, recover, now);
            let expected_at_time = row["atTime"].as_i64();
            if row["atTime"] == "error" {
                if at_time.is_some() {
                    differences.push(format!("row {i}: atTime should fail"));
                }
            } else if at_time != expected_at_time {
                differences.push(format!(
                    "row {i}: atTime {at_time:?} vs {expected_at_time:?}"
                ));
            }
            let summary = AccountSummary::from(&state_with(max, recover), now).unwrap();
            if Some(summary.ap) != row["fromAp"].as_i64()
                || Some(summary.ap_max) != row["fromApMax"].as_i64()
            {
                differences.push(format!("row {i}: from {} {}", summary.ap, summary.ap_max));
            }
            let moved = AccountSummary {
                ap_max: max,
                act_recover_at: recover,
                ..summary.clone()
            }
            .at_time(now)
            .map(|s| s.ap);
            if moved != at_time {
                differences.push(format!("row {i}: at_time {moved:?} vs ap_at {at_time:?}"));
            }
        }
        println!(
            "c2 calc ap-recovery: rows={} differences={}",
            rows.len(),
            differences.len()
        );
        assert_eq!(rows.len(), 137);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn game_day_equals_kotlin_on_every_row() {
        let rows = c2::read_json(&c2::c2_dir().join("calc").join("game-day.json"));
        let rows = rows.as_array().unwrap();
        let mut differences = Vec::new();
        for (i, row) in rows.iter().enumerate() {
            let day = fga_capture::period::game_day(row["epochMs"].as_i64().unwrap());
            let expected = (
                row["year"].as_i64().unwrap(),
                row["month"].as_i64().unwrap(),
                row["day"].as_i64().unwrap(),
            );
            if (day.year, day.month, day.day) != expected {
                differences.push(format!("row {i}: {day:?} vs {expected:?}"));
            }
        }
        println!(
            "c2 calc game-day: rows={} differences={}",
            rows.len(),
            differences.len()
        );
        assert_eq!(rows.len(), 44);
        assert_eq!(differences, Vec::<String>::new());
    }
}
