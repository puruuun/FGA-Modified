//! The slot rules of the support-score engine without a model file, so CI checks them: a marker
//! engine goes into the engine slot through the test hooks, and the probes' slot must not see it,
//! a second load must be refused, and only the engine's own unload may drop it. The slot is
//! process-wide, so this file is its own test binary with one test.

#[cfg(test)]
mod hooks {
    use fga_ffi::probes::{NOT_LOADED as PROBE_NOT_LOADED, ocr_read, ocr_unload};
    use fga_ffi::run_guarded;
    use fga_ffi::score_engine::{
        ALREADY_LOADED, CODE_NO, CODE_YES, NOT_LOADED, ScoreModel, bond_wire, gift_wire,
        install_for_tests, is_loaded_entry, load_entry, np_wire, read_bond_entry, read_entry,
        read_gift_count_entry, read_np_level_entry, read_np_turns_entry, read_skill_level_entry,
        read_weekly_entry, skill_wire, turns_wire, unload_entry, weekly_wire, wire,
    };
    use fga_sensing::image::GrayImage;
    use fga_sensing::readers::among_digits::Acceptance;
    use fga_sensing::readers::bond::{
        BondRead, Crop as BondCrop, Observation as BondObservation, Value as BondValue,
    };
    use fga_sensing::readers::gift_count::{Count, GiftCount, Observation as GiftObservation};
    use fga_sensing::readers::np_level::{Level, NpLevel, Observation as NpObservation};
    use fga_sensing::readers::np_turns::{NpTurns, Observation as TurnsObservation, Turns};
    use fga_sensing::readers::skill_level::{
        Crop, Level as SkillLevelValue, Observation as SkillObservation, SkillLevel,
    };
    use fga_sensing::readers::support_score::{
        ClipReport, Display, Observation, Score, SupportScore,
    };
    use fga_sensing::readers::weekly::{
        Crop as WeeklyCrop, Observation as WeeklyObservation, Value as WeeklyValue, WeeklyRead,
    };

    /// Answers +41/+7 for every crop, a value no real sample needs, so a reply from it is
    /// recognisable.
    struct Marker;

    impl ScoreModel for Marker {
        fn read(&mut self, crop: &GrayImage) -> Result<SupportScore, String> {
            Ok(SupportScore {
                class: Score::Value(41),
                grand: Score::Value(7),
                display: Display::Compound,
                sign_corrected: false,
                observation: Observation {
                    text: "+41/+7".to_owned(),
                    confidence: 0.75,
                    min_char_confidence: Some(0.5),
                    char_confidences: vec![0.5, 1.0, 1.0, 0.5, 1.0, 0.5],
                    clip: ClipReport::default(),
                    crop_size: (crop.width(), crop.height()),
                    featureless: false,
                },
            })
        }

        fn read_np_level(&mut self, crop: &GrayImage) -> Result<NpLevel, String> {
            Ok(NpLevel {
                level: Level::Value(4),
                digit_confidence_among_digits: Some(1.0),
                accepted_by: Some(Acceptance::Floor),
                observation: NpObservation {
                    text: "Lv.4".to_owned(),
                    confidence: 0.9,
                    char_confidences: vec![0.9, 0.8, 0.95, 0.95],
                    char_digit_sums: vec![0.0, 0.0, 0.0, 0.95],
                    digit_confidence: Some(0.95),
                    crop_size: (crop.width(), crop.height()),
                    featureless: false,
                },
            })
        }

        fn read_skill_level(
            &mut self,
            crop: &GrayImage,
            _kind: Crop,
        ) -> Result<SkillLevel, String> {
            Ok(SkillLevel {
                level: SkillLevelValue::Value(7),
                digit_confidence: Some(0.99),
                digit_confidence_among_digits: Some(1.0),
                accepted_by: Some(Acceptance::Floor),
                observation: SkillObservation {
                    text: "7".to_owned(),
                    confidence: 0.99,
                    char_confidences: vec![0.99],
                    char_digit_sums: vec![0.99],
                    crop_size: (crop.width(), crop.height()),
                    featureless: false,
                },
            })
        }

        fn read_np_turns(&mut self, crop: &GrayImage) -> Result<NpTurns, String> {
            Ok(NpTurns {
                turns: Turns::Value(6),
                digit_confidence: Some(0.98),
                observation: TurnsObservation {
                    text: "6".to_owned(),
                    confidence: 0.98,
                    char_confidences: vec![0.98],
                    crop_size: (crop.width(), crop.height()),
                    featureless: false,
                },
            })
        }

        fn read_bond(&mut self, crop: &GrayImage, _kind: BondCrop) -> Result<BondRead, String> {
            Ok(BondRead {
                value: BondValue::Gain {
                    base: 815,
                    bonus: 590,
                },
                digit_confidence: Some(0.99),
                digit_confidence_among_digits: Some(1.0),
                accepted_by: Some(Acceptance::Floor),
                observation: BondObservation {
                    text: "+815(+590)".to_owned(),
                    confidence: 0.99,
                    char_confidences: vec![0.99; 10],
                    char_digit_sums: vec![0.99, 0.99, 0.99, 0.99, 0.0, 0.0, 0.99, 0.99, 0.99, 0.0],
                    crop_size: (crop.width(), crop.height()),
                    featureless: false,
                    ink_runs: Vec::new(),
                },
            })
        }

        fn read_weekly(
            &mut self,
            crop: &GrayImage,
            _kind: WeeklyCrop,
        ) -> Result<WeeklyRead, String> {
            Ok(WeeklyRead {
                value: WeeklyValue::Ap(21),
                weakest: Some(0.99),
                observation: WeeklyObservation {
                    text: "21".to_owned(),
                    confidence: 0.99,
                    char_confidences: vec![0.99; 2],
                    char_candidates: Vec::new(),
                    crop_size: (crop.width(), crop.height()),
                    featureless: false,
                },
            })
        }

        fn read_gift_count(&mut self, crop: &GrayImage) -> Result<GiftCount, String> {
            Ok(GiftCount {
                count: Count::Value(16),
                digit_confidence: Some(0.98),
                digit_confidence_among_digits: Some(1.0),
                accepted_by: Some(Acceptance::Floor),
                observation: GiftObservation {
                    text: "x16".to_owned(),
                    confidence: 0.98,
                    char_confidences: vec![0.98; 3],
                    char_digit_sums: vec![0.0, 0.98, 0.98],
                    crop_size: (crop.width(), crop.height()),
                    featureless: false,
                    ink_end: Some(60),
                },
            })
        }
    }

    fn text(reply: &[i32]) -> String {
        reply[wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn the_engine_slot_is_its_own() {
        assert_eq!(is_loaded_entry(), CODE_NO);
        assert_eq!(install_for_tests(Box::new(Marker)), Ok("0".to_owned()));
        assert_eq!(is_loaded_entry(), CODE_YES);

        // A second load is refused before the path is even looked at, and keeps the marker.
        assert_eq!(
            load_entry(|| Ok("no/such/model.onnx".to_owned())),
            format!("ERR: {ALREADY_LOADED}")
        );
        assert_eq!(
            install_for_tests(Box::new(Marker)),
            Err(ALREADY_LOADED.to_owned())
        );

        // The probes' slot does not see the marker, and dropping it drops nothing of the engine.
        assert_eq!(
            run_guarded(|| ocr_read(vec![0; 1800], 60, 30, "")),
            format!("ERR: {PROBE_NOT_LOADED}")
        );
        assert_eq!(run_guarded(ocr_unload), "OK: {\"dropped\":false}");
        assert_eq!(is_loaded_entry(), CODE_YES);
        let reply = read_entry(|n| Ok(vec![0; n]), 60, 30);
        assert_eq!(&reply[..4], &[wire::MAGIC, wire::STATUS_READ, 41, 7]);
        assert_eq!(text(&reply), "+41/+7");
        // The NP level read goes to the same engine in the same slot.
        let reply = read_np_level_entry(|n| Ok(vec![0; n]), 52, 28);
        assert_eq!(
            &reply[..4],
            &[np_wire::MAGIC, wire::STATUS_READ, 4, wire::NO_REASON]
        );

        // So does the skill level read.
        let reply = read_skill_level_entry(|n| Ok(vec![0; n]), 0, 52, 60);
        assert_eq!(
            &reply[..4],
            &[skill_wire::MAGIC, wire::STATUS_READ, 7, wire::NO_REASON]
        );

        // And the NP change turns read.
        let reply = read_np_turns_entry(|n| Ok(vec![0; n]), 13, 17);
        assert_eq!(
            &reply[..4],
            &[turns_wire::MAGIC, wire::STATUS_READ, 6, wire::NO_REASON]
        );

        // And the bond read.
        let reply = read_bond_entry(|n| Ok(vec![0; n]), 0, 215, 38);
        assert_eq!(
            &reply[..5],
            &[
                bond_wire::MAGIC,
                wire::STATUS_READ,
                815,
                590,
                wire::NO_REASON
            ]
        );

        // And the weekly route read.
        let reply = read_weekly_entry(|n| Ok(vec![0; n]), 0, 50, 38);
        assert_eq!(
            &reply[..4],
            &[weekly_wire::MAGIC, wire::STATUS_READ, 21, wire::NO_REASON]
        );

        // And the gift box count read.
        let reply = read_gift_count_entry(|n| Ok(vec![0; n]), 150, 50);
        assert_eq!(
            &reply[..4],
            &[gift_wire::MAGIC, wire::STATUS_READ, 16, wire::NO_REASON]
        );

        // Only the engine's own unload drops it, once.
        assert_eq!(unload_entry(), CODE_YES);
        assert_eq!(unload_entry(), CODE_NO);
        assert_eq!(is_loaded_entry(), CODE_NO);
        assert_eq!(text(&read_entry(|n| Ok(vec![0; n]), 60, 30)), NOT_LOADED);
        let reply = read_np_level_entry(|n| Ok(vec![0; n]), 52, 28);
        assert_eq!(&reply[..2], &[np_wire::MAGIC, wire::STATUS_ERROR]);
    }
}
