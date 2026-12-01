//! Runs the gift box count reader (`readers::gift_count`) on local crops with the engine's model
//! settings and prints right / unknown / WRONG per set and server, with and without the
//! among-digits rule, the weakest digit confidence of the right reads, and every crop that is WRONG
//! or not read. `--free` adds what the recogniser says without the allowed set.
//!
//! cargo run --release -p fga-sensing --features tract --example gift_count_eval -- \
//!     <model.onnx> <index.tsv> <output.tsv> [--width 320] [--free]
//!
//! `index.tsv` has a header and the columns `path set server truth`, `truth` being the count the
//! crop shows, or `none` when it shows no count. The crops are local research data
//! (docs/qa/gift-count-engine.md says how they were made), never committed.

#[path = "../tests/support/samples.rs"]
mod samples;

use std::collections::BTreeMap;
use std::fmt::Write as _;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::Instant;

use fga_sensing::Recognizer;
use fga_sensing::backend::{TractBackend, TractSettings};
use fga_sensing::readers::among_digits::AmongDigitsRule;
use fga_sensing::readers::gift_count::{Count, GiftCountConfig, ROW_TRIM, decide, observe_with};
use fga_sensing::readers::support_score::RowTrim;

struct Row {
    path: PathBuf,
    set: String,
    server: String,
    /// `None` when the crop shows no count.
    truth: Option<u16>,
}

#[derive(Default)]
struct Tally {
    right: usize,
    unknown: usize,
    wrong: usize,
    min_right_digit: Option<f32>,
    max_wrong_digit: Option<f32>,
    reasons: BTreeMap<&'static str, usize>,
}

fn load_index(path: &Path) -> Result<Vec<Row>, String> {
    let text = std::fs::read_to_string(path).map_err(|e| format!("{}: {e}", path.display()))?;
    text.lines()
        .skip(1)
        .filter(|line| !line.trim().is_empty())
        .map(|line| {
            let fields: Vec<&str> = line.split('\t').collect();
            let [path, set, server, truth] = fields.as_slice() else {
                return Err(format!("bad index row: {line}"));
            };
            let truth = match *truth {
                "none" => None,
                n => Some(n.parse().map_err(|e| format!("{line}: {e}"))?),
            };
            Ok(Row {
                path: PathBuf::from(path),
                set: (*set).to_owned(),
                server: (*server).to_owned(),
                truth,
            })
        })
        .collect()
}

fn show(d: Option<f32>) -> String {
    d.map_or_else(|| "-".to_owned(), |d| format!("{d:.4}"))
}

fn run(
    model: &Path,
    index: &Path,
    output: &Path,
    width: usize,
    free: bool,
    trim: RowTrim,
) -> Result<(), String> {
    let rows = load_index(index)?;
    let settings = TractSettings {
        min_width: width,
        ..TractSettings::default()
    };
    let backend = TractBackend::load_file_with(model, settings).map_err(|e| e.to_string())?;
    let mut recognizer = Recognizer::new(backend).map_err(|e| e.to_string())?;
    let floors = GiftCountConfig {
        row_trim: trim,
        among_digits: None,
        ..GiftCountConfig::default()
    };
    let recovery = GiftCountConfig {
        row_trim: trim,
        among_digits: Some(AmongDigitsRule::default()),
        ..GiftCountConfig::default()
    };
    println!("config: {floors:?}, model width {}", recognizer.min_width());

    let mut tsv = String::from(
        "path\tset\tserver\ttruth\ttext\tconfidence\tchars\tdigit\tamong\tcount\treason\tresult\tcount_among\tresult_among\tfree\tms\n",
    );
    let mut tallies: BTreeMap<(String, String, bool), Tally> = BTreeMap::new();
    let mut details = Vec::new();
    let mut times = Vec::new();
    for row in &rows {
        let image = samples::load_gray(&row.path)?;
        let started = Instant::now();
        let seen = observe_with(&mut recognizer, &floors, &image).map_err(|e| e.to_string())?;
        times.push(started.elapsed().as_secs_f64() * 1000.0);
        let free_text = if free {
            let decoded = recognizer
                .recognize(&trim.apply(&image).map_err(|e| e.to_string())?, None)
                .map_err(|e| e.to_string())?;
            format!("{} {:?}", decoded.text, decoded.char_confidences)
        } else {
            String::new()
        };
        for (with_rule, config) in [(false, &floors), (true, &recovery)] {
            let read = decide(seen.clone(), config);
            let tally = tallies
                .entry((row.set.clone(), row.server.clone(), with_rule))
                .or_default();
            let result = match (read.count, row.truth) {
                (Count::Value(v), Some(truth)) if v == truth => {
                    tally.right += 1;
                    if let Some(d) = read.digit_confidence {
                        tally.min_right_digit = Some(tally.min_right_digit.map_or(d, |m| m.min(d)));
                    }
                    "right"
                }
                (Count::Value(_), _) => {
                    tally.wrong += 1;
                    if let Some(d) = read.digit_confidence {
                        tally.max_wrong_digit = Some(tally.max_wrong_digit.map_or(d, |m| m.max(d)));
                    }
                    "WRONG"
                }
                (Count::Unknown(reason), _) => {
                    tally.unknown += 1;
                    *tally.reasons.entry(reason.name()).or_default() += 1;
                    "unknown"
                }
            };
            if with_rule && result != "right" {
                details.push(format!(
                    "  {result} {} [{} {}] truth {:?} text {:?} conf {:.5} chars {:?} among {:?} reason {:?} free {free_text}",
                    row.path.display(),
                    row.set,
                    row.server,
                    row.truth,
                    seen.text,
                    seen.confidence,
                    seen.char_confidences,
                    read.digit_confidence_among_digits,
                    read.count.reason().map(|r| r.name())
                ));
            } else if !with_rule && result == "WRONG" {
                details.push(format!(
                    "  WRONG(floors) {} [{} {}] truth {:?} text {:?} chars {:?}",
                    row.path.display(),
                    row.set,
                    row.server,
                    row.truth,
                    seen.text,
                    seen.char_confidences
                ));
            }
            if !with_rule {
                let _ = write!(
                    tsv,
                    "{}\t{}\t{}\t{}\t{}\t{:.5}\t{:?}\t{}\t{}\t{}\t{}\t{}",
                    row.path.display(),
                    row.set,
                    row.server,
                    row.truth
                        .map_or_else(|| "none".to_owned(), |t| t.to_string()),
                    seen.text,
                    seen.confidence,
                    seen.char_confidences,
                    show(read.digit_confidence),
                    show(read.digit_confidence_among_digits),
                    read.count
                        .value()
                        .map_or_else(String::new, |v| v.to_string()),
                    read.count.reason().map_or("", |r| r.name()),
                    result
                );
            } else {
                let _ = writeln!(
                    tsv,
                    "\t{}\t{}\t{free_text}\t{:.2}",
                    read.count
                        .value()
                        .map_or_else(String::new, |v| v.to_string()),
                    result,
                    times.last().copied().unwrap_or_default()
                );
            }
        }
    }
    std::fs::write(output, tsv).map_err(|e| format!("{}: {e}", output.display()))?;

    println!(
        "set server rule: right unknown WRONG | min digit of right | max digit of wrong | reasons"
    );
    let mut totals: BTreeMap<bool, (usize, usize, usize)> = BTreeMap::new();
    for ((set, server, with_rule), t) in &tallies {
        let total = totals.entry(*with_rule).or_default();
        total.0 += t.right;
        total.1 += t.unknown;
        total.2 += t.wrong;
        println!(
            "  {set:10} {server} {:7} {:4} {:3} {:3} | {} | {} | {:?}",
            if *with_rule { "among" } else { "floors" },
            t.right,
            t.unknown,
            t.wrong,
            show(t.min_right_digit),
            show(t.max_wrong_digit),
            t.reasons
        );
    }
    for (with_rule, (right, unknown, wrong)) in &totals {
        println!(
            "total {}: {} crops, right {right}, unknown {unknown}, WRONG {wrong}",
            if *with_rule { "among" } else { "floors" },
            rows.len()
        );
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
    let mut args: Vec<String> = std::env::args().skip(1).collect();
    let free = args
        .iter()
        .position(|a| a == "--free")
        .map(|i| args.remove(i))
        .is_some();
    let width = match args.iter().position(|a| a == "--width") {
        Some(i) => {
            args.remove(i);
            if i >= args.len() {
                eprintln!("--width needs a value");
                return ExitCode::FAILURE;
            }
            match args.remove(i).parse() {
                Ok(w) => w,
                Err(e) => {
                    eprintln!("--width: {e}");
                    return ExitCode::FAILURE;
                }
            }
        }
        None => 320,
    };
    let trim = match args.iter().position(|a| a == "--trim") {
        Some(i) => {
            args.remove(i);
            if i >= args.len() {
                eprintln!("--trim needs T:B");
                return ExitCode::FAILURE;
            }
            let value = args.remove(i);
            let parsed = value.split_once(':').and_then(|(t, b)| {
                Some(RowTrim {
                    top: t.parse().ok()?,
                    bottom: b.parse().ok()?,
                })
            });
            match parsed {
                Some(trim) => trim,
                None => {
                    eprintln!("--trim: {value} is not T:B");
                    return ExitCode::FAILURE;
                }
            }
        }
        None => ROW_TRIM,
    };
    let [model, index, output] = args.as_slice() else {
        eprintln!(
            "usage: gift_count_eval <model.onnx> <index.tsv> <output.tsv> [--width 320] [--free] [--trim T:B]"
        );
        return ExitCode::FAILURE;
    };
    match run(
        Path::new(model),
        Path::new(index),
        Path::new(output),
        width,
        free,
        trim,
    ) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("{e}");
            ExitCode::FAILURE
        }
    }
}
