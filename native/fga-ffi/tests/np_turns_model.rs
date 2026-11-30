//! The NP change turns read of the product engine on the real model: the banner digit crop of the
//! committed Servant details frames (docs/reference-images, KR and JP), cut where the app cuts it
//! (`servantNpChangeTurnsRegion` at 720p), read through the same loaded engine as the support
//! reads. Three frames show a banner, seven show the NP card art without one and must give no
//! number. Needs only `FGA_OCR_MODEL`; without it the test says so and returns.
//!
//! One test only: the loaded engine is process-wide state.

#[cfg(test)]
mod model {
    use std::fs::File;
    use std::io::BufReader;
    use std::path::Path;

    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, is_loaded_entry, load_entry, read_np_turns_entry,
        read_skill_level_entry, turns_wire, unload_entry, wire,
    };

    /// A committed frame, where the app cuts the crop at 720p (x, y, width, height), and the turns
    /// its banner shows, `None` without a banner.
    const CROPS: [(&str, usize, usize, usize, Option<i32>); 10] = [
        (
            "Kr/battle/np-type-details-golden-bb-banner-3-turns.png",
            335,
            382,
            13,
            Some(3),
        ),
        (
            "Kr/battle/np-type-details-emiya-banner-1-turn.png",
            335,
            382,
            13,
            Some(1),
        ),
        (
            "Jp/battle/battle-servant-details-np-arts-changed.png",
            433,
            382,
            14,
            Some(1),
        ),
        (
            "Kr/battle/np-type-details-emiya-buster.png",
            335,
            382,
            13,
            None,
        ),
        (
            "Kr/battle/np-type-details-melusine-third-form-buster.png",
            335,
            382,
            13,
            None,
        ),
        (
            "Kr/battle/np-type-details-melusine-first-form-arts.png",
            335,
            382,
            13,
            None,
        ),
        (
            "Kr/battle/np-type-details-alice-quick.png",
            335,
            382,
            13,
            None,
        ),
        (
            "Jp/battle/battle-servant-details-np-buster.png",
            433,
            382,
            14,
            None,
        ),
        (
            "Jp/battle/np-type-details-aoko-arts.png",
            312,
            382,
            14,
            None,
        ),
        (
            "Jp/battle/np-type-details-lilith-quick.png",
            312,
            382,
            14,
            None,
        ),
    ];

    const HEIGHT: usize = 17;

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

    fn cut(file: &str, x: usize, y: usize, w: usize) -> Vec<u8> {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../docs/reference-images")
            .join(file);
        let (pixels, width) = gray_frame(&path);
        (y..y + HEIGHT)
            .flat_map(|row| pixels[row * width + x..row * width + x + w].to_vec())
            .collect()
    }

    fn text(reply: &[i32]) -> String {
        reply[turns_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn the_engine_reads_the_banner_turns_of_committed_frames() {
        let Some(model) = std::env::var_os("FGA_OCR_MODEL") else {
            println!("NP turns model test: skipped, FGA_OCR_MODEL is not set");
            return;
        };
        let model = model.to_str().unwrap().to_owned();
        assert_eq!(is_loaded_entry(), CODE_NO);
        let loaded = load_entry(|| Ok(model.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");

        for (file, x, y, w, turns) in CROPS {
            let pixels = cut(file, x, y, w);
            let reply = read_np_turns_entry(|_| Ok(pixels), w as i32, HEIGHT as i32);
            assert_eq!(
                &reply[..2],
                &[turns_wire::MAGIC, wire::STATUS_READ],
                "{file}"
            );
            match turns {
                Some(turns) => {
                    assert_eq!(
                        &reply[2..4],
                        &[turns, wire::NO_REASON],
                        "{file}: {}",
                        text(&reply)
                    );
                    let digit = f32::from_bits(reply[5] as u32);
                    assert!(digit >= 0.90, "{file}: digit {digit}");
                }
                None => {
                    assert_eq!(reply[2], wire::NO_VALUE, "{file}: {}", text(&reply));
                    assert_ne!(reply[3], wire::NO_REASON, "{file}");
                }
            }
        }

        // The same slot still reads a skill level crop: one model serves all the readers.
        let (file, x, y, w, _) = CROPS[0];
        let pixels = cut(file, x, y, w);
        let reply = read_skill_level_entry(|_| Ok(pixels), 0, w as i32, HEIGHT as i32);
        assert_eq!(&reply[1..4], &[wire::STATUS_READ, wire::NO_VALUE, 5]);

        assert_eq!(unload_entry(), CODE_YES);
        println!("NP turns model test: {} crops read right", CROPS.len());
    }
}
