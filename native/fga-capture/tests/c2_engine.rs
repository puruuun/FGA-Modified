#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
#[path = "support/reply.rs"]
mod reply;

#[cfg(test)]
mod checks {
    use super::c2;
    use super::reply::{self, J, has_lone, lossy};
    use fga_capture::engine::{Engine, EngineError, IndexView};
    use fga_capture::friend_fields::DIAGNOSTIC_FILE;
    use fga_capture::outside::Servers;
    use fga_capture::period_file::PERIOD_FILE;
    use fga_capture::roster::ROSTER_FILE;
    use fga_capture::state::{ReadState, STATE_FILE, read_state};
    use fga_capture::summary::snapshot_id;
    use serde_json::Value;
    use std::collections::BTreeMap;
    use std::path::{Path, PathBuf};

    #[derive(Default)]
    struct Tally {
        flows: usize,
        lines: usize,
        steps: usize,
        changed: usize,
        roster_lines: BTreeMap<String, usize>,
        roster_changed: usize,
        diagnostics: usize,
        handle_prefixes: usize,
        resets: BTreeMap<String, usize>,
        run_resets: usize,
        retains: usize,
        resident_checks: usize,
        prefetches: usize,
        loads: BTreeMap<String, usize>,
        diagnostic_writes: usize,
        op_lines: usize,
        run_calls: BTreeMap<String, usize>,
        run_responses: usize,
        delivered: usize,
        finished: usize,
        outside_lines: usize,
        outside_op_lines: usize,
        outside_calls: BTreeMap<String, usize>,
        restores: usize,
        hand_overs: usize,
        effects_run: usize,
        overwrites: Vec<String>,
        differences: Vec<String>,
    }

    struct Flow {
        capture: PathBuf,
        accounts: PathBuf,
        engine: Engine,
        open: Vec<J>,
        open_bytes: Vec<u8>,
        full: bool,
        candidate: u64,
    }

    struct Index {
        ids: Vec<String>,
        current: Option<String>,
        current_servers: Vec<(String, String)>,
        labels: BTreeMap<String, String>,
        times: BTreeMap<String, i64>,
        dirty: Vec<String>,
        resident: Vec<String>,
    }

    fn strings(value: &Value) -> Vec<String> {
        value
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v.as_str().unwrap().to_owned())
            .collect()
    }

    impl Index {
        fn of(value: &Value) -> Index {
            let object = value.as_object().expect("an index record");
            Index {
                ids: strings(&object["ids"]),
                current: object["current"].as_str().map(str::to_owned),
                current_servers: object["currentServers"]
                    .as_object()
                    .unwrap()
                    .iter()
                    .map(|(k, v)| (k.clone(), v.as_str().unwrap().to_owned()))
                    .collect(),
                labels: object["servers"]
                    .as_object()
                    .unwrap()
                    .iter()
                    .filter_map(|(k, v)| v.as_str().map(|s| (k.clone(), s.to_owned())))
                    .collect(),
                times: object["times"]
                    .as_object()
                    .unwrap()
                    .iter()
                    .map(|(k, v)| (k.clone(), v.as_i64().unwrap()))
                    .collect(),
                dirty: strings(&object["dirty"]),
                resident: strings(&object["resident"]),
            }
        }

        fn has(&self, id: &str) -> bool {
            self.ids.iter().any(|i| i == id)
        }

        fn is_current(&self, id: &str) -> bool {
            self.current.as_deref() == Some(id) || self.current_servers.iter().any(|(_, i)| i == id)
        }

        fn current_of(&self, server: &str) -> Option<&str> {
            self.current_servers
                .iter()
                .find(|(s, _)| s == server)
                .map(|(_, id)| id.as_str())
                .filter(|id| self.labels.get(*id).map(String::as_str) == Some(server))
        }

        fn current_set(&self) -> Vec<String> {
            let mut out: Vec<String> = self
                .current
                .iter()
                .cloned()
                .chain(self.current_servers.iter().map(|(_, id)| id.clone()))
                .collect();
            out.sort();
            out.dedup();
            out
        }

        fn view(&self) -> IndexView {
            IndexView {
                ids: self.ids.clone(),
                current: self.current_set(),
                server_current: self
                    .current_servers
                    .iter()
                    .filter(|(server, _)| self.current_of(server).is_some())
                    .cloned()
                    .collect(),
            }
        }

        fn keep(&self) -> Vec<String> {
            let mut out = self.current_set();
            out.extend(self.dirty.iter().cloned());
            out.sort();
            out.dedup();
            out
        }

        fn servers_for(&self, accounts: &[String]) -> Servers {
            accounts
                .iter()
                .filter_map(|id| self.labels.get(id).map(|s| (id.clone(), s.clone())))
                .collect()
        }
    }

    fn resident_ids(engine: &Engine) -> Vec<String> {
        let status = reply::parse(&engine.status().unwrap());
        let mut ids: Vec<String> = status
            .get("resident")
            .items()
            .iter()
            .map(|pair| pair.items().first().unwrap().text().unwrap())
            .collect();
        ids.sort();
        ids
    }

    fn retain_to(label: &str, index: &Index, flow: &Flow, tally: &mut Tally) {
        if let Err(e) = flow.engine.retain(&index.keep()) {
            tally
                .differences
                .push(format!("{label}: retain engine error {e:?}"));
            return;
        }
        tally.retains += 1;
        check_resident(label, index, flow, tally);
    }

    fn check_resident(label: &str, index: &Index, flow: &Flow, tally: &mut Tally) {
        tally.resident_checks += 1;
        let held = resident_ids(&flow.engine);
        if held != index.resident {
            tally.differences.push(format!(
                "{label}: resident {held:?} vs {:?}",
                index.resident
            ));
        }
    }

    fn open_accounts(engine: &Engine) -> Vec<String> {
        let answer = reply::parse(&engine.outside_accounts().unwrap());
        answer
            .get("accounts")
            .items()
            .iter()
            .map(|a| a.text().unwrap())
            .collect()
    }

    fn server_of_target(target: &str) -> &'static str {
        if target.contains("game.fate-go.jp") {
            "JP"
        } else {
            "KR"
        }
    }

    fn fresh(capture: &Path) -> Engine {
        let engine = Engine::new();
        engine.open(capture).unwrap();
        engine
    }

    fn ask(reply: Result<Vec<u8>, EngineError>) -> Result<J, String> {
        match reply {
            Ok(bytes) => {
                let value = reply::parse(&bytes);
                if value.get("schema").long() != Some(1) {
                    return Err("schema".into());
                }
                Ok(value)
            }
            Err(e) => Err(format!("engine error {e:?}")),
        }
    }

    fn with_disk(
        name: &str,
        engine: &Engine,
        tally: &mut Tally,
        call: &dyn Fn(&Engine) -> Result<Vec<u8>, EngineError>,
    ) -> Result<Vec<u8>, EngineError> {
        let mut reply = call(engine);
        for _ in 0..2 {
            let asked = reply
                .as_deref()
                .is_ok_and(|bytes| !reply::parse(bytes).get("needsDisk").is_null());
            if !asked {
                return reply;
            }
            *tally.loads.entry(name.to_owned()).or_insert(0) += 1;
            engine.load()?;
            reply = call(engine);
        }
        reply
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

    fn state_file(flow: &Flow, id: &str) -> Option<Vec<u8>> {
        std::fs::read(flow.accounts.join(id).join(STATE_FILE)).ok()
    }

    fn engine_state_equals(flow: &Flow, id: &str, expected: &[u8]) -> bool {
        let Ok(read) = flow.engine.read_state(id, None, false) else {
            return false;
        };
        let (header, _) = reply::state_parts(&read);
        if header.get("state").text().as_deref() == Some("resident")
            && flow.engine.save_state(id).is_err()
        {
            return false;
        }
        state_file(flow, id).as_deref() == Some(expected)
    }

    fn files(flow: &Flow) -> Value {
        let mut out = serde_json::Map::new();
        let mut folders: Vec<PathBuf> = std::fs::read_dir(&flow.accounts)
            .map(|e| e.map(|x| x.unwrap().path()).collect())
            .unwrap_or_default();
        folders.sort();
        for folder in folders {
            let file = folder.join(PERIOD_FILE);
            if !file.is_file() {
                continue;
            }
            let bytes = std::fs::read(&file).unwrap();
            let mut record = serde_json::Map::new();
            record.insert("sha256".into(), Value::String(c2::sha256_hex(&bytes)));
            record.insert("len".into(), Value::from(bytes.len()));
            if flow.full {
                record.insert(
                    "utf8".into(),
                    Value::String(String::from_utf8(bytes).unwrap()),
                );
            }
            out.insert(
                folder.file_name().unwrap().to_string_lossy().into_owned(),
                Value::Object(record),
            );
        }
        Value::Object(out)
    }

    #[derive(PartialEq)]
    enum Synced {
        Same,
        Overwritten,
        Missing,
    }

    fn sync(flow: &Flow, expected: &Value) -> Synced {
        if files(flow) == *expected {
            return Synced::Same;
        }
        let wanted = expected.as_object().unwrap();
        if wanted.values().any(|r| r.get("utf8").is_none()) {
            return Synced::Missing;
        }
        let mut folders: Vec<PathBuf> = std::fs::read_dir(&flow.accounts)
            .map(|e| e.map(|x| x.unwrap().path()).collect())
            .unwrap_or_default();
        folders.sort();
        for folder in folders {
            let file = folder.join(PERIOD_FILE);
            if file.is_file() {
                std::fs::remove_file(file).unwrap();
            }
        }
        for (id, record) in wanted {
            let folder = flow.accounts.join(id);
            std::fs::create_dir_all(&folder).unwrap();
            std::fs::write(folder.join(PERIOD_FILE), record["utf8"].as_str().unwrap()).unwrap();
        }
        Synced::Overwritten
    }

    fn entry_units(entry: &J) -> Option<Value> {
        let period = entry.get("period");
        let mut texts: Vec<Vec<u16>> = vec![
            entry.get("id").units().unwrap().to_vec(),
            entry.get("accountId").units().unwrap().to_vec(),
            period.get("accountId").units().unwrap().to_vec(),
        ];
        for source in period.get("sources").items() {
            texts.push(
                source
                    .get("source")
                    .get("path")
                    .units()
                    .map(<[u16]>::to_vec)
                    .unwrap_or_default(),
            );
        }
        texts
            .iter()
            .any(|t| has_lone(t))
            .then(|| Value::Array(texts.iter().map(|t| serde_json::json!(t)).collect()))
    }

    fn entry_matches(reply_bytes: &[u8], entry: &J, expected: &Value, names: &Value) -> bool {
        let account = lossy(entry.get("accountId").units().unwrap());
        let name = names[&account]
            .as_str()
            .map(str::to_owned)
            .unwrap_or_else(|| format!("#{account}"));
        let mut value = serde_json::json!({
            "id": lossy(entry.get("id").units().unwrap()),
            "accountId": account,
            "accountName": name,
            "startedAt": entry.get("startedAt").long().unwrap(),
            "endedAt": entry.get("endedAt").long().unwrap(),
        });
        let units = entry_units(entry);
        if let Some(units) = &units {
            value["utf16"] = units.clone();
        }
        let mut wanted = expected.clone();
        let Some(period_text) = wanted
            .as_object_mut()
            .and_then(|o| o.remove("period"))
            .and_then(|p| p.as_str().map(str::to_owned))
        else {
            return false;
        };
        if value != wanted {
            return false;
        }
        let expected_period = reply::parse(period_text.as_bytes());
        match &units {
            None => {
                expected_period == *entry.get("period")
                    && reply_bytes
                        .windows(period_text.len())
                        .any(|w| w == period_text.as_bytes())
            }
            Some(_) => expected_period.value() == entry.get("period").value(),
        }
    }

    fn entries_match(reply_bytes: &[u8], entries: &[J], expected: &Value, names: &Value) -> bool {
        let Some(list) = expected.as_array() else {
            return false;
        };
        list.len() == entries.len()
            && entries
                .iter()
                .zip(list)
                .all(|(e, x)| entry_matches(reply_bytes, e, x, names))
    }

    struct Responded<'a> {
        handle: u64,
        account: &'a str,
        server: &'a str,
        period_accounts: Vec<String>,
    }

    fn outside_calls(
        label: &str,
        step: &Value,
        response: Option<&Responded<'_>>,
        flow: &mut Flow,
        tally: &mut Tally,
    ) {
        tally.outside_lines += 1;
        let t = step["t"].as_i64().unwrap();
        for call in step["outside"].as_array().unwrap() {
            let name = call["call"].as_str().unwrap();
            *tally.outside_calls.entry(name.to_owned()).or_insert(0) += 1;
            let mut diffs: Vec<String> = Vec::new();
            match sync(flow, &call["filesBefore"]) {
                Synced::Same => {}
                Synced::Overwritten => tally.overwrites.push(format!("{label} {name}")),
                Synced::Missing => diffs.push("files before the call".into()),
            }
            let before = Index::of(&call["indexBefore"]);
            let after = Index::of(&call["index"]);
            let servers: Servers = match (name, response) {
                ("collect", Some(r)) => {
                    if r.period_accounts != open_accounts(&flow.engine) {
                        diffs.push(
                            "period accounts of the merge differ from the open periods".into(),
                        );
                    }
                    let mut accounts = r.period_accounts.clone();
                    accounts.push(r.account.to_owned());
                    before.servers_for(&accounts)
                }
                ("scriptStart", _) => before.servers_for(&open_accounts(&flow.engine)),
                _ => Servers::new(),
            };
            let candidate = format!("period-{}", flow.candidate);
            if call["periodId"].as_str() != Some(candidate.as_str()) {
                diffs.push(format!("candidate {candidate} vs {}", call["periodId"]));
            }
            let engine = &flow.engine;
            let reply = match name {
                "load" => {
                    if before.ids != strings(&call["ids"]) {
                        diffs.push("load ids are not the index order".into());
                    }
                    engine.outside_load(&before.ids)
                }
                "setRunning" => engine.outside_set_running(call["value"].as_bool().unwrap(), t),
                "scriptStart" => engine.outside_script_start(
                    call["battle"].as_bool().unwrap(),
                    call["server"].as_str().unwrap(),
                    &servers,
                    t,
                ),
                "scriptEnd" => engine.outside_script_end(),
                "serviceStop" => engine.outside_service_stop(t),
                "delete" => engine.outside_delete(call["id"].as_str().unwrap()),
                "clear" => engine.outside_clear(),
                "deleteEntry" => engine.outside_delete_entry(&c2::text_with_units(call, "id")),
                "publish" => engine.outside_publish(),
                "collect" => match response {
                    Some(r) => {
                        if call["server"].as_str() != Some(r.server) {
                            diffs.push("collect server".into());
                        }
                        engine.outside(r.handle, Some(r.server), &servers, t, &candidate)
                    }
                    None => panic!("{label}: collect without a response"),
                },
                other => panic!("{label}: outside call {other}"),
            };
            let bytes = match &reply {
                Ok(bytes) => bytes.clone(),
                Err(e) => {
                    tally
                        .differences
                        .push(format!("{label} outside {name}: engine error {e:?}"));
                    continue;
                }
            };
            let answer = reply::parse(&bytes);
            if name == "scriptEnd" {
                retain_to(&format!("{label} outside {name}"), &after, flow, tally);
                if !call["failure"].is_null() || !call["handOvers"].as_array().unwrap().is_empty() {
                    diffs.push("script end".into());
                }
                if files(flow) != call["files"] {
                    diffs.push("period files".into());
                }
                for d in diffs {
                    tally
                        .differences
                        .push(format!("{label} outside {name}: {d}"));
                }
                continue;
            }
            if name == "load" {
                for (k, restore) in answer.get("restores").items().iter().enumerate() {
                    let account = restore.get("account").text().unwrap();
                    let Some(summary_time) = before.times.get(&account).copied() else {
                        diffs.push(format!("restore of {account} without a summary time"));
                        continue;
                    };
                    let current = before.is_current(&account);
                    let restored = with_disk("restore", &flow.engine, tally, &|e| {
                        e.restore(k, summary_time, current)
                    });
                    match ask(restored) {
                        Ok(r) => {
                            if r.get("restore").text().as_deref() == Some("restored") {
                                tally.restores += 1;
                                if flow.engine.save_state(&account).is_err() {
                                    diffs.push("save after restore".into());
                                }
                            }
                        }
                        Err(e) => diffs.push(format!("restore {e}")),
                    }
                }
            }
            let names = &call["names"];
            let mut failed = !answer.get("failure").is_null();
            let mut failed_in = answer.get("failure").text().map(|f| match f.as_str() {
                "unsafeId" => "unsafeId",
                _ => "other",
            });
            let mut broke_at = None;
            let mut hand_overs: Vec<J> = Vec::new();
            for (k, effect) in answer.get("effects").items().iter().enumerate() {
                tally.effects_run += 1;
                let (kind, broke) = if let Some(account) = effect.get("save").text() {
                    let unless = effect.get("unlessStateFile").boolean().unwrap();
                    let skip = unless && flow.accounts.join(&account).join(STATE_FILE).is_file();
                    let broke = !skip && flow.engine.save_state(&account).is_err();
                    ("save", broke)
                } else if !effect.get("write").is_null() {
                    ("writePeriod", flow.engine.effect(k).is_err())
                } else if !effect.get("delete").is_null() {
                    ("deletePeriod", flow.engine.effect(k).is_err())
                } else if !effect.get("handOver").is_null() {
                    hand_overs.push(effect.get("handOver").clone());
                    ("handOver", false)
                } else {
                    flow.open = effect.get("publish").items().to_vec();
                    flow.open_bytes = bytes.clone();
                    ("publish", false)
                };
                if broke {
                    broke_at = Some(k);
                    failed_in = Some(kind);
                    failed = true;
                    break;
                }
            }
            let mut used = answer.get("periodIdUsed").boolean() == Some(true);
            if let Some(k) = broke_at {
                match ask(flow.engine.stopped_at(k)) {
                    Ok(stopped) if stopped.get("ok").boolean() == Some(true) => {
                        used = stopped.get("periodIdUsed").boolean() == Some(true);
                    }
                    _ => diffs.push("stopped at".into()),
                }
            }
            if used {
                flow.candidate += 1;
            }
            tally.hand_overs += hand_overs.len();
            if failed != !call["failure"].is_null() {
                diffs.push(format!("failure {failed} vs {}", call["failure"]));
            }
            if failed_in != call["failedIn"].as_str() {
                diffs.push(format!("failed in {failed_in:?} vs {}", call["failedIn"]));
            }
            if name != "load" && Some(used) != call["periodIdUsed"].as_bool() {
                diffs.push("period id used".into());
            }
            if !entries_match(&bytes, &hand_overs, &call["handOvers"], names) {
                diffs.push(format!("hand-overs vs {}", call["handOvers"]));
            }
            if !entries_match(&flow.open_bytes, &flow.open, &call["open"], names) {
                diffs.push(format!("open vs {}", call["open"]));
            }
            if files(flow) != call["files"] {
                diffs.push("period files".into());
            }
            for d in diffs {
                tally
                    .differences
                    .push(format!("{label} outside {name}: {d}"));
            }
            retain_to(&format!("{label} outside {name}"), &after, flow, tally);
        }
    }

    fn state_ref_check(
        label: &str,
        value: &Value,
        flow: &Flow,
        tally: &mut Tally,
    ) -> Result<(), String> {
        match value {
            Value::Null => Ok(()),
            Value::Object(o) if o.contains_key("chain") => Ok(()),
            Value::Object(o) => {
                let bytes = o["reset"].as_str().unwrap().as_bytes();
                let ReadState::Loaded(loaded) = read_state(bytes) else {
                    return Err(format!("{label}: reset state unreadable"));
                };
                let id = snapshot_id(&loaded.state)
                    .ok()
                    .flatten()
                    .ok_or_else(|| format!("{label}: reset state without an id"))?;
                tally.run_resets += 1;
                if !engine_state_equals(flow, &id, bytes) {
                    return Err(format!("{label}: engine state is not the reset state"));
                }
                Ok(())
            }
            other => panic!("state reference {other}"),
        }
    }

    fn text_value(value: &J) -> Value {
        match value {
            J::Null => Value::Null,
            _ => Value::String(lossy(value.units().unwrap_or_default())),
        }
    }

    fn json_text_matches(reply_bytes: &[u8], value: &J, expected: &Value) -> bool {
        match (value, expected) {
            (J::Null, Value::Null) => true,
            (J::Null, Value::String(s)) => s == "null",
            (_, Value::String(text)) => {
                reply::parse(text.as_bytes()) == *value
                    && reply_bytes
                        .windows(text.len())
                        .any(|w| w == text.as_bytes())
            }
            _ => false,
        }
    }

    fn op_line(label: &str, step: &Value, flow: &mut Flow, tally: &mut Tally) {
        tally.op_lines += 1;
        for call in step["run"].as_array().unwrap() {
            let name = call["call"].as_str().unwrap();
            *tally.run_calls.entry(name.to_owned()).or_insert(0) += 1;
            let index = Index::of(&call["index"]);
            if name == "newSession" {
                continue;
            }
            retain_to(&format!("{label} {name}"), &index, flow, tally);
            if name != "discard"
                && let Err(e) = state_ref_check(label, &call["state"], flow, tally)
            {
                tally.differences.push(format!("{label} {name}: {e}"));
                continue;
            }
            let view = index.view();
            let mut diffs: Vec<String> = Vec::new();
            let engine = &flow.engine;
            let run =
                |call_name: &str,
                 tally: &mut Tally,
                 call: &dyn Fn(&Engine) -> Result<Vec<u8>, EngineError>| {
                    with_disk(call_name, engine, tally, call)
                };
            let (reply, after) = match name {
                "discard" => (engine.run_discard(), None),
                "start" => {
                    let server = call["server"].as_str().unwrap();
                    if index.current_of(server) != call["currentId"].as_str() {
                        diffs.push("current account of the server".into());
                    }
                    let running = call["running"].as_bool().unwrap();
                    (
                        run("runStart", tally, &|e| e.run_start(running, server, &view)),
                        Some(()),
                    )
                }
                "setRunning" => {
                    let value = call["value"].as_bool().unwrap();
                    (
                        run("runSetRunning", tally, &|e| e.run_set_running(value, &view)),
                        Some(()),
                    )
                }
                "stopCollection" => (
                    run("runStopCollection", tally, &|e| {
                        e.run_stop_collection(&view)
                    }),
                    Some(()),
                ),
                "finish" => {
                    let times = i32::try_from(call["timesRan"].as_i64().unwrap()).unwrap();
                    (
                        run("runFinish", tally, &|e| e.run_finish(&view, Some(times))),
                        None,
                    )
                }
                other => panic!("{label}: call {other}"),
            };
            check_resident(&format!("{label} {name}"), &index, flow, tally);
            let bytes = match reply {
                Ok(bytes) => bytes,
                Err(e) => {
                    tally
                        .differences
                        .push(format!("{label} {name}: engine error {e:?}"));
                    continue;
                }
            };
            let answer = reply::parse(&bytes);
            if !answer.get("failure").is_null() {
                tally.differences.push(format!(
                    "{label} {name}: failure {:?}",
                    answer.get("failure").text()
                ));
                continue;
            }
            if name == "finish" {
                tally.finished += 1;
                for (field, key) in [
                    ("finished", "finish"),
                    ("stored", "stored"),
                    ("detail", "detail"),
                ] {
                    if !json_text_matches(&bytes, answer.get(field), &call[key]) {
                        diffs.push(format!("{field} run"));
                    }
                }
            }
            let (account, server) = if after.is_some() {
                (
                    text_value(answer.get("accountId")),
                    text_value(answer.get("expectedServer")),
                )
            } else {
                (Value::Null, Value::Null)
            };
            if account != call["accountId"] || server != call["expectedServer"] {
                diffs.push("account or server after the call".into());
            }
            for d in diffs {
                tally.differences.push(format!("{label} {name}: {d}"));
            }
        }
    }

    fn facts(answer: &J) -> Value {
        let user_id = if answer.get("conflict").boolean() == Some(true) {
            serde_json::json!({"kind": "conflict"})
        } else {
            match answer.get("userId").text() {
                Some(id) => serde_json::json!({"kind": "one", "id": id}),
                None => serde_json::json!({"kind": "none"}),
            }
        };
        serde_json::json!({
            "userId": user_id,
            "friendOwner": answer.get("friendOwner").text(),
            "hasFollowerInfo": answer.get("hasFollowerInfo").boolean().unwrap(),
            "replacesAccount": answer.get("replacesAccount").boolean().unwrap(),
        })
    }

    fn roster_step(
        label: &str,
        step: &Value,
        parsed: &J,
        handle: u64,
        flow: &mut Flow,
        tally: &mut Tally,
    ) {
        let record = &step["roster"];
        let target = step["target"].as_str().unwrap();
        let path = c2::path_of(target);
        *tally.roster_lines.entry(path.clone()).or_insert(0) += 1;
        let mut diffs: Vec<String> = Vec::new();
        if facts(parsed) != record["facts"] {
            diffs.push(format!("facts {} vs {}", facts(parsed), record["facts"]));
        }
        let diagnostic = std::fs::read(flow.capture.join(DIAGNOSTIC_FILE)).ok();
        if diagnostic.is_some() {
            tally.diagnostics += 1;
        }
        if !same(&record["diagnostic"], diagnostic.as_deref()) {
            diffs.push("diagnostic bytes".into());
        }
        let now = step["t"].as_i64().unwrap();
        let finish = |diffs: Vec<String>, tally: &mut Tally| {
            for d in diffs {
                tally.differences.push(format!("{label} roster: {d}"));
            }
        };
        let Some(id) = record["target"].as_str() else {
            if record["changed"] != false {
                diffs.push("changed without a target".into());
            }
            finish(diffs, tally);
            return;
        };
        let file = flow.accounts.join(id).join(ROSTER_FILE);
        let before: Option<Vec<u8>> = match &record["previous"] {
            Value::Null => None,
            Value::String(s) if s == "chain" => match std::fs::read(&file) {
                Ok(bytes) => Some(bytes),
                Err(_) => {
                    diffs.push(format!("no roster chain for {id}"));
                    finish(diffs, tally);
                    return;
                }
            },
            Value::Object(reset) => {
                let bytes = reset["reset"].as_str().unwrap().as_bytes().to_vec();
                std::fs::create_dir_all(file.parent().unwrap()).unwrap();
                std::fs::write(&file, &bytes).unwrap();
                Some(bytes)
            }
            other => panic!("{label}: roster previous {other}"),
        };
        let has_roster = !record["friendCountBefore"].is_null();
        let conflict = parsed.get("conflict").boolean() == Some(true);
        let follower_info = parsed.get("hasFollowerInfo").boolean() == Some(true);
        let called = !conflict && (path == "friend/top" || (has_roster && follower_info));
        let allow_new = !parsed.get("userId").is_null();
        let mut changed = false;
        if called {
            let roster = with_disk("roster", &flow.engine, tally, &|e| {
                e.roster(handle, id, has_roster, allow_new, now)
            });
            match ask(roster) {
                Ok(r) => match r.get("roster").text().as_deref() {
                    Some("noChange") => {}
                    Some("changed") => {
                        changed = true;
                        tally.roster_changed += 1;
                        if record["friendCount"] != r.get("friendCount").long().unwrap()
                            || record["friendUpdatedAt"] != r.get("updatedAt").long().unwrap()
                        {
                            diffs.push("friend count or update time".into());
                        }
                        if let Err(e) = ask(flow.engine.write_roster(handle)) {
                            diffs.push(format!("write roster {e}"));
                        }
                    }
                    other => diffs.push(format!("failure {other:?}")),
                },
                Err(e) => diffs.push(e),
            }
        }
        let after = if changed {
            std::fs::read(&file).ok()
        } else {
            before
        };
        if record["changed"] != changed {
            diffs.push(format!("changed {} vs {changed}", record["changed"]));
        }
        if !same(&record["friends"], after.as_deref()) {
            diffs.push("friends.json bytes".into());
        }
        finish(diffs, tally);
    }

    fn result_name(name: &str) -> &str {
        match name {
            "malformed" | "tooLarge" | "outOfMemory" => "mergeFailure",
            other => other,
        }
    }

    fn response_line(flow_name: &str, n: u64, step: &Value, flow: &mut Flow, tally: &mut Tally) {
        let label = format!("{flow_name} #{n}");
        tally.lines += 1;
        let target = step["target"].as_str().unwrap();
        let path = c2::path_of(target);
        let payload = c2::base64(step["payload"].as_str().unwrap());
        let raw = flow
            .engine
            .parse(&path, &payload, step["encoding"].as_str());
        let prefix = raw
            .as_deref()
            .ok()
            .and_then(fga_capture::reply::parse_handle);
        let parsed = match ask(raw) {
            Ok(parsed) => parsed,
            Err(e) => {
                tally.differences.push(format!("{label}: parse {e}"));
                return;
            }
        };
        let handle = u64::try_from(parsed.get("handle").long().unwrap()).unwrap();
        if prefix != Some(handle) {
            tally.differences.push(format!(
                "{label}: the parse reply does not start with its handle"
            ));
        }
        tally.handle_prefixes += 1;
        let now = step["t"].as_i64().unwrap();
        let server = server_of_target(target);
        let _ = std::fs::remove_file(flow.capture.join(DIAGNOSTIC_FILE));
        let diagnosed = match ask(flow.engine.diagnose(handle, server, now)) {
            Ok(answer) => match answer.get("diagnostic").text().as_deref() {
                Some("ready") => {
                    tally.diagnostic_writes += 1;
                    match ask(flow.engine.write_diagnostic(handle)) {
                        Ok(written) => written.get("diagnostic").text(),
                        Err(e) => {
                            tally
                                .differences
                                .push(format!("{label}: write diagnostic {e}"));
                            None
                        }
                    }
                }
                other => other.map(str::to_owned),
            },
            Err(e) => {
                tally.differences.push(format!("{label}: diagnose {e}"));
                None
            }
        };
        let written = std::fs::metadata(flow.capture.join(DIAGNOSTIC_FILE)).is_ok();
        let expected = if written { "written" } else { "nothing" };
        if diagnosed.as_deref() != Some(expected) {
            tally
                .differences
                .push(format!("{label}: diagnose {diagnosed:?} vs {expected}"));
        }
        if !step["roster"].is_null() {
            roster_step(&label, step, &parsed, handle, flow, tally);
        }
        applied_line(&label, step, &parsed, handle, server, now, flow, tally);
        if let Err(e) = ask(flow.engine.release(handle)) {
            tally.differences.push(format!("{label}: release {e}"));
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn applied_line(
        label: &str,
        step: &Value,
        parsed: &J,
        handle: u64,
        server: &str,
        now: i64,
        flow: &mut Flow,
        tally: &mut Tally,
    ) {
        if step["apply"].is_null() {
            return;
        }
        let id = step["id"].as_str().unwrap().to_owned();
        tally.steps += 1;
        let load_previous = parsed.get("replacesAccount").boolean() == Some(false);
        if Some(load_previous) != step["loadPrevious"].as_bool() {
            tally
                .differences
                .push(format!("{label}: loadPrevious is not the parse reply's"));
        }
        let before = Index::of(&step["indexBefore"]);
        let after = Index::of(&step["indexAfter"]);
        retain_to(&format!("{label} before the merge"), &before, flow, tally);
        let in_index = before.has(&id);
        let current = before.is_current(&id);
        match &step["previous"] {
            Value::Null => {}
            Value::String(s) if s == "chain" => {}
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
                    .entry(format!("{label} after {after:?}"))
                    .or_insert(0) += 1;
                if !engine_state_equals(flow, &id, bytes) {
                    tally
                        .differences
                        .push(format!("{label}: engine state is not the reset state"));
                }
            }
            other => panic!("{label}: previous {other}"),
        }
        let merged = with_disk("merge", &flow.engine, tally, &|e| {
            e.merge(handle, &id, load_previous, in_index, current, now)
        });
        let merged = match ask(merged) {
            Ok(merged) => merged,
            Err(e) => {
                tally.differences.push(format!("{label}: merge {e}"));
                return;
            }
        };
        let result = merged.get("result").text().unwrap_or_default();
        if result_name(&result) != step["apply"] {
            tally
                .differences
                .push(format!("{label}: apply {result} vs {}", step["apply"]));
            return;
        }
        if merged.get("newLogin").boolean() != step["newLogin"].as_bool() {
            tally.differences.push(format!("{label}: newLogin"));
        }
        if result_name(&result) != "mergeFailure" {
            retain_to(&format!("{label} after the merge"), &after, flow, tally);
        }
        if result == "changed" {
            tally.changed += 1;
            if flow.engine.save_state(&id).is_err() {
                tally.differences.push(format!("{label}: save"));
            }
            let bytes = state_file(flow, &id).unwrap_or_default();
            let expected = &step["state"];
            if expected["sha256"] != c2::sha256_hex(&bytes).as_str()
                || expected["len"] != bytes.len()
                || expected
                    .get("utf8")
                    .is_some_and(|u| u.as_str().unwrap().as_bytes() != bytes)
            {
                tally.differences.push(format!("{label}: state bytes"));
            }
            if merged.get("summary").value() != step["summary"] {
                tally.differences.push(format!("{label}: summary"));
            }
        }
        if !step["run"].is_null() {
            let record = &step["run"];
            tally.run_responses += 1;
            if record["routedId"].as_str() != Some(id.as_str()) {
                tally.differences.push(format!("{label} run: routed id"));
            }
            if record["server"].as_str() != Some(server) {
                tally.differences.push(format!("{label} run: server"));
            }
            let raw = flow.engine.run(handle, Some(server), now);
            let raw_bytes = raw.clone().unwrap_or_default();
            match ask(raw) {
                Ok(ran) => {
                    if !ran.get("failure").is_null() {
                        tally.differences.push(format!(
                            "{label} run: failure {:?}",
                            ran.get("failure").text()
                        ));
                    }
                    let delivered = ran.get("delivered").boolean().unwrap();
                    if Some(delivered) != record["delivered"].as_bool() {
                        tally.differences.push(format!("{label} run: delivered"));
                    }
                    if delivered {
                        tally.delivered += 1;
                        let expected = Value::String(record["battle"].as_str().unwrap().to_owned());
                        let matches = json_text_matches(&raw_bytes, ran.get("battle"), &expected);
                        if !matches {
                            tally.differences.push(format!("{label} run: battle"));
                        }
                    }
                    if text_value(ran.get("accountId")) != record["accountId"]
                        || text_value(ran.get("expectedServer")) != record["expectedServer"]
                    {
                        tally
                            .differences
                            .push(format!("{label} run: account or server after the call"));
                    }
                }
                Err(e) => tally.differences.push(format!("{label} run: {e}")),
            }
        }
        if step.get("outside").is_some() {
            let responded = Responded {
                handle,
                account: &id,
                server,
                period_accounts: merged
                    .get("periodAccounts")
                    .items()
                    .iter()
                    .map(|a| a.text().unwrap())
                    .collect(),
            };
            outside_calls(label, step, Some(&responded), flow, tally);
        }
    }

    fn replay(file: &Path, tally: &mut Tally) {
        let text = std::fs::read_to_string(file).unwrap();
        let mut lines = text.lines();
        let header: Value = serde_json::from_str(lines.next().unwrap()).unwrap();
        assert_eq!(header["format"], 5);
        let flow_name = header["flow"].as_str().unwrap().to_owned();
        tally.flows += 1;
        let root = c2::temp_dir("c2-engine");
        let capture = root.join("capture");
        let mut flow = Flow {
            accounts: capture.join("accounts"),
            engine: fresh(&capture),
            capture,
            open: Vec::new(),
            open_bytes: Vec::new(),
            full: header["full"].as_bool().unwrap(),
            candidate: 1,
        };
        for line in lines.filter(|l| !l.is_empty()) {
            let step: Value = serde_json::from_str(line).unwrap();
            let n = step["n"].as_u64().unwrap();
            let label = format!("{flow_name} #{n}");
            if let Some(op) = step.get("op").and_then(Value::as_str) {
                if op == "appStart" {
                    flow.engine = fresh(&flow.capture);
                }
                if step.get("run").is_some() {
                    op_line(&label, &step, &mut flow, tally);
                } else {
                    tally.outside_op_lines += 1;
                }
                if step.get("outside").is_some() {
                    outside_calls(&label, &step, None, &mut flow, tally);
                }
                if op == "appStart" {
                    prefetch_current(&label, &step, &flow, tally);
                }
                match op {
                    "deleteAccount" => {
                        for call in step["outside"].as_array().unwrap() {
                            if let Some(id) = call["id"].as_str() {
                                let _ = std::fs::remove_dir_all(flow.accounts.join(id));
                                flow.engine.drop_account(id).unwrap();
                            }
                        }
                    }
                    "deleteAll" => {
                        let _ = std::fs::remove_dir_all(&flow.accounts);
                        flow.engine.clear_accounts().unwrap();
                    }
                    _ => {}
                }
                continue;
            }
            response_line(&flow_name, n, &step, &mut flow, tally);
        }
        std::fs::remove_dir_all(&root).ok();
    }

    fn prefetch_current(label: &str, step: &Value, flow: &Flow, tally: &mut Tally) {
        let Some(load) = step["outside"]
            .as_array()
            .and_then(|calls| calls.iter().find(|c| c["call"] == "load"))
        else {
            tally
                .differences
                .push(format!("{label}: an app start without a load"));
            return;
        };
        let index = Index::of(&load["index"]);
        let mut ids: Vec<String> = index.current.iter().cloned().collect();
        for (server, _) in &index.current_servers {
            if let Some(id) = index.current_of(server) {
                ids.push(id.to_owned());
            }
        }
        for id in ids {
            tally.prefetches += 1;
            if let Err(e) = ask(flow.engine.prefetch(&id)) {
                tally
                    .differences
                    .push(format!("{label}: prefetch {id} {e}"));
            }
        }
    }

    fn counts(pairs: &[(&str, usize)]) -> BTreeMap<String, usize> {
        pairs.iter().map(|(k, v)| ((*k).to_owned(), *v)).collect()
    }

    fn list(dir: &Path, out: &mut Vec<PathBuf>) {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .collect();
        entries.sort();
        for path in entries {
            if path.is_dir() {
                list(&path, out);
            } else if path.extension().is_some_and(|e| e == "jsonl") {
                out.push(path);
            }
        }
    }

    fn report(label: &str, tally: &Tally) {
        println!(
            "c2 engine {label}: flows={} lines={} steps={} changed={} resets={} run resets={} retains={} resident checks={} prefetches={} loads={:?} handle prefixes={} roster lines={:?} roster changed={} diagnostics={} diagnostic writes={} op lines={} run calls={:?} run responses={} delivered={} finished={} outside lines={} outside op lines={} outside calls={:?} restores={} hand-overs={} effects={} overwrites={:?} differences={}",
            tally.flows,
            tally.lines,
            tally.steps,
            tally.changed,
            tally.resets.len(),
            tally.run_resets,
            tally.retains,
            tally.resident_checks,
            tally.prefetches,
            tally.loads,
            tally.handle_prefixes,
            tally.roster_lines,
            tally.roster_changed,
            tally.diagnostics,
            tally.diagnostic_writes,
            tally.op_lines,
            tally.run_calls,
            tally.run_responses,
            tally.delivered,
            tally.finished,
            tally.outside_lines,
            tally.outside_op_lines,
            tally.outside_calls,
            tally.restores,
            tally.hand_overs,
            tally.effects_run,
            tally.overwrites,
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
    fn the_engine_replays_every_synthetic_flow_like_kotlin() {
        let mut files = Vec::new();
        list(&c2::c2_dir().join("steps"), &mut files);
        let mut tally = Tally::default();
        for file in &files {
            replay(file, &mut tally);
        }
        report("synthetic", &tally);
        assert_eq!(tally.flows, 16);
        assert_eq!(tally.lines, 96);
        assert_eq!(tally.steps, 95);
        assert_eq!(
            tally.roster_lines,
            counts(&[
                ("battle/result", 9),
                ("follower/list", 1),
                ("friend/top", 1)
            ])
        );
        assert_eq!(tally.op_lines, 70);
        assert_eq!(
            tally.run_calls,
            counts(&[
                ("discard", 8),
                ("finish", 4),
                ("newSession", 19),
                ("setRunning", 35),
                ("start", 6),
                ("stopCollection", 4),
            ])
        );
        assert_eq!(tally.run_responses, 95);
        assert_eq!(tally.delivered, 8);
        assert_eq!(tally.finished, 4);
        assert_eq!(tally.outside_lines, 172);
        assert_eq!(tally.outside_op_lines, 7);
        assert_eq!(
            tally.outside_calls,
            counts(&[
                ("clear", 2),
                ("collect", 95),
                ("delete", 2),
                ("deleteEntry", 1),
                ("load", 19),
                ("publish", 1),
                ("scriptEnd", 16),
                ("scriptStart", 12),
                ("serviceStop", 1),
                ("setRunning", 35),
            ])
        );
        assert_eq!(tally.hand_overs, 23);
        assert_eq!(
            tally.overwrites,
            vec!["appRestartWithANewerSummarySkipsTheBaseline #5 load".to_owned()]
        );
        assert_eq!(tally.changed, 84);
        assert_eq!(tally.roster_changed, 3);
        assert_eq!(tally.diagnostics, 4);
        assert_eq!(tally.restores, 3);
        assert_eq!(tally.effects_run, 246);
        assert_eq!(tally.handle_prefixes, 96);
        assert_eq!(
            tally.resets,
            counts(&[(
                "appRestartRestoresTheBaseline #7 after [\"tick\", \"appStart\", \"captureOn\"]",
                1
            )])
        );
        assert_eq!(tally.run_resets, 2);
        assert_eq!(tally.retains, 431);
        assert_eq!(tally.resident_checks, 488);
        assert_eq!(tally.prefetches, 7);
        assert_eq!(
            tally.loads,
            counts(&[("merge", 2), ("restore", 3), ("roster", 2)])
        );
        assert_eq!(tally.diagnostic_writes, 4);
        assert_eq!(tally.differences, Vec::<String>::new());
    }

    #[test]
    fn the_engine_replays_local_recorded_flows_when_a_folder_is_given() {
        let Some(dir) = std::env::var_os("FGA_C2_STEPS_DIR") else {
            println!("c2 engine recorded: skipped, FGA_C2_STEPS_DIR is not set");
            return;
        };
        let mut files = Vec::new();
        list(Path::new(&dir), &mut files);
        let mut tally = Tally::default();
        for file in &files {
            replay(file, &mut tally);
        }
        report("recorded", &tally);
        assert!(tally.flows > 0);
        assert!(
            tally.differences.is_empty(),
            "{} differences",
            tally.differences.len()
        );
    }
}
