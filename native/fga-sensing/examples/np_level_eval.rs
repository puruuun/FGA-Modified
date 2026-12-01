//! Runs the NP level reader (`readers::np_level`) on local suffix crops with the engine's model
//! settings and prints right / unknown / WRONG per set, server and band, the confidences the
//! floors are chosen from, and every unknown and wrong read.
//!
//! cargo run --release -p fga-sensing --features tract --example np_level_eval -- \
//!     <model.onnx> <index.tsv> <output.tsv>
//!
//! `index.tsv` has a header and the columns `path set server band truth` (truth 1..=5). The crops
//! are the research's (local, never committed; docs/qa/np-level-engine.md says how the index was
//! built). The output has one row per crop with what the recogniser read and what the reader
//! decided. Each crop is also decided with the floors alone (the among-digits rule off); both
//! tables and every crop whose result the rule changed are printed.

#[path = "../tests/support/samples.rs"]
mod samples;

#[path = "../tests/support/before_after.rs"]
mod before_after;

use std::collections::BTreeMap;
use std::fmt::Write as _;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::Instant;

use fga_sensing::Recognizer;
use fga_sensing::backend::{TractBackend, TractSettings};
use fga_sensing::readers::np_level::{
    Level, MAX_LEVEL, MIN_LEVEL, NpLevelConfig, Observation, decide, observe_with, parse,
};

struct Crop {
    path: PathBuf,
    set: String,
    server: String,
    band: String,
    truth: u8,
}

#[derive(Default)]
struct Tally {
    right: usize,
    unknown: usize,
    wrong: usize,
    min_right_digit: Option<f32>,
    min_right_text: Option<f64>,
    reasons: BTreeMap<&'static str, usize>,
}

fn min_of<T: PartialOrd + Copy>(current: Option<T>, value: T) -> Option<T> {
    match current {
        Some(c) if c <= value => Some(c),
        _ => Some(value),
    }
}

fn load_index(path: &Path) -> Result<Vec<Crop>, String> {
    let text = std::fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()))?;
    text.lines()
        .skip(1)
        .filter(|line| !line.trim().is_empty())
        .map(|line| {
            let fields: Vec<&str> = line.split('\t').collect();
            let [path, set, server, band, truth] = fields.as_slice() else {
                return Err(format!("bad index row: {line}"));
            };
            Ok(Crop {
                path: PathBuf::from(path),
                set: (*set).to_owned(),
                server: (*server).to_owned(),
                band: (*band).to_owned(),
                truth: truth.parse().map_err(|e| format!("{line}: {e}"))?,
            })
        })
        .collect()
}

fn run(model: &Path, index: &Path, output: &Path) -> Result<(), String> {
    let crops = load_index(index)?;
    let backend =
        TractBackend::load_file_with(model, TractSettings::default()).map_err(|e| e.to_string())?;
    let mut recognizer = Recognizer::new(backend).map_err(|e| e.to_string())?;
    let config = NpLevelConfig::default();
    println!(
        "config: text floor {}, digit floor {}, bounds {:?}, model width {}",
        config.min_confidence,
        config.min_digit_confidence,
        config.crop_bounds,
        recognizer.min_width()
    );

    let mut tsv = String::from(
        "path\tset\tserver\tband\ttruth\twidth\theight\ttext\tconfidence\tdigit\tchars\tlevel\treason\tresult\tms\tamong\trule\tfloors\n",
    );
    let mut tallies: BTreeMap<(String, String, String), Tally> = BTreeMap::new();
    let mut details = Vec::new();
    // For the floor rule: valid-format reads before any floor, right digit or not.
    let mut lowest_right_text: Option<f64> = None;
    let mut lowest_right_digit: Option<f32> = None;
    let mut wrong_valid: Vec<String> = Vec::new();
    let mut times = Vec::new();
    let floors_config = NpLevelConfig {
        among_digits: None,
        ..config.clone()
    };
    let mut comparison = before_after::BeforeAfter::default();

    for crop in &crops {
        let image = samples::load_gray(&crop.path)?;
        let started = Instant::now();
        let seen: Observation =
            observe_with(&mut recognizer, &config, &image).map_err(|e| e.to_string())?;
        let ms = started.elapsed().as_secs_f64() * 1000.0;
        times.push(ms);
        if let Some(digit) = parse(&seen.text).filter(|d| (MIN_LEVEL..=MAX_LEVEL).contains(d)) {
            if digit == crop.truth {
                lowest_right_text = min_of(lowest_right_text, seen.confidence);
                if let Some(d) = seen.digit_confidence {
                    lowest_right_digit = min_of(lowest_right_digit, d);
                }
            } else {
                wrong_valid.push(format!(
                    "{} truth {} text {} conf {:.5} digit {:?}",
                    crop.path.display(),
                    crop.truth,
                    seen.text,
                    seen.confidence,
                    seen.digit_confidence
                ));
            }
        }
        let floors = decide(seen.clone(), &floors_config);
        let decided = decide(seen, &config);
        let observation = &decided.observation;
        let tally = tallies
            .entry((crop.set.clone(), crop.server.clone(), crop.band.clone()))
            .or_default();
        let result = match decided.level {
            Level::Value(level) if level == crop.truth => {
                tally.right += 1;
                if let Some(d) = observation.digit_confidence {
                    tally.min_right_digit = min_of(tally.min_right_digit, d);
                }
                tally.min_right_text = min_of(tally.min_right_text, observation.confidence);
                "right"
            }
            Level::Value(_) => {
                tally.wrong += 1;
                "WRONG"
            }
            Level::Unknown(reason) => {
                tally.unknown += 1;
                *tally.reasons.entry(reason.name()).or_default() += 1;
                "unknown"
            }
        };
        let floors_result = match floors.level {
            Level::Value(level) if level == crop.truth => "right",
            Level::Value(_) => "WRONG",
            Level::Unknown(_) => "unknown",
        };
        comparison.add(&crop.set, floors_result, result, || {
            format!(
                "{} [{} {}] truth {} text {:?} conf {:.5} digit {:?} among {:?} rule {:?}",
                crop.path.display(),
                crop.server,
                crop.band,
                crop.truth,
                observation.text,
                observation.confidence,
                observation.digit_confidence,
                decided.digit_confidence_among_digits,
                decided.accepted_by.map(|a| a.name())
            )
        });
        if result != "right" {
            details.push(format!(
                "  {result} {} [{} {} {}] truth {} text {:?} conf {:.5} digit {:?} reason {:?}",
                crop.path.display(),
                crop.set,
                crop.server,
                crop.band,
                crop.truth,
                observation.text,
                observation.confidence,
                observation.digit_confidence,
                decided.level.reason().map(|r| r.name())
            ));
        }
        let chars: Vec<String> = observation
            .char_confidences
            .iter()
            .map(|c| format!("{c:.3}"))
            .collect();
        let _ = writeln!(
            tsv,
            "{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{:.5}\t{}\t{}\t{}\t{}\t{}\t{:.2}\t{}\t{}\t{}",
            crop.path.display(),
            crop.set,
            crop.server,
            crop.band,
            crop.truth,
            observation.crop_size.0,
            observation.crop_size.1,
            observation.text,
            observation.confidence,
            observation
                .digit_confidence
                .map_or_else(String::new, |d| format!("{d:.4}")),
            chars.join(","),
            decided
                .level
                .value()
                .map_or_else(String::new, |v| v.to_string()),
            decided.level.reason().map_or("", |r| r.name()),
            result,
            ms,
            decided
                .digit_confidence_among_digits
                .map_or_else(String::new, |d| format!("{d:.4}")),
            decided.accepted_by.map_or("", |a| a.name()),
            floors_result,
        );
    }
    std::fs::write(output, tsv).map_err(|e| format!("{}: {e}", output.display()))?;
    comparison.print();

    println!(
        "set / server / band: right unknown WRONG | min digit conf, min text conf of right reads | unknown reasons"
    );
    let mut totals = (0, 0, 0);
    for ((set, server, band), t) in &tallies {
        totals.0 += t.right;
        totals.1 += t.unknown;
        totals.2 += t.wrong;
        println!(
            "  {set:12} {server} {band:16} {:4} {:3} {:3} | {} {} | {:?}",
            t.right,
            t.unknown,
            t.wrong,
            t.min_right_digit
                .map_or_else(|| "-".to_owned(), |d| format!("{d:.3}")),
            t.min_right_text
                .map_or_else(|| "-".to_owned(), |d| format!("{d:.3}")),
            t.reasons
        );
    }
    println!(
        "total: {} crops, right {}, unknown {}, WRONG {}",
        crops.len(),
        totals.0,
        totals.1,
        totals.2
    );
    println!(
        "valid-format reads before the floors: lowest text conf of a right digit {lowest_right_text:?}, lowest digit conf of a right digit {lowest_right_digit:?}, wrong digits {}",
        wrong_valid.len()
    );
    for line in &wrong_valid {
        println!("  wrong-valid {line}");
    }
    println!("not right:");
    for line in &details {
        println!("{line}");
    }
    times.sort_by(f64::total_cmp);
    if let Some(median) = times.get(times.len() / 2) {
        println!("median ms per crop {median:.2}");
    }
    Ok(())
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [model, index, output] = args.as_slice() else {
        eprintln!("usage: np_level_eval <model.onnx> <index.tsv> <output.tsv>");
        return ExitCode::FAILURE;
    };
    match run(Path::new(model), Path::new(index), Path::new(output)) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("{e}");
            ExitCode::FAILURE
        }
    }
}
