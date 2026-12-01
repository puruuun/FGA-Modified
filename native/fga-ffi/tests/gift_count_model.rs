//! The gift box count read of the product engine on the real model: the count crops of the `giftBox`
//! device QA case file (`docs/reference-images/cases/giftBox.json`, KR and JP, 150x50 at 720p, crops of
//! the owner's captures with no account data), read through the same loaded engine as the support
//! reads. A crop that shows a count must read as that count, and one that shows none must give no
//! count. Needs only `FGA_OCR_MODEL`; without it the test says so and returns.
//!
//! One test only: the loaded engine is process-wide state.

#[cfg(test)]
mod model {
    use std::fs::File;
    use std::io::BufReader;
    use std::path::Path;

    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, gift_wire, is_loaded_entry, load_entry, read_gift_count_entry,
        read_np_turns_entry, unload_entry, wire,
    };
    use serde_json::Value;

    const REFERENCE: &str = "../../docs/reference-images";

    /// The crop as the app's gray conversion makes it (BT.601 weights in 14-bit fixed point).
    fn gray_crop(path: &Path) -> (Vec<u8>, usize, usize) {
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

    fn text(reply: &[i32]) -> String {
        reply[gift_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn the_engine_reads_the_count_crops_of_the_device_cases() {
        let Some(model) = std::env::var_os("FGA_OCR_MODEL") else {
            println!("gift count model test: skipped, FGA_OCR_MODEL is not set");
            return;
        };
        let model = model.to_str().unwrap().to_owned();
        let root = Path::new(env!("CARGO_MANIFEST_DIR")).join(REFERENCE);
        let cases: Value = serde_json::from_str(
            &std::fs::read_to_string(root.join("cases/giftBox.json")).unwrap(),
        )
        .unwrap();
        let cases = cases["cases"].as_array().unwrap();
        assert!(cases.len() >= 20, "{} cases", cases.len());

        assert_eq!(is_loaded_entry(), CODE_NO);
        let loaded = load_entry(|| Ok(model.clone()));
        assert!(loaded.starts_with("OK: "), "{loaded}");

        let (mut counted, mut empty) = (0, 0);
        for case in cases {
            let name = case["name"].as_str().unwrap();
            let file = case["file"]
                .as_str()
                .unwrap()
                .trim_start_matches("docs/reference-images/");
            let (pixels, width, height) = gray_crop(&root.join(file));
            assert_eq!((width, height), (150, 50), "{name}");
            let reply = read_gift_count_entry(|_| Ok(pixels), width as i32, height as i32);
            assert_eq!(
                &reply[..2],
                &[gift_wire::MAGIC, wire::STATUS_READ],
                "{name}"
            );
            match case["expected"].as_i64() {
                Some(count) => {
                    assert_eq!(
                        &reply[2..4],
                        &[count as i32, wire::NO_REASON],
                        "{name}: {}",
                        text(&reply)
                    );
                    let digit = f32::from_bits(reply[5] as u32);
                    assert!(digit >= 0.70, "{name}: digit {digit}");
                    counted += 1;
                }
                None => {
                    assert_eq!(reply[2], wire::NO_VALUE, "{name}: {}", text(&reply));
                    assert_ne!(reply[3], wire::NO_REASON, "{name}");
                    empty += 1;
                }
            }
        }

        // The same slot still reads another reader's crop: one model serves all the readers.
        let reply = read_np_turns_entry(|_| Ok(vec![128; 13 * 17]), 13, 17);
        assert_eq!(reply[1], wire::STATUS_READ);

        assert_eq!(unload_entry(), CODE_YES);
        println!(
            "gift count model test: {counted} counts read right, {empty} crops without a count"
        );
    }
}
