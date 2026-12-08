// #924, docs/agents/rust-native.md

use std::cell::RefCell;
use std::path::Path;
use std::sync::Arc;
use std::time::{Duration, Instant};

use fga_sensing::Recognizer;
use fga_sensing::backend::{
    PlanTiming, SharedTract, SharedTractHandle, TractBackend, TractSettings,
};
use fga_sensing::image::GrayImage;

use super::affinity::Os;
use super::core_run::{CropReader, Lane, LaneResult, Load, report, run_lanes};
use super::cores::{Pin, Plan, Survey, fast_json, list_json, optional_list, plan};
use super::memory::{MemoryReader, MemoryStages, peak_json, reset_peak};
use super::ocr::{json_string, tract_settings};

const MODEL_WIDTH: i32 = 320;
const EXTRA_WIDTH: usize = 640;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Model {
    Own,
    Shared,
    Dropped,
}

impl Model {
    pub fn from_code(code: i32) -> Result<Model, String> {
        match code {
            0 => Ok(Model::Own),
            1 => Ok(Model::Shared),
            2 => Ok(Model::Dropped),
            _ => Err(format!(
                "unknown model mode {code}: 0 own, 1 shared, 2 shared with the parsed model dropped"
            )),
        }
    }

    pub fn name(self) -> &'static str {
        match self {
            Model::Own => "own",
            Model::Shared => "shared",
            Model::Dropped => "dropped",
        }
    }
}

impl CropReader for Recognizer<SharedTractHandle> {
    fn read(&mut self, crop: &GrayImage) -> Result<String, String> {
        self.recognize(crop, None)
            .map(|decoded| decoded.text)
            .map_err(|e| e.to_string())
    }

    fn plan_lookup(&self) -> Option<Duration> {
        self.backend().last_plan_lookup()
    }
}

type Reader = RefCell<MemoryReader>;

struct Loaded<R> {
    lanes: Vec<Lane<R>>,
    loads: Vec<Load>,
    stages: Vec<String>,
}

fn own_lanes(
    path: &Path,
    settings: TractSettings,
    workers: usize,
    memory: &Reader,
) -> Result<Loaded<Recognizer<TractBackend>>, String> {
    let mut loaded = Loaded {
        lanes: Vec::with_capacity(workers),
        loads: Vec::with_capacity(workers),
        stages: Vec::with_capacity(workers),
    };
    for _ in 0..workers {
        let memory_before = memory.borrow_mut().point();
        let stages = MemoryStages::new(memory);
        let started = Instant::now();
        let backend =
            TractBackend::load_file_staged(path, settings, &stages).map_err(|e| e.to_string())?;
        let reader = Recognizer::new(backend)
            .and_then(|r| r.with_min_width(settings.min_width))
            .map_err(|e| e.to_string())?;
        let micros = started.elapsed().as_micros();
        let sample_us = stages.load_sampling().as_micros();
        stages.add("afterLoad");
        loaded.stages.push(stages.json());
        loaded.lanes.push(Lane {
            reader,
            pool: Vec::new(),
        });
        loaded.loads.push(Load {
            micros,
            pool_threads: 0,
            memory_before,
            memory_after: memory.borrow_mut().point(),
            sample_us: Some(sample_us),
        });
    }
    Ok(loaded)
}

fn shared_lanes(
    path: &Path,
    settings: TractSettings,
    workers: usize,
    drop_parsed: bool,
    memory: &Reader,
) -> Result<(Loaded<Recognizer<SharedTractHandle>>, Arc<SharedTract>), String> {
    let memory_before = memory.borrow_mut().point();
    let stages = MemoryStages::new(memory);
    let started = Instant::now();
    let shared = SharedTract::load_file_staged(path, settings.min_width, &stages)
        .map_err(|e| e.to_string())?;
    let micros = started.elapsed().as_micros();
    let sample_us = stages.load_sampling().as_micros();
    stages.add("afterLoad");
    if drop_parsed {
        let dropped = shared.drop_parsed().map_err(|e| e.to_string())?;
        if !dropped {
            return Err("the parsed model was already dropped".to_owned());
        }
        stages.add("afterDrop");
    }
    let mut lanes = Vec::with_capacity(workers);
    for _ in 0..workers {
        let reader = Recognizer::new(shared.handle())
            .and_then(|r| r.with_min_width(settings.min_width))
            .map_err(|e| e.to_string())?;
        lanes.push(Lane {
            reader,
            pool: Vec::new(),
        });
    }
    let loaded = Loaded {
        lanes,
        loads: vec![Load {
            micros,
            pool_threads: 0,
            memory_before,
            memory_after: memory.borrow_mut().point(),
            sample_us: Some(sample_us),
        }],
        stages: vec![stages.json()],
    };
    Ok((loaded, shared))
}

fn duration_us(duration: Option<Duration>) -> String {
    duration.map_or("null".to_owned(), |d| d.as_micros().to_string())
}

fn timing_json(timing: &PlanTiming) -> String {
    format!(
        "\"cached\":{},\"reloaded\":{},\"parseUs\":{},\"analyseUs\":{},\"planUs\":{}",
        timing.cached,
        timing.reloaded,
        duration_us(timing.parse),
        duration_us(timing.analyse),
        duration_us(timing.plan)
    )
}

fn widths_json(widths: &Result<Vec<usize>, fga_sensing::Error>) -> String {
    match widths {
        Ok(widths) => list_json(widths),
        Err(e) => format!("{{\"error\":{}}}", json_string(&e.to_string())),
    }
}

pub fn extra_width_problems(
    model: Model,
    timing: &Result<PlanTiming, String>,
    holds_parsed: &Result<bool, String>,
) -> Vec<String> {
    let mut problems = Vec::new();
    let timing = match timing {
        Ok(timing) => timing,
        Err(e) => {
            problems.push(format!("extra width {EXTRA_WIDTH}: {e}"));
            return problems;
        }
    };
    let dropped = model == Model::Dropped;
    if timing.reloaded != dropped {
        problems.push(format!(
            "extra width {EXTRA_WIDTH}: reloaded {} with the {} model",
            timing.reloaded,
            model.name()
        ));
    }
    match holds_parsed {
        Ok(held) if *held == dropped => problems.push(format!(
            "extra width {EXTRA_WIDTH}: holdsParsed {held} with the {} model",
            model.name()
        )),
        Ok(_) => {}
        Err(e) => problems.push(format!("extra width {EXTRA_WIDTH}: holdsParsed: {e}")),
    }
    problems
}

fn extra_width(shared: &SharedTract, model: Model, memory: &Reader) -> (String, Vec<String>) {
    let widths_before = shared.planned_widths();
    let memory_before = memory.borrow_mut().point();
    let started = Instant::now();
    let timing = shared.plan_width(EXTRA_WIDTH).map_err(|e| e.to_string());
    let total = started.elapsed();
    let memory_after = memory.borrow_mut().point();
    let holds_parsed = shared.holds_parsed().map_err(|e| e.to_string());
    let result = match &timing {
        Ok(timing) => timing_json(timing),
        Err(e) => format!("\"error\":{}", json_string(e)),
    };
    let json = format!(
        "{{\"width\":{EXTRA_WIDTH},\"totalUs\":{},{result},\"memoryBefore\":{memory_before},\
         \"memoryAfter\":{memory_after},\"plannedWidthsBefore\":{},\"plannedWidthsAfter\":{},\
         \"holdsParsed\":{}}}",
        total.as_micros(),
        widths_json(&widths_before),
        widths_json(&shared.planned_widths()),
        match &holds_parsed {
            Ok(held) => held.to_string(),
            Err(e) => format!("{{\"error\":{}}}", json_string(e)),
        }
    );
    (json, extra_width_problems(model, &timing, &holds_parsed))
}

struct Measured {
    results: Vec<LaneResult>,
    loads: Vec<Load>,
    stages: Vec<String>,
    peak: String,
    after_reads: String,
    extra: String,
    extra_errors: Vec<String>,
    after_unload: String,
}

fn measure<R: CropReader + Send>(
    mut loaded: Loaded<R>,
    shared: Option<Arc<SharedTract>>,
    model: Model,
    plan: &Plan,
    crops: &[GrayImage],
    cores: &[u32],
    memory: &Reader,
) -> Measured {
    let peak = peak_json(&reset_peak());
    let results = run_lanes(&mut loaded.lanes, plan, crops, cores, &Os);
    let after_reads = memory.borrow_mut().point();
    let (extra, extra_errors) = shared.as_deref().map_or_else(
        || ("null".to_owned(), Vec::new()),
        |shared| extra_width(shared, model, memory),
    );
    drop(loaded.lanes);
    drop(shared);
    let after_unload = memory.borrow_mut().point();
    Measured {
        results,
        loads: loaded.loads,
        stages: loaded.stages,
        peak,
        after_reads,
        extra,
        extra_errors,
        after_unload,
    }
}

pub fn ocr_shared_run(
    model_path: &str,
    crops: &[GrayImage],
    workers: i32,
    model: i32,
) -> Result<String, String> {
    let settings = tract_settings(MODEL_WIDTH, 1)?;
    let model = Model::from_code(model)?;
    let survey = Survey::read();
    let allowed = survey.allowed();
    let fast = survey.fast();
    let config = format!(
        "\"config\":{{\"threads\":1,\"workers\":{workers},\"pin\":\"none\",\"model\":{}}},\
         \"allowed\":{},{}",
        json_string(model.name()),
        optional_list(allowed.as_deref()),
        fast_json(&fast),
    );
    let plan = match plan(1, workers, Pin::None, allowed.as_deref(), &fast)? {
        Ok(plan) => plan,
        Err(reason) => {
            return Ok(format!(
                "{{{config},\"applicable\":false,\"reason\":{}}}",
                json_string(&reason)
            ));
        }
    };
    let memory: Reader = RefCell::new(MemoryReader::default());
    let before_load = memory.borrow_mut().point();
    let path = Path::new(model_path);
    let cores = survey.cpus();
    let measured = match model {
        Model::Own => measure(
            own_lanes(path, settings, plan.workers, &memory)?,
            None,
            model,
            &plan,
            crops,
            &cores,
            &memory,
        ),
        Model::Shared | Model::Dropped => {
            let (loaded, shared) = shared_lanes(
                path,
                settings,
                plan.workers,
                model == Model::Dropped,
                &memory,
            )?;
            measure(loaded, Some(shared), model, &plan, crops, &cores, &memory)
        }
    };
    let after_load = measured
        .loads
        .last()
        .map_or("null".to_owned(), |l| l.memory_after.clone());
    let core = report(
        &config,
        &plan,
        &fast,
        crops.len(),
        &measured.loads,
        &measured.results,
        &cores,
        &measured.after_reads,
        &measured.after_unload,
        &measured.extra_errors,
    );
    let body = core
        .strip_suffix('}')
        .ok_or("the core report is not a JSON object")?;
    Ok(format!(
        "{body},\"memory\":{{\"beforeLoad\":{before_load},\"afterLoad\":{after_load},\
         \"afterReads\":{},\"afterUnload\":{}}},{},\"loadStages\":[{}],\
         \"extraWidth\":{},\"memoryErrors\":{}}}",
        measured.after_reads,
        measured.after_unload,
        measured.peak,
        measured.stages.join(","),
        measured.extra,
        memory.borrow().errors_json(),
    ))
}

pub fn drop_json(dropped: &Result<bool, String>) -> String {
    match dropped {
        Ok(true) => "true".to_owned(),
        Ok(false) => format!(
            "{{\"error\":{}}}",
            json_string("the parsed model was already dropped")
        ),
        Err(e) => format!("{{\"error\":{}}}", json_string(e)),
    }
}

fn korean_load(path: &Path, drop_parsed: bool, memory: &Reader) -> String {
    let before = memory.borrow_mut().point();
    let stages = MemoryStages::new(memory);
    let started = Instant::now();
    let shared = match SharedTract::load_file_staged(path, MODEL_WIDTH as usize, &stages) {
        Ok(shared) => shared,
        Err(e) => {
            return format!(
                "{{\"dropParsed\":{drop_parsed},\"error\":{}}}",
                json_string(&e.to_string())
            );
        }
    };
    let micros = started.elapsed().as_micros();
    let sample_us = stages.load_sampling().as_micros();
    stages.add("afterLoad");
    let dropped = if drop_parsed {
        let dropped = shared.drop_parsed().map_err(|e| e.to_string());
        stages.add("afterDrop");
        drop_json(&dropped)
    } else {
        "false".to_owned()
    };
    let before_unload = memory.borrow_mut().point();
    drop(shared);
    let after_unload = memory.borrow_mut().point();
    format!(
        "{{\"dropParsed\":{drop_parsed},\"dropped\":{dropped},\"loadUs\":{micros},\
         \"loadSampleUs\":{sample_us},\
         \"memoryBefore\":{before},\"memoryBeforeUnload\":{before_unload},\
         \"memoryAfterUnload\":{after_unload},\"stages\":{}}}",
        stages.json()
    )
}

pub fn ocr_shared_korean_load(model_path: &str) -> Result<String, String> {
    let memory: Reader = RefCell::new(MemoryReader::default());
    let path = Path::new(model_path);
    let loads = [
        korean_load(path, false, &memory),
        korean_load(path, true, &memory),
    ];
    let errors: Vec<String> = loads
        .iter()
        .filter(|l| l.contains("\"error\""))
        .map(|l| json_string(l))
        .collect();
    Ok(format!(
        "{{\"loads\":[{}],\"errors\":[{}],\"memoryErrors\":{}}}",
        loads.join(","),
        errors.join(","),
        memory.borrow().errors_json()
    ))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn timing(reloaded: bool) -> Result<PlanTiming, String> {
        Ok(PlanTiming {
            cached: false,
            reloaded,
            parse: None,
            analyse: None,
            plan: Some(Duration::from_millis(1)),
        })
    }

    #[test]
    fn the_extra_width_matches_its_mode() {
        assert_eq!(
            extra_width_problems(Model::Dropped, &timing(true), &Ok(false)),
            Vec::<String>::new()
        );
        assert_eq!(
            extra_width_problems(Model::Shared, &timing(false), &Ok(true)),
            Vec::<String>::new()
        );
        assert_eq!(
            extra_width_problems(Model::Dropped, &timing(false), &Ok(true)),
            vec![
                "extra width 640: reloaded false with the dropped model".to_owned(),
                "extra width 640: holdsParsed true with the dropped model".to_owned()
            ]
        );
        assert_eq!(
            extra_width_problems(Model::Shared, &timing(true), &Ok(false)),
            vec![
                "extra width 640: reloaded true with the shared model".to_owned(),
                "extra width 640: holdsParsed false with the shared model".to_owned()
            ]
        );
    }

    #[test]
    fn a_failed_extra_width_is_an_error() {
        assert_eq!(
            extra_width_problems(Model::Shared, &Err("no file".to_owned()), &Ok(true)),
            vec!["extra width 640: no file".to_owned()]
        );
        assert_eq!(
            extra_width_problems(Model::Shared, &timing(false), &Err("poisoned".to_owned())),
            vec!["extra width 640: holdsParsed: poisoned".to_owned()]
        );
    }

    #[test]
    fn a_requested_drop_that_dropped_nothing_is_an_error() {
        assert_eq!(drop_json(&Ok(true)), "true");
        assert_eq!(
            drop_json(&Ok(false)),
            "{\"error\":\"the parsed model was already dropped\"}"
        );
        assert_eq!(
            drop_json(&Err("no file".to_owned())),
            "{\"error\":\"no file\"}"
        );
    }

    #[test]
    fn the_model_modes_are_named_by_their_codes() {
        assert_eq!(Model::from_code(0), Ok(Model::Own));
        assert_eq!(Model::from_code(1), Ok(Model::Shared));
        assert_eq!(Model::from_code(2), Ok(Model::Dropped));
        assert!(
            Model::from_code(3)
                .unwrap_err()
                .starts_with("unknown model mode 3")
        );
    }
}
