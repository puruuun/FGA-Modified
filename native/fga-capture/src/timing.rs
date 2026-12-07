use crate::budget::Budget;
use crate::decode::{self, Source};
use crate::{DEFAULT_READ_SIZE, MAX_DECODED, MAX_STEPS, json, jstream, plan, store, text, view};
use std::io::Write;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

fn enabled() -> bool {
    std::env::var_os("FGA_CAPTURE_TIMING").is_some()
}

fn rounds() -> usize {
    std::env::var("FGA_CAPTURE_TIMING_ROUNDS")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(11)
}

pub struct Body {
    pub name: String,
    pub path: String,
    pub encoding: Option<String>,
    pub payload: Vec<u8>,
}

fn raw_deflate(data: &[u8]) -> Vec<u8> {
    let mut e = flate2::write::DeflateEncoder::new(Vec::new(), flate2::Compression::default());
    e.write_all(data).unwrap();
    e.finish().unwrap()
}

fn joined(count: usize, item: impl Fn(usize) -> String) -> String {
    (1..=count).map(item).collect::<Vec<_>>().join(",")
}

pub fn login(servants: usize) -> String {
    let mut s = String::from(
        r#"{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{"#,
    );
    s.push_str(r#""userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,"actRecoverAt":1800000000}],"#);
    s.push_str(r#""userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":["#);
    s.push_str(&joined(servants, |it| {
        format!(
            r#"{{"userId":"7001","id":{},"svtId":{},"lv":{},"exp":{},"limitCount":4,"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,"hp":{},"atk":{},"createdAt":1700000000}}"#,
            5000 + it,
            100100 + it % 400,
            it % 120,
            it * 37,
            1000 + it,
            900 + it
        )
    }));
    s.push_str(r#"]},"serverTime":1800000000}}"#);
    s
}

fn follower(user: usize) -> String {
    let mut s = format!(
        r#"{{"userId":"{user}","userName":"Friend {user}","userLv":150,"mainSupportDeckIds":[1],"userSvtLeaderHash":["#
    );
    s.push_str(&joined(8, |deck| {
        format!(
            r#"{{"supportDeckId":{deck},"classId":{deck},"svtId":{},"lv":90,"treasureDeviceLv":1,"skillLv1":10,"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{{"skillId":3001000,"skillLv":10}}],"equipTarget1":{{"svtId":9400340,"limitCount":4,"lv":100}},"updatedAt":1799990000}}"#,
            100100 + user % 300
        )
    }));
    s.push_str("]}");
    s
}

pub fn friend_top(friends: usize) -> String {
    let mut s = String::from(
        r#"{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":["#,
    );
    s.push_str(&joined(friends, |it| {
        format!(
            r#"{{"userId":"7001","friendId":"{}","status":3}}"#,
            80000 + it
        )
    }));
    s.push_str(r#"]},"updated":{"otherUserGame":["#);
    s.push_str(&joined(friends, |it| follower(80000 + it)));
    s.push_str(r#"],"userGame":[{"userId":"7001","name":"Probe"}]},"serverTime":1800000050}}"#);
    s
}

pub fn battle_result(rows: usize) -> String {
    let mut s = String::from(
        r#"{"response":[{"nid":"battle_result","resCode":"00","success":{"battleResult":1,"phaseClearQp":1500,"firstClearRewardQp":0,"resultDropInfos":["#,
    );
    s.push_str(&joined(rows, |it| {
        format!(
            r#"{{"type":1,"objectId":{},"num":{},"limitCount":0,"lv":0,"rarity":0,"isRare":false,"originalNum":1}}"#,
            6500 + it,
            1 + it % 3
        )
    }));
    s.push_str(r#"],"oldUserGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000000,"qp":1000,"actMax":140,"actRecoverAt":1800000000}],"oldUserSvtCollection":["#);
    s.push_str(&joined(6, |it| {
        format!(
            r#"{{"userId":"7001","svtId":{},"friendship":{},"friendshipRank":5,"status":1}}"#,
            100100 + it,
            1000 * it
        )
    }));
    s.push_str(r#"],"oldUserSvt":["#);
    s.push_str(&joined(6, |it| {
        format!(
            r#"{{"userId":"7001","id":{},"svtId":{},"lv":90,"exp":{},"limitCount":4}}"#,
            5000 + it,
            100100 + it,
            it * 37
        )
    }));
    s.push_str(r#"],"myDeck":{"svts":["#);
    s.push_str(&joined(6, |it| {
        format!(
            r#"{{"id":{it},"userSvtId":{},"userSvtEquipIds":[{}],"isFollowerSvt":false,"npcFollowerSvtId":0}}"#,
            5000 + it,
            9000 + it
        )
    }));
    s.push_str(r#"]}}}],"cache":{"updated":{"userItem":["#);
    s.push_str(&joined(rows, |it| {
        format!(
            r#"{{"userId":"7001","itemId":{},"num":{}}}"#,
            6500 + it,
            it * 3
        )
    }));
    s.push_str(r#"],"userSvt":["#);
    s.push_str(&joined(6, |it| {
        format!(
            r#"{{"userId":"7001","id":{},"svtId":{},"lv":90,"exp":{},"limitCount":4,"hp":{},"atk":{}}}"#,
            5000 + it,
            100100 + it,
            it * 41,
            10000 + it,
            9000 + it
        )
    }));
    s.push_str(r#"],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,"challengeNum":10,"isEternalOpen":false,"keyCountRemain":0}],"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000100,"qp":2500,"actMax":140,"actRecoverAt":1800000300}]},"serverTime":1800000000}}"#);
    s
}

pub fn probe_bodies(battle_rows: usize) -> Vec<Body> {
    let make = |name: &str, path: &str, json: String| Body {
        name: name.to_owned(),
        path: path.to_owned(),
        encoding: Some("deflate".to_owned()),
        payload: raw_deflate(json.as_bytes()),
    };
    vec![
        make("probe login-top-5mb", "login/top", login(26_500)),
        make("probe friend-top-13mb", "friend/top", friend_top(6_000)),
        make(
            "probe battle-result-typical",
            "battle/result",
            battle_result(battle_rows),
        ),
    ]
}

fn local_largest(root: &Path, paths: &[&str]) -> Vec<Body> {
    let mut files = Vec::new();
    collect(root, &mut files);
    let mut out = Vec::new();
    for want in paths {
        let mut best: Option<(u64, Body)> = None;
        for meta in &files {
            let text = std::fs::read_to_string(meta).unwrap();
            let path = field(&text, "path");
            if path.as_deref() != Some(want) {
                continue;
            }
            let stem = meta
                .file_name()
                .unwrap()
                .to_string_lossy()
                .trim_end_matches(".meta.json")
                .to_owned();
            let payload = std::fs::read(meta.with_file_name(format!("{stem}.body"))).unwrap();
            let encoding = field(&text, "contentEncoding");
            let decoded =
                crate::parse_detailed(want, &payload, encoding.as_deref(), 8192).decoded_bytes;
            if best.as_ref().is_none_or(|(size, _)| decoded > *size) {
                best = Some((
                    decoded,
                    Body {
                        name: format!("local largest {want}"),
                        path: (*want).to_owned(),
                        encoding,
                        payload,
                    },
                ));
            }
        }
        if let Some((_, body)) = best {
            out.push(body);
        }
    }
    out
}

fn collect(dir: &Path, out: &mut Vec<PathBuf>) {
    let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().path())
        .collect();
    entries.sort();
    for path in entries {
        if path.is_dir() {
            collect(&path, out);
        } else if path.to_string_lossy().ends_with(".meta.json") {
            out.push(path);
        }
    }
}

fn field(text: &str, name: &str) -> Option<String> {
    let marker = format!("\"{name}\":");
    let start = text.find(&marker)? + marker.len();
    let rest = text.get(start..)?.trim_start();
    let rest = rest.strip_prefix('"')?;
    let end = rest.find('"')?;
    rest.get(..end).map(str::to_owned)
}

fn spread(rounds: usize, mut f: impl FnMut()) -> (Duration, Duration) {
    f();
    let mut times: Vec<Duration> = (0..rounds.max(1))
        .map(|_| {
            let started = Instant::now();
            f();
            started.elapsed()
        })
        .collect();
    times.sort();
    let at = |i: usize| times.get(i).copied().unwrap_or_default();
    (at(0), at(times.len() / 2))
}

fn time(rounds: usize, f: impl FnMut()) -> Duration {
    spread(rounds, f).0
}

fn drain(source: &mut dyn Source, read_size: usize) -> u64 {
    let mut buf = vec![0u8; read_size];
    let mut total = 0u64;
    loop {
        match source.read(&mut buf) {
            Ok(0) => return total,
            Ok(n) => total += n as u64,
            Err(e) => panic!("decode failed in timing: {e:?}"),
        }
    }
}

fn consume_text(t: &mut text::Text<'_>) {
    loop {
        if !t.plain_run(usize::MAX, |b| b < 0x80).is_empty() {
            continue;
        }
        if t.next().unwrap().is_none() {
            return;
        }
    }
}

fn tree_raw_flags(plan: &plan::Plan, payload: &[u8]) -> [bool; MAX_STEPS] {
    let mut raw = [false; MAX_STEPS];
    loop {
        let budget = Budget::new(usize::MAX);
        let mut chain = tree_chain(plan, &raw, payload, &budget);
        let mut buf = vec![0u8; DEFAULT_READ_SIZE];
        let failed = loop {
            match chain.read(&mut buf) {
                Ok(0) => break None,
                Ok(_) => {}
                Err(e) => break Some(e),
            }
        };
        match failed {
            Some(e) if plan.steps().get(e.step) == Some(&plan::Step::Deflate) => {
                match raw.get_mut(e.step) {
                    Some(flag) if !*flag => *flag = true,
                    _ => return raw,
                }
            }
            _ => return raw,
        }
    }
}

fn tree_chain<'a>(
    plan: &plan::Plan,
    raw: &[bool; MAX_STEPS],
    payload: &'a [u8],
    budget: &'a Budget,
) -> Box<dyn Source + 'a> {
    let mut chain: Box<dyn Source + 'a> = Box::new(decode::SliceSource::new(payload));
    for (index, step) in plan.steps().iter().enumerate() {
        let wrap = match step {
            plan::Step::Gzip => decode::Wrap::Gzip,
            plan::Step::Zlib => decode::Wrap::Zlib,
            plan::Step::Deflate => {
                if raw.get(index).copied().unwrap_or(false) {
                    decode::Wrap::Raw
                } else {
                    decode::Wrap::Zlib
                }
            }
        };
        chain = Box::new(decode::Layer::new(chain, index, wrap, budget).with_fast(true));
    }
    chain
}

fn skip_all() -> view::Selection {
    view::Selection {
        view_whole: false,
        view: Vec::new(),
        nodes: vec![view::SelNode {
            keep: false,
            all_arrays: false,
            first: None,
            children: Vec::new(),
        }],
    }
}

pub struct Phases {
    pub stages: Vec<(&'static str, Duration)>,
    pub median: Duration,
    pub lex_only: Duration,
    pub whole: Duration,
    pub decoded: u64,
    pub output: usize,
    pub held_peak: usize,
}

fn tree_phases(body: &Body, rounds: usize) -> Phases {
    let plan = plan::Plan::new(body.encoding.as_deref());
    let raw = tree_raw_flags(&plan, &body.payload);
    let selection = view::Selection::for_path(&body.path);
    let skip = skip_all();
    let payload = body.payload.as_slice();
    let decode_only = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let mut chain = tree_chain(&plan, &raw, payload, &budget);
        drain(chain.as_mut(), DEFAULT_READ_SIZE);
    });
    let text_only = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let chain = tree_chain(&plan, &raw, payload, &budget);
        let mut t = text::Text::new(chain, DEFAULT_READ_SIZE, true, &budget).unwrap();
        consume_text(&mut t);
    });
    let lex = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let chain = tree_chain(&plan, &raw, payload, &budget);
        let mut t = text::Text::new(chain, DEFAULT_READ_SIZE, true, &budget).unwrap();
        let mut s = store::Store::new(&budget);
        assert!(json::read(&mut t, &mut s, &skip).is_ok());
    });
    let stored = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let chain = tree_chain(&plan, &raw, payload, &budget);
        let mut t = text::Text::new(chain, DEFAULT_READ_SIZE, true, &budget).unwrap();
        let mut s = store::Store::new(&budget);
        assert!(json::read(&mut t, &mut s, &selection).is_ok());
    });
    let written = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let chain = tree_chain(&plan, &raw, payload, &budget);
        let mut t = text::Text::new(chain, DEFAULT_READ_SIZE, true, &budget).unwrap();
        let mut s = store::Store::new(&budget);
        assert!(json::read(&mut t, &mut s, &selection).is_ok());
        drop(t);
        assert!(crate::write::output(&s, &selection).is_ok());
    });
    finish(
        body,
        rounds,
        lex.saturating_sub(text_only),
        vec![
            ("decode", decode_only),
            ("text", text_only.saturating_sub(decode_only)),
            ("parse", stored.saturating_sub(text_only)),
            ("write", written.saturating_sub(stored)),
        ],
    )
}

fn stream_source<'a>(
    login: bool,
    plan: &plan::Plan,
    payload: &'a [u8],
    budget: &'a Budget,
    guard: bool,
) -> Box<dyn Source + 'a> {
    let stream = match jstream::open(plan, payload, budget) {
        jstream::Opened::Stream(stream) => stream,
        _ => panic!("timing: the stream did not open"),
    };
    let total = std::rc::Rc::new(std::cell::Cell::new(0u64));
    let limited = jstream::Limited::new(stream, budget, MAX_DECODED as u64, total);
    if login && guard {
        Box::new(crate::guard::Guard::new(Box::new(limited), budget).unwrap())
    } else {
        Box::new(limited)
    }
}

fn stream_phases(body: &Body, rounds: usize) -> Phases {
    let login = body.path == "login/top";
    let plan = plan::Plan::new(body.encoding.as_deref());
    let payload = body.payload.as_slice();
    let decode_only = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let mut source = stream_source(login, &plan, payload, &budget, false);
        drain(source.as_mut(), DEFAULT_READ_SIZE);
    });
    let guarded = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let mut source = stream_source(login, &plan, payload, &budget, true);
        drain(source.as_mut(), DEFAULT_READ_SIZE);
    });
    let text_only = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let source = stream_source(login, &plan, payload, &budget, true);
        let mut t = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget).unwrap();
        consume_text(&mut t);
    });
    let lex = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let source = stream_source(login, &plan, payload, &budget, true);
        let mut t = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget).unwrap();
        let mut lexer = crate::lexer::Lexer::new(&mut t, &budget);
        assert!(lexer.skip_element().is_ok());
        assert!(lexer.expect_eof().is_ok());
        lexer.release();
    });
    let stored = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let source = stream_source(login, &plan, payload, &budget, true);
        let mut t = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget).unwrap();
        let mut s = store::Store::new(&budget);
        let mut lexer = crate::lexer::Lexer::new(&mut t, &budget);
        let read = if login {
            crate::stream::login(&mut lexer, &mut s)
        } else {
            crate::stream::friend(&mut lexer, &mut s)
        };
        lexer.release();
        assert!(read.is_ok());
    });
    let written = time(rounds, || {
        let budget = Budget::new(usize::MAX);
        let source = stream_source(login, &plan, payload, &budget, true);
        let mut t = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget).unwrap();
        let mut s = store::Store::new(&budget);
        let mut lexer = crate::lexer::Lexer::new(&mut t, &budget);
        let read = if login {
            crate::stream::login(&mut lexer, &mut s)
        } else {
            crate::stream::friend(&mut lexer, &mut s)
        };
        lexer.release();
        t.release(&budget);
        assert!(read.is_ok());
        let out = if login {
            crate::stream::login_output(&s)
        } else {
            crate::stream::friend_output(&s)
        };
        assert!(out.is_ok());
    });
    finish(
        body,
        rounds,
        lex.saturating_sub(text_only),
        vec![
            ("decode", decode_only),
            ("guard", guarded.saturating_sub(decode_only)),
            ("text", text_only.saturating_sub(guarded)),
            ("parse", stored.saturating_sub(text_only)),
            ("write", written.saturating_sub(stored)),
        ],
    )
}

fn finish(
    body: &Body,
    rounds: usize,
    lex_only: Duration,
    stages: Vec<(&'static str, Duration)>,
) -> Phases {
    let enc = body.encoding.as_deref();
    let parsed = crate::parse_detailed(&body.path, &body.payload, enc, DEFAULT_READ_SIZE);
    let (whole, median) = spread(rounds, || {
        let p = crate::parse_detailed(&body.path, &body.payload, enc, DEFAULT_READ_SIZE);
        assert!(p.result.is_ok());
    });
    Phases {
        stages,
        lex_only,
        whole,
        median,
        decoded: parsed.decoded_bytes,
        output: parsed.result.as_ref().map_or(0, Vec::len),
        held_peak: parsed.held_peak,
    }
}

pub fn phases(body: &Body, rounds: usize) -> Phases {
    if body.path == "login/top" || body.path == "friend/top" {
        stream_phases(body, rounds)
    } else {
        tree_phases(body, rounds)
    }
}

fn ms(d: Duration) -> String {
    format!("{:.2}", d.as_secs_f64() * 1000.0)
}

#[test]
fn phase_breakdown() {
    if !enabled() {
        println!("timing: skipped, FGA_CAPTURE_TIMING is not set");
        return;
    }
    let rounds = rounds();
    let battle_rows = std::env::var("FGA_CAPTURE_TIMING_BATTLE_ROWS")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(60);
    let mut bodies = probe_bodies(battle_rows);
    if let Some(samples) = std::env::var_os("FGA_CAPTURE_SAMPLES") {
        bodies.extend(local_largest(
            Path::new(&samples),
            &[
                "login/top",
                "friend/top",
                "battle/result",
                "home/top",
                "gamedata/top",
            ],
        ));
    }
    println!(
        "| Body | Payload | Decoded | Output | held_peak | decode | guard | text | lex+store | write | sum | whole parse min | whole parse median | lex only |"
    );
    println!("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|");
    for body in &bodies {
        let p = phases(body, rounds);
        let stage = |name: &str| {
            p.stages
                .iter()
                .find(|(n, _)| *n == name)
                .map_or("-".to_owned(), |(_, d)| ms(*d))
        };
        let sum: Duration = p.stages.iter().map(|(_, d)| *d).sum();
        println!(
            "| {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} | {} |",
            body.name,
            body.payload.len(),
            p.decoded,
            p.output,
            p.held_peak,
            stage("decode"),
            stage("guard"),
            stage("text"),
            stage("parse"),
            stage("write"),
            ms(sum),
            ms(p.whole),
            ms(p.median),
            ms(p.lex_only)
        );
    }
}
