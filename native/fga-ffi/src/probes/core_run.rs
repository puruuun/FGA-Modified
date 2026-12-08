// #924, docs/agents/rust-native.md

use std::collections::BTreeMap;
use std::path::Path;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Condvar, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant};

use fga_sensing::Recognizer;
use fga_sensing::backend::{TractBackend, TractSettings};
use fga_sensing::image::GrayImage;

use super::affinity::{self, MaskOps, Os, OsError, PinRecord, PinSet};
use super::cores::{
    FastSet, FreqSampler, Pin, Plan, Survey, delta, delta_sum, error_json, fast_json, freq_of,
    histogram_json, list_json, median, optional_list, plan, spread_json, tid_of,
};
use super::ocr::{json_string, memory_status, tract_settings};
use super::stages::{ThreadSample, new_dirs, pool_dirs, sample_thread};

const MODEL_WIDTH: i32 = 320;
const CALLER: &str = "/proc/thread-self";
const WORKER_PREFIX: &str = "fga-core-";

pub fn ocr_core_survey() -> Result<String, String> {
    let survey = Survey::read();
    let tid = affinity::current_tid();
    Ok(format!(
        "{{\"survey\":{},\"callerTid\":{tid},\"callerAffinity\":{}}}",
        survey.json(),
        mask_json(&Os.get(tid))
    ))
}

pub trait CropReader {
    fn read(&mut self, crop: &GrayImage) -> Result<String, String>;

    fn plan_lookup(&self) -> Option<Duration> {
        None
    }
}

impl CropReader for Recognizer<TractBackend> {
    fn read(&mut self, crop: &GrayImage) -> Result<String, String> {
        self.recognize(crop, None)
            .map(|decoded| decoded.text)
            .map_err(|e| e.to_string())
    }
}

pub(super) struct Lane<R> {
    pub(super) reader: R,
    pub(super) pool: Vec<String>,
}

pub(super) struct Load {
    pub(super) micros: u128,
    pub(super) pool_threads: usize,
    pub(super) memory_before: String,
    pub(super) memory_after: String,
    pub(super) sample_us: Option<u128>,
}

pub(super) fn memory_json() -> String {
    memory_status().unwrap_or_else(|e| error_json(&e))
}

const POOL_WAIT: Duration = Duration::from_millis(500);
const POOL_POLL: Duration = Duration::from_millis(2);
const POOL_READABLE: bool = cfg!(any(target_os = "android", target_os = "linux"));

fn wait_for_pool(
    expected: usize,
    limit: Duration,
    mut scan: impl FnMut() -> Vec<String>,
) -> Result<Vec<String>, String> {
    if expected == 0 {
        return Ok(Vec::new());
    }
    let started = Instant::now();
    loop {
        let found = scan();
        if found.len() == expected {
            return Ok(found);
        }
        if found.len() > expected {
            return Err(format!(
                "found {}, expected {expected} tract pool threads",
                found.len()
            ));
        }
        if started.elapsed() >= limit {
            return Err(format!(
                "found {} of {expected} tract pool threads after {} ms",
                found.len(),
                limit.as_millis()
            ));
        }
        std::thread::sleep(POOL_POLL);
    }
}

fn load_lane(
    path: &Path,
    settings: TractSettings,
) -> Result<(Lane<Recognizer<TractBackend>>, Load), String> {
    let memory_before = memory_json();
    let before = pool_dirs();
    let started = Instant::now();
    let backend = TractBackend::load_file_with(path, settings).map_err(|e| e.to_string())?;
    let recognizer = Recognizer::new(backend)
        .and_then(|r| r.with_min_width(settings.min_width))
        .map_err(|e| e.to_string())?;
    let micros = started.elapsed().as_micros();
    let expected = if settings.threads > 1 && POOL_READABLE {
        settings.threads
    } else {
        0
    };
    let pool = wait_for_pool(expected, POOL_WAIT, || new_dirs(&before, pool_dirs()))?;
    let load = Load {
        micros,
        pool_threads: pool.len(),
        memory_before,
        memory_after: memory_json(),
        sample_us: None,
    };
    Ok((
        Lane {
            reader: recognizer,
            pool,
        },
        load,
    ))
}

pub(super) struct ReadRecord {
    index: usize,
    worker: usize,
    total: Duration,
    cpu_start: Option<u32>,
    cpu_end: Option<u32>,
    pool_cpus: Vec<Option<u32>>,
    start_freq: Option<u64>,
    caller_run: Option<u64>,
    caller_wait: Option<u64>,
    pool_run: Option<u64>,
    pool_wait: Option<u64>,
    plan_lookup: Option<Duration>,
    text: String,
}

pub(super) struct LaneResult {
    worker: usize,
    pins: Vec<PinRecord>,
    warmup: Option<(Duration, Option<u32>)>,
    reads: Vec<ReadRecord>,
    errors: Vec<String>,
    started: Option<Instant>,
    ended: Option<Instant>,
    sampling: Duration,
    freqs: Vec<Vec<u64>>,
    freq_errors: BTreeMap<u32, String>,
}

#[derive(Default)]
struct Gate {
    state: Mutex<(usize, bool)>,
    changed: Condvar,
}

impl Gate {
    fn lock(&self) -> MutexGuard<'_, (usize, bool)> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn arrive(&self) -> MutexGuard<'_, (usize, bool)> {
        let mut state = self.lock();
        state.0 += 1;
        self.changed.notify_all();
        state
    }

    fn arrive_and_wait(&self) {
        let mut state = self.arrive();
        while !state.1 {
            state = self
                .changed
                .wait(state)
                .unwrap_or_else(PoisonError::into_inner);
        }
    }

    fn open_when(&self, arrivals: usize) {
        let mut state = self.lock();
        while state.0 < arrivals {
            state = self
                .changed
                .wait(state)
                .unwrap_or_else(PoisonError::into_inner);
        }
        state.1 = true;
        self.changed.notify_all();
    }
}

struct Ticket<'a> {
    gate: &'a Gate,
    arrived: bool,
}

impl Ticket<'_> {
    fn arrive_and_wait(&mut self) {
        self.arrived = true;
        self.gate.arrive_and_wait();
    }
}

impl Drop for Ticket<'_> {
    fn drop(&mut self) {
        if !self.arrived {
            drop(self.gate.arrive());
        }
    }
}

struct Shared<'a, O: MaskOps> {
    crops: &'a [GrayImage],
    next: &'a AtomicUsize,
    start: Option<&'a Gate>,
    cores: &'a [u32],
    ops: &'a O,
}

fn sample_pool(pool: &[String]) -> Vec<ThreadSample> {
    pool.iter().map(|dir| sample_thread(dir)).collect()
}

fn pool_pairs(
    before: &[ThreadSample],
    after: &[ThreadSample],
    field: fn(&ThreadSample) -> Option<u64>,
) -> Option<u64> {
    let pairs: Vec<(Option<u64>, Option<u64>)> = before
        .iter()
        .zip(after)
        .map(|(b, a)| (field(b), field(a)))
        .collect();
    delta_sum(&pairs)
}

fn run_lane<R: CropReader, O: MaskOps>(
    worker: usize,
    lane: &mut Lane<R>,
    target: &[u32],
    shared: &Shared<'_, O>,
) -> LaneResult {
    let mut ticket = shared.start.map(|gate| Ticket {
        gate,
        arrived: false,
    });
    let mut result = LaneResult {
        worker,
        pins: Vec::new(),
        warmup: None,
        reads: Vec::new(),
        errors: Vec::new(),
        started: None,
        ended: None,
        sampling: Duration::ZERO,
        freqs: vec![Vec::new(); shared.cores.len()],
        freq_errors: BTreeMap::new(),
    };
    let mut pins = PinSet::new(shared.ops);
    if !target.is_empty() {
        let name = if shared.start.is_some() {
            format!("worker-{worker}")
        } else {
            "caller".to_owned()
        };
        pins.pin(name, affinity::current_tid(), target);
        for dir in &lane.pool {
            match tid_of(dir) {
                Some(tid) => pins.pin(dir.clone(), tid, target),
                None => result.errors.push(format!("no thread id in {dir}")),
            }
        }
    }
    let mut sampler = FreqSampler::new(shared.cores.to_vec());
    if let Some(first) = shared.crops.first() {
        let started = Instant::now();
        match lane.reader.read(first) {
            Ok(_) => {
                result.warmup = Some((started.elapsed(), sample_thread(CALLER).cpu));
            }
            Err(e) => result.errors.push(format!("warm-up: {e}")),
        }
    }
    if let Some(ticket) = ticket.as_mut() {
        ticket.arrive_and_wait();
    }
    result.started = Some(Instant::now());
    loop {
        let index = shared.next.fetch_add(1, Ordering::SeqCst);
        let Some(crop) = shared.crops.get(index) else {
            break;
        };
        let sampling = Instant::now();
        let freq_before = sampler.sample();
        let pool_before = sample_pool(&lane.pool);
        let caller_before = sample_thread(CALLER);
        result.sampling = result.sampling.saturating_add(sampling.elapsed());
        let started = Instant::now();
        let read = lane.reader.read(crop);
        let total = started.elapsed();
        let sampling = Instant::now();
        let plan_lookup = lane.reader.plan_lookup();
        let caller_after = sample_thread(CALLER);
        let pool_after = sample_pool(&lane.pool);
        let freq_after = sampler.sample();
        result.sampling = result.sampling.saturating_add(sampling.elapsed());
        for (column, (before, after)) in result
            .freqs
            .iter_mut()
            .zip(freq_before.iter().zip(&freq_after))
        {
            column.extend(before.iter().chain(after.iter()).copied());
        }
        let text = match read {
            Ok(text) => text,
            Err(e) => {
                result.errors.push(format!("crop {index}: {e}"));
                continue;
            }
        };
        result.reads.push(ReadRecord {
            index,
            worker,
            total,
            cpu_start: caller_before.cpu,
            cpu_end: caller_after.cpu,
            pool_cpus: pool_after.iter().map(|s| s.cpu).collect(),
            start_freq: freq_of(shared.cores, &freq_before, caller_before.cpu),
            caller_run: delta(caller_before.run_ns, caller_after.run_ns),
            caller_wait: delta(caller_before.wait_ns, caller_after.wait_ns),
            pool_run: pool_pairs(&pool_before, &pool_after, |s| s.run_ns),
            pool_wait: pool_pairs(&pool_before, &pool_after, |s| s.wait_ns),
            plan_lookup,
            text,
        });
    }
    result.ended = Some(Instant::now());
    result.pins = pins.finish();
    result
        .errors
        .extend(result.pins.iter().filter_map(PinRecord::pin_problem));
    result
        .errors
        .extend(result.pins.iter().filter_map(PinRecord::restore_problem));
    result.freq_errors = sampler.errors().clone();
    result
}

pub(super) fn run_lanes<R: CropReader + Send, O: MaskOps>(
    lanes: &mut [Lane<R>],
    plan: &Plan,
    crops: &[GrayImage],
    cores: &[u32],
    ops: &O,
) -> Vec<LaneResult> {
    let next = AtomicUsize::new(0);
    if let [lane] = lanes {
        let target = plan.targets.first().map(Vec::as_slice).unwrap_or(&[]);
        let shared = Shared {
            crops,
            next: &next,
            start: None,
            cores,
            ops,
        };
        return vec![run_lane(0, lane, target, &shared)];
    }
    let gate = Gate::default();
    let shared = Shared {
        crops,
        next: &next,
        start: Some(&gate),
        cores,
        ops,
    };
    std::thread::scope(|scope| {
        let mut handles = Vec::new();
        let mut failed = Vec::new();
        for (worker, lane) in lanes.iter_mut().enumerate() {
            let target = plan.targets.get(worker).cloned().unwrap_or_default();
            let shared = &shared;
            let spawned = std::thread::Builder::new()
                .name(format!("{WORKER_PREFIX}{worker}"))
                .spawn_scoped(scope, move || run_lane(worker, lane, &target, shared));
            match spawned {
                Ok(handle) => handles.push((worker, handle)),
                Err(e) => failed.push((worker, e.to_string())),
            }
        }
        if !failed.is_empty() {
            next.store(crops.len(), Ordering::SeqCst);
        }
        gate.open_when(handles.len());
        let mut results: Vec<LaneResult> = handles
            .into_iter()
            .map(|(worker, handle)| {
                handle
                    .join()
                    .unwrap_or_else(|_| failed_lane(worker, "the worker panicked"))
            })
            .collect();
        results.extend(
            failed
                .into_iter()
                .map(|(worker, e)| failed_lane(worker, &format!("the worker did not start: {e}"))),
        );
        results
    })
}

fn failed_lane(worker: usize, why: &str) -> LaneResult {
    LaneResult {
        worker,
        pins: Vec::new(),
        warmup: None,
        reads: Vec::new(),
        errors: vec![format!("worker {worker}: {why}")],
        started: None,
        ended: None,
        sampling: Duration::ZERO,
        freqs: Vec::new(),
        freq_errors: BTreeMap::new(),
    }
}

pub fn ocr_core_run(
    model_path: &str,
    crops: &[GrayImage],
    threads: i32,
    workers: i32,
    pin: i32,
) -> Result<String, String> {
    let settings = tract_settings(MODEL_WIDTH, threads)?;
    let pin = Pin::from_code(pin)?;
    let survey = Survey::read();
    let allowed = survey.allowed();
    let fast = survey.fast();
    let config = format!(
        "\"config\":{{\"threads\":{},\"workers\":{workers},\"pin\":{}}},\"allowed\":{},{}",
        settings.threads,
        json_string(pin.name()),
        optional_list(allowed.as_deref()),
        fast_json(&fast),
    );
    let plan = match plan(settings.threads, workers, pin, allowed.as_deref(), &fast)? {
        Ok(plan) => plan,
        Err(reason) => {
            return Ok(format!(
                "{{{config},\"applicable\":false,\"reason\":{}}}",
                json_string(&reason)
            ));
        }
    };
    let mut lanes = Vec::with_capacity(plan.workers);
    let mut loads = Vec::with_capacity(plan.workers);
    for _ in 0..plan.workers {
        let (lane, load) = load_lane(Path::new(model_path), settings)?;
        lanes.push(lane);
        loads.push(load);
    }
    let cores = survey.cpus();
    let results = run_lanes(&mut lanes, &plan, crops, &cores, &Os);
    let memory_after_reads = memory_json();
    drop(lanes);
    let memory_after_unload = memory_json();
    Ok(report(
        &config,
        &plan,
        &fast,
        crops.len(),
        &loads,
        &results,
        &cores,
        &memory_after_reads,
        &memory_after_unload,
        &[],
    ))
}

fn plan_lookup_json(lookups: &[Duration]) -> String {
    let mut nanos: Vec<u128> = lookups.iter().map(Duration::as_nanos).collect();
    if nanos.is_empty() {
        return String::new();
    }
    nanos.sort_unstable();
    let us = |ns: Option<&u128>| {
        ns.map_or("null".to_owned(), |&ns| {
            format!("{:.3}", ns as f64 / 1000.0)
        })
    };
    format!(
        "\"planLookupUs\":{{\"reads\":{},\"min\":{},\"median\":{},\"max\":{}}},",
        nanos.len(),
        us(nanos.first()),
        us(nanos.get((nanos.len() - 1) / 2)),
        us(nanos.last())
    )
}

fn mask_json(mask: &Result<Vec<u32>, OsError>) -> String {
    match mask {
        Ok(cpus) => list_json(cpus),
        Err(e) => os_error_json(e),
    }
}

fn os_error_json(error: &OsError) -> String {
    format!(
        "{{\"errno\":{},\"error\":{}}}",
        error.errno.map_or("null".to_owned(), |n| n.to_string()),
        json_string(&error.message)
    )
}

fn done_json(result: &Result<(), OsError>) -> String {
    match result {
        Ok(()) => "\"ok\"".to_owned(),
        Err(e) => os_error_json(e),
    }
}

fn pin_json(record: &PinRecord) -> String {
    format!(
        "{{\"thread\":{},\"tid\":{},\"requested\":{},\"original\":{},\"set\":{},\"readBack\":{},\
         \"held\":{},\"restored\":{},\"afterRestore\":{}}}",
        json_string(&record.thread),
        record.tid,
        list_json(&record.requested),
        mask_json(&record.original),
        done_json(&record.set),
        mask_json(&record.read_back),
        record.held(),
        record
            .restored
            .as_ref()
            .map_or("null".to_owned(), done_json),
        record
            .after_restore
            .as_ref()
            .map_or("null".to_owned(), mask_json),
    )
}

fn number<T: std::fmt::Display>(value: Option<T>) -> String {
    value.map_or("null".to_owned(), |v| v.to_string())
}

fn micros(duration: Duration) -> u64 {
    u64::try_from(duration.as_micros()).unwrap_or(u64::MAX)
}

fn sched_json(reads: &[&ReadRecord], field: fn(&ReadRecord) -> Option<u64>) -> String {
    let values: Vec<u64> = reads
        .iter()
        .filter_map(|r| field(r))
        .map(|ns| ns / 1000)
        .collect();
    format!(
        "{{\"reads\":{},\"sumUs\":{},\"spread\":{}}}",
        values.len(),
        values.iter().fold(0u64, |sum, &v| sum.saturating_add(v)),
        spread_json(&values)
    )
}

#[allow(clippy::too_many_arguments)]
pub(super) fn report(
    config: &str,
    plan: &Plan,
    fast: &Result<FastSet, String>,
    crops: usize,
    loads: &[Load],
    results: &[LaneResult],
    cores: &[u32],
    memory_after_reads: &str,
    memory_after_unload: &str,
    extra_errors: &[String],
) -> String {
    let mut reads: Vec<&ReadRecord> = results.iter().flat_map(|r| &r.reads).collect();
    reads.sort_by_key(|r| r.index);
    let errors: Vec<String> = results
        .iter()
        .flat_map(|r| r.errors.iter())
        .chain(extra_errors)
        .map(|e| json_string(e))
        .collect();
    let started = results.iter().filter_map(|r| r.started).min();
    let ended = results.iter().filter_map(|r| r.ended).max();
    let wall = started
        .zip(ended)
        .map(|(s, e)| e.saturating_duration_since(s));
    let per_second = wall
        .filter(|w| !w.is_zero())
        .map(|w| reads.len() as f64 / w.as_secs_f64());
    let totals: Vec<u64> = reads.iter().map(|r| micros(r.total)).collect();
    let loads_json: Vec<String> = loads
        .iter()
        .map(|l| {
            let sample = l
                .sample_us
                .map_or(String::new(), |us| format!(",\"loadSampleUs\":{us}"));
            format!(
                "{{\"loadUs\":{}{sample},\"poolThreads\":{},\"memoryBefore\":{},\"memoryAfter\":{}}}",
                l.micros, l.pool_threads, l.memory_before, l.memory_after
            )
        })
        .collect();
    let pins: Vec<String> = results
        .iter()
        .flat_map(|r| r.pins.iter().map(pin_json))
        .collect();
    let pins_held = results
        .iter()
        .flat_map(|r| &r.pins)
        .filter(|p| p.held())
        .count();
    let pin_count = results.iter().map(|r| r.pins.len()).sum::<usize>();
    let restores_verified = results
        .iter()
        .flat_map(|r| &r.pins)
        .filter(|p| p.restore_verified())
        .count();
    let restore_failures = results
        .iter()
        .flat_map(|r| &r.pins)
        .filter(|p| p.restore_problem().is_some())
        .count();
    let warmups: Vec<String> = results
        .iter()
        .map(|r| {
            format!(
                "{{\"worker\":{},\"us\":{},\"cpu\":{}}}",
                r.worker,
                number(r.warmup.map(|(d, _)| micros(d))),
                number(r.warmup.and_then(|(_, cpu)| cpu))
            )
        })
        .collect();
    let workers: Vec<String> = results
        .iter()
        .map(|r| {
            let own: Vec<u64> = r.reads.iter().map(|x| micros(x.total)).collect();
            let lane_wall = r
                .started
                .zip(r.ended)
                .map(|(s, e)| micros(e.saturating_duration_since(s)));
            format!(
                "{{\"worker\":{},\"reads\":{},\"wallUs\":{},\"sampleUs\":{},\"total\":{},\
                 \"cpuStart\":{}}}",
                r.worker,
                r.reads.len(),
                number(lane_wall),
                micros(r.sampling),
                spread_json(&own),
                histogram_json(r.reads.iter().filter_map(|x| x.cpu_start)),
            )
        })
        .collect();
    let mut freq_medians = Vec::new();
    for (position, cpu) in cores.iter().enumerate() {
        let mut column: Vec<u64> = results
            .iter()
            .filter_map(|r| r.freqs.get(position))
            .flatten()
            .copied()
            .collect();
        freq_medians.push(format!("\"{cpu}\":{}", number(median(&mut column))));
    }
    let mut freq_errors: BTreeMap<u32, &String> = BTreeMap::new();
    for result in results {
        for (cpu, e) in &result.freq_errors {
            freq_errors.entry(*cpu).or_insert(e);
        }
    }
    let freq_errors: Vec<String> = freq_errors
        .iter()
        .map(|(cpu, e)| format!("\"{cpu}\":{}", json_string(e)))
        .collect();
    let sampling = results
        .iter()
        .fold(Duration::ZERO, |sum, r| sum.saturating_add(r.sampling));
    let texts: Vec<String> = reads.iter().map(|r| json_string(&r.text)).collect();
    let worker_array = if plan.workers > 1 {
        format!(
            ",\"worker\":{}",
            list_json(&reads.iter().map(|r| r.worker).collect::<Vec<_>>())
        )
    } else {
        String::new()
    };
    let fast_cores = fast.as_ref().map(|f| f.cores.clone()).unwrap_or_default();
    let lookups: Vec<Duration> = reads.iter().filter_map(|r| r.plan_lookup).collect();
    let lookup = plan_lookup_json(&lookups);
    format!(
        "{{{config},\"applicable\":true,\"workers\":{},\"targets\":[{}],\"crops\":{crops},\
         \"reads\":{},\"errors\":[{}],\"loads\":[{}],\"pins\":[{}],\"pinsHeld\":{pins_held},\
         \"pinCount\":{pin_count},\"restoresVerified\":{restores_verified},\
         \"restoreFailures\":{restore_failures},\"warmups\":[{}],\"wallUs\":{},\"cropsPerSecond\":{},\
         \"sampleUs\":{},\"total\":{},{lookup}\"perWorker\":[{}],\
         \"cpu\":{{\"start\":{},\"end\":{},\"moved\":{},\"unknown\":{},\"startOnFast\":{},\
         \"poolAfterRead\":{}}},\
         \"sched\":{{\"callerRunUs\":{},\"callerWaitUs\":{},\"poolRunUs\":{},\"poolWaitUs\":{}}},\
         \"freqMedianKhz\":{{{}}},\"freqErrors\":{{{}}},\
         \"memoryAfterReads\":{memory_after_reads},\"memoryAfterUnload\":{memory_after_unload},\
         \"arrays\":{{\"total\":{},\"cpuStart\":[{}],\"startFreqKhz\":[{}]{worker_array}}},\
         \"texts\":[{}]}}",
        plan.workers,
        plan.targets
            .iter()
            .map(|t| list_json(t))
            .collect::<Vec<_>>()
            .join(","),
        reads.len(),
        errors.join(","),
        loads_json.join(","),
        pins.join(","),
        warmups.join(","),
        number(wall.map(micros)),
        number(per_second.map(|v| format!("{v:.2}"))),
        micros(sampling),
        spread_json(&totals),
        workers.join(","),
        histogram_json(reads.iter().filter_map(|r| r.cpu_start)),
        histogram_json(reads.iter().filter_map(|r| r.cpu_end)),
        reads.iter().filter(|r| r.cpu_start != r.cpu_end).count(),
        reads.iter().filter(|r| r.cpu_start.is_none()).count(),
        reads
            .iter()
            .filter(|r| r.cpu_start.is_some_and(|c| fast_cores.contains(&c)))
            .count(),
        histogram_json(
            reads
                .iter()
                .flat_map(|r| r.pool_cpus.iter().flatten().copied())
        ),
        sched_json(&reads, |r| r.caller_run),
        sched_json(&reads, |r| r.caller_wait),
        sched_json(&reads, |r| r.pool_run),
        sched_json(&reads, |r| r.pool_wait),
        freq_medians.join(","),
        freq_errors.join(","),
        list_json(&totals),
        reads
            .iter()
            .map(|r| number(r.cpu_start))
            .collect::<Vec<_>>()
            .join(","),
        reads
            .iter()
            .map(|r| number(r.start_freq))
            .collect::<Vec<_>>()
            .join(","),
        texts.join(","),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::run_guarded;

    #[test]
    fn the_survey_answers_json() {
        let text = run_guarded(ocr_core_survey);
        let body = text.strip_prefix("OK: ").unwrap();
        let value: serde_json::Value = serde_json::from_str(body).unwrap();
        assert!(value["survey"]["cores"].is_array());
    }

    use std::panic::{AssertUnwindSafe, catch_unwind};
    use std::sync::mpsc;

    use super::super::affinity::fake::FakeMasks;
    use super::super::cores::Pin;

    struct FakeReader {
        panic_on_warmup: bool,
        reads: usize,
    }

    impl CropReader for FakeReader {
        fn read(&mut self, crop: &GrayImage) -> Result<String, String> {
            self.reads += 1;
            assert!(!(self.panic_on_warmup && self.reads == 1), "warm-up panic");
            Ok(format!("{}", crop.width()))
        }
    }

    fn lane(panic_on_warmup: bool) -> Lane<FakeReader> {
        Lane {
            reader: FakeReader {
                panic_on_warmup,
                reads: 0,
            },
            pool: Vec::new(),
        }
    }

    fn crops(n: usize) -> Vec<GrayImage> {
        (1..=n)
            .map(|w| GrayImage::new(w, 2, vec![0; w * 2]).unwrap())
            .collect()
    }

    fn all() -> Vec<u32> {
        (0..8).collect()
    }

    fn plan_of(targets: Vec<Vec<u32>>, pin: Pin) -> Plan {
        Plan {
            threads: 1,
            workers: targets.len(),
            pin,
            targets,
        }
    }

    fn fake_ops() -> FakeMasks {
        let mut ops = FakeMasks::new(&[]);
        ops.default = Some(all());
        ops
    }

    #[test]
    fn a_worker_that_panics_while_pinning_does_not_stop_the_others() {
        let (sender, receiver) = mpsc::channel();
        std::thread::spawn(move || {
            let mut ops = fake_ops();
            ops.panic_on_cpus = Some(vec![7]);
            let mut lanes = vec![lane(false), lane(false)];
            let crops = crops(6);
            let plan = plan_of(vec![vec![6], vec![7]], Pin::Own);
            let results = run_lanes(&mut lanes, &plan, &crops, &[], &ops);
            let reads: usize = results.iter().map(|r| r.reads.len()).sum();
            let errors: Vec<String> = results.iter().flat_map(|r| r.errors.clone()).collect();
            sender.send((reads, errors)).unwrap();
        });
        let (reads, errors) = receiver
            .recv_timeout(Duration::from_secs(20))
            .expect("run_lanes did not return: the start gate never opened");
        assert_eq!(reads, 6);
        assert_eq!(errors, vec!["worker 1: the worker panicked".to_owned()]);
    }

    #[test]
    fn a_read_that_panics_on_the_pinned_caller_restores_its_mask() {
        let ops = fake_ops();
        let tid = affinity::current_tid();
        let mut lanes = vec![lane(true)];
        let crops = crops(3);
        let plan = plan_of(vec![vec![6, 7]], Pin::Shared);
        let unwound = catch_unwind(AssertUnwindSafe(|| {
            run_lanes(&mut lanes, &plan, &crops, &[], &ops)
        }));
        assert!(unwound.is_err());
        assert_eq!(ops.mask(tid), Some(all()));
        assert!(ops.masks.lock().unwrap().contains_key(&tid));
    }

    #[test]
    fn a_failed_restore_is_an_error_of_the_run() {
        let mut ops = fake_ops();
        ops.refuse_restore = true;
        let mut lanes = vec![lane(false)];
        let crops = crops(2);
        let plan = plan_of(vec![vec![6]], Pin::Shared);
        let results = run_lanes(&mut lanes, &plan, &crops, &[], &ops);
        let errors = &results[0].errors;
        assert_eq!(errors.len(), 1, "{errors:?}");
        assert!(errors[0].contains("restore failed"), "{errors:?}");
        assert_eq!(results[0].reads.len(), 2);
        assert!(!results[0].pins[0].restore_verified());
    }

    #[test]
    fn a_pinned_run_restores_and_verifies_the_caller() {
        let ops = fake_ops();
        let mut lanes = vec![lane(false)];
        let crops = crops(2);
        let plan = plan_of(vec![vec![6]], Pin::Shared);
        let results = run_lanes(&mut lanes, &plan, &crops, &[], &ops);
        assert!(results[0].errors.is_empty(), "{:?}", results[0].errors);
        assert!(results[0].pins[0].held());
        assert!(results[0].pins[0].restore_verified());
        assert_eq!(ops.mask(affinity::current_tid()), Some(all()));
    }

    #[test]
    fn the_pool_is_awaited_until_every_thread_is_named() {
        let mut scans = 0;
        let found = wait_for_pool(2, Duration::from_millis(500), || {
            scans += 1;
            (0..scans.min(2))
                .map(|i| format!("/proc/self/task/{i}"))
                .collect()
        });
        assert_eq!(found.unwrap().len(), 2);
        assert!(scans >= 2);
        let short = wait_for_pool(2, Duration::from_millis(20), || vec!["a".to_owned()]);
        assert_eq!(
            short.unwrap_err(),
            "found 1 of 2 tract pool threads after 20 ms"
        );
    }

    #[test]
    fn a_pool_of_more_threads_than_expected_is_refused() {
        let found = wait_for_pool(2, Duration::from_millis(500), || {
            (0..3).map(|i| format!("/proc/self/task/{i}")).collect()
        });
        assert_eq!(found.unwrap_err(), "found 3, expected 2 tract pool threads");
    }

    #[test]
    fn a_one_thread_load_never_takes_threads_from_the_scan() {
        let mut scans = 0;
        let found = wait_for_pool(0, Duration::from_millis(500), || {
            scans += 1;
            vec!["/proc/self/task/9".to_owned()]
        });
        assert_eq!(found, Ok(Vec::new()));
        assert_eq!(scans, 0);
    }

    #[test]
    fn a_pin_that_did_not_hold_is_an_error_of_the_run() {
        let tid = affinity::current_tid();
        let mut ops = fake_ops();
        ops.unreadable = vec![tid];
        let mut lanes = vec![lane(false)];
        let crops = crops(2);
        let plan = plan_of(vec![vec![6]], Pin::Shared);
        let results = run_lanes(&mut lanes, &plan, &crops, &[], &ops);
        let pins = &results[0].pins;
        assert!(pins.iter().filter(|p| p.held()).count() < pins.len());
        let errors = &results[0].errors;
        assert_eq!(errors.len(), 1, "{errors:?}");
        assert!(
            errors[0].contains("original mask could not be read"),
            "{errors:?}"
        );
        assert_eq!(results[0].reads.len(), 2);
    }

    #[test]
    fn extra_errors_reach_the_report_errors() {
        let plan = plan_of(vec![Vec::new()], Pin::None);
        let text = report(
            "\"config\":{}",
            &plan,
            &Err("no fast set".to_owned()),
            0,
            &[],
            &[],
            &[],
            "{}",
            "{}",
            &["extra width 640: no file".to_owned()],
        );
        let value: serde_json::Value = serde_json::from_str(&text).unwrap();
        assert_eq!(
            value["errors"],
            serde_json::json!(["extra width 640: no file"])
        );
    }

    #[test]
    fn no_plan_lookup_gives_no_field() {
        assert_eq!(plan_lookup_json(&[]), "");
    }

    #[test]
    fn the_plan_lookup_gives_min_median_and_max() {
        let ns = |values: &[u64]| -> Vec<Duration> {
            values.iter().map(|&n| Duration::from_nanos(n)).collect()
        };
        assert_eq!(
            plan_lookup_json(&ns(&[900, 300, 1500])),
            "\"planLookupUs\":{\"reads\":3,\"min\":0.300,\"median\":0.900,\"max\":1.500},"
        );
        assert_eq!(
            plan_lookup_json(&ns(&[4000, 1000, 2000, 3000])),
            "\"planLookupUs\":{\"reads\":4,\"min\":1.000,\"median\":2.000,\"max\":4.000},"
        );
        assert_eq!(
            plan_lookup_json(&ns(&[250])),
            "\"planLookupUs\":{\"reads\":1,\"min\":0.250,\"median\":0.250,\"max\":0.250},"
        );
    }

    #[test]
    fn invalid_arguments_are_errors_before_any_load() {
        let crops = [GrayImage::new(2, 2, vec![0; 4]).unwrap()];
        let text = run_guarded(|| ocr_core_run("no/such/model.onnx", &crops, 1, 1, 7));
        assert!(text.starts_with("ERR: unknown pin mode 7"), "{text}");
        let text = run_guarded(|| ocr_core_run("no/such/model.onnx", &crops, 1, 9, 0));
        assert!(text.starts_with("ERR: invalid worker count 9"), "{text}");
        let text = run_guarded(|| ocr_core_run("no/such/model.onnx", &crops, 99, 1, 0));
        assert!(text.starts_with("ERR: invalid thread count 99"), "{text}");
        let text = run_guarded(|| ocr_core_run("no/such/model.onnx", &crops, 1, 1, 0));
        assert!(text.starts_with("ERR: inference backend: "), "{text}");
    }
}
