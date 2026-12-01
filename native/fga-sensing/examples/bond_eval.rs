//! Runs the bond reader (`readers::bond`) on local crops with the engine's model settings and
//! prints right / unknown / WRONG per set, crop kind and server, the weakest digit and text
//! confidences of the right reads, every crop that is WRONG, and the time per crop.
//!
//! cargo run --release -p fga-sensing --features tract --example bond_eval -- \
//!     <model.onnx> <index.tsv> <output.tsv> [free]
//!
//! `index.tsv` has a header and the columns `path set crop server truth`, `crop` being a
//! `Crop::name` and `truth` `base(bonus)` for a gain or the level. `free` reads without the
//! character restriction, for the comparison the default was chosen from. It also decides each
//! crop with the floors alone (the among-digits rule off) and prints both tables and every crop
//! whose result the rule changed. The crops are local research data (docs/qa/bond-engine.md says
//! how they were made), never committed.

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
use fga_sensing::readers::bond::{BondConfig, Crop, Value, decide, observe_with};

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
    min_right_digit: Option<f32>,
    min_right_text: Option<f64>,
    reasons: BTreeMap<&'static str, usize>,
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

fn shown(value: Value) -> Option<String> {
    match value {
        Value::Gain { base, bonus } => Some(format!("{base}({bonus})")),
        Value::Level(level) => Some(level.to_string()),
        Value::Unknown(_) => None,
    }
}

fn run(model: &Path, index: &Path, output: &Path, free: bool) -> Result<(), String> {
    let rows = load_index(index)?;
    let backend =
        TractBackend::load_file_with(model, TractSettings::default()).map_err(|e| e.to_string())?;
    let mut recognizer = Recognizer::new(backend).map_err(|e| e.to_string())?;
    let config = BondConfig {
        restricted: !free,
        ..BondConfig::default()
    };
    println!("config: {config:?}, model width {}", recognizer.min_width());

    let mut tsv = String::from(
        "path\tset\tcrop\tserver\ttruth\ttext\tconfidence\tdigit\tvalue\treason\tresult\tms\tamong\trule\tfloors\tink\n",
    );
    let mut tallies: BTreeMap<(String, &'static str, String), Tally> = BTreeMap::new();
    let mut details = Vec::new();
    let mut times: BTreeMap<&'static str, Vec<f64>> = BTreeMap::new();
    let floors_config = BondConfig {
        among_digits: None,
        ..config.clone()
    };
    let mut comparison = before_after::BeforeAfter::default();
    for row in &rows {
        let image = samples::load_gray(&row.path)?;
        let started = Instant::now();
        let seen =
            observe_with(&mut recognizer, row.crop, &config, &image).map_err(|e| e.to_string())?;
        let ms = started.elapsed().as_secs_f64() * 1000.0;
        times.entry(row.crop.name()).or_default().push(ms);
        let floors = decide(seen.clone(), row.crop, &floors_config);
        let read = decide(seen, row.crop, &config);
        let tally = tallies
            .entry((row.set.clone(), row.crop.name(), row.server.clone()))
            .or_default();
        let value = shown(read.value);
        let result = match (&value, read.value.reason()) {
            (Some(v), _) if *v == row.truth => {
                tally.right += 1;
                if let Some(d) = read.digit_confidence {
                    tally.min_right_digit = Some(tally.min_right_digit.map_or(d, |m| m.min(d)));
                }
                let c = read.observation.confidence;
                tally.min_right_text = Some(tally.min_right_text.map_or(c, |m| m.min(c)));
                "right"
            }
            (Some(_), _) => {
                tally.wrong += 1;
                "WRONG"
            }
            (None, reason) => {
                tally.unknown += 1;
                *tally
                    .reasons
                    .entry(reason.map_or("", |r| r.name()))
                    .or_default() += 1;
                "unknown"
            }
        };
        let o = &read.observation;
        let floors_result = match shown(floors.value) {
            Some(v) if v == row.truth => "right",
            Some(_) => "WRONG",
            None => "unknown",
        };
        comparison.add(&row.set, floors_result, result, || {
            format!(
                "{} [{} {}] truth {} text {:?} conf {:.5} digit {:?} among {:?} rule {:?}",
                row.path.display(),
                row.crop.name(),
                row.server,
                row.truth,
                o.text,
                o.confidence,
                read.digit_confidence,
                read.digit_confidence_among_digits,
                read.accepted_by.map(|a| a.name())
            )
        });
        if result != "right" {
            details.push(format!(
                "  {result} {} [{} {} {}] truth {} text {:?} conf {:.5} digit {:?} reason {:?}",
                row.path.display(),
                row.set,
                row.crop.name(),
                row.server,
                row.truth,
                o.text,
                o.confidence,
                read.digit_confidence,
                read.value.reason().map(|r| r.name())
            ));
        }
        let _ = writeln!(
            tsv,
            "{}\t{}\t{}\t{}\t{}\t{}\t{:.5}\t{}\t{}\t{}\t{}\t{ms:.2}\t{}\t{}\t{}\t{}",
            row.path.display(),
            row.set,
            row.crop.name(),
            row.server,
            row.truth,
            o.text,
            o.confidence,
            read.digit_confidence
                .map_or_else(String::new, |d| format!("{d:.4}")),
            value.unwrap_or_default(),
            read.value.reason().map_or("", |r| r.name()),
            result,
            read.digit_confidence_among_digits
                .map_or_else(String::new, |d| format!("{d:.4}")),
            read.accepted_by.map_or("", |a| a.name()),
            floors_result,
            o.ink_runs
                .iter()
                .map(|(a, b)| format!("{a}-{b}"))
                .collect::<Vec<_>>()
                .join(","),
        );
    }
    std::fs::write(output, tsv).map_err(|e| format!("{}: {e}", output.display()))?;
    comparison.print();

    println!(
        "set / crop / server: right unknown WRONG | min digit, min text of right | unknown reasons"
    );
    let mut totals = (0, 0, 0);
    for ((set, crop, server), t) in &tallies {
        totals.0 += t.right;
        totals.1 += t.unknown;
        totals.2 += t.wrong;
        println!(
            "  {set:6} {crop:5} {server} {:4} {:3} {:3} | {} {} | {:?}",
            t.right,
            t.unknown,
            t.wrong,
            t.min_right_digit
                .map_or_else(|| "-".to_owned(), |d| format!("{d:.4}")),
            t.min_right_text
                .map_or_else(|| "-".to_owned(), |d| format!("{d:.4}")),
            t.reasons
        );
    }
    println!(
        "total: {} crops, right {}, unknown {}, WRONG {}",
        rows.len(),
        totals.0,
        totals.1,
        totals.2
    );
    println!("not right:");
    for line in &details {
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
    let (model, index, output, free) = match args.as_slice() {
        [model, index, output] => (model, index, output, false),
        [model, index, output, mode] if mode == "free" => (model, index, output, true),
        _ => {
            eprintln!("usage: bond_eval <model.onnx> <index.tsv> <output.tsv> [free]");
            return ExitCode::FAILURE;
        }
    };
    match run(Path::new(model), Path::new(index), Path::new(output), free) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("{e}");
            ExitCode::FAILURE
        }
    }
}
