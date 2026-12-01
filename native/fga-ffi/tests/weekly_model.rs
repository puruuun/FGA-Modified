//! The weekly route read of the product engine on the real model: the AP crops of the committed PNG
//! quest panel frames (docs/reference-images, the `weeklyRoute` cases; the WebP frames are left out
//! since the test decodes PNG only), cut where the app cuts them (`QuestPanelAnchor.ap` at 720p), read
//! through the same loaded engine as the support reads. Every crop must give its AP with each digit
//! at 0.90 or more. Needs only `FGA_OCR_MODEL`; without it the test says so and returns.
//!
//! One test only: the loaded engine is process-wide state.

#[cfg(test)]
mod model {
    use std::fs::File;
    use std::io::BufReader;
    use std::path::Path;

    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, is_loaded_entry, load_entry, read_weekly_entry, unload_entry,
        weekly_wire, wire,
    };
    use fga_sensing::readers::weekly::Crop;

    /// A committed 1280x720 frame, where the app cuts the panel AP at 720p, and the AP it shows.
    const CROPS: [(&str, usize, usize, i32); 7] = [
        ("Jp/weekly-route/01.png", 819, 205, 5),
        ("Jp/weekly-route/10.png", 819, 393, 21),
        ("Jp/weekly-route/33.png", 819, 205, 5),
        ("Jp/weekly-route/34.png", 819, 193, 5),
        (
            "Jp/weekly-route/probe-beta7/11-q93000106-a0.png",
            819,
            205,
            7,
        ),
        (
            "Jp/weekly-route/probe-beta7/8-q93000103-a0.png",
            819,
            205,
            7,
        ),
        ("Kr/weekly-route/30.png", 819, 204, 19),
    ];

    /// Gray as the app's OpenCV conversion makes it (BT.601 weights in 14-bit fixed point).
    fn gray_frame(path: &Path) -> (Vec<u8>, usize) {
        let mut decoder = png::Decoder::new(BufReader::new(File::open(path).unwrap()));
        decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
        let mut reader = decoder.read_info().unwrap();
        let mut buffer = vec![0u8; reader.output_buffer_size().unwrap()];
        let info = reader.next_frame(&mut buffer).unwrap();
        let channels = info.color_type.samples();
        let pixels = buffer[..info.buffer_size()]
            .chunks_exact(channels)
            .map(|px| match px {
                [r, g, b, ..] => {
                    let sum = u32::from(*r) * 4899 + u32::from(*g) * 9617 + u32::from(*b) * 1868;
                    ((sum + (1 << 13)) >> 14) as u8
                }
                [gray, ..] => *gray,
                [] => 0,
            })
            .collect();
        (pixels, info.width as usize)
    }

    fn cut(file: &str, x: usize, y: usize) -> Vec<u8> {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../docs/reference-images")
            .join(file);
        let (pixels, width) = gray_frame(&path);
        let (w, h) = Crop::PanelAp.size();
        (y..y + h)
            .flat_map(|row| pixels[row * width + x..row * width + x + w].to_vec())
            .collect()
    }

    fn text(reply: &[i32]) -> String {
        let n = reply[weekly_wire::HEADER_LEN - 1] as usize;
        reply[weekly_wire::HEADER_LEN..weekly_wire::HEADER_LEN + n]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn the_engine_reads_the_panel_ap_of_committed_frames() {
        let Some(model) = std::env::var_os("FGA_OCR_MODEL") else {
            println!("weekly model test: skipped, FGA_OCR_MODEL is not set");
            return;
        };
        let model = model.to_str().unwrap().to_owned();
        assert_eq!(is_loaded_entry(), CODE_NO);
        let loaded = load_entry(|| Ok(model.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");

        let (w, h) = Crop::PanelAp.size();
        for (file, x, y, ap) in CROPS {
            let pixels = cut(file, x, y);
            let reply = read_weekly_entry(
                |_| Ok(pixels),
                weekly_wire::crop_code(Crop::PanelAp),
                w as i32,
                h as i32,
            );
            assert_eq!(
                &reply[..4],
                &[weekly_wire::MAGIC, wire::STATUS_READ, ap, wire::NO_REASON],
                "{file}: {}",
                text(&reply)
            );
            let digit = f32::from_bits(reply[5] as u32);
            assert!(digit >= 0.90, "{file}: digit {digit}");
        }

        // An AP crop given as a name is taller than the name band and is refused by its size.
        let (file, x, y, _) = CROPS[0];
        let reply = read_weekly_entry(
            |_| Ok(cut(file, x, y)),
            weekly_wire::crop_code(Crop::Name),
            w as i32,
            h as i32,
        );
        assert_eq!(&reply[1..4], &[wire::STATUS_READ, wire::NO_VALUE, 5]);

        assert_eq!(unload_entry(), CODE_YES);
        println!("weekly model test: {} AP crops read right", CROPS.len());
    }
}
