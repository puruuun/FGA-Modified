// #924, docs/agents/rust-native.md

#[path = "../../fga-sensing/tests/support/samples.rs"]
mod samples;

use std::collections::HashMap;
use std::collections::hash_map::Entry;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::{Duration, Instant};

use fga_ffi::probes::stages::{
    Body, StageEngine, StageRead, korean_load_stages, load_engine, main_load_stages, read_body,
    whole_answer,
};
use fga_ffi::probes::tract_settings;
use fga_ffi::score_engine::{Engine, ScoreModel, settings};
use fga_sensing::Recognizer;
use fga_sensing::backend::{TractBackend, TractSettings};
use fga_sensing::image::GrayImage;
use fga_sensing::stages::LoadStages;
use serde_json::Value;

const USAGE: &str = "usage: ocr_stages <model.onnx> <samples dir> [--korean <model.onnx>] \
                     [--local <dir>] [--bodies <bodies.json>] [--threads <count>] \
                     [--width <columns>] [--repeat <count>]";
const SCORE_ALLOWED: &str = "+/0123456789";
const STAGES: [&str; 11] = [
    "total",
    "allowed",
    "prepare",
    "input",
    "inference",
    "output",
    "check",
    "outputFree",
    "decode",
    "free",
    "rest",
];
const MAX_LISTED: usize = 10;

struct Args {
    model: PathBuf,
    samples: PathBuf,
    korean: Option<PathBuf>,
    local: Option<PathBuf>,
    bodies: PathBuf,
    settings: TractSettings,
    repeat: usize,
}

struct Item {
    group: &'static str,
    body: Body,
    allowed: &'static str,
    crop: GrayImage,
    source: String,
}

struct Measured {
    group: &'static str,
    reads: Vec<StageRead>,
    unsplit: usize,
}

fn main() -> ExitCode {
    match parse_args().and_then(|args| run(&args)) {
        Ok(true) => ExitCode::SUCCESS,
        Ok(false) => ExitCode::FAILURE,
        Err(error) => {
            eprintln!("{error}");
            ExitCode::from(2)
        }
    }
}

fn repo_root() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../..")
}

fn parse_args() -> Result<Args, String> {
    let mut args = std::env::args().skip(1);
    let mut next = || args.next().ok_or_else(|| USAGE.to_owned());
    let model = PathBuf::from(next()?);
    let samples = PathBuf::from(next()?);
    let product = settings();
    let mut parsed = Args {
        model,
        samples,
        korean: None,
        local: None,
        bodies: repo_root().join("docs/reference-images/ocr-stages/bodies.json"),
        settings: product,
        repeat: 1,
    };
    let mut width = i32::try_from(product.min_width).map_err(|e| e.to_string())?;
    let mut threads = i32::try_from(product.threads).map_err(|e| e.to_string())?;
    let number = |text: String| text.parse::<i32>().map_err(|e| format!("{text}: {e}"));
    while let Ok(flag) = next() {
        match flag.as_str() {
            "--korean" => parsed.korean = Some(PathBuf::from(next()?)),
            "--local" => parsed.local = Some(PathBuf::from(next()?)),
            "--bodies" => parsed.bodies = PathBuf::from(next()?),
            "--threads" => threads = number(next()?)?,
            "--width" => width = number(next()?)?,
            "--repeat" => {
                parsed.repeat = usize::try_from(number(next()?)?)
                    .ok()
                    .filter(|&n| n > 0)
                    .ok_or("--repeat needs a count above 0")?;
            }
            _ => return Err(format!("unknown argument {flag}\n{USAGE}")),
        }
    }
    parsed.settings = tract_settings(width, threads)?;
    Ok(parsed)
}

fn group_of(body: Body) -> &'static str {
    match body {
        Body::Recognize => "recognize",
        Body::Score => "score",
        Body::NpLevel => "npLevel",
        Body::SkillLevel(_) => "skillLevel",
        Body::NpTurns => "npTurns",
        Body::Bond(_) => "bond",
        Body::Weekly(crop) if crop.is_korean() => "weekly.kr",
        Body::Weekly(crop) if crop.is_ap() => "weekly.ap",
        Body::Weekly(_) => "weekly.text",
        Body::GiftCount => "giftCount",
    }
}

fn reader_code(reader: &str) -> Result<i32, String> {
    Ok(match reader {
        "npLevel" => 2,
        "skillLevel" => 3,
        "npTurns" => 4,
        "bond" => 5,
        "weekly" => 6,
        "giftCount" => 7,
        _ => return Err(format!("unknown reader {reader}")),
    })
}

fn cut(frame: &GrayImage, x: usize, y: usize, w: usize, h: usize) -> Result<GrayImage, String> {
    if x + w > frame.width() || y + h > frame.height() {
        return Err(format!(
            "{x},{y} {w}x{h} is outside the {}x{} frame",
            frame.width(),
            frame.height()
        ));
    }
    let pixels = (y..y + h)
        .flat_map(|row| {
            let start = row * frame.width() + x;
            frame.pixels().get(start..start + w).unwrap_or_default()
        })
        .copied()
        .collect();
    GrayImage::new(w, h, pixels).map_err(|e| e.to_string())
}

fn score_items(dir: &Path) -> Result<Vec<Item>, String> {
    let index = samples::load_index(dir)?;
    let mut items = Vec::with_capacity(index.len() * 3);
    for (group, body, allowed) in [
        ("recognize", Body::Recognize, ""),
        ("recognize.allowed", Body::Recognize, SCORE_ALLOWED),
        ("score", Body::Score, ""),
    ] {
        for sample in &index {
            items.push(Item {
                group,
                body,
                allowed,
                crop: samples::load_gray(&dir.join(&sample.file))?,
                source: sample.file.clone(),
            });
        }
    }
    Ok(items)
}

fn body_items(args: &Args, skipped: &mut Vec<String>) -> Result<Vec<Item>, String> {
    let text = std::fs::read_to_string(&args.bodies)
        .map_err(|e| format!("{}: {e}", args.bodies.display()))?;
    let value: Value = serde_json::from_str(&text).map_err(|e| format!("bodies: {e}"))?;
    let rows = value["bodies"].as_array().ok_or("bodies has no list")?;
    let mut frames: HashMap<String, GrayImage> = HashMap::new();
    let mut items = Vec::new();
    for row in rows {
        let field = |key: &str| row.get(key).and_then(Value::as_u64);
        let reader = row["reader"].as_str().ok_or("a body without reader")?;
        let crop = i32::try_from(field("crop").unwrap_or(0)).map_err(|e| e.to_string())?;
        let body = Body::from_codes(reader_code(reader)?, crop)?;
        if body.korean() && args.korean.is_none() {
            skipped.push(format!("{} (no --korean)", body.name()));
            continue;
        }
        let image = if let Some(local) = row["local"].as_str() {
            match args.local.as_ref().map(|dir| dir.join(local)) {
                Some(path) if path.is_file() => samples::load_gray(&path)?,
                _ => {
                    skipped.push(format!("{} {local} (not in --local)", body.name()));
                    continue;
                }
            }
        } else {
            let file = row["file"].as_str().ok_or("a body without file")?;
            let frame = match frames.entry(file.to_owned()) {
                Entry::Occupied(entry) => entry.into_mut(),
                Entry::Vacant(entry) => entry.insert(samples::load_gray(&repo_root().join(file))?),
            };
            let size = |key: &str| {
                field(key)
                    .and_then(|v| usize::try_from(v).ok())
                    .ok_or_else(|| format!("{file}: no {key}"))
            };
            cut(frame, size("x")?, size("y")?, size("w")?, size("h")?)
                .map_err(|e| format!("{file}: {e}"))?
        };
        let source = row["local"]
            .as_str()
            .or_else(|| row["file"].as_str())
            .unwrap_or_default()
            .to_owned();
        items.push(Item {
            group: group_of(body),
            body,
            allowed: "",
            crop: image,
            source,
        });
    }
    Ok(items)
}

fn groups(items: &[Item]) -> Vec<&'static str> {
    let mut seen = Vec::new();
    for item in items {
        if !seen.contains(&item.group) {
            seen.push(item.group);
        }
    }
    seen
}

fn timed_read(engine: &mut StageEngine, item: &Item) -> Result<StageRead, String> {
    read_body(engine, item.body, &item.crop, item.allowed)
        .map_err(|e| format!("{} {}: {e}", item.group, item.source))
}

fn product_recognizer(path: &Path) -> Result<Recognizer<TractBackend>, String> {
    let backend = TractBackend::load_file_with(path, settings()).map_err(|e| e.to_string())?;
    Recognizer::new(backend).map_err(|e| e.to_string())
}

fn stage_values(read: &StageRead) -> [Option<Duration>; 11] {
    let stage =
        |pick: fn(&fga_sensing::stages::ReadStages) -> Duration| read.stages.map(|s| pick(&s));
    [
        Some(read.total),
        read.allowed,
        stage(|s| s.prepare),
        stage(|s| s.input),
        stage(|s| s.inference),
        stage(|s| s.output),
        stage(|s| s.check),
        stage(|s| s.output_free),
        stage(|s| s.decode),
        stage(|s| s.free),
        Some(read.rest()),
    ]
}

fn rank(sorted: &[u128], p: f64) -> Option<u128> {
    let n = sorted.len();
    if n == 0 {
        return None;
    }
    let at = ((p * n as f64).ceil() as usize).clamp(1, n) - 1;
    sorted.get(at).copied()
}

fn stats(values: impl Iterator<Item = Duration>) -> [Option<u128>; 3] {
    let mut sorted: Vec<u128> = values.map(|d| d.as_micros()).collect();
    sorted.sort_unstable();
    [
        rank(&sorted, 0.5),
        rank(&sorted, 0.9),
        sorted.last().copied(),
    ]
}

fn cell(value: Option<u128>) -> String {
    value.map_or("-".to_owned(), |v| v.to_string())
}

fn print_tables(measured: &[Measured]) {
    for (title, which) in [("median", 0), ("90%", 1), ("max", 2)] {
        println!();
        println!("{title} per read, microseconds");
        println!();
        println!("| body | reads | split | {} |", STAGES.join(" | "));
        println!("|---|---:|---:|{}", "---:|".repeat(STAGES.len()));
        for group in measured {
            let cells: Vec<String> = (0..STAGES.len())
                .map(|stage| {
                    let values = group
                        .reads
                        .iter()
                        .filter_map(|read| stage_values(read).get(stage).copied().flatten());
                    cell(stats(values)[which])
                })
                .collect();
            println!(
                "| {} | {} | {} | {} |",
                group.group,
                group.reads.len(),
                group.reads.len() - group.unsplit,
                cells.join(" | ")
            );
        }
    }
}

fn load_line(what: &str, total: Duration, stages: Option<LoadStages>) {
    let part = |pick: fn(&LoadStages) -> Duration| cell(stages.map(|s| pick(&s).as_micros()));
    println!(
        "| {what} | {} | {} | {} | {} | {} |",
        total.as_micros(),
        part(|s| s.parse),
        part(|s| s.analyse),
        part(|s| s.plan),
        part(|s| s.finish)
    );
}

fn first_line(what: &str, read: &StageRead) {
    let values = stage_values(read).map(|v| cell(v.map(|d| d.as_micros())));
    println!("| {what} | {} |", values.join(" | "));
}

fn run(args: &Args) -> Result<bool, String> {
    let mut skipped = Vec::new();
    let mut items = score_items(&args.samples)?;
    items.extend(body_items(args, &mut skipped)?);
    let product_setting = args.settings == settings();

    let started = Instant::now();
    let mut engine = load_engine(&args.model, args.settings)?;
    let main_load = (started.elapsed(), main_load_stages(&engine));
    let mut korean_load = None;
    let mut firsts: Vec<(String, StageRead)> = Vec::new();
    let mut measured = Vec::new();
    let mut wholes = Vec::with_capacity(items.len());

    for group in groups(&items) {
        let members: Vec<&Item> = items.iter().filter(|i| i.group == group).collect();
        let Some(first) = members.first() else {
            continue;
        };
        if first.body.korean() && !engine.has_korean() {
            let path = args.korean.as_ref().ok_or("--korean is needed")?;
            let started = Instant::now();
            engine.load_korean(path)?;
            korean_load = Some((started.elapsed(), korean_load_stages(&engine)));
        }
        let warm = timed_read(&mut engine, first)?;
        if firsts.is_empty() || (first.body.korean() && firsts.len() == 1) {
            firsts.push((format!("first read after load ({group})"), warm));
        }
        let mut reads = Vec::with_capacity(members.len() * args.repeat);
        for _ in 0..args.repeat {
            for item in &members {
                let read = timed_read(&mut engine, item)?;
                if reads.len() < members.len() {
                    wholes.push((*item, read.whole.clone()));
                }
                reads.push(read);
            }
        }
        let unsplit = reads.iter().filter(|r| r.stages.is_none()).count();
        measured.push(Measured {
            group,
            reads,
            unsplit,
        });
    }
    drop(engine);

    println!(
        "model {} min_width {} threads {} repeat {} tract-threads built {}",
        args.model
            .file_name()
            .map_or(String::new(), |name| name.to_string_lossy().into_owned()),
        args.settings.min_width,
        args.settings.threads,
        args.repeat,
        fga_ffi::probes::TRACT_THREADS_BUILT
    );
    println!();
    println!("| load | total | parse | analyse | plan | finish |");
    println!("|---|---:|---:|---:|---:|---:|");
    load_line("main model", main_load.0, main_load.1);
    if let Some((total, stages)) = korean_load {
        load_line("Korean model", total, stages);
    }
    println!();
    println!("| first read | {} |", STAGES.join(" | "));
    println!("|---|{}", "---:|".repeat(STAGES.len()));
    for (what, read) in &firsts {
        first_line(what, read);
    }
    print_tables(&measured);
    if !skipped.is_empty() {
        println!();
        println!("not read: {}", skipped.join(", "));
    }

    println!();
    if !product_setting {
        println!(
            "product comparison: skipped, the setting differs from the product's {:?}",
            settings()
        );
        return Ok(true);
    }
    let mut product = Engine::new(product_recognizer(&args.model)?, product_recognizer);
    if let Some(path) = &args.korean {
        product.load_korean(path)?;
    }
    let mut differences = Vec::new();
    for (item, staged) in &wholes {
        let answer = whole_answer(&mut product, item.body, &item.crop, item.allowed)?;
        if &answer != staged {
            differences.push(format!(
                "{} {}: staged {staged} product {answer}",
                item.group, item.source
            ));
        }
    }
    println!(
        "product comparison: {} of {} reads equal (Debug of the whole answer, staged engine \
         against Engine<TractBackend> at the product setting)",
        wholes.len() - differences.len(),
        wholes.len()
    );
    for difference in differences.iter().take(MAX_LISTED) {
        println!("  {difference}");
    }
    Ok(differences.is_empty())
}
