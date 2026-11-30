//! The skill level read of the product engine on the real model: crops of committed 1280x720 skill
//! level frames (docs/reference-images, both servers, dialog skill and append, skill panel), cut
//! where the app cuts them (`SkillLevelLocations` at 720p), read through the same loaded engine as
//! the support reads. Needs only `FGA_OCR_MODEL`; without it the test says so and returns.
//!
//! One test only: the loaded engine is process-wide state.

#[cfg(test)]
mod model {
    use std::fs::File;
    use std::io::BufReader;
    use std::path::Path;

    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, is_loaded_entry, load_entry, read_np_level_entry,
        read_skill_level_entry, skill_wire, unload_entry, wire,
    };
    use fga_sensing::readers::skill_level::Crop;

    /// A committed frame, the crop kind, where the app cuts it at 720p, and the level it shows.
    const CROPS: [(&str, Crop, usize, usize, i32); 14] = [
        ("Jp/skill-level/04.png", Crop::SkillCurrent, 536, 312, 4),
        ("Jp/skill-level/04.png", Crop::SkillNext, 748, 312, 5),
        ("Kr/skill-level/16.png", Crop::SkillCurrent, 536, 312, 3),
        ("Kr/skill-level/16.png", Crop::SkillNext, 748, 312, 4),
        ("Kr/skill-level/29.png", Crop::SkillCurrent, 536, 312, 9),
        ("Kr/skill-level/29.png", Crop::SkillNext, 748, 312, 10),
        ("Jp/skill-level/31.png", Crop::SkillCurrent, 536, 312, 9),
        ("Jp/skill-level/31.png", Crop::SkillNext, 748, 312, 10),
        ("Kr/skill-level/17.png", Crop::AppendCurrent, 537, 262, 5),
        ("Kr/skill-level/17.png", Crop::AppendNext, 748, 254, 6),
        ("Jp/skill-level/18.png", Crop::AppendCurrent, 537, 262, 1),
        ("Jp/skill-level/18.png", Crop::AppendNext, 748, 254, 2),
        (
            "Jp/skill-level/0021/57-skill.png",
            Crop::SkillPanel,
            538,
            292,
            7,
        ),
        (
            "Kr/skill-level/0021/60-skill.png",
            Crop::SkillPanel,
            1112,
            292,
            4,
        ),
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

    fn cut(file: &str, crop: Crop, x: usize, y: usize) -> Vec<u8> {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../docs/reference-images")
            .join(file);
        let (pixels, width) = gray_frame(&path);
        let (w, h) = crop.size();
        (y..y + h)
            .flat_map(|row| pixels[row * width + x..row * width + x + w].to_vec())
            .collect()
    }

    fn text(reply: &[i32]) -> String {
        reply[skill_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn the_engine_reads_the_skill_levels_of_committed_frames() {
        let Some(model) = std::env::var_os("FGA_OCR_MODEL") else {
            println!("skill level model test: skipped, FGA_OCR_MODEL is not set");
            return;
        };
        let model = model.to_str().unwrap().to_owned();
        assert_eq!(is_loaded_entry(), CODE_NO);
        let loaded = load_entry(|| Ok(model.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");

        for (file, crop, x, y, level) in CROPS {
            let pixels = cut(file, crop, x, y);
            let (w, h) = crop.size();
            let reply = read_skill_level_entry(
                |_| Ok(pixels),
                skill_wire::crop_code(crop),
                w as i32,
                h as i32,
            );
            assert_eq!(reply[0], skill_wire::MAGIC, "{file} {crop:?}");
            assert_eq!(
                &reply[1..4],
                &[wire::STATUS_READ, level, wire::NO_REASON],
                "{file} {crop:?}: {}",
                text(&reply)
            );
            let digit = f32::from_bits(reply[5] as u32);
            assert!(digit >= 0.90, "{file} {crop:?}: digit {digit}");
        }

        // A dialog crop given as another kind is refused by its size, and the same slot still reads
        // an NP level crop: one model serves all the readers.
        let (file, crop, x, y, _) = CROPS[0];
        let pixels = cut(file, crop, x, y);
        let reply = read_skill_level_entry(
            |_| Ok(pixels.clone()),
            skill_wire::crop_code(Crop::SkillPanel),
            52,
            60,
        );
        assert_eq!(&reply[1..4], &[wire::STATUS_READ, wire::NO_VALUE, 5]);
        let np = read_np_level_entry(|_| Ok(pixels[..52 * 28].to_vec()), 52, 28);
        assert_eq!(np[1], wire::STATUS_READ);

        assert_eq!(unload_entry(), CODE_YES);
        println!("skill level model test: {} crops read right", CROPS.len());
    }
}
