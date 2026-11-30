//! Runs the skill level reader (`readers::skill_level`) on local crops with the engine's model
//! settings and prints right / unknown / WRONG per set, crop kind and server, the weakest digit
//! confidence of the right reads, and every crop that is not right.
//!
//! cargo run --release -p fga-sensing --features tract --example skill_level_eval -- \
//!     <model.onnx> <index.tsv> <output.tsv>
//!
//! `index.tsv` has a header and the columns `path set crop server truth`, `crop` being a
//! `Crop::name`. The crops are local research data (docs/qa/skill-level-engine.md says how they
//! were made), never committed. Each crop is also decided with the floors alone (the among-digits
//! rule off); both tables and every crop whose result the rule changed are printed.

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
use fga_sensing::readers::skill_level::{Crop, Level, SkillLevelConfig, decide, observe_with};

struct Row {
    path: PathBuf,
    set: String,
    crop: Crop,
    server: String,
    truth: u8,
}

#[derive(Default)]
struct Tally {
    right: usize,
    unknown: usize,
    wrong: usize,
    min_right_digit: Option<f32>,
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
                truth: truth.parse().map_err(|e| format!("{line}: {e}"))?,
            })
        })
        .collect()
}

fn run(model: &Path, index: &Path, output: &Path) -> Result<(), String> {
    let rows = load_index(index)?;
    let backend =
        TractBackend::load_file_with(model, TractSettings::default()).map_err(|e| e.to_string())?;
    let mut recognizer = Recognizer::new(backend).map_err(|e| e.to_string())?;
    let config = SkillLevelConfig::default();
    println!("config: {config:?}, model width {}", recognizer.min_width());

    let mut tsv = String::from(
        "path\tset\tcrop\tserver\ttruth\ttext\tconfidence\tdigit\tchars\tlevel\treason\tresult\tms\tamong\trule\tfloors\n",
    );
    let mut tallies: BTreeMap<(String, &'static str, String), Tally> = BTreeMap::new();
    let mut details = Vec::new();
    let mut times = Vec::new();
    let floors_config = SkillLevelConfig {
        among_digits: None,
        ..config.clone()
    };
    let mut comparison = before_after::BeforeAfter::default();
    for row in &rows {
        let image = samples::load_gray(&row.path)?;
        let started = Instant::now();
        let seen =
            observe_with(&mut recognizer, row.crop, &config, &image).map_err(|e| e.to_string())?;
        times.push(started.elapsed().as_secs_f64() * 1000.0);
        let floors = decide(seen.clone(), row.crop, &floors_config);
        let read = decide(seen, row.crop, &config);
        let tally = tallies
            .entry((row.set.clone(), row.crop.name(), row.server.clone()))
            .or_default();
        let result = match read.level {
            Level::Value(v) if v == row.truth => {
                tally.right += 1;
                if let Some(d) = read.digit_confidence {
                    tally.min_right_digit = Some(tally.min_right_digit.map_or(d, |m| m.min(d)));
                }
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
        let o = &read.observation;
        let floors_result = match floors.level {
            Level::Value(v) if v == row.truth => "right",
            Level::Value(_) => "WRONG",
            Level::Unknown(_) => "unknown",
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
                read.level.reason().map(|r| r.name())
            ));
        }
        let chars: Vec<String> = o
            .char_confidences
            .iter()
            .map(|c| format!("{c:.4}"))
            .collect();
        let _ = writeln!(
            tsv,
            "{}\t{}\t{}\t{}\t{}\t{}\t{:.5}\t{}\t{}\t{}\t{}\t{}\t{:.2}\t{}\t{}\t{}",
            row.path.display(),
            row.set,
            row.crop.name(),
            row.server,
            row.truth,
            o.text,
            o.confidence,
            read.digit_confidence
                .map_or_else(String::new, |d| format!("{d:.4}")),
            chars.join(","),
            read.level
                .value()
                .map_or_else(String::new, |v| v.to_string()),
            read.level.reason().map_or("", |r| r.name()),
            result,
            times.last().copied().unwrap_or_default(),
            read.digit_confidence_among_digits
                .map_or_else(String::new, |d| format!("{d:.4}")),
            read.accepted_by.map_or("", |a| a.name()),
            floors_result,
        );
    }
    std::fs::write(output, tsv).map_err(|e| format!("{}: {e}", output.display()))?;
    comparison.print();

    println!(
        "set / crop / server: right unknown WRONG | min digit conf of right reads | unknown reasons"
    );
    let mut totals = (0, 0, 0);
    for ((set, crop, server), t) in &tallies {
        totals.0 += t.right;
        totals.1 += t.unknown;
        totals.2 += t.wrong;
        println!(
            "  {set:5} {crop:15} {server} {:4} {:3} {:3} | {} | {:?}",
            t.right,
            t.unknown,
            t.wrong,
            t.min_right_digit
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
    times.sort_by(f64::total_cmp);
    if let Some(median) = times.get(times.len() / 2) {
        println!("median ms per crop {median:.2}");
    }
    Ok(())
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [model, index, output] = args.as_slice() else {
        eprintln!("usage: skill_level_eval <model.onnx> <index.tsv> <output.tsv>");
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
