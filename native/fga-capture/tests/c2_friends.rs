#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::ParsedResponse;
    use fga_capture::friend_fields::{diagnostic_bytes, diagnostic_path, write_diagnostic};
    use fga_capture::roster::{
        ReadRoster, RosterUpdate, read_friends, read_friends_file, update, write_friends_file,
    };
    use fga_capture::routing::OwnUserId;
    use serde_json::{Value, json};
    use std::path::Path;

    fn server_of(target: &str) -> &'static str {
        if target.contains("game.fate-go.jp") {
            "JP"
        } else {
            "KR"
        }
    }

    fn text(bytes: &[u8]) -> String {
        String::from_utf8_lossy(bytes).into_owned()
    }

    pub fn facts_value(parsed: &ParsedResponse) -> Value {
        let user_id = match &parsed.facts.user_id {
            OwnUserId::None => json!({"kind": "none"}),
            OwnUserId::One(id) => json!({"kind": "one", "id": text(id)}),
            OwnUserId::Conflict => json!({"kind": "conflict"}),
        };
        json!({
            "userId": user_id,
            "friendOwner": parsed.facts.friend_owner.as_deref().map(text),
            "hasFollowerInfo": parsed.facts.has_follower_info,
            "replacesAccount": parsed.replaces_account,
        })
    }

    fn names(dir: &Path, suffix: &str) -> Vec<String> {
        let mut out: Vec<String> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
            .filter_map(|n| n.strip_suffix(suffix).map(str::to_owned))
            .collect();
        out.sort();
        out
    }

    #[derive(Default)]
    struct Tally {
        cases: usize,
        refused: usize,
        changed: usize,
        unchanged: usize,
        diagnostics: usize,
        differences: Vec<String>,
    }

    fn update_case(dir: &Path, name: &str, scratch: &Path, tally: &mut Tally) {
        let file = |ext: &str| dir.join(format!("{name}.{ext}"));
        let meta = c2::read_json(&file("meta.json"));
        let golden = c2::read_json(&file("golden.json"));
        let target = meta["target"].as_str().unwrap();
        let path = c2::path_of(target);
        let now = meta["now"].as_i64().unwrap();
        let allow_new = meta["allowNew"].as_bool().unwrap();
        let body = std::fs::read(file("body")).unwrap();
        let mut diff = |d: String| tally.differences.push(format!("{name}: {d}"));
        tally.cases += 1;
        let parsed = match (
            fga_capture::parse_response(&path, &body, None),
            golden["parse"].as_str(),
        ) {
            (Err(_), Some("refused")) => {
                tally.refused += 1;
                return;
            }
            (Ok(parsed), Some("ok")) => parsed,
            (result, expected) => {
                diff(format!("parse {:?} vs {expected:?}", result.err()));
                return;
            }
        };
        let facts = facts_value(&parsed);
        if facts != golden["facts"] {
            diff(format!("facts {facts} vs {}", golden["facts"]));
        }
        let prev = std::fs::read(file("prev.json")).ok();
        let previous = match prev.as_deref().map(read_friends) {
            None => {
                if golden["previous"] != "none" {
                    diff("previous none".into());
                }
                None
            }
            Some(ReadRoster::Loaded(roster)) => {
                if golden["previous"] != "loaded" {
                    diff("previous loaded".into());
                }
                Some(roster)
            }
            Some(other) => {
                if golden["previous"] != "unreadable" {
                    diff(format!("previous {other:?}"));
                }
                None
            }
        };
        let next = std::fs::read(file("next.json")).ok();
        match update(previous.as_ref(), &parsed, now, allow_new, 0) {
            RosterUpdate::NoChange => {
                tally.unchanged += 1;
                if golden["update"] != "noChange" || next.is_some() {
                    diff(format!("no change vs {}", golden["update"]));
                }
            }
            RosterUpdate::Changed(changed) => {
                tally.changed += 1;
                let expected = &golden["update"];
                if expected["result"] != "changed"
                    || expected["friendCount"] != changed.friend_count
                    || expected["updatedAt"] != changed.updated_at
                    || changed.friend_count != changed.roster.friend_count()
                    || changed.updated_at != changed.roster.updated_at
                {
                    diff(format!(
                        "changed {} {} vs {expected}",
                        changed.friend_count, changed.updated_at
                    ));
                }
                let bytes = changed.roster.to_bytes().unwrap();
                if Some(&bytes) != next.as_ref() {
                    diff(format!("next bytes {}", text(&bytes)));
                }
                if changed.held_bytes != bytes.len() {
                    diff("held bytes".into());
                }
                let target = scratch.join(name).join("friends.json");
                write_friends_file(&target, &changed.roster).unwrap();
                if std::fs::read(&target).unwrap() != bytes {
                    diff("written file".into());
                }
                if std::fs::read_dir(target.parent().unwrap()).unwrap().count() != 1 {
                    diff("a temporary file is left".into());
                }
                match read_friends_file(&target) {
                    ReadRoster::Loaded(again) if again.to_bytes().unwrap() == bytes => {}
                    other => diff(format!("read back {other:?}")),
                }
            }
            RosterUpdate::Failure(f) => diff(format!("failure {f:?}")),
        }
        let diagnostic = diagnostic_bytes(&parsed, server_of(target).as_bytes(), now);
        let expected = std::fs::read(file("diag.json")).ok();
        if golden["diagnostic"].as_bool() != Some(expected.is_some()) || diagnostic != expected {
            diff(format!(
                "diagnostic {:?} vs {:?}",
                diagnostic.as_deref().map(text),
                expected.as_deref().map(text)
            ));
        }
        if let Some(bytes) = diagnostic {
            tally.diagnostics += 1;
            let root = scratch.join(format!("{name}-capture"));
            write_diagnostic(&root, &bytes).unwrap();
            if std::fs::read(diagnostic_path(&root)).unwrap() != bytes {
                diff("diagnostic file".into());
            }
        }
    }

    #[test]
    fn every_friend_update_case_gives_the_kotlin_facts_roster_and_diagnostic() {
        let dir = c2::c2_dir().join("friends").join("update");
        let scratch = c2::temp_dir("friends");
        let mut tally = Tally::default();
        let names = names(&dir, ".golden.json");
        for name in &names {
            update_case(&dir, name, &scratch, &mut tally);
        }
        std::fs::remove_dir_all(&scratch).unwrap();
        println!(
            "c2 friends update: cases={} refused={} changed={} noChange={} diagnostics={} differences={}",
            tally.cases,
            tally.refused,
            tally.changed,
            tally.unchanged,
            tally.diagnostics,
            tally.differences.len()
        );
        for d in &tally.differences {
            println!("difference: {d}");
        }
        assert_eq!(tally.cases, 110);
        assert!(tally.changed > 0 && tally.unchanged > 0 && tally.diagnostics > 0);
        assert_eq!(tally.differences, Vec::<String>::new());
    }

    #[test]
    fn every_friends_file_reads_like_kotlin() {
        let dir = c2::c2_dir().join("friends").join("read");
        let mut differences = Vec::new();
        let names = names(&dir, ".golden.json");
        let mut readable = 0usize;
        for name in &names {
            let golden = c2::read_json(&dir.join(format!("{name}.golden.json")));
            let input = std::fs::read(dir.join(format!("{name}.json"))).unwrap();
            let written = std::fs::read(dir.join(format!("{name}.written.json"))).ok();
            match read_friends(&input) {
                ReadRoster::Loaded(roster) => {
                    readable += 1;
                    let bytes = roster.to_bytes().unwrap();
                    if golden["readable"] != true
                        || golden["friendCount"] != roster.friend_count()
                        || golden["updatedAt"] != roster.updated_at
                        || Some(&bytes) != written.as_ref()
                        || roster.held_bytes() != bytes.len()
                    {
                        differences.push(format!("{name}: read {}", text(&bytes)));
                    }
                }
                other => {
                    if golden["readable"] != false || written.is_some() {
                        differences.push(format!("{name}: {other:?}"));
                    }
                }
            }
        }
        println!(
            "c2 friends read: cases={} readable={readable} differences={}",
            names.len(),
            differences.len()
        );
        for d in &differences {
            println!("difference: {d}");
        }
        assert_eq!(names.len(), 60);
        assert_eq!(differences, Vec::<String>::new());
    }

    #[test]
    fn every_merge_case_gives_the_kotlin_routing_facts() {
        let dir = c2::c2_dir().join("merge");
        let mut differences = Vec::new();
        let names = names(&dir, ".golden.json");
        let mut compared = 0usize;
        let mut skipped: Vec<&str> = Vec::new();
        for name in &names {
            let golden = c2::read_json(&dir.join(format!("{name}.golden.json")));
            let meta = c2::read_json(&dir.join(format!("{name}.meta.json")));
            let target = meta["target"].as_str().unwrap();
            let body = std::fs::read(dir.join(format!("{name}.body"))).unwrap();
            match fga_capture::parse_response(&c2::path_of(target), &body, None) {
                Ok(parsed) => {
                    compared += 1;
                    let facts = facts_value(&parsed);
                    if facts != golden["facts"] {
                        differences.push(format!("{name}: {facts} vs {}", golden["facts"]));
                    }
                }
                Err(e) => {
                    skipped.push(name);
                    if !golden["facts"].is_null() {
                        differences.push(format!("{name}: refused {e:?}"));
                    }
                }
            }
        }
        println!(
            "c2 merge facts: cases={} compared={compared} differences={}",
            names.len(),
            differences.len()
        );
        for d in &differences {
            println!("difference: {d}");
        }
        assert_eq!(names.len(), 168);
        assert_eq!(compared, 164);
        assert_eq!(
            skipped,
            [
                "ordinary-body-not-an-object-is-refused",
                "q7-login-nid-array-before-success-row-throws",
                "q7-login-nid-object-before-success-row-throws",
                "q7-login-rescode-object-on-login-row-throws",
            ]
        );
        assert_eq!(differences, Vec::<String>::new());
    }
}
