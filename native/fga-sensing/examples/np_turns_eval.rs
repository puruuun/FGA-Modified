//! Runs the NP change turns reader (`readers::np_turns`) on local crops with the engine's model
//! settings and prints right / unknown / WRONG per set and server, separately for crops with a
//! banner and without one, the weakest digit confidence of the right reads, the strongest digit
//! confidence of any read, and every crop that is WRONG or a banner that was not read.
//!
//! cargo run --release -p fga-sensing --features tract --example np_turns_eval -- \
//!     <model.onnx> <index.tsv> <output.tsv>
//!
//! `index.tsv` has a header and the columns `path set server truth`, `truth` being the turns the
//! banner shows or `none` without a banner. The crops are local research data
//! (docs/qa/np-turns-engine.md says how they were made), never committed.

#[path = "../tests/support/samples.rs"]
mod samples;

use std::collections::BTreeMap;
use std::fmt::Write as _;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::Instant;

use fga_sensing::Recognizer;
use fga_sensing::backend::{TractBackend, TractSettings};
use fga_sensing::readers::np_turns::{NpTurnsConfig, Turns, decide, observe_with};

struct Row {
    path: PathBuf,
    set: String,
    server: String,
    /// `None` without a banner.
    truth: Option<u8>,
}

#[derive(Default)]
struct Tally {
    right: usize,
    unknown: usize,
    wrong: usize,
    min_right_digit: Option<f32>,
    max_digit: Option<f32>,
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
                digit => Some(digit.parse().map_err(|e| format!("{line}: {e}"))?),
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

fn run(model: &Path, index: &Path, output: &Path) -> Result<(), String> {
    let rows = load_index(index)?;
    let backend =
        TractBackend::load_file_with(model, TractSettings::default()).map_err(|e| e.to_string())?;
    let mut recognizer = Recognizer::new(backend).map_err(|e| e.to_string())?;
    let config = NpTurnsConfig::default();
    println!("config: {config:?}, model width {}", recognizer.min_width());

    let mut tsv = String::from(
        "path\tset\tserver\ttruth\ttext\tconfidence\tdigit\tturns\treason\tresult\tms\n",
    );
    let mut tallies: BTreeMap<(String, &'static str, String), Tally> = BTreeMap::new();
    let mut details = Vec::new();
    let mut times = Vec::new();
    for row in &rows {
        let image = samples::load_gray(&row.path)?;
        let started = Instant::now();
        let seen = observe_with(&mut recognizer, &config, &image).map_err(|e| e.to_string())?;
        times.push(started.elapsed().as_secs_f64() * 1000.0);
        let read = decide(seen, &config);
        let banner = if row.truth.is_some() {
            "banner"
        } else {
            "none"
        };
        let tally = tallies
            .entry((row.set.clone(), banner, row.server.clone()))
            .or_default();
        if let Some(d) = read.digit_confidence {
            tally.max_digit = Some(tally.max_digit.map_or(d, |m| m.max(d)));
        }
        let result = match (read.turns, row.truth) {
            (Turns::Value(v), Some(truth)) if v == truth => {
                tally.right += 1;
                if let Some(d) = read.digit_confidence {
                    tally.min_right_digit = Some(tally.min_right_digit.map_or(d, |m| m.min(d)));
                }
                "right"
            }
            (Turns::Value(_), _) => {
                tally.wrong += 1;
                "WRONG"
            }
            (Turns::Unknown(reason), _) => {
                tally.unknown += 1;
                *tally.reasons.entry(reason.name()).or_default() += 1;
                "unknown"
            }
        };
        let o = &read.observation;
        let truth = row
            .truth
            .map_or_else(|| "none".to_owned(), |t| t.to_string());
        if result == "WRONG" || (result == "unknown" && row.truth.is_some()) {
            details.push(format!(
                "  {result} {} [{} {}] truth {truth} text {:?} conf {:.5} digit {:?} reason {:?}",
                row.path.display(),
                row.set,
                row.server,
                o.text,
                o.confidence,
                read.digit_confidence,
                read.turns.reason().map(|r| r.name())
            ));
        }
        let _ = writeln!(
            tsv,
            "{}\t{}\t{}\t{truth}\t{}\t{:.5}\t{}\t{}\t{}\t{}\t{:.2}",
            row.path.display(),
            row.set,
            row.server,
            o.text,
            o.confidence,
            read.digit_confidence
                .map_or_else(String::new, |d| format!("{d:.4}")),
            read.turns
                .value()
                .map_or_else(String::new, |v| v.to_string()),
            read.turns.reason().map_or("", |r| r.name()),
            result,
            times.last().copied().unwrap_or_default()
        );
    }
    std::fs::write(output, tsv).map_err(|e| format!("{}: {e}", output.display()))?;

    println!(
        "set / banner / server: right unknown WRONG | min digit of right | max digit | unknown reasons"
    );
    let mut totals = (0, 0, 0);
    for ((set, banner, server), t) in &tallies {
        totals.0 += t.right;
        totals.1 += t.unknown;
        totals.2 += t.wrong;
        println!(
            "  {set:6} {banner:6} {server} {:4} {:3} {:3} | {} | {} | {:?}",
            t.right,
            t.unknown,
            t.wrong,
            show(t.min_right_digit),
            show(t.max_digit),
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
    println!("WRONG, or a banner not read:");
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
        eprintln!("usage: np_turns_eval <model.onnx> <index.tsv> <output.tsv>");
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
