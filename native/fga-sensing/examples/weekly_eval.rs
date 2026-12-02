//! Runs the weekly route reader (`readers::weekly`) on local crops with the engine's model settings
//! and prints, per set, crop kind and server: right / unknown / WRONG for AP crops, and for name
//! and spot crops how many texts equal the truth once whitespace is removed (the app's
//! catalogue match is applied to the output TSV, see docs/qa/weekly-engine.md), plus the median
//! time per crop.
//!
//! cargo run --release -p fga-sensing --features tract --example weekly_eval -- \
//!     <model.onnx> <index.tsv> <output.tsv> [width]
//!
//! `index.tsv` has a header and the columns `path set crop server truth`, `crop` being a
//! `Crop::name`. `width` plans the model at another width than the engine's 320, for the width
//! comparison only. The crops are local research data, never committed.
//!
//! For a name or spot crop the output also has every character's own confidence and, in the
//! column `cands`, every character's three candidate classes as the reader observed them
//! (`Observation::char_candidates`, from the same model output; issue #803) as JSON:
//! `[[[code point, probability], x3] per character]`, the blank as -1 and a class that is not
//! one character as -2.

#[path = "../tests/support/samples.rs"]
mod samples;

use std::collections::BTreeMap;
use std::fmt::Write as _;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::Instant;

use fga_sensing::Recognizer;
use fga_sensing::backend::{Backend, TractBackend, TractSettings};
use fga_sensing::ctc::decode;
use fga_sensing::image::GrayImage;
use fga_sensing::preprocess::{DEFAULT_UPSCALE, prepare_crop_fit};
use fga_sensing::readers::weekly::{
    CandidateSymbol, Crop, Observation, Value, WeeklyConfig, decide, observe_with,
};

struct Row {
    path: PathBuf,
    set: String,
    crop: Crop,
    server: String,
    truth: String,
}

#[derive(Default)]
struct Tally {
    right: usize,
    unknown: usize,
    wrong: usize,
    min_right: Option<f32>,
}

fn load_index(path: &Path) -> Result<Vec<Row>, String> {
    let text = std::fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()))?;
    text.lines()
        .skip(1)
        .filter(|line| !line.trim().is_empty())
        .map(|line| {
            let fields: Vec<&str> = line.split('\t').collect();
            let [path, set, crop, server, truth] = fields.as_slice() else {
                return Err(format!("bad index row: {line}"));
            };
            let crop = Crop::ALL
                .into_iter()
                .find(|c| c.name() == *crop)
                .ok_or_else(|| format!("unknown crop {crop}"))?;
            Ok(Row {
                path: PathBuf::from(path),
                set: (*set).to_owned(),
                crop,
                server: (*server).to_owned(),
                truth: (*truth).to_owned(),
            })
        })
        .collect()
}

fn squeeze(text: &str) -> String {
    text.chars().filter(|c| !c.is_whitespace()).collect()
}

/// The largest |row sum - 1|, the smallest row value and the largest value over the steps the decoded
/// characters came from, on a second backend (measurement only): what the reader's step check judges.
fn step_check(probe: &mut TractBackend, width: usize, image: &GrayImage) -> Result<String, String> {
    let input = prepare_crop_fit(image, DEFAULT_UPSCALE, width).map_err(|e| e.to_string())?;
    let probabilities = probe.run(&input).map_err(|e| e.to_string())?;
    let decoded = decode(&probabilities, probe.characters(), None).map_err(|e| e.to_string())?;
    let deviation = decoded
        .char_step_sums
        .iter()
        .map(|s| (s - 1.0).abs())
        .fold(0.0f32, f32::max);
    let min = decoded
        .char_step_mins
        .iter()
        .copied()
        .fold(f32::INFINITY, f32::min);
    let max = decoded
        .char_candidates
        .iter()
        .map(|c| c[0].probability)
        .fold(0.0f32, f32::max);
    Ok(format!("{deviation:.3e},{min:.3e},{max:?}"))
}

fn candidates_json(observation: &Observation) -> String {
    let steps: Vec<String> = observation
        .char_candidates
        .iter()
        .map(|step| {
            let cands: Vec<String> = step
                .iter()
                .map(|c| {
                    let code = match c.symbol {
                        CandidateSymbol::Blank => -1i64,
                        CandidateSymbol::Char(ch) => i64::from(u32::from(ch)),
                        CandidateSymbol::Other => -2,
                    };
                    format!("[{code},{:.6}]", c.probability)
                })
                .collect();
            format!("[{}]", cands.join(","))
        })
        .collect();
    format!("[{}]", steps.join(","))
}

fn run(model: &Path, index: &Path, output: &Path, width: usize) -> Result<(), String> {
    let rows = load_index(index)?;
    let settings = TractSettings {
        min_width: width,
        ..TractSettings::default()
    };
    let backend = TractBackend::load_file_with(model, settings).map_err(|e| e.to_string())?;
    let mut recognizer = Recognizer::new(backend).map_err(|e| e.to_string())?;
    // The sum part of the reader's step check is off here, so a crop whose rows sum off 1 is still
    // read (a value below 0 or above 1 stays an error); the `steps` column reports what the whole
    // check would see (issue #803).
    let config = WeeklyConfig {
        max_step_sum_deviation: f32::INFINITY,
        ..WeeklyConfig::default()
    };
    let mut probe = TractBackend::load_file_with(model, settings).map_err(|e| e.to_string())?;
    println!("config: {config:?}, model width {}", recognizer.min_width());

    let mut tsv = String::from(
        "path\tset\tcrop\tserver\ttruth\ttext\tconfidence\tweakest\tvalue\treason\tresult\tms\tchars\tcands\tsteps\n",
    );
    let mut tallies: BTreeMap<(String, &'static str, String), Tally> = BTreeMap::new();
    let mut wrong = Vec::new();
    let mut times: BTreeMap<&'static str, Vec<f64>> = BTreeMap::new();
    for row in &rows {
        let image = samples::load_gray(&row.path)?;
        let started = Instant::now();
        let seen =
            observe_with(&mut recognizer, row.crop, &config, &image).map_err(|e| e.to_string())?;
        let ms = started.elapsed().as_secs_f64() * 1000.0;
        times.entry(row.crop.name()).or_default().push(ms);
        let read = decide(seen, row.crop, &config);
        let tally = tallies
            .entry((row.set.clone(), row.crop.name(), row.server.clone()))
            .or_default();
        let o = &read.observation;
        let (value, result) = match read.value {
            Value::Ap(ap) if ap.to_string() == row.truth => (ap.to_string(), "right"),
            Value::Ap(ap) => (ap.to_string(), "WRONG"),
            Value::Text if squeeze(&o.text) == squeeze(&row.truth) => (o.text.clone(), "right"),
            Value::Text => (o.text.clone(), "other"),
            Value::Unknown(_) => (String::new(), "unknown"),
        };
        match result {
            "right" => {
                tally.right += 1;
                if let Some(w) = read.weakest {
                    tally.min_right = Some(tally.min_right.map_or(w, |m| m.min(w)));
                }
            }
            "unknown" => tally.unknown += 1,
            _ => {
                tally.wrong += 1;
                if result == "WRONG" {
                    wrong.push(format!(
                        "  WRONG {} truth {} read {}",
                        row.path.display(),
                        row.truth,
                        value
                    ));
                }
            }
        }
        let chars: Vec<String> = o
            .char_confidences
            .iter()
            .map(|c| format!("{c:.4}"))
            .collect();
        let steps = if row.crop.is_ap() {
            String::new()
        } else {
            step_check(&mut probe, recognizer.min_width(), &image)?
        };
        let cands = if row.crop.is_ap() {
            String::new()
        } else {
            candidates_json(o)
        };
        let _ = writeln!(
            tsv,
            "{}\t{}\t{}\t{}\t{}\t{}\t{:.5}\t{}\t{}\t{}\t{}\t{ms:.2}\t{}\t{}\t{}",
            row.path.display(),
            row.set,
            row.crop.name(),
            row.server,
            row.truth,
            o.text,
            o.confidence,
            read.weakest.map_or_else(String::new, |w| format!("{w:.4}")),
            value,
            read.value.reason().map_or("", |r| r.name()),
            result,
            chars.join(","),
            cands,
            steps,
        );
    }
    std::fs::write(output, tsv).map_err(|e| format!("{}: {e}", output.display()))?;

    println!("set / crop / server: right unknown WRONG-or-other | weakest char of right reads");
    for ((set, crop, server), t) in &tallies {
        println!(
            "  {set:6} {crop:9} {server} {:4} {:3} {:3} | {}",
            t.right,
            t.unknown,
            t.wrong,
            t.min_right
                .map_or_else(|| "-".to_owned(), |w| format!("{w:.4}"))
        );
    }
    println!("AP read WRONG:");
    for line in &wrong {
        println!("{line}");
    }
    for (crop, mut list) in times {
        list.sort_by(f64::total_cmp);
        if let Some(median) = list.get(list.len() / 2) {
            println!(
                "median ms per {crop} crop {median:.2} ({} crops)",
                list.len()
            );
        }
    }
    Ok(())
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let (model, index, output, width) = match args.as_slice() {
        [model, index, output] => (model, index, output, TractSettings::default().min_width),
        [model, index, output, width] => match width.parse() {
            Ok(width) => (model, index, output, width),
            Err(e) => {
                eprintln!("width {width}: {e}");
                return ExitCode::FAILURE;
            }
        },
        _ => {
            eprintln!("usage: weekly_eval <model.onnx> <index.tsv> <output.tsv> [width]");
            return ExitCode::FAILURE;
        }
    };
    match run(Path::new(model), Path::new(index), Path::new(output), width) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("{e}");
            ExitCode::FAILURE
        }
    }
}
