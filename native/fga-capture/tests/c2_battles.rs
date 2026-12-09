#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::ParsedResponse;
    use fga_capture::battle::BattleRead;
    use fga_capture::captured::{CapturedBattle, captured_battle};
    use fga_capture::gains::{BattleFailure, RunGains, battle_gains};
    use fga_capture::merge::{Merge, merge};
    use fga_capture::meter::EXTRACT_LIMIT;
    use fga_capture::run::RunSession;
    use fga_capture::state::{AccountState, ReadState, read_state};
    use fga_capture::{Options, parse_response, parse_response_with};
    use serde_json::Value;
    use std::collections::HashMap;
    use std::path::{Path, PathBuf};
    use std::sync::Arc;

    fn quote(text: &[u8], out: &mut Vec<u8>) {
        out.push(b'"');
        for &b in text {
            assert!(b >= 0x20, "control byte in a corpus value");
            if b == b'"' || b == b'\\' {
                out.push(b'\\');
            }
            out.push(b);
        }
        out.push(b'"');
    }

    fn text_or_null(text: Option<&[u8]>, out: &mut Vec<u8>) {
        match text {
            Some(t) => quote(t, out),
            None => out.extend_from_slice(b"null"),
        }
    }

    fn covers(value: &Value, out: &mut Vec<u8>) {
        out.push(b'[');
        for (i, c) in value.as_array().unwrap().iter().enumerate() {
            if i > 0 {
                out.push(b',');
            }
            quote(c.as_str().unwrap().as_bytes(), out);
        }
        out.push(b']');
    }

    fn state_of(bytes: &[u8]) -> Arc<AccountState> {
        match read_state(bytes) {
            ReadState::Loaded(loaded) => Arc::new(loaded.state),
            other => panic!("state {other:?}"),
        }
    }

    fn names(dir: &Path, suffix: &str) -> Vec<String> {
        let mut list: Vec<String> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().into_string().unwrap())
            .filter_map(|n| n.strip_suffix(suffix).map(str::to_owned))
            .collect();
        list.sort();
        list
    }

    fn battles_dir() -> PathBuf {
        c2::c2_dir().join("battles")
    }

    #[derive(Default)]
    struct Tally {
        cases: usize,
        compared: usize,
        gains: usize,
        captured: usize,
        runs: usize,
        no_result: usize,
        differences: Vec<String>,
    }

    fn case(name: &str, tally: &mut Tally) {
        let dir = battles_dir().join("cases");
        let meta = c2::read_json(&dir.join(format!("{name}.meta.json")));
        let golden = std::fs::read(dir.join(format!("{name}.golden.json"))).unwrap();
        let golden_value: Value = serde_json::from_slice(&golden).unwrap();
        let body = std::fs::read(dir.join(format!("{name}.body"))).unwrap();
        let previous = std::fs::read(dir.join(format!("{name}.prev.json")))
            .ok()
            .map(|b| state_of(&b));
        let path = meta["path"].as_str().unwrap();
        let now = meta["now"].as_i64().unwrap();
        tally.cases += 1;
        let mut out = Vec::new();
        out.extend_from_slice(b"{\"parse\":");
        let parsed = parse_response(path, &body, None);
        let Ok(parsed) = parsed else {
            out.extend_from_slice(b"\"refused\"}");
            if out != golden {
                tally.differences.push(format!("{name}: parse"));
            }
            return;
        };
        out.extend_from_slice(b"\"ok\",\"merge\":");
        let merged = merge(previous.as_ref(), &parsed, path, now, 0);
        let next = match &merged.result {
            Merge::Changed(next) => Some(next.clone()),
            Merge::Unchanged => previous.clone(),
            _ => None,
        };
        quote(c2::result_name(&merged.result).as_bytes(), &mut out);
        let expected_next = std::fs::read(dir.join(format!("{name}.next.json"))).ok();
        if let Merge::Changed(next) = &merged.result
            && Some(next.to_bytes().unwrap()) != expected_next
        {
            tally.differences.push(format!("{name}: next state bytes"));
        }
        let gains = battle_gains(&parsed, previous.as_deref(), now).unwrap();
        out.extend_from_slice(b",\"battleGains\":");
        let gains_text = gains.as_ref().map(|g| g.to_kotlin_json().unwrap());
        text_or_null(gains_text.as_deref(), &mut out);
        out.extend_from_slice(b",\"capturedBattle\":");
        let captured = captured_battle(&parsed, previous.as_deref()).unwrap();
        c2::battle_text(captured.as_ref(), &mut out);
        out.extend_from_slice(b",\"runGains\":");
        let run_text = match gains {
            Some(g) => {
                let mut run = RunGains::start(previous.as_deref()).unwrap();
                run.add(g).unwrap();
                Some(
                    run.finish(next.as_deref())
                        .unwrap()
                        .to_kotlin_json()
                        .unwrap(),
                )
            }
            None => None,
        };
        text_or_null(run_text.as_deref(), &mut out);
        out.extend_from_slice(b",\"covers\":");
        covers(&golden_value["covers"], &mut out);
        out.push(b'}');
        tally.compared += 1;
        if gains_text.is_some() {
            tally.gains += 1;
        } else {
            tally.no_result += 1;
        }
        if captured.is_some() {
            tally.captured += 1;
        }
        if out != golden {
            tally.differences.push(format!(
                "{name}:\n rust   {}\n kotlin {}",
                String::from_utf8_lossy(&out),
                String::from_utf8_lossy(&golden)
            ));
        }
    }

    fn sequence(name: &str, tally: &mut Tally) -> usize {
        let dir = battles_dir().join("runs");
        let input = c2::read_json(&dir.join(format!("{name}.json")));
        let golden = std::fs::read(dir.join(format!("{name}.golden.json"))).unwrap();
        let states: HashMap<String, Arc<AccountState>> = input["states"]
            .as_object()
            .unwrap()
            .iter()
            .map(|(k, v)| (k.clone(), state_of(v.as_str().unwrap().as_bytes())))
            .collect();
        let ids: Vec<&str> = input["ids"]
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v.as_str().unwrap())
            .collect();
        let state = |call: &Value, key: &str| call[key].as_str().map(|s| states[s].clone());
        let text = |call: &Value, key: &str| call[key].as_str().map(str::to_owned);
        let mut session = RunSession::new();
        let mut out = vec![b'['];
        let calls = input["calls"].as_array().unwrap();
        for (i, call) in calls.iter().enumerate() {
            let mut record = Vec::new();
            match call["call"].as_str().unwrap() {
                "start" => session
                    .start(
                        call["running"].as_bool().unwrap(),
                        state(call, "state").as_ref(),
                        text(call, "currentId").as_deref(),
                        text(call, "server").as_deref(),
                    )
                    .unwrap(),
                "setRunning" => session
                    .set_running(
                        call["value"].as_bool().unwrap(),
                        state(call, "state").as_ref(),
                    )
                    .unwrap(),
                "collect" => {
                    let path = call["path"].as_str().unwrap();
                    let server = text(call, "server");
                    let body = input["bodies"][call["body"].as_str().unwrap()]
                        .as_str()
                        .unwrap();
                    let parsed = parse_response(path, body.as_bytes(), None).unwrap();
                    let previous = state(call, "previous");
                    let next = state(call, "next");
                    let now = call["now"].as_i64().unwrap();
                    match text(call, "routedId") {
                        Some(routed) => {
                            let responded = session.respond(
                                path,
                                server.as_deref(),
                                &parsed,
                                previous.as_ref(),
                                next.as_ref(),
                                &routed,
                                now,
                            );
                            assert_eq!(responded.failure, None, "{name} #{i}");
                            if let Some(battle) = responded.delivered {
                                record.extend_from_slice(b",\"delivered\":{\"battle\":");
                                c2::battle_text(battle.as_ref(), &mut record);
                                record.push(b'}');
                            }
                        }
                        None => session
                            .collect(
                                path,
                                server.as_deref(),
                                &parsed,
                                previous.as_ref(),
                                next.as_ref(),
                                None,
                                now,
                            )
                            .unwrap(),
                    }
                }
                "finish" => {
                    let gains = session.finish(state(call, "state").as_ref()).unwrap();
                    let times = call["timesRan"].as_i64().unwrap() as i32;
                    record.extend_from_slice(b",\"finish\":");
                    let finished = gains.as_ref().map(|g| g.to_kotlin_json().unwrap());
                    text_or_null(finished.as_deref(), &mut record);
                    record.extend_from_slice(b",\"stored\":");
                    let stored = gains.as_ref().map(|g| {
                        g.with_run_count(times)
                            .unwrap()
                            .summarized()
                            .unwrap()
                            .to_kotlin_json()
                            .unwrap()
                    });
                    text_or_null(stored.as_deref(), &mut record);
                    record.extend_from_slice(b",\"detail\":");
                    let detail = gains.as_ref().map(|g| g.detail_json().unwrap());
                    text_or_null(detail.as_deref(), &mut record);
                }
                "stopCollection" => session.stop_collection(state(call, "state").as_ref()),
                "discard" => session.discard(),
                other => panic!("{name}: call {other}"),
            }
            if i > 0 {
                out.push(b',');
            }
            out.extend_from_slice(b"{\"collecting\":{");
            for (j, id) in ids.iter().enumerate() {
                if j > 0 {
                    out.push(b',');
                }
                quote(id.as_bytes(), &mut out);
                out.extend_from_slice(if session.collecting_for(id) {
                    b":true"
                } else {
                    b":false"
                });
            }
            out.extend_from_slice(b"},\"expectedServer\":");
            text_or_null(session.expected_server().map(str::as_bytes), &mut out);
            out.extend_from_slice(b",\"accountId\":");
            text_or_null(session.account_id().map(str::as_bytes), &mut out);
            out.extend_from_slice(&record);
            out.push(b'}');
        }
        out.push(b']');
        tally.runs += 1;
        if out != golden {
            tally.differences.push(format!(
                "{name}:\n rust   {}\n kotlin {}",
                String::from_utf8_lossy(&out),
                String::from_utf8_lossy(&golden)
            ));
        }
        calls.len()
    }

    #[test]
    fn every_battle_case_gives_the_kotlin_values() {
        let mut tally = Tally::default();
        for name in names(&battles_dir().join("cases"), ".golden.json") {
            case(&name, &mut tally);
        }
        println!(
            "c2 battles: cases={} compared={} gains={} no result={} captured={} differences={}",
            tally.cases,
            tally.compared,
            tally.gains,
            tally.no_result,
            tally.captured,
            tally.differences.len()
        );
        for d in &tally.differences {
            println!("difference: {d}");
        }
        assert_eq!(tally.cases, 134);
        assert_eq!(tally.compared, 134);
        assert_eq!(tally.gains, 123);
        assert_eq!(tally.captured, 123);
        assert_eq!(tally.differences, Vec::<String>::new());
    }

    #[test]
    fn every_run_sequence_gives_the_kotlin_values() {
        let mut tally = Tally::default();
        let mut calls = 0;
        for name in names(&battles_dir().join("runs"), ".golden.json") {
            calls += sequence(&name, &mut tally);
        }
        println!(
            "c2 runs: sequences={} calls={calls} differences={}",
            tally.runs,
            tally.differences.len()
        );
        for d in &tally.differences {
            println!("difference: {d}");
        }
        assert_eq!(tally.runs, 41);
        assert_eq!(calls, 182);
        assert_eq!(tally.differences, Vec::<String>::new());
    }

    fn amplifying_deck(rows: usize) -> Vec<u8> {
        let mut body =
            String::from(r#"{"response":[{"success":{"phaseClearQp":10,"myDeck":{"svts":["#);
        for i in 0..rows {
            if i > 0 {
                body.push(',');
            }
            body.push('0');
        }
        body.push_str(
            r#"]}}}],"cache":{"updated":{"userGame":[{"userId":"7001","exp":5}],"userQuest":[{"questId":3}]}}}"#,
        );
        body.into_bytes()
    }

    fn small_state() -> Arc<AccountState> {
        Arc::new(AccountState::new(
            vec![(
                Arc::new(b"userGame".to_vec()),
                Arc::new(br#"[{"userId":"7001","exp":1}]"#.to_vec()),
            )],
            Arc::new(b"[]".to_vec()),
            None,
            1,
            1,
        ))
    }

    fn refused_with(parsed: &ParsedResponse) -> Option<BattleFailure> {
        match parsed.battle.as_deref() {
            Some(BattleRead::Refused(over)) => Some((*over).into()),
            _ => None,
        }
    }

    fn same_state_and_facts(path: &str, refused: &ParsedResponse, full: &ParsedResponse) {
        assert_eq!(refused.sections, full.sections);
        assert_eq!(refused.response_text, full.response_text);
        assert_eq!(refused.facts, full.facts);
        assert_eq!(refused.replaces_account, full.replaces_account);
        let state = small_state();
        let merged = merge(Some(&state), refused, path, 1, 0);
        assert_eq!(merged, merge(Some(&state), full, path, 1, 0));
        assert!(matches!(merged.result, Merge::Changed(_)), "{path}");
    }

    #[test]
    fn an_amplifying_battle_result_is_refused_before_the_limit_and_keeps_its_state_and_facts() {
        let path = "battle/result";
        let body = amplifying_deck(1_300_000);
        let refused = parse_response(path, &body, None).unwrap();
        let unlimited = Options {
            extract_limit: usize::MAX,
            ..Options::default()
        };
        let full = parse_response_with(path, &body, None, unlimited).unwrap();
        let held = full.battle.as_deref().map_or(0, BattleRead::held_bytes);
        println!(
            "c2 extract {path}: body={} held without a limit={held}",
            body.len()
        );
        assert!(held > EXTRACT_LIMIT, "held {held} body {}", body.len());
        assert_eq!(refused_with(&refused), Some(BattleFailure::TooLarge));
        assert_eq!(refused_with(&full), None);
        assert!(refused.held_bytes() < full.held_bytes());
        same_state_and_facts(path, &refused, &full);
        let state = small_state();
        assert_eq!(
            battle_gains(&refused, Some(&state), 1),
            Err(BattleFailure::TooLarge)
        );
        assert_eq!(
            captured_battle(&refused, Some(&state)),
            Err(BattleFailure::TooLarge)
        );
        let gains = battle_gains(&full, Some(&state), 1).unwrap().unwrap();
        assert_eq!(gains.qp, Some(10));
        assert_eq!(gains.master_exp, Some(4));
        let mut session = RunSession::new();
        session
            .start(true, Some(&state), Some("7001"), Some("KR"))
            .unwrap();
        let responded = session.respond(
            path,
            Some("KR"),
            &refused,
            Some(&state),
            Some(&state),
            "7001",
            1,
        );
        assert_eq!(responded.failure, Some(BattleFailure::TooLarge));
        assert_eq!(responded.delivered, None);
        assert_eq!(session.end_state().map(|s| s.as_ref()), None);
        assert_eq!(session.run().map(|r| r.battles.len()), Some(0));
    }

    #[test]
    fn a_refused_battle_extraction_drops_the_battle_but_nothing_else() {
        let path = "battle/result";
        let body = amplifying_deck(2_000);
        let small = Options {
            extract_limit: 10_000,
            ..Options::default()
        };
        let refused = parse_response_with(path, &body, None, small).unwrap();
        let full = parse_response(path, &body, None).unwrap();
        assert_eq!(refused_with(&refused), Some(BattleFailure::TooLarge));
        assert_eq!(refused_with(&full), None);
        same_state_and_facts(path, &refused, &full);
        assert!(battle_gains(&full, None, 1).unwrap().is_some());
        let captured = captured_battle(&full, None).unwrap().unwrap();
        assert_eq!(captured.bond, None);
        assert_eq!(captured.drops, None);
    }

    #[test]
    fn only_a_battle_result_with_a_result_row_holds_a_battle() {
        let body = amplifying_deck(3);
        for path in ["battle/setup", "item/use", "follower/list"] {
            let parsed = parse_response(path, &body, None).unwrap();
            assert!(parsed.battle.is_none(), "{path}");
            assert_eq!(battle_gains(&parsed, None, 1), Ok(None), "{path}");
        }
        let none = parse_response("battle/result", br#"{"response":[{"nid":"x"}]}"#, None).unwrap();
        assert!(none.battle.is_none());
        let some = parse_response("battle/result", &body, None).unwrap();
        assert!(some.battle.is_some());
        assert!(some.held_bytes() > none.held_bytes());
    }

    fn quest_result(quest: i64) -> ParsedResponse {
        let body = format!(
            r#"{{"response":[{{"success":{{"phaseClearQp":10,"resultDropInfos":[{{"type":2,"objectId":6001,"num":1}}]}}}}],"cache":{{"updated":{{"userQuest":[{{"questId":{quest}}}]}}}}}}"#
        );
        parse_response("battle/result", body.as_bytes(), None).unwrap()
    }

    #[test]
    fn a_run_over_its_cap_refuses_the_battle_but_still_delivers_it_and_keeps_the_run() {
        let state = small_state();
        let mut probe = RunSession::new();
        probe
            .start(true, Some(&state), Some("7001"), Some("KR"))
            .unwrap();
        let first = quest_result(1);
        assert_eq!(
            probe
                .respond(
                    "battle/result",
                    Some("KR"),
                    &first,
                    Some(&state),
                    Some(&state),
                    "7001",
                    1
                )
                .failure,
            None
        );
        let one = probe.held_bytes();
        let mut session = RunSession::with_run_cap(one);
        session
            .start(true, Some(&state), Some("7001"), Some("KR"))
            .unwrap();
        let ok = session.respond(
            "battle/result",
            Some("KR"),
            &first,
            Some(&state),
            Some(&state),
            "7001",
            1,
        );
        assert_eq!(ok.failure, None);
        assert!(ok.delivered.is_some());
        let second = quest_result(2);
        let over = session.respond(
            "battle/result",
            Some("KR"),
            &second,
            Some(&state),
            None,
            "7001",
            2,
        );
        assert_eq!(over.failure, Some(BattleFailure::TooLarge));
        let delivered = over.delivered.flatten().unwrap();
        assert_eq!(delivered.drops, Some(vec![(6001, 1)]));
        assert_eq!(session.run().map(|r| r.battles.len()), Some(1));
        assert!(session.end_state().is_some());
        let finished = session.finish(Some(&state)).unwrap().unwrap();
        assert_eq!(finished.battles.len(), 1);
        assert_eq!(finished.battles[0].quest_id, Some(1));
    }

    #[test]
    fn a_failed_finish_keeps_the_session_like_kotlin() {
        let item_state = Arc::new(AccountState::new(
            vec![(
                Arc::new(b"userItem".to_vec()),
                Arc::new(br#"[{"itemId":100,"num":3}]"#.to_vec()),
            )],
            Arc::new(b"[]".to_vec()),
            None,
            1,
            1,
        ));
        let mut session = RunSession::new();
        session
            .start(true, Some(&item_state), Some("7001"), Some("KR"))
            .unwrap();
        assert!(session.run().is_some());
        let broken = Arc::new(AccountState::new(
            vec![(
                Arc::new(b"userItem".to_vec()),
                Arc::new(b"[{\"itemId\":".to_vec()),
            )],
            Arc::new(b"[]".to_vec()),
            None,
            1,
            1,
        ));
        assert_eq!(
            session.finish(Some(&broken)).err(),
            Some(BattleFailure::Malformed)
        );
        assert!(session.collecting_for("7001"));
        assert!(session.run().is_some());
        assert!(session.finish(Some(&item_state)).unwrap().is_some());
        assert!(!session.collecting_for("7001"));
        assert!(session.run().is_none());
    }

    #[test]
    fn the_run_session_and_its_results_can_be_shared_between_threads() {
        fn shared<T: Send + Sync>() {}
        shared::<RunSession>();
        shared::<RunGains>();
        shared::<CapturedBattle>();
        shared::<BattleRead>();
    }
}
