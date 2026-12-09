#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::delta::AccountDelta;
    use fga_capture::outside::{
        Collect, Effect, OpenEntry, Outcome, OutsideFailure, OutsideSession, Servers,
        restore_resource_baseline,
    };
    use fga_capture::period::{ChangeSource, game_day, login_breakdown, login_friend_points};
    use fga_capture::period_file::{
        PERIOD_FILE, delete_period_file, read_account_delta, read_change_source,
        read_login_breakdown, read_outside_period, read_period, write_period_file,
    };
    use fga_capture::state::{
        AccountState, ReadState, STATE_FILE, read_state, read_state_file, write_state_file,
    };
    use fga_capture::summary::AccountSummary;
    use serde_json::{Value, json};
    use std::collections::{BTreeMap, HashMap};
    use std::path::{Path, PathBuf};
    use std::sync::Arc;

    fn values(name: &str) -> Vec<Value> {
        let path = c2::c2_dir()
            .join("outside")
            .join("values")
            .join(format!("{name}.json"));
        c2::read_json(&path).as_array().unwrap().clone()
    }

    fn text(value: &Value) -> &[u8] {
        value.as_str().unwrap().as_bytes()
    }

    fn state_of(value: &Value) -> Option<AccountState> {
        if value.is_null() {
            return None;
        }
        let tables = value["tables"]
            .as_array()
            .unwrap()
            .iter()
            .map(|pair| {
                (
                    Arc::new(text(&pair[0]).to_vec()),
                    Arc::new(text(&pair[1]).to_vec()),
                )
            })
            .collect();
        Some(AccountState::new(
            tables,
            Arc::new(text(&value["login"]).to_vec()),
            None,
            value["snapshot"].as_i64().unwrap(),
            value["update"].as_i64().unwrap(),
        ))
    }

    fn report(label: &str, cases: usize, differences: &[String]) {
        println!(
            "c2 outside {label}: cases={cases} differences={}",
            differences.len()
        );
        for d in differences {
            println!("difference: {d}");
        }
    }

    #[test]
    fn account_delta_between_equals_kotlin_on_every_pair() {
        let cases = values("between");
        let mut differences = Vec::new();
        for case in &cases {
            let name = case["name"].as_str().unwrap();
            let previous = state_of(&case["previous"]);
            let next = state_of(&case["next"]);
            let delta = AccountDelta::between(previous.as_ref(), next.as_ref()).unwrap();
            if delta.to_json().unwrap() != text(&case["delta"]) {
                differences.push(format!(
                    "{name}: {} vs {}",
                    String::from_utf8_lossy(&delta.to_json().unwrap()),
                    case["delta"]
                ));
            }
            if delta.is_empty() != case["isEmpty"].as_bool().unwrap() {
                differences.push(format!("{name}: isEmpty"));
            }
        }
        report("between", cases.len(), &differences);
        assert_eq!(cases.len(), 21);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn account_delta_plus_equals_kotlin() {
        let cases = values("plus");
        let mut differences = Vec::new();
        for (i, case) in cases.iter().enumerate() {
            let a = read_account_delta(text(&case["a"])).unwrap();
            let b = read_account_delta(text(&case["b"])).unwrap();
            let sum = a.plus(&b).unwrap();
            if sum.to_json().unwrap() != text(&case["sum"]) {
                differences.push(format!(
                    "{i}: sum {}",
                    String::from_utf8_lossy(&sum.to_json().unwrap())
                ));
            }
            if a.is_empty() != case["aIsEmpty"].as_bool().unwrap()
                || a.is_default() != case["aIsDefault"].as_bool().unwrap()
            {
                differences.push(format!("{i}: isEmpty or default"));
            }
        }
        report("plus", cases.len(), &differences);
        assert_eq!(cases.len(), 5);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn outside_period_add_and_with_login_equal_kotlin() {
        let cases = values("add");
        let mut differences = Vec::new();
        let mut steps = 0;
        for case in &cases {
            let name = case["name"].as_str().unwrap();
            let mut period = read_outside_period(text(&case["period"])).unwrap();
            if period.to_json().unwrap() != text(&case["period"]) {
                differences.push(format!("{name}: start"));
            }
            for (i, step) in case["steps"].as_array().unwrap().iter().enumerate() {
                steps += 1;
                period = if step.get("source").is_some() {
                    let source = read_change_source(text(&step["source"])).unwrap();
                    let delta = read_account_delta(text(&step["delta"])).unwrap();
                    period
                        .add(&source, &delta, step["now"].as_i64().unwrap())
                        .unwrap()
                } else {
                    let login = (!step["login"].is_null())
                        .then(|| read_login_breakdown(text(&step["login"])).unwrap());
                    period.with_login(login).unwrap()
                };
                let bytes = period.to_json().unwrap();
                if bytes != text(&step["result"]) {
                    differences.push(format!(
                        "{name} step {i}: {} vs {}",
                        String::from_utf8_lossy(&bytes),
                        step["result"]
                    ));
                }
                if period.is_empty() != step["isEmpty"].as_bool().unwrap() {
                    differences.push(format!("{name} step {i}: isEmpty"));
                }
            }
        }
        report("add", steps, &differences);
        assert_eq!(cases.len(), 9);
        assert_eq!(steps, 23);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn merge_duplicate_sources_equals_kotlin() {
        let cases = values("merge");
        let mut differences = Vec::new();
        for (i, case) in cases.iter().enumerate() {
            let period = read_outside_period(text(&case["period"])).unwrap();
            if period.is_empty() != case["isEmpty"].as_bool().unwrap() {
                differences.push(format!("{i}: isEmpty"));
            }
            let merged = period.merge_duplicate_sources().unwrap().to_json().unwrap();
            if merged != text(&case["merged"]) {
                differences.push(format!("{i}: {}", String::from_utf8_lossy(&merged)));
            }
        }
        report("merge", cases.len(), &differences);
        assert_eq!(cases.len(), 4);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn login_grant_equals_kotlin_on_every_text() {
        let cases = values("login");
        let mut differences = Vec::new();
        for (i, case) in cases.iter().enumerate() {
            let at = case["at"].as_i64().unwrap();
            let breakdown = login_breakdown(text(&case["text"]), at);
            let got = breakdown.map(|b| String::from_utf8(b.to_json().unwrap()).unwrap());
            if got.as_deref() != case["breakdown"].as_str() {
                differences.push(format!("{i}: {got:?} vs {}", case["breakdown"]));
            }
            if login_friend_points(text(&case["text"])) != case["friendPoints"].as_i64().unwrap() {
                differences.push(format!("{i}: friend points"));
            }
        }
        report("login", cases.len(), &differences);
        assert_eq!(cases.len(), 14);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn change_source_of_a_path_equals_kotlin() {
        let cases = values("source");
        let mut differences = Vec::new();
        for case in &cases {
            let source = ChangeSource::of(case["path"].as_str().unwrap());
            if source.to_json().unwrap() != text(&case["source"]) {
                differences.push(format!("{}: {source:?}", case["target"]));
            }
        }
        report("source", cases.len(), &differences);
        assert_eq!(cases.len(), 23);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn game_day_equals_kotlin_on_the_extremes() {
        let cases = values("game-day");
        let mut differences = Vec::new();
        for case in &cases {
            let ms = case["epochMs"].as_i64().unwrap();
            let day = game_day(ms);
            let expected = (
                case["year"].as_i64().unwrap(),
                case["month"].as_i64().unwrap(),
                case["day"].as_i64().unwrap(),
            );
            if (day.year, day.month, day.day) != expected {
                differences.push(format!("{ms}: {day:?} vs {expected:?}"));
            }
        }
        report("game day", cases.len(), &differences);
        assert_eq!(cases.len(), 33);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn period_files_read_and_write_like_kotlin() {
        let cases = values("period-file");
        let mut differences = Vec::new();
        let (mut read, mut failed) = (0, 0);
        for case in &cases {
            let name = case["name"].as_str().unwrap();
            match read_period(text(&case["text"])) {
                Err(e) => {
                    failed += 1;
                    if case.get("failure").is_none() {
                        differences.push(format!("{name}: read failed {e:?}"));
                    }
                }
                Ok(pending) => {
                    read += 1;
                    if case.get("failure").is_some() {
                        differences.push(format!("{name}: read but Kotlin fails"));
                        continue;
                    }
                    let written = pending.to_bytes().ok();
                    if written.as_deref()
                        != case
                            .get("written")
                            .and_then(Value::as_str)
                            .map(str::as_bytes)
                    {
                        differences.push(format!(
                            "{name}: written {:?}",
                            written.map(|w| String::from_utf8_lossy(&w).into_owned())
                        ));
                    }
                    let period = (*pending.period).clone().merge_duplicate_sources().unwrap();
                    let merged = fga_capture::period_file::Pending {
                        period: Arc::new(period),
                        ..pending
                    };
                    let merged = merged.to_bytes().ok();
                    if merged.as_deref()
                        != case
                            .get("merged")
                            .and_then(Value::as_str)
                            .map(str::as_bytes)
                    {
                        differences.push(format!("{name}: merged"));
                    }
                }
            }
        }
        report("period files", cases.len(), &differences);
        assert_eq!(cases.len(), 47);
        assert_eq!((read, failed), (21, 26));
        assert_eq!(differences, Vec::<String>::new());
    }

    struct Replay {
        accounts: PathBuf,
        session: OutsideSession,
        dirty: HashMap<String, Arc<AccountState>>,
        open: Vec<Value>,
        fail_hand_over: bool,
        states: Vec<Arc<AccountState>>,
    }

    struct Executed {
        failure: Option<String>,
        failed_in: Option<&'static str>,
        hand_overs: Vec<Value>,
        hand_over_files: Vec<Value>,
    }

    #[derive(Default)]
    struct Totals {
        calls: usize,
        hand_overs: usize,
        warnings: usize,
        failures: BTreeMap<String, usize>,
    }

    fn names_of(call: &Value) -> HashMap<String, String> {
        call["names"]
            .as_object()
            .unwrap()
            .iter()
            .map(|(k, v)| (k.clone(), v.as_str().unwrap().to_owned()))
            .collect()
    }

    fn entry_value(e: &OpenEntry, names: &HashMap<String, String>) -> Value {
        let account = e.account_id.written();
        let mut value = json!({
            "id": e.id.written(),
            "accountId": account,
            "accountName": names.get(&account).cloned().unwrap_or_else(|| format!("#{account}")),
            "startedAt": e.started_at,
            "endedAt": e.ended_at,
            "period": String::from_utf8(e.period.to_json().unwrap()).unwrap(),
        });
        if let Some(units) = c2::entry_utf16(e) {
            value["utf16"] = units;
        }
        value
    }

    fn java_text(bytes: &[u8]) -> String {
        let mut out = Vec::with_capacity(bytes.len());
        let mut i = 0;
        while i < bytes.len() {
            match bytes[i..] {
                [0xED, 0xA0..=0xBF, 0x80..=0xBF, ..] => {
                    out.extend_from_slice("\u{FFFD}".as_bytes());
                    i += 3;
                }
                _ => {
                    out.push(bytes[i]);
                    i += 1;
                }
            }
        }
        String::from_utf8_lossy(&out).into_owned()
    }

    #[test]
    fn a_file_text_decodes_invalid_bytes_like_java() {
        assert_eq!(java_text(b"p\xED\xA0\x80q"), "p\u{FFFD}q");
        assert_eq!(java_text(b"c\xC0\x80d"), "c\u{FFFD}\u{FFFD}d");
        assert_eq!(java_text(b"e\xE2\x82f"), "e\u{FFFD}f");
        assert_eq!(java_text("a\u{FFFD}b".as_bytes()), "a\u{FFFD}b");
    }

    impl Replay {
        fn folder(&self, account: &str) -> PathBuf {
            self.accounts.join(account)
        }

        fn files(&self) -> Value {
            let mut periods = serde_json::Map::new();
            let mut states = serde_json::Map::new();
            let mut folders: Vec<PathBuf> = std::fs::read_dir(&self.accounts)
                .map(|e| e.map(|x| x.unwrap().path()).collect())
                .unwrap_or_default();
            folders.sort();
            for folder in folders.into_iter().filter(|f| f.is_dir()) {
                let id = folder.file_name().unwrap().to_string_lossy().into_owned();
                let period = folder.join(PERIOD_FILE);
                if period.is_file() {
                    periods.insert(
                        id.clone(),
                        Value::String(java_text(&std::fs::read(&period).unwrap())),
                    );
                } else if period.is_dir() {
                    periods.insert(id.clone(), Value::String("<directory>".into()));
                }
                let state = folder.join(STATE_FILE);
                if state.is_file() {
                    states.insert(
                        id,
                        Value::String(c2::sha256_hex(&std::fs::read(&state).unwrap())),
                    );
                }
            }
            json!({"periods": periods, "states": states})
        }

        fn save(&mut self, account: &str) -> std::io::Result<()> {
            if let Some(state) = self.dirty.get(account).cloned() {
                write_state_file(&self.folder(account).join(STATE_FILE), &state)?;
                self.dirty.remove(account);
            }
            Ok(())
        }

        fn execute(&mut self, outcome: &mut Outcome, names: &HashMap<String, String>) -> Executed {
            let mut done = Executed {
                failure: outcome.failure.map(|f| match f {
                    OutsideFailure::UnsafeId => "IllegalArgumentException".to_owned(),
                    other => format!("{other:?}"),
                }),
                failed_in: outcome.failure.map(|f| match f {
                    OutsideFailure::UnsafeId => "unsafeId",
                    _ => "other",
                }),
                hand_overs: Vec::new(),
                hand_over_files: Vec::new(),
            };
            let mut broke = None;
            for (k, effect) in outcome.effects.iter().enumerate() {
                let failed = match effect {
                    Effect::Save {
                        account,
                        unless_state_file,
                    } => {
                        (!(*unless_state_file && self.folder(account).join(STATE_FILE).is_file()))
                            && self.save(account).is_err()
                    }
                    Effect::WritePeriod { account, pending } => {
                        write_period_file(&self.folder(account).join(PERIOD_FILE), pending).is_err()
                    }
                    Effect::DeletePeriod { account } => {
                        delete_period_file(&self.folder(account).join(PERIOD_FILE)).is_err()
                    }
                    Effect::HandOver(entry) => {
                        done.hand_overs.push(entry_value(entry, names));
                        done.hand_over_files.push(self.files());
                        std::mem::take(&mut self.fail_hand_over)
                    }
                    Effect::Publish(entries) => {
                        self.open = entries.iter().map(|e| entry_value(e, names)).collect();
                        false
                    }
                };
                if failed {
                    broke = Some((k, effect_kind(effect)));
                    break;
                }
            }
            if let Some((k, kind)) = broke {
                self.session.stopped_at(outcome, k).unwrap();
                done.failure = Some("effect".into());
                done.failed_in = Some(kind);
            }
            done
        }

        fn state(&self, call: &Value, key: &str) -> Option<Arc<AccountState>> {
            call[key]
                .as_u64()
                .map(|i| self.states[usize::try_from(i).unwrap()].clone())
        }

        fn load(&mut self, call: &Value) -> (Executed, usize) {
            self.session = OutsideSession::new();
            self.dirty.clear();
            let ids: Vec<String> = call["ids"]
                .as_array()
                .unwrap()
                .iter()
                .map(|v| v.as_str().unwrap().to_owned())
                .collect();
            let loaded = self.session.load(&self.accounts, &ids);
            let mut warnings = loaded.warnings.len();
            for restore in &loaded.restores {
                let summary_time = call["summaryTimes"][&restore.account].as_i64().unwrap();
                let ReadState::Loaded(state) =
                    read_state_file(&self.folder(&restore.account).join(STATE_FILE))
                else {
                    continue;
                };
                if let Some(next) = restore_resource_baseline(
                    &state.state,
                    summary_time,
                    &restore.tables,
                    restore.time,
                )
                .unwrap()
                {
                    if AccountSummary::from(&next, restore.time).is_err() {
                        warnings += 1;
                    }
                    self.dirty.insert(restore.account.clone(), Arc::new(next));
                }
            }
            let mut outcome = loaded.outcome;
            (self.execute(&mut outcome, &names_of(call)), warnings)
        }

        fn call(&mut self, call: &Value) -> (Executed, usize, bool) {
            let names = names_of(call);
            let servers: Servers = call["servers"]
                .as_object()
                .unwrap()
                .iter()
                .filter_map(|(k, v)| v.as_str().map(|s| (k.clone(), s.to_owned())))
                .collect();
            let t = call["t"].as_i64().unwrap();
            let none = || Outcome::default();
            let mut outcome = match call["call"].as_str().unwrap() {
                "load" => {
                    let (done, warnings) = self.load(call);
                    return (done, warnings, false);
                }
                "saveAll" => {
                    let mut ids: Vec<String> = self.dirty.keys().cloned().collect();
                    ids.sort();
                    let failed = ids.iter().any(|id| self.save(id).is_err());
                    let done = Executed {
                        failure: failed.then(|| "IOException".to_owned()),
                        failed_in: failed.then_some("other"),
                        hand_overs: Vec::new(),
                        hand_over_files: Vec::new(),
                    };
                    return (done, 0, false);
                }
                "collect" => {
                    let id = call["id"].as_str().unwrap();
                    let previous = self.state(call, "previous");
                    let next = self.state(call, "next");
                    if call["changed"].as_bool().unwrap()
                        && let Some(next) = &next
                    {
                        self.dirty.insert(id.to_owned(), next.clone());
                    }
                    self.session.collect(&Collect {
                        path: call["path"].as_str().unwrap(),
                        server: call["server"].as_str(),
                        account: id,
                        previous: previous.as_deref(),
                        next: next.as_deref(),
                        new_login: call["newLogin"].as_bool().unwrap(),
                        servers: &servers,
                        now: t,
                        period_id: call["periodId"].as_str().unwrap(),
                    })
                }
                "setRunning" => self
                    .session
                    .set_running(call["value"].as_bool().unwrap(), t),
                "scriptStart" => self.session.script_start(
                    call["battle"].as_bool().unwrap(),
                    call["server"].as_str().unwrap(),
                    &servers,
                    t,
                ),
                "scriptEnd" => {
                    self.session.script_end();
                    none()
                }
                "serviceStop" => self.session.service_stop(t),
                "delete" => self.session.delete(call["id"].as_str().unwrap()),
                "clear" => self.session.clear(),
                "deleteEntry" => self.session.delete_entry(&c2::text_with_units(call, "id")),
                "publish" => self.session.publish(),
                "dropAccount" => {
                    let id = call["id"].as_str().unwrap();
                    let folder = self.folder(id);
                    if folder.exists() {
                        std::fs::remove_dir_all(folder).unwrap();
                    }
                    self.dirty.remove(id);
                    none()
                }
                "failNextHandOver" => {
                    self.fail_hand_over = true;
                    none()
                }
                "block" => {
                    let path = self.folder(call["id"].as_str().unwrap()).join(PERIOD_FILE);
                    if path.is_file() {
                        std::fs::remove_file(&path).unwrap();
                    }
                    std::fs::create_dir_all(&path).unwrap();
                    std::fs::write(path.join("keep"), "x").unwrap();
                    none()
                }
                "blockState" => {
                    let path = self.folder(call["id"].as_str().unwrap()).join(STATE_FILE);
                    if path.is_file() {
                        std::fs::remove_file(&path).unwrap();
                    }
                    std::fs::create_dir_all(&path).unwrap();
                    std::fs::write(path.join("keep"), "x").unwrap();
                    none()
                }
                "unblockState" => {
                    std::fs::remove_dir_all(
                        self.folder(call["id"].as_str().unwrap()).join(STATE_FILE),
                    )
                    .unwrap();
                    none()
                }
                "unblock" => {
                    std::fs::remove_dir_all(
                        self.folder(call["id"].as_str().unwrap()).join(PERIOD_FILE),
                    )
                    .unwrap();
                    none()
                }
                "writePeriod" => {
                    let folder = self.folder(call["id"].as_str().unwrap());
                    std::fs::create_dir_all(&folder).unwrap();
                    std::fs::write(folder.join(PERIOD_FILE), call["text"].as_str().unwrap())
                        .unwrap();
                    none()
                }
                "writePeriodBytes" => {
                    let folder = self.folder(call["id"].as_str().unwrap());
                    std::fs::create_dir_all(&folder).unwrap();
                    let hex = call["hex"].as_str().unwrap().as_bytes();
                    let bytes: Vec<u8> = hex
                        .chunks(2)
                        .map(|pair| {
                            u8::from_str_radix(std::str::from_utf8(pair).unwrap(), 16).unwrap()
                        })
                        .collect();
                    std::fs::write(folder.join(PERIOD_FILE), bytes).unwrap();
                    none()
                }
                other => panic!("unknown call {other}"),
            };
            assert!(
                outcome.pushed() <= 1,
                "{} pushes in one call",
                outcome.pushed()
            );
            let done = self.execute(&mut outcome, &names);
            (done, 0, outcome.period_id_used)
        }
    }

    fn effect_kind(effect: &Effect) -> &'static str {
        match effect {
            Effect::Save { .. } => "save",
            Effect::WritePeriod { .. } => "writePeriod",
            Effect::DeletePeriod { .. } => "deletePeriod",
            Effect::HandOver(_) => "handOver",
            Effect::Publish(_) => "publish",
        }
    }

    fn replay(
        path: &Path,
        calls_seen: &mut HashMap<String, usize>,
        totals: &mut Totals,
    ) -> Vec<String> {
        let case = c2::read_json(path);
        let root = c2::temp_dir("outside-session");
        let states = case["states"]
            .as_array()
            .unwrap()
            .iter()
            .map(|s| match read_state(text(s)) {
                ReadState::Loaded(loaded) => Arc::new(loaded.state),
                other => panic!("state {other:?}"),
            })
            .collect();
        let mut r = Replay {
            accounts: root.join("capture").join("accounts"),
            session: OutsideSession::new(),
            dirty: HashMap::new(),
            open: Vec::new(),
            fail_hand_over: false,
            states,
        };
        let mut differences = Vec::new();
        for (i, call) in case["calls"].as_array().unwrap().iter().enumerate() {
            let name = call["call"].as_str().unwrap();
            *calls_seen.entry(name.to_owned()).or_insert(0) += 1;
            let expect = &call["expect"];
            let (done, warnings, used) = r.call(call);
            let label = format!("#{i} {name}");
            let kotlin_failure = expect["failure"].as_str();
            let kotlin_failed_in = expect["failedIn"].as_str();
            totals.calls += 1;
            totals.hand_overs += done.hand_overs.len();
            totals.warnings += warnings;
            if let Some(kind) = kotlin_failed_in {
                *totals.failures.entry(kind.to_owned()).or_insert(0) += 1;
            }
            let same_failure = match (&done.failure, kotlin_failure) {
                (None, None) => true,
                (Some(f), Some(k)) => f == "effect" || f == k,
                _ => false,
            };
            if !same_failure || done.failed_in != kotlin_failed_in {
                differences.push(format!(
                    "{label}: failure {:?} in {:?} vs {kotlin_failure:?} in {kotlin_failed_in:?}",
                    done.failure, done.failed_in
                ));
            }
            if name != "load" && used != expect["periodIdUsed"].as_bool().unwrap() {
                differences.push(format!("{label}: period id used {used}"));
            }
            if warnings != usize::try_from(expect["warnings"].as_u64().unwrap()).unwrap() {
                differences.push(format!(
                    "{label}: warnings {warnings} vs {}",
                    expect["warnings"]
                ));
            }
            if Value::Array(done.hand_overs) != expect["handOvers"] {
                differences.push(format!("{label}: hand-overs vs {}", expect["handOvers"]));
            }
            if Value::Array(done.hand_over_files) != expect["handOverFiles"] {
                differences.push(format!("{label}: files at a hand-over"));
            }
            if Value::Array(r.open.clone()) != expect["open"] {
                differences.push(format!("{label}: open {:?} vs {}", r.open, expect["open"]));
            }
            let files = r.files();
            if files != expect["files"] {
                differences.push(format!("{label}: files {files} vs {}", expect["files"]));
            }
        }
        std::fs::remove_dir_all(&root).unwrap();
        differences
    }

    #[test]
    fn every_session_replays_like_kotlin() {
        let dir = c2::c2_dir().join("outside").join("sessions");
        let mut paths: Vec<PathBuf> = std::fs::read_dir(&dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .collect();
        paths.sort();
        let mut calls = HashMap::new();
        let mut totals = Totals::default();
        let mut differences = Vec::new();
        for path in &paths {
            let name = path.file_stem().unwrap().to_string_lossy().into_owned();
            for d in replay(path, &mut calls, &mut totals) {
                differences.push(format!("{name} {d}"));
            }
        }
        let mut kinds: Vec<_> = calls.iter().collect();
        kinds.sort();
        println!(
            "c2 outside sessions: cases={} calls={kinds:?} total calls={} hand-overs={} warnings={} failures={:?}",
            paths.len(),
            totals.calls,
            totals.hand_overs,
            totals.warnings,
            totals.failures
        );
        report("sessions", paths.len(), &differences);
        assert_eq!(paths.len(), 38);
        assert_eq!(totals.calls, 387);
        assert_eq!(totals.hand_overs, 50);
        assert_eq!(totals.warnings, 2);
        assert_eq!(
            totals.failures,
            BTreeMap::from([
                ("deletePeriod".to_owned(), 1),
                ("handOver".to_owned(), 2),
                ("save".to_owned(), 2),
                ("unsafeId".to_owned(), 2),
                ("writePeriod".to_owned(), 2),
            ])
        );
        assert_eq!(differences, Vec::<String>::new());
    }
}
