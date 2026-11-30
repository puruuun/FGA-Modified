//! The bond read of the product engine on the real model: the gain column and level-up popup crops
//! of the committed PNG bond frames (docs/reference-images, the `bond` device-QA cases, KR and JP;
//! the WebP wide frame is left out, since the test decodes PNG only), cut
//! where the app cuts them (`BondLocations` at 720p), read through the same loaded engine as the
//! support reads. Every crop must read right: all of them with every digit at 0.90 or more, except
//! the KR level 7 (digit 0.879, the rest of its step on the blank), which only the among-digits
//! rule accepts (docs/qa/engine-digit-recovery.md). Needs only `FGA_OCR_MODEL`; without it the
//! test says so and returns.
//!
//! One test only: the loaded engine is process-wide state.

#[cfg(test)]
mod model {
    use std::fs::File;
    use std::io::BufReader;
    use std::path::Path;

    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, bond_wire, is_loaded_entry, load_entry, read_bond_entry,
        read_np_turns_entry, unload_entry, wire,
    };
    use fga_sensing::readers::bond::Crop as BondCrop;

    /// A committed frame (720 tall), the crop kind, where the app cuts it at 720p, and what it shows
    /// (a gain's base and bonus, or a level and -1); `None` for a crop that must give no value.
    type Case = (&'static str, BondCrop, usize, usize, Option<(i32, i32)>);

    const CROPS: [Case; 59] = [
        (
            "Kr/bond-normal-kr-old.png",
            BondCrop::Gain,
            91,
            488,
            Some((25, 6)),
        ),
        (
            "Kr/bond-normal-kr-old.png",
            BondCrop::Gain,
            766,
            488,
            Some((25, 1)),
        ),
        (
            "Kr/bond-normal-kr-old.png",
            BondCrop::Gain,
            991,
            488,
            Some((25, 1)),
        ),
        (
            "Kr/bond-normal-kr.png",
            BondCrop::Gain,
            320,
            488,
            Some((1098, 263)),
        ),
        (
            "Kr/bond-normal-kr.png",
            BondCrop::Gain,
            770,
            488,
            Some((1098, 43)),
        ),
        (
            "Jp/bond-normal-jp.png",
            BondCrop::Gain,
            86,
            488,
            Some((1755, 1400)),
        ),
        (
            "Kr/bond-20261016-164241.png",
            BondCrop::Gain,
            83,
            488,
            Some((3797, 3735)),
        ),
        (
            "Kr/bond-20261016-164241.png",
            BondCrop::Gain,
            308,
            488,
            Some((3797, 3735)),
        ),
        (
            "Kr/bond-20261016-164241.png",
            BondCrop::Gain,
            533,
            488,
            Some((3797, 2519)),
        ),
        (
            "Kr/bond-20261016-164241.png",
            BondCrop::Gain,
            758,
            488,
            Some((3797, 2519)),
        ),
        (
            "Kr/bond-20261016-164241.png",
            BondCrop::Gain,
            983,
            488,
            Some((3797, 2519)),
        ),
        (
            "Kr/bond-20261016-164840.png",
            BondCrop::Gain,
            308,
            488,
            Some((3797, 11267)),
        ),
        (
            "Kr/bond-20261016-164840.png",
            BondCrop::Gain,
            533,
            488,
            Some((3797, 8835)),
        ),
        (
            "Kr/bond-20261016-164840.png",
            BondCrop::Gain,
            758,
            488,
            Some((3797, 8835)),
        ),
        (
            "Kr/bond-20261016-164840.png",
            BondCrop::Gain,
            983,
            488,
            Some((3797, 8835)),
        ),
        (
            "Kr/bond-20261016-165827.png",
            BondCrop::Gain,
            83,
            488,
            Some((815, 649)),
        ),
        (
            "Kr/bond-20261016-165827.png",
            BondCrop::Gain,
            308,
            488,
            Some((815, 649)),
        ),
        (
            "Kr/bond-20261016-165827.png",
            BondCrop::Gain,
            533,
            488,
            Some((815, 590)),
        ),
        (
            "Kr/bond-20261016-165827.png",
            BondCrop::Gain,
            758,
            488,
            Some((815, 590)),
        ),
        (
            "Kr/bond-20261016-165827.png",
            BondCrop::Gain,
            983,
            488,
            Some((815, 590)),
        ),
        (
            "Jp/bond-20261016-171109.png",
            BondCrop::Gain,
            83,
            488,
            Some((4748, 6437)),
        ),
        (
            "Jp/bond-20261016-171109.png",
            BondCrop::Gain,
            308,
            488,
            Some((4748, 6437)),
        ),
        (
            "Jp/bond-20261016-171109.png",
            BondCrop::Gain,
            533,
            488,
            Some((4748, 1670)),
        ),
        (
            "Jp/bond-20261016-171109.png",
            BondCrop::Gain,
            758,
            488,
            Some((4748, 5619)),
        ),
        (
            "Jp/bond-20261016-171109.png",
            BondCrop::Gain,
            983,
            488,
            Some((4748, 4632)),
        ),
        (
            "Jp/bond-20261016-171437.png",
            BondCrop::Gain,
            83,
            488,
            Some((4748, 6437)),
        ),
        (
            "Jp/bond-20261016-171437.png",
            BondCrop::Gain,
            308,
            488,
            Some((4748, 6437)),
        ),
        (
            "Jp/bond-20261016-171437.png",
            BondCrop::Gain,
            533,
            488,
            Some((4748, 1670)),
        ),
        (
            "Jp/bond-20261016-171437.png",
            BondCrop::Gain,
            758,
            488,
            Some((4748, 5619)),
        ),
        (
            "Jp/bond-20261016-171437.png",
            BondCrop::Gain,
            983,
            488,
            Some((4748, 4632)),
        ),
        (
            "Kr/bond-20261016-185136.png",
            BondCrop::Gain,
            323,
            488,
            Some((1830, 2708)),
        ),
        (
            "Kr/bond-20261016-185136.png",
            BondCrop::Gain,
            548,
            488,
            Some((1830, 1976)),
        ),
        (
            "Kr/bond-20261016-185136.png",
            BondCrop::Gain,
            773,
            488,
            Some((1830, 1976)),
        ),
        (
            "Kr/bond-20261016-185136.png",
            BondCrop::Gain,
            998,
            488,
            Some((1830, 1976)),
        ),
        (
            "Kr/bond-20261016-185717.png",
            BondCrop::Gain,
            83,
            488,
            Some((815, 649)),
        ),
        (
            "Kr/bond-20261016-185717.png",
            BondCrop::Gain,
            308,
            488,
            Some((815, 649)),
        ),
        (
            "Kr/bond-20261016-185717.png",
            BondCrop::Gain,
            533,
            488,
            Some((815, 590)),
        ),
        (
            "Kr/bond-20261016-185717.png",
            BondCrop::Gain,
            758,
            488,
            Some((815, 590)),
        ),
        (
            "Kr/bond-20261016-185717.png",
            BondCrop::Gain,
            983,
            488,
            Some((815, 590)),
        ),
        (
            "Jp/bond-20261017-mission.png",
            BondCrop::Gain,
            83,
            488,
            Some((365, 372)),
        ),
        (
            "Jp/bond-20261017-mission.png",
            BondCrop::Gain,
            308,
            488,
            Some((365, 372)),
        ),
        (
            "Jp/bond-20261017-mission.png",
            BondCrop::Gain,
            533,
            488,
            Some((365, 374)),
        ),
        (
            "Jp/bond-20261017-mission.png",
            BondCrop::Gain,
            758,
            488,
            Some((365, 261)),
        ),
        (
            "Jp/bond-20261017-mission.png",
            BondCrop::Gain,
            983,
            488,
            Some((365, 261)),
        ),
        (
            "Jp/bond-20261017-normal.png",
            BondCrop::Gain,
            83,
            488,
            Some((365, 372)),
        ),
        (
            "Jp/bond-20261017-normal.png",
            BondCrop::Gain,
            308,
            488,
            Some((365, 372)),
        ),
        (
            "Jp/bond-20261017-normal.png",
            BondCrop::Gain,
            533,
            488,
            Some((365, 374)),
        ),
        (
            "Jp/bond-20261017-normal.png",
            BondCrop::Gain,
            758,
            488,
            Some((365, 261)),
        ),
        (
            "Jp/bond-20261017-normal.png",
            BondCrop::Gain,
            983,
            488,
            Some((365, 261)),
        ),
        (
            "Kr/bond-tablet-0015.png",
            BondCrop::Gain,
            85,
            488,
            Some((1318, 1214)),
        ),
        (
            "Kr/bond-tablet-0015.png",
            BondCrop::Gain,
            310,
            488,
            Some((1318, 1214)),
        ),
        (
            "Kr/bond-tablet-0015.png",
            BondCrop::Gain,
            535,
            488,
            Some((1318, 805)),
        ),
        (
            "Kr/bond-tablet-0015.png",
            BondCrop::Gain,
            760,
            488,
            Some((1318, 1079)),
        ),
        (
            "Kr/bond-tablet-0015.png",
            BondCrop::Gain,
            985,
            488,
            Some((1318, 1079)),
        ),
        ("Kr/bond-kr7.png", BondCrop::Level, 1069, 377, Some((7, -1))),
        (
            "Kr/bond-kr10.png",
            BondCrop::Level,
            1207,
            379,
            Some((10, -1)),
        ),
        (
            "Kr/bond-kr11.png",
            BondCrop::Level,
            1207,
            379,
            Some((11, -1)),
        ),
        (
            "Jp/bond-jp12.png",
            BondCrop::Level,
            1068,
            379,
            Some((12, -1)),
        ),
        (
            "Jp/bond-jp16.png",
            BondCrop::Level,
            1066,
            350,
            Some((16, -1)),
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

    fn cut(file: &str, crop: BondCrop, x: usize, y: usize) -> Vec<u8> {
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
        reply[bond_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn the_engine_reads_the_bond_crops_of_committed_frames() {
        let Some(model) = std::env::var_os("FGA_OCR_MODEL") else {
            println!("bond model test: skipped, FGA_OCR_MODEL is not set");
            return;
        };
        let model = model.to_str().unwrap().to_owned();
        assert_eq!(is_loaded_entry(), CODE_NO);
        let loaded = load_entry(|| Ok(model.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");

        let mut right = 0;
        let mut among_digits = Vec::new();
        for (file, crop, x, y, value) in CROPS {
            let pixels = cut(file, crop, x, y);
            let (w, h) = crop.size();
            let reply = read_bond_entry(
                |_| Ok(pixels),
                bond_wire::crop_code(crop),
                w as i32,
                h as i32,
            );
            assert_eq!(
                &reply[..2],
                &[bond_wire::MAGIC, wire::STATUS_READ],
                "{file} {crop:?}"
            );
            match value {
                Some((first, second)) => {
                    assert_eq!(
                        &reply[2..5],
                        &[first, second, wire::NO_REASON],
                        "{file} {crop:?}: {}",
                        text(&reply)
                    );
                    let digit = f32::from_bits(reply[6] as u32);
                    let share = f32::from_bits(reply[9] as u32);
                    match reply[bond_wire::FLAGS_INDEX] {
                        0 => assert!(digit >= 0.90, "{file} {crop:?}: digit {digit}"),
                        bond_wire::FLAG_AMONG_DIGITS => {
                            assert!(
                                digit >= 0.5 && share >= 0.95,
                                "{file} {crop:?}: digit {digit} among digits {share}"
                            );
                            among_digits.push(file);
                        }
                        flags => panic!("{file} {crop:?}: flags {flags}"),
                    }
                    right += 1;
                }
                None => {
                    assert_eq!(
                        &reply[2..4],
                        &[wire::NO_VALUE, wire::NO_VALUE],
                        "{file} {crop:?}: {}",
                        text(&reply)
                    );
                    assert_ne!(reply[4], wire::NO_REASON, "{file} {crop:?}");
                }
            }
        }

        assert_eq!(among_digits, ["Kr/bond-kr7.png"]);

        // A gain crop given as a level is refused by its size, and the same slot still reads an NP
        // turns crop: one model serves all the readers.
        let (file, crop, x, y, _) = CROPS[0];
        let pixels = cut(file, crop, x, y);
        let reply = read_bond_entry(|_| Ok(pixels.clone()), 1, 215, 38);
        assert_eq!(
            &reply[1..5],
            &[wire::STATUS_READ, wire::NO_VALUE, wire::NO_VALUE, 5]
        );
        let turns = read_np_turns_entry(|_| Ok(pixels[..13 * 17].to_vec()), 13, 17);
        assert_eq!(turns[1], wire::STATUS_READ);

        assert_eq!(unload_entry(), CODE_YES);
        println!(
            "bond model test: {right} of {} crops read right, {} by the among-digits rule",
            CROPS.len(),
            among_digits.len()
        );
    }
}
