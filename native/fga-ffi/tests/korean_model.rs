//! The Korean recogniser of the KR weekly route (issue #795) on the real models, through the
//! product entry points:
//!
//! - it loads into the loaded engine and reads the name band of the committed
//!   `Kr/weekly-route/30.png`, and with `FGA_OCR_SAMPLES_KR` the 16 local KR name and spot ribbon
//!   crops (`name-01.png` .. `spot-08.png` and `index.tsv`, cut from the owner's captures and never
//!   committed), as the texts measured when it was added (docs/qa/weekly-engine.md, KR section);
//! - every other read of the engine gives the same reply, bit for bit apart from the time field,
//!   before the Korean recogniser is loaded, while it is loaded and after it was unloaded: the
//!   committed crops of the NP level, skill level, NP change turns, bond and weekly model tests,
//!   the JP weekly name and spot bands, and with `FGA_OCR_SAMPLES` the 370 score samples.
//!
//! Needs `FGA_OCR_MODEL` (PP-OCRv6 small) and `FGA_OCR_MODEL_KR` (korean_PP-OCRv5_rec_mobile);
//! without them it says so and returns. Without `FGA_OCR_SAMPLES_KR` or `FGA_OCR_SAMPLES` it
//! leaves those crops out and says so. One test only: the loaded engine is process-wide state.

#[cfg(test)]
mod common;

#[cfg(test)]
mod model {
    use std::fs::File;
    use std::io::BufReader;
    use std::path::{Path, PathBuf};

    use super::common::helpers::first_channel;
    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, KOREAN_NOT_LOADED, bond_wire, is_loaded_entry, load_entry,
        load_korean_entry, read_bond_entry, read_entry, read_gift_count_entry, read_np_level_entry,
        read_np_turns_entry, read_skill_level_entry, read_weekly_entry, skill_wire, unload_entry,
        unload_korean_entry, weekly_wire, wire,
    };
    use fga_sensing::backend::{Backend, TractBackend};
    use fga_sensing::charset::digit_form;
    use fga_sensing::readers::bond::Crop as BondCrop;
    use fga_sensing::readers::skill_level::Crop as SkillCrop;
    use fga_sensing::readers::weekly::Crop as WeeklyCrop;

    /// The NP level lines of np_level_model.rs: frame, x, y, width, height.
    const NP_LINES: [(&str, usize, usize, usize, usize); 8] = [
        ("Kr/support-np-20261017/009.png", 266, 18, 52, 28),
        ("Kr/support-np-20261017/005.png", 213, 18, 52, 28),
        ("Kr/support-np-20261017/000.png", 338, 17, 52, 28),
        ("Kr/support-np-20261017/004.png", 159, 18, 52, 28),
        ("Kr/support-np-20261017/018.png", 189, 17, 52, 28),
        ("Kr/support-np-134749-204.png", 292, 4, 52, 28),
        ("Jp/support-np-143344-311.png", 166, 8, 59, 29),
        ("Jp/support-np-143344-512.png", 187, 7, 59, 29),
    ];

    /// The skill level crops of skill_level_model.rs.
    const SKILL: [(&str, SkillCrop, usize, usize); 14] = [
        ("Jp/skill-level/04.png", SkillCrop::SkillCurrent, 536, 312),
        ("Jp/skill-level/04.png", SkillCrop::SkillNext, 748, 312),
        ("Kr/skill-level/16.png", SkillCrop::SkillCurrent, 536, 312),
        ("Kr/skill-level/16.png", SkillCrop::SkillNext, 748, 312),
        ("Kr/skill-level/29.png", SkillCrop::SkillCurrent, 536, 312),
        ("Kr/skill-level/29.png", SkillCrop::SkillNext, 748, 312),
        ("Jp/skill-level/31.png", SkillCrop::SkillCurrent, 536, 312),
        ("Jp/skill-level/31.png", SkillCrop::SkillNext, 748, 312),
        ("Kr/skill-level/17.png", SkillCrop::AppendCurrent, 537, 262),
        ("Kr/skill-level/17.png", SkillCrop::AppendNext, 748, 254),
        ("Jp/skill-level/18.png", SkillCrop::AppendCurrent, 537, 262),
        ("Jp/skill-level/18.png", SkillCrop::AppendNext, 748, 254),
        (
            "Jp/skill-level/0021/57-skill.png",
            SkillCrop::SkillPanel,
            538,
            292,
        ),
        (
            "Kr/skill-level/0021/60-skill.png",
            SkillCrop::SkillPanel,
            1112,
            292,
        ),
    ];

    /// The NP change turns crops of np_turns_model.rs: frame, x, y, width (height 17).
    const TURNS: [(&str, usize, usize, usize); 10] = [
        (
            "Kr/battle/np-type-details-golden-bb-banner-3-turns.png",
            335,
            382,
            13,
        ),
        (
            "Kr/battle/np-type-details-emiya-banner-1-turn.png",
            335,
            382,
            13,
        ),
        (
            "Jp/battle/battle-servant-details-np-arts-changed.png",
            433,
            382,
            14,
        ),
        ("Kr/battle/np-type-details-emiya-buster.png", 335, 382, 13),
        (
            "Kr/battle/np-type-details-melusine-third-form-buster.png",
            335,
            382,
            13,
        ),
        (
            "Kr/battle/np-type-details-melusine-first-form-arts.png",
            335,
            382,
            13,
        ),
        ("Kr/battle/np-type-details-alice-quick.png", 335, 382, 13),
        (
            "Jp/battle/battle-servant-details-np-buster.png",
            433,
            382,
            14,
        ),
        ("Jp/battle/np-type-details-aoko-arts.png", 312, 382, 14),
        ("Jp/battle/np-type-details-lilith-quick.png", 312, 382, 14),
    ];

    /// The bond crops of bond_model.rs.
    const BOND: [(&str, BondCrop, usize, usize); 59] = [
        ("Kr/bond-normal-kr-old.png", BondCrop::Gain, 91, 488),
        ("Kr/bond-normal-kr-old.png", BondCrop::Gain, 766, 488),
        ("Kr/bond-normal-kr-old.png", BondCrop::Gain, 991, 488),
        ("Kr/bond-normal-kr.png", BondCrop::Gain, 320, 488),
        ("Kr/bond-normal-kr.png", BondCrop::Gain, 770, 488),
        ("Jp/bond-normal-jp.png", BondCrop::Gain, 86, 488),
        ("Kr/bond-20261016-164241.png", BondCrop::Gain, 83, 488),
        ("Kr/bond-20261016-164241.png", BondCrop::Gain, 308, 488),
        ("Kr/bond-20261016-164241.png", BondCrop::Gain, 533, 488),
        ("Kr/bond-20261016-164241.png", BondCrop::Gain, 758, 488),
        ("Kr/bond-20261016-164241.png", BondCrop::Gain, 983, 488),
        ("Kr/bond-20261016-164840.png", BondCrop::Gain, 308, 488),
        ("Kr/bond-20261016-164840.png", BondCrop::Gain, 533, 488),
        ("Kr/bond-20261016-164840.png", BondCrop::Gain, 758, 488),
        ("Kr/bond-20261016-164840.png", BondCrop::Gain, 983, 488),
        ("Kr/bond-20261016-165827.png", BondCrop::Gain, 83, 488),
        ("Kr/bond-20261016-165827.png", BondCrop::Gain, 308, 488),
        ("Kr/bond-20261016-165827.png", BondCrop::Gain, 533, 488),
        ("Kr/bond-20261016-165827.png", BondCrop::Gain, 758, 488),
        ("Kr/bond-20261016-165827.png", BondCrop::Gain, 983, 488),
        ("Jp/bond-20261016-171109.png", BondCrop::Gain, 83, 488),
        ("Jp/bond-20261016-171109.png", BondCrop::Gain, 308, 488),
        ("Jp/bond-20261016-171109.png", BondCrop::Gain, 533, 488),
        ("Jp/bond-20261016-171109.png", BondCrop::Gain, 758, 488),
        ("Jp/bond-20261016-171109.png", BondCrop::Gain, 983, 488),
        ("Jp/bond-20261016-171437.png", BondCrop::Gain, 83, 488),
        ("Jp/bond-20261016-171437.png", BondCrop::Gain, 308, 488),
        ("Jp/bond-20261016-171437.png", BondCrop::Gain, 533, 488),
        ("Jp/bond-20261016-171437.png", BondCrop::Gain, 758, 488),
        ("Jp/bond-20261016-171437.png", BondCrop::Gain, 983, 488),
        ("Kr/bond-20261016-185136.png", BondCrop::Gain, 323, 488),
        ("Kr/bond-20261016-185136.png", BondCrop::Gain, 548, 488),
        ("Kr/bond-20261016-185136.png", BondCrop::Gain, 773, 488),
        ("Kr/bond-20261016-185136.png", BondCrop::Gain, 998, 488),
        ("Kr/bond-20261016-185717.png", BondCrop::Gain, 83, 488),
        ("Kr/bond-20261016-185717.png", BondCrop::Gain, 308, 488),
        ("Kr/bond-20261016-185717.png", BondCrop::Gain, 533, 488),
        ("Kr/bond-20261016-185717.png", BondCrop::Gain, 758, 488),
        ("Kr/bond-20261016-185717.png", BondCrop::Gain, 983, 488),
        ("Jp/bond-20261017-mission.png", BondCrop::Gain, 83, 488),
        ("Jp/bond-20261017-mission.png", BondCrop::Gain, 308, 488),
        ("Jp/bond-20261017-mission.png", BondCrop::Gain, 533, 488),
        ("Jp/bond-20261017-mission.png", BondCrop::Gain, 758, 488),
        ("Jp/bond-20261017-mission.png", BondCrop::Gain, 983, 488),
        ("Jp/bond-20261017-normal.png", BondCrop::Gain, 83, 488),
        ("Jp/bond-20261017-normal.png", BondCrop::Gain, 308, 488),
        ("Jp/bond-20261017-normal.png", BondCrop::Gain, 533, 488),
        ("Jp/bond-20261017-normal.png", BondCrop::Gain, 758, 488),
        ("Jp/bond-20261017-normal.png", BondCrop::Gain, 983, 488),
        ("Kr/bond-tablet-0015.png", BondCrop::Gain, 85, 488),
        ("Kr/bond-tablet-0015.png", BondCrop::Gain, 310, 488),
        ("Kr/bond-tablet-0015.png", BondCrop::Gain, 535, 488),
        ("Kr/bond-tablet-0015.png", BondCrop::Gain, 760, 488),
        ("Kr/bond-tablet-0015.png", BondCrop::Gain, 985, 488),
        ("Kr/bond-kr7.png", BondCrop::Level, 1069, 377),
        ("Kr/bond-kr10.png", BondCrop::Level, 1207, 379),
        ("Kr/bond-kr11.png", BondCrop::Level, 1207, 379),
        ("Jp/bond-jp12.png", BondCrop::Level, 1068, 379),
        ("Jp/bond-jp16.png", BondCrop::Level, 1066, 350),
    ];

    /// Committed 1280x720 weekly frames and where the app cuts the panel AP at 720p (weekly_model.rs);
    /// the name band lies 41 px left of and 69 px above the AP, the spot ribbon band at (200, 468).
    const WEEKLY: [(&str, usize, usize); 6] = [
        ("Jp/weekly-route/01.png", 819, 205),
        ("Jp/weekly-route/10.png", 819, 393),
        ("Jp/weekly-route/33.png", 819, 205),
        ("Jp/weekly-route/34.png", 819, 193),
        ("Jp/weekly-route/probe-beta7/11-q93000106-a0.png", 819, 205),
        ("Jp/weekly-route/probe-beta7/8-q93000103-a0.png", 819, 205),
    ];

    /// The KR panel frame with a name; its AP is at (819, 204).
    const KR_FRAME: &str = "Kr/weekly-route/30.png";

    /// What the Korean recogniser reads on each local KR crop of `FGA_OCR_SAMPLES_KR` (its
    /// `index.tsv` gives the catalogue spelling), as measured when it was added. The app's catalogue rule takes them from there: the ribbon's
    /// outline marks `<` and `>` are trimmed, and `웍스 아일랜드` is one edit from `윅스아일랜드`
    /// with every other KR name three or more edits away.
    const KOREAN_TEXTS: [(&str, &str); 16] = [
        ("name-01.png", "집터"),
        ("name-02.png", "태고의 숲"),
        ("name-03.png", "고대의 항구"),
        ("name-04.png", "방황하는 유령선"),
        ("name-05.png", "치유의 우물"),
        ("name-06.png", "웍스 아일랜드"),
        ("name-07.png", "무정한 잔영"),
        ("name-08.png", "어머니인 바다"),
        ("spot-01.png", "<미확인좌표 X-A>"),
        ("spot-02.png", "<쥐라"),
        ("spot-03.png", "마실리아>"),
        ("spot-04.png", "폭풍우의 해역"),
        ("spot-05.png", "클러큰웰"),
        ("spot-06.png", "알렉산드리아>"),
        ("spot-07.png", "서쪽마을옛터"),
        ("spot-08.png", "<관측소>"),
    ];

    fn reference_images() -> PathBuf {
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../docs/reference-images")
    }

    /// A committed frame, gray as [`gray_file`] makes it.
    fn gray_frame(file: &str) -> (Vec<u8>, usize, usize) {
        gray_file(&reference_images().join(file))
    }

    /// Gray as the app's OpenCV conversion makes it (BT.601 weights in 14-bit fixed point); a gray
    /// PNG as it is.
    fn gray_file(path: &Path) -> (Vec<u8>, usize, usize) {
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
        (pixels, info.width as usize, info.height as usize)
    }

    fn cut(file: &str, x: usize, y: usize, w: usize, h: usize) -> Vec<u8> {
        let (pixels, width, _) = gray_frame(file);
        (y..y + h)
            .flat_map(|row| pixels[row * width + x..row * width + x + w].to_vec())
            .collect()
    }

    /// The app's `QuestPanelMatch.inkBounds`: the band cut to its bright glyphs plus 2 px (3 px past
    /// the last), so the KR name is the crop the app gives the engine.
    fn ink_crop(band: &[u8], width: usize, height: usize) -> (Vec<u8>, usize, usize) {
        let mut sorted = band.to_vec();
        sorted.sort_unstable();
        let median = f64::from(sorted[sorted.len() / 2]);
        let high =
            f64::from(sorted[((sorted.len() as f64 * 0.995) as usize).min(sorted.len() - 1)]);
        assert!(high - median >= 40.0, "no ink in the band");
        let threshold = median + 0.6 * (high - median);
        let bright = |x: usize, y: usize| f64::from(band[y * width + x]) >= threshold;
        let xs: Vec<usize> = (0..width)
            .filter(|&x| (0..height).filter(|&y| bright(x, y)).count() >= 2)
            .collect();
        let ys: Vec<usize> = (0..height)
            .filter(|&y| xs.iter().filter(|&&x| bright(x, y)).count() >= 2)
            .collect();
        let left = xs[0].saturating_sub(2);
        let top = ys[0].saturating_sub(2);
        let right = (xs[xs.len() - 1] + 3).min(width);
        let bottom = (ys[ys.len() - 1] + 3).min(height);
        let crop = (top..bottom)
            .flat_map(|row| band[row * width + left..row * width + right].to_vec())
            .collect();
        (crop, right - left, bottom - top)
    }

    fn weekly_text(reply: &[i32]) -> String {
        let n = reply[weekly_wire::HEADER_LEN - 1] as usize;
        reply[weekly_wire::HEADER_LEN..weekly_wire::HEADER_LEN + n]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    fn weekly(pixels: &[u8], crop: WeeklyCrop, w: usize, h: usize) -> Vec<i32> {
        read_weekly_entry(
            |n| {
                assert_eq!(n, pixels.len());
                Ok(pixels.to_vec())
            },
            weekly_wire::crop_code(crop),
            w as i32,
            h as i32,
        )
    }

    /// A reply with its time field (microseconds inside Rust) cleared, so two reads compare whole.
    fn timeless(mut reply: Vec<i32>, time_index: usize) -> Vec<i32> {
        reply[time_index] = 0;
        reply
    }

    /// Every read of the engine that is not a Korean one, in a fixed order.
    fn other_reads(samples: Option<&Path>) -> Vec<(String, Vec<i32>)> {
        let mut out = Vec::new();
        for (file, x, y, w, h) in NP_LINES {
            let pixels = cut(file, x, y, w, h);
            let reply = read_np_level_entry(|_| Ok(pixels), w as i32, h as i32);
            out.push((format!("np {file}"), timeless(reply, 6)));
        }
        for (file, kind, x, y) in SKILL {
            let (w, h) = kind.size();
            let pixels = cut(file, x, y, w, h);
            let reply = read_skill_level_entry(
                |_| Ok(pixels),
                skill_wire::crop_code(kind),
                w as i32,
                h as i32,
            );
            out.push((format!("skill {file} {kind:?}"), timeless(reply, 6)));
        }
        for (file, x, y, w) in TURNS {
            let pixels = cut(file, x, y, w, 17);
            let reply = read_np_turns_entry(|_| Ok(pixels), w as i32, 17);
            out.push((format!("turns {file}"), timeless(reply, 6)));
        }
        for (file, kind, x, y) in BOND {
            let (w, h) = kind.size();
            let pixels = cut(file, x, y, w, h);
            let reply = read_bond_entry(
                |_| Ok(pixels),
                bond_wire::crop_code(kind),
                w as i32,
                h as i32,
            );
            out.push((format!("bond {file} {x}"), timeless(reply, 7)));
        }
        for (file, x, y) in WEEKLY {
            for (crop, cx, cy) in [
                (WeeklyCrop::PanelAp, x, y),
                (WeeklyCrop::Name, x - 41, y - 69),
                (WeeklyCrop::Spot, 200, 468),
            ] {
                let (w, h) = crop.size();
                let reply = weekly(&cut(file, cx, cy, w, h), crop, w, h);
                out.push((format!("weekly {file} {crop:?}"), timeless(reply, 6)));
            }
        }
        // The gift box count crops of the device cases: the count stays on the engine's own recogniser.
        for file in [
            "Jp/gift-box/jp-x10.png",
            "Jp/gift-box/jp-x200.png",
            "Jp/gift-box/jp-no-count-name-tail.png",
            "Kr/gift-box/kr-x10.png",
            "Kr/gift-box/kr-x100.png",
            "Kr/gift-box/kr-no-count-ticket-name.png",
        ] {
            let (pixels, w, h) = gray_frame(file);
            let reply = read_gift_count_entry(|_| Ok(pixels), w as i32, h as i32);
            out.push((format!("gift {file}"), timeless(reply, 6)));
        }
        if let Some(dir) = samples {
            for i in 0..370 {
                let file = format!("{i:04}.png");
                let (pixels, w, h) = first_channel(&dir.join(&file));
                let reply = read_entry(|_| Ok(pixels), w, h);
                out.push((format!("score {file}"), timeless(reply, 9)));
            }
        }
        out
    }

    /// The KR-30 name band's ink crop, as the app cuts it.
    fn kr30_name() -> (Vec<u8>, usize, usize) {
        let (w, h) = WeeklyCrop::KrName.size();
        let band = cut(KR_FRAME, 778, 135, w, h);
        ink_crop(&band, w, h)
    }

    /// The Korean reads: the local KR crops when there are some, and the KR-30 name band's ink crop.
    fn korean_reads(samples_kr: Option<&Path>) -> Vec<(String, String)> {
        let mut out = Vec::new();
        for &(file, _) in samples_kr.map_or(&[][..], |_| &KOREAN_TEXTS[..]) {
            let dir = samples_kr.unwrap();
            let (pixels, w, h) = gray_file(&dir.join(file));
            let crop = if file.starts_with("name") {
                WeeklyCrop::KrName
            } else {
                WeeklyCrop::KrSpot
            };
            let reply = weekly(&pixels, crop, w, h);
            assert_eq!(
                &reply[..4],
                &[
                    weekly_wire::MAGIC,
                    wire::STATUS_READ,
                    wire::NO_VALUE,
                    wire::NO_REASON
                ],
                "{file}"
            );
            out.push((file.to_owned(), weekly_text(&reply)));
        }
        let (pixels, w, h) = kr30_name();
        let reply = weekly(&pixels, WeeklyCrop::KrName, w, h);
        out.push(("Kr/weekly-route/30.png".to_owned(), weekly_text(&reply)));
        out
    }

    #[test]
    fn the_korean_recogniser_reads_kr_text_and_changes_no_other_read() {
        let (Some(model), Some(korean)) = (
            std::env::var_os("FGA_OCR_MODEL"),
            std::env::var_os("FGA_OCR_MODEL_KR"),
        ) else {
            println!("korean model test: skipped, FGA_OCR_MODEL and FGA_OCR_MODEL_KR are not set");
            return;
        };
        let samples = std::env::var_os("FGA_OCR_SAMPLES").map(PathBuf::from);
        let samples_kr = std::env::var_os("FGA_OCR_SAMPLES_KR").map(PathBuf::from);
        if samples_kr.is_none() {
            println!(
                "korean model test: FGA_OCR_SAMPLES_KR is not set; the 16 local KR crops are left out, KR-30's name is read"
            );
        }
        let model = model.to_str().unwrap().to_owned();
        let korean = korean.to_str().unwrap().to_owned();

        // Each model's character list finds its own digit classes (the among-digits denominator of
        // the bond, NP level and skill readers); the weekly text reads do not use them.
        let lists = [&model, &korean].map(|path| {
            TractBackend::load_file(Path::new(path.as_str()))
                .unwrap()
                .characters()
                .clone()
        });
        assert_eq!(lists[0].digit_classes().len(), 49);
        assert!(!lists[1].digit_classes().is_empty());
        assert_ne!(lists[0].fingerprint(), lists[1].fingerprint());
        for list in &lists {
            for &class in list.digit_classes() {
                let symbol = list.symbol(class).unwrap();
                assert!(
                    symbol.chars().count() == 1
                        && digit_form(symbol.chars().next().unwrap()).is_some(),
                    "{symbol}"
                );
            }
        }
        println!(
            "korean model test: digit classes {} (PP-OCRv6) and {} (Korean)",
            lists[0].digit_classes().len(),
            lists[1].digit_classes().len()
        );

        assert_eq!(is_loaded_entry(), CODE_NO);
        let loaded = load_entry(|| Ok(model.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");

        let before = other_reads(samples.as_deref());

        // A KR crop before the route loads the Korean recogniser is an error reply.
        let (pixels, w, h) = kr30_name();
        let reply = weekly(&pixels, WeeklyCrop::KrName, w, h);
        assert_eq!(weekly_text(&reply), KOREAN_NOT_LOADED);

        let loaded = load_korean_entry(|| Ok(korean.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");
        let read = korean_reads(samples_kr.as_deref());
        let during = other_reads(samples.as_deref());
        let again = korean_reads(samples_kr.as_deref());
        assert_eq!(unload_korean_entry(), CODE_YES);
        let after = other_reads(samples.as_deref());

        let mut expected: Vec<(String, String)> = samples_kr
            .as_ref()
            .map_or(&[][..], |_| &KOREAN_TEXTS[..])
            .iter()
            .map(|(f, t)| ((*f).to_owned(), (*t).to_owned()))
            .collect();
        expected.push((
            "Kr/weekly-route/30.png".to_owned(),
            "피가 끓어오르는 광연".to_owned(),
        ));
        assert_eq!(read, expected);
        assert_eq!(again, read);
        for (phase, reads) in [
            ("with the Korean recogniser", &during),
            ("after its unload", &after),
        ] {
            assert_eq!(reads.len(), before.len());
            for ((what, a), (_, b)) in before.iter().zip(reads.iter()) {
                assert_eq!(a, b, "{what} differs {phase}");
            }
        }
        // The engine reads after the Korean recogniser is gone, and the run's unload drops it.
        assert_eq!(is_loaded_entry(), CODE_YES);
        assert_eq!(unload_entry(), CODE_YES);
        println!(
            "korean model test: {} KR crops read as measured, {} other replies identical in three phases{}",
            read.len(),
            before.len(),
            if samples.is_some() {
                ""
            } else {
                " (no FGA_OCR_SAMPLES: score samples left out)"
            }
        );
    }
}
