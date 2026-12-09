#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::delta::AccountDelta;
    use fga_capture::legacy::{DropReason, FolderAccount, LegacyFolder, folder_without_summary};
    use fga_capture::outside::{Effect, OutsideSession, restore_resource_baseline};
    use fga_capture::period::{ChangeSource, LoginBreakdown, LoginTopServant, OutsidePeriod};
    use fga_capture::roster::{ROSTER_FILE, ReadRoster, read_friends_file};
    use fga_capture::state::AccountState;
    use fga_capture::state::{ReadState, STATE_FILE, read_state_file, write_state_file};
    use fga_capture::summary::{AccountSummary, safe_id};
    use fga_capture::wtf8::Wtf8;
    use serde_json::Value;
    use std::collections::{BTreeMap, BTreeSet};
    use std::path::Path;

    const NOW: i64 = 1_800_000_000;
    const UNREADABLE: &str = "saved account state is unreadable";

    struct Listed {
        rust: Option<(AccountSummary, Option<String>)>,
    }

    fn roster_value(folder: &Path) -> Value {
        match read_friends_file(&folder.join(ROSTER_FILE)) {
            ReadRoster::Loaded(roster) => {
                serde_json::from_slice(&roster.to_bytes().unwrap()).unwrap()
            }
            ReadRoster::Unreadable | ReadRoster::TooLarge => Value::Null,
        }
    }

    fn summary_file_is_valid(folder: &Path, id: &str) -> bool {
        let Ok(bytes) = std::fs::read(folder.join("summary.json")) else {
            return false;
        };
        let Ok(value) = serde_json::from_slice::<Value>(&bytes) else {
            return false;
        };
        value["userId"] == id && value["summary"].is_object()
    }

    fn long_map(map: &[(i64, i64)]) -> Value {
        Value::Object(
            map.iter()
                .map(|(k, v)| (k.to_string(), serde_json::json!(v)))
                .collect(),
        )
    }

    fn delta_value(d: &AccountDelta) -> Value {
        serde_json::json!({
            "items": long_map(&d.items), "qp": d.qp, "mana": d.mana, "rarePri": d.rare_pri,
            "freeStone": d.free_stone, "chargeStone": d.charge_stone, "svts": long_map(&d.svts),
            "commandCodes": long_map(&d.command_codes), "friendPoint": d.friend_point,
        })
    }

    fn source_value(s: &ChangeSource) -> Value {
        serde_json::json!({"group": s.group.name(), "path": s.path.as_ref().map(Wtf8::written), "script": s.script})
    }

    fn top_value(top: &Option<LoginTopServant>) -> Value {
        match top {
            None => Value::Null,
            Some(t) => serde_json::json!({"svtId": t.svt_id, "friendPoint": t.friend_point}),
        }
    }

    fn login_value(l: &LoginBreakdown) -> Value {
        serde_json::json!({
            "at": l.at, "friend": l.friend, "follow": l.follow, "recommend": l.recommend,
            "normal": top_value(&l.normal), "event": top_value(&l.event), "grand": top_value(&l.grand),
        })
    }

    fn period_value(p: &OutsidePeriod) -> Value {
        serde_json::json!({
            "accountId": p.account_id.written(), "startedAt": p.started_at, "endedAt": p.ended_at,
            "sources": p.sources.iter().map(|s| serde_json::json!({
                "source": source_value(&s.source), "delta": delta_value(&s.delta), "fruitUsed": long_map(&s.fruit_used),
            })).collect::<Vec<_>>(),
            "total": delta_value(&p.total), "fruitUsed": long_map(&p.fruit_used),
            "logins": p.logins.iter().map(login_value).collect::<Vec<_>>(),
        })
    }

    fn summary_file(folder: &Path) -> Option<Value> {
        let bytes = std::fs::read(folder.join("summary.json")).ok()?;
        serde_json::from_slice(&bytes).ok()
    }

    fn custom_name(folder: &Path) -> Option<String> {
        let bytes = std::fs::read(folder.join("account.json")).ok()?;
        let value: Value = serde_json::from_slice(&bytes).ok()?;
        value["customName"].as_str().map(str::to_owned)
    }

    fn state_files(root: &Path, base: &Path, out: &mut BTreeMap<String, Vec<u8>>) {
        let Ok(entries) = std::fs::read_dir(root) else {
            return;
        };
        for entry in entries {
            let path = entry.unwrap().path();
            if path.is_dir() {
                state_files(&path, base, out);
            } else if path.file_name().is_some_and(|n| n == STATE_FILE) {
                let rel = path
                    .strip_prefix(base)
                    .unwrap()
                    .to_string_lossy()
                    .replace('\\', "/");
                out.insert(rel, std::fs::read(&path).unwrap());
            }
        }
    }

    fn run_case(dir: &Path, rosters: &mut usize) -> Vec<String> {
        let golden = c2::read_json(&dir.join("golden.json"));
        let root = c2::temp_dir("old-files");
        c2::copy_tree(&dir.join("before"), &root);
        let mut before = BTreeMap::new();
        state_files(&root, &root, &mut before);
        let accounts = root.join("accounts");
        let mut listed: BTreeMap<String, Listed> = BTreeMap::new();
        let mut warnings: Vec<String> = Vec::new();
        let mut folders: Vec<_> = std::fs::read_dir(&accounts)
            .map(|e| e.map(|x| x.unwrap().path()).collect())
            .unwrap_or_default();
        folders.sort();
        for folder in folders.into_iter().filter(|f| f.is_dir()) {
            let name = folder.file_name().unwrap().to_string_lossy().into_owned();
            if !safe_id(&name) {
                continue;
            }
            if summary_file_is_valid(&folder, &name) {
                listed.insert(name, Listed { rust: None });
                continue;
            }
            match folder_without_summary(&folder, &name, 0) {
                LegacyFolder::List(account) => {
                    let FolderAccount {
                        state,
                        summary,
                        game_name,
                        rewrite,
                    } = *account;
                    if rewrite {
                        write_state_file(&folder.join(STATE_FILE), &state).unwrap();
                    }
                    listed.insert(
                        name,
                        Listed {
                            rust: Some((summary, game_name)),
                        },
                    );
                }
                LegacyFolder::Drop(DropReason::IdDiffers) => warnings.push(UNREADABLE.into()),
                LegacyFolder::Drop(DropReason::Unreadable | DropReason::TooLarge) => {
                    warnings.push(UNREADABLE.into());
                    warnings.push(UNREADABLE.into());
                }
            }
        }
        let ids: Vec<String> = listed.keys().cloned().collect();
        let mut session = OutsideSession::new();
        let loaded = session.load(&accounts, &ids);
        let mut outside_warnings = loaded.warnings.len();
        let mut restored: BTreeMap<String, AccountState> = BTreeMap::new();
        for restore in &loaded.restores {
            let folder = accounts.join(&restore.account);
            let summary_time = match listed.get(&restore.account) {
                Some(Listed {
                    rust: Some((summary, _)),
                }) => summary.last_update_time,
                _ => summary_file(&folder).unwrap()["summary"]["lastUpdateTime"]
                    .as_i64()
                    .unwrap(),
            };
            if !restore.applies(summary_time) {
                continue;
            }
            match read_state_file(&folder.join(STATE_FILE)) {
                ReadState::Loaded(state) => {
                    let next = restore_resource_baseline(
                        &state.state,
                        summary_time,
                        &restore.tables,
                        restore.time,
                    )
                    .unwrap()
                    .unwrap();
                    if AccountSummary::from(&next, restore.time).is_err() {
                        outside_warnings += 1;
                    }
                    write_state_file(&folder.join(STATE_FILE), &next).unwrap();
                    restored.insert(restore.account.clone(), next);
                }
                ReadState::Unreadable | ReadState::TooLarge => warnings.push(UNREADABLE.into()),
            }
        }
        let display = |id: &str| -> String {
            let folder = accounts.join(id);
            let game = match (restored.get(id), listed.get(id)) {
                (Some(state), _) => fga_capture::summary::game_name(state).unwrap(),
                (
                    None,
                    Some(Listed {
                        rust: Some((_, game)),
                    }),
                ) => game.clone(),
                _ => summary_file(&folder).and_then(|v| v["gameName"].as_str().map(str::to_owned)),
            };
            custom_name(&folder)
                .or_else(|| game.filter(|g| !g.chars().all(char::is_whitespace)))
                .unwrap_or_else(|| format!("#{id}"))
        };
        let mut open: Vec<Value> = Vec::new();
        let mut closed = 0usize;
        for effect in &loaded.outcome.effects {
            match effect {
                Effect::Publish(entries) => {
                    open = entries
                        .iter()
                        .map(|e| {
                            serde_json::json!({
                                "id": e.id.written(), "accountId": e.account_id.written(), "accountName": display(&e.account_id.written()),
                                "startedAt": e.started_at, "endedAt": e.ended_at, "period": period_value(&e.period),
                            })
                        })
                        .collect();
                }
                Effect::HandOver(_) => closed += 1,
                _ => {}
            }
        }
        open.sort_by_key(|e| {
            (
                e["accountId"].as_str().unwrap().to_owned(),
                e["id"].as_str().unwrap().to_owned(),
            )
        });
        let mut differences = Vec::new();
        if Value::Array(open.clone()) != golden["openPeriods"] {
            differences.push(format!(
                "open periods {open:?} vs {}",
                golden["openPeriods"]
            ));
        }
        if golden["closedEntries"] != closed
            || golden["outsideWarnings"] != outside_warnings
            || loaded.outcome.failure.is_some()
        {
            differences.push(format!(
                "closed {closed} warnings {outside_warnings} vs {} {}",
                golden["closedEntries"], golden["outsideWarnings"]
            ));
        }
        let golden_accounts = golden["accounts"].as_array().unwrap();
        let golden_ids: BTreeSet<String> = golden_accounts
            .iter()
            .map(|a| a["id"].as_str().unwrap().to_owned())
            .collect();
        let ids: BTreeSet<String> = listed.keys().cloned().collect();
        if ids != golden_ids {
            differences.push(format!("accounts {ids:?} vs {golden_ids:?}"));
        }
        for account in golden_accounts {
            let id = account["id"].as_str().unwrap();
            let folder = accounts.join(id);
            match read_state_file(&folder.join(STATE_FILE)) {
                ReadState::Loaded(loaded) => {
                    let names: Vec<String> = loaded
                        .state
                        .tables()
                        .iter()
                        .map(|(n, _)| String::from_utf8_lossy(n).into_owned())
                        .collect();
                    let expected = &account["state"];
                    if expected.is_null()
                        || expected["tables"] != serde_json::json!(names)
                        || expected["snapshotTime"] != loaded.state.snapshot_time()
                        || expected["lastUpdateTime"] != loaded.state.last_update_time()
                    {
                        differences.push(format!("{id}: state {names:?} vs {expected}"));
                    }
                }
                ReadState::Unreadable | ReadState::TooLarge => {
                    warnings.push(UNREADABLE.into());
                    if !account["state"].is_null() {
                        differences.push(format!("{id}: state unreadable"));
                    }
                }
            }
            if let Some(next) = restored.get(id) {
                let summary = AccountSummary::from(next, next.last_update_time())
                    .unwrap()
                    .at_time(NOW)
                    .map(|s| c2::summary_value(&s));
                if summary.as_ref() != Some(&account["summary"])
                    || account["lastUpdateTime"] != next.last_update_time()
                    || account["displayName"] != display(id).as_str()
                {
                    differences.push(format!(
                        "{id}: restored summary {summary:?} vs {}",
                        account["summary"]
                    ));
                }
            }
            let roster = roster_value(&folder);
            *rosters += 1;
            if roster != account["roster"] {
                differences.push(format!("{id}: roster {roster} vs {}", account["roster"]));
            }
            if let Some(Listed {
                rust: Some((summary, game)),
            }) = listed.get(id)
            {
                let count = roster["friends"].as_object().map(|f| f.len());
                let count = if roster.is_null() {
                    None
                } else {
                    Some(count.unwrap_or(0))
                };
                let updated = roster["updatedAt"].as_i64().unwrap_or(0);
                if account["friendCount"] != serde_json::json!(count)
                    || account["friendUpdatedAt"] != updated
                {
                    differences.push(format!(
                        "{id}: friend count {count:?} {updated} vs {} {}",
                        account["friendCount"], account["friendUpdatedAt"]
                    ));
                }
                let moved = summary.at_time(NOW).map(|s| c2::summary_value(&s));
                if moved.as_ref() != Some(&account["summary"]) {
                    differences.push(format!("{id}: summary {moved:?} vs {}", account["summary"]));
                }
                let display = custom_name(&folder)
                    .or_else(|| game.clone().filter(|g| !g.chars().all(char::is_whitespace)))
                    .unwrap_or_else(|| format!("#{id}"));
                if account["displayName"] != display.as_str() {
                    differences.push(format!(
                        "{id}: display name {display} vs {}",
                        account["displayName"]
                    ));
                }
            }
        }
        let mut after = BTreeMap::new();
        state_files(&root, &root, &mut after);
        let golden_files = golden["files"].as_object().unwrap();
        let paths: BTreeSet<&String> = before.keys().chain(after.keys()).collect();
        for path in paths {
            let status = match (before.get(path), after.get(path)) {
                (Some(a), Some(b)) if a == b => "unchanged",
                (Some(_), Some(_)) => "written",
                (None, Some(_)) => "created",
                (Some(_), None) => "deleted",
                (None, None) => unreachable!(),
            };
            if golden_files.get(path.as_str()).and_then(Value::as_str) != Some(status) {
                differences.push(format!(
                    "{path}: {status} vs {:?}",
                    golden_files.get(path.as_str())
                ));
            }
            if matches!(status, "written" | "created") {
                let expected = std::fs::read(dir.join("after").join(path)).unwrap();
                if after.get(path) != Some(&expected) {
                    differences.push(format!("{path}: bytes differ"));
                }
            }
        }
        for (path, status) in golden_files {
            if path.ends_with(STATE_FILE) && !before.contains_key(path) && !after.contains_key(path)
            {
                differences.push(format!("{path}: missing, golden {status}"));
            }
        }
        warnings.sort();
        let mut expected_warnings: Vec<String> = golden["warnings"]
            .as_array()
            .unwrap()
            .iter()
            .map(|w| w.as_str().unwrap().to_owned())
            .collect();
        expected_warnings.sort();
        if warnings != expected_warnings {
            differences.push(format!("warnings {warnings:?} vs {expected_warnings:?}"));
        }
        std::fs::remove_dir_all(&root).unwrap();
        differences
    }

    #[test]
    fn every_old_file_case_reads_like_kotlin() {
        let base = c2::c2_dir().join("old-files");
        let mut names: Vec<String> = std::fs::read_dir(&base)
            .unwrap()
            .map(|e| e.unwrap())
            .filter(|e| e.file_type().unwrap().is_dir())
            .map(|e| e.file_name().to_string_lossy().into_owned())
            .collect();
        names.sort();
        let mut ran = 0usize;
        let mut rosters = 0usize;
        let mut differences = Vec::new();
        for name in &names {
            ran += 1;
            for d in run_case(&base.join(name), &mut rosters) {
                differences.push(format!("{name}: {d}"));
            }
        }
        println!(
            "c2 old files: cases={} ran={ran} rosters={rosters} differences={}",
            names.len(),
            differences.len()
        );
        for d in &differences {
            println!("difference: {d}");
        }
        assert_eq!(names.len(), 46);
        assert_eq!(ran, names.len());
        assert_eq!(differences, Vec::<String>::new());
    }
}
