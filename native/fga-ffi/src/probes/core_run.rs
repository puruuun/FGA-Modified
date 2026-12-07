// #924, docs/agents/rust-native.md

use std::collections::BTreeMap;
use std::path::Path;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Condvar, Mutex, MutexGuard, PoisonError};
use std::time::{Duration, Instant};

use fga_sensing::Recognizer;
use fga_sensing::backend::{TractBackend, TractSettings};
use fga_sensing::image::GrayImage;

use super::affinity::{self, OsError, PinRecord};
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
        mask_json(&affinity::get(tid))
    ))
}

struct Lane {
    recognizer: Recognizer<TractBackend>,
    pool: Vec<String>,
}

struct Load {
    micros: u128,
    pool_threads: usize,
    memory_before: String,
    memory_after: String,
}

fn memory_json() -> String {
    memory_status().unwrap_or_else(|e| error_json(&e))
}

fn load_lane(path: &Path, settings: TractSettings) -> Result<(Lane, Load), String> {
    let memory_before = memory_json();
    let before = pool_dirs();
    let started = Instant::now();
    let backend = TractBackend::load_file_with(path, settings).map_err(|e| e.to_string())?;
    let recognizer = Recognizer::new(backend)
        .and_then(|r| r.with_min_width(settings.min_width))
        .map_err(|e| e.to_string())?;
    let micros = started.elapsed().as_micros();
    let pool = new_dirs(&before, pool_dirs());
    let load = Load {
        micros,
        pool_threads: pool.len(),
        memory_before,
        memory_after: memory_json(),
    };
    Ok((Lane { recognizer, pool }, load))
}

struct ReadRecord {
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
    text: String,
}

struct LaneResult {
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

struct Shared<'a> {
    crops: &'a [GrayImage],
    next: &'a AtomicUsize,
    start: Option<&'a Gate>,
    cores: &'a [u32],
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

fn run_lane(worker: usize, lane: &mut Lane, target: &[u32], shared: &Shared<'_>) -> LaneResult {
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
    if !target.is_empty() {
        let name = if shared.start.is_some() {
            format!("worker-{worker}")
        } else {
            "caller".to_owned()
        };
        result
            .pins
            .push(affinity::pin(name, affinity::current_tid(), target));
        for dir in &lane.pool {
            match tid_of(dir) {
                Some(tid) => result.pins.push(affinity::pin(dir.clone(), tid, target)),
                None => result.errors.push(format!("no thread id in {dir}")),
            }
        }
    }
    let mut ticket = shared.start.map(|gate| Ticket {
        gate,
        arrived: false,
    });
    let mut sampler = FreqSampler::new(shared.cores.to_vec());
    if let Some(first) = shared.crops.first() {
        let started = Instant::now();
        match lane.recognizer.recognize(first, None) {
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
        result.sampling += sampling.elapsed();
        let started = Instant::now();
        let read = lane.recognizer.recognize(crop, None);
        let total = started.elapsed();
        let sampling = Instant::now();
        let caller_after = sample_thread(CALLER);
        let pool_after = sample_pool(&lane.pool);
        let freq_after = sampler.sample();
        result.sampling += sampling.elapsed();
        for (column, (before, after)) in result
            .freqs
            .iter_mut()
            .zip(freq_before.iter().zip(&freq_after))
        {
            column.extend(before.iter().chain(after.iter()).copied());
        }
        let text = match read {
            Ok(decoded) => decoded.text,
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
            text,
        });
    }
    result.ended = Some(Instant::now());
    for record in &mut result.pins {
        affinity::restore(record);
    }
    result.freq_errors = sampler.errors().clone();
    result
}

fn run_lanes(
    lanes: &mut [Lane],
    plan: &Plan,
    crops: &[GrayImage],
    cores: &[u32],
) -> Vec<LaneResult> {
    let next = AtomicUsize::new(0);
    if let [lane] = lanes {
        let target = plan.targets.first().map(Vec::as_slice).unwrap_or(&[]);
        let shared = Shared {
            crops,
            next: &next,
            start: None,
            cores,
        };
        return vec![run_lane(0, lane, target, &shared)];
    }
    let gate = Gate::default();
    let shared = Shared {
        crops,
        next: &next,
        start: Some(&gate),
        cores,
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
    let results = run_lanes(&mut lanes, &plan, crops, &cores);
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
    ))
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
        values.iter().sum::<u64>(),
        spread_json(&values)
    )
}

#[allow(clippy::too_many_arguments)]
fn report(
    config: &str,
    plan: &Plan,
    fast: &Result<FastSet, String>,
    crops: usize,
    loads: &[Load],
    results: &[LaneResult],
    cores: &[u32],
    memory_after_reads: &str,
    memory_after_unload: &str,
) -> String {
    let mut reads: Vec<&ReadRecord> = results.iter().flat_map(|r| &r.reads).collect();
    reads.sort_by_key(|r| r.index);
    let errors: Vec<String> = results
        .iter()
        .flat_map(|r| r.errors.iter().map(|e| json_string(e)))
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
            format!(
                "{{\"loadUs\":{},\"poolThreads\":{},\"memoryBefore\":{},\"memoryAfter\":{}}}",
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
            let lane_wall = r.started.zip(r.ended).map(|(s, e)| micros(e - s));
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
    let sampling: Duration = results.iter().map(|r| r.sampling).sum();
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
    format!(
        "{{{config},\"applicable\":true,\"workers\":{},\"targets\":[{}],\"crops\":{crops},\
         \"reads\":{},\"errors\":[{}],\"loads\":[{}],\"pins\":[{}],\"pinsHeld\":{pins_held},\
         \"pinCount\":{pin_count},\"warmups\":[{}],\"wallUs\":{},\"cropsPerSecond\":{},\
         \"sampleUs\":{},\"total\":{},\"perWorker\":[{}],\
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
