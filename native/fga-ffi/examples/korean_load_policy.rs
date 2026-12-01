//! The Korean recogniser's load policy on the product engine (issue #795), step by step, for a
//! memory measurement from outside: the engine is loaded, the Korean recogniser loaded into it,
//! the KR crops read, the Korean recogniser unloaded and the engine read again, as a KR weekly
//! route does. Before each step the tool prints `STAGE <name>` and waits for one line on stdin, so
//! a driver can read the process's memory at that point (docs/qa/weekly-engine.md, KR section);
//! it never sleeps or polls. Times are printed as `TIME <what> <ms>`.
//!
//! cargo run --release -p fga-ffi --example korean_load_policy -- <PP-OCRv6 model> <Korean model>
//!
//! The KR crops are the 16 local name and spot crops of `FGA_OCR_SAMPLES_KR` (never committed);
//! without it, the name band of the committed `Kr/weekly-route/30.png` is read 16 times instead.
//! The AP crop is that frame's panel AP.

use std::fs::File;
use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::Instant;

use fga_ffi::score_engine::{
    CODE_YES, load_entry, load_korean_entry, read_weekly_entry, unload_entry, unload_korean_entry,
    weekly_wire,
};
use fga_sensing::readers::weekly::Crop;

fn stage(name: &str) -> Result<(), String> {
    println!("STAGE {name}");
    let mut line = String::new();
    std::io::stdin()
        .lock()
        .read_line(&mut line)
        .map_err(|e| e.to_string())?;
    Ok(())
}

fn reference_images() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../docs/reference-images")
}

/// Gray as the app's OpenCV conversion makes it; a gray PNG as it is.
fn gray(path: &Path) -> Result<(Vec<u8>, usize, usize), String> {
    let file = File::open(path).map_err(|e| format!("{}: {e}", path.display()))?;
    let mut decoder = png::Decoder::new(BufReader::new(file));
    decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = decoder.read_info().map_err(|e| e.to_string())?;
    let mut buffer = vec![0u8; reader.output_buffer_size().ok_or("no buffer size")?];
    let info = reader.next_frame(&mut buffer).map_err(|e| e.to_string())?;
    let channels = info.color_type.samples();
    let pixels = buffer
        .get(..info.buffer_size())
        .ok_or("short frame")?
        .chunks_exact(channels)
        .map(|px| match px {
            [r, g, b, ..] => {
                let sum = u32::from(*r) * 4899 + u32::from(*g) * 9617 + u32::from(*b) * 1868;
                ((sum + (1 << 13)) >> 14) as u8
            }
            [g, ..] => *g,
            [] => 0,
        })
        .collect();
    Ok((pixels, info.width as usize, info.height as usize))
}

fn read(pixels: &[u8], crop: Crop, w: usize, h: usize) -> Result<f64, String> {
    let started = Instant::now();
    let reply = read_weekly_entry(
        |_| Ok(pixels.to_vec()),
        weekly_wire::crop_code(crop),
        w as i32,
        h as i32,
    );
    let ms = started.elapsed().as_secs_f64() * 1000.0;
    match reply.get(1) {
        Some(0) => Ok(ms),
        _ => Err(format!("{crop:?}: error reply {reply:?}")),
    }
}

fn median(mut values: Vec<f64>) -> f64 {
    values.sort_by(f64::total_cmp);
    values.get(values.len() / 2).copied().unwrap_or(f64::NAN)
}

fn run(model: &str, korean: &str) -> Result<(), String> {
    let (frame, width, _) = gray(&reference_images().join("Kr/weekly-route/30.png"))?;
    let mut korean_crops = Vec::new();
    match std::env::var_os("FGA_OCR_SAMPLES_KR").map(PathBuf::from) {
        Some(dir) => {
            for kind in ["name", "spot"] {
                for i in 1..=8 {
                    let (pixels, w, h) = gray(&dir.join(format!("{kind}-{i:02}.png")))?;
                    let crop = if kind == "name" {
                        Crop::KrName
                    } else {
                        Crop::KrSpot
                    };
                    korean_crops.push((pixels, crop, w, h));
                }
            }
        }
        None => {
            println!("FGA_OCR_SAMPLES_KR is not set: reading KR-30's name band 16 times");
            let (w, h) = Crop::KrName.size();
            let mut band = Vec::with_capacity(w * h);
            for row in 135..135 + h {
                let start = row * width + 778;
                band.extend_from_slice(
                    frame
                        .get(start..start + w)
                        .ok_or("the frame is too small")?,
                );
            }
            for _ in 0..16 {
                korean_crops.push((band.clone(), Crop::KrName, w, h));
            }
        }
    }
    let (w, h) = Crop::PanelAp.size();
    let mut ap = Vec::with_capacity(w * h);
    for row in 204..204 + h {
        let start = row * width + 819;
        ap.extend_from_slice(
            frame
                .get(start..start + w)
                .ok_or("the frame is too small")?,
        );
    }
    let read_ap = |times: usize| -> Result<f64, String> {
        let mut all = Vec::new();
        for _ in 0..times {
            all.push(read(&ap, Crop::PanelAp, w, h)?);
        }
        Ok(median(all))
    };

    stage("start")?;
    let started = Instant::now();
    let loaded = load_entry(|| Ok(model.to_owned()));
    println!(
        "TIME load_v6 {:.1} ({loaded})",
        started.elapsed().as_secs_f64() * 1000.0
    );
    stage("v6_loaded")?;
    println!("TIME ap_read_median {:.1}", read_ap(20)?);
    stage("v6_after_reads")?;

    let started = Instant::now();
    let loaded = load_korean_entry(|| Ok(korean.to_owned()));
    println!(
        "TIME load_korean {:.1} ({loaded})",
        started.elapsed().as_secs_f64() * 1000.0
    );
    if !loaded.starts_with("OK: ") {
        return Err(loaded);
    }
    stage("korean_loaded")?;
    let mut first = None;
    let mut times = Vec::new();
    for _ in 0..3 {
        for (pixels, crop, w, h) in &korean_crops {
            let ms = read(pixels, *crop, *w, *h)?;
            first.get_or_insert(ms);
            times.push(ms);
        }
    }
    println!(
        "TIME korean_first_read {:.1}; korean_read_median {:.1} over {}",
        first.unwrap_or(f64::NAN),
        median(times.clone()),
        times.len()
    );
    println!("TIME ap_read_median_with_korean {:.1}", read_ap(20)?);
    stage("korean_after_reads")?;

    let started = Instant::now();
    let dropped = unload_korean_entry();
    println!(
        "TIME unload_korean {:.1} (code {dropped})",
        started.elapsed().as_secs_f64() * 1000.0
    );
    if dropped != CODE_YES {
        return Err(format!("unload_korean answered {dropped}"));
    }
    stage("korean_unloaded")?;
    println!("TIME ap_read_median_after_unload {:.1}", read_ap(20)?);
    stage("v6_after_unload_reads")?;
    let dropped = unload_entry();
    println!("TIME engine_unloaded (code {dropped})");
    stage("end")?;
    Ok(())
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [model, korean] = args.as_slice() else {
        eprintln!("usage: korean_load_policy <PP-OCRv6 model> <Korean model>");
        return ExitCode::FAILURE;
    };
    match run(model, korean) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("korean_load_policy: {e}");
            ExitCode::FAILURE
        }
    }
}
