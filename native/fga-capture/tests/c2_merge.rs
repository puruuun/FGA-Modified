#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::merge::{Merge, merge};
    use fga_capture::state::{ReadState, read_state};
    use fga_capture::summary::AccountSummary;
    use std::sync::Arc;

    struct Outcome {
        result: &'static str,
        next: Option<Vec<u8>>,
        summary: Option<serde_json::Value>,
        new_login: bool,
    }

    struct Driver {
        merges: usize,
    }

    impl Driver {
        fn drive(&mut self, dir: &std::path::Path, name: &str) -> Option<Outcome> {
            let golden = c2::read_json(&dir.join(format!("{name}.golden.json")));
            if golden["routing"] != "applied" {
                return None;
            }
            let meta = c2::read_json(&dir.join(format!("{name}.meta.json")));
            let path = c2::path_of(meta["target"].as_str().unwrap());
            let now = meta["now"].as_i64().unwrap();
            let previous = if meta["loadPrevious"].as_bool().unwrap() {
                std::fs::read(dir.join(format!("{name}.prev.json")))
                    .ok()
                    .map(|bytes| match read_state(&bytes) {
                        ReadState::Loaded(loaded) => Arc::new(loaded.state),
                        other => panic!("{name}: previous state {other:?}"),
                    })
            } else {
                None
            };
            let body = std::fs::read(dir.join(format!("{name}.body"))).unwrap();
            let parsed = fga_capture::parse_response(&path, &body, None)
                .unwrap_or_else(|e| panic!("{name}: an applied case did not parse: {e:?}"));
            self.merges += 1;
            let merged = merge(previous.as_ref(), &parsed, &path, now, 0);
            let (next, summary) = match &merged.result {
                Merge::Changed(state) => (
                    Some(state.to_bytes().unwrap()),
                    Some(c2::summary_value(
                        &AccountSummary::from(state, now).unwrap(),
                    )),
                ),
                _ => (None, None),
            };
            Some(Outcome {
                result: match merged.result {
                    Merge::Failure(_) => "error",
                    Merge::NoState => "none",
                    Merge::Unchanged => "unchanged",
                    Merge::Changed(_) => "new",
                },
                next,
                summary,
                new_login: merged.new_login,
            })
        }
    }

    #[test]
    fn every_applied_merge_case_gives_the_kotlin_result_bytes_and_summary() {
        let dir = c2::c2_dir().join("merge");
        let mut names: Vec<String> = std::fs::read_dir(&dir)
            .unwrap()
            .filter_map(|e| {
                let n = e.unwrap().file_name().to_string_lossy().into_owned();
                n.strip_suffix(".golden.json").map(str::to_owned)
            })
            .collect();
        names.sort();
        let mut driver = Driver { merges: 0 };
        let mut applied = 0usize;
        let mut not_merged = 0usize;
        let mut by_result = std::collections::BTreeMap::new();
        let mut differences = Vec::new();
        for name in &names {
            let golden = c2::read_json(&dir.join(format!("{name}.golden.json")));
            let Some(outcome) = driver.drive(&dir, name) else {
                not_merged += 1;
                continue;
            };
            applied += 1;
            *by_result.entry(outcome.result).or_insert(0usize) += 1;
            if golden["result"] != outcome.result {
                differences.push(format!(
                    "{name}: result {} vs {}",
                    golden["result"], outcome.result
                ));
                continue;
            }
            if golden["newLogin"].as_bool().unwrap() != outcome.new_login {
                differences.push(format!("{name}: newLogin"));
            }
            if outcome.result == "new" {
                let expected = std::fs::read(dir.join(format!("{name}.next.json"))).unwrap();
                if outcome.next.as_deref() != Some(expected.as_slice()) {
                    differences.push(format!("{name}: next bytes"));
                }
                if outcome.summary.as_ref() != Some(&golden["summary"]) {
                    differences.push(format!(
                        "{name}: summary {:?} vs {}",
                        outcome.summary, golden["summary"]
                    ));
                }
            } else if dir.join(format!("{name}.next.json")).exists() {
                differences.push(format!("{name}: a next file for a result that is not new"));
            }
        }
        println!(
            "c2 merge corpus: cases={} applied={applied} not merged={not_merged} merges called={} results={by_result:?} differences={}",
            names.len(),
            driver.merges,
            differences.len()
        );
        for d in &differences {
            println!("difference: {d}");
        }
        assert_eq!(names.len(), 168);
        assert_eq!(applied, 151);
        assert_eq!(driver.merges, applied);
        assert_eq!(names.len() - not_merged, driver.merges);
        assert_eq!(differences, Vec::<String>::new());
    }
}
