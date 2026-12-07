// #924, docs/agents/rust-native.md

use std::path::Path;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Mutex, MutexGuard};
use std::time::{Duration, Instant};

use fga_sensing::Recognizer;
use fga_sensing::backend::{Backend, TractBackend, TractSettings};
use fga_sensing::ctc::Decoded;
use fga_sensing::image::GrayImage;
use fga_sensing::preprocess::{MAX_CROP_HEIGHT, MAX_CROP_WIDTH};
use fga_sensing::readers::bond::{self, BondRead};
use fga_sensing::readers::gift_count::GiftCount;
use fga_sensing::readers::np_level::NpLevel;
use fga_sensing::readers::np_turns::NpTurns;
use fga_sensing::readers::skill_level::{self, SkillLevel};
use fga_sensing::readers::support_score::SupportScore;
use fga_sensing::readers::weekly::{self, WeeklyRead};
use fga_sensing::stages::{LoadStages, ReadStages, Staged};

use super::ocr::{TRACT_THREADS_BUILT, json_string, tract_settings};
use crate::guard::lock_slot;
use crate::score_engine::{
    Engine, KOREAN_NOT_LOADED, ScoreModel, bond_wire, settings, skill_wire, weekly_wire,
};

pub type StagedTract = Staged<TractBackend>;
pub type StageEngine = Engine<StagedTract>;

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Pools {
    main: Vec<String>,
    korean: Vec<String>,
}

impl Pools {
    pub fn new(main: Vec<String>) -> Self {
        Pools {
            main,
            korean: Vec::new(),
        }
    }

    pub fn set_korean(&mut self, korean: Vec<String>) {
        self.korean = korean;
    }

    pub fn for_body(&self, body: Body) -> &[String] {
        if body.korean() {
            return &self.korean;
        }
        &self.main
    }
}

struct Loaded {
    engine: StageEngine,
    pools: Pools,
}

static SLOT: Mutex<Option<Loaded>> = Mutex::new(None);
static WIDTH: AtomicUsize = AtomicUsize::new(0);
static THREADS: AtomicUsize = AtomicUsize::new(0);

pub const STAGE_NOT_LOADED: &str = "no model is loaded; call ocrStageLoad first";
pub const POOL_THREAD_PREFIX: &str = "fga-tract-";

fn slot() -> MutexGuard<'static, Option<Loaded>> {
    lock_slot(&SLOT)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Body {
    Recognize,
    Score,
    NpLevel,
    SkillLevel(skill_level::Crop),
    NpTurns,
    Bond(bond::Crop),
    Weekly(weekly::Crop),
    GiftCount,
}

impl Body {
    pub fn from_codes(body: i32, crop: i32) -> Result<Self, String> {
        let unknown = |what: &str| format!("unknown {what} crop {crop}");
        Ok(match body {
            0 => Body::Recognize,
            1 => Body::Score,
            2 => Body::NpLevel,
            3 => Body::SkillLevel(skill_wire::crop_of(crop).ok_or_else(|| unknown("skill level"))?),
            4 => Body::NpTurns,
            5 => Body::Bond(bond_wire::crop_of(crop).ok_or_else(|| unknown("bond"))?),
            6 => Body::Weekly(weekly_wire::crop_of(crop).ok_or_else(|| unknown("weekly"))?),
            7 => Body::GiftCount,
            _ => return Err(format!("unknown body {body}")),
        })
    }

    pub fn name(self) -> String {
        match self {
            Body::Recognize => "recognize".to_owned(),
            Body::Score => "score".to_owned(),
            Body::NpLevel => "npLevel".to_owned(),
            Body::SkillLevel(crop) => format!("skillLevel.{}", crop.name()),
            Body::NpTurns => "npTurns".to_owned(),
            Body::Bond(crop) => format!("bond.{}", crop.name()),
            Body::Weekly(crop) => format!("weekly.{}", crop.name()),
            Body::GiftCount => "giftCount".to_owned(),
        }
    }

    pub fn korean(self) -> bool {
        matches!(self, Body::Weekly(crop) if crop.is_korean())
    }
}

enum Answer {
    Recognized(Decoded),
    Score(SupportScore),
    NpLevel(NpLevel),
    SkillLevel(SkillLevel),
    NpTurns(NpTurns),
    Bond(BondRead),
    Weekly(WeeklyRead),
    GiftCount(GiftCount),
}

impl Answer {
    fn text(&self) -> &str {
        match self {
            Answer::Recognized(read) => &read.text,
            Answer::Score(read) => &read.observation.text,
            Answer::NpLevel(read) => &read.observation.text,
            Answer::SkillLevel(read) => &read.observation.text,
            Answer::NpTurns(read) => &read.observation.text,
            Answer::Bond(read) => &read.observation.text,
            Answer::Weekly(read) => &read.observation.text,
            Answer::GiftCount(read) => &read.observation.text,
        }
    }

    fn summary(&self) -> String {
        match self {
            Answer::Recognized(read) => format!("{}", read.confidence),
            Answer::Score(read) => format!("{:?} {:?}", read.class, read.grand),
            Answer::NpLevel(read) => format!("{:?}", read.level),
            Answer::SkillLevel(read) => format!("{:?}", read.level),
            Answer::NpTurns(read) => format!("{:?}", read.turns),
            Answer::Bond(read) => format!("{:?}", read.value),
            Answer::Weekly(read) => format!("{:?}", read.value),
            Answer::GiftCount(read) => format!("{:?}", read.count),
        }
    }

    fn whole(&self) -> String {
        match self {
            Answer::Recognized(read) => format!("{read:?}"),
            Answer::Score(read) => format!("{read:?}"),
            Answer::NpLevel(read) => format!("{read:?}"),
            Answer::SkillLevel(read) => format!("{read:?}"),
            Answer::NpTurns(read) => format!("{read:?}"),
            Answer::Bond(read) => format!("{read:?}"),
            Answer::Weekly(read) => format!("{read:?}"),
            Answer::GiftCount(read) => format!("{read:?}"),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct StageRead {
    pub body: Body,
    pub text: String,
    pub summary: String,
    pub whole: String,
    pub total: Duration,
    pub allowed: Option<Duration>,
    pub stages: Option<ReadStages>,
    pub recognitions: u32,
}

impl StageRead {
    pub fn rest(&self) -> Duration {
        let covered =
            self.allowed.unwrap_or_default() + self.stages.map_or(Duration::ZERO, |s| s.sum());
        self.total.saturating_sub(covered)
    }
}

fn staged_recognizer(path: &Path) -> Result<Recognizer<StagedTract>, String> {
    let settings = stage_settings();
    let backend = Staged::load_tract(path, settings).map_err(|e| e.to_string())?;
    Recognizer::new(backend).map_err(|e| e.to_string())
}

fn stage_settings() -> TractSettings {
    let product = settings();
    let chosen = |value: usize, fallback: usize| if value == 0 { fallback } else { value };
    TractSettings {
        min_width: chosen(WIDTH.load(Ordering::SeqCst), product.min_width),
        threads: chosen(THREADS.load(Ordering::SeqCst), product.threads),
    }
}

pub fn load_engine(model_path: &Path, settings: TractSettings) -> Result<StageEngine, String> {
    WIDTH.store(settings.min_width, Ordering::SeqCst);
    THREADS.store(settings.threads, Ordering::SeqCst);
    let main = staged_recognizer(model_path)?;
    Ok(Engine::new(main, staged_recognizer))
}

fn run<B: Backend + Send>(
    engine: &mut Engine<B>,
    body: Body,
    crop: &GrayImage,
    allowed: &str,
) -> Result<Answer, String> {
    Ok(match body {
        Body::Recognize => {
            let recognizer = engine.recognizer_mut(false).ok_or(STAGE_NOT_LOADED)?;
            let set = if allowed.is_empty() {
                None
            } else {
                Some(recognizer.allowed_set(allowed).map_err(|e| e.to_string())?)
            };
            Answer::Recognized(
                recognizer
                    .recognize(crop, set.as_ref())
                    .map_err(|e| e.to_string())?,
            )
        }
        Body::Score => Answer::Score(engine.read(crop)?),
        Body::NpLevel => Answer::NpLevel(engine.read_np_level(crop)?),
        Body::SkillLevel(kind) => Answer::SkillLevel(engine.read_skill_level(crop, kind)?),
        Body::NpTurns => Answer::NpTurns(engine.read_np_turns(crop)?),
        Body::Bond(kind) => Answer::Bond(engine.read_bond(crop, kind)?),
        Body::Weekly(kind) => Answer::Weekly(engine.read_weekly(crop, kind)?),
        Body::GiftCount => Answer::GiftCount(engine.read_gift_count(crop)?),
    })
}

pub fn whole_answer<B: Backend + Send>(
    engine: &mut Engine<B>,
    body: Body,
    crop: &GrayImage,
    allowed: &str,
) -> Result<String, String> {
    run(engine, body, crop, allowed).map(|answer| answer.whole())
}

pub fn read_body(
    engine: &mut StageEngine,
    body: Body,
    crop: &GrayImage,
    allowed: &str,
) -> Result<StageRead, String> {
    let korean = body.korean();
    engine
        .recognizer(korean)
        .ok_or(KOREAN_NOT_LOADED)?
        .backend()
        .clock()
        .clear();
    let started = Instant::now();
    let answer = run(engine, body, crop, allowed);
    let total = started.elapsed();
    let answer = answer?;
    let clock = engine
        .recognizer(korean)
        .ok_or(KOREAN_NOT_LOADED)?
        .backend()
        .clock();
    Ok(StageRead {
        body,
        text: answer.text().to_owned(),
        summary: answer.summary(),
        whole: answer.whole(),
        total,
        allowed: clock.allowed(),
        stages: clock.read(),
        recognitions: clock.recognitions(),
    })
}

pub fn korean_load_stages(engine: &StageEngine) -> Option<LoadStages> {
    engine.recognizer(true)?.backend().clock().load()
}

pub fn main_load_stages(engine: &StageEngine) -> Option<LoadStages> {
    engine.recognizer(false)?.backend().clock().load()
}

pub fn ocr_stage_load(model_path: &str, min_width: i32, threads: i32) -> Result<String, String> {
    let settings = tract_settings(min_width, threads)?;
    let mut slot = slot();
    *slot = None;
    let before = pool_dirs();
    let started = Instant::now();
    let engine = load_engine(Path::new(model_path), settings)?;
    let load = started.elapsed();
    let pool = new_dirs(&before, pool_dirs());
    let main = engine.recognizer(false).ok_or(STAGE_NOT_LOADED)?;
    let json = format!(
        "{{\"loadUs\":{},\"stages\":{},\"classes\":{},\"minWidth\":{},\"threads\":{},\
         \"threadsBuilt\":{TRACT_THREADS_BUILT},\"poolThreads\":{},\"cpu\":{},\"cores\":{}}}",
        load.as_micros(),
        load_stages_json(main_load_stages(&engine)),
        main.characters().class_count(),
        main.min_width(),
        main.backend().inner().threads(),
        pool.len(),
        number(sample_thread(CALLER).cpu),
        cores_json(),
    );
    *slot = Some(Loaded {
        engine,
        pools: Pools::new(pool),
    });
    Ok(json)
}

pub fn ocr_stage_load_korean(model_path: &str) -> Result<String, String> {
    let mut slot = slot();
    let loaded = slot.as_mut().ok_or(STAGE_NOT_LOADED)?;
    let before = pool_dirs();
    let started = Instant::now();
    loaded.engine.load_korean(Path::new(model_path))?;
    let load = started.elapsed();
    let added = new_dirs(&before, pool_dirs());
    let pool_threads = added.len();
    loaded.pools.set_korean(added);
    let korean = loaded.engine.recognizer(true).ok_or(KOREAN_NOT_LOADED)?;
    Ok(format!(
        "{{\"loadUs\":{},\"stages\":{},\"classes\":{},\"minWidth\":{},\"threads\":{},\
         \"poolThreads\":{pool_threads}}}",
        load.as_micros(),
        load_stages_json(korean_load_stages(&loaded.engine)),
        korean.characters().class_count(),
        korean.min_width(),
        korean.backend().inner().threads(),
    ))
}

fn bounded(width: i32, height: i32) -> Result<(), String> {
    let fits = |value: i32, max: usize| usize::try_from(value).is_ok_and(|v| v <= max);
    if fits(width, MAX_CROP_WIDTH) && fits(height, MAX_CROP_HEIGHT) {
        Ok(())
    } else {
        Err(format!(
            "invalid crop size {width}x{height}: at most {MAX_CROP_WIDTH}x{MAX_CROP_HEIGHT}"
        ))
    }
}

pub fn check_read_arguments(width: i32, height: i32, body: i32, crop: i32) -> Result<Body, String> {
    bounded(width, height)?;
    Body::from_codes(body, crop)
}

pub fn check_pixel_length(length: i32, width: i32, height: i32) -> Result<(), String> {
    let size = |value: i32| usize::try_from(value).ok();
    let expected = size(width)
        .zip(size(height))
        .and_then(|(w, h)| w.checked_mul(h));
    if expected.is_none() || size(length) != expected {
        return Err(format!(
            "pixels: array of {length} bytes, expected {width}x{height}"
        ));
    }
    Ok(())
}

pub fn ocr_stage_read(
    entered: Instant,
    pixels: Vec<u8>,
    width: i32,
    height: i32,
    body: Body,
    allowed: &str,
) -> Result<String, String> {
    bounded(width, height)?;
    let crop = super::ocr::crop_from(pixels, width, height)?;
    let mut slot = slot();
    let loaded = slot.as_mut().ok_or(STAGE_NOT_LOADED)?;
    let ready = entered.elapsed();
    let sampling = Instant::now();
    let pool = loaded.pools.for_body(body);
    let pool_before = sample_pool(pool);
    let caller_before = sample_thread(CALLER);
    let mut sampled = sampling.elapsed();
    let read = read_body(&mut loaded.engine, body, &crop, allowed)?;
    let sampling = Instant::now();
    let caller_after = sample_thread(CALLER);
    let pool_after = sample_pool(pool);
    sampled += sampling.elapsed();
    let call = Call {
        ready,
        sampled,
        whole: entered.elapsed(),
    };
    Ok(read_json(
        &read,
        &call,
        &caller_before,
        &caller_after,
        &pool_before,
        &pool_after,
    ))
}

pub fn ocr_stage_unload() -> Result<String, String> {
    let dropped = slot().take().is_some();
    Ok(format!("{{\"dropped\":{dropped}}}"))
}

const CALLER: &str = "/proc/thread-self";

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ThreadSample {
    pub cpu: Option<u32>,
    pub run_ns: Option<u64>,
    pub wait_ns: Option<u64>,
}

pub fn processor_field(stat: &str) -> Option<u32> {
    let close = stat.rfind(')')?;
    stat.get(close + 1..)?
        .split_whitespace()
        .nth(36)?
        .parse()
        .ok()
}

pub fn schedstat_fields(text: &str) -> Option<(u64, u64)> {
    let mut fields = text.split_whitespace().map(str::parse::<u64>);
    match (fields.next(), fields.next()) {
        (Some(Ok(run)), Some(Ok(wait))) => Some((run, wait)),
        _ => None,
    }
}

pub fn sample_thread(dir: &str) -> ThreadSample {
    let read = |name: &str| std::fs::read_to_string(format!("{dir}/{name}")).ok();
    let sched = read("schedstat").as_deref().and_then(schedstat_fields);
    ThreadSample {
        cpu: read("stat").as_deref().and_then(processor_field),
        run_ns: sched.map(|(run, _)| run),
        wait_ns: sched.map(|(_, wait)| wait),
    }
}

pub fn pool_dirs() -> Vec<String> {
    let Ok(entries) = std::fs::read_dir("/proc/self/task") else {
        return Vec::new();
    };
    let mut found: Vec<String> = entries
        .filter_map(Result::ok)
        .filter_map(|entry| {
            let dir = entry.path();
            let comm = std::fs::read_to_string(dir.join("comm")).ok()?;
            comm.trim()
                .starts_with(POOL_THREAD_PREFIX)
                .then(|| dir.to_string_lossy().into_owned())
        })
        .collect();
    found.sort();
    found
}

pub fn new_dirs(before: &[String], after: Vec<String>) -> Vec<String> {
    after
        .into_iter()
        .filter(|dir| !before.contains(dir))
        .collect()
}

pub fn sample_pool(dirs: &[String]) -> Vec<(String, ThreadSample)> {
    dirs.iter()
        .map(|dir| (dir.clone(), sample_thread(dir)))
        .collect()
}

fn number<T: std::fmt::Display>(value: Option<T>) -> String {
    value.map_or("null".to_owned(), |v| v.to_string())
}

fn micros(value: Option<Duration>) -> String {
    number(value.map(|d| d.as_micros()))
}

fn delta(before: Option<u64>, after: Option<u64>) -> Option<u64> {
    after?.checked_sub(before?)
}

fn pool_delta(
    before: &[(String, ThreadSample)],
    after: &[(String, ThreadSample)],
    field: fn(&ThreadSample) -> Option<u64>,
) -> Option<u64> {
    if after.is_empty() {
        return None;
    }
    after.iter().try_fold(0u64, |sum, (name, sample)| {
        let earlier = before.iter().find(|(n, _)| n == name)?;
        sum.checked_add(delta(field(&earlier.1), field(sample))?)
    })
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Call {
    pub ready: Duration,
    pub sampled: Duration,
    pub whole: Duration,
}

pub fn read_json(
    read: &StageRead,
    call: &Call,
    caller_before: &ThreadSample,
    caller_after: &ThreadSample,
    pool_before: &[(String, ThreadSample)],
    pool_after: &[(String, ThreadSample)],
) -> String {
    let stage = |pick: fn(&ReadStages) -> Duration| micros(read.stages.as_ref().map(pick));
    let pool_cpus: Vec<String> = pool_after
        .iter()
        .map(|(_, sample)| number(sample.cpu))
        .collect();
    let to_us = |ns: Option<u64>| number(ns.map(|n| n / 1000));
    format!(
        "{{\"body\":{},\"text\":{},\"answer\":{},\"recognitions\":{},\
         \"us\":{{\"total\":{},\"allowed\":{},\"prepare\":{},\"input\":{},\"inference\":{},\
         \"output\":{},\"check\":{},\"outputFree\":{},\"decode\":{},\"free\":{},\"rest\":{}}},\
         \"callUs\":{},\"readyUs\":{},\"sampleUs\":{},\
         \"cpu\":{{\"start\":{},\"end\":{},\"pool\":[{}]}},\
         \"sched\":{{\"callerRunUs\":{},\"callerWaitUs\":{},\"poolRunUs\":{},\"poolWaitUs\":{}}}}}",
        json_string(&read.body.name()),
        json_string(&read.text),
        json_string(&read.summary),
        read.recognitions,
        read.total.as_micros(),
        micros(read.allowed),
        stage(|s| s.prepare),
        stage(|s| s.input),
        stage(|s| s.inference),
        stage(|s| s.output),
        stage(|s| s.check),
        stage(|s| s.output_free),
        stage(|s| s.decode),
        stage(|s| s.free),
        read.rest().as_micros(),
        call.whole.as_micros(),
        call.ready.as_micros(),
        call.sampled.as_micros(),
        number(caller_before.cpu),
        number(caller_after.cpu),
        pool_cpus.join(","),
        to_us(delta(caller_before.run_ns, caller_after.run_ns)),
        to_us(delta(caller_before.wait_ns, caller_after.wait_ns)),
        to_us(pool_delta(pool_before, pool_after, |s| s.run_ns)),
        to_us(pool_delta(pool_before, pool_after, |s| s.wait_ns)),
    )
}

pub fn load_stages_json(stages: Option<LoadStages>) -> String {
    match stages {
        Some(s) => format!(
            "{{\"parseUs\":{},\"analyseUs\":{},\"planUs\":{},\"finishUs\":{}}}",
            s.parse.as_micros(),
            s.analyse.as_micros(),
            s.plan.as_micros(),
            s.finish.as_micros()
        ),
        None => "null".to_owned(),
    }
}

pub fn cores_json() -> String {
    let base = Path::new("/sys/devices/system/cpu");
    let Ok(entries) = std::fs::read_dir(base) else {
        return "[]".to_owned();
    };
    let mut cores: Vec<u32> = entries
        .filter_map(Result::ok)
        .filter_map(|entry| {
            entry
                .file_name()
                .to_str()?
                .strip_prefix("cpu")?
                .parse()
                .ok()
        })
        .collect();
    cores.sort_unstable();
    let read = |core: u32, name: &str| {
        std::fs::read_to_string(base.join(format!("cpu{core}")).join(name))
            .ok()
            .and_then(|text| text.trim().parse::<u64>().ok())
    };
    let rows: Vec<String> = cores
        .iter()
        .map(|&core| {
            format!(
                "{{\"cpu\":{core},\"maxFreqKhz\":{},\"capacity\":{}}}",
                number(read(core, "cpufreq/cpuinfo_max_freq")),
                number(read(core, "cpu_capacity"))
            )
        })
        .collect();
    format!("[{}]", rows.join(","))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::run_guarded;
    use serde_json::Value;

    fn json(text: &str) -> Value {
        serde_json::from_str(text).unwrap()
    }

    #[test]
    fn every_body_code_maps_to_its_reader() {
        assert_eq!(Body::from_codes(0, -1), Ok(Body::Recognize));
        assert_eq!(Body::from_codes(1, 9), Ok(Body::Score));
        assert_eq!(Body::from_codes(2, 0), Ok(Body::NpLevel));
        assert_eq!(
            Body::from_codes(3, 4),
            Ok(Body::SkillLevel(skill_level::Crop::SkillPanel))
        );
        assert_eq!(Body::from_codes(4, 0), Ok(Body::NpTurns));
        assert_eq!(Body::from_codes(5, 1), Ok(Body::Bond(bond::Crop::Level)));
        assert_eq!(
            Body::from_codes(6, 4),
            Ok(Body::Weekly(weekly::Crop::KrName))
        );
        assert_eq!(Body::from_codes(7, 0), Ok(Body::GiftCount));
    }

    #[test]
    fn unknown_codes_are_errors() {
        assert_eq!(Body::from_codes(8, 0), Err("unknown body 8".to_owned()));
        assert_eq!(Body::from_codes(-1, 0), Err("unknown body -1".to_owned()));
        assert_eq!(
            Body::from_codes(3, 99),
            Err("unknown skill level crop 99".to_owned())
        );
        assert_eq!(
            Body::from_codes(5, 2),
            Err("unknown bond crop 2".to_owned())
        );
        assert_eq!(
            Body::from_codes(6, -3),
            Err("unknown weekly crop -3".to_owned())
        );
    }

    #[test]
    fn only_the_korean_weekly_kinds_are_korean() {
        for crop in weekly::Crop::ALL {
            assert_eq!(Body::Weekly(crop).korean(), crop.is_korean(), "{crop:?}");
        }
        assert!(!Body::Score.korean());
        assert!(!Body::Recognize.korean());
    }

    #[test]
    fn the_processor_is_field_39_after_the_last_parenthesis() {
        let mut fields: Vec<String> = (3..=52).map(|n| n.to_string()).collect();
        fields[36] = "6".to_owned();
        let stat = format!("4321 (a) b (c)) {}", fields.join(" "));
        assert_eq!(processor_field(&stat), Some(6));
        assert_eq!(processor_field("4321 (comm) S 1 2"), None);
        assert_eq!(processor_field("no parenthesis"), None);
    }

    #[test]
    fn schedstat_gives_run_and_wait() {
        assert_eq!(schedstat_fields("123 456 7\n"), Some((123, 456)));
        assert_eq!(schedstat_fields("123"), None);
        assert_eq!(schedstat_fields("x 1 2"), None);
    }

    #[test]
    fn the_pool_delta_needs_every_thread_in_both_samples() {
        let sample = |run| ThreadSample {
            cpu: Some(1),
            run_ns: Some(run),
            wait_ns: None,
        };
        let before = vec![("/proc/self/task/101".to_owned(), sample(10))];
        let after = vec![
            ("/proc/self/task/101".to_owned(), sample(30)),
            ("/proc/self/task/102".to_owned(), sample(5)),
        ];
        assert_eq!(pool_delta(&before, &after, |s| s.run_ns), None);
        assert_eq!(pool_delta(&before, &after[..1], |s| s.run_ns), Some(20));
        assert_eq!(pool_delta(&before, &after[..1], |s| s.wait_ns), None);
        assert_eq!(pool_delta(&before, &[], |s| s.run_ns), None);
    }

    #[test]
    fn a_read_samples_only_the_pool_of_the_model_it_reads_on() {
        let main = vec!["/proc/self/task/7".to_owned()];
        let korean = vec!["/proc/self/task/9".to_owned()];
        let mut pools = Pools::new(main.clone());
        assert!(
            pools
                .for_body(Body::Weekly(weekly::Crop::KrName))
                .is_empty()
        );
        pools.set_korean(korean.clone());
        assert_eq!(pools.for_body(Body::Score), main.as_slice());
        assert_eq!(pools.for_body(Body::Recognize), main.as_slice());
        for crop in weekly::Crop::ALL {
            let expected = if crop.is_korean() { &korean } else { &main };
            assert_eq!(
                pools.for_body(Body::Weekly(crop)),
                expected.as_slice(),
                "{crop:?}"
            );
        }
    }

    #[test]
    fn the_pixel_count_is_checked_before_the_copy() {
        assert_eq!(check_pixel_length(6, 3, 2), Ok(()));
        for (length, w, h) in [
            (5, 3, 2),
            (7, 3, 2),
            (i32::MAX, 3, 2),
            (-1, 3, 2),
            (0, -1, 0),
            (6, -3, -2),
        ] {
            assert_eq!(
                check_pixel_length(length, w, h),
                Err(format!("pixels: array of {length} bytes, expected {w}x{h}")),
                "{length} {w}x{h}"
            );
        }
    }

    #[test]
    fn only_threads_new_since_the_load_are_the_pool() {
        let before = vec!["/proc/self/task/7".to_owned()];
        let after = vec![
            "/proc/self/task/7".to_owned(),
            "/proc/self/task/9".to_owned(),
        ];
        assert_eq!(
            new_dirs(&before, after),
            vec!["/proc/self/task/9".to_owned()]
        );
        assert!(new_dirs(&before, before.clone()).is_empty());
    }

    fn read(stages: Option<ReadStages>) -> StageRead {
        StageRead {
            body: Body::Bond(bond::Crop::Gain),
            text: "+1\"2".to_owned(),
            summary: "Gain".to_owned(),
            whole: String::new(),
            total: Duration::from_micros(30_000),
            allowed: Some(Duration::from_micros(100)),
            stages,
            recognitions: 1,
        }
    }

    fn stages() -> ReadStages {
        let us = Duration::from_micros;
        ReadStages {
            prepare: us(1000),
            input: us(10),
            inference: us(25_000),
            output: us(400),
            check: us(300),
            output_free: us(20),
            decode: us(600),
            free: us(30),
        }
    }

    #[test]
    fn a_read_reply_names_every_stage() {
        let caller = ThreadSample {
            cpu: Some(3),
            run_ns: Some(1_000_000),
            wait_ns: Some(0),
        };
        let later = ThreadSample {
            cpu: Some(4),
            run_ns: Some(26_000_000),
            wait_ns: Some(5_000),
        };
        let pool = vec![("/proc/self/task/101".to_owned(), caller)];
        let call = Call {
            ready: Duration::from_micros(200),
            sampled: Duration::from_micros(50),
            whole: Duration::from_micros(31_000),
        };
        let value = json(&read_json(
            &read(Some(stages())),
            &call,
            &caller,
            &later,
            &pool,
            &pool,
        ));
        assert_eq!(value["body"], "bond.gain");
        assert_eq!(value["text"], "+1\"2");
        let us = &value["us"];
        for (key, expected) in [
            ("total", 30_000),
            ("allowed", 100),
            ("prepare", 1000),
            ("input", 10),
            ("inference", 25_000),
            ("output", 400),
            ("check", 300),
            ("outputFree", 20),
            ("decode", 600),
            ("free", 30),
            ("rest", 2540),
        ] {
            assert_eq!(us[key], expected, "{key}");
        }
        assert_eq!(us.as_object().unwrap().len(), 11);
        assert_eq!(value["callUs"], 31_000);
        assert_eq!(value["readyUs"], 200);
        assert_eq!(value["sampleUs"], 50);
        assert_eq!(value["cpu"]["start"], 3);
        assert_eq!(value["cpu"]["end"], 4);
        assert_eq!(value["cpu"]["pool"], serde_json::json!([3]));
        assert_eq!(value["sched"]["callerRunUs"], 25_000);
        assert_eq!(value["sched"]["callerWaitUs"], 5);
        assert_eq!(value["sched"]["poolRunUs"], 0);
    }

    #[test]
    fn a_read_without_a_model_run_has_null_stages() {
        let empty = ThreadSample::default();
        let value = json(&read_json(
            &read(None),
            &Call::default(),
            &empty,
            &empty,
            &[],
            &[],
        ));
        assert!(value["us"]["inference"].is_null());
        assert_eq!(value["us"]["rest"], 29_900);
        assert!(value["cpu"]["start"].is_null());
        assert!(value["sched"]["poolRunUs"].is_null());
    }

    #[test]
    fn load_stages_are_listed_or_null() {
        assert_eq!(load_stages_json(None), "null");
        let us = Duration::from_micros;
        let value = json(&load_stages_json(Some(LoadStages {
            parse: us(1),
            analyse: us(2),
            plan: us(3),
            finish: us(4),
        })));
        assert_eq!(value["planUs"], 3);
        assert_eq!(value.as_object().unwrap().len(), 4);
    }

    #[test]
    fn cores_are_a_json_list() {
        assert!(json(&cores_json()).is_array());
    }

    #[test]
    fn a_read_before_load_is_an_error() {
        let text =
            run_guarded(|| ocr_stage_read(Instant::now(), vec![0; 6], 3, 2, Body::Score, ""));
        assert_eq!(text, format!("ERR: {STAGE_NOT_LOADED}"));
        let text = run_guarded(|| ocr_stage_load_korean("no/such/model.onnx"));
        assert_eq!(text, format!("ERR: {STAGE_NOT_LOADED}"));
    }

    #[test]
    fn the_size_is_bounded_before_the_lock() {
        for (w, h) in [(-1, 30), (60, -1), (2049, 30), (60, 257)] {
            let text = run_guarded(|| check_read_arguments(w, h, 1, 0).map(|_| String::new()));
            assert!(
                text.starts_with("ERR: invalid crop size"),
                "{w}x{h}: {text}"
            );
            let text =
                run_guarded(|| ocr_stage_read(Instant::now(), vec![], w, h, Body::Score, ""));
            assert!(
                text.starts_with("ERR: invalid crop size"),
                "{w}x{h}: {text}"
            );
        }
        assert_eq!(check_read_arguments(60, 30, 1, 0), Ok(Body::Score));
    }

    #[test]
    fn a_missing_model_is_an_error_and_leaves_nothing_loaded() {
        let text = run_guarded(|| ocr_stage_load("no/such/model.onnx", 320, 1));
        assert!(text.starts_with("ERR: inference backend: "), "{text}");
        let text = run_guarded(|| ocr_stage_load("no/such/model.onnx", 7, 1));
        assert_eq!(text, "ERR: minimum model width 7 is not in 8..=4096");
        assert_eq!(run_guarded(ocr_stage_unload), "OK: {\"dropped\":false}");
    }

    #[cfg(target_os = "linux")]
    #[test]
    fn the_calling_thread_has_a_processor() {
        assert!(sample_thread(CALLER).cpu.is_some());
    }

    #[test]
    fn the_rest_never_goes_below_zero() {
        let mut short = read(Some(stages()));
        short.total = Duration::from_micros(5);
        assert_eq!(short.rest(), Duration::ZERO);
    }
}
