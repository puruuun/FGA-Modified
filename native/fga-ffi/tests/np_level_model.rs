//! The NP level read of the product engine on the real model: the suffix crops of eight committed
//! support NP lines (docs/reference-images, both servers, levels 1 to 5), cut where the app cuts
//! them after its "Lv." find, read through the same loaded engine as the support score. Needs only
//! `FGA_OCR_MODEL`, since the lines are in the repository; without it the test says so and returns.
//!
//! One test only: the loaded engine is process-wide state.

#[cfg(test)]
mod common;

#[cfg(test)]
mod model {
    use std::path::{Path, PathBuf};

    use super::common::helpers::first_channel;
    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, is_loaded_entry, load_entry, np_wire, read_entry, read_np_level_entry,
        unload_entry, wire,
    };

    /// A committed NP line (the app's `nameRegion` at 720p), where the app's suffix crop sits in it
    /// (found as the exact sub-image of the research's crops of the same lines), and its level.
    const LINES: [(&str, usize, usize, usize, usize, i32); 8] = [
        ("Kr/support-np-20261017/009.png", 266, 18, 52, 28, 1),
        ("Kr/support-np-20261017/005.png", 213, 18, 52, 28, 2),
        ("Kr/support-np-20261017/000.png", 338, 17, 52, 28, 3),
        ("Kr/support-np-20261017/004.png", 159, 18, 52, 28, 4),
        ("Kr/support-np-20261017/018.png", 189, 17, 52, 28, 5),
        ("Kr/support-np-134749-204.png", 292, 4, 52, 28, 5),
        ("Jp/support-np-143344-311.png", 166, 8, 59, 29, 1),
        ("Jp/support-np-143344-512.png", 187, 7, 59, 29, 5),
    ];

    fn reference_images() -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../docs/reference-images")
    }

    fn cut(file: &str, x: usize, y: usize, w: usize, h: usize) -> Vec<u8> {
        let (pixels, width, _) = first_channel(&reference_images().join(file));
        let width = width as usize;
        (y..y + h)
            .flat_map(|row| pixels[row * width + x..row * width + x + w].to_vec())
            .collect()
    }

    fn text(reply: &[i32]) -> String {
        reply[np_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn the_engine_reads_the_np_level_of_committed_lines() {
        let Some(model) = std::env::var_os("FGA_OCR_MODEL") else {
            println!("np level model test: skipped, FGA_OCR_MODEL is not set");
            return;
        };
        let model = model.to_str().unwrap().to_owned();
        assert_eq!(is_loaded_entry(), CODE_NO);
        let loaded = load_entry(|| Ok(model.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");

        for (file, x, y, w, h, level) in LINES {
            let pixels = cut(file, x, y, w, h);
            let reply = read_np_level_entry(|_| Ok(pixels), w as i32, h as i32);
            assert_eq!(reply[0], np_wire::MAGIC, "{file}");
            assert_eq!(reply[1], wire::STATUS_READ, "{file}: {}", text(&reply));
            assert_eq!(
                &reply[2..4],
                &[level, wire::NO_REASON],
                "{file}: {}",
                text(&reply)
            );
            let digit = f32::from_bits(reply[5] as u32);
            assert!(digit >= 0.90, "{file}: digit {digit}");
        }

        // A crop of a size the app does not cut is refused, and the engine still reads a score
        // field in the same slot: one model serves both readers.
        let (file, x, y, _, _, _) = LINES[0];
        let wide = cut(file, x, y, 60, 30);
        let reply = read_np_level_entry(|_| Ok(wide.clone()), 60, 30 + 10);
        assert_eq!(&reply[1..4], &[wire::STATUS_READ, wire::NO_VALUE, 5]);
        let reply = read_entry(|_| Ok(wide.clone()), 60, 30);
        assert_eq!(&reply[..2], &[wire::MAGIC, wire::STATUS_READ]);

        assert_eq!(unload_entry(), CODE_YES);
        println!("np level model test: {} lines read right", LINES.len());
    }
}
