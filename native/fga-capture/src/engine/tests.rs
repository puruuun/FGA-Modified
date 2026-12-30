use super::*;
use crate::outside::OpenEntry;
use crate::period::OutsidePeriod;
use serde_json::Value;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::atomic::Ordering;

const KR: &str = "KR";

static NULL: Value = Value::Null;

trait At {
    fn at(&self, key: &str) -> &Value;
    fn nth(&self, index: usize) -> &Value;
}

impl At for Value {
    fn at(&self, key: &str) -> &Value {
        self.get(key).unwrap_or(&NULL)
    }

    fn nth(&self, index: usize) -> &Value {
        self.get(index).unwrap_or(&NULL)
    }
}

fn temp(label: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!(
        "fga-engine-{label}-{}-{:?}",
        std::process::id(),
        std::thread::current().id()
    ));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

fn json(reply: Reply) -> Value {
    let bytes = reply.unwrap();
    let line = bytes.split(|&b| b == b'\n').next().unwrap();
    let value: Value = serde_json::from_slice(line).unwrap();
    assert_eq!(value.at("schema"), 1);
    value
}

fn login(id: &str, extra: &str) -> Vec<u8> {
    format!(
        r#"{{"response":[{{"nid":"login","resCode":"00","success":{{"addFriendPoint":0}}}}],"cache":{{"replaced":{{"userGame":[{{"userId":"{id}","name":"Sample {id}","lv":10,"exp":100,"qp":1000,"mana":1,"rarePri":1,"freeStone":3,"chargeStone":0,"actMax":140,"actRecoverAt":1800000000}}],"tblUserGame":[{{"userId":"{id}","friendPoint":5000}}],"userItem":[{{"userId":"{id}","itemId":100,"num":10}},{{"userId":"{id}","itemId":6001,"num":5}}],"userSvt":[{{"userId":"{id}","id":5001,"svtId":100100,"lv":80}}],"userSvtCollection":[{{"userId":"{id}","svtId":100100,"friendship":10,"friendshipRank":5,"friendshipExceedCount":0}}]{extra}}},"serverTime":1800000000}}}}"#
    )
    .into_bytes()
}

fn item_use(id: &str, num: i64) -> Vec<u8> {
    format!(
        r#"{{"response":[{{"nid":"item","resCode":"00"}}],"cache":{{"updated":{{"userItem":[{{"userId":"{id}","itemId":100,"num":{num}}}]}}}}}}"#
    )
    .into_bytes()
}

const BATTLE_SETUP: &[u8] = br#"{"cache":{"updated":{"battle":[{"id":11,"questId":94000101}]}}}"#;

const BATTLE_RESULT: &[u8] = br#"{"response":[{"nid":"battle_result","resCode":"00","success":{"resultDropInfos":[{"type":2,"objectId":6001,"num":2},{"type":2,"objectId":1,"num":1000}],"phaseClearQp":100,"firstClearRewardQp":0,"oldUserGame":[{"userId":"70001","exp":100}],"oldUserSvtCollection":[{"svtId":100100,"friendship":10,"friendshipRank":5}],"oldUserSvt":[],"myDeck":{"svts":[{"id":1,"userSvtId":5001}]}}}],"cache":{"updated":{"userGame":[{"userId":"70001","exp":250}],"userSvtCollection":[{"userId":"70001","svtId":100100,"friendship":60,"friendshipRank":5,"friendshipExceedCount":0}],"userItem":[{"userId":"70001","itemId":6001,"num":7}]}}}"#;

const FRIEND_TOP: &[u8] = br#"{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[{"userId":"70001","friendId":"90001","status":3},{"userId":"90001","friendId":"70001","status":3}]},"updated":{"otherUserGame":[{"type":1,"userId":"90001","userName":"Friend 90001","userLv":150,"userSvtLeaderHash":[{"supportDeckId":1,"classId":1,"svtId":100200,"lv":90,"grandSvt":0}]}]}}}"#;

const FOLLOWER_LIST: &[u8] = br#"{"response":[{"nid":"follower","resCode":"00"}],"cache":{"updated":{"userFollower":[{"userId":"70001","followerInfo":[{"type":1,"userId":"90001","userName":"Friend 90001","userLv":151,"userSvtLeaderHash":[{"supportDeckId":1,"classId":1,"svtId":100600,"lv":90,"grandSvt":0}]}]}]}}}"#;

fn open_engine(label: &str, limits: Limits) -> (Engine, PathBuf) {
    let root = temp(label);
    let engine = Engine::with_limits(limits);
    json(engine.open(&root));
    json(engine.outside_load(&[]));
    json(engine.outside_set_running(true, 1_800_000_001));
    (engine, root)
}

fn needs_disk(reply: &Reply) -> bool {
    let Ok(bytes) = reply else {
        return false;
    };
    let line = bytes.split(|&b| b == b'\n').next().unwrap_or_default();
    serde_json::from_slice::<Value>(line).is_ok_and(|v| v.get("needsDisk").is_some())
}

fn with_disk(engine: &Engine, call: impl Fn(&Engine) -> Reply) -> Reply {
    let mut reply = call(engine);
    for _ in 0..2 {
        if !needs_disk(&reply) {
            return reply;
        }
        json(engine.load());
        reply = call(engine);
    }
    reply
}

fn parse(engine: &Engine, path: &str, body: &[u8]) -> u64 {
    json(engine.parse(path, body, None))
        .at("handle")
        .as_u64()
        .unwrap()
}

fn apply(engine: &Engine, path: &str, body: &[u8], id: &str, now: i64) -> (u64, Value) {
    let handle = parse(engine, path, body);
    let load = path != "login/top";
    let merged = json(with_disk(engine, |e| {
        e.merge(handle, id, load, true, true, now)
    }));
    (handle, merged)
}

fn servers(pairs: &[(&str, &str)]) -> Servers {
    pairs
        .iter()
        .map(|(a, s)| ((*a).to_owned(), (*s).to_owned()))
        .collect()
}

fn view(id: &str) -> IndexView {
    IndexView {
        ids: vec![id.to_owned()],
        current: vec![id.to_owned()],
        server_current: vec![(KR.to_owned(), id.to_owned())],
    }
}

fn generation(engine: &Engine, id: &str) -> Option<u64> {
    engine.resident(id).map(|r| r.generation)
}

fn session<T>(engine: &Engine, work: impl FnOnce(&Engine, &mut Session) -> T) -> T {
    engine.with_session("test", |e, s| Ok(work(e, s))).unwrap()
}

fn account_total(engine: &Engine, id: &str) -> usize {
    let next = engine.resident(id).unwrap().state;
    session(engine, |e, s| {
        next.table_bytes()
            .saturating_add(e.battle_bytes(s, id))
            .saturating_add(e.roster_bytes(s, id))
            .saturating_add(e.end_bytes(s, id, Some(&next)))
            .saturating_add(s.outside.held_bytes(id, Some(&next)))
    })
}

fn open_period(engine: &Engine, id: &str, now: i64, num: i64, period_id: &str) -> Value {
    let (handle, merged) = apply(engine, "item/use", &item_use(id, num), id, now);
    assert_eq!(merged.at("result"), "changed");
    let out = json(engine.outside(handle, Some(KR), &servers(&[(id, KR)]), now, period_id));
    for (k, effect) in out.at("effects").as_array().unwrap().iter().enumerate() {
        if effect.get("write").is_some() || effect.get("delete").is_some() {
            json(engine.effect(k));
        }
    }
    json(engine.release(handle));
    out
}

#[test]
fn a_new_engine_is_available_and_holds_nothing() {
    let engine = Engine::new();
    assert_eq!(engine.unavailable(), None);
    let status = json(engine.status());
    assert_eq!(status.at("handles"), 0);
    assert_eq!(*status.at("resident"), serde_json::json!([]));
}

#[test]
fn a_read_gives_the_state_parts_and_same_for_a_known_generation() {
    let (engine, root) = open_engine("read", Limits::default());
    let (handle, merged) = apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    assert_eq!(merged.at("result"), "changed");
    let g1 = merged.at("generation").as_u64().unwrap();
    assert_eq!(generation(&engine, "70001"), Some(g1));
    let state = engine.resident("70001").unwrap().state;
    let bytes = engine.read_state("70001", None, false).unwrap();
    let at = bytes.iter().position(|&b| b == b'\n').unwrap();
    let header: Value = serde_json::from_slice(bytes.get(..at).unwrap()).unwrap();
    assert_eq!(header.at("state"), "resident");
    assert_eq!(header.at("generation").as_u64(), Some(g1));
    assert_eq!(header.at("lastUpdateTime"), state.last_update_time());
    assert_eq!(header.at("snapshotTime"), state.snapshot_time());
    let mut rest = bytes.get(at + 1..).unwrap();
    let login_len = header.at("loginResponse").as_u64().unwrap() as usize;
    assert_eq!(
        rest.get(..login_len).unwrap(),
        state.login_response().as_slice()
    );
    rest = rest.get(login_len..).unwrap();
    let tables = header.at("tables").as_array().unwrap();
    assert_eq!(tables.len(), state.tables().len());
    for (pair, (name, text)) in tables.iter().zip(state.tables()) {
        assert_eq!(pair.nth(0).as_str().unwrap().as_bytes(), name.as_slice());
        let len = pair.nth(1).as_u64().unwrap() as usize;
        assert_eq!(rest.get(..len).unwrap(), text.as_slice());
        rest = rest.get(len..).unwrap();
    }
    assert!(rest.is_empty());
    assert_eq!(
        json(engine.read_state("70001", Some(g1), false)).at("state"),
        "same"
    );
    json(engine.release(handle));
    let (handle, merged) = apply(
        &engine,
        "item/use",
        &item_use("70001", 9),
        "70001",
        1_800_000_060,
    );
    let g2 = merged.at("generation").as_u64().unwrap();
    assert!(g2 > g1);
    assert_eq!(
        json(engine.read_state("70001", Some(g1), false)).at("state"),
        "resident"
    );
    json(engine.release(handle));
    let (handle, merged) = apply(
        &engine,
        "item/use",
        &item_use("70001", 9),
        "70001",
        1_800_000_061,
    );
    assert_eq!(merged.at("result"), "unchanged");
    assert_eq!(*merged.at("generation"), Value::Null);
    assert_eq!(generation(&engine, "70001"), Some(g2));
    json(engine.release(handle));
    assert_eq!(
        json(engine.read_state("70002", None, true)).at("state"),
        "unreadable"
    );
    assert_eq!(
        json(engine.read_state("70002", None, false)).at("state"),
        "none"
    );
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn decision_1_the_open_period_counts_against_the_account_cap_and_nothing_changes() {
    let scenario = |engine: &Engine| {
        apply(
            engine,
            "login/top",
            &login("70001", ""),
            "70001",
            1_800_000_010,
        );
        open_period(engine, "70001", 1_800_000_060, 9, "p1");
        let handle = parse(engine, "item/use", &item_use("70001", 8));
        (
            handle,
            json(engine.merge(handle, "70001", true, true, true, 1_800_000_120)),
        )
    };
    let (measure, root) = open_engine("cap-period-measure", Limits::default());
    let (_, merged) = scenario(&measure);
    assert_eq!(merged.at("result"), "changed");
    let total = account_total(&measure, "70001");
    let period = session(&measure, |_, s| {
        let next = measure.resident("70001").unwrap().state;
        s.outside.held_bytes("70001", Some(&next))
    });
    assert!(period > 0);
    let _ = std::fs::remove_dir_all(root);
    for (cap, expected) in [(total - 1, "tooLarge"), (total, "changed")] {
        let (engine, root) = open_engine(
            "cap-period",
            Limits {
                account: cap,
                ..Limits::default()
            },
        );
        let before = {
            apply(
                &engine,
                "login/top",
                &login("70001", ""),
                "70001",
                1_800_000_010,
            );
            open_period(&engine, "70001", 1_800_000_060, 9, "p1");
            generation(&engine, "70001")
        };
        let handle = parse(&engine, "item/use", &item_use("70001", 8));
        let merged = json(engine.merge(handle, "70001", true, true, true, 1_800_000_120));
        assert_eq!(merged.at("result"), expected, "cap {cap}");
        if expected == "tooLarge" {
            assert_eq!(generation(&engine, "70001"), before);
            assert_eq!(merged.at("newLogin"), false);
            assert_eq!(
                engine.run(handle, Some(KR), 1),
                Err(EngineError::BadArgument)
            );
        }
        let _ = std::fs::remove_dir_all(root);
    }
}

fn battle_scenario(engine: &Engine) -> u64 {
    apply(
        engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    json(engine.run_start(true, KR, &view("70001")));
    let (setup, _) = apply(engine, "battle/setup", BATTLE_SETUP, "70001", 1_800_000_050);
    json(engine.run(setup, Some(KR), 1_800_000_050));
    json(engine.release(setup));
    let (result, merged) = apply(
        engine,
        "battle/result",
        BATTLE_RESULT,
        "70001",
        1_800_000_060,
    );
    assert_eq!(merged.at("result"), "changed");
    result
}

#[test]
fn decision_1_the_run_battles_and_end_state_count_only_for_their_own_account() {
    let (measure, root) = open_engine("cap-run-measure", Limits::default());
    let result = battle_scenario(&measure);
    let ran = json(measure.run(result, Some(KR), 1_800_000_060));
    assert_eq!(*ran.at("failure"), Value::Null);
    json(measure.release(result));
    let handle = parse(&measure, "item/use", &item_use("70001", 8));
    assert_eq!(
        json(measure.merge(handle, "70001", true, true, true, 1_800_000_120)).at("result"),
        "changed"
    );
    let total = account_total(&measure, "70001");
    let (battles, end) = session(&measure, |e, s| {
        let next = measure.resident("70001").unwrap().state;
        (
            e.battle_bytes(s, "70001"),
            e.end_bytes(s, "70001", Some(&next)),
        )
    });
    assert!(battles > 0 && end > 0, "{battles} {end}");
    assert_eq!(session(&measure, |e, s| e.battle_bytes(s, "70002")), 0);
    let _ = std::fs::remove_dir_all(root);
    let (engine, root) = open_engine(
        "cap-run",
        Limits {
            account: total - 1,
            ..Limits::default()
        },
    );
    let result = battle_scenario(&engine);
    json(engine.run(result, Some(KR), 1_800_000_060));
    json(engine.release(result));
    let before = generation(&engine, "70001");
    let handle = parse(&engine, "item/use", &item_use("70001", 8));
    assert_eq!(
        json(engine.merge(handle, "70001", true, true, true, 1_800_000_120)).at("result"),
        "tooLarge"
    );
    assert_eq!(generation(&engine, "70001"), before);
    json(engine.release(handle));
    let other = parse(&engine, "login/top", &login("70002", ""));
    assert_eq!(
        json(engine.merge(other, "70002", false, false, true, 1_800_000_130)).at("result"),
        "changed"
    );
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn decision_1_the_roster_counts_the_open_period_but_not_itself() {
    let scenario = |engine: &Engine| -> Value {
        apply(
            engine,
            "login/top",
            &login("70001", ""),
            "70001",
            1_800_000_010,
        );
        open_period(engine, "70001", 1_800_000_060, 9, "p1");
        let handle = parse(engine, "friend/top", FRIEND_TOP);
        json(engine.roster(handle, "70001", false, false, 1_800_000_100))
    };
    let (measure, root) = open_engine("cap-roster-measure", Limits::default());
    assert_eq!(scenario(&measure).at("roster"), "changed");
    let (roster, period) = session(&measure, |e, s| {
        let state = measure.resident("70001").unwrap().state;
        let roster = s
            .step
            .as_ref()
            .and_then(|st| st.roster.as_ref())
            .map(|(_, r)| r.held_bytes())
            .unwrap();
        (
            roster,
            e.battle_bytes(s, "70001") + s.outside.held_bytes("70001", Some(&state)),
        )
    });
    assert!(period > 0);
    let _ = std::fs::remove_dir_all(root);
    for (cap, expected) in [
        (roster + period - 1, "tooLarge"),
        (roster + period, "changed"),
    ] {
        let (engine, root) = open_engine(
            "cap-roster",
            Limits {
                account: cap,
                ..Limits::default()
            },
        );
        assert_eq!(scenario(&engine).at("roster"), expected, "cap {cap}");
        let _ = std::fs::remove_dir_all(root);
    }
}

#[test]
fn decision_2_a_failed_run_step_is_reported_after_the_merge_and_the_battle_is_still_delivered() {
    let (engine, root) = open_engine(
        "run-fails",
        Limits {
            run_cap: 1,
            ..Limits::default()
        },
    );
    let result = battle_scenario(&engine);
    let merged_generation = generation(&engine, "70001");
    let ran = json(engine.run(result, Some(KR), 1_800_000_060));
    assert_eq!(ran.at("failure"), "tooLarge");
    assert_eq!(ran.at("delivered"), true);
    assert_eq!(ran.at("battle").at("drops").at("6001"), 2);
    assert_eq!(generation(&engine, "70001"), merged_generation);
    assert!(merged_generation.is_some());
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn decision_3_a_failed_run_start_reports_after_the_session_changed() {
    let (engine, root) = open_engine("start-fails", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    session(&engine, |_, s| s.run.set_start_limit(1));
    let started = json(engine.run_start(true, KR, &view("70001")));
    assert_eq!(started.at("failure"), "tooLarge");
    assert_eq!(started.at("accountId"), "70001");
    assert_eq!(started.at("expectedServer"), KR);
    let again = json(engine.run_set_running(true, &view("70001")));
    assert_eq!(again.at("failure"), "tooLarge");
    assert_eq!(again.at("accountId"), "70001");
    session(&engine, |_, s| {
        assert!(s.run.run().is_none());
        assert!(s.run.collecting_for("70001"));
    });
    let _ = std::fs::remove_dir_all(root);
}

fn friend_top(count: usize) -> Vec<u8> {
    let mut rows = String::new();
    let mut links = String::new();
    for i in 0..count {
        let id = 90001 + i;
        if i > 0 {
            rows.push(',');
            links.push(',');
        }
        rows.push_str(&format!(
            r#"{{"type":1,"userId":"{id}","userName":"Friend {id} with a padded name","userLv":150,"userSvtLeaderHash":[{{"supportDeckId":1,"classId":1,"svtId":100200,"lv":90,"grandSvt":0}}]}}"#
        ));
        links.push_str(&format!(
            r#"{{"userId":"70001","friendId":"{id}","status":3}},{{"userId":"{id}","friendId":"70001","status":3}}"#
        ));
    }
    format!(
        r#"{{"response":[{{"nid":"friend","resCode":"00"}}],"cache":{{"replaced":{{"tblFriend":[{links}]}},"updated":{{"otherUserGame":[{rows}]}}}}}}"#
    )
    .into_bytes()
}

fn written_roster(count: usize) -> Vec<u8> {
    let (engine, root) = open_engine("roster-source", Limits::default());
    let handle = parse(&engine, "friend/top", &friend_top(count));
    assert_eq!(
        json(engine.roster(handle, "70001", false, false, 1_800_000_050)).at("roster"),
        "changed"
    );
    json(engine.write_roster(handle));
    let bytes = std::fs::read(root.join("accounts").join("70001").join(ROSTER_FILE)).unwrap();
    let _ = std::fs::remove_dir_all(root);
    bytes
}

#[test]
fn decision_4_a_roster_file_over_the_cap_is_read_as_missing() {
    let small = written_roster(1);
    let big = written_roster(200);
    let cap = 20_000;
    assert!(matches!(
        roster::read_friends_with_cap(&small, cap),
        ReadRoster::Loaded(_)
    ));
    assert!(matches!(
        roster::read_friends_with_cap(&big, cap),
        ReadRoster::TooLarge
    ));
    assert!(matches!(roster::read_friends(&big), ReadRoster::Loaded(_)));
    let cases = [
        (small, "changed"),
        (big, "noChange"),
        (b"{broken".to_vec(), "noChange"),
    ];
    for (bytes, expected) in cases {
        let (engine, root) = open_engine(
            "roster-cap",
            Limits {
                account: cap,
                ..Limits::default()
            },
        );
        let folder = root.join("accounts").join("70001");
        std::fs::create_dir_all(&folder).unwrap();
        std::fs::write(folder.join(ROSTER_FILE), &bytes).unwrap();
        let handle = parse(&engine, "follower/list", FOLLOWER_LIST);
        let reply = json(with_disk(&engine, |e| {
            e.roster(handle, "70001", true, true, 1_800_000_100)
        }));
        assert_eq!(reply.at("roster"), expected, "{} bytes", bytes.len());
        let _ = std::fs::remove_dir_all(root);
    }
}

#[test]
fn decision_5_the_period_id_is_used_once_and_released_when_the_open_is_undone() {
    let (engine, root) = open_engine("period-id", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    let first = open_period(&engine, "70001", 1_800_000_060, 9, "p1");
    assert_eq!(first.at("periodIdUsed"), true);
    let second = open_period(&engine, "70001", 1_800_000_120, 8, "p2");
    assert_eq!(second.at("periodIdUsed"), false);
    let _ = std::fs::remove_dir_all(root);
    let (engine, root) = open_engine("period-id-undo", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    open_period(&engine, "70001", 1_800_000_060, 9, "p1");
    apply(
        &engine,
        "login/top",
        &login("70002", ""),
        "70002",
        1_800_000_070,
    );
    let file = root
        .join("accounts")
        .join("70001")
        .join(crate::period_file::PERIOD_FILE);
    std::fs::remove_file(&file).unwrap();
    std::fs::create_dir_all(file.join("blocked")).unwrap();
    let (handle, _) = apply(
        &engine,
        "item/use",
        &item_use("70002", 9),
        "70002",
        1_800_000_080,
    );
    let both = servers(&[("70001", KR), ("70002", KR)]);
    let out = json(engine.outside(handle, Some(KR), &both, 1_800_000_080, "p2"));
    assert_eq!(out.at("periodIdUsed"), true);
    let effects = out.at("effects").as_array().unwrap();
    let delete = effects
        .iter()
        .position(|e| e.get("delete").is_some())
        .unwrap();
    let write = effects
        .iter()
        .position(|e| e.get("write").is_some())
        .unwrap();
    assert!(delete < write);
    assert_eq!(engine.effect(delete), Err(EngineError::Io));
    let stopped = json(engine.stopped_at(delete));
    assert_eq!(stopped.at("ok"), true);
    assert_eq!(stopped.at("periodIdUsed"), false);
    assert_eq!(
        *json(engine.outside_accounts()).at("accounts"),
        serde_json::json!(["70001"])
    );
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn decision_6_the_servers_map_comes_with_every_call() {
    for (map, closes) in [
        (vec![("70001", KR), ("70002", KR)], true),
        (vec![("70002", KR)], false),
    ] {
        let (engine, root) = open_engine("servers", Limits::default());
        apply(
            &engine,
            "login/top",
            &login("70001", ""),
            "70001",
            1_800_000_010,
        );
        open_period(&engine, "70001", 1_800_000_060, 9, "p1");
        let (handle, merged) = apply(
            &engine,
            "login/top",
            &login("70002", ""),
            "70002",
            1_800_000_070,
        );
        assert_eq!(*merged.at("periodAccounts"), serde_json::json!(["70001"]));
        let out = json(engine.outside(handle, Some(KR), &servers(&map), 1_800_000_070, "p2"));
        let handed = out
            .at("effects")
            .as_array()
            .unwrap()
            .iter()
            .any(|e| e.get("handOver").is_some());
        assert_eq!(handed, closes, "{map:?}");
        let _ = std::fs::remove_dir_all(root);
    }
}

#[test]
fn decision_7_outside_failures_are_replies_and_the_engine_goes_on() {
    let (engine, root) = open_engine("outside-failures", Limits::default());
    let out = json(engine.outside_delete("bad id"));
    assert_eq!(out.at("failure"), "unsafeId");
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    assert_eq!(engine.unavailable(), None);
    let _ = std::fs::remove_dir_all(root);
    let mut refused = None;
    for n in 0..400 {
        let (engine, root) = open_engine("refused-undo", Limits::default());
        apply(
            &engine,
            "login/top",
            &login("70001", ""),
            "70001",
            1_800_000_010,
        );
        open_period(&engine, "70001", 1_800_000_060, 9, "p1");
        apply(
            &engine,
            "login/top",
            &login("70002", ""),
            "70002",
            1_800_000_070,
        );
        open_period(&engine, "70002", 1_800_000_080, 9, "p2");
        session(&engine, |_, s| s.outside.refuse_at(Some(n)));
        let out = json(engine.outside_set_running(false, 1_800_000_200));
        let effects = out.at("effects").as_array().unwrap().len();
        session(&engine, |_, s| s.outside.shrink_periods());
        if out.at("failure").is_null() && effects > 2 {
            let stopped = json(engine.stopped_at(1));
            if stopped.at("ok") == false {
                refused = Some(n);
                session(&engine, |_, s| s.outside.refuse_at(None));
                let published = json(engine.outside_publish());
                assert!(published.at("effects").nth(0).at("publish").is_array());
                assert_eq!(engine.unavailable(), None);
                let _ = std::fs::remove_dir_all(root);
                break;
            }
        }
        let _ = std::fs::remove_dir_all(root);
    }
    assert!(refused.is_some());
}

#[test]
fn decision_8_an_unsafe_id_is_a_bad_argument_before_any_file_is_touched() {
    let (engine, root) = open_engine("unsafe", Limits::default());
    let handle = parse(&engine, "item/use", &item_use("70001", 9));
    assert_eq!(
        engine.merge(handle, "../70001", false, false, true, 1),
        Err(EngineError::BadArgument)
    );
    assert_eq!(
        engine.roster(handle, "a/b", true, true, 1),
        Err(EngineError::BadArgument)
    );
    assert_eq!(engine.save_state(""), Err(EngineError::BadArgument));
    assert_eq!(engine.adopt_folder("..", 0), Err(EngineError::BadArgument));
    assert_eq!(engine.unavailable(), None);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn decision_9_waiting_parse_results_are_capped_by_count_and_bytes() {
    let (engine, root) = open_engine(
        "waiting",
        Limits {
            handles: 2,
            ..Limits::default()
        },
    );
    let a = parse(&engine, "item/use", &item_use("70001", 1));
    let b = parse(&engine, "item/use", &item_use("70001", 2));
    assert_eq!(
        engine.parse("item/use", &item_use("70001", 3), None),
        Err(EngineError::Waiting)
    );
    json(engine.release(a));
    let c = parse(&engine, "item/use", &item_use("70001", 3));
    json(engine.release(b));
    json(engine.release(c));
    assert_eq!(json(engine.status()).at("handles"), 0);
    let _ = std::fs::remove_dir_all(root);
    let body = login("70001", "");
    let bytes = crate::parse_response("login/top", &body, None)
        .unwrap()
        .held_bytes();
    let (engine, root) = open_engine(
        "waiting-bytes",
        Limits {
            waiting_bytes: bytes * 2 - 1,
            ..Limits::default()
        },
    );
    let a = parse(&engine, "login/top", &body);
    assert_eq!(
        engine.parse("login/top", &body, None),
        Err(EngineError::Waiting)
    );
    assert_eq!(json(engine.status()).at("waitingBytes"), bytes);
    json(engine.release(a));
    let b = parse(&engine, "login/top", &body);
    json(engine.release(b));
    assert_eq!(json(engine.status()).at("waitingBytes"), 0);
    let _ = std::fs::remove_dir_all(root);
}

fn setup_for(kind: &str, engine: &Engine, root: &Path) -> Box<dyn FnOnce(&Engine) -> Reply> {
    let fresh = || -> u64 {
        apply(
            engine,
            "login/top",
            &login("70001", ""),
            "70001",
            1_800_000_010,
        )
        .0
    };
    match kind {
        "open" => {
            let root = root.to_path_buf();
            Box::new(move |e| e.open(&root))
        }
        "parse" => Box::new(|e| e.parse("item/use", &item_use("70001", 1), None)),
        "release" => {
            let h = fresh();
            Box::new(move |e| e.release(h))
        }
        "diagnose" => {
            let h = parse(engine, "friend/top", FRIEND_TOP);
            Box::new(move |e| e.diagnose(h, KR, 1))
        }
        "roster" => {
            let h = parse(engine, "friend/top", FRIEND_TOP);
            Box::new(move |e| e.roster(h, "70001", false, false, 1))
        }
        "writeRoster" => {
            let h = parse(engine, "friend/top", FRIEND_TOP);
            json(engine.roster(h, "70001", false, false, 1));
            Box::new(move |e| e.write_roster(h))
        }
        "merge" => {
            let h = parse(engine, "login/top", &login("70001", ""));
            Box::new(move |e| e.merge(h, "70001", false, false, true, 1))
        }
        "run" => {
            let h = fresh();
            Box::new(move |e| e.run(h, Some(KR), 1))
        }
        "outside" => {
            let h = fresh();
            Box::new(move |e| e.outside(h, Some(KR), &servers(&[("70001", KR)]), 1, "p"))
        }
        "effect" | "stoppedAt" => {
            fresh();
            let (h, _) = apply(
                engine,
                "item/use",
                &item_use("70001", 9),
                "70001",
                1_800_000_060,
            );
            let out =
                json(engine.outside(h, Some(KR), &servers(&[("70001", KR)]), 1_800_000_060, "p"));
            let write = out
                .at("effects")
                .as_array()
                .unwrap()
                .iter()
                .position(|x| x.get("write").is_some())
                .unwrap();
            if kind == "effect" {
                Box::new(move |e| e.effect(write))
            } else {
                Box::new(move |e| e.stopped_at(write))
            }
        }
        "outsideLoad" => Box::new(|e| e.outside_load(&[])),
        "restore" => {
            fresh();
            open_period(engine, "70001", 1_800_000_060, 9, "p");
            json(engine.save_state("70001"));
            let loaded = json(engine.outside_load(&["70001".to_owned()]));
            assert_eq!(loaded.at("restores").as_array().unwrap().len(), 1);
            Box::new(|e| e.restore(0, 0, true))
        }
        "outsideSetRunning" => Box::new(|e| e.outside_set_running(true, 1)),
        "outsideScriptStart" => Box::new(|e| e.outside_script_start(true, KR, &Servers::new(), 1)),
        "outsideScriptEnd" => Box::new(|e| e.outside_script_end()),
        "outsideServiceStop" => Box::new(|e| e.outside_service_stop(1)),
        "outsideDelete" => Box::new(|e| e.outside_delete("70001")),
        "outsideClear" => Box::new(|e| e.outside_clear()),
        "outsideDeleteEntry" => Box::new(|e| e.outside_delete_entry(&Wtf8::from("p"))),
        "outsidePublish" => Box::new(|e| e.outside_publish()),
        "runSetRunning" => Box::new(|e| e.run_set_running(true, &IndexView::default())),
        "runStart" => Box::new(|e| e.run_start(true, KR, &IndexView::default())),
        "runStopCollection" => Box::new(|e| e.run_stop_collection(&IndexView::default())),
        "runFinish" => Box::new(|e| e.run_finish(&IndexView::default(), Some(1))),
        "runDiscard" => Box::new(|e| e.run_discard()),
        "adoptFolder" => {
            fresh();
            json(engine.save_state("70001"));
            json(engine.load_folder("70001"));
            Box::new(|e| e.adopt_folder("70001", 0))
        }
        "loadFolder" => {
            fresh();
            json(engine.save_state("70001"));
            Box::new(|e| e.load_folder("70001"))
        }
        "load" => {
            fresh();
            json(engine.save_state("70001"));
            json(engine.retain(&[]));
            let h = parse(engine, "item/use", &item_use("70001", 9));
            assert!(needs_disk(&engine.merge(h, "70001", true, true, false, 1)));
            Box::new(|e| e.load())
        }
        "writeDiagnostic" => {
            let h = parse(engine, "friend/top", FRIEND_TOP);
            assert_eq!(json(engine.diagnose(h, KR, 1)).at("diagnostic"), "ready");
            Box::new(move |e| e.write_diagnostic(h))
        }
        "prefetch" => Box::new(|e| e.prefetch("70001")),
        "saveState" => {
            fresh();
            Box::new(|e| e.save_state("70001"))
        }
        "retain" => {
            fresh();
            Box::new(|e| e.retain(&[]))
        }
        "dropAccount" => {
            fresh();
            Box::new(|e| e.drop_account("70001"))
        }
        "clearAccounts" => Box::new(|e| e.clear_accounts()),
        "readState" => {
            fresh();
            Box::new(|e| e.read_state("70001", None, false))
        }
        other => panic!("{other}"),
    }
}

const KINDS: [&str; 37] = [
    "open",
    "parse",
    "release",
    "diagnose",
    "roster",
    "writeRoster",
    "merge",
    "run",
    "outside",
    "effect",
    "stoppedAt",
    "outsideLoad",
    "restore",
    "outsideSetRunning",
    "outsideScriptStart",
    "outsideScriptEnd",
    "outsideServiceStop",
    "outsideDelete",
    "outsideClear",
    "outsideDeleteEntry",
    "outsidePublish",
    "runSetRunning",
    "runStart",
    "runStopCollection",
    "runFinish",
    "runDiscard",
    "adoptFolder",
    "prefetch",
    "saveState",
    "retain",
    "dropAccount",
    "clearAccounts",
    "readState",
    "load",
    "loadFolder",
    "writeDiagnostic",
    "status",
];

#[test]
fn decision_10_a_panic_in_the_middle_of_any_call_makes_the_engine_unavailable() {
    let hook: Arc<dyn Fn(&std::panic::PanicHookInfo<'_>) + Send + Sync> =
        Arc::from(std::panic::take_hook());
    let previous = hook.clone();
    std::panic::set_hook(Box::new(move |info| {
        if info.payload().downcast_ref::<&str>().is_none() {
            previous(info);
        }
    }));
    for kind in KINDS.iter().filter(|k| **k != "status") {
        let (engine, root) = open_engine("panic", Limits::default());
        let call = setup_for(kind, &engine, &root);
        engine.panic_in(Some(kind));
        let outcome = catch_unwind(AssertUnwindSafe(|| call(&engine)));
        assert!(outcome.is_err(), "{kind} did not reach its hook");
        assert_eq!(engine.unavailable(), Some(*kind), "{kind}");
        assert_eq!(json(engine.status()).at("unavailable"), *kind);
        engine.panic_in(None);
        assert_eq!(
            engine.parse("item/use", &item_use("70001", 1), None),
            Err(EngineError::Unavailable),
            "{kind}"
        );
        assert_eq!(
            engine.read_state("70001", None, true),
            Err(EngineError::Unavailable),
            "{kind}"
        );
        assert_eq!(
            engine.outside_publish(),
            Err(EngineError::Unavailable),
            "{kind}"
        );
        assert_eq!(
            engine.save_state("70001"),
            Err(EngineError::Unavailable),
            "{kind}"
        );
        assert_eq!(engine.release(1), Err(EngineError::Unavailable), "{kind}");
        let _ = std::fs::remove_dir_all(root);
    }
    let _ = std::panic::take_hook();
    std::panic::set_hook(Box::new(move |info| hook(info)));
}

#[test]
fn c2_9_a_malformed_merge_is_a_reply_and_the_earlier_roster_write_stays() {
    let (engine, root) = open_engine("malformed", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    let good = engine.resident("70001").unwrap().state;
    let mut tables = good.tables().to_vec();
    for (name, text) in &mut tables {
        if name.as_slice() == b"userItem" {
            *text = Arc::new(b"[{\"itemId\":".to_vec());
        }
    }
    let broken = good.with_tables(tables, good.last_update_time());
    engine.keep("70001", Arc::new(broken)).unwrap();
    let before = generation(&engine, "70001");
    let body = item_use("70001", 2);
    let body = body.as_slice();
    let handle = parse(&engine, "item/use", body);
    let merged = json(engine.merge(handle, "70001", true, true, true, 1_800_000_060));
    assert_eq!(merged.at("result"), "malformed");
    assert_eq!(generation(&engine, "70001"), before);
    assert_eq!(
        engine.run(handle, Some(KR), 1),
        Err(EngineError::BadArgument)
    );
    assert_eq!(engine.unavailable(), None);
    json(engine.release(handle));
    let roster = parse(&engine, "friend/top", FRIEND_TOP);
    assert_eq!(
        json(engine.roster(roster, "70001", false, false, 1)).at("roster"),
        "changed"
    );
    json(engine.write_roster(roster));
    let bad = parse(&engine, "item/use", body);
    assert_eq!(
        json(engine.merge(bad, "70001", true, true, true, 1)).at("result"),
        "malformed"
    );
    assert!(
        root.join("accounts")
            .join("70001")
            .join(ROSTER_FILE)
            .is_file()
    );
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn c2_9_a_failed_roster_write_is_an_io_code_and_merges_nothing() {
    let (engine, root) = open_engine("roster-write", Limits::default());
    std::fs::create_dir_all(root.join("accounts")).unwrap();
    std::fs::write(root.join("accounts").join("70001"), b"not a folder").unwrap();
    let handle = parse(&engine, "friend/top", FRIEND_TOP);
    assert_eq!(
        json(engine.roster(handle, "70001", false, false, 1)).at("roster"),
        "changed"
    );
    assert_eq!(engine.write_roster(handle), Err(EngineError::Io));
    assert_eq!(engine.write_roster(handle), Err(EngineError::BadArgument));
    assert!(engine.resident("70001").is_none());
    assert_eq!(engine.unavailable(), None);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn c2_9_a_broken_state_file_is_missing_with_a_warning_and_stays() {
    let (engine, root) = open_engine("broken-state", Limits::default());
    let folder = root.join("accounts").join("70001");
    std::fs::create_dir_all(&folder).unwrap();
    std::fs::write(folder.join(STATE_FILE), b"{broken").unwrap();
    let handle = parse(&engine, "item/use", &item_use("70001", 9));
    let merged = json(with_disk(&engine, |e| {
        e.merge(handle, "70001", true, true, true, 1_800_000_060)
    }));
    assert_eq!(merged.at("result"), "noState");
    assert_eq!(merged.at("previousUnreadable"), true);
    assert_eq!(std::fs::read(folder.join(STATE_FILE)).unwrap(), b"{broken");
    let prefetched = json(engine.prefetch("70001"));
    assert_eq!(
        (
            prefetched.at("loaded").clone(),
            prefetched.at("unreadable").clone()
        ),
        (Value::Bool(false), Value::Bool(true))
    );
    assert_eq!(
        json(engine.read_state("70001", None, true)).at("state"),
        "unreadable"
    );
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn c2_9_a_write_failure_in_the_middle_keeps_the_old_file_and_the_state() {
    let (engine, root) = open_engine("write-fails", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    json(engine.save_state("70001"));
    let folder = root.join("accounts").join("70001");
    let saved = std::fs::read(folder.join(STATE_FILE)).unwrap();
    apply(
        &engine,
        "item/use",
        &item_use("70001", 9),
        "70001",
        1_800_000_060,
    );
    std::fs::create_dir_all(folder.join(format!("{STATE_FILE}.tmp"))).unwrap();
    assert_eq!(engine.save_state("70001"), Err(EngineError::Io));
    assert_eq!(std::fs::read(folder.join(STATE_FILE)).unwrap(), saved);
    assert!(engine.resident("70001").is_some());
    std::fs::remove_dir_all(folder.join(format!("{STATE_FILE}.tmp"))).unwrap();
    assert_eq!(json(engine.save_state("70001")).at("saved"), "written");
    assert_eq!(
        std::fs::read(folder.join(STATE_FILE)).unwrap(),
        engine.resident("70001").unwrap().state.to_bytes().unwrap()
    );
    assert_eq!(engine.unavailable(), None);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn daily_input_excludes_unused_servants_and_limits_the_combined_table_bytes() {
    let (engine, root) = open_engine("daily-limit", Limits::default());
    let id = "70001";
    for extra in [0, 1] {
        let mut items = vec![b' '; 8 * 1024 * 1024 - 4 + extra];
        items.extend_from_slice(b"[]");
        let state = AccountState::new(
            vec![
                (Arc::new(b"userGame".to_vec()), Arc::new(b"[]".to_vec())),
                (Arc::new(b"userItem".to_vec()), Arc::new(items)),
                (Arc::new(b"userSvt".to_vec()), Arc::new(b"[]".to_vec())),
            ],
            Arc::default(),
            None,
            1,
            2,
        );
        let generation = engine.keep(id, Arc::new(state)).unwrap();
        let answer = json(engine.read_summary(id, generation));
        if extra == 0 {
            assert_eq!(answer.at("state"), "resident");
            assert_eq!(answer.at("tables").as_array().unwrap().len(), 2);
        } else {
            assert_eq!(answer.at("state"), "none");
        }
    }
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn mission_progress_projects_only_the_reply_and_preserves_raw_retries() {
    let (engine, root) = open_engine("mission-progress", Limits::default());
    let id = "70001";
    let missions = br#"[{"missionId":8,"missionProgressType":4}]"#;
    let details = br#"[{"conditionDetailId":11,"progressNum":"20"}]"#;
    let quests = br#"[{"questId":21,"clearNum":2,"questPhase":8}]"#;
    let extra = br#"[{"itemId":4,"num":1}]"#;
    let tables = [
        ("userEventMission", missions.as_slice()),
        ("userEventMissionConditionDetail", details.as_slice()),
        ("userQuest", quests.as_slice()),
        ("userItem", extra.as_slice()),
    ]
    .into_iter()
    .map(|(key, data)| (Arc::new(key.as_bytes().to_vec()), Arc::new(data.to_vec())))
    .collect();
    let state = AccountState::new(tables, Arc::new(b"[{}]".to_vec()), None, 30, 47);
    let generation = engine.keep(id, Arc::new(state)).unwrap();
    let query = EventQuery::MissionProgress;
    assert_eq!(
        json(engine.read_event_state(id, Some(generation), false, query)).at("state"),
        "same"
    );
    for disk in [false, true] {
        if disk {
            evict(&engine, id);
            assert_eq!(
                json(engine.read_event_state(id, None, false, query)).at("state"),
                "none"
            );
        }
        let raw = || {
            engine
                .read_event_state(id, None, disk, EventQuery::Missions)
                .unwrap()
        };
        let before = raw();
        let bytes = engine.read_event_state(id, None, disk, query).unwrap();
        let mut parts = bytes.splitn(2, |b| *b == b'\n');
        let h: Value = serde_json::from_slice(parts.next().unwrap()).unwrap();
        assert_eq!(h.at("state"), if disk { "disk" } else { "resident" });
        assert_eq!(h.at("loginResponse"), 0);
        assert_eq!(h.at("snapshotTime"), 30);
        assert_eq!(h.at("lastUpdateTime"), 47);
        assert_eq!(
            h.at("tables"),
            &serde_json::json!([
                ["i64le1.userEventMission", 20],
                ["userEventMissionConditionDetail", details.len()],
                ["i64le1.userQuest", 28]
            ])
        );
        let mut body = 1u32.to_le_bytes().to_vec();
        body.extend(8i64.to_le_bytes());
        body.extend(4i64.to_le_bytes());
        body.extend(details);
        body.extend(1u32.to_le_bytes());
        for n in [21i64, 2, 8] {
            body.extend(n.to_le_bytes());
        }
        assert_eq!(parts.next().unwrap(), body);
        assert_eq!(before, raw());
    }
    assert!(engine.resident(id).is_none());
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn event_reads_limit_resident_and_disk_replies_to_the_requested_tables() {
    let (engine, root) = open_engine("event-reads", Limits::default());
    let id = "70001";
    let keys = [
        "userQuest",
        "userEventMission",
        "userSvt",
        "userEventMissionConditionDetail",
        "userEventPoint",
        "userSvtCoin",
        "userItem",
        "userSvtCollection",
        "userEvent",
        "userBoxGacha",
        "userEventRaid",
        "userEquip",
        "userCommandCodeCollection",
        "userPresentBox",
        "userClassBoardSquare",
        "userGacha",
        "userGachaDrawLog",
        "userEventOther",
    ];
    let tables = keys
        .iter()
        .enumerate()
        .map(|(i, name)| {
            (
                Arc::new(name.as_bytes().to_vec()),
                Arc::new(format!(r#"[{{"i":{i}}}]"#).into_bytes()),
            )
        })
        .collect();
    let state = AccountState::new(
        tables,
        Arc::new(b"[{}]".to_vec()),
        Some(Arc::new(b"123".to_vec())),
        30,
        47,
    );
    let generation = engine.keep(id, Arc::new(state)).unwrap();
    let before = engine.read_state(id, None, false).unwrap();
    for disk in [false, true] {
        if disk {
            evict(&engine, id);
        }
        for (query, expected) in [
            (EventQuery::Info, &[0, 1, 4, 6, 8, 9, 10][..]),
            (EventQuery::Running, &[1, 4, 6, 8, 9, 10]),
            (EventQuery::RunningMissions, &[0, 1, 3, 4, 6, 8, 9, 10]),
            (EventQuery::Missions, &[0, 1, 3]),
            (EventQuery::Names, &[2, 5, 6, 7, 11, 12, 13, 14, 15, 16]),
            (EventQuery::NamesKr, &[2, 5, 6, 7, 11, 12, 13, 14, 15, 16]),
            (EventQuery::NamesJp, &[5, 6, 7, 11, 12, 13, 14, 15, 16]),
        ] {
            let bytes = engine.read_event_state(id, None, disk, query).unwrap();
            let mut parts = bytes.splitn(2, |b| *b == b'\n');
            let h: Value = serde_json::from_slice(parts.next().unwrap()).unwrap();
            assert_eq!(h.at("state"), if disk { "disk" } else { "resident" });
            assert_eq!(
                h.get("generation").unwrap().as_u64(),
                (!disk).then_some(generation)
            );
            assert_eq!(h.at("snapshotTime"), 30);
            assert_eq!(h.at("lastUpdateTime"), 47);
            assert_eq!(h.at("loginResponse"), 0);
            assert_eq!(h.get("serverTime"), Some(&Value::Null));
            let mut body = Vec::new();
            let names: Vec<_> = expected
                .iter()
                .map(|&i| {
                    let value = format!(r#"[{{"i":{i}}}]"#);
                    body.extend_from_slice(value.as_bytes());
                    serde_json::json!([keys.get(i).unwrap(), value.len()])
                })
                .collect();
            assert_eq!(h.at("tables"), &Value::Array(names));
            assert_eq!(parts.next().unwrap(), body);
        }
        if !disk {
            assert_eq!(engine.read_state(id, None, false).unwrap(), before);
        }
    }
    assert!(engine.resident(id).is_none());
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn combined_progress_reads_one_file_and_never_pins_a_disk_result() {
    let (engine, root) = open_engine("event-progress-disk", Limits::default());
    let id = "70001";
    let read = |known, disk| engine.read_event_state(id, known, disk, EventQuery::RunningMissions);
    apply(
        &engine,
        "login/top",
        &login(id, r#","userEvent":[{"eventId":7}],"userEventMission":[]"#),
        id,
        42,
    );
    let generation = engine.resident(id).unwrap().generation;
    let (same, work) = counted(|| read(Some(generation), false));
    assert_eq!(same.at("state"), "same");
    assert_eq!(work, 0);
    evict(&engine, id);
    let (none, work) = counted(|| read(Some(generation), false));
    assert_eq!(none.at("state"), "none");
    assert_eq!(work, 0);
    let (from_file, work) = counted(|| read(Some(generation), true));
    assert_eq!(work, 1);
    assert_eq!(from_file.at("state"), "disk");
    let mut keys: Vec<_> = from_file
        .at("tables")
        .as_array()
        .unwrap()
        .iter()
        .map(|row| row[0].as_str().unwrap())
        .collect();
    keys.sort_unstable();
    assert_eq!(keys, ["userEvent", "userEventMission", "userItem"]);
    assert!(engine.resident(id).is_none());
    let file = root.join("accounts").join(id).join(STATE_FILE);
    let original = std::fs::read(&file).unwrap();
    std::fs::write(&file, b"{broken").unwrap();
    assert_eq!(json(read(None, true)).at("state"), "unreadable");
    std::fs::write(&file, original).unwrap();
    apply(&engine, "item/use", &item_use(id, 9), id, 51);
    let (updated, work) = counted(|| read(Some(generation), true));
    assert_eq!(updated.at("state"), "resident");
    assert_ne!(updated.at("generation").as_u64().unwrap(), generation);
    assert_eq!(work, 0);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn event_reads_check_the_generation_and_do_not_load_files_early() {
    let (engine, root) = open_engine("event-generation", Limits::default());
    let id = "70001";
    let read = |known, disk| engine.read_event_state(id, known, disk, EventQuery::Missions);
    apply(&engine, "login/top", &login(id, ""), id, 42);
    let generation = engine.resident(id).unwrap().generation;
    let (same, work) = counted(|| read(Some(generation), false));
    assert_eq!(same.at("state"), "same");
    assert_eq!(same.at("generation"), generation);
    assert_eq!(work, 0);
    apply(&engine, "item/use", &item_use(id, 9), id, 51);
    let changed = json(read(Some(generation), false));
    assert_eq!(changed.at("state"), "resident");
    assert_ne!(changed.at("generation").as_u64().unwrap(), generation);
    assert_eq!(changed.at("tables"), &serde_json::json!([]));
    evict(&engine, id);
    let (none, work) = counted(|| read(Some(generation), false));
    assert_eq!(none.at("state"), "none");
    assert_eq!(work, 0);
    let (disk, work) = counted(|| read(Some(generation), true));
    assert_eq!(disk.at("state"), "disk");
    assert_eq!(work, 1);
    let file = root.join("accounts").join(id).join(STATE_FILE);
    std::fs::write(&file, b"{broken").unwrap();
    assert_eq!(json(read(None, true)).at("state"), "unreadable");
    assert_eq!(std::fs::read(file).unwrap(), b"{broken");
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn daily_state_carries_the_three_additional_archive_inputs_but_not_quests() {
    let (engine, root) = open_engine("daily-archive-input", Limits::default());
    let id = "70001";
    let extra = r#","userLogin":[{"totalLoginCount":55}],"userSvtCoin":[{"svtId":100100,"num":7}],"userQuest":[{"questId":71}]"#;
    apply(&engine, "login/top", &login(id, extra), id, 42);
    let generation = json(engine.save_state(id))
        .at("generation")
        .as_u64()
        .unwrap();
    let projected = json(engine.read_summary(id, generation));
    let names: Vec<_> = projected
        .at("tables")
        .as_array()
        .unwrap()
        .iter()
        .map(|entry| entry.nth(0).as_str().unwrap())
        .collect();
    for name in ["userLogin", "tblUserGame", "userSvtCoin"] {
        assert!(names.contains(&name), "missing {name}");
    }
    assert!(!names.contains(&"userQuest"));
    assert_eq!(projected.at("loginResponse"), 0);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn daily_input_matches_only_the_saved_generation() {
    let (engine, root) = open_engine("daily-generation", Limits::default());
    let id = "70001";
    apply(
        &engine,
        "login/top",
        &login(id, r#","userQuest":[{"questId":71}]"#),
        id,
        42,
    );
    let generation = json(engine.save_state(id))
        .at("generation")
        .as_u64()
        .unwrap();
    let projected = json(engine.read_summary(id, generation));
    assert_eq!(projected.at("generation"), generation);
    assert_eq!(projected.at("loginResponse"), 0);
    let names: Vec<_> = projected
        .at("tables")
        .as_array()
        .unwrap()
        .iter()
        .map(|entry| entry.nth(0).as_str().unwrap())
        .collect();
    assert_eq!(names.len(), 5);
    for name in [
        "userGame",
        "userItem",
        "userSvt",
        "userSvtCollection",
        "tblUserGame",
    ] {
        assert!(names.contains(&name));
    }
    apply(&engine, "item/use", &item_use(id, 9), id, 42);
    assert_eq!(
        json(engine.read_summary(id, generation)).at("state"),
        "none"
    );
    let next = json(engine.save_state(id))
        .at("generation")
        .as_u64()
        .unwrap();
    assert_ne!(generation, next);
    assert_eq!(json(engine.read_summary(id, next)).at("state"), "resident");
    json(engine.drop_account(id));
    assert_eq!(json(engine.read_summary(id, next)).at("state"), "none");
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_saved_state_not_held_is_not_held_and_retain_keeps_only_the_named() {
    let (engine, root) = open_engine("retain", Limits::default());
    assert_eq!(json(engine.save_state("70001")).at("saved"), "notHeld");
    apply(&engine, "login/top", &login("70001", ""), "70001", 1);
    apply(&engine, "login/top", &login("70002", ""), "70002", 2);
    json(engine.retain(&["70002".to_owned()]));
    assert!(engine.resident("70001").is_none());
    assert!(engine.resident("70002").is_some());
    json(engine.drop_account("70002"));
    assert!(engine.resident("70002").is_none());
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn an_entry_id_with_a_lone_surrogate_goes_out_as_a_unit_escape() {
    let period = OutsidePeriod {
        account_id: Wtf8::from("7\u{1F600}"),
        started_at: 1,
        ended_at: 1,
        sources: Vec::new(),
        total: Default::default(),
        fruit_used: Vec::new(),
        logins: Vec::new(),
    };
    let mut outcome = Outcome::default();
    outcome.effects.push(Effect::Publish(vec![OpenEntry {
        id: Wtf8::from_utf16(&[0x61, 0xD800, 0x62, 0xDE00]),
        account_id: Wtf8::from("7\u{1F600}"),
        started_at: 1000,
        ended_at: 2000,
        period: Arc::new(period),
    }]));
    let reply = reply::outcome(&outcome).unwrap();
    assert_eq!(
        String::from_utf8(reply).unwrap(),
        "{\"schema\":1,\"failure\":null,\"periodIdUsed\":false,\"effects\":[{\"publish\":[{\"id\":\"a\\ud800b\\ude00\",\"accountId\":\"7\u{1F600}\",\"startedAt\":1000,\"endedAt\":2000,\"period\":{\"accountId\":\"7\u{1F600}\",\"startedAt\":1}}]}]}"
    );
}

#[test]
fn the_rust_locks_are_never_nested_held_across_a_call_or_held_during_file_work() {
    let (engine, root) = open_engine(
        "threads",
        Limits {
            handles: 8,
            ..Limits::default()
        },
    );
    let engine = Arc::new(engine);
    let capture = Arc::new(Mutex::new(()));
    let stop = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let waited = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let mut parsers = Vec::new();
    for t in 0..4 {
        let engine = engine.clone();
        let stop = stop.clone();
        let waited = waited.clone();
        parsers.push(std::thread::spawn(move || {
            let mut parsed = 0usize;
            while !stop.load(Ordering::SeqCst) || parsed < 20 {
                let body = item_use("70001", (t * 1000 + parsed) as i64);
                match engine.parse("item/use", &body, None) {
                    Ok(bytes) => {
                        let value: Value = serde_json::from_slice(&bytes).unwrap();
                        let handle = value.at("handle").as_u64().unwrap();
                        assert!(json(engine.status()).at("handles").as_u64().unwrap() <= 8);
                        engine.release(handle).unwrap();
                        parsed += 1;
                    }
                    Err(EngineError::Waiting) => {
                        waited.fetch_add(1, Ordering::SeqCst);
                    }
                    Err(other) => panic!("{other:?}"),
                }
                assert_eq!(order::depth(), 0);
            }
            parsed
        }));
    }
    let reader = {
        let engine = engine.clone();
        let stop = stop.clone();
        std::thread::spawn(move || {
            let mut reads = 0usize;
            while !stop.load(Ordering::SeqCst) || reads < 20 {
                let reply = engine.read_state("70001", None, true).unwrap();
                assert!(!reply.is_empty());
                assert_eq!(order::depth(), 0);
                reads += 1;
            }
            reads
        })
    };
    let mut applied = 0;
    for i in 0..60 {
        let _capture = capture.lock().unwrap();
        let path = if i == 0 { "login/top" } else { "item/use" };
        let body = if i == 0 {
            login("70001", "")
        } else {
            item_use("70001", i)
        };
        let handle = loop {
            match engine.parse(path, &body, None) {
                Ok(bytes) => {
                    let value: Value = serde_json::from_slice(&bytes).unwrap();
                    break value.at("handle").as_u64().unwrap();
                }
                Err(EngineError::Waiting) => std::thread::yield_now(),
                Err(other) => panic!("{other:?}"),
            }
        };
        assert_eq!(order::depth(), 0);
        json(engine.diagnose(handle, KR, i));
        let merged = json(engine.merge(handle, "70001", i > 0, true, true, 1_800_000_000 + i));
        assert_eq!(order::depth(), 0);
        if merged.at("result") == "changed" {
            applied += 1;
        }
        json(engine.run(handle, Some(KR), i));
        json(engine.outside(
            handle,
            Some(KR),
            &servers(&[("70001", KR)]),
            1_800_000_000 + i,
            "p",
        ));
        json(engine.save_state("70001"));
        json(engine.release(handle));
        assert_eq!(order::depth(), 0);
    }
    stop.store(true, Ordering::SeqCst);
    let parsed: usize = parsers.into_iter().map(|p| p.join().unwrap()).sum();
    let reads = reader.join().unwrap();
    assert!(parsed >= 80 && reads >= 20 && applied == 60);
    let status = json(engine.status());
    assert_eq!(status.at("handles"), 0);
    assert_eq!(status.at("waitingBytes"), 0);
    assert_eq!(order::NESTED.load(Ordering::SeqCst), 0);
    assert_eq!(order::FILE_WORK_HOLDING.load(Ordering::SeqCst), 0);
    assert!(order::TAKEN.load(Ordering::SeqCst) > 0);
    let _ = waited.load(Ordering::SeqCst);
    let _ = std::fs::remove_dir_all(root);
}

const FOLLOWER_LIST_WITH_ITEM: &[u8] = br#"{"response":[{"nid":"follower","resCode":"00"}],"cache":{"updated":{"userItem":[{"userId":"70001","itemId":100,"num":3}],"userFollower":[{"userId":"70001","followerInfo":[{"type":1,"userId":"90001","userName":"Friend 90001","userLv":151,"userSvtLeaderHash":[{"supportDeckId":1,"classId":1,"svtId":100600,"lv":90,"grandSvt":0}]}]}]}}}"#;

fn place_roster(root: &Path, bytes: &[u8]) {
    let folder = root.join("accounts").join("70001");
    std::fs::create_dir_all(&folder).unwrap();
    std::fs::write(folder.join(ROSTER_FILE), bytes).unwrap();
}

fn step_roster_bytes(engine: &Engine) -> usize {
    session(engine, |_, s| {
        s.step
            .as_ref()
            .and_then(|st| st.roster.as_ref())
            .map_or(0, |(_, r)| r.held_bytes())
    })
}

#[test]
fn decision_1_a_roster_not_written_yet_counts_in_the_merge() {
    let roster = written_roster(40);
    let scenario = |engine: &Engine, root: &Path| -> Value {
        apply(
            engine,
            "login/top",
            &login("70001", ""),
            "70001",
            1_800_000_010,
        );
        place_roster(root, &roster);
        let list = parse(engine, "follower/list", FOLLOWER_LIST_WITH_ITEM);
        assert_eq!(
            json(with_disk(engine, |e| {
                e.roster(list, "70001", true, true, 1_800_000_030)
            }))
            .at("roster"),
            "changed"
        );
        json(engine.merge(list, "70001", true, true, true, 1_800_000_030))
    };
    let (measure, root) = open_engine("cap-unwritten-measure", Limits::default());
    assert_eq!(scenario(&measure, &root).at("result"), "changed");
    let held = step_roster_bytes(&measure);
    assert!(held > 0);
    let total = account_total(&measure, "70001");
    let _ = std::fs::remove_dir_all(root);
    for (cap, expected) in [(total - 1, "tooLarge"), (total, "changed")] {
        let (engine, root) = open_engine(
            "cap-unwritten",
            Limits {
                account: cap,
                ..Limits::default()
            },
        );
        assert_eq!(scenario(&engine, &root).at("result"), expected, "cap {cap}");
        let _ = std::fs::remove_dir_all(root);
    }
}

#[test]
fn decision_1_the_run_battles_and_end_state_count_in_a_roster_update_during_a_run() {
    let roster = written_roster(40);
    let scenario = |engine: &Engine, root: &Path| -> Value {
        let result = battle_scenario(engine);
        json(engine.run(result, Some(KR), 1_800_000_060));
        json(engine.release(result));
        let (item, merged) = apply(
            engine,
            "item/use",
            &item_use("70001", 8),
            "70001",
            1_800_000_100,
        );
        assert_eq!(merged.at("result"), "changed");
        json(engine.release(item));
        place_roster(root, &roster);
        let list = parse(engine, "follower/list", FOLLOWER_LIST);
        json(with_disk(engine, |e| {
            e.roster(list, "70001", true, true, 1_800_000_120)
        }))
    };
    let (measure, root) = open_engine("cap-run-roster-measure", Limits::default());
    assert_eq!(scenario(&measure, &root).at("roster"), "changed");
    let held = step_roster_bytes(&measure);
    let (battles, end) = session(&measure, |e, s| {
        let state = measure.resident("70001").unwrap().state;
        (
            e.battle_bytes(s, "70001"),
            e.end_bytes(s, "70001", Some(&state)),
        )
    });
    assert!(held > 0 && battles > 0 && end > 0, "{held} {battles} {end}");
    let _ = std::fs::remove_dir_all(root);
    let need = held + battles + end;
    for (cap, expected) in [(need - 1, "tooLarge"), (need, "changed")] {
        let (engine, root) = open_engine(
            "cap-run-roster",
            Limits {
                account: cap,
                ..Limits::default()
            },
        );
        assert_eq!(scenario(&engine, &root).at("roster"), expected, "cap {cap}");
        let _ = std::fs::remove_dir_all(root);
    }
}

#[test]
fn a_parse_reply_starts_with_its_handle_so_every_handle_can_be_released() {
    let (engine, root) = open_engine("handles", Limits::default());
    let mut recovered = Vec::new();
    for k in 0..MAX_HANDLES {
        let bytes = engine
            .parse("item/use", &item_use("70001", k as i64), None)
            .unwrap();
        let decoded = json(Ok(bytes.clone())).at("handle").as_u64().unwrap();
        let commas: Vec<usize> = bytes
            .iter()
            .enumerate()
            .filter(|(_, b)| **b == b',')
            .map(|(i, _)| i)
            .take(2)
            .collect();
        let cut = bytes.get(..=*commas.get(1).unwrap()).unwrap();
        assert_eq!(crate::reply::parse_handle(cut), Some(decoded));
        assert_eq!(crate::reply::parse_handle(&bytes), Some(decoded));
        recovered.push(decoded);
    }
    assert_eq!(
        engine.parse("item/use", &item_use("70001", 1), None),
        Err(EngineError::Waiting)
    );
    assert_eq!(crate::reply::parse_handle(&reply::done().unwrap()), None);
    for handle in recovered {
        json(engine.release(handle));
    }
    let status = json(engine.status());
    assert_eq!(status.at("handles"), 0);
    assert_eq!(status.at("waitingBytes"), 0);
    json(engine.parse("item/use", &item_use("70001", 1), None));
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_failed_merge_reply_changes_nothing_and_the_merge_can_be_retried() {
    let (engine, root) = open_engine("merge-reply", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    let before = generation(&engine, "70001");
    let state_before = engine.read_state("70001", None, false).unwrap();
    let handle = parse(&engine, "item/use", &item_use("70001", 8));
    crate::reply::refuse_next_encode();
    assert_eq!(
        engine.merge(handle, "70001", true, true, true, 1_800_000_060),
        Err(EngineError::OutOfMemory)
    );
    assert_eq!(generation(&engine, "70001"), before);
    assert_eq!(
        engine.read_state("70001", None, false).unwrap(),
        state_before
    );
    assert_eq!(
        engine.run(handle, Some(KR), 1_800_000_060),
        Err(EngineError::BadArgument)
    );
    let merged = json(engine.merge(handle, "70001", true, true, true, 1_800_000_060));
    assert_eq!(merged.at("result"), "changed");
    assert_eq!(
        merged.at("generation").as_u64(),
        generation(&engine, "70001")
    );
    assert_ne!(generation(&engine, "70001"), before);
    json(engine.run(handle, Some(KR), 1_800_000_060));
    json(engine.release(handle));
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_failed_restore_reply_changes_nothing_and_the_restore_can_be_retried() {
    let (engine, root) = open_engine("restore-reply", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    open_period(&engine, "70001", 1_800_000_060, 9, "p");
    json(engine.save_state("70001"));
    let loaded = json(engine.outside_load(&["70001".to_owned()]));
    assert_eq!(loaded.at("restores").as_array().unwrap().len(), 1);
    let before = generation(&engine, "70001");
    let state_before = engine.read_state("70001", None, false).unwrap();
    crate::reply::refuse_next_encode();
    assert_eq!(engine.restore(0, 0, true), Err(EngineError::OutOfMemory));
    assert_eq!(generation(&engine, "70001"), before);
    assert_eq!(
        engine.read_state("70001", None, false).unwrap(),
        state_before
    );
    let restored = json(engine.restore(0, 0, true));
    assert_eq!(restored.at("restore"), "restored");
    assert_eq!(
        restored.at("generation").as_u64(),
        generation(&engine, "70001")
    );
    assert_ne!(generation(&engine, "70001"), before);
    let _ = std::fs::remove_dir_all(root);
}

fn call_kind(kind: &str, e: &Engine, root: &Path) -> Reply {
    let id = "70001";
    let none = IndexView::default();
    match kind {
        "open" => e.open(root),
        "parse" => e.parse("item/use", &item_use(id, 1), None),
        "release" => e.release(1),
        "diagnose" => e.diagnose(1, KR, 1),
        "roster" => e.roster(1, id, false, false, 1),
        "writeRoster" => e.write_roster(1),
        "merge" => e.merge(1, id, true, true, true, 1),
        "run" => e.run(1, Some(KR), 1),
        "outside" => e.outside(1, Some(KR), &servers(&[(id, KR)]), 1, "p"),
        "effect" => e.effect(0),
        "stoppedAt" => e.stopped_at(0),
        "outsideLoad" => e.outside_load(&[id.to_owned()]),
        "restore" => e.restore(0, 0, true),
        "outsideSetRunning" => e.outside_set_running(false, 1),
        "outsideScriptStart" => e.outside_script_start(true, KR, &Servers::new(), 1),
        "outsideScriptEnd" => e.outside_script_end(),
        "outsideServiceStop" => e.outside_service_stop(1),
        "outsideDelete" => e.outside_delete(id),
        "outsideClear" => e.outside_clear(),
        "outsideDeleteEntry" => e.outside_delete_entry(&Wtf8::from("p")),
        "outsidePublish" => e.outside_publish(),
        "outsideAccounts" => e.outside_accounts(),
        "runSetRunning" => e.run_set_running(false, &none),
        "runStart" => e.run_start(true, KR, &view(id)),
        "runStopCollection" => e.run_stop_collection(&none),
        "runFinish" => e.run_finish(&none, Some(1)),
        "runDiscard" => e.run_discard(),
        "adoptFolder" => e.adopt_folder(id, 0),
        "prefetch" => e.prefetch(id),
        "saveState" => e.save_state(id),
        "retain" => e.retain(&[]),
        "dropAccount" => e.drop_account(id),
        "clearAccounts" => e.clear_accounts(),
        "readState" => e.read_state(id, None, true),
        "load" => e.load(),
        "loadFolder" => e.load_folder(id),
        "writeDiagnostic" => e.write_diagnostic(1),
        other => panic!("{other}"),
    }
}

#[test]
fn decision_10_after_the_mark_every_call_but_status_is_unavailable_and_changes_nothing() {
    let (engine, root) = open_engine("marked", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    open_period(&engine, "70001", 1_800_000_060, 9, "p");
    *lock(&engine.broken) = Some("merge");
    let files = |root: &Path| {
        let mut out = Vec::new();
        let mut stack = vec![root.to_path_buf()];
        while let Some(dir) = stack.pop() {
            for entry in std::fs::read_dir(&dir).unwrap() {
                let path = entry.unwrap().path();
                if path.is_dir() {
                    stack.push(path);
                } else {
                    out.push((path.clone(), std::fs::read(&path).unwrap()));
                }
            }
        }
        out.sort();
        out
    };
    let before = files(&root);
    let status = json(engine.status());
    for kind in KINDS
        .iter()
        .filter(|k| **k != "status")
        .chain(["outsideAccounts"].iter())
    {
        assert_eq!(
            call_kind(kind, &engine, &root),
            Err(EngineError::Unavailable),
            "{kind}"
        );
    }
    assert_eq!(files(&root), before);
    assert_eq!(json(engine.status()), status);
    assert_eq!(status.at("unavailable"), "merge");
    assert_eq!(*status.at("resident"), serde_json::json!([]));
    assert_eq!(status.at("handles"), 0);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_stopped_engine_drops_what_it_holds_on_the_first_call_that_sees_the_mark() {
    let (engine, root) = open_engine("stop-drops", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    json(engine.save_state("70001"));
    json(engine.load_folder("70001"));
    parse(&engine, "item/use", &item_use("70001", 9));
    let held = json(engine.status());
    assert_eq!(held.at("handles"), 2);
    assert!(held.at("waitingBytes").as_u64().unwrap_or(0) > 0);
    assert!(lock(&engine.folder).is_some());
    let hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(|_| {}));
    engine.panic_in(Some("retain"));
    assert!(catch_unwind(AssertUnwindSafe(|| engine.retain(&[]))).is_err());
    std::panic::set_hook(hook);
    engine.panic_in(None);
    assert_eq!(engine.release(1), Err(EngineError::Unavailable));
    assert!(lock(&engine.slot).is_none());
    assert!(lock(&engine.folder).is_none());
    {
        let table = lock(&engine.table);
        assert!(table.handles.is_empty());
        assert_eq!(table.waiting, 0);
        assert!(table.states.is_empty());
    }
    let status = json(engine.status());
    assert_eq!(status.at("unavailable"), "retain");
    assert_eq!(status.at("handles"), 0);
    assert_eq!(status.at("waitingBytes"), 0);
    assert_eq!(*status.at("resident"), serde_json::json!([]));
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_stopped_engine_status_drops_what_it_holds_too() {
    let (engine, root) = open_engine("stop-status", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    *lock(&engine.broken) = Some("merge");
    let status = json(engine.status());
    assert_eq!(status.at("handles"), 0);
    assert_eq!(*status.at("resident"), serde_json::json!([]));
    assert!(lock(&engine.slot).is_none());
    let _ = std::fs::remove_dir_all(root);
}

fn servers_of_open_periods(engine: &Engine, labels: &[(&str, &str)]) -> Servers {
    let open = json(engine.outside_accounts());
    open.at("accounts")
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|a| {
            let id = a.as_str().unwrap();
            labels
                .iter()
                .find(|(l, _)| *l == id)
                .map(|(l, s)| ((*l).to_owned(), (*s).to_owned()))
        })
        .collect()
}

#[test]
fn a_script_start_takes_servers_from_the_open_periods_read_right_before_it() {
    let jp = "JP";
    let labels = [("80001", jp)];
    let opened = |label: &str| -> (Engine, PathBuf, Value) {
        let (engine, root) = open_engine(label, Limits::default());
        let (login_handle, _) = apply(
            &engine,
            "login/top",
            &login("80001", ""),
            "80001",
            1_800_000_010,
        );
        json(engine.release(login_handle));
        let (handle, merged) = apply(
            &engine,
            "item/use",
            &item_use("80001", 9),
            "80001",
            1_800_000_060,
        );
        assert_eq!(merged.at("result"), "changed");
        assert_eq!(merged.at("periodAccounts"), &serde_json::json!([]));
        let out = json(engine.outside(handle, Some(jp), &servers(&labels), 1_800_000_060, "p"));
        for (k, effect) in out.at("effects").as_array().unwrap().iter().enumerate() {
            if effect.get("write").is_some() {
                json(engine.effect(k));
            }
        }
        json(engine.release(handle));
        (engine, root, merged)
    };
    let hand_overs = |reply: &Value| {
        reply
            .at("effects")
            .as_array()
            .unwrap()
            .iter()
            .filter(|e| e.get("handOver").is_some())
            .count()
    };
    let (engine, root, _) = opened("script-servers");
    let map = servers_of_open_periods(&engine, &labels);
    assert_eq!(map, servers(&labels));
    let started = json(engine.outside_script_start(true, KR, &map, 1_800_000_100));
    assert_eq!(hand_overs(&started), 0);
    assert_eq!(
        json(engine.outside_accounts()).at("accounts"),
        &serde_json::json!(["80001"])
    );
    assert!(
        root.join("accounts")
            .join("80001")
            .join(crate::period_file::PERIOD_FILE)
            .is_file()
    );
    let _ = std::fs::remove_dir_all(root);
    let (stale, root, merged) = opened("script-servers-stale");
    let from_merge: Servers = merged
        .at("periodAccounts")
        .as_array()
        .unwrap()
        .iter()
        .filter_map(|a| {
            labels
                .iter()
                .find(|(l, _)| Some(*l) == a.as_str())
                .map(|(l, s)| ((*l).to_owned(), (*s).to_owned()))
        })
        .collect();
    let closed = json(stale.outside_script_start(true, KR, &from_merge, 1_800_000_100));
    assert_eq!(hand_overs(&closed), 1);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn the_reply_string_fixture_is_what_the_reply_encoder_writes() {
    let cases: Vec<Vec<u16>> = vec![
        r#"a"b\c"#.encode_utf16().collect(),
        vec![0x01, 0x08, 0x09, 0x0A, 0x0C, 0x0D, 0x1F],
        "x\u{FFFD}y".encode_utf16().collect(),
        vec![0x61, 0xD800],
        vec![0xDC00, 0x62],
        vec![0xD83D, 0xDE00],
        vec![0xD800, 0xD83D, 0xDE00],
    ];
    let period = Arc::new(OutsidePeriod {
        account_id: Wtf8::from("70001"),
        started_at: 1,
        ended_at: 1,
        sources: Vec::new(),
        total: Default::default(),
        fruit_used: Vec::new(),
        logins: Vec::new(),
    });
    let entries: Vec<OpenEntry> = cases
        .iter()
        .map(|units| OpenEntry {
            id: Wtf8::from_utf16(units),
            account_id: Wtf8::from("70001"),
            started_at: 1000,
            ended_at: 2000,
            period: period.clone(),
        })
        .collect();
    let mut outcome = Outcome::default();
    outcome.effects.push(Effect::Publish(entries));
    let reply = reply::outcome(&outcome).unwrap();
    let units: Vec<Vec<u16>> = cases
        .iter()
        .map(|u| Wtf8::from_utf16(u).utf16().collect())
        .collect();
    assert_eq!(units, cases);
    let units_json = serde_json::to_vec(&units).unwrap();
    let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests")
        .join("c2")
        .join("engine");
    if std::env::var_os("FGA_C2_ENGINE_WRITE").is_some() {
        std::fs::write(dir.join("reply-strings.json"), &reply).unwrap();
        std::fs::write(dir.join("reply-strings-units.json"), &units_json).unwrap();
    }
    assert_eq!(
        std::fs::read(dir.join("reply-strings.json")).unwrap(),
        reply
    );
    assert_eq!(
        std::fs::read(dir.join("reply-strings-units.json")).unwrap(),
        units_json
    );
}

fn counted(call: impl FnOnce() -> Reply) -> (Value, usize) {
    let before = order::file_work_on_this_thread();
    let value = json(call());
    (value, order::file_work_on_this_thread() - before)
}

fn evict(engine: &Engine, id: &str) {
    json(engine.save_state(id));
    json(engine.retain(&[]));
}

fn asks_then_runs_without_files(
    engine: &Engine,
    label: &str,
    file: &str,
    call: &dyn Fn() -> Reply,
) -> Value {
    let (asked, work) = counted(call);
    assert_eq!(asked.at("needsDisk"), file, "{label}");
    assert_eq!(work, 0, "{label} asked");
    let (_, work) = counted(|| engine.load());
    assert_eq!(work, 1, "{label} load");
    let (done, work) = counted(call);
    assert_eq!(done.at("needsDisk"), &NULL, "{label}");
    assert_eq!(work, 0, "{label} after the load");
    done
}

#[test]
fn only_the_disk_calls_touch_files_and_the_others_ask_for_them() {
    let (engine, root) = open_engine("disk-split", Limits::default());
    let id = "70001";
    apply(&engine, "login/top", &login(id, ""), id, 1_800_000_010);
    let (_, work) = counted(|| engine.save_state(id));
    assert_eq!(work, 1);
    json(engine.retain(&[]));
    let item = parse(&engine, "item/use", &item_use(id, 9));
    let merged = asks_then_runs_without_files(&engine, "merge", "state", &|| {
        engine.merge(item, id, true, true, false, 1_800_000_060)
    });
    assert_eq!(merged.at("result"), "changed");
    json(engine.release(item));
    evict(&engine, id);
    asks_then_runs_without_files(&engine, "runStart", "state", &|| {
        engine.run_start(true, KR, &view(id))
    });
    evict(&engine, id);
    asks_then_runs_without_files(&engine, "runSetRunning", "state", &|| {
        engine.run_set_running(false, &view(id))
    });
    evict(&engine, id);
    asks_then_runs_without_files(&engine, "runStopCollection", "state", &|| {
        engine.run_stop_collection(&view(id))
    });
    evict(&engine, id);
    let finished = asks_then_runs_without_files(&engine, "runFinish", "state", &|| {
        engine.run_finish(&view(id), Some(1))
    });
    assert_eq!(finished.at("unreadable"), 0);
    place_roster(&root, &written_roster(2));
    let list = parse(&engine, "follower/list", FOLLOWER_LIST);
    let roster = asks_then_runs_without_files(&engine, "roster", "roster", &|| {
        engine.roster(list, id, true, true, 1_800_000_100)
    });
    assert!(roster.get("roster").is_some());
    json(engine.release(list));
    let top = parse(&engine, "friend/top", FRIEND_TOP);
    let (ready, work) = counted(|| engine.diagnose(top, KR, 1));
    assert_eq!((ready.at("diagnostic"), work), (&Value::from("ready"), 0));
    let (written, work) = counted(|| engine.write_diagnostic(top));
    assert_eq!(
        (written.at("diagnostic"), work),
        (&Value::from("written"), 1)
    );
    assert_eq!(engine.write_diagnostic(top), Err(EngineError::BadArgument));
    json(engine.release(top));
    evict(&engine, id);
    let (none, work) = counted(|| engine.read_state(id, None, false));
    assert_eq!((none.at("state"), work), (&Value::from("none"), 0));
    let (disk, work) = counted(|| engine.read_state(id, None, true));
    assert_eq!((disk.at("state"), work), (&Value::from("disk"), 1));
    let (_, work) = counted(|| engine.load_folder(id));
    assert_eq!(work, 1);
    let (folder, work) = counted(|| engine.adopt_folder(id, 0));
    assert_eq!((folder.at("folder"), work), (&Value::from("listed"), 0));
    assert_eq!(engine.adopt_folder(id, 0), Err(EngineError::BadArgument));
    json(engine.load_folder(id));
    assert_eq!(
        engine.adopt_folder("70002", 0),
        Err(EngineError::BadArgument)
    );
    assert_eq!(engine.adopt_folder(id, 0), Err(EngineError::BadArgument));
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_restore_asks_for_a_state_that_is_not_resident() {
    let (engine, root) = open_engine("disk-restore", Limits::default());
    let id = "70001";
    apply(&engine, "login/top", &login(id, ""), id, 1_800_000_010);
    open_period(&engine, id, 1_800_000_060, 9, "p");
    json(engine.save_state(id));
    let loaded = json(engine.outside_load(&[id.to_owned()]));
    assert_eq!(loaded.at("restores").as_array().unwrap().len(), 1);
    json(engine.retain(&[]));
    let restored =
        asks_then_runs_without_files(&engine, "restore", "state", &|| engine.restore(0, 0, false));
    assert_eq!(restored.at("restore"), "restored");
    let _ = std::fs::remove_dir_all(root);
}

fn held_loads(engine: &Engine) -> usize {
    lock(&engine.slot).as_ref().map_or(0, |s| s.loaded.len())
}

#[test]
fn a_load_serves_only_the_next_call_and_only_its_account() {
    let (engine, root) = open_engine("disk-stale", Limits::default());
    for id in ["70001", "70002"] {
        apply(&engine, "login/top", &login(id, ""), id, 1_800_000_010);
        json(engine.save_state(id));
    }
    json(engine.run_start(true, KR, &view("70001")));
    json(engine.retain(&[]));
    assert_eq!(engine.load(), Err(EngineError::BadArgument));
    let first = parse(&engine, "item/use", &item_use("70001", 9));
    let second = parse(&engine, "item/use", &item_use("70002", 9));
    let merge =
        |handle: u64, id: &str| json(engine.merge(handle, id, true, true, false, 1_800_000_060));
    let not_current = IndexView {
        ids: vec!["70001".to_owned(), "70002".to_owned()],
        current: Vec::new(),
        server_current: Vec::new(),
    };
    assert_eq!(merge(first, "70001").at("needsDisk"), "state");
    json(engine.load());
    assert_eq!(held_loads(&engine), 1);
    assert_eq!(
        json(engine.run_stop_collection(&not_current)).at("id"),
        "70001"
    );
    json(engine.load());
    assert_eq!(
        json(engine.run_stop_collection(&not_current)).at("unreadable"),
        0
    );
    assert_eq!(held_loads(&engine), 0);
    assert_eq!(merge(first, "70001").at("id"), "70001");
    json(engine.load());
    assert_eq!(merge(second, "70002").at("id"), "70002");
    json(engine.load());
    assert_eq!(held_loads(&engine), 2);
    assert_eq!(merge(second, "70002").at("result"), "changed");
    assert_eq!(held_loads(&engine), 0);
    assert_eq!(merge(first, "70001").at("needsDisk"), "state");
    json(engine.load());
    assert_eq!(merge(first, "70001").at("result"), "changed");
    assert_eq!(merge(first, "70001").at("result"), "unchanged");
    assert_eq!(engine.load(), Err(EngineError::BadArgument));
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_run_call_whose_own_account_is_unreadable_loads_twice_like_kotlin() {
    let (engine, root) = open_engine("disk-run-two", Limits::default());
    for id in ["70001", "70002"] {
        apply(&engine, "login/top", &login(id, ""), id, 1_800_000_010);
        json(engine.save_state(id));
    }
    json(engine.run_start(true, KR, &view("70001")));
    json(engine.retain(&[]));
    std::fs::write(
        root.join("accounts").join("70001").join(STATE_FILE),
        b"{broken",
    )
    .unwrap();
    let other = IndexView {
        ids: vec!["70001".to_owned(), "70002".to_owned()],
        current: vec!["70002".to_owned()],
        server_current: vec![(KR.to_owned(), "70002".to_owned())],
    };
    let mut asked = Vec::new();
    let mut reply = json(engine.run_stop_collection(&other));
    while let Some(id) = reply.get("id").and_then(Value::as_str) {
        assert!(asked.len() < 3, "{asked:?}");
        asked.push(id.to_owned());
        json(engine.load());
        reply = json(engine.run_stop_collection(&other));
    }
    assert_eq!(asked, ["70001", "70002"]);
    assert_eq!(reply.at("unreadable"), 1);
    assert!(engine.resident("70002").is_some());
    assert!(engine.resident("70001").is_none());
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_failed_merge_keeps_the_applied_step_of_its_handle() {
    let (engine, root) = open_engine("merge-keeps-applied", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    let item = parse(&engine, "item/use", &item_use("70001", 8));
    json(engine.merge(item, "70001", true, true, true, 1_800_000_060));
    crate::reply::refuse_next_encode();
    assert_eq!(
        engine.merge(item, "70001", true, true, true, 1_800_000_061),
        Err(EngineError::OutOfMemory)
    );
    json(engine.run(item, Some(KR), 1_800_000_061));
    json(engine.release(item));
    let _ = std::fs::remove_dir_all(root);
}

fn keep_reply(
    fixture: &mut std::collections::BTreeMap<String, String>,
    name: &str,
    reply: Reply,
) -> Value {
    let bytes = reply.unwrap();
    let previous = fixture.insert(name.to_owned(), String::from_utf8(bytes.clone()).unwrap());
    assert!(previous.is_none(), "{name}");
    json(Ok(bytes))
}

fn run_effects(engine: &Engine, out: &Value) {
    for (k, effect) in out.at("effects").as_array().unwrap().iter().enumerate() {
        if effect.get("write").is_some() || effect.get("delete").is_some() {
            json(engine.effect(k));
        }
    }
}

fn adapter_replies() -> std::collections::BTreeMap<String, String> {
    let mut f = std::collections::BTreeMap::new();
    let t = 1_800_000_010;
    let kr = servers(&[("70001", KR)]);

    let root = temp("fixture-main");
    let engine = Engine::new();
    keep_reply(&mut f, "open", engine.open(&root));
    keep_reply(&mut f, "outsideLoad.empty", engine.outside_load(&[]));
    keep_reply(
        &mut f,
        "outsideSetRunning.on",
        engine.outside_set_running(true, t),
    );
    let login_handle = keep_reply(
        &mut f,
        "parse.login",
        engine.parse("login/top", &login("70001", ""), None),
    )
    .at("handle")
    .as_u64()
    .unwrap();
    keep_reply(
        &mut f,
        "diagnose.nothing",
        engine.diagnose(login_handle, KR, t),
    );
    keep_reply(
        &mut f,
        "merge.login",
        engine.merge(login_handle, "70001", false, false, false, t),
    );
    keep_reply(&mut f, "run.idle", engine.run(login_handle, Some(KR), t));
    keep_reply(
        &mut f,
        "outside.quiet",
        engine.outside(login_handle, Some(KR), &kr, t, "period-0"),
    );
    keep_reply(&mut f, "release", engine.release(login_handle));
    keep_reply(&mut f, "retain", engine.retain(&["70001".to_owned()]));
    keep_reply(&mut f, "saveState.written", engine.save_state("70001"));
    keep_reply(&mut f, "saveState.notHeld", engine.save_state("70002"));
    let read = engine.read_state("70001", None, false).unwrap();
    let generation = json(Ok(read.clone())).at("generation").as_u64().unwrap();
    keep_reply(&mut f, "readState.resident", Ok(read));
    keep_reply(
        &mut f,
        "readState.same",
        engine.read_state("70001", Some(generation), false),
    );
    keep_reply(
        &mut f,
        "readState.none",
        engine.read_state("70002", None, false),
    );
    let item = parse(&engine, "item/use", &item_use("70001", 9));
    keep_reply(
        &mut f,
        "merge.changed",
        engine.merge(item, "70001", true, true, true, t + 50),
    );
    let opened = keep_reply(
        &mut f,
        "outside.open",
        engine.outside(item, Some(KR), &kr, t + 50, "period-1"),
    );
    let write = opened
        .at("effects")
        .as_array()
        .unwrap()
        .iter()
        .position(|e| e.get("write").is_some())
        .unwrap();
    keep_reply(&mut f, "effect", engine.effect(write));
    json(engine.release(item));
    keep_reply(&mut f, "outsideAccounts", engine.outside_accounts());
    let same = parse(&engine, "item/use", &item_use("70001", 9));
    keep_reply(
        &mut f,
        "merge.unchanged",
        engine.merge(same, "70001", true, true, true, t + 51),
    );
    json(engine.release(same));
    json(engine.save_state("70001"));
    json(engine.retain(&[]));
    let later = parse(&engine, "item/use", &item_use("70001", 8));
    keep_reply(
        &mut f,
        "merge.needsDisk",
        engine.merge(later, "70001", true, true, true, t + 60),
    );
    keep_reply(&mut f, "load", engine.load());
    keep_reply(
        &mut f,
        "merge.afterLoad",
        engine.merge(later, "70001", true, true, true, t + 60),
    );
    json(engine.release(later));
    let other = parse(&engine, "item/use", &item_use("70002", 1));
    keep_reply(
        &mut f,
        "merge.noState",
        engine.merge(other, "70002", true, false, false, t + 61),
    );
    json(engine.release(other));
    json(engine.save_state("70001"));
    json(engine.retain(&[]));
    keep_reply(
        &mut f,
        "readState.disk",
        engine.read_state("70001", None, true),
    );
    keep_reply(&mut f, "prefetch.loaded", engine.prefetch("70001"));
    let broken = root.join("accounts").join("70003");
    std::fs::create_dir_all(&broken).unwrap();
    std::fs::write(broken.join(STATE_FILE), b"{broken").unwrap();
    keep_reply(
        &mut f,
        "readState.unreadable",
        engine.read_state("70003", None, true),
    );
    keep_reply(&mut f, "prefetch.unreadable", engine.prefetch("70003"));
    let unreadable = parse(&engine, "item/use", &item_use("70003", 1));
    json(with_disk(&engine, |e| {
        e.merge(unreadable, "70003", true, true, true, t + 62)
    }));
    json(engine.release(unreadable));
    let unreadable = parse(&engine, "item/use", &item_use("70003", 1));
    json(engine.merge(unreadable, "70003", true, true, true, t + 63));
    json(engine.load());
    keep_reply(
        &mut f,
        "merge.unreadable",
        engine.merge(unreadable, "70003", true, true, true, t + 63),
    );
    json(engine.release(unreadable));
    let top = keep_reply(
        &mut f,
        "parse.friendTop",
        engine.parse("friend/top", FRIEND_TOP, None),
    )
    .at("handle")
    .as_u64()
    .unwrap();
    keep_reply(&mut f, "diagnose.ready", engine.diagnose(top, KR, t + 70));
    keep_reply(
        &mut f,
        "writeDiagnostic.written",
        engine.write_diagnostic(top),
    );
    keep_reply(
        &mut f,
        "roster.changed",
        engine.roster(top, "70001", false, false, t + 70),
    );
    keep_reply(&mut f, "writeRoster", engine.write_roster(top));
    json(engine.release(top));
    let list = keep_reply(
        &mut f,
        "parse.followerList",
        engine.parse("follower/list", FOLLOWER_LIST, None),
    )
    .at("handle")
    .as_u64()
    .unwrap();
    keep_reply(
        &mut f,
        "roster.needsDisk",
        engine.roster(list, "70001", true, true, t + 80),
    );
    json(engine.load());
    keep_reply(
        &mut f,
        "roster.afterLoad",
        engine.roster(list, "70001", true, true, t + 80),
    );
    json(engine.write_roster(list));
    json(engine.release(list));
    let again = parse(&engine, "follower/list", FOLLOWER_LIST);
    json(engine.roster(again, "70001", true, true, t + 81));
    json(engine.load());
    keep_reply(
        &mut f,
        "roster.noChange",
        engine.roster(again, "70001", true, true, t + 81),
    );
    json(engine.release(again));
    let owned = keep_reply(
        &mut f,
        "parse.friendTopOwned",
        engine.parse("friend/top", &friend_top(2), None),
    )
    .at("handle")
    .as_u64()
    .unwrap();
    json(engine.release(owned));
    let conflict = br#"{"cache":{"updated":{"userItem":[{"userId":"70001","itemId":100,"num":1},{"userId":"70002","itemId":100,"num":1}]}}}"#;
    let conflict = keep_reply(
        &mut f,
        "parse.conflict",
        engine.parse("item/use", conflict, None),
    )
    .at("handle")
    .as_u64()
    .unwrap();
    json(engine.release(conflict));
    keep_reply(&mut f, "loadFolder", engine.load_folder("70001"));
    keep_reply(
        &mut f,
        "adoptFolder.listed",
        engine.adopt_folder("70001", 0),
    );
    json(engine.load_folder("70003"));
    keep_reply(
        &mut f,
        "adoptFolder.unreadable",
        engine.adopt_folder("70003", 0),
    );
    keep_reply(
        &mut f,
        "outsideScriptStart",
        engine.outside_script_start(true, "JP", &kr, t + 90),
    );
    keep_reply(&mut f, "outsideScriptEnd", engine.outside_script_end());
    keep_reply(
        &mut f,
        "outsideDelete.unsafeId",
        engine.outside_delete("bad id"),
    );
    keep_reply(&mut f, "outsidePublish", engine.outside_publish());
    keep_reply(&mut f, "dropAccount", engine.drop_account("70002"));
    keep_reply(&mut f, "clearAccounts", engine.clear_accounts());
    keep_reply(&mut f, "status.ok", engine.status());
    let _ = std::fs::remove_dir_all(root);

    let (engine, root) = open_engine("fixture-close", Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    open_period(&engine, "70001", t + 50, 9, "period-1");
    let closed = keep_reply(
        &mut f,
        "outsideSetRunning.off",
        engine.outside_set_running(false, t + 200),
    );
    run_effects(&engine, &closed);
    json(engine.outside_set_running(true, t + 201));
    open_period(&engine, "70001", t + 250, 7, "period-2");
    keep_reply(
        &mut f,
        "outsideServiceStop",
        engine.outside_service_stop(t + 260),
    );
    open_period(&engine, "70001", t + 300, 6, "period-3");
    keep_reply(
        &mut f,
        "outsideDeleteEntry",
        engine.outside_delete_entry(&Wtf8::from("period-3")),
    );
    open_period(&engine, "70001", t + 350, 5, "period-4");
    keep_reply(&mut f, "outsideDelete", engine.outside_delete("70001"));
    open_period(&engine, "70001", t + 400, 4, "period-5");
    keep_reply(&mut f, "outsideClear", engine.outside_clear());
    let _ = std::fs::remove_dir_all(root);

    let (engine, root) = open_engine("fixture-undo", Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    open_period(&engine, "70001", t + 50, 9, "p1");
    apply(&engine, "login/top", &login("70002", ""), "70002", t + 60);
    let file = root
        .join("accounts")
        .join("70001")
        .join(crate::period_file::PERIOD_FILE);
    std::fs::remove_file(&file).unwrap();
    std::fs::create_dir_all(file.join("blocked")).unwrap();
    let (handle, _) = apply(&engine, "item/use", &item_use("70002", 9), "70002", t + 70);
    let both = servers(&[("70001", KR), ("70002", KR)]);
    let out = keep_reply(
        &mut f,
        "outside.closeFails",
        engine.outside(handle, Some(KR), &both, t + 70, "p2"),
    );
    let delete = out
        .at("effects")
        .as_array()
        .unwrap()
        .iter()
        .position(|e| e.get("delete").is_some())
        .unwrap();
    assert_eq!(engine.effect(delete), Err(EngineError::Io));
    keep_reply(&mut f, "stoppedAt.ok", engine.stopped_at(delete));
    let _ = std::fs::remove_dir_all(root);

    for n in 0..400 {
        let (engine, root) = open_engine("fixture-refused", Limits::default());
        apply(&engine, "login/top", &login("70001", ""), "70001", t);
        open_period(&engine, "70001", t + 50, 9, "p1");
        apply(&engine, "login/top", &login("70002", ""), "70002", t + 60);
        open_period(&engine, "70002", t + 70, 9, "p2");
        session(&engine, |_, s| s.outside.refuse_at(Some(n)));
        let out = json(engine.outside_set_running(false, t + 200));
        let effects = out.at("effects").as_array().unwrap().len();
        session(&engine, |_, s| s.outside.shrink_periods());
        if out.at("failure").is_null() && effects > 2 {
            let stopped = engine.stopped_at(1);
            if json(stopped.clone()).at("ok") == false {
                keep_reply(&mut f, "stoppedAt.notOk", stopped);
                let _ = std::fs::remove_dir_all(root);
                break;
            }
        }
        let _ = std::fs::remove_dir_all(root);
    }
    let (engine, root) = open_engine("fixture-failure", Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    open_period(&engine, "70001", t + 50, 9, "p1");
    session(&engine, |_, s| s.outside.refuse_at(Some(0)));
    keep_reply(
        &mut f,
        "outsideSetRunning.failure",
        engine.outside_set_running(false, t + 200),
    );
    let _ = std::fs::remove_dir_all(root);

    let (engine, root) = open_engine("fixture-restore", Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    open_period(&engine, "70001", t + 50, 9, "p");
    json(engine.save_state("70001"));
    keep_reply(
        &mut f,
        "outsideLoad.restores",
        engine.outside_load(&["70001".to_owned()]),
    );
    keep_reply(
        &mut f,
        "restore.notApplied",
        engine.restore(0, 2_000_000_000, false),
    );
    json(engine.retain(&[]));
    keep_reply(&mut f, "restore.needsDisk", engine.restore(0, 0, false));
    json(engine.load());
    keep_reply(&mut f, "restore.restored", engine.restore(0, 0, false));
    let _ = std::fs::remove_dir_all(root);

    let (engine, root) = open_engine("fixture-run", Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    keep_reply(
        &mut f,
        "runStart",
        engine.run_start(true, KR, &view("70001")),
    );
    let (setup, _) = apply(&engine, "battle/setup", BATTLE_SETUP, "70001", t + 40);
    json(engine.run(setup, Some(KR), t + 40));
    json(engine.release(setup));
    let (result, _) = apply(&engine, "battle/result", BATTLE_RESULT, "70001", t + 50);
    keep_reply(
        &mut f,
        "run.delivered",
        engine.run(result, Some(KR), t + 50),
    );
    json(engine.release(result));
    keep_reply(
        &mut f,
        "runSetRunning",
        engine.run_set_running(true, &view("70001")),
    );
    keep_reply(
        &mut f,
        "runStopCollection",
        engine.run_stop_collection(&view("70001")),
    );
    keep_reply(
        &mut f,
        "runFinish.gains",
        engine.run_finish(&view("70001"), Some(3)),
    );
    keep_reply(
        &mut f,
        "runFinish.none",
        engine.run_finish(&view("70001"), None),
    );
    json(engine.run_start(true, KR, &view("70001")));
    keep_reply(
        &mut f,
        "runFinish.noTimes",
        engine.run_finish(&view("70001"), None),
    );
    keep_reply(&mut f, "runDiscard", engine.run_discard());
    json(engine.save_state("70001"));
    json(engine.retain(&[]));
    keep_reply(
        &mut f,
        "runStart.needsDisk",
        engine.run_start(true, KR, &view("70001")),
    );
    json(engine.load());
    keep_reply(
        &mut f,
        "runStart.afterLoad",
        engine.run_start(true, KR, &view("70001")),
    );
    let _ = std::fs::remove_dir_all(root);

    for (name, part) in [
        ("runFinishPart.finished", FinishPart::Finished),
        ("runFinishPart.gains", FinishPart::Gains),
    ] {
        let (engine, root) = ran("fixture-run-part");
        keep_reply(
            &mut f,
            name,
            engine.run_finish_part(&view("70001"), Some(3), part),
        );
        let _ = std::fs::remove_dir_all(root);
    }

    let (engine, root) = open_engine(
        "fixture-run-fails",
        Limits {
            run_cap: 1,
            ..Limits::default()
        },
    );
    let result = battle_scenario(&engine);
    keep_reply(
        &mut f,
        "run.failure",
        engine.run(result, Some(KR), 1_800_000_060),
    );
    let _ = std::fs::remove_dir_all(root);

    let (engine, root) = open_engine("fixture-start-fails", Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    session(&engine, |_, s| s.run.set_start_limit(1));
    keep_reply(
        &mut f,
        "runStart.failure",
        engine.run_start(true, KR, &view("70001")),
    );
    let _ = std::fs::remove_dir_all(root);

    let (engine, root) = open_engine("fixture-malformed", Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    let good = engine.resident("70001").unwrap().state;
    let mut tables = good.tables().to_vec();
    for (name, text) in &mut tables {
        if name.as_slice() == b"userItem" {
            *text = Arc::new(b"[{\"itemId\":".to_vec());
        }
    }
    engine
        .keep(
            "70001",
            Arc::new(good.with_tables(tables, good.last_update_time())),
        )
        .unwrap();
    let bad = parse(&engine, "item/use", &item_use("70001", 2));
    keep_reply(
        &mut f,
        "merge.malformed",
        engine.merge(bad, "70001", true, true, true, t + 50),
    );
    let _ = std::fs::remove_dir_all(root);

    let scenario = |engine: &Engine| {
        apply(engine, "login/top", &login("70001", ""), "70001", t);
        open_period(engine, "70001", t + 50, 9, "p1");
    };
    let (measure, root) = open_engine("fixture-cap-measure", Limits::default());
    scenario(&measure);
    let roster_handle = parse(&measure, "friend/top", FRIEND_TOP);
    json(measure.roster(roster_handle, "70001", false, false, t + 100));
    let (roster, period) = session(&measure, |e, s| {
        let state = measure.resident("70001").unwrap().state;
        let roster = s
            .step
            .as_ref()
            .and_then(|st| st.roster.as_ref())
            .map(|(_, r)| r.held_bytes())
            .unwrap();
        (
            roster,
            e.battle_bytes(s, "70001") + s.outside.held_bytes("70001", Some(&state)),
        )
    });
    json(measure.release(roster_handle));
    let item = parse(&measure, "item/use", &item_use("70001", 8));
    json(measure.merge(item, "70001", true, true, true, t + 120));
    let total = account_total(&measure, "70001");
    let _ = std::fs::remove_dir_all(root);
    let (engine, root) = open_engine(
        "fixture-cap",
        Limits {
            account: total - 1,
            ..Limits::default()
        },
    );
    scenario(&engine);
    let item = parse(&engine, "item/use", &item_use("70001", 8));
    keep_reply(
        &mut f,
        "merge.tooLarge",
        engine.merge(item, "70001", true, true, true, t + 120),
    );
    let _ = std::fs::remove_dir_all(root);
    let (engine, root) = open_engine(
        "fixture-cap-roster",
        Limits {
            account: roster + period - 1,
            ..Limits::default()
        },
    );
    scenario(&engine);
    let top = parse(&engine, "friend/top", FRIEND_TOP);
    keep_reply(
        &mut f,
        "roster.tooLarge",
        engine.roster(top, "70001", false, false, t + 100),
    );
    let _ = std::fs::remove_dir_all(root);

    let (engine, root) = open_engine("fixture-panic", Limits::default());
    let hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(|_| {}));
    engine.panic_in(Some("retain"));
    assert!(catch_unwind(AssertUnwindSafe(|| engine.retain(&[]))).is_err());
    std::panic::set_hook(hook);
    engine.panic_in(None);
    keep_reply(&mut f, "status.unavailable", engine.status());
    let _ = std::fs::remove_dir_all(root);
    f
}

#[test]
fn the_adapter_reply_fixture_is_what_the_engine_writes() {
    let replies = adapter_replies();
    let bytes = serde_json::to_vec_pretty(&replies).unwrap();
    let file = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests")
        .join("c2")
        .join("engine")
        .join("adapter-replies.json");
    if std::env::var_os("FGA_C2_ENGINE_WRITE").is_some() {
        std::fs::write(&file, &bytes).unwrap();
    }
    assert_eq!(std::fs::read(&file).unwrap(), bytes);
}

#[test]
fn a_session_put_back_after_the_engine_stopped_is_dropped() {
    let (engine, root) = open_engine("stop-session", Limits::default());
    engine.stop_in("putBack", Box::new(Engine::release_held));
    assert_eq!(
        json(engine.outside_script_end()).at("schema"),
        1,
        "the call itself finishes"
    );
    assert!(lock(&engine.slot).is_none());
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_handle_released_while_another_call_holds_the_session_leaves_no_step_held() {
    let (engine, root) = open_engine("release-held-step", Limits::default());
    let (handle, merged) = apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    assert_eq!(merged.at("result"), "changed");
    assert_eq!(
        lock(&engine.slot)
            .as_ref()
            .and_then(|s| s.step.as_ref())
            .map(|step| step.handle),
        Some(handle)
    );
    engine.stop_in(
        "putBack",
        Box::new(move |e| {
            assert!(lock(&e.slot).is_none());
            json(e.release(handle));
        }),
    );
    json(engine.outside_script_end());
    assert!(lock(&engine.slot).as_ref().unwrap().step.is_none());
    assert_eq!(json(engine.status()).at("handles"), 0);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_parse_handle_inserted_after_the_engine_stopped_is_dropped() {
    let (engine, root) = open_engine("stop-parse", Limits::default());
    engine.stop_in("parse", Box::new(Engine::release_held));
    assert_eq!(
        engine.parse("item/use", &item_use("70001", 1), None),
        Err(EngineError::Unavailable)
    );
    {
        let table = lock(&engine.table);
        assert!(table.handles.is_empty());
        assert_eq!(table.waiting, 0);
    }
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_resident_state_committed_after_the_engine_stopped_is_dropped() {
    let (engine, root) = open_engine("stop-commit", Limits::default());
    let handle = parse(&engine, "login/top", &login("70001", ""));
    engine.stop_in("commit", Box::new(Engine::release_held));
    assert_eq!(
        engine.merge(handle, "70001", false, true, true, 1_800_000_010),
        Err(EngineError::Unavailable)
    );
    assert!(lock(&engine.table).states.is_empty());
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_folder_read_stored_after_the_engine_stopped_is_dropped() {
    let (engine, root) = open_engine("stop-folder", Limits::default());
    apply(
        &engine,
        "login/top",
        &login("70001", ""),
        "70001",
        1_800_000_010,
    );
    json(engine.save_state("70001"));
    engine.stop_in("loadFolder", Box::new(Engine::release_held));
    assert_eq!(engine.load_folder("70001"), Err(EngineError::Unavailable));
    assert!(lock(&engine.folder).is_none());
    let _ = std::fs::remove_dir_all(root);
}

fn ran(label: &str) -> (Engine, PathBuf) {
    let t = 1_800_000_010;
    let (engine, root) = open_engine(label, Limits::default());
    apply(&engine, "login/top", &login("70001", ""), "70001", t);
    json(engine.run_start(true, KR, &view("70001")));
    let (setup, _) = apply(&engine, "battle/setup", BATTLE_SETUP, "70001", t + 40);
    json(engine.run(setup, Some(KR), t + 40));
    json(engine.release(setup));
    let (result, _) = apply(&engine, "battle/result", BATTLE_RESULT, "70001", t + 50);
    json(engine.run(result, Some(KR), t + 50));
    json(engine.release(result));
    (engine, root)
}

fn without_other_parts(full: &[u8], part: FinishPart) -> Vec<u8> {
    let text = std::str::from_utf8(full).unwrap();
    let at = |key: &str| text.find(&format!(",\"{key}\":")).unwrap();
    let [finished, gains, stored, _, unreadable] =
        ["finished", "gains", "stored", "detail", "unreadable"].map(at);
    let (from, to) = match part {
        FinishPart::Finished => (finished, gains),
        FinishPart::Gains => (gains, stored),
    };
    let mut out = text.get(..finished).unwrap().to_owned();
    out.push_str(text.get(from..to).unwrap());
    out.push_str(text.get(unreadable..).unwrap());
    out.into_bytes()
}

#[test]
fn a_part_finish_reply_is_the_full_reply_without_the_other_run_gains() {
    for part in [FinishPart::Finished, FinishPart::Gains] {
        for times in [Some(3), Some(0), None] {
            let (full, full_root) = ran("finish-full");
            let (one, one_root) = ran("finish-part");
            let whole = full.run_finish(&view("70001"), times).unwrap();
            let asked = one.run_finish_part(&view("70001"), times, part).unwrap();
            assert_eq!(
                asked,
                without_other_parts(&whole, part),
                "{part:?} {times:?}"
            );
            assert_eq!(json(Ok(asked)).at("hadRun"), true);
            for again in [Some(1), None] {
                let whole = full.run_finish(&view("70001"), again).unwrap();
                let asked = one.run_finish_part(&view("70001"), again, part).unwrap();
                assert_eq!(
                    asked,
                    without_other_parts(&whole, part),
                    "{part:?} {again:?}"
                );
                assert_eq!(json(Ok(asked)).at("hadRun"), false);
            }
            let _ = std::fs::remove_dir_all(full_root);
            let _ = std::fs::remove_dir_all(one_root);
        }
    }
}

#[test]
fn a_part_finish_asks_for_the_disk_like_the_full_finish_and_loads_the_same() {
    for part in [FinishPart::Finished, FinishPart::Gains] {
        let (full, full_root) = ran("finish-disk-full");
        let (one, one_root) = ran("finish-disk-part");
        for e in [&full, &one] {
            json(e.save_state("70001"));
            json(e.retain(&[]));
        }
        let none = IndexView {
            ids: vec!["70001".into()],
            current: Vec::new(),
            server_current: Vec::new(),
        };
        let whole = full.run_finish(&none, Some(2));
        let asked = one.run_finish_part(&none, Some(2), part);
        assert!(needs_disk(&whole) && needs_disk(&asked), "{part:?}");
        assert_eq!(asked, whole, "{part:?}");
        json(full.load());
        json(one.load());
        let whole = full.run_finish(&none, Some(2)).unwrap();
        let asked = one.run_finish_part(&none, Some(2), part).unwrap();
        assert_eq!(asked, without_other_parts(&whole, part), "{part:?}");
        let _ = std::fs::remove_dir_all(full_root);
        let _ = std::fs::remove_dir_all(one_root);
    }
}

#[test]
fn a_part_text_fails_where_the_full_texts_fail_at_every_limit() {
    let (engine, root) = ran("finish-limits");
    let run = session(&engine, |_, s| s.run.run().unwrap().try_clone().unwrap());
    let mut longer_store = run.try_clone().unwrap();
    longer_store.battles = vec![crate::gains::BattleGains {
        time: 0,
        quest_id: Some(i64::MAX),
        items: Vec::new(),
        qp: None,
        master_exp: None,
        bond: Vec::new(),
        bond_max: Vec::new(),
    }];
    longer_store.last_quest_id = None;
    longer_store.stored_battle_count = 0;
    let mut missing = run.try_clone().unwrap();
    missing.missing_battles = i32::MAX;
    let mut stored_over_gains = 0;
    let mut finished_over_gains = 0;
    for (run, times) in [&run, &longer_store, &missing]
        .into_iter()
        .flat_map(|run| [0, 1, 3].map(|times| (run, times)))
    {
        let all = crate::reply::finish_texts_within(run, times, usize::MAX).unwrap();
        assert!(all.detail.len() <= all.finished.len().min(all.gains.len()));
        if all.stored.len() > all.gains.len().max(all.finished.len()) {
            stored_over_gains += 1;
        }
        if all.finished.len() > all.gains.len() {
            finished_over_gains += 1;
        }
        let largest = [&all.finished, &all.gains, &all.stored, &all.detail]
            .iter()
            .map(|t| t.len())
            .max()
            .unwrap();
        let mut failures = 0;
        for limit in 0..=largest + 1 {
            let texts = crate::reply::finish_texts_within(run, times, limit);
            for part in [FinishPart::Finished, FinishPart::Gains] {
                let one = crate::reply::finish_part_text_within(run, times, part, limit);
                match (&texts, one) {
                    (Ok(texts), Ok(one)) => {
                        let expected = match part {
                            FinishPart::Finished => &texts.finished,
                            FinishPart::Gains => &texts.gains,
                        };
                        assert_eq!(&one, expected, "{limit} {part:?}");
                    }
                    (Err(full), Err(one)) => {
                        assert_eq!(*full, one, "{limit} {part:?}");
                        failures += 1;
                    }
                    (full, one) => panic!(
                        "{limit} {part:?} full {:?} part {:?}",
                        full.as_ref().err(),
                        one.err()
                    ),
                }
            }
        }
        assert!(failures > 0);
    }
    assert!(stored_over_gains > 0 && finished_over_gains > 0);
    let _ = std::fs::remove_dir_all(root);
}

#[test]
fn a_part_finish_after_the_mark_is_unavailable_and_a_panic_in_it_marks_runfinish() {
    let (engine, root) = ran("finish-part-mark");
    *lock(&engine.broken) = Some("merge");
    for part in [FinishPart::Finished, FinishPart::Gains] {
        assert_eq!(
            engine.run_finish_part(&view("70001"), Some(1), part),
            Err(EngineError::Unavailable)
        );
    }
    let _ = std::fs::remove_dir_all(root);
    let hook = std::panic::take_hook();
    std::panic::set_hook(Box::new(|_| {}));
    for part in [FinishPart::Finished, FinishPart::Gains] {
        let (engine, root) = ran("finish-part-panic");
        engine.panic_in(Some("runFinish"));
        let outcome = catch_unwind(AssertUnwindSafe(|| {
            engine.run_finish_part(&view("70001"), Some(1), part)
        }));
        assert!(outcome.is_err());
        engine.panic_in(None);
        assert_eq!(engine.unavailable(), Some("runFinish"));
        assert_eq!(
            engine.run_finish_part(&view("70001"), Some(1), part),
            Err(EngineError::Unavailable)
        );
        let _ = std::fs::remove_dir_all(root);
    }
    std::panic::set_hook(hook);
}

#[test]
fn a_script_start_with_the_servers_of_every_indexed_account_closes_what_the_open_period_map_closes()
{
    let t = 1_800_000_010;
    for (battle, server) in [(true, KR), (true, "JP"), (false, KR)] {
        let mut replies = Vec::new();
        for (n, map) in [
            vec![("70001", KR), ("60001", "JP")],
            vec![
                ("90001", "JP"),
                ("70001", KR),
                ("60001", "JP"),
                ("80001", KR),
            ],
        ]
        .iter()
        .enumerate()
        {
            let (engine, root) = open_engine(&format!("script-index-{n}"), Limits::default());
            for id in ["70001", "60001", "50001"] {
                let (login_handle, _) = apply(&engine, "login/top", &login(id, ""), id, t);
                json(engine.release(login_handle));
                open_period(&engine, id, t + 60, 9, &format!("p{id}"));
            }
            assert_eq!(
                json(engine.outside_accounts()).at("accounts"),
                &serde_json::json!(["70001", "60001", "50001"])
            );
            let started = engine
                .outside_script_start(battle, server, &servers(map), t + 100)
                .unwrap();
            replies.push((started, json(engine.outside_accounts())));
            let _ = std::fs::remove_dir_all(root);
        }
        assert_eq!(replies.first(), replies.get(1), "{battle} {server}");
        assert_eq!(replies.len(), 2);
    }
}

fn big_row(id: &str, k: usize, lv: usize) -> String {
    format!(
        r#"{{"userId":"{id}","id":{k},"svtId":100100,"lv":{lv},"exp":{},"limitCount":4,"skillLv1":10,"skillLv2":9,"skillLv3":8,"hp":1000,"atk":900,"createdAt":1700000000}}"#,
        k * 37
    )
}

fn big_login(id: &str, rows: usize, lv: usize) -> Vec<u8> {
    let svt: Vec<String> = (0..rows).map(|k| big_row(id, k, lv)).collect();
    format!(
        r#"{{"response":[{{"nid":"login","resCode":"00"}}],"cache":{{"replaced":{{"userGame":[{{"userId":"{id}","exp":1}}],"userSvt":[{}]}},"serverTime":1800000000}}}}"#,
        svt.join(",")
    )
    .into_bytes()
}

fn svt_update(id: &str, rows: &[(usize, usize)]) -> Vec<u8> {
    let svt: Vec<String> = rows
        .iter()
        .map(|(k, lv)| format!(r#"{{"userId":"{id}","id":{k},"svtId":100100,"lv":{lv}}}"#))
        .collect();
    format!(
        r#"{{"response":[{{"nid":"battle_result","resCode":"00"}}],"cache":{{"updated":{{"userSvt":[{}]}}}}}}"#,
        svt.join(",")
    )
    .into_bytes()
}

fn row_index_flow(name: &str, exact: &dyn Fn(usize) -> bool) {
    let (engine, root) = open_engine(name, Limits::default());
    let id = "70001";
    let steps: Vec<(&str, Vec<u8>, bool)> = vec![
        ("login/top", big_login(id, 1000, 1), false),
        (
            "battle/result",
            format!(
                r#"{{"cache":{{"updated":{{"userSvt":[{}]}}}}}}"#,
                big_row(id, 4, 1)
            )
            .into_bytes(),
            true,
        ),
        ("battle/result", svt_update(id, &[(5, 2)]), true),
        ("battle/result", svt_update(id, &[(5, 2)]), true),
        ("battle/result", svt_update(id, &[(6, 3), (2000, 1)]), true),
        (
            "battle/result",
            svt_update(id, &[(2000, 4), (7, 7), (7, 8)]),
            true,
        ),
        ("item/use", item_use(id, 3), true),
        ("battle/result", svt_update(id, &[(8, 1)]), true),
        ("login/top", big_login(id, 1000, 2), false),
        ("battle/result", svt_update(id, &[(8, 9)]), true),
    ];
    let mut plain: Option<Arc<AccountState>> = None;
    for (step, (path, body, indexed)) in steps.iter().enumerate() {
        let now = 1_800_000_010 + step as i64;
        let exact = exact(step);
        let handle = parse(&engine, path, body);
        let load = *path != "login/top";
        let merged = json(with_disk(&engine, |e| {
            e.merge_with(handle, id, load, true, true, now, exact)
        }));
        json(engine.release(handle));
        let parsed = crate::parse_response(path, body, None).unwrap();
        match merge::merge(plain.as_ref(), &parsed, path, now, 0).result {
            Merge::Changed(next) => {
                assert_eq!(merged.at("result"), "changed", "step {step}");
                plain = Some(next);
            }
            Merge::Unchanged => assert_eq!(merged.at("result"), "unchanged", "step {step}"),
            other => panic!("step {step}: {other:?}"),
        }
        let resident = engine.resident(id).unwrap().state;
        assert_eq!(Some(&resident), plain.as_ref(), "step {step}");
        let svt = resident.table(b"userSvt").unwrap();
        let rows = engine.resident_rows(id);
        assert_eq!(
            rows.as_ref()
                .is_some_and(|r| r.get(b"userSvt", svt).is_some()),
            *indexed && !exact,
            "step {step}"
        );
    }
    drop(engine);
    std::fs::remove_dir_all(root).unwrap();
}

#[test]
fn a_resident_row_index_serves_the_next_merges_and_the_state_matches_the_plain_merge() {
    row_index_flow("row-index", &|_| false);
}

#[test]
fn the_exact_switch_builds_keeps_and_uses_no_row_index() {
    row_index_flow("row-index-exact", &|_| true);
}

#[test]
fn turning_the_exact_switch_on_drops_a_held_row_index_and_off_builds_it_again() {
    row_index_flow("row-index-flip", &|step| step == 3 || step == 6);
}

#[test]
fn an_exact_merge_that_fails_still_drops_that_accounts_row_index_and_no_other() {
    let (engine, root) = open_engine(
        "row-index-exact-failure",
        Limits {
            account: 1024 * 1024,
            ..Limits::default()
        },
    );
    for (n, id) in ["70001", "70002"].into_iter().enumerate() {
        let t = 1_800_000_010 + 10 * n as i64;
        let (handle, _) = apply(&engine, "login/top", &big_login(id, 1000, 1), id, t);
        json(engine.release(handle));
        let (handle, merged) = apply(
            &engine,
            "battle/result",
            &svt_update(id, &[(5, 2)]),
            id,
            t + 1,
        );
        json(engine.release(handle));
        assert_eq!(merged.at("result"), "changed");
        assert!(engine.resident_rows(id).is_some());
    }
    let before = engine.resident("70001").unwrap();
    let huge = format!(
        r#"{{"cache":{{"updated":{{"userSvt":[{{"userId":"70001","id":7,"svtId":1,"lv":1,"pad":"{}"}}]}}}}}}"#,
        "x".repeat(2 * 1024 * 1024)
    );
    let handle = parse(&engine, "battle/result", huge.as_bytes());
    let merged = json(with_disk(&engine, |e| {
        e.merge_with(handle, "70001", true, true, true, 1_800_000_100, true)
    }));
    json(engine.release(handle));
    assert_eq!(merged.at("result"), "tooLarge");
    let after = engine.resident("70001").unwrap();
    assert!(Arc::ptr_eq(&after.state, &before.state));
    assert_eq!(after.generation, before.generation);
    assert!(engine.resident_rows("70001").is_none());
    assert!(engine.resident_rows("70002").is_some());
    drop(engine);
    std::fs::remove_dir_all(root).unwrap();
}

#[test]
fn a_late_attach_does_not_hang_an_old_row_index_on_a_newer_state() {
    let (engine, root) = open_engine("row-index-late-attach", Limits::default());
    let id = "70001";
    let t = 1_800_000_010;
    let (handle, _) = apply(&engine, "login/top", &big_login(id, 1000, 1), id, t);
    json(engine.release(handle));
    let (handle, merged) = apply(
        &engine,
        "battle/result",
        &svt_update(id, &[(5, 2)]),
        id,
        t + 1,
    );
    json(engine.release(handle));
    assert_eq!(merged.at("result"), "changed");
    let held = engine.resident(id).unwrap().state;
    assert!(engine.resident_rows(id).is_some());
    let item = item_use(id, 3);
    let parsed = crate::parse_response("item/use", &item, None).unwrap();
    let Merge::Changed(newer) = merge::merge(Some(&held), &parsed, "item/use", t + 2, 0).result
    else {
        panic!("the item update changed nothing");
    };
    let committed = newer.clone();
    engine.stop_in(
        "attach",
        Box::new(move |e| {
            let pending = e.reserve("70001").unwrap();
            e.commit(pending, committed.clone(), None).unwrap();
        }),
    );
    let (handle, merged) = apply(
        &engine,
        "battle/result",
        &svt_update(id, &[(5, 2)]),
        id,
        t + 3,
    );
    json(engine.release(handle));
    assert_eq!(merged.at("result"), "unchanged");
    assert!(Arc::ptr_eq(&engine.resident(id).unwrap().state, &newer));
    assert!(engine.resident_rows(id).is_none());
    drop(engine);
    std::fs::remove_dir_all(root).unwrap();
}

#[test]
fn a_state_the_index_did_not_take_is_never_the_previous_state_of_that_account() {
    let (engine, root) = open_engine("not-indexed", Limits::default());
    let t = 1_800_000_010;
    let first = parse(&engine, "login/top", &login("70001", ""));
    let merged = json(engine.merge(first, "70001", false, false, false, t));
    assert_eq!(merged.at("result"), "changed");
    json(engine.release(first));
    let refused = String::from_utf8(login("70001", ""))
        .unwrap()
        .replace(r#""resCode":"00""#, r#""resCode":"99""#)
        .into_bytes();
    for (path, body, load, expected) in [
        ("login/top", login("70001", ""), false, "changed"),
        ("login/top", refused.clone(), false, "noState"),
        ("item/use", item_use("70001", 10), true, "noState"),
    ] {
        let handle = parse(&engine, path, &body);
        let reply = json(engine.merge(handle, "70001", load, false, false, t + 1));
        assert_eq!(reply.at("result"), expected, "{path}");
        json(engine.release(handle));
    }
    let indexed = parse(&engine, "item/use", &item_use("70001", 10));
    let reply = json(engine.merge(indexed, "70001", true, true, false, t + 2));
    assert_eq!(reply.at("result"), "unchanged");
    json(engine.release(indexed));
    let kept = parse(&engine, "login/top", &refused);
    let reply = json(engine.merge(kept, "70001", false, true, false, t + 3));
    assert_eq!(reply.at("result"), "unchanged");
    json(engine.release(kept));
    let _ = std::fs::remove_dir_all(root);
}
