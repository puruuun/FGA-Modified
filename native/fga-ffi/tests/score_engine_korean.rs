//! The Korean recogniser of the KR weekly route (issue #795) through the product entry points,
//! without model files, so CI checks it: the product `Engine` goes into the engine slot through the
//! test hooks with scripted recognisers, and `load_korean_entry`, `unload_korean_entry`,
//! `read_weekly_entry`, `unload_entry` and `is_loaded_entry` must keep the slot rules. The slot is
//! process-wide, so this file is its own test binary with one test.

#[cfg(test)]
mod korean {
    use std::path::Path;

    use fga_ffi::score_engine::{
        CODE_NO, CODE_YES, Engine, KOREAN_ALREADY_LOADED, KOREAN_NOT_LOADED, NOT_LOADED,
        install_for_tests, is_loaded_entry, load_korean_entry, read_weekly_entry, unload_entry,
        unload_korean_entry, weekly_wire, wire,
    };
    use fga_sensing::Error;
    use fga_sensing::Recognizer;
    use fga_sensing::backend::Backend;
    use fga_sensing::charset::CharacterList;
    use fga_sensing::ctc::Probabilities;
    use fga_sensing::preprocess::InputTensor;
    use fga_sensing::readers::weekly::Crop;

    /// Reads every crop as `text` at 0.99.
    struct Fixed {
        characters: CharacterList,
        text: &'static str,
    }

    fn fixed(text: &'static str) -> Recognizer<Fixed> {
        let characters = CharacterList::from_metadata("0\n1\n2\n9\nの\n가").unwrap();
        Recognizer::new(Fixed { characters, text }).unwrap()
    }

    impl Backend for Fixed {
        fn load_file(_: &Path) -> Result<Self, Error> {
            unreachable!("built by fixed")
        }

        fn load_bytes(_: &[u8]) -> Result<Self, Error> {
            unreachable!("built by fixed")
        }

        fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
            let steps = input.width() / 8;
            let classes = self.characters.class_count();
            let mut data = vec![0.0f32; steps * classes];
            let symbols: Vec<char> = self.text.chars().collect();
            for step in 0..steps {
                let row = &mut data[step * classes..(step + 1) * classes];
                match (step % 2, symbols.get(step / 2)) {
                    (0, Some(&c)) => {
                        row.fill(0.01 / (classes - 1) as f32);
                        row[self.characters.classes_of(c)[0]] = 0.99;
                    }
                    _ => row[0] = 1.0,
                }
            }
            Probabilities::new(steps, classes, data)
        }

        fn characters(&self) -> &CharacterList {
            &self.characters
        }
    }

    fn korean(_: &Path) -> Result<Recognizer<Fixed>, String> {
        Ok(fixed("가가"))
    }

    fn panicking(_: &Path) -> Result<Recognizer<Fixed>, String> {
        panic!("boom in the Korean load")
    }

    fn text(reply: &[i32]) -> String {
        let n = reply[weekly_wire::HEADER_LEN - 1] as usize;
        reply[weekly_wire::HEADER_LEN..weekly_wire::HEADER_LEN + n]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    fn read(crop: Crop) -> Vec<i32> {
        // A textured ink crop the size of a short name, inside every text band.
        let (w, h) = (120usize, 21usize);
        let pixels = (0..w * h)
            .map(|i| 100 + ((i % w) * 7 + (i / w) * 13) as u8 % 50)
            .collect::<Vec<u8>>();
        read_weekly_entry(
            |n| {
                assert_eq!(n, pixels.len());
                Ok(pixels.clone())
            },
            weekly_wire::crop_code(crop),
            w as i32,
            h as i32,
        )
    }

    #[test]
    fn the_korean_recogniser_lives_and_dies_with_the_engine() {
        assert_eq!(is_loaded_entry(), CODE_NO);
        assert!(install_for_tests(Box::new(Engine::new(fixed("の21"), korean))).is_ok());

        // Before the route loads it, a KR crop is an error reply, and the engine stays.
        for crop in [Crop::KrName, Crop::KrVaultName] {
            let reply = read(crop);
            assert_eq!(&reply[..2], &[weekly_wire::MAGIC, wire::STATUS_ERROR]);
            assert_eq!(text(&reply), KOREAN_NOT_LOADED, "{crop:?}");
        }
        assert_eq!(is_loaded_entry(), CODE_YES);
        assert_eq!(unload_korean_entry(), CODE_NO);

        let loaded = load_korean_entry(|| Ok("kr.onnx".to_owned()));
        assert!(loaded.starts_with("OK: "), "{loaded}");
        assert_eq!(
            load_korean_entry(|| Ok("kr.onnx".to_owned())),
            format!("ERR: {KOREAN_ALREADY_LOADED}")
        );
        for crop in [Crop::KrName, Crop::KrSpot, Crop::KrVaultName] {
            let reply = read(crop);
            assert_eq!(&reply[..2], &[weekly_wire::MAGIC, wire::STATUS_READ]);
            assert_eq!(text(&reply), "가가", "{crop:?}");
        }
        for crop in [Crop::Name, Crop::Spot, Crop::VaultName] {
            assert_eq!(text(&read(crop)), "の21", "{crop:?}");
        }

        // The route's end drops the Korean recogniser and keeps the engine.
        assert_eq!(unload_korean_entry(), CODE_YES);
        assert_eq!(unload_korean_entry(), CODE_NO);
        assert_eq!(is_loaded_entry(), CODE_YES);
        assert_eq!(text(&read(Crop::KrSpot)), KOREAN_NOT_LOADED);
        assert_eq!(text(&read(Crop::Name)), "の21");

        // The run's end drops both.
        assert!(load_korean_entry(|| Ok("kr.onnx".to_owned())).starts_with("OK: "));
        assert_eq!(unload_entry(), CODE_YES);
        assert_eq!(is_loaded_entry(), CODE_NO);
        assert_eq!(unload_korean_entry(), CODE_NO);
        assert_eq!(text(&read(Crop::KrName)), NOT_LOADED);
        assert_eq!(
            load_korean_entry(|| Ok("kr.onnx".to_owned())),
            format!("ERR: {NOT_LOADED}")
        );

        // A panic in the Korean load is an error, and the engine it ran in is not trusted again.
        assert!(install_for_tests(Box::new(Engine::new(fixed("の21"), panicking))).is_ok());
        assert_eq!(
            load_korean_entry(|| Ok("kr.onnx".to_owned())),
            "ERR: panic: boom in the Korean load"
        );
        assert_eq!(is_loaded_entry(), CODE_NO);
        assert_eq!(text(&read(Crop::Name)), NOT_LOADED);
    }
}
