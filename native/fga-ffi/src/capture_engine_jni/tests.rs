use super::*;
use crate::capture_jni::{CODE_BAD_ARGUMENT, CODE_OUT_OF_MEMORY};
use fga_capture::engine::{CODE_IO, CODE_UNAVAILABLE, CODE_WAITING, EngineError, Limits};
use serde_json::Value;
use std::path::Path;

type Entry = Box<dyn Fn(&Engine, &dyn Fn() -> Result<(), ArgumentError>) -> Vec<u8>>;

fn entries() -> Vec<(&'static str, Entry)> {
    fn view() -> IndexView {
        IndexView::default()
    }
    vec![
        (
            "open",
            Box::new(|e, f| open_entry_with(e, || f().map(|()| "x".to_owned()))),
        ),
        (
            "parse",
            Box::new(|e, f| {
                parse_entry_with(e, || {
                    f().map(|()| ("home/top".to_owned(), b"{}".to_vec(), None))
                })
            }),
        ),
        (
            "release",
            Box::new(|e, f| release_entry_with(e, || f().map(|()| 1))),
        ),
        (
            "diagnose",
            Box::new(|e, f| diagnose_entry_with(e, || f().map(|()| (1, "KR".to_owned(), 0)))),
        ),
        (
            "roster",
            Box::new(|e, f| {
                roster_entry_with(e, || f().map(|()| (1, "1".to_owned(), false, false, 0)))
            }),
        ),
        (
            "writeRoster",
            Box::new(|e, f| write_roster_entry_with(e, || f().map(|()| 1))),
        ),
        (
            "merge",
            Box::new(|e, f| {
                merge_entry_with(e, || {
                    f().map(|()| (1, "1".to_owned(), true, true, true, 0, false))
                })
            }),
        ),
        (
            "run",
            Box::new(|e, f| run_entry_with(e, || f().map(|()| (1, None, 0)))),
        ),
        (
            "outside",
            Box::new(|e, f| {
                outside_entry_with(e, || {
                    f().map(|()| (1, None, Servers::new(), 0, "p".to_owned()))
                })
            }),
        ),
        (
            "effect",
            Box::new(|e, f| effect_entry_with(e, || f().map(|()| 0))),
        ),
        (
            "stoppedAt",
            Box::new(|e, f| stopped_at_entry_with(e, || f().map(|()| 0))),
        ),
        (
            "outsideLoad",
            Box::new(|e, f| outside_load_entry_with(e, || f().map(|()| Vec::new()))),
        ),
        (
            "restore",
            Box::new(|e, f| restore_entry_with(e, || f().map(|()| (0, 0, true)))),
        ),
        (
            "outsideSetRunning",
            Box::new(|e, f| outside_set_running_entry_with(e, || f().map(|()| (true, 0)))),
        ),
        (
            "outsideScriptStart",
            Box::new(|e, f| {
                outside_script_start_entry_with(e, || {
                    f().map(|()| (true, "KR".to_owned(), Servers::new(), 0))
                })
            }),
        ),
        (
            "outsideScriptEnd",
            Box::new(|e, f| outside_script_end_entry_with(e, f)),
        ),
        (
            "outsideServiceStop",
            Box::new(|e, f| outside_service_stop_entry_with(e, || f().map(|()| 0))),
        ),
        (
            "outsideDelete",
            Box::new(|e, f| outside_delete_entry_with(e, || f().map(|()| "1".to_owned()))),
        ),
        (
            "outsideClear",
            Box::new(|e, f| outside_clear_entry_with(e, f)),
        ),
        (
            "outsideDeleteEntry",
            Box::new(|e, f| outside_delete_entry_entry_with(e, || f().map(|()| Wtf8::from("x")))),
        ),
        (
            "outsidePublish",
            Box::new(|e, f| outside_publish_entry_with(e, f)),
        ),
        (
            "outsideAccounts",
            Box::new(|e, f| outside_accounts_entry_with(e, f)),
        ),
        (
            "runSetRunning",
            Box::new(|e, f| run_set_running_entry_with(e, || f().map(|()| (true, view())))),
        ),
        (
            "runStart",
            Box::new(|e, f| {
                run_start_entry_with(e, || f().map(|()| (true, "KR".to_owned(), view())))
            }),
        ),
        (
            "runStopCollection",
            Box::new(|e, f| run_stop_collection_entry_with(e, || f().map(|()| view()))),
        ),
        (
            "runFinish",
            Box::new(|e, f| run_finish_entry_with(e, || f().map(|()| (view(), Some(1))))),
        ),
        (
            "runFinishPart",
            Box::new(|e, f| {
                run_finish_part_entry_with(e, || f().map(|()| (view(), Some(1), FinishPart::Gains)))
            }),
        ),
        ("runDiscard", Box::new(|e, f| run_discard_entry_with(e, f))),
        (
            "adoptFolder",
            Box::new(|e, f| adopt_folder_entry_with(e, || f().map(|()| ("1".to_owned(), 0)))),
        ),
        ("load", Box::new(|e, f| load_entry_with(e, f))),
        (
            "loadFolder",
            Box::new(|e, f| load_folder_entry_with(e, || f().map(|()| "1".to_owned()))),
        ),
        (
            "writeDiagnostic",
            Box::new(|e, f| write_diagnostic_entry_with(e, || f().map(|()| 1))),
        ),
        (
            "prefetch",
            Box::new(|e, f| prefetch_entry_with(e, || f().map(|()| "1".to_owned()))),
        ),
        (
            "saveState",
            Box::new(|e, f| save_state_entry_with(e, || f().map(|()| "1".to_owned()))),
        ),
        (
            "retain",
            Box::new(|e, f| retain_entry_with(e, || f().map(|()| Vec::new()))),
        ),
        (
            "dropAccount",
            Box::new(|e, f| drop_account_entry_with(e, || f().map(|()| "1".to_owned()))),
        ),
        (
            "clearAccounts",
            Box::new(|e, f| clear_accounts_entry_with(e, f)),
        ),
        (
            "readState",
            Box::new(|e, f| {
                read_state_entry_with(e, || f().map(|()| ("1".to_owned(), None, false)))
            }),
        ),
        (
            "readEventState",
            Box::new(|e, f| {
                read_event_state_entry_with(e, 1, || f().map(|()| ("1".to_owned(), None, false)))
            }),
        ),
        ("status", Box::new(|e, f| status_entry_with(e, f))),
    ]
}

fn temp_root(label: &str) -> std::path::PathBuf {
    let dir = std::env::temp_dir().join(format!(
        "fga-engine-jni-{label}-{}-{:?}",
        std::process::id(),
        std::thread::current().id()
    ));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn json(reply: &[u8]) -> Value {
    assert!(reply.len() > 1, "code {reply:?}");
    let text = reply.split(|&b| b == b'\n').next().unwrap();
    let value: Value = serde_json::from_slice(text).unwrap();
    assert_eq!(value["schema"], 1);
    value
}

const LOGIN: &[u8] = br#"{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{"userGame":[{"userId":"70001","name":"Sample","lv":10,"qp":1000,"actMax":140,"actRecoverAt":1800000000}],"tblUserGame":[{"userId":"70001","friendPoint":5000}],"userItem":[{"userId":"70001","itemId":100,"num":10}]},"serverTime":1800000000}}"#;
const FRIEND_TOP: &[u8] = br#"{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[{"userId":"70001","friendId":"90001","status":3},{"userId":"70001","friendId":"90002","status":3}]},"updated":{"otherUserGame":[{"type":1,"userId":"90001","userName":"Friend 90001","userLv":150,"userSvtLeaderHash":[{"supportDeckId":1,"classId":1,"svtId":100200,"lv":90,"grandSvt":0}]}]}}}"#;
const ITEM_USE: &[u8] = br#"{"response":[{"nid":"item","resCode":"00"}],"cache":{"updated":{"userItem":[{"userId":"70001","itemId":100,"num":9}]}}}"#;

#[test]
fn the_engine_codes_are_the_ffi_codes() {
    assert_eq!(CODE_BAD_ARGUMENT, fga_capture::engine::CODE_BAD_ARGUMENT);
    assert_eq!(CODE_OUT_OF_MEMORY, fga_capture::engine::CODE_OUT_OF_MEMORY);
    assert_eq!(EngineError::OutOfMemory.code(), 11);
    assert_eq!(EngineError::BadArgument.code(), 101);
    assert_eq!(EngineError::Unavailable.code(), CODE_UNAVAILABLE);
    assert_eq!(EngineError::Waiting.code(), CODE_WAITING);
    assert_eq!(EngineError::Io.code(), CODE_IO);
    assert_eq!((CODE_UNAVAILABLE, CODE_WAITING, CODE_IO), (102, 103, 104));
    assert_eq!(CODE_PANIC, 100);
}

#[test]
fn event_queries_reject_unknown_codes_without_falling_back_to_full_state() {
    let engine = Engine::new();
    for code in [i32::MIN, -1, 0, 4, i32::MAX] {
        let result =
            read_event_state_entry_with(&engine, code, || Ok(("70001".to_owned(), None, false)));
        assert_eq!(result, vec![CODE_BAD_ARGUMENT]);
    }
    for code in 1..=3 {
        let result =
            read_event_state_entry_with(&engine, code, || Ok(("70001".to_owned(), None, false)));
        assert_eq!(json(&result)["state"], "none");
    }
}

#[test]
fn every_entry_answers_a_bad_argument_with_101_and_does_not_call() {
    let engine = Engine::new();
    let all = entries();
    assert_eq!(all.len(), 40);
    for (name, entry) in &all {
        assert_eq!(
            entry(&engine, &|| Err(ArgumentError::Bad)),
            vec![CODE_BAD_ARGUMENT],
            "{name}"
        );
        assert_eq!(
            entry(&engine, &|| Err(ArgumentError::OutOfMemory)),
            vec![CODE_OUT_OF_MEMORY],
            "{name}"
        );
    }
    let status = json(&status_entry_with(&engine, || Ok(())));
    assert_eq!(status["handles"], 0);
    assert_eq!(status["unavailable"], Value::Null);
}

#[test]
fn a_panic_in_any_fetch_is_code_100() {
    let engine = Engine::new();
    for (name, entry) in &entries() {
        assert_eq!(
            entry(&engine, &|| panic!("fetch")),
            vec![CODE_PANIC],
            "{name}"
        );
    }
    assert_eq!(
        entry_with(|| Ok(()), |()| -> Reply { panic!("call") }),
        vec![CODE_PANIC]
    );
}

#[test]
fn strings_must_be_valid_utf16_except_the_entry_id() {
    let lone = [0x61, 0xD800, 0x62];
    assert_eq!(text_of(&lone), Err(ArgumentError::Bad));
    assert_eq!(text_of(&[0xDC00]), Err(ArgumentError::Bad));
    let pair: Vec<u16> = "a😀한".encode_utf16().collect();
    assert_eq!(text_of(&pair), Ok("a😀한".to_owned()));
    assert_eq!(wtf8_of(&lone), Ok(Wtf8::from_utf16(&lone)));
    assert_eq!(wtf8_of(&lone).unwrap().utf16().collect::<Vec<_>>(), lone);
    let long = vec![0x61u16; MAX_TEXT_UNITS * 3 + 1];
    assert_eq!(wtf8_of(&long), Err(ArgumentError::Bad));
}

#[test]
fn numbers_and_pairs_are_checked() {
    assert_eq!(handle_of(-1), Err(ArgumentError::Bad));
    assert_eq!(handle_of(7), Ok(7));
    assert_eq!(index_of(-1), Err(ArgumentError::Bad));
    assert_eq!(pairs_of(vec!["KR".into()]), Err(ArgumentError::Bad));
    assert_eq!(
        pairs_of(vec!["KR".into(), "1".into()]),
        Ok(vec![("KR".into(), "1".into())])
    );
    let servers = servers_of(vec!["1".into(), "KR".into(), "2".into(), "JP".into()]).unwrap();
    assert_eq!(servers.get("2").map(String::as_str), Some("JP"));
}

fn run_flow(engine: &Engine, root: &Path) {
    assert_eq!(
        json(&open_entry_with(engine, || Ok(root
            .to_string_lossy()
            .into_owned())))["schema"],
        1
    );
    let loaded = json(&outside_load_entry_with(engine, || Ok(Vec::new())));
    assert_eq!(loaded["restores"], Value::Array(Vec::new()));
    assert_eq!(loaded["warnings"], 0);
    json(&outside_set_running_entry_with(engine, || {
        Ok((true, 1_800_000_001))
    }));
    let running = json(&run_set_running_entry_with(engine, || {
        Ok((true, IndexView::default()))
    }));
    assert_eq!(running["failure"], Value::Null);
    let parsed = json(&parse_entry_with(engine, || {
        Ok(("login/top".to_owned(), LOGIN.to_vec(), None))
    }));
    assert_eq!(parsed["userId"], "70001");
    assert_eq!(parsed["replacesAccount"], true);
    assert_eq!(parsed["view"], Value::Null);
    let handle = parsed["handle"].as_u64().unwrap();
    let diagnosed = json(&diagnose_entry_with(engine, || {
        Ok((handle, "KR".to_owned(), 1_800_000_010))
    }));
    assert_eq!(diagnosed["diagnostic"], "nothing");
    let merged = json(&merge_entry_with(engine, || {
        Ok((
            handle,
            "70001".to_owned(),
            false,
            false,
            true,
            1_800_000_010,
            false,
        ))
    }));
    assert_eq!(merged["result"], "changed");
    assert_eq!(merged["newLogin"], true);
    assert_eq!(merged["summary"]["masterName"], "Sample");
    assert_eq!(merged["gameName"], "Sample");
    let generation = merged["generation"].as_u64().unwrap();
    let ran = json(&run_entry_with(engine, || {
        Ok((handle, Some("KR".to_owned()), 1_800_000_010))
    }));
    assert_eq!(ran["delivered"], false);
    let mut servers = Servers::new();
    servers.insert("70001".to_owned(), "KR".to_owned());
    let outcome = json(&outside_entry_with(engine, || {
        Ok((
            handle,
            Some("KR".to_owned()),
            servers.clone(),
            1_800_000_010,
            "period-1".to_owned(),
        ))
    }));
    assert_eq!(outcome["failure"], Value::Null);
    json(&release_entry_with(engine, || Ok(handle)));
    assert_eq!(
        release_entry_with(engine, || Ok(handle)),
        vec![CODE_BAD_ARGUMENT]
    );
    let friends = json(&parse_entry_with(engine, || {
        Ok(("friend/top".to_owned(), FRIEND_TOP.to_vec(), None))
    }));
    assert_eq!(friends["friendOwner"], "70001");
    let friends = friends["handle"].as_u64().unwrap();
    let roster = json(&roster_entry_with(engine, || {
        Ok((friends, "70001".to_owned(), false, false, 1_800_000_011))
    }));
    assert_eq!(roster["roster"], "changed");
    assert!(roster["friendCount"].as_u64().unwrap() >= 1);
    json(&write_roster_entry_with(engine, || Ok(friends)));
    assert!(
        root.join("accounts")
            .join("70001")
            .join("friends.json")
            .is_file()
    );
    assert_eq!(
        write_roster_entry_with(engine, || Ok(friends)),
        vec![CODE_BAD_ARGUMENT]
    );
    json(&release_entry_with(engine, || Ok(friends)));
    let saved = json(&save_state_entry_with(engine, || Ok("70001".to_owned())));
    assert_eq!(saved["saved"], "written");
    let same = json(&read_state_entry_with(engine, || {
        Ok(("70001".to_owned(), Some(generation), false))
    }));
    assert_eq!(same["state"], "same");
    let read = read_state_entry_with(engine, || Ok(("70001".to_owned(), None, false)));
    let header = json(&read);
    assert_eq!(header["state"], "resident");
    assert_eq!(header["generation"].as_u64(), Some(generation));
    let parsed = json(&parse_entry_with(engine, || {
        Ok(("item/use".to_owned(), ITEM_USE.to_vec(), None))
    }));
    let handle = parsed["handle"].as_u64().unwrap();
    let merged = json(&merge_entry_with(engine, || {
        Ok((
            handle,
            "70001".to_owned(),
            true,
            true,
            true,
            1_800_000_060,
            false,
        ))
    }));
    assert_eq!(merged["result"], "changed");
    let outcome = json(&outside_entry_with(engine, || {
        Ok((
            handle,
            Some("KR".to_owned()),
            servers.clone(),
            1_800_000_060,
            "period-1".to_owned(),
        ))
    }));
    assert_eq!(outcome["periodIdUsed"], true);
    let effects = outcome["effects"].as_array().unwrap();
    let write_at = effects
        .iter()
        .position(|e| e.get("write").is_some())
        .unwrap();
    json(&effect_entry_with(engine, || Ok(write_at)));
    assert!(
        root.join("accounts")
            .join("70001")
            .join("outside-period.json")
            .is_file()
    );
    assert_eq!(effect_entry_with(engine, || Ok(0)), vec![CODE_BAD_ARGUMENT]);
    assert_eq!(
        json(&stopped_at_entry_with(engine, || Ok(effects.len())))["ok"],
        true
    );
    json(&release_entry_with(engine, || Ok(handle)));
    assert_eq!(
        json(&outside_accounts_entry_with(engine, || Ok(())))["accounts"],
        serde_json::json!(["70001"])
    );
    let published = json(&outside_publish_entry_with(engine, || Ok(())));
    let entry_id = published["effects"][0]["publish"][0]["id"]
        .as_str()
        .unwrap()
        .to_owned();
    assert_eq!(entry_id, "period-1");
    assert_eq!(
        published["effects"][0]["publish"][0]["period"]["accountId"],
        "70001"
    );
    let deleted = json(&outside_delete_entry_entry_with(engine, || {
        wtf8_of(&entry_id.encode_utf16().collect::<Vec<_>>())
    }));
    assert_eq!(deleted["failure"], Value::Null);
    assert!(
        deleted["effects"]
            .as_array()
            .unwrap()
            .iter()
            .any(|e| e.get("delete").is_some())
    );
    assert_eq!(
        json(&outside_accounts_entry_with(engine, || Ok(())))["accounts"],
        serde_json::json!([])
    );
    let started = json(&outside_script_start_entry_with(engine, || {
        Ok((true, "KR".to_owned(), servers.clone(), 1_800_000_100))
    }));
    assert_eq!(started["failure"], Value::Null);
    let view = IndexView {
        ids: vec!["70001".into()],
        current: vec!["70001".into()],
        server_current: vec![("KR".into(), "70001".into())],
    };
    let start = json(&run_start_entry_with(engine, || {
        Ok((true, "KR".to_owned(), view.clone()))
    }));
    assert_eq!(start["accountId"], "70001");
    assert_eq!(start["expectedServer"], "KR");
    json(&outside_script_end_entry_with(engine, || Ok(())));
    let stopped = json(&run_stop_collection_entry_with(engine, || Ok(view.clone())));
    assert_eq!(stopped["accountId"], "70001");
    let finished = json(&run_finish_entry_with(engine, || {
        Ok((view.clone(), Some(1)))
    }));
    assert_eq!(finished["accountId"], "70001");
    assert_eq!(finished["hadRun"], true);
    assert!(finished["gains"].is_object() && finished["stored"].is_object());
    assert!(finished["detail"].is_array());
    let part = json(&run_finish_part_entry_with(engine, || {
        Ok((view.clone(), Some(1), FinishPart::Finished))
    }));
    assert_eq!(part["hadRun"], false);
    assert_eq!(part["finished"], Value::Null);
    assert!(part.get("gains").is_none() && part.get("stored").is_none());
    json(&run_discard_entry_with(engine, || Ok(())));
    let prefetched = json(&prefetch_entry_with(engine, || Ok("70001".to_owned())));
    assert_eq!(prefetched["loaded"], true);
    json(&retain_entry_with(engine, || Ok(Vec::new())));
    let disk = read_state_entry_with(engine, || Ok(("70001".to_owned(), None, true)));
    assert_eq!(json(&disk)["state"], "disk");
    assert_eq!(
        json(&read_state_entry_with(engine, || Ok((
            "70001".to_owned(),
            None,
            false
        ))))["state"],
        "none"
    );
    json(&load_folder_entry_with(engine, || Ok("70001".to_owned())));
    let folder = json(&adopt_folder_entry_with(engine, || {
        Ok(("70001".to_owned(), 0))
    }));
    assert_eq!(folder["folder"], "listed");
    assert_eq!(folder["friendCount"], roster["friendCount"]);
    json(&drop_account_entry_with(engine, || Ok("70001".to_owned())));
    json(&clear_accounts_entry_with(engine, || Ok(())));
    let published = json(&outside_publish_entry_with(engine, || Ok(())));
    assert_eq!(published["effects"][0]["publish"], serde_json::json!([]));
    json(&outside_delete_entry_with(
        engine,
        || Ok("70001".to_owned()),
    ));
    json(&outside_clear_entry_with(engine, || Ok(())));
    json(&outside_service_stop_entry_with(engine, || {
        Ok(1_800_000_200)
    }));
    let restore = restore_entry_with(engine, || Ok((0, 0, true)));
    assert_eq!(restore, vec![CODE_BAD_ARGUMENT]);
    let status = json(&status_entry_with(engine, || Ok(())));
    assert_eq!(status["handles"], 0);
    assert_eq!(status["waitingBytes"], 0);
}

#[test]
fn every_reply_type_round_trips_through_the_entries() {
    let root = temp_root("round-trip");
    let engine = Engine::new();
    run_flow(&engine, &root);
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_full_waiting_table_is_code_103_and_a_failed_write_is_code_104() {
    let root = temp_root("codes");
    let engine = Engine::with_limits(Limits {
        handles: 1,
        ..Limits::default()
    });
    json(&open_entry_with(&engine, || {
        Ok(root.to_string_lossy().into_owned())
    }));
    let first = json(&parse_entry_with(&engine, || {
        Ok(("login/top".to_owned(), LOGIN.to_vec(), None))
    }));
    assert_eq!(
        parse_entry_with(&engine, || Ok((
            "item/use".to_owned(),
            ITEM_USE.to_vec(),
            None
        ))),
        vec![CODE_WAITING]
    );
    let handle = first["handle"].as_u64().unwrap();
    json(&merge_entry_with(&engine, || {
        Ok((handle, "70001".to_owned(), false, false, true, 1, false))
    }));
    std::fs::create_dir_all(
        root.join("accounts")
            .join("70001")
            .join("account-state.json"),
    )
    .unwrap();
    assert_eq!(
        save_state_entry_with(&engine, || Ok("70001".to_owned())),
        vec![CODE_IO]
    );
    json(&release_entry_with(&engine, || Ok(handle)));
    assert_eq!(
        parse_entry_with(&engine, || Ok((
            "item/use".to_owned(),
            b"[1]".to_vec(),
            None
        ))),
        vec![fga_capture::Refusal::NotAnObject.code()]
    );
    let _ = std::fs::remove_dir_all(&root);
}

const LOGIN_WITH_SERVANT: &[u8] = br#"{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{"userGame":[{"userId":"70001","name":"Sample","lv":10,"exp":100,"qp":1000,"actMax":140,"actRecoverAt":1800000000}],"tblUserGame":[{"userId":"70001","friendPoint":5000}],"userItem":[{"userId":"70001","itemId":100,"num":10},{"userId":"70001","itemId":6001,"num":5}],"userSvt":[{"userId":"70001","id":5001,"svtId":100100,"lv":80}],"userSvtCollection":[{"userId":"70001","svtId":100100,"friendship":10,"friendshipRank":5,"friendshipExceedCount":0}]},"serverTime":1800000000}}"#;
const BATTLE_SETUP: &[u8] = br#"{"cache":{"updated":{"battle":[{"id":11,"questId":94000101}]}}}"#;
const BATTLE_RESULT: &[u8] = br#"{"response":[{"nid":"battle_result","resCode":"00","success":{"resultDropInfos":[{"type":2,"objectId":6001,"num":2},{"type":2,"objectId":1,"num":1000}],"phaseClearQp":100,"firstClearRewardQp":0,"oldUserGame":[{"userId":"70001","exp":100}],"oldUserSvtCollection":[{"svtId":100100,"friendship":10,"friendshipRank":5}],"oldUserSvt":[],"myDeck":{"svts":[{"id":1,"userSvtId":5001}]}}}],"cache":{"updated":{"userGame":[{"userId":"70001","exp":250}],"userSvtCollection":[{"userId":"70001","svtId":100100,"friendship":60,"friendshipRank":5,"friendshipExceedCount":0}],"userItem":[{"userId":"70001","itemId":6001,"num":7}]}}}"#;

fn respond(engine: &Engine, path: &str, body: &[u8], load: bool, now: i64) -> (u64, Value) {
    let parsed = json(&parse_entry_with(engine, || {
        Ok((path.to_owned(), body.to_vec(), None))
    }));
    let handle = parsed["handle"].as_u64().unwrap();
    let merged = json(&merge_entry_with(engine, || {
        Ok((handle, "70001".to_owned(), load, true, true, now, false))
    }));
    (handle, merged)
}

fn run_more_flow(engine: &Engine, root: &Path) {
    json(&open_entry_with(engine, || {
        Ok(root.to_string_lossy().into_owned())
    }));
    json(&outside_load_entry_with(engine, || Ok(Vec::new())));
    json(&outside_set_running_entry_with(engine, || {
        Ok((true, 1_800_000_001))
    }));
    let mut servers = Servers::new();
    servers.insert("70001".to_owned(), "KR".to_owned());
    let view = IndexView {
        ids: vec!["70001".into()],
        current: vec!["70001".into()],
        server_current: vec![("KR".into(), "70001".into())],
    };
    let (login, merged) = respond(
        engine,
        "login/top",
        LOGIN_WITH_SERVANT,
        false,
        1_800_000_010,
    );
    assert_eq!(merged["result"], "changed");
    json(&release_entry_with(engine, || Ok(login)));
    let start = json(&run_start_entry_with(engine, || {
        Ok((true, "KR".to_owned(), view.clone()))
    }));
    assert_eq!(start["failure"], Value::Null);
    let (setup, _) = respond(engine, "battle/setup", BATTLE_SETUP, true, 1_800_000_050);
    json(&run_entry_with(engine, || {
        Ok((setup, Some("KR".to_owned()), 1_800_000_050))
    }));
    json(&release_entry_with(engine, || Ok(setup)));
    let (result, merged) = respond(engine, "battle/result", BATTLE_RESULT, true, 1_800_000_060);
    assert_eq!(merged["result"], "changed");
    let ran = json(&run_entry_with(engine, || {
        Ok((result, Some("KR".to_owned()), 1_800_000_060))
    }));
    assert_eq!(ran["failure"], Value::Null);
    assert_eq!(ran["delivered"], true);
    assert!(ran["battle"].is_object(), "{}", ran["battle"]);
    assert!(ran["battle"]["drops"].is_object() || ran["battle"]["drops"].is_array());
    json(&release_entry_with(engine, || Ok(result)));
    json(&run_discard_entry_with(engine, || Ok(())));
    let friends = json(&parse_entry_with(engine, || {
        Ok(("friend/top".to_owned(), FRIEND_TOP.to_vec(), None))
    }));
    let friends = friends["handle"].as_u64().unwrap();
    let diagnosed = json(&diagnose_entry_with(engine, || {
        Ok((friends, "KR".to_owned(), 1_800_000_070))
    }));
    assert_eq!(diagnosed["diagnostic"], "ready");
    let written = json(&write_diagnostic_entry_with(engine, || Ok(friends)));
    assert_eq!(written["diagnostic"], "written");
    assert!(
        root.join("diagnostics")
            .join("friend-fields.json")
            .is_file()
    );
    json(&release_entry_with(engine, || Ok(friends)));
    let (item, merged) = respond(engine, "item/use", ITEM_USE, true, 1_800_000_080);
    assert_eq!(merged["result"], "changed");
    let outcome = json(&outside_entry_with(engine, || {
        Ok((
            item,
            Some("KR".to_owned()),
            servers.clone(),
            1_800_000_080,
            "period-1".to_owned(),
        ))
    }));
    let effects = outcome["effects"].as_array().unwrap().clone();
    let save = effects.iter().find(|e| e.get("save").is_some()).unwrap();
    assert_eq!(save["save"], "70001");
    assert!(save["unlessStateFile"].is_boolean());
    let write_at = effects
        .iter()
        .position(|e| e.get("write").is_some())
        .unwrap();
    json(&effect_entry_with(engine, || Ok(write_at)));
    json(&release_entry_with(engine, || Ok(item)));
    json(&save_state_entry_with(engine, || Ok("70001".to_owned())));
    let loaded = json(&outside_load_entry_with(engine, || {
        Ok(vec!["70001".to_owned()])
    }));
    assert_eq!(loaded["restores"].as_array().unwrap().len(), 1);
    assert_eq!(loaded["restores"][0]["account"], "70001");
    let skipped = json(&restore_entry_with(engine, || Ok((0, i64::MAX, true))));
    assert_eq!(skipped["restore"], "notApplied");
    let restored = json(&restore_entry_with(engine, || Ok((0, 0, true))));
    assert_eq!(restored["restore"], "restored");
    assert!(restored["generation"].as_u64().is_some());
    assert!(restored["summary"]["masterName"].is_string());
    assert!(restored["summary"]["lastUpdateTime"].is_i64());
    assert!(restored["gameName"].is_string() || restored["gameName"].is_null());
    assert!(restored["gameNameMalformed"].is_boolean());
    let started = json(&outside_script_start_entry_with(engine, || {
        Ok((true, "KR".to_owned(), servers.clone(), 1_800_000_100))
    }));
    let hand_over = started["effects"]
        .as_array()
        .unwrap()
        .iter()
        .find_map(|e| e.get("handOver"))
        .unwrap()
        .clone();
    assert_eq!(hand_over["id"], "period-1");
    assert_eq!(hand_over["accountId"], "70001");
    assert!(hand_over["startedAt"].as_i64().unwrap() <= hand_over["endedAt"].as_i64().unwrap());
    assert_eq!(hand_over["period"]["accountId"], "70001");
    let not_held = json(&save_state_entry_with(engine, || Ok("70002".to_owned())));
    assert_eq!(not_held["saved"], "notHeld");
    std::fs::create_dir_all(root.join("accounts").join("70003")).unwrap();
    json(&load_folder_entry_with(engine, || Ok("70003".to_owned())));
    let dropped = json(&adopt_folder_entry_with(engine, || {
        Ok(("70003".to_owned(), 0))
    }));
    assert_eq!(dropped["folder"], "unreadable");
}

#[test]
fn the_restored_battle_written_diagnostic_hand_over_and_dropped_replies_decode() {
    let root = temp_root("more-replies");
    let engine = Engine::new();
    run_more_flow(&engine, &root);
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_panic_while_the_engine_is_made_is_code_100() {
    let hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(|_| {}));
    let reply = with_engine(
        || -> &'static Engine { panic!("engine init") },
        |_| unreachable!(),
    );
    std::panic::set_hook(hook);
    assert_eq!(reply, vec![CODE_PANIC]);
    let engine = Engine::new();
    let status = with_engine(|| &engine, |e| status_entry_with(e, || Ok(())));
    assert_eq!(json(&status)["handles"], 0);
}

#[test]
fn a_list_is_capped_by_its_total_units() {
    let mut remaining = MAX_LIST_UNITS;
    for _ in 0..(MAX_LIST_UNITS / MAX_TEXT_UNITS) {
        assert_eq!(list_budget_take(&mut remaining, MAX_TEXT_UNITS), Ok(()));
    }
    assert_eq!(remaining, 0);
    assert_eq!(list_budget_take(&mut remaining, 1), Err(ArgumentError::Bad));
    let mut remaining = 10;
    assert_eq!(
        list_budget_take(&mut remaining, 11),
        Err(ArgumentError::Bad)
    );
    assert_eq!(list_budget_take(&mut remaining, 10), Ok(()));
    let mut remaining = MAX_LIST_UNITS;
    assert_eq!(
        list_budget_take(&mut remaining, MAX_TEXT_UNITS + 1),
        Err(ArgumentError::Bad)
    );
    const { assert!(MAX_LIST * MAX_TEXT_UNITS > MAX_LIST_UNITS) };
}

#[derive(Clone, Copy)]
enum Java {
    Takes,
    Refuses,
    RefusesEveryArray,
    HasPendingException,
    Panics,
}

struct FakeJava {
    java: Java,
}

impl JavaOut for FakeJava {
    type Array = Option<u8>;

    fn bytes(&mut self, reply: Vec<u8>) -> (Option<u8>, bool) {
        match self.java {
            Java::Takes => (reply.first().copied(), true),
            Java::Refuses if reply.len() == 1 => (None, false),
            Java::Refuses => (Some(CODE_OUT_OF_MEMORY), false),
            Java::RefusesEveryArray => (None, false),
            Java::HasPendingException => (Some(CODE_BAD_ARGUMENT), false),
            Java::Panics => panic!("array"),
        }
    }

    fn code(&mut self, code: u8) -> Option<u8> {
        Some(code)
    }

    fn clear(&mut self) {}

    fn nothing(&mut self) -> Option<u8> {
        None
    }
}

fn parse_through(engine: &Engine, java: Java) -> Option<u8> {
    let reply = parse_entry_with(engine, || {
        Ok(("login/top".to_owned(), LOGIN.to_vec(), None))
    });
    let mut out = FakeJava { java };
    deliver_parse(&mut out, reply, |handle| {
        let _ = release_entry_with(engine, || Ok(handle));
    })
}

fn one_handle_engine(label: &str) -> (Engine, std::path::PathBuf) {
    let root = temp_root(label);
    let engine = Engine::with_limits(Limits {
        handles: 1,
        ..Limits::default()
    });
    json(&open_entry_with(&engine, || {
        Ok(root.to_string_lossy().into_owned())
    }));
    (engine, root)
}

#[test]
fn a_parse_reply_that_cannot_become_a_java_array_releases_its_handle() {
    for (java, code) in [
        (Java::Refuses, Some(CODE_OUT_OF_MEMORY)),
        (Java::RefusesEveryArray, None),
        (Java::HasPendingException, Some(CODE_BAD_ARGUMENT)),
    ] {
        let (engine, root) = one_handle_engine("refused");
        assert_eq!(parse_through(&engine, java), code);
        assert_eq!(parse_through(&engine, Java::Takes), Some(b'{'));
        assert_eq!(parse_through(&engine, Java::Takes), Some(CODE_WAITING));
        let _ = std::fs::remove_dir_all(&root);
    }
}

#[test]
fn a_panic_while_a_parse_reply_is_delivered_releases_its_handle() {
    let (engine, root) = one_handle_engine("delivery-panic");
    assert_eq!(parse_through(&engine, Java::Panics), Some(CODE_PANIC));
    assert_eq!(parse_through(&engine, Java::Takes), Some(b'{'));
    assert_eq!(parse_through(&engine, Java::Takes), Some(CODE_WAITING));
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_parse_reply_that_reaches_java_keeps_its_handle() {
    let (engine, root) = one_handle_engine("reached");
    assert_eq!(parse_through(&engine, Java::Takes), Some(b'{'));
    assert_eq!(parse_through(&engine, Java::Refuses), None);
    assert_eq!(parse_through(&engine, Java::Takes), Some(CODE_WAITING));
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_merge_that_needs_a_saved_state_asks_and_the_load_entry_reads_it() {
    let root = temp_root("needs-disk");
    let engine = Engine::new();
    json(&open_entry_with(&engine, || {
        Ok(root.to_string_lossy().into_owned())
    }));
    let (login, _) = respond(&engine, "login/top", LOGIN, false, 1_800_000_000);
    json(&release_entry_with(&engine, || Ok(login)));
    json(&save_state_entry_with(&engine, || Ok("70001".to_owned())));
    json(&retain_entry_with(&engine, || Ok(Vec::new())));
    let parsed = json(&parse_entry_with(&engine, || {
        Ok(("item/use".to_owned(), ITEM_USE.to_vec(), None))
    }));
    let handle = parsed["handle"].as_u64().unwrap();
    let merge = || {
        json(&merge_entry_with(&engine, || {
            Ok((
                handle,
                "70001".to_owned(),
                true,
                true,
                false,
                1_800_000_060,
                false,
            ))
        }))
    };
    let asked = merge();
    assert_eq!(asked["needsDisk"], "state");
    assert_eq!(asked["id"], "70001");
    json(&load_entry_with(&engine, || Ok(())));
    assert_eq!(merge()["result"], "changed");
    assert_eq!(load_entry_with(&engine, || Ok(())), vec![CODE_BAD_ARGUMENT]);
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn the_finish_part_is_0_or_1() {
    assert_eq!(finish_part_of(0), Ok(FinishPart::Finished));
    assert_eq!(finish_part_of(1), Ok(FinishPart::Gains));
    for bad in [-1, 2, jint::MAX] {
        assert_eq!(finish_part_of(bad), Err(ArgumentError::Bad));
    }
}
