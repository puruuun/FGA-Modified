#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::captured::{CapturedBattle, captured_battle};
    use fga_capture::delta::AccountDelta;
    use fga_capture::engine::{Engine, IndexView};
    use fga_capture::friend_fields::{diagnostic_bytes, write_diagnostic};
    use fga_capture::gains::{RunGains, battle_gains};
    use fga_capture::merge::{Merge, Merged, merge};
    use fga_capture::outside::{
        Collect, Effect, Outcome, OutsideSession, Servers, restore_resource_baseline,
    };
    use fga_capture::period_file::{PERIOD_FILE, ReadPeriod, read_period_file};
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

    const BEFORE: i64 = 1_794_319_200;
    const AFTER: i64 = 1_794_340_800;

    fn measure_prepared<S, T>(
        mut setup: impl FnMut() -> S,
        mut block: impl FnMut(&mut S) -> T,
    ) -> Vec<f64> {
        for _ in 0..BATTLE_WARM_UP {
            let mut prepared = setup();
            black_box(block(&mut prepared));
        }
        (0..ROUNDS)
            .map(|_| {
                let mut prepared = setup();
                let start = Instant::now();
                black_box(block(&mut prepared));
                start.elapsed().as_secs_f64() * 1e3
            })
            .collect()
    }

    fn collect_at(
        session: &mut OutsideSession,
        path: &str,
        previous: &AccountState,
        next: &AccountState,
        new_login: bool,
        now: i64,
    ) -> Outcome {
        let servers = Servers::from([("7001".to_owned(), "KR".to_owned())]);
        let outcome = session.collect(&Collect {
            path,
            server: Some("KR"),
            account: "7001",
            previous: Some(previous),
            next: Some(next),
            new_login,
            servers: &servers,
            now,
            period_id: "period-1",
        });
        assert_eq!(outcome.failure, None);
        outcome
    }

    #[test]
    #[ignore]
    fn rust_outside_times_on_the_pc() {
        let Some(dir) = std::env::var_os("FGA_C2_SPEED_DIR").map(PathBuf::from) else {
            println!("c2 outside speed: skipped, FGA_C2_SPEED_DIR is not set");
            return;
        };
        let read = |name: &str| std::fs::read(dir.join(name)).unwrap();
        let state_bytes = read("outside-state.json");
        let ReadState::Loaded(loaded) = read_state(&state_bytes) else {
            panic!("the Kotlin state did not read");
        };
        let state = Arc::new(loaded.state);
        assert_eq!(state.to_bytes().unwrap(), state_bytes);
        let item = read("outside-item.json");
        let login = read("outside-login.json");
        let period_bytes = read("outside-period.json");
        let item_path = "item/use";
        let login_path = "login/top";
        let item_parsed = fga_capture::parse_response(item_path, &item, None).unwrap();
        let next = changed(merge(Some(&state), &item_parsed, item_path, BEFORE, 0));
        assert_eq!(
            AccountDelta::between(Some(&state), Some(&next))
                .unwrap()
                .items,
            vec![(100, -1)]
        );
        let extending = || {
            let mut session = OutsideSession::new();
            session.set_running(true, BEFORE);
            collect_at(&mut session, item_path, &state, &next, false, BEFORE);
            session
        };
        let written = extending().pending("7001").unwrap().to_bytes().unwrap();
        assert_eq!(written, period_bytes);
        let mut results: Vec<(String, Vec<f64>)> = Vec::new();
        results.push((
            "item: parse".into(),
            measure_battle(|| fga_capture::parse_response(item_path, &item, None).unwrap()),
        ));
        results.push((
            "item: merge".into(),
            measure_battle(|| merge(Some(&state), &item_parsed, item_path, BEFORE, 0)),
        ));
        results.push((
            "item: AccountDelta.between".into(),
            measure_battle(|| AccountDelta::between(Some(&state), Some(&next)).unwrap()),
        ));
        results.push((
            "item: record (collect, no file)".into(),
            measure_prepared(extending, |session| {
                collect_at(session, item_path, &state, &next, false, BEFORE)
            }),
        ));
        let pending = extending().pending("7001").unwrap().clone();
        results.push((
            "item: period file bytes".into(),
            measure_battle(|| pending.to_bytes().unwrap()),
        ));
        results.push((
            "item: total".into(),
            measure_prepared(extending, |session| {
                let p = fga_capture::parse_response(item_path, &item, None).unwrap();
                let merged = changed(merge(Some(&state), &p, item_path, BEFORE, 0));
                collect_at(session, item_path, &state, &merged, false, BEFORE);
                session.pending("7001").unwrap().to_bytes().unwrap()
            }),
        ));
        let card = read("outside-card.json");
        let card_path = "gacha/draw";
        let card_parsed = fga_capture::parse_response(card_path, &card, None).unwrap();
        let card_next = changed(merge(Some(&state), &card_parsed, card_path, BEFORE, 0));
        assert_eq!(
            AccountDelta::between(Some(&state), Some(&card_next))
                .unwrap()
                .svts,
            vec![(100_100, 1)]
        );
        results.push((
            "card: AccountDelta.between".into(),
            measure_battle(|| AccountDelta::between(Some(&state), Some(&card_next)).unwrap()),
        ));
        results.push((
            "card: total".into(),
            measure_prepared(extending, |session| {
                let p = fga_capture::parse_response(card_path, &card, None).unwrap();
                let merged = changed(merge(Some(&state), &p, card_path, BEFORE, 0));
                collect_at(session, card_path, &state, &merged, false, BEFORE);
                session.pending("7001").unwrap().to_bytes().unwrap()
            }),
        ));
        let login_parsed = fga_capture::parse_response(login_path, &login, None).unwrap();
        let logged = merge(Some(&next), &login_parsed, login_path, AFTER, 0);
        assert!(logged.new_login);
        let after_login = changed(logged);
        let check = collect_at(
            &mut extending(),
            login_path,
            &next,
            &after_login,
            true,
            AFTER,
        );
        let published: Vec<i64> = check
            .effects
            .iter()
            .filter_map(|e| match e {
                Effect::Publish(entries) => Some(entries),
                _ => None,
            })
            .next_back()
            .unwrap()
            .iter()
            .map(|e| e.period.total.friend_point)
            .collect();
        assert_eq!(published, [30]);
        results.push((
            "login: parse".into(),
            measure_battle(|| fga_capture::parse_response(login_path, &login, None).unwrap()),
        ));
        results.push((
            "login: merge".into(),
            measure_battle(|| merge(Some(&next), &login_parsed, login_path, AFTER, 0)),
        ));
        results.push((
            "login: outside (close, checkpoint, grant)".into(),
            measure_prepared(extending, |session| {
                collect_at(session, login_path, &next, &after_login, true, AFTER)
            }),
        ));
        results.push((
            "login: total".into(),
            measure_prepared(extending, |session| {
                let p = fga_capture::parse_response(login_path, &login, None).unwrap();
                let merged = merge(Some(&next), &p, login_path, AFTER, 0);
                let new_login = merged.new_login;
                let after = changed(merged);
                collect_at(session, login_path, &next, &after, new_login, AFTER)
            }),
        ));
        let root = c2::temp_dir("c2-outside-speed");
        let accounts = root.join("accounts");
        std::fs::create_dir_all(accounts.join("7001")).unwrap();
        let file = accounts.join("7001").join(PERIOD_FILE);
        std::fs::write(&file, &period_bytes).unwrap();
        let ids = vec!["7001".to_owned()];
        let summary_time = state.last_update_time();
        results.push((
            "load: read and decode the period file".into(),
            measure_battle(|| match read_period_file(&file) {
                ReadPeriod::Loaded(pending) => pending,
                other => panic!("period file {other:?}"),
            }),
        ));
        results.push((
            "load: total (read, merge sources, restore)".into(),
            measure_battle(|| {
                let loaded = OutsideSession::new().load(&accounts, &ids);
                assert!(loaded.warnings.is_empty() && loaded.restores.len() == 1);
                loaded
                    .restores
                    .iter()
                    .map(|r| {
                        let restored =
                            restore_resource_baseline(&state, summary_time, &r.tables, r.time)
                                .unwrap()
                                .unwrap();
                        let summary = AccountSummary::from(&restored, r.time).unwrap();
                        (restored, summary)
                    })
                    .collect::<Vec<_>>()
            }),
        ));
        std::fs::remove_dir_all(&root).unwrap();
        for (label, values) in &results {
            let rounds: Vec<String> = values.iter().map(|v| format!("{v:.4}")).collect();
            println!(
                "C2 PC RUST OUTSIDE {label:<48} median {:.4} ms rounds {}",
                median(values),
                rounds.join(", ")
            );
        }
        println!(
            "C2 PC RUST OUTSIDE warm-up={BATTLE_WARM_UP} rounds={ROUNDS} state bytes={} period bytes={}",
            state_bytes.len(),
            period_bytes.len()
        );
    }

    struct EngineRig {
        engine: Engine,
        accounts: PathBuf,
        has_roster: bool,
        candidate: u64,
        stages: Vec<(&'static str, f64)>,
        battles: usize,
    }

    fn engine_json(bytes: &[u8]) -> serde_json::Value {
        let line = bytes.split(|&b| b == b'\n').next().unwrap();
        serde_json::from_slice(line).unwrap()
    }

    fn engine_view() -> IndexView {
        IndexView {
            ids: vec!["7001".to_owned()],
            current: vec!["7001".to_owned()],
            server_current: vec![("KR".to_owned(), "7001".to_owned())],
        }
    }

    fn lap(stages: &mut Vec<(&'static str, f64)>, mark: &mut Instant, name: &'static str) {
        let now = Instant::now();
        stages.push((name, (now - *mark).as_secs_f64() * 1e3));
        *mark = now;
    }

    impl EngineRig {
        fn new(root: &std::path::Path) -> EngineRig {
            let engine = Engine::new();
            engine.open(root).unwrap();
            engine.outside_load(&[]).unwrap();
            engine.outside_set_running(true, 0).unwrap();
            engine.run_set_running(true, &engine_view()).unwrap();
            EngineRig {
                engine,
                accounts: root.join("accounts"),
                has_roster: false,
                candidate: 1,
                stages: Vec::new(),
                battles: 0,
            }
        }

        fn effects(&mut self, out: &serde_json::Value) {
            for (k, effect) in out["effects"].as_array().unwrap().iter().enumerate() {
                if effect.get("write").is_some() || effect.get("delete").is_some() {
                    self.engine.effect(k).unwrap();
                } else if let Some(account) = effect.get("save").and_then(|a| a.as_str()) {
                    let unless = effect["unlessStateFile"].as_bool().unwrap();
                    if !(unless
                        && self
                            .accounts
                            .join(account)
                            .join("account-state.json")
                            .is_file())
                    {
                        self.engine.save_state(account).unwrap();
                    }
                }
            }
            if out["periodIdUsed"] == true {
                self.candidate += 1;
            }
        }

        fn respond(&mut self, path: &str, body: &[u8], now: i64) {
            self.stages.clear();
            let mut mark = Instant::now();
            let parsed = engine_json(&self.engine.parse(path, body, None).unwrap());
            let handle = parsed["handle"].as_u64().unwrap();
            lap(&mut self.stages, &mut mark, "parse");
            let diagnosed = engine_json(&self.engine.diagnose(handle, "KR", now).unwrap());
            if diagnosed["diagnostic"] == "ready" {
                black_box(self.engine.write_diagnostic(handle).unwrap());
            }
            lap(&mut self.stages, &mut mark, "diagnose");
            if path == "friend/top" || path == "follower/list" {
                let has_roster = self.has_roster;
                let ask = |e: &Engine| e.roster(handle, "7001", has_roster, true, now).unwrap();
                let mut roster = engine_json(&ask(&self.engine));
                if roster.get("needsDisk").is_some() {
                    self.engine.load().unwrap();
                    roster = engine_json(&ask(&self.engine));
                }
                if roster["roster"] == "changed" {
                    self.engine.write_roster(handle).unwrap();
                    self.has_roster = true;
                }
            }
            lap(&mut self.stages, &mut mark, "roster");
            if path == "friend/top" {
                self.engine.release(handle).unwrap();
                lap(&mut self.stages, &mut mark, "release");
                return;
            }
            let load = parsed["replacesAccount"] != true;
            let ask = |e: &Engine| e.merge(handle, "7001", load, true, true, now).unwrap();
            let mut merged = engine_json(&ask(&self.engine));
            if merged.get("needsDisk").is_some() {
                self.engine.load().unwrap();
                merged = engine_json(&ask(&self.engine));
            }
            lap(&mut self.stages, &mut mark, "merge");
            let result = merged["result"].as_str().unwrap();
            if !matches!(result, "malformed" | "tooLarge" | "outOfMemory") {
                let ran = engine_json(&self.engine.run(handle, Some("KR"), now).unwrap());
                if ran["delivered"] == true {
                    self.battles += 1;
                }
                lap(&mut self.stages, &mut mark, "run");
                let servers = Servers::from([("7001".to_owned(), "KR".to_owned())]);
                let period = format!("period-{}", self.candidate);
                let out = engine_json(
                    &self
                        .engine
                        .outside(handle, Some("KR"), &servers, now, &period)
                        .unwrap(),
                );
                self.effects(&out);
                lap(&mut self.stages, &mut mark, "outside");
            }
            self.engine.release(handle).unwrap();
            lap(&mut self.stages, &mut mark, "release");
        }

        fn script_start(&mut self, now: i64) {
            let servers = Servers::from([("7001".to_owned(), "KR".to_owned())]);
            let out = engine_json(
                &self
                    .engine
                    .outside_script_start(true, "KR", &servers, now)
                    .unwrap(),
            );
            self.effects(&out);
            black_box(self.engine.run_start(true, "KR", &engine_view()).unwrap());
        }

        fn script_end(&mut self) {
            self.engine.outside_script_end().unwrap();
            black_box(self.engine.run_finish(&engine_view(), None).unwrap());
        }
    }

    fn engine_body(template: &[u8], n: i64) -> Vec<u8> {
        String::from_utf8(template.to_vec())
            .unwrap()
            .replace("@N@", &n.to_string())
            .into_bytes()
    }

    fn probe_login(servants: usize) -> Vec<u8> {
        let mut out = String::from(
            r#"{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{"userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,"actRecoverAt":1800000000}],"userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":["#,
        );
        for it in 1..=servants {
            if it > 1 {
                out.push(',');
            }
            out.push_str(&format!(
                r#"{{"userId":"7001","id":{},"svtId":{},"lv":{},"exp":{},"limitCount":4,"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,"hp":{},"atk":{},"createdAt":1700000000}}"#,
                5000 + it,
                100100 + it % 400,
                it % 120,
                it * 37,
                1000 + it,
                900 + it
            ));
        }
        out.push_str(r#"]},"serverTime":1800000000}}"#);
        out.into_bytes()
    }

    fn probe_battle(rows: usize, turn: Option<usize>) -> Vec<u8> {
        let n = turn.unwrap_or(0);
        let mut out = String::from(
            r#"{"response":[{"nid":"battle_result","resCode":"00","success":{"battleResult":1,"phaseClearQp":1500,"firstClearRewardQp":0,"resultDropInfos":["#,
        );
        let list = |count: usize, f: &dyn Fn(usize) -> String| {
            (1..=count).map(f).collect::<Vec<_>>().join(",")
        };
        out.push_str(&list(rows, &|it| format!(
            r#"{{"type":1,"objectId":{},"num":{},"limitCount":0,"lv":0,"rarity":0,"isRare":false,"originalNum":1}}"#,
            6500 + it,
            1 + it % 3
        )));
        out.push_str(r#"],"oldUserGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000000,"qp":1000,"actMax":140,"actRecoverAt":1800000000}],"oldUserSvtCollection":["#);
        out.push_str(&list(6, &|it| {
            format!(
                r#"{{"userId":"7001","svtId":{},"friendship":{},"friendshipRank":5,"status":1}}"#,
                100100 + it,
                1000 * it
            )
        }));
        out.push_str(r#"],"oldUserSvt":["#);
        out.push_str(&list(6, &|it| {
            format!(
                r#"{{"userId":"7001","id":{},"svtId":{},"lv":90,"exp":{},"limitCount":4}}"#,
                5000 + it,
                100100 + it,
                it * 37
            )
        }));
        out.push_str(r#"],"myDeck":{"svts":["#);
        out.push_str(&list(6, &|it| format!(
            r#"{{"id":{it},"userSvtId":{},"userSvtEquipIds":[{}],"isFollowerSvt":false,"npcFollowerSvtId":0}}"#,
            5000 + it,
            9000 + it
        )));
        out.push_str(r#"]}}}],"cache":{"updated":{"userItem":["#);
        out.push_str(&list(rows, &|it| {
            format!(
                r#"{{"userId":"7001","itemId":{},"num":{}}}"#,
                6500 + it,
                it * 3 + n
            )
        }));
        out.push_str(r#"],"userSvt":["#);
        out.push_str(&list(6, &|it| format!(
            r#"{{"userId":"7001","id":{},"svtId":{},"lv":90,"exp":{},"limitCount":4,"hp":{},"atk":{}}}"#,
            5000 + it,
            100100 + it,
            it * 41 + n,
            10000 + it,
            9000 + it
        )));
        out.push_str(&format!(
            r#"],"userQuest":[{{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,"challengeNum":10,"isEternalOpen":false,"keyCountRemain":0}}],"userGame":[{{"userId":"7001","name":"Probe","lv":150,"exp":{},"qp":2500,"actMax":140,"actRecoverAt":1800000300}}]}},"serverTime":1800000000}}}}"#,
            1_000_100 + n
        ));
        out.into_bytes()
    }

    #[test]
    #[ignore]
    fn rust_battle_merge_shapes_on_the_pc() {
        let t0: i64 = 1_800_000_100;
        let root =
            std::env::temp_dir().join(format!("fga-c2-battle-shapes-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        std::fs::create_dir_all(&root).unwrap();
        let mut rig = EngineRig::new(&root);
        rig.respond("login/top", &probe_login(26_500), t0);
        rig.script_start(t0 + 1);
        let mut now = t0 + 2;
        let mut turn = 0usize;
        let mut lines = Vec::new();
        for (label, changing) in [
            ("probe (same body)", false),
            ("production (userSvt changes)", true),
            ("probe (same body) again", false),
            ("production again", true),
        ] {
            let mut per_round: Vec<Vec<(&'static str, f64)>> = Vec::new();
            let values = measure_prepared(
                || {
                    now += 1;
                    turn += 1;
                    (probe_battle(60, changing.then_some(turn)), now)
                },
                |(bytes, at)| {
                    rig.respond("battle/result", bytes, *at);
                    per_round.push(rig.stages.clone());
                },
            );
            let last = &per_round[per_round.len() - ROUNDS..];
            let merge: Vec<f64> = last
                .iter()
                .map(|r| {
                    r.iter()
                        .find(|(n, _)| *n == "merge")
                        .map_or(0.0, |(_, v)| *v)
                })
                .collect();
            let run: Vec<f64> = last
                .iter()
                .map(|r| r.iter().find(|(n, _)| *n == "run").map_or(0.0, |(_, v)| *v))
                .collect();
            lines.push(format!(
                "C2 PC BATTLE SHAPE {label:<30} total {:.4} merge {:.4} run {:.4} ms",
                median(&values),
                median(&merge),
                median(&run)
            ));
        }
        rig.script_end();
        drop(rig);
        std::fs::remove_dir_all(&root).unwrap();
        for line in lines {
            println!("{line}");
        }
    }

    #[test]
    #[ignore]
    fn rust_engine_times_on_the_pc() {
        let Some(dir) = std::env::var_os("FGA_C2_SPEED_DIR").map(PathBuf::from) else {
            println!("c2 engine speed: skipped, FGA_C2_SPEED_DIR is not set");
            return;
        };
        let read = |name: &str| std::fs::read(dir.join(name)).unwrap();
        let login = read("engine-login.json");
        let top = read("engine-friend-top.json");
        let list = read("engine-follower-list.json");
        let home = read("engine-home.json");
        let item = read("engine-item.json");
        let battle = read("engine-battle-result.json");
        let t0: i64 = 1_800_000_100;
        let root = std::env::temp_dir().join(format!("fga-c2-engine-speed-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        std::fs::create_dir_all(&root).unwrap();
        let mut rig = EngineRig::new(&root);
        rig.respond("login/top", &login, t0);
        rig.respond("friend/top", &top, t0 + 1);
        rig.respond("follower/list", &list, t0 + 2);
        rig.respond("home/top", &engine_body(&home, 1), t0 + 3);
        rig.respond("item/use", &engine_body(&item, 9), t0 + 4);
        assert!(rig.accounts.join("7001").join(PERIOD_FILE).is_file());
        rig.script_start(t0 + 5);
        rig.respond("battle/result", &engine_body(&battle, 1), t0 + 6);
        assert_eq!(rig.battles, 1);
        rig.script_end();
        rig.engine.save_state("7001").unwrap();
        let folder = rig.accounts.join("7001");
        assert!(
            std::fs::read(folder.join("account-state.json")).unwrap()
                == read("engine-kotlin-state.json"),
            "the engine state differs from Kotlin"
        );
        assert!(
            std::fs::read(folder.join("friends.json")).unwrap()
                == read("engine-kotlin-friends.json"),
            "the engine roster differs from Kotlin"
        );
        let mut now = t0 + 7;
        let mut counter = 1000;
        let mut results: Vec<(&str, Vec<f64>)> = Vec::new();
        let mut stages: Vec<(&str, Vec<(&'static str, f64)>)> = Vec::new();
        let mut row = |rig: &mut EngineRig,
                       label: &'static str,
                       path: &str,
                       body: &mut dyn FnMut() -> Vec<u8>,
                       results: &mut Vec<(&str, Vec<f64>)>| {
            let mut per_round: Vec<Vec<(&'static str, f64)>> = Vec::new();
            let values = measure_prepared(
                || {
                    now += 1;
                    (body(), now)
                },
                |(bytes, at)| {
                    rig.respond(path, bytes, *at);
                    per_round.push(rig.stages.clone());
                },
            );
            let last = &per_round[per_round.len() - ROUNDS..];
            let names: Vec<&'static str> = last[0].iter().map(|(n, _)| *n).collect();
            let medians = names
                .iter()
                .map(|name| {
                    let values: Vec<f64> = last
                        .iter()
                        .map(|r| r.iter().find(|(n, _)| n == name).map_or(0.0, |(_, v)| *v))
                        .collect();
                    (*name, median(&values))
                })
                .collect();
            stages.push((label, medians));
            results.push((label, values));
        };
        row(
            &mut rig,
            "login/top",
            "login/top",
            &mut || login.clone(),
            &mut results,
        );
        row(
            &mut rig,
            "friend/top",
            "friend/top",
            &mut || top.clone(),
            &mut results,
        );
        row(
            &mut rig,
            "follower/list",
            "follower/list",
            &mut || list.clone(),
            &mut results,
        );
        row(
            &mut rig,
            "home/top",
            "home/top",
            &mut || {
                counter += 1;
                engine_body(&home, counter)
            },
            &mut results,
        );
        row(
            &mut rig,
            "item/use outside",
            "item/use",
            &mut || {
                counter += 1;
                engine_body(&item, counter)
            },
            &mut results,
        );
        results.push((
            "save account-state.json",
            measure_prepared(|| (), |_| rig.engine.save_state("7001").unwrap()),
        ));
        let mut at = t0 + 100_000;
        for start in [true, false] {
            let mut values = Vec::new();
            for i in 0..BATTLE_WARM_UP + ROUNDS {
                at += 1;
                if start {
                    rig.script_end();
                } else {
                    rig.script_start(at);
                }
                let begin = Instant::now();
                if start {
                    rig.script_start(at);
                } else {
                    rig.script_end();
                }
                let elapsed = begin.elapsed().as_secs_f64() * 1e3;
                if i >= BATTLE_WARM_UP {
                    values.push(elapsed);
                }
            }
            results.push((if start { "script start" } else { "script end" }, values));
        }
        rig.script_start(at + 1);
        row(
            &mut rig,
            "battle/result in a run",
            "battle/result",
            &mut || {
                counter += 1;
                engine_body(&battle, counter)
            },
            &mut results,
        );
        rig.script_end();
        drop(rig);
        std::fs::remove_dir_all(&root).unwrap();
        for (label, values) in &results {
            let rounds: Vec<String> = values.iter().map(|v| format!("{v:.4}")).collect();
            println!(
                "C2 PC RUST ENGINE {label:<28} median {:.4} ms rounds {}",
                median(values),
                rounds.join(", ")
            );
            if let Some((_, s)) = stages.iter().find(|(l, _)| l == label) {
                let parts: Vec<String> = s.iter().map(|(n, v)| format!("{n} {v:.4}")).collect();
                println!("C2 PC RUST ENGINE {:<28} stages {}", "", parts.join(", "));
            }
        }
        println!(
            "C2 PC RUST ENGINE warm-up={BATTLE_WARM_UP} rounds={ROUNDS} login bytes={} friend/top bytes={} follower/list bytes={}",
            login.len(),
            top.len(),
            list.len()
        );
    }
}
