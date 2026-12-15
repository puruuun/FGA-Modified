#[cfg(test)]
mod checks {
    use fga_capture::{Options, parse_with};

    fn body(table: &str, shift: usize) -> String {
        let mut rows = format!(r#"{{"userId":"79999","p":"{}","lv":1}}"#, "x".repeat(shift));
        for i in 0..2_400 {
            rows.push_str(&format!(
                r#",{{"userId":"{}","id":{i},"name":"n{i}","lv":90,"flag":true}}"#,
                80_000 + i
            ));
        }
        format!(
            r#"{{"response":[{{"nid":"x","resCode":"00"}}],"cache":{{"updated":{{"{table}":[{rows}]}},"serverTime":1}}}}"#
        )
    }

    #[test]
    fn members_across_every_tape_growth_read_the_same_on_the_fast_and_exact_paths() {
        for (path, table) in [
            ("friend/top", "otherUserGame"),
            ("login/top", "userSvt"),
            ("follower/list", "followerInfo"),
        ] {
            let mut sizes = std::collections::BTreeSet::new();
            for shift in 0..64 {
                let text = body(table, shift);
                let options = |exact| Options {
                    exact,
                    ..Options::default()
                };
                let fast = parse_with(path, text.as_bytes(), None, options(false));
                let exact = parse_with(path, text.as_bytes(), None, options(true));
                let label = format!("{path} shift {shift}");
                assert_eq!(fast.result, exact.result, "{label}");
                assert_eq!(fast.decoded_bytes, exact.decoded_bytes, "{label}");
                assert!(fast.held_peak <= exact.held_peak, "{label}");
                let out = exact.result.as_ref().unwrap();
                assert!(
                    String::from_utf8_lossy(out).contains("\"n2399\""),
                    "{label}: the rows were not kept"
                );
                sizes.insert(out.len());
            }
            assert_eq!(sizes.len(), 64, "{path}: {sizes:?}");
        }
    }
}
