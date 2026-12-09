#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::ParsedResponse;
    use fga_capture::friend_fields::diagnostic_bytes;
    use fga_capture::merge::{Merge, merge};
    use fga_capture::roster::{ReadRoster, RosterUpdate, read_friends, update};
    use fga_capture::routing::OwnUserId;
    use fga_capture::run::RunSession;
    use fga_capture::state::{AccountState, ReadState, read_state};
    use fga_capture::summary::AccountSummary;
    use serde_json::Value;
    use std::collections::{BTreeMap, HashMap};
    use std::path::{Path, PathBuf};
    use std::sync::Arc;

    #[derive(Default)]
    struct Tally {
        flows: usize,
        lines: usize,
        steps: usize,
        changed: usize,
        roster_lines: BTreeMap<String, usize>,
        roster_changed: usize,
        diagnostics: usize,
        resets: BTreeMap<String, usize>,
        op_lines: usize,
        run_calls: BTreeMap<String, usize>,
        run_responses: usize,
        delivered: usize,
        finished: usize,
        differences: Vec<String>,
    }

    fn state_ref(
        value: &Value,
        chain: &HashMap<String, Arc<AccountState>>,
    ) -> Result<Option<Arc<AccountState>>, String> {
        match value {
            Value::Null => Ok(None),
            Value::Object(o) if o.contains_key("chain") => {
                let id = o["chain"].as_str().unwrap();
                chain
                    .get(id)
                    .cloned()
                    .map(Some)
                    .ok_or_else(|| format!("no chain for {id}"))
            }
            Value::Object(o) => match read_state(o["reset"].as_str().unwrap().as_bytes()) {
                ReadState::Loaded(loaded) => Ok(Some(Arc::new(loaded.state))),
                other => Err(format!("reset state {other:?}")),
            },
            other => panic!("state reference {other}"),
        }
    }

    fn text_or_null(text: Option<&[u8]>) -> Value {
        match text {
            Some(t) => Value::String(String::from_utf8(t.to_vec()).unwrap()),
            None => Value::Null,
        }
    }

    fn after_call(session: &RunSession, call: &Value) -> bool {
        session.account_id() == call["accountId"].as_str()
            && session.expected_server() == call["expectedServer"].as_str()
    }

    fn op_line(
        label: &str,
        step: &Value,
        session: &mut RunSession,
        chain: &HashMap<String, Arc<AccountState>>,
        tally: &mut Tally,
    ) {
        tally.op_lines += 1;
        for call in step["run"].as_array().unwrap() {
            let name = call["call"].as_str().unwrap();
            *tally.run_calls.entry(name.to_owned()).or_insert(0) += 1;
            let mut diff = |d: String| tally.differences.push(format!("{label} {name}: {d}"));
            let state = match name {
                "newSession" | "discard" => None,
                _ => match state_ref(&call["state"], chain) {
                    Ok(state) => state,
                    Err(e) => {
                        diff(e);
                        continue;
                    }
                },
            };
            match name {
                "newSession" => *session = RunSession::new(),
                "discard" => session.discard(),
                "start" => {
                    if let Err(e) = session.start(
                        call["running"].as_bool().unwrap(),
                        state.as_ref(),
                        call["currentId"].as_str(),
                        call["server"].as_str(),
                    ) {
                        diff(format!("failure {e:?}"));
                    }
                }
                "setRunning" => {
                    if let Err(e) =
                        session.set_running(call["value"].as_bool().unwrap(), state.as_ref())
                    {
                        diff(format!("failure {e:?}"));
                    }
                }
                "stopCollection" => session.stop_collection(state.as_ref()),
                "finish" => {
                    let gains = match session.finish(state.as_ref()) {
                        Ok(gains) => gains,
                        Err(e) => {
                            diff(format!("failure {e:?}"));
                            continue;
                        }
                    };
                    tally.finished += 1;
                    let times = i32::try_from(call["timesRan"].as_i64().unwrap()).unwrap();
                    let finished = gains.as_ref().map(|g| g.to_kotlin_json().unwrap());
                    let stored = gains.as_ref().map(|g| {
                        g.with_run_count(times)
                            .unwrap()
                            .summarized()
                            .unwrap()
                            .to_kotlin_json()
                            .unwrap()
                    });
                    let detail = gains.as_ref().map(|g| g.detail_json().unwrap());
                    if text_or_null(finished.as_deref()) != call["finish"] {
                        diff("finished run".into());
                    }
                    if text_or_null(stored.as_deref()) != call["stored"] {
                        diff("stored run".into());
                    }
                    if text_or_null(detail.as_deref()) != call["detail"] {
                        diff("battle detail".into());
                    }
                }
                other => panic!("{label}: call {other}"),
            }
            if !after_call(session, call) {
                tally
                    .differences
                    .push(format!("{label} {name}: account or server after the call"));
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn run_response(
        label: &str,
        step: &Value,
        path: &str,
        parsed: &ParsedResponse,
        previous: Option<&Arc<AccountState>>,
        next: Option<&Arc<AccountState>>,
        session: &mut RunSession,
        tally: &mut Tally,
    ) {
        let record = &step["run"];
        tally.run_responses += 1;
        let responded = session.respond(
            path,
            record["server"].as_str(),
            parsed,
            previous,
            next,
            record["routedId"].as_str().unwrap(),
            step["t"].as_i64().unwrap(),
        );
        if let Some(failure) = responded.failure {
            tally
                .differences
                .push(format!("{label} run: failure {failure:?}"));
        }
        if responded.delivered.is_some() != record["delivered"].as_bool().unwrap() {
            tally.differences.push(format!("{label} run: delivered"));
        }
        if let Some(battle) = &responded.delivered {
            tally.delivered += 1;
            let mut text = Vec::new();
            c2::battle_text(battle.as_ref(), &mut text);
            if record["battle"].as_str().map(str::as_bytes) != Some(text.as_slice()) {
                tally.differences.push(format!("{label} run: battle"));
            }
        }
        if !after_call(session, record) {
            tally
                .differences
                .push(format!("{label} run: account or server after the call"));
        }
    }

    fn replay(file: &Path, tally: &mut Tally) {
        let text = std::fs::read_to_string(file).unwrap();
        let mut lines = text.lines();
        let header: Value = serde_json::from_str(lines.next().unwrap()).unwrap();
        assert_eq!(header["format"], 3);
        let flow = header["flow"].as_str().unwrap().to_owned();
        tally.flows += 1;
        let mut chain: HashMap<String, Arc<AccountState>> = HashMap::new();
        let mut friends: HashMap<String, Vec<u8>> = HashMap::new();
        let mut session = RunSession::new();
        for line in lines.filter(|l| !l.is_empty()) {
            let step: Value = serde_json::from_str(line).unwrap();
            let n = step["n"].as_u64().unwrap();
            if step.get("op").is_some() {
                op_line(&format!("{flow} #{n}"), &step, &mut session, &chain, tally);
                continue;
            }
            tally.lines += 1;
            if !step["roster"].is_null() {
                roster_step(&flow, &step, &mut friends, tally);
            }
            if step["apply"].is_null() {
                continue;
            }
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
            let next_state = match &merged.result {
                Merge::Changed(next) => Some(next.clone()),
                Merge::Unchanged => previous.clone(),
                _ => None,
            };
            if !step["run"].is_null() {
                run_response(
                    &format!("{flow} #{n}"),
                    &step,
                    &path,
                    &parsed,
                    previous.as_ref(),
                    next_state.as_ref(),
                    &mut session,
                    tally,
                );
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

    fn same(expected: &Value, bytes: Option<&[u8]>) -> bool {
        match bytes {
            None => expected.is_null(),
            Some(bytes) => {
                expected["sha256"] == c2::sha256_hex(bytes).as_str()
                    && expected["len"] == bytes.len()
                    && expected
                        .get("utf8")
                        .is_none_or(|u| u.as_str().unwrap().as_bytes() == bytes)
            }
        }
    }

    fn facts(parsed: &ParsedResponse) -> Value {
        let user_id = match &parsed.facts.user_id {
            OwnUserId::None => serde_json::json!({"kind": "none"}),
            OwnUserId::One(id) => {
                serde_json::json!({"kind": "one", "id": String::from_utf8_lossy(id)})
            }
            OwnUserId::Conflict => serde_json::json!({"kind": "conflict"}),
        };
        serde_json::json!({
            "userId": user_id,
            "friendOwner": parsed.facts.friend_owner.as_deref().map(String::from_utf8_lossy),
            "hasFollowerInfo": parsed.facts.has_follower_info,
            "replacesAccount": parsed.replaces_account,
        })
    }

    fn roster_step(
        flow: &str,
        step: &Value,
        friends: &mut HashMap<String, Vec<u8>>,
        tally: &mut Tally,
    ) {
        let n = step["n"].as_u64().unwrap();
        let record = &step["roster"];
        let target = step["target"].as_str().unwrap();
        let path = c2::path_of(target);
        *tally.roster_lines.entry(path.clone()).or_insert(0) += 1;
        let mut diff = |d: String| tally.differences.push(format!("{flow} #{n} roster: {d}"));
        let payload = c2::base64(step["payload"].as_str().unwrap());
        let parsed = match fga_capture::parse_response(&path, &payload, step["encoding"].as_str()) {
            Ok(parsed) => parsed,
            Err(e) => {
                diff(format!("refused {e:?}"));
                return;
            }
        };
        if facts(&parsed) != record["facts"] {
            diff(format!("facts {} vs {}", facts(&parsed), record["facts"]));
        }
        let now = step["t"].as_i64().unwrap();
        let server: &[u8] = if target.contains("game.fate-go.jp") {
            b"JP"
        } else {
            b"KR"
        };
        let diagnostic = diagnostic_bytes(&parsed, server, now);
        if diagnostic.is_some() {
            tally.diagnostics += 1;
        }
        if !same(&record["diagnostic"], diagnostic.as_deref()) {
            diff("diagnostic bytes".into());
        }
        let Some(id) = record["target"].as_str() else {
            if record["changed"] != false {
                diff("changed without a target".into());
            }
            return;
        };
        let before: Option<Vec<u8>> = match &record["previous"] {
            Value::Null => None,
            Value::String(s) if s == "chain" => match friends.get(id) {
                Some(bytes) => Some(bytes.clone()),
                None => {
                    diff(format!("no roster chain for {id}"));
                    return;
                }
            },
            Value::Object(reset) => Some(reset["reset"].as_str().unwrap().as_bytes().to_vec()),
            other => panic!("{flow} #{n}: roster previous {other}"),
        };
        let has_roster = !record["friendCountBefore"].is_null();
        let conflict = parsed.facts.user_id == OwnUserId::Conflict;
        let called =
            !conflict && (path == "friend/top" || (has_roster && parsed.facts.has_follower_info));
        let previous = match (has_roster, before.as_deref().map(read_friends)) {
            (true, Some(ReadRoster::Loaded(roster))) => Some(roster),
            _ => None,
        };
        let result = if called {
            update(
                previous.as_ref(),
                &parsed,
                now,
                parsed.facts.user_id.is_present(),
                0,
            )
        } else {
            RosterUpdate::NoChange
        };
        let after = match &result {
            RosterUpdate::Changed(changed) => {
                tally.roster_changed += 1;
                if record["friendCount"] != changed.friend_count
                    || record["friendUpdatedAt"] != changed.updated_at
                {
                    diff("friend count or update time".into());
                }
                Some(changed.roster.to_bytes().unwrap())
            }
            RosterUpdate::NoChange => before,
            RosterUpdate::Failure(f) => {
                diff(format!("failure {f:?}"));
                return;
            }
        };
        if record["changed"] != matches!(result, RosterUpdate::Changed(_)) {
            diff(format!("changed {} vs {result:?}", record["changed"]));
        }
        if !same(&record["friends"], after.as_deref()) {
            diff("friends.json bytes".into());
        }
        if let Some(bytes) = after {
            friends.insert(id.to_owned(), bytes);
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
            "c2 steps {label}: flows={} lines={} steps={} changed={} resets={} roster lines={:?} roster changed={} diagnostics={} op lines={} run calls={:?} run responses={} delivered={} finished={} differences={}",
            tally.flows,
            tally.lines,
            tally.steps,
            tally.changed,
            tally.resets.len(),
            tally.roster_lines,
            tally.roster_changed,
            tally.diagnostics,
            tally.op_lines,
            tally.run_calls,
            tally.run_responses,
            tally.delivered,
            tally.finished,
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
        assert_eq!(tally.lines, 93);
        assert_eq!(tally.steps, 92);
        assert_eq!(tally.roster_lines.values().sum::<usize>(), 11);
        assert_eq!(tally.op_lines, 69);
        assert_eq!(tally.run_calls.values().sum::<usize>(), 75);
        assert_eq!(tally.run_calls.get("finish"), Some(&4));
        assert_eq!(tally.run_responses, 92);
        assert_eq!(tally.delivered, 8);
        assert_eq!(tally.finished, 4);
        assert!(tally.changed > 0 && tally.roster_changed > 0 && tally.diagnostics > 0);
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
            "c2 steps recorded: flows={} lines={} steps={} changed={} resets={} roster lines={:?} roster changed={} diagnostics={} op lines={} run calls={:?} run responses={} delivered={} finished={} differences={}",
            tally.flows,
            tally.lines,
            tally.steps,
            tally.changed,
            tally.resets.len(),
            tally.roster_lines,
            tally.roster_changed,
            tally.diagnostics,
            tally.op_lines,
            tally.run_calls,
            tally.run_responses,
            tally.delivered,
            tally.finished,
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
