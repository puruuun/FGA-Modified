#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::merge::{Merge, merge};
    use fga_capture::state::{AccountState, ReadState, read_state};
    use fga_capture::summary::AccountSummary;
    use serde_json::Value;
    use std::collections::{BTreeMap, HashMap};
    use std::path::{Path, PathBuf};
    use std::sync::Arc;

    #[derive(Default)]
    struct Tally {
        flows: usize,
        steps: usize,
        changed: usize,
        resets: BTreeMap<String, usize>,
        differences: Vec<String>,
    }

    fn replay(file: &Path, tally: &mut Tally) {
        let text = std::fs::read_to_string(file).unwrap();
        let mut lines = text.lines();
        let header: Value = serde_json::from_str(lines.next().unwrap()).unwrap();
        assert_eq!(header["format"], 1);
        let flow = header["flow"].as_str().unwrap().to_owned();
        tally.flows += 1;
        let mut chain: HashMap<String, Arc<AccountState>> = HashMap::new();
        for line in lines.filter(|l| !l.is_empty()) {
            let step: Value = serde_json::from_str(line).unwrap();
            let n = step["n"].as_u64().unwrap();
            let id = step["id"].as_str().unwrap().to_owned();
            tally.steps += 1;
            let previous = match &step["previous"] {
                Value::Null => None,
                Value::String(s) if s == "chain" => match chain.get(&id) {
                    Some(state) => Some(state.clone()),
                    None => {
                        tally
                            .differences
                            .push(format!("{flow} #{n}: no chain for {id}"));
                        continue;
                    }
                },
                Value::Object(reset) => {
                    let bytes = reset["reset"].as_str().unwrap().as_bytes();
                    let after: Vec<&str> = reset["after"]
                        .as_array()
                        .unwrap()
                        .iter()
                        .map(|a| a.as_str().unwrap())
                        .collect();
                    *tally
                        .resets
                        .entry(format!("{flow} #{n} after {after:?}"))
                        .or_insert(0) += 1;
                    match read_state(bytes) {
                        ReadState::Loaded(loaded) => Some(Arc::new(loaded.state)),
                        other => {
                            tally
                                .differences
                                .push(format!("{flow} #{n}: reset state {other:?}"));
                            continue;
                        }
                    }
                }
                other => panic!("{flow} #{n}: previous {other}"),
            };
            if let Some(state) = &previous {
                chain.insert(id.clone(), state.clone());
            }
            let path = c2::path_of(step["target"].as_str().unwrap());
            let payload = c2::base64(step["payload"].as_str().unwrap());
            let parsed =
                match fga_capture::parse_response(&path, &payload, step["encoding"].as_str()) {
                    Ok(parsed) => parsed,
                    Err(e) => {
                        tally
                            .differences
                            .push(format!("{flow} #{n}: refused {e:?}"));
                        continue;
                    }
                };
            let now = step["t"].as_i64().unwrap();
            let merged = merge(previous.as_ref(), &parsed, &path, now, 0);
            if c2::result_name(&merged.result) != step["apply"] {
                tally.differences.push(format!(
                    "{flow} #{n}: apply {} vs {}",
                    c2::result_name(&merged.result),
                    step["apply"]
                ));
                continue;
            }
            if step["newLogin"].as_bool().unwrap() != merged.new_login {
                tally.differences.push(format!("{flow} #{n}: newLogin"));
            }
            if let Merge::Changed(next) = &merged.result {
                tally.changed += 1;
                let bytes = next.to_bytes().unwrap();
                let expected = &step["state"];
                if expected["sha256"] != c2::sha256_hex(&bytes).as_str()
                    || expected["len"] != bytes.len()
                    || expected
                        .get("utf8")
                        .is_some_and(|u| u.as_str().unwrap().as_bytes() != bytes)
                {
                    tally.differences.push(format!("{flow} #{n}: state bytes"));
                }
                let summary = c2::summary_value(&AccountSummary::from(next, now).unwrap());
                if summary != step["summary"] {
                    tally.differences.push(format!("{flow} #{n}: summary"));
                }
                chain.insert(id, next.clone());
            }
        }
    }

    fn files(dir: &Path, out: &mut Vec<PathBuf>) {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .collect();
        entries.sort();
        for path in entries {
            if path.is_dir() {
                files(&path, out);
            } else if path.extension().is_some_and(|e| e == "jsonl") {
                out.push(path);
            }
        }
    }

    fn report(label: &str, tally: &Tally) {
        println!(
            "c2 steps {label}: flows={} steps={} changed={} resets={} differences={}",
            tally.flows,
            tally.steps,
            tally.changed,
            tally.resets.len(),
            tally.differences.len()
        );
        for reset in tally.resets.keys() {
            println!("reset: {reset}");
        }
        for d in &tally.differences {
            println!("difference: {d}");
        }
    }

    #[test]
    fn every_synthetic_flow_replays_its_state_chain_like_kotlin() {
        let mut list = Vec::new();
        files(&c2::c2_dir().join("steps"), &mut list);
        let mut tally = Tally::default();
        for file in &list {
            replay(file, &mut tally);
        }
        report("synthetic", &tally);
        assert_eq!(tally.flows, 15);
        assert!(tally.changed > 0);
        assert_eq!(tally.differences, Vec::<String>::new());
    }

    #[test]
    fn local_recorded_flows_replay_like_kotlin_when_a_folder_is_given() {
        let Some(dir) = std::env::var_os("FGA_C2_STEPS_DIR") else {
            println!("c2 steps recorded: skipped, FGA_C2_STEPS_DIR is not set");
            return;
        };
        let mut list = Vec::new();
        files(Path::new(&dir), &mut list);
        let mut tally = Tally::default();
        for file in &list {
            replay(file, &mut tally);
        }
        println!(
            "c2 steps recorded: flows={} steps={} changed={} resets={} differences={}",
            tally.flows,
            tally.steps,
            tally.changed,
            tally.resets.len(),
            tally.differences.len()
        );
        assert!(tally.flows > 0);
        assert!(
            tally.differences.is_empty(),
            "{} differences",
            tally.differences.len()
        );
    }
}
