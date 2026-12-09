#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::legacy::{
        DropReason, FolderAccount, LegacyFolder, LegacyRoot, folder_without_summary, legacy_root,
    };
    use fga_capture::roster::{ROSTER_FILE, ReadRoster, read_friends_file};
    use fga_capture::state::{ReadState, STATE_FILE, read_state_file, write_state_file};
    use fga_capture::summary::{AccountSummary, game_name, safe_id};
    use serde_json::Value;
    use std::collections::{BTreeMap, BTreeSet};
    use std::path::Path;

    const NOW: i64 = 1_800_000_000;
    const UNREADABLE: &str = "saved account state is unreadable";
    const LEGACY: &str = "legacy account has no readable userId; old state deleted";

    const LATER_STEPS: [(&str, &str); 19] = [
        ("period-account-id-differs-from-the-folder", "C2-4"),
        ("period-checkpoint-at-the-summary-time-is-restored", "C2-4"),
        (
            "period-checkpoint-older-than-the-summary-is-not-restored",
            "C2-4",
        ),
        ("period-checkpoint-with-a-non-resource-table", "C2-4"),
        ("period-checkpoint-with-card-tables", "C2-4"),
        ("period-checkpoint-without-card-tables", "C2-4"),
        ("period-checkpoint-without-state-file", "C2-4"),
        ("period-duplicated-source", "C2-4"),
        ("period-empty-delta-period-is-not-published", "C2-4"),
        ("period-entry-with-script-flag", "C2-4"),
        ("period-file-unknown-top-level-key", "C2-4"),
        ("period-file-unreadable", "C2-4"),
        ("period-file-without-an-account-summary-is-not-read", "C2-4"),
        ("period-unknown-source-name-reads-as-other", "C2-4"),
        ("period-unknown-source-name-with-path", "C2-4"),
        ("period-with-logins", "C2-4"),
        ("period-without-logins-and-script-fields", "C2-4"),
        ("periods-and-warnings-of-several-accounts", "C2-4"),
        ("periods-of-two-accounts", "C2-4"),
    ];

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
        let mut current: Option<String> = None;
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
        let legacy = root.join(STATE_FILE);
        match legacy_root(&legacy) {
            LegacyRoot::NotAFile | LegacyRoot::Keep => {}
            LegacyRoot::Delete => {
                warnings.push(LEGACY.into());
                std::fs::remove_file(&legacy).unwrap();
            }
            LegacyRoot::Account { id, state } => {
                if !listed.contains_key(&id) {
                    write_state_file(&accounts.join(&id).join(STATE_FILE), &state).unwrap();
                    let summary = AccountSummary::from(&state, state.last_update_time()).unwrap();
                    let game = game_name(&state).unwrap();
                    listed.insert(
                        id.clone(),
                        Listed {
                            rust: Some((summary, game)),
                        },
                    );
                }
                current = Some(id);
                std::fs::remove_file(&legacy).unwrap();
            }
        }
        let mut differences = Vec::new();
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
        if let Some(id) = current
            && golden["currentId"] != id.as_str()
        {
            differences.push(format!("current {id} vs {}", golden["currentId"]));
        }
        std::fs::remove_dir_all(&root).unwrap();
        differences
    }

    #[test]
    fn every_state_file_case_reads_like_kotlin_and_later_steps_are_listed_by_name() {
        let base = c2::c2_dir().join("old-files");
        let mut names: Vec<String> = std::fs::read_dir(&base)
            .unwrap()
            .map(|e| e.unwrap())
            .filter(|e| e.file_type().unwrap().is_dir())
            .map(|e| e.file_name().to_string_lossy().into_owned())
            .collect();
        names.sort();
        let later: BTreeMap<&str, &str> = LATER_STEPS.iter().copied().collect();
        for name in later.keys() {
            assert!(
                names.iter().any(|n| n == name),
                "skip list names a missing case {name}"
            );
        }
        let mut ran = 0usize;
        let mut rosters = 0usize;
        let mut differences = Vec::new();
        for name in &names {
            if later.contains_key(name.as_str()) {
                continue;
            }
            ran += 1;
            for d in run_case(&base.join(name), &mut rosters) {
                differences.push(format!("{name}: {d}"));
            }
        }
        println!(
            "c2 old files: cases={} ran={ran} later steps={} rosters={rosters} differences={}",
            names.len(),
            later.len(),
            differences.len()
        );
        for d in &differences {
            println!("difference: {d}");
        }
        assert_eq!(names.len(), 57);
        assert_eq!(ran + later.len(), names.len());
        assert_eq!(differences, Vec::<String>::new());
    }
}
