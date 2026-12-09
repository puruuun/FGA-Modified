#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::captured::{CapturedBattle, captured_battle};
    use fga_capture::friend_fields::{diagnostic_bytes, write_diagnostic};
    use fga_capture::gains::{RunGains, battle_gains};
    use fga_capture::merge::{Merge, Merged, merge};
    use fga_capture::roster::{
        FriendInput, ReadRoster, RosterUpdate, read_friends, read_friends_file, update,
        write_friends_file,
    };
    use fga_capture::run::RunSession;
    use fga_capture::state::{
        AccountState, ReadOptions, ReadState, read_state, read_state_file, read_state_file_with,
        write_state_file,
    };
    use fga_capture::summary::AccountSummary;
    use std::hint::black_box;
    use std::path::PathBuf;
    use std::sync::Arc;
    use std::time::Instant;

    const NOW: i64 = 1_800_000_100;
    const WARM_UP: usize = 5;
    const ROUNDS: usize = 5;

    fn measure<T>(mut block: impl FnMut() -> T) -> Vec<f64> {
        for _ in 0..WARM_UP {
            black_box(block());
        }
        (0..ROUNDS)
            .map(|_| {
                let start = Instant::now();
                black_box(block());
                start.elapsed().as_secs_f64() * 1e3
            })
            .collect()
    }

    fn median(values: &[f64]) -> f64 {
        let mut sorted = values.to_vec();
        sorted.sort_by(f64::total_cmp);
        sorted[sorted.len() / 2]
    }

    #[test]
    #[ignore]
    fn rust_state_times_on_the_pc() {
        let Some(dir) = std::env::var_os("FGA_C2_SPEED_DIR").map(PathBuf::from) else {
            println!("c2 speed: skipped, FGA_C2_SPEED_DIR is not set");
            return;
        };
        let body = |name: &str| std::fs::read(dir.join(format!("{name}.json"))).unwrap();
        let parsed =
            |path: &str, name: &str| fga_capture::parse_response(path, &body(name), None).unwrap();
        let login = parsed("login/top", "login");
        let state_bytes = std::fs::read(dir.join("state.json")).unwrap();
        let ReadState::Loaded(loaded) = read_state(&state_bytes) else {
            panic!("the Kotlin state did not read");
        };
        let state = Arc::new(loaded.state);
        assert_eq!(state.to_bytes().unwrap(), state_bytes);
        let mut results: Vec<(String, Vec<f64>)> = Vec::new();
        results.push((
            "merge login/top onto no state".into(),
            measure(|| merge(None, &login, "login/top", NOW, 0)),
        ));
        for (name, path) in [
            ("home", "home/top"),
            ("battle", "battle/result"),
            ("item", "item/use"),
        ] {
            let response = parsed(path, name);
            results.push((
                format!("merge {path} onto the 5 MB state"),
                measure(|| merge(Some(&state), &response, path, NOW, 0)),
            ));
        }
        let folder = dir.join("rust-write");
        std::fs::create_dir_all(&folder).unwrap();
        let target = folder.join("account-state.json");
        results.push((
            "write account-state.json".into(),
            measure(|| write_state_file(&target, &state).unwrap()),
        ));
        let file = dir.join("state.json");
        results.push((
            "read account-state.json".into(),
            measure(|| read_state_file(&file)),
        ));
        let exact = ReadOptions {
            exact: true,
            ..ReadOptions::default()
        };
        results.push((
            "read account-state.json, exact path only".into(),
            measure(|| read_state_file_with(&file, exact)),
        ));
        results.push((
            "AccountSummary".into(),
            measure(|| AccountSummary::from(&state, NOW).unwrap()),
        ));
        for (label, values) in &results {
            let rounds: Vec<String> = values.iter().map(|v| format!("{v:.3}")).collect();
            println!(
                "C2 PC RUST {label:<40} median {:.3} ms rounds {}",
                median(values),
                rounds.join(", ")
            );
        }
        println!("C2 PC RUST state bytes={}", state_bytes.len());
    }

    #[test]
    #[ignore]
    fn rust_friend_times_on_the_pc() {
        let Some(dir) = std::env::var_os("FGA_C2_SPEED_DIR").map(PathBuf::from) else {
            println!("c2 friend speed: skipped, FGA_C2_SPEED_DIR is not set");
            return;
        };
        let read = |name: &str| std::fs::read(dir.join(name)).unwrap();
        let top = read("friend-top.json");
        let list = read("follower-list.json");
        let top_parsed = fga_capture::parse_response("friend/top", &top, None).unwrap();
        let list_parsed = fga_capture::parse_response("follower/list", &list, None).unwrap();
        let RosterUpdate::Changed(first) = update(None, &top_parsed, NOW, true, 0) else {
            panic!("the friend list did not make a roster");
        };
        let full = first.roster.clone();
        assert_eq!(full.to_bytes().unwrap(), read("friends.json"));
        let ReadRoster::Loaded(kotlin_full) = read_friends(&read("friends.json")) else {
            panic!("the Kotlin roster did not read");
        };
        assert!(kotlin_full == *full);
        let RosterUpdate::Changed(merged) = update(Some(&full), &list_parsed, NOW, true, 0) else {
            panic!("the support list did not change the roster");
        };
        assert_eq!(
            merged.roster.to_bytes().unwrap(),
            read("friends-merged.json")
        );
        let capture = dir.join("rust-capture");
        let target = capture.join("accounts").join("7001").join("friends.json");
        std::fs::create_dir_all(target.parent().unwrap()).unwrap();
        let file = dir.join("friends.json");
        let mut results: Vec<(String, Vec<f64>)> = Vec::new();
        results.push((
            "friend/top parse and facts".into(),
            measure(|| fga_capture::parse_response("friend/top", &top, None).unwrap()),
        ));
        results.push((
            "friend/top roster from no roster".into(),
            measure(|| update(None, &top_parsed, NOW, true, 0)),
        ));
        results.push((
            "friend/top roster from the full roster".into(),
            measure(|| update(Some(&full), &top_parsed, NOW, true, 0)),
        ));
        results.push((
            "write friends.json".into(),
            measure(|| write_friends_file(&target, &full).unwrap()),
        ));
        results.push((
            "read friends.json".into(),
            measure(|| read_friends_file(&file)),
        ));
        results.push((
            "friend field diagnostic".into(),
            measure(|| {
                let bytes = diagnostic_bytes(&top_parsed, b"KR", NOW).unwrap();
                write_diagnostic(&capture, &bytes).unwrap();
            }),
        ));
        results.push((
            "friend/top total, no roster".into(),
            measure(|| {
                let parsed = fga_capture::parse_response("friend/top", &top, None).unwrap();
                if let RosterUpdate::Changed(changed) = update(None, &parsed, NOW, true, 0) {
                    write_friends_file(&target, &changed.roster).unwrap();
                }
                if let Some(bytes) = diagnostic_bytes(&parsed, b"KR", NOW) {
                    write_diagnostic(&capture, &bytes).unwrap();
                }
            }),
        ));
        results.push((
            "follower/list parse and facts".into(),
            measure(|| fga_capture::parse_response("follower/list", &list, None).unwrap()),
        ));
        results.push((
            "follower/list merge into the full roster".into(),
            measure(|| update(Some(&full), &list_parsed, NOW, true, 0)),
        ));
        results.push((
            "follower/list total".into(),
            measure(|| {
                let parsed = fga_capture::parse_response("follower/list", &list, None).unwrap();
                if let RosterUpdate::Changed(changed) = update(Some(&full), &parsed, NOW, true, 0) {
                    write_friends_file(&target, &changed.roster).unwrap();
                }
                if let Some(bytes) = diagnostic_bytes(&parsed, b"KR", NOW) {
                    write_diagnostic(&capture, &bytes).unwrap();
                }
            }),
        ));
        for (label, values) in &results {
            let rounds: Vec<String> = values.iter().map(|v| format!("{v:.3}")).collect();
            println!(
                "C2 PC RUST {label:<42} median {:.3} ms rounds {}",
                median(values),
                rounds.join(", ")
            );
        }
        println!(
            "C2 PC RUST friend/top bytes={} friends.json bytes={} follower/list bytes={} held friend/top input={} held follower/list input={}",
            top.len(),
            full.to_bytes().unwrap().len(),
            list.len(),
            top_parsed
                .friends
                .as_deref()
                .map_or(0, FriendInput::held_bytes),
            list_parsed
                .friends
                .as_deref()
                .map_or(0, FriendInput::held_bytes)
        );
    }

    const BATTLE_WARM_UP: usize = 20;

    fn measure_battle<T>(mut block: impl FnMut() -> T) -> Vec<f64> {
        for _ in 0..BATTLE_WARM_UP {
            black_box(block());
        }
        (0..ROUNDS)
            .map(|_| {
                let start = Instant::now();
                black_box(block());
                start.elapsed().as_secs_f64() * 1e3
            })
            .collect()
    }

    fn captured_text(battle: Option<&CapturedBattle>) -> String {
        let mut out = Vec::new();
        c2::battle_text(battle, &mut out);
        String::from_utf8(out).unwrap()
    }

    fn changed(merged: Merged) -> Arc<AccountState> {
        match merged.result {
            Merge::Changed(next) => next,
            other => panic!("merge {other:?}"),
        }
    }

    #[test]
    #[ignore]
    fn rust_battle_times_on_the_pc() {
        let Some(dir) = std::env::var_os("FGA_C2_SPEED_DIR").map(PathBuf::from) else {
            println!("c2 battle speed: skipped, FGA_C2_SPEED_DIR is not set");
            return;
        };
        let read = |name: &str| std::fs::read(dir.join(name)).unwrap();
        let state_bytes = read("battle-state.json");
        let ReadState::Loaded(loaded) = read_state(&state_bytes) else {
            panic!("the Kotlin state did not read");
        };
        let state = Arc::new(loaded.state);
        assert_eq!(state.to_bytes().unwrap(), state_bytes);
        let kotlin: serde_json::Value =
            serde_json::from_slice(&read("battle-kotlin-values.json")).unwrap();
        let path = "battle/result";
        let mut results: Vec<(String, Vec<f64>)> = Vec::new();
        for name in ["probe", "bond"] {
            let bytes = read(&format!("battle-{name}.json"));
            let parsed = fga_capture::parse_response(path, &bytes, None).unwrap();
            let next = changed(merge(Some(&state), &parsed, path, NOW, 0));
            let gains = battle_gains(&parsed, Some(&state), NOW).unwrap().unwrap();
            assert_eq!(
                gains.to_kotlin_json().unwrap(),
                kotlin[format!("{name} gains")].as_str().unwrap().as_bytes()
            );
            let captured = captured_battle(&parsed, Some(&state)).unwrap();
            assert_eq!(
                captured_text(captured.as_ref()),
                kotlin[format!("{name} captured")].as_str().unwrap()
            );
            let mut nine = RunGains::start(Some(&state)).unwrap();
            for _ in 0..9 {
                nine.add(gains.clone()).unwrap();
            }
            results.push((
                format!("{name}: parse"),
                measure_battle(|| fga_capture::parse_response(path, &bytes, None).unwrap()),
            ));
            results.push((
                format!("{name}: merge"),
                measure_battle(|| merge(Some(&state), &parsed, path, NOW, 0)),
            ));
            results.push((
                format!("{name}: BattleGains"),
                measure_battle(|| battle_gains(&parsed, Some(&state), NOW).unwrap()),
            ));
            results.push((
                format!("{name}: CapturedBattle"),
                measure_battle(|| captured_battle(&parsed, Some(&state)).unwrap()),
            ));
            results.push((
                format!("{name}: run add (10th battle)"),
                measure_battle(|| {
                    nine.add(gains.clone()).unwrap();
                    nine.battles.pop()
                }),
            ));
            let mut session = RunSession::new();
            session
                .start(true, Some(&state), Some("7001"), Some("KR"))
                .unwrap();
            results.push((
                format!("{name}: total"),
                measure_battle(|| {
                    let p = fga_capture::parse_response(path, &bytes, None).unwrap();
                    let merged = changed(merge(Some(&state), &p, path, NOW, 0));
                    let responded = session.respond(
                        path,
                        Some("KR"),
                        &p,
                        Some(&state),
                        Some(&merged),
                        "7001",
                        NOW,
                    );
                    assert_eq!(responded.failure, None);
                    responded
                }),
            ));
            if name == "probe" {
                let mut ten = nine.try_clone().unwrap();
                ten.add(gains.clone()).unwrap();
                let finished = ten.finish(Some(&next)).unwrap();
                assert_eq!(
                    finished.to_kotlin_json().unwrap(),
                    kotlin["finish"].as_str().unwrap().as_bytes()
                );
                let stored = finished
                    .with_run_count(10)
                    .unwrap()
                    .summarized()
                    .unwrap()
                    .to_kotlin_json()
                    .unwrap();
                assert_eq!(stored, kotlin["stored"].as_str().unwrap().as_bytes());
                assert_eq!(
                    finished.detail_json().unwrap(),
                    kotlin["detail"].as_str().unwrap().as_bytes()
                );
                results.push((
                    "finish: 10 battles".into(),
                    measure_battle(|| ten.finish(Some(&next)).unwrap()),
                ));
                results.push((
                    "finish: 10 battles and battle log bytes".into(),
                    measure_battle(|| {
                        let run = ten.finish(Some(&next)).unwrap();
                        let stored = run
                            .with_run_count(10)
                            .unwrap()
                            .summarized()
                            .unwrap()
                            .to_kotlin_json()
                            .unwrap();
                        (stored, run.detail_json().unwrap())
                    }),
                ));
            }
        }
        let setup = read("battle-setup.json");
        let setup_path = "battle/setup";
        let setup_parsed = fga_capture::parse_response(setup_path, &setup, None).unwrap();
        let mut setup_session = RunSession::new();
        setup_session
            .start(true, Some(&state), Some("7001"), Some("KR"))
            .unwrap();
        results.push((
            "setup: parse".into(),
            measure_battle(|| fga_capture::parse_response(setup_path, &setup, None).unwrap()),
        ));
        results.push((
            "setup: merge".into(),
            measure_battle(|| merge(Some(&state), &setup_parsed, setup_path, NOW, 0)),
        ));
        results.push((
            "setup: run session".into(),
            measure_battle(|| {
                setup_session
                    .collect(
                        setup_path,
                        Some("KR"),
                        &setup_parsed,
                        Some(&state),
                        Some(&state),
                        Some("7001"),
                        NOW,
                    )
                    .unwrap()
            }),
        ));
        assert_eq!(setup_session.quest_id(), Some(94_000_001));
        results.push((
            "setup: total".into(),
            measure_battle(|| {
                let p = fga_capture::parse_response(setup_path, &setup, None).unwrap();
                let merged = changed(merge(Some(&state), &p, setup_path, NOW, 0));
                setup_session
                    .collect(
                        setup_path,
                        Some("KR"),
                        &p,
                        Some(&state),
                        Some(&merged),
                        Some("7001"),
                        NOW,
                    )
                    .unwrap()
            }),
        ));
        for (label, values) in &results {
            let rounds: Vec<String> = values.iter().map(|v| format!("{v:.4}")).collect();
            println!(
                "C2 PC RUST BATTLE {label:<44} median {:.4} ms rounds {}",
                median(values),
                rounds.join(", ")
            );
        }
        println!(
            "C2 PC RUST BATTLE warm-up={BATTLE_WARM_UP} rounds={ROUNDS} state bytes={}",
            state_bytes.len()
        );
    }
}
