use std::path::Path;

use super::*;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::InputTensor;

/// Classes: 0 blank, 1 "L", 2 "l", 3 "V", 4 "v", 5 ".", 6..=15 "0".."9", 16 "A".
const CHARACTERS: &str = "L\nl\nV\nv\n.\n0\n1\n2\n3\n4\n5\n6\n7\n8\n9\nA";

fn class_of(c: char) -> usize {
    match c {
        'L' => 1,
        'l' => 2,
        'V' => 3,
        'v' => 4,
        '.' => 5,
        '0'..='9' => 6 + (c as usize - '0' as usize),
        _ => 16,
    }
}

/// A backend that outputs what the test scripted, one (character, probability) per emitted
/// character with a blank step between two, as the support-score tests do. It counts its runs.
struct Scripted {
    characters: CharacterList,
    script: Vec<(char, f32)>,
    runs: usize,
}

impl Scripted {
    fn new(script: Vec<(char, f32)>) -> Self {
        Self {
            characters: CharacterList::from_metadata(CHARACTERS).unwrap(),
            script,
            runs: 0,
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
                    row.fill((1.0 - p) / (classes - 1) as f32);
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

/// The suffix the app cuts after an unscaled KR "Lv." (31x24 template).
const W: usize = 52;
const H: usize = 28;

fn panel(width: usize, height: usize) -> GrayImage {
    let pixels = (0..width * height)
        .map(|i| 100 + ((i % width) * 7 + (i / width) * 13) as u8 % 50)
        .collect();
    GrayImage::new(width, height, pixels).unwrap()
}

fn observation(text: &str, confidence: f64) -> Observation {
    Observation {
        text: text.to_owned(),
        confidence,
        char_confidences: text.chars().map(|_| confidence as f32).collect(),
        digit_confidence: if text.is_empty() {
            None
        } else {
            Some(confidence as f32)
        },
        crop_size: (W, H),
        featureless: false,
    }
}

fn decided(text: &str, confidence: f64) -> Level {
    decide(observation(text, confidence), &NpLevelConfig::default()).level
}

fn recognizer(script: Scripted) -> Recognizer<Scripted> {
    Recognizer::new(script).unwrap()
}

#[test]
fn every_level_is_read() {
    for level in 1..=5u8 {
        assert_eq!(
            decided(&format!("Lv.{level}"), 0.99),
            Level::Value(level),
            "{level}"
        );
    }
}

#[test]
fn l_and_v_in_either_case_and_the_dot_optional_are_read() {
    for text in ["Lv.3", "LV.3", "lv.3", "lV.3", "Lv3", "LV3", "lv3"] {
        assert_eq!(decided(text, 0.99), Level::Value(3), "{text}");
    }
}

#[test]
fn a_text_that_is_not_lv_n_is_unknown_with_the_reason_format() {
    for text in [
        "Lv.", "Lv", "Lv.33", "Lv.3.", "Lv..3", "Lx.3", "v.3", "L.3", "ALv.3", "Lv.A", "Lv.3A",
        "3", "Lv 3", "Lv. 3", " Lv.3", "Lv.3 ", ".Lv3", "VL.3", "Lv.٣",
    ] {
        assert_eq!(
            decided(text, 0.99),
            Level::Unknown(Reason::Format),
            "{text:?}"
        );
    }
}

#[test]
fn levels_0_and_6_to_9_are_unknown_with_the_reason_range() {
    for digit in [0u8, 6, 7, 8, 9] {
        assert_eq!(
            decided(&format!("Lv.{digit}"), 0.99),
            Level::Unknown(Reason::Range),
            "{digit}"
        );
    }
}

#[test]
fn parse_returns_the_digit_whatever_it_is() {
    assert_eq!(parse("Lv.0"), Some(0));
    assert_eq!(parse("lV9"), Some(9));
    assert_eq!(parse("Lv.10"), None);
    assert_eq!(parse(""), None);
}

#[test]
fn a_text_below_the_text_floor_is_unknown_and_one_at_it_is_read() {
    let config = NpLevelConfig::default();
    let mut below = observation("Lv.4", 0.99);
    below.confidence = DEFAULT_MIN_CONFIDENCE - 0.001;
    assert_eq!(
        decide(below, &config).level,
        Level::Unknown(Reason::LowConfidence)
    );
    let mut at = observation("Lv.4", 0.99);
    at.confidence = DEFAULT_MIN_CONFIDENCE;
    assert_eq!(decide(at, &config).level, Level::Value(4));
}

#[test]
fn a_nan_text_confidence_is_unknown() {
    let mut nan = observation("Lv.4", 0.99);
    nan.confidence = f64::NAN;
    assert_eq!(
        decide(nan, &NpLevelConfig::default()).level,
        Level::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn a_digit_below_the_digit_floor_is_unknown_and_one_at_it_is_read() {
    let config = NpLevelConfig::default();
    let mut below = observation("Lv.2", 0.99);
    below.digit_confidence = Some(DEFAULT_MIN_DIGIT_CONFIDENCE - 0.001);
    assert_eq!(
        decide(below, &config).level,
        Level::Unknown(Reason::LowConfidence)
    );
    let mut at = observation("Lv.2", 0.99);
    at.digit_confidence = Some(DEFAULT_MIN_DIGIT_CONFIDENCE);
    assert_eq!(decide(at, &config).level, Level::Value(2));
}

#[test]
fn a_missing_or_nan_digit_confidence_is_unknown() {
    for digit in [None, Some(f32::NAN)] {
        let mut missing = observation("Lv.2", 0.99);
        missing.digit_confidence = digit;
        assert_eq!(
            decide(missing, &NpLevelConfig::default()).level,
            Level::Unknown(Reason::LowConfidence),
            "{digit:?}"
        );
    }
}

#[test]
fn the_reader_takes_the_last_character_as_the_digit() {
    // A weak `v`, as on the measured crops, does not count; a weak digit does.
    let weak_v = Scripted::new(vec![('L', 0.99), ('v', 0.6), ('.', 0.99), ('3', 0.99)]);
    let read = read_with(
        &mut recognizer(weak_v),
        &NpLevelConfig::default(),
        &panel(W, H),
    )
    .unwrap();
    assert_eq!(read.level, Level::Value(3));
    assert!((read.observation.digit_confidence.unwrap() - 0.99).abs() < 1e-4);
    let weak_digit = Scripted::new(vec![('L', 0.99), ('v', 0.99), ('.', 0.99), ('3', 0.85)]);
    let read = read_with(
        &mut recognizer(weak_digit),
        &NpLevelConfig::default(),
        &panel(W, H),
    )
    .unwrap();
    assert_eq!(read.level, Level::Unknown(Reason::LowConfidence));
}

#[test]
fn confidences_that_do_not_match_the_text_leave_no_digit_confidence() {
    assert_eq!(digit_confidence("Lv.3", &[0.9, 0.8, 0.9, 0.95]), Some(0.95));
    assert_eq!(digit_confidence("Lv.3", &[0.9, 0.8, 0.95]), None);
    assert_eq!(digit_confidence("Lv.3", &[0.9, 0.8, 0.9, 0.95, 0.99]), None);
    assert_eq!(digit_confidence("", &[]), None);
}

#[test]
fn an_empty_text_is_blank() {
    assert_eq!(decided("", 0.0), Level::Unknown(Reason::Blank));
}

#[test]
fn a_crop_without_texture_is_blank_whatever_the_text() {
    let mut flat = observation("Lv.5", 0.99);
    flat.featureless = true;
    assert_eq!(
        decide(flat, &NpLevelConfig::default()).level,
        Level::Unknown(Reason::Blank)
    );
    let flat_crop = GrayImage::new(W, H, vec![120; W * H]).unwrap();
    let read = read_with(
        &mut recognizer(Scripted::text("Lv.5", 0.99)),
        &NpLevelConfig::default(),
        &flat_crop,
    )
    .unwrap();
    assert!(read.observation.featureless);
    assert_eq!(read.level, Level::Unknown(Reason::Blank));
}

#[test]
fn a_crop_of_another_size_is_unknown_and_not_read() {
    let b = CROP_BOUNDS;
    for size in [
        (b.min_width - 1, H),
        (b.max_width + 1, H),
        (W, b.min_height - 1),
        (W, b.max_height + 1),
        (60, 30 + 10),
        (448, 52),
    ] {
        let mut recognizer = recognizer(Scripted::text("Lv.5", 0.99));
        let read = read_with(
            &mut recognizer,
            &NpLevelConfig::default(),
            &panel(size.0, size.1),
        )
        .unwrap();
        assert_eq!(read.level, Level::Unknown(Reason::CropSize), "{size:?}");
        assert_eq!(recognizer.backend().runs, 0, "{size:?}");
        assert_eq!(read.observation.text, "", "{size:?}");
        let mut seen = observation("Lv.5", 0.99);
        seen.crop_size = size;
        assert_eq!(
            decide(seen, &NpLevelConfig::default()).level,
            Level::Unknown(Reason::CropSize),
            "{size:?}"
        );
    }
}

#[test]
fn the_bounds_are_inclusive() {
    let b = CROP_BOUNDS;
    for size in [
        (b.min_width, b.min_height),
        (b.max_width, b.max_height),
        (b.min_width, b.max_height),
        (b.max_width, b.min_height),
    ] {
        let mut recognizer = recognizer(Scripted::text("Lv.1", 0.99));
        let read = read_with(
            &mut recognizer,
            &NpLevelConfig::default(),
            &panel(size.0, size.1),
        )
        .unwrap();
        assert_eq!(read.level, Level::Value(1), "{size:?}");
        assert_eq!(recognizer.backend().runs, 1, "{size:?}");
    }
}

#[test]
fn the_reader_reads_through_any_backend() {
    let read = read_with(
        &mut recognizer(Scripted::text("LV.4", 0.97)),
        &NpLevelConfig::default(),
        &panel(W, H),
    )
    .unwrap();
    assert_eq!(read.level, Level::Value(4));
    assert_eq!(read.observation.text, "LV.4");
    assert_eq!(read.observation.crop_size, (W, H));
    assert!((read.observation.confidence - 0.97).abs() < 1e-4);
    assert_eq!(read.observation.char_confidences.len(), 4);
}

#[test]
fn the_defaults_are_pinned() {
    assert_eq!(
        NpLevelConfig::default(),
        NpLevelConfig {
            min_confidence: 0.78,
            min_digit_confidence: 0.90,
            crop_bounds: CropBounds {
                min_width: 27,
                max_width: 64,
                min_height: 22,
                max_height: 33,
            },
        }
    );
    assert_eq!((MIN_LEVEL, MAX_LEVEL), (1, 5));
}

#[test]
fn crop_bounds_match_the_shared_table() {
    let mut entries = Vec::new();
    for line in include_str!("crop-size.txt")
        .lines()
        .filter(|l| !l.starts_with('#') && !l.trim().is_empty())
    {
        let fields: Vec<&str> = line.split(' ').collect();
        assert_eq!(fields.len(), 2, "{line}");
        entries.push((fields[0].to_owned(), fields[1].parse::<usize>().unwrap()));
    }
    let ours = vec![
        ("min_width".to_owned(), CROP_BOUNDS.min_width),
        ("max_width".to_owned(), CROP_BOUNDS.max_width),
        ("min_height".to_owned(), CROP_BOUNDS.min_height),
        ("max_height".to_owned(), CROP_BOUNDS.max_height),
    ];
    assert_eq!(entries, ours);
    assert_eq!(NpLevelConfig::default().crop_bounds, CROP_BOUNDS);
}

#[test]
fn reason_names_are_distinct() {
    let names: Vec<&str> = Reason::ALL.iter().map(|r| r.name()).collect();
    assert_eq!(
        names,
        vec!["blank", "low_confidence", "format", "range", "crop_size"]
    );
}
