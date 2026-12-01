use std::path::Path;

use super::*;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::InputTensor;

/// Classes: 0 blank, 1 "L", 2 "v", 3 "V", 4 ".", 5 "/", 6 " ", 7..=16 "0".."9", 17 "A".
const CHARACTERS: &str = "L\nv\nV\n.\n/\n \n0\n1\n2\n3\n4\n5\n6\n7\n8\n9\nA";

fn class_of(c: char) -> usize {
    match c {
        'L' => 1,
        'v' => 2,
        'V' => 3,
        '.' => 4,
        '/' => 5,
        ' ' => 6,
        '0'..='9' => 7 + (c as usize - '0' as usize),
        _ => 17,
    }
}

/// One (character, probability) per emitted character with a blank step between two, as the other
/// reader tests do. It counts its runs.
struct Scripted {
    characters: CharacterList,
    script: Vec<(char, f32)>,
    runs: usize,
    /// The rest of each character's step goes to the blank instead of being spread over every
    /// class, as on the real crops whose weak digit had lost its probability to the blank.
    rest_on_blank: bool,
}

impl Scripted {
    fn new(script: Vec<(char, f32)>) -> Self {
        Self {
            characters: CharacterList::from_metadata(CHARACTERS).unwrap(),
            script,
            runs: 0,
            rest_on_blank: false,
        }
    }

    fn on_blank(script: Vec<(char, f32)>) -> Self {
        Self {
            rest_on_blank: true,
            ..Self::new(script)
        }
    }

    fn text(text: &str, probability: f32) -> Self {
        Self::new(text.chars().map(|c| (c, probability)).collect())
    }
}

impl Backend for Scripted {
    fn load_file(_: &Path) -> Result<Self, Error> {
        Ok(Self::new(Vec::new()))
    }

    fn load_bytes(_: &[u8]) -> Result<Self, Error> {
        Ok(Self::new(Vec::new()))
    }

    fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
        self.runs += 1;
        let steps = input.width() / 8;
        let classes = self.characters.class_count();
        let mut data = vec![0.0f32; steps * classes];
        for step in 0..steps {
            let row = &mut data[step * classes..(step + 1) * classes];
            match (step % 2, self.script.get(step / 2)) {
                (0, Some(&(c, p))) => {
                    if self.rest_on_blank {
                        row[0] = 1.0 - p;
                    } else {
                        row.fill((1.0 - p) / (classes - 1) as f32);
                    }
                    row[class_of(c)] = p;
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

fn panel_image(width: usize, height: usize) -> GrayImage {
    let pixels = (0..width * height)
        .map(|i| 100 + ((i % width) * 7 + (i / width) * 13) as u8 % 50)
        .collect();
    GrayImage::new(width, height, pixels).unwrap()
}

fn image(crop: Crop) -> GrayImage {
    let (w, h) = crop.size();
    panel_image(w, h)
}

fn observation(crop: Crop, text: &str, confidence: f32) -> Observation {
    Observation {
        text: text.to_owned(),
        confidence: f64::from(confidence),
        char_confidences: text.chars().map(|_| confidence).collect(),
        // All of each step on the digit classes: the among-digits rule sees what the floor sees.
        char_digit_sums: text.chars().map(|_| 1.0).collect(),
        crop_size: crop.size(),
        featureless: false,
    }
}

fn decided(crop: Crop, text: &str, confidence: f32) -> Level {
    decide(
        observation(crop, text, confidence),
        crop,
        &SkillLevelConfig::default(),
    )
    .level
}

fn recognizer(script: Scripted) -> Recognizer<Scripted> {
    Recognizer::new(script).unwrap()
}

const DIALOG: [Crop; 4] = [
    Crop::SkillCurrent,
    Crop::SkillNext,
    Crop::AppendCurrent,
    Crop::AppendNext,
];

#[test]
fn every_dialog_level_is_read() {
    for crop in DIALOG {
        for value in crop.levels() {
            assert_eq!(
                decided(crop, &value.to_string(), 0.99),
                Level::Value(value),
                "{crop:?} {value}"
            );
        }
    }
}

#[test]
fn a_current_of_zero_is_a_level() {
    for crop in [Crop::SkillCurrent, Crop::AppendCurrent] {
        assert_eq!(decided(crop, "0", 0.99), Level::Value(0), "{crop:?}");
    }
}

#[test]
fn dialog_levels_outside_the_crop_s_range_are_range() {
    for (crop, text) in [
        (Crop::SkillCurrent, "10"),
        (Crop::AppendCurrent, "10"),
        (Crop::SkillCurrent, "11"),
        (Crop::SkillNext, "0"),
        (Crop::AppendNext, "0"),
        (Crop::SkillNext, "11"),
        (Crop::AppendNext, "99"),
    ] {
        assert_eq!(
            decided(crop, text, 0.99),
            Level::Unknown(Reason::Range),
            "{crop:?} {text}"
        );
    }
}

#[test]
fn a_dialog_text_that_is_not_one_or_two_digits_is_format() {
    for text in [
        "05", "00", "100", "5 ", " 5", "1 0", "Lv5", "5/10", "A", "5A", "A5", "٣", "..",
    ] {
        for crop in DIALOG {
            assert_eq!(
                decided(crop, text, 0.99),
                Level::Unknown(Reason::Format),
                "{crop:?} {text:?}"
            );
        }
    }
}

#[test]
fn every_panel_level_is_read_in_the_app_s_grammar() {
    for value in 1..=10u8 {
        for text in [
            format!("Lv.{value}/10"),
            format!("Lv{value}/10"),
            format!("lv.{value}/10"),
            format!("LV. {value} / 10"),
            format!("{value}/10"),
        ] {
            assert_eq!(
                decided(Crop::SkillPanel, &text, 0.99),
                Level::Value(value),
                "{text}"
            );
        }
    }
    assert_eq!(
        decided(Crop::SkillPanel, "Lv.10/10", 0.99),
        Level::Value(10)
    );
}

#[test]
fn a_panel_text_off_the_grammar_is_format() {
    for text in [
        "Lv.0/10", "Lv.11/10", "Lv.5/9", "Lv.5/100", "Lv.5", "5", "Lv.5/10A", "ALv.5/10",
        "Lv..5/10", "L.5/10", "AA5/10", "vL5/10", "Lv.05/10", "Lv.5//10", "/10", "Lv./10",
    ] {
        assert_eq!(
            decided(Crop::SkillPanel, text, 0.99),
            Level::Unknown(Reason::Format),
            "{text:?}"
        );
    }
}

#[test]
fn parse_panel_names_the_level_digits() {
    assert_eq!(parse_panel("Lv.10/10"), Some((10, vec![3, 4])));
    assert_eq!(parse_panel("Lv. 7/10"), Some((7, vec![4])));
    assert_eq!(parse_panel("7/10"), Some((7, vec![0])));
    assert_eq!(parse_dialog("10"), Some((10, vec![0, 1])));
    assert_eq!(parse_dialog(""), None);
}

#[test]
fn a_digit_below_the_floor_is_unknown_and_one_at_it_is_read() {
    let config = SkillLevelConfig::default();
    for crop in Crop::ALL {
        let text = if crop.is_panel() { "Lv.7/10" } else { "7" };
        let digit = if crop.is_panel() { 3 } else { 0 };
        let mut below = observation(crop, text, 0.99);
        below.char_confidences[digit] = DEFAULT_MIN_DIGIT_CONFIDENCE - 0.001;
        assert_eq!(
            decide(below, crop, &config).level,
            Level::Unknown(Reason::LowConfidence),
            "{crop:?}"
        );
        let mut at = observation(crop, text, 0.99);
        at.char_confidences[digit] = DEFAULT_MIN_DIGIT_CONFIDENCE;
        assert_eq!(decide(at, crop, &config).level, Level::Value(7), "{crop:?}");
    }
}

#[test]
fn both_digits_of_a_ten_must_keep_the_floor() {
    let config = SkillLevelConfig::default();
    for (crop, text, weak) in [
        (Crop::SkillNext, "10", 1),
        (Crop::SkillNext, "10", 0),
        (Crop::SkillPanel, "Lv.10/10", 4),
        (Crop::SkillPanel, "Lv.10/10", 3),
    ] {
        let mut seen = observation(crop, text, 0.99);
        seen.char_confidences[weak] = 0.5;
        assert_eq!(
            decide(seen, crop, &config).level,
            Level::Unknown(Reason::LowConfidence),
            "{text} {weak}"
        );
    }
}

#[test]
fn a_weak_lv_or_slash_on_the_panel_does_not_count_as_a_digit() {
    let mut seen = observation(Crop::SkillPanel, "Lv.4/10", 0.99);
    seen.char_confidences[1] = 0.6;
    seen.char_confidences[4] = 0.6;
    let read = decide(seen, Crop::SkillPanel, &SkillLevelConfig::default());
    assert_eq!(read.level, Level::Value(4));
    assert!((read.digit_confidence.unwrap() - 0.99).abs() < 1e-6);
}

#[test]
fn a_panel_text_below_the_text_floor_is_unknown_and_one_at_it_is_read() {
    let config = SkillLevelConfig::default();
    let mut below = observation(Crop::SkillPanel, "Lv.4/10", 0.99);
    below.confidence = DEFAULT_MIN_PANEL_CONFIDENCE - 0.001;
    assert_eq!(
        decide(below, Crop::SkillPanel, &config).level,
        Level::Unknown(Reason::LowConfidence)
    );
    let mut at = observation(Crop::SkillPanel, "Lv.4/10", 0.99);
    at.confidence = DEFAULT_MIN_PANEL_CONFIDENCE;
    assert_eq!(decide(at, Crop::SkillPanel, &config).level, Level::Value(4));
    // The dialog has no text floor: its text is its digits.
    let mut dialog = observation(Crop::SkillCurrent, "4", 0.99);
    dialog.confidence = 0.1;
    assert_eq!(
        decide(dialog, Crop::SkillCurrent, &config).level,
        Level::Value(4)
    );
}

#[test]
fn nan_confidences_are_unknown() {
    let config = SkillLevelConfig::default();
    let mut text_nan = observation(Crop::SkillPanel, "Lv.4/10", 0.99);
    text_nan.confidence = f64::NAN;
    assert_eq!(
        decide(text_nan, Crop::SkillPanel, &config).level,
        Level::Unknown(Reason::LowConfidence)
    );
    for crop in [Crop::SkillNext, Crop::SkillPanel] {
        let text = if crop.is_panel() { "Lv.4/10" } else { "4" };
        let digit = if crop.is_panel() { 3 } else { 0 };
        let mut digit_nan = observation(crop, text, 0.99);
        digit_nan.char_confidences[digit] = f32::NAN;
        assert_eq!(
            decide(digit_nan, crop, &config).level,
            Level::Unknown(Reason::LowConfidence),
            "{crop:?}"
        );
    }
}

#[test]
fn infinite_confidences_are_unknown() {
    // The recogniser never gives one (`Probabilities::new` refuses non-finite values); `decide` is
    // a pure function and checks for itself.
    let config = SkillLevelConfig::default();
    let mut text_inf = observation(Crop::SkillPanel, "Lv.4/10", 0.99);
    text_inf.confidence = f64::INFINITY;
    assert_eq!(
        decide(text_inf, Crop::SkillPanel, &config).level,
        Level::Unknown(Reason::LowConfidence)
    );
    for crop in [Crop::SkillNext, Crop::SkillPanel] {
        let text = if crop.is_panel() { "Lv.4/10" } else { "4" };
        let digit = if crop.is_panel() { 3 } else { 0 };
        let mut digit_inf = observation(crop, text, 0.99);
        digit_inf.char_confidences[digit] = f32::INFINITY;
        assert_eq!(
            decide(digit_inf, crop, &config).level,
            Level::Unknown(Reason::LowConfidence),
            "{crop:?}"
        );
    }
}

#[test]
fn confidences_that_do_not_match_the_text_fail_closed() {
    assert_eq!(digit_confidence("12", &[0.99, 0.95], &[0, 1]), Some(0.95));
    assert_eq!(digit_confidence("12", &[0.99], &[0, 1]), None);
    assert_eq!(digit_confidence("12", &[0.99, 0.99, 0.99], &[0, 1]), None);
    assert_eq!(digit_confidence("1", &[0.99], &[]), None);
    let mut short = observation(Crop::SkillNext, "10", 0.99);
    short.char_confidences.pop();
    assert_eq!(
        decide(short, Crop::SkillNext, &SkillLevelConfig::default()).level,
        Level::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn an_empty_or_featureless_crop_is_blank() {
    let config = SkillLevelConfig::default();
    for crop in Crop::ALL {
        assert_eq!(
            decided(crop, "", 0.0),
            Level::Unknown(Reason::Blank),
            "{crop:?}"
        );
        let mut flat = observation(crop, if crop.is_panel() { "Lv.4/10" } else { "4" }, 0.99);
        flat.featureless = true;
        assert_eq!(
            decide(flat, crop, &config).level,
            Level::Unknown(Reason::Blank),
            "{crop:?}"
        );
    }
    let (w, h) = Crop::SkillNext.size();
    let read = read_with(
        &mut recognizer(Scripted::text("5", 0.99)),
        Crop::SkillNext,
        &config,
        &GrayImage::new(w, h, vec![30; w * h]).unwrap(),
    )
    .unwrap();
    assert!(read.observation.featureless);
    assert_eq!(read.level, Level::Unknown(Reason::Blank));
}

#[test]
fn a_crop_of_another_size_is_unknown_and_not_read() {
    let config = SkillLevelConfig::default();
    for crop in Crop::ALL {
        let (w, h) = crop.size();
        for size in [(w - 2, h), (w + 2, h), (w, h - 2), (w, h + 2), (w + 30, h)] {
            let mut recognizer = recognizer(Scripted::text("5", 0.99));
            let read =
                read_with(&mut recognizer, crop, &config, &panel_image(size.0, size.1)).unwrap();
            assert_eq!(
                read.level,
                Level::Unknown(Reason::CropSize),
                "{crop:?} {size:?}"
            );
            assert_eq!(recognizer.backend().runs, 0, "{crop:?} {size:?}");
        }
        // One kind's size is not another's.
        for other in Crop::ALL.iter().filter(|o| o.size() != crop.size()) {
            let mut seen = observation(crop, "5", 0.99);
            seen.crop_size = other.size();
            assert_eq!(
                decide(seen, crop, &config).level,
                Level::Unknown(Reason::CropSize),
                "{crop:?} at {other:?}"
            );
        }
    }
}

#[test]
fn a_crop_one_pixel_off_is_read() {
    let config = SkillLevelConfig::default();
    for crop in Crop::ALL {
        let (text, level) = if crop.is_panel() {
            ("Lv.5/10", 5)
        } else {
            ("5", 5)
        };
        let (w, h) = crop.size();
        for size in [
            (w - 1, h),
            (w + 1, h),
            (w, h - 1),
            (w, h + 1),
            (w + 1, h + 1),
        ] {
            let mut recognizer = recognizer(Scripted::text(text, 0.99));
            let read =
                read_with(&mut recognizer, crop, &config, &panel_image(size.0, size.1)).unwrap();
            assert_eq!(read.level, Level::Value(level), "{crop:?} {size:?}");
            assert_eq!(recognizer.backend().runs, 1, "{crop:?} {size:?}");
        }
    }
}

#[test]
fn the_reader_reads_through_any_backend() {
    let config = SkillLevelConfig::default();
    let read = read_with(
        &mut recognizer(Scripted::text("Lv.10/10", 0.97)),
        Crop::SkillPanel,
        &config,
        &image(Crop::SkillPanel),
    )
    .unwrap();
    assert_eq!(read.level, Level::Value(10));
    assert_eq!(read.observation.text, "Lv.10/10");
    let read = read_with(
        &mut recognizer(Scripted::new(vec![('1', 0.97), ('0', 0.93)])),
        Crop::AppendNext,
        &config,
        &image(Crop::AppendNext),
    )
    .unwrap();
    assert_eq!(read.level, Level::Value(10));
    assert!((read.digit_confidence.unwrap() - 0.93).abs() < 1e-4);
}

#[test]
fn the_defaults_are_pinned() {
    assert_eq!(
        SkillLevelConfig::default(),
        SkillLevelConfig {
            min_digit_confidence: 0.90,
            min_panel_confidence: 0.85,
            size_slack: 1,
            dialog_digits_only: true,
            among_digits: Some(crate::readers::among_digits::AmongDigitsRule {
                min_among_digits: 0.95,
                min_emitted: 0.5,
            }),
        }
    );
}

#[test]
fn crop_sizes_match_the_shared_table() {
    let mut sizes = Vec::new();
    let mut slack = None;
    for line in include_str!("crop-size.txt")
        .lines()
        .filter(|l| !l.starts_with('#') && !l.trim().is_empty())
    {
        let fields: Vec<&str> = line.split(' ').collect();
        match fields.as_slice() {
            ["slack", s] => slack = Some(s.parse::<usize>().unwrap()),
            [name, w, h] => sizes.push((
                (*name).to_owned(),
                (w.parse::<usize>().unwrap(), h.parse::<usize>().unwrap()),
            )),
            _ => panic!("{line}"),
        }
    }
    let ours: Vec<(String, (usize, usize))> = Crop::ALL
        .iter()
        .map(|c| (c.name().to_owned(), c.size()))
        .collect();
    assert_eq!(sizes, ours);
    assert_eq!(slack, Some(SIZE_SLACK));
}

#[test]
fn names_are_distinct() {
    let reasons: Vec<&str> = Reason::ALL.iter().map(|r| r.name()).collect();
    assert_eq!(
        reasons,
        vec!["blank", "low_confidence", "format", "range", "crop_size"]
    );
    let crops: Vec<&str> = Crop::ALL.iter().map(|c| c.name()).collect();
    assert_eq!(
        crops,
        vec![
            "skill_current",
            "skill_next",
            "append_current",
            "append_next",
            "skill_panel"
        ]
    );
}

#[test]
fn a_stray_letter_after_a_dialog_digit_is_dropped_only_by_the_digit_set() {
    let script = || Scripted::new(vec![('2', 0.99), ('A', 0.6)]);
    let free = SkillLevelConfig {
        dialog_digits_only: false,
        ..SkillLevelConfig::default()
    };
    for crop in DIALOG {
        let read = read_with(&mut recognizer(script()), crop, &free, &image(crop)).unwrap();
        assert_eq!(read.observation.text, "2A", "{crop:?}");
        assert_eq!(read.level, Level::Unknown(Reason::Format), "{crop:?}");
        let read = read_with(
            &mut recognizer(script()),
            crop,
            &SkillLevelConfig::default(),
            &image(crop),
        )
        .unwrap();
        assert_eq!(read.observation.text, "2", "{crop:?}");
        assert_eq!(read.level, Level::Value(2), "{crop:?}");
    }
}

#[test]
fn the_panel_is_read_free_whatever_the_dialog_setting() {
    let read = read_with(
        &mut recognizer(Scripted::text("Lv.4/10", 0.99)),
        Crop::SkillPanel,
        &SkillLevelConfig::default(),
        &image(Crop::SkillPanel),
    )
    .unwrap();
    assert_eq!(read.level, Level::Value(4));
}

// The among-digits rule (crate::readers::among_digits).

use crate::readers::among_digits::Acceptance;

/// Strong characters, with the characters at `weak` given their own confidence and digit-class
/// sum; the others' sums are 1 for a digit and 0 otherwise.
fn weak_digits(crop: Crop, text: &str, weak: &[usize], digit: (f32, f32)) -> Observation {
    let mut seen = observation(crop, text, 0.99);
    for (i, c) in text.chars().enumerate() {
        seen.char_digit_sums[i] = if c.is_ascii_digit() { 0.99 } else { 0.0 };
    }
    for &i in weak {
        seen.char_confidences[i] = digit.0;
        seen.char_digit_sums[i] = digit.1;
    }
    seen
}

#[test]
fn a_level_refused_for_a_digit_whose_rest_went_to_the_blank_is_read() {
    let config = SkillLevelConfig::default();
    for (crop, text, weak, value) in [
        (Crop::SkillCurrent, "7", vec![0], 7),
        (Crop::AppendNext, "8", vec![0], 8),
        (Crop::SkillNext, "10", vec![0, 1], 10),
        (Crop::SkillPanel, "Lv.7/10", vec![3], 7),
        (Crop::SkillPanel, "Lv.10/10", vec![3, 4], 10),
    ] {
        let read = decide(weak_digits(crop, text, &weak, (0.7, 0.7)), crop, &config);
        assert_eq!(read.level, Level::Value(value), "{text}");
        assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits), "{text}");
        assert_eq!(read.digit_confidence_among_digits, Some(1.0), "{text}");
        let floors = SkillLevelConfig {
            among_digits: None,
            ..SkillLevelConfig::default()
        };
        let read = decide(weak_digits(crop, text, &weak, (0.7, 0.7)), crop, &floors);
        assert_eq!(read.level, Level::Unknown(Reason::LowConfidence), "{text}");
        assert_eq!(read.accepted_by, None, "{text}");
    }
}

#[test]
fn a_level_the_floors_accept_says_so() {
    let read = decide(
        observation(Crop::SkillCurrent, "4", 0.99),
        Crop::SkillCurrent,
        &SkillLevelConfig::default(),
    );
    assert_eq!(read.level, Level::Value(4));
    assert_eq!(read.accepted_by, Some(Acceptance::Floor));
}

#[test]
fn the_among_digits_floor_and_the_emitted_floor_at_and_below() {
    let config = SkillLevelConfig::default();
    let crop = Crop::SkillNext;
    // 0.59375 of 0.625 is exactly 0.95 (both exact in binary).
    for (digit, expected) in [
        ((0.59375, 0.625), Level::Value(5)),
        ((0.59375, 0.626), Level::Unknown(Reason::LowConfidence)),
        ((0.5, 0.5), Level::Value(5)),
        ((0.4999, 0.4999), Level::Unknown(Reason::LowConfidence)),
    ] {
        let read = decide(weak_digits(crop, "5", &[0], digit), crop, &config);
        assert_eq!(read.level, expected, "{digit:?}");
    }
}

#[test]
fn every_digit_of_a_ten_must_pass_the_rule() {
    let config = SkillLevelConfig::default();
    for (crop, text, digits) in [
        (Crop::SkillNext, "10", [0, 1]),
        (Crop::SkillPanel, "Lv.10/10", [3, 4]),
    ] {
        for weak in digits {
            let mut seen = weak_digits(crop, text, &digits, (0.7, 0.7));
            seen.char_digit_sums[weak] = 0.8;
            assert_eq!(
                decide(seen, crop, &config).level,
                Level::Unknown(Reason::LowConfidence),
                "{text} {weak}"
            );
        }
    }
}

#[test]
fn the_panel_text_floor_and_the_other_rules_still_refuse() {
    let config = SkillLevelConfig::default();
    let mut low_text = weak_digits(Crop::SkillPanel, "Lv.7/10", &[3], (0.7, 0.7));
    low_text.confidence = DEFAULT_MIN_PANEL_CONFIDENCE - 0.001;
    assert_eq!(
        decide(low_text, Crop::SkillPanel, &config).level,
        Level::Unknown(Reason::LowConfidence)
    );
    for (crop, text, reason) in [
        (Crop::SkillCurrent, "10", Reason::Range),
        (Crop::SkillNext, "0", Reason::Range),
        (Crop::SkillCurrent, "05", Reason::Format),
        (Crop::SkillPanel, "Lv.7/1", Reason::Format),
    ] {
        let weak: Vec<usize> = text
            .chars()
            .enumerate()
            .filter(|(_, c)| c.is_ascii_digit())
            .map(|(i, _)| i)
            .collect();
        let seen = weak_digits(crop, text, &weak, (0.7, 0.7));
        assert_eq!(
            decide(seen, crop, &config).level,
            Level::Unknown(reason),
            "{text}"
        );
    }
}

#[test]
fn the_recogniser_s_digit_sums_reach_the_rule() {
    let config = SkillLevelConfig::default();
    let read = read_with(
        &mut recognizer(Scripted::on_blank(vec![('6', 0.8)])),
        Crop::SkillCurrent,
        &config,
        &image(Crop::SkillCurrent),
    )
    .unwrap();
    assert_eq!(read.level, Level::Value(6));
    assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits));
    let read = read_with(
        &mut recognizer(Scripted::text("6", 0.8)),
        Crop::SkillCurrent,
        &config,
        &image(Crop::SkillCurrent),
    )
    .unwrap();
    assert_eq!(read.level, Level::Unknown(Reason::LowConfidence));
}
