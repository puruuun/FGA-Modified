use std::path::Path;

use super::*;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::InputTensor;

/// Classes: 0 blank, 1..=10 "0".."9", 11 "A", 12 "一".
const MODEL_CHARACTERS: &str = "0\n1\n2\n3\n4\n5\n6\n7\n8\n9\nA\n一";

fn class_of(c: char) -> usize {
    match c {
        '0'..='9' => 1 + (c as usize - '0' as usize),
        'A' => 11,
        _ => 12,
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
            characters: CharacterList::from_metadata(MODEL_CHARACTERS).unwrap(),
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

fn textured(width: usize, height: usize) -> GrayImage {
    let pixels = (0..width * height)
        .map(|i| 100 + ((i % width) * 7 + (i / width) * 13) as u8 % 50)
        .collect();
    GrayImage::new(width, height, pixels).unwrap()
}

const KR: (usize, usize) = (13, 17);
const JP: (usize, usize) = (14, 17);

fn observation(text: &str, confidence: f32) -> Observation {
    Observation {
        text: text.to_owned(),
        confidence: f64::from(confidence),
        char_confidences: text.chars().map(|_| confidence).collect(),
        crop_size: KR,
        featureless: false,
    }
}

fn decided(text: &str, confidence: f32) -> Turns {
    decide(observation(text, confidence), &NpTurnsConfig::default()).turns
}

fn recognizer(script: Scripted) -> Recognizer<Scripted> {
    Recognizer::new(script).unwrap()
}

#[test]
fn every_digit_from_one_to_nine_is_read_on_both_sizes() {
    let config = NpTurnsConfig::default();
    for size in [KR, JP] {
        for turns in 1..=9u8 {
            let text = turns.to_string();
            let read = read_with(
                &mut recognizer(Scripted::text(&text, 0.95)),
                &config,
                &textured(size.0, size.1),
            )
            .unwrap();
            assert_eq!(read.turns, Turns::Value(turns), "{size:?} {turns}");
            assert!((read.digit_confidence.unwrap() - 0.95).abs() < 1e-4);
        }
    }
}

#[test]
fn zero_is_range() {
    assert_eq!(decided("0", 0.99), Turns::Unknown(Reason::Range));
}

#[test]
fn anything_but_one_ascii_digit_is_format() {
    for text in ["12", "10", "11", "1 ", " 1", "A", "1A", "一", "１", "—"] {
        assert_eq!(
            decided(text, 0.99),
            Turns::Unknown(Reason::Format),
            "{text}"
        );
    }
}

#[test]
fn a_digit_below_the_floor_is_unknown_and_one_at_it_is_read() {
    assert_eq!(decided("3", DEFAULT_MIN_DIGIT_CONFIDENCE), Turns::Value(3));
    let below = decide(observation("3", 0.899), &NpTurnsConfig::default());
    assert_eq!(below.turns, Turns::Unknown(Reason::LowConfidence));
    assert_eq!(below.digit_confidence, Some(0.899));
    // The research's strongest digit on a crop without a banner.
    assert_eq!(decided("1", 0.724), Turns::Unknown(Reason::LowConfidence));
}

#[test]
fn an_infinite_confidence_is_unknown() {
    // The recogniser never gives one (`Probabilities::new` refuses non-finite values); `decide` is
    // a pure function and checks for itself.
    let mut inf = observation("3", 0.99);
    inf.char_confidences = vec![f32::INFINITY];
    assert_eq!(
        decide(inf, &NpTurnsConfig::default()).turns,
        Turns::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn a_nan_or_missing_confidence_is_unknown() {
    let mut nan = observation("3", 0.99);
    nan.char_confidences = vec![f32::NAN];
    assert_eq!(
        decide(nan, &NpTurnsConfig::default()).turns,
        Turns::Unknown(Reason::LowConfidence)
    );
    for confidences in [vec![], vec![0.99, 0.99]] {
        let mut seen = observation("3", 0.99);
        seen.char_confidences = confidences.clone();
        assert_eq!(
            decide(seen, &NpTurnsConfig::default()).turns,
            Turns::Unknown(Reason::LowConfidence),
            "{confidences:?}"
        );
    }
}

#[test]
fn an_empty_or_featureless_crop_is_blank() {
    let config = NpTurnsConfig::default();
    assert_eq!(decided("", 0.0), Turns::Unknown(Reason::Blank));
    let mut flat = observation("3", 0.99);
    flat.featureless = true;
    assert_eq!(decide(flat, &config).turns, Turns::Unknown(Reason::Blank));
    let read = read_with(
        &mut recognizer(Scripted::text("3", 0.99)),
        &config,
        &GrayImage::new(KR.0, KR.1, vec![30; KR.0 * KR.1]).unwrap(),
    )
    .unwrap();
    assert!(read.observation.featureless);
    assert_eq!(read.turns, Turns::Unknown(Reason::Blank));
}

#[test]
fn a_crop_of_another_size_is_unknown_and_not_read() {
    let config = NpTurnsConfig::default();
    for size in [
        (11, 17),
        (16, 17),
        (13, 15),
        (14, 19),
        (26, 34),
        (28, 34),
        (60, 30),
    ] {
        let mut recognizer = recognizer(Scripted::text("3", 0.99));
        let read = read_with(&mut recognizer, &config, &textured(size.0, size.1)).unwrap();
        assert_eq!(read.turns, Turns::Unknown(Reason::CropSize), "{size:?}");
        assert_eq!(recognizer.backend().runs, 0, "{size:?}");
        let mut seen = observation("3", 0.99);
        seen.crop_size = size;
        assert_eq!(
            decide(seen, &config).turns,
            Turns::Unknown(Reason::CropSize),
            "{size:?}"
        );
    }
}

#[test]
fn a_crop_one_pixel_off_is_read() {
    let config = NpTurnsConfig::default();
    for size in [(12, 17), (15, 17), (13, 16), (14, 18), (15, 18), (12, 16)] {
        let mut recognizer = recognizer(Scripted::text("4", 0.99));
        let read = read_with(&mut recognizer, &config, &textured(size.0, size.1)).unwrap();
        assert_eq!(read.turns, Turns::Value(4), "{size:?}");
        assert_eq!(recognizer.backend().runs, 1, "{size:?}");
    }
}

#[test]
fn the_recogniser_is_restricted_to_digits() {
    let read = read_with(
        &mut recognizer(Scripted::new(vec![('2', 0.99), ('A', 0.6)])),
        &NpTurnsConfig::default(),
        &textured(KR.0, KR.1),
    )
    .unwrap();
    assert_eq!(read.observation.text, "2");
    assert_eq!(read.turns, Turns::Value(2));
    let read = read_with(
        &mut recognizer(Scripted::text("一", 0.99)),
        &NpTurnsConfig::default(),
        &textured(JP.0, JP.1),
    )
    .unwrap();
    assert_ne!(read.observation.text, "一");
    assert_eq!(read.turns.value(), None);
}

#[test]
fn the_defaults_are_pinned() {
    assert_eq!(
        NpTurnsConfig::default(),
        NpTurnsConfig {
            min_digit_confidence: 0.90,
            size_slack: 1,
        }
    );
    assert_eq!(TURNS, 1..=9);
    assert_eq!(super::CHARACTERS, "0123456789");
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
    let ours: Vec<(String, (usize, usize))> = CROP_SIZES
        .iter()
        .map(|(name, size)| ((*name).to_owned(), *size))
        .collect();
    assert_eq!(sizes, ours);
    assert_eq!(slack, Some(SIZE_SLACK));
}

#[test]
fn reason_names_are_distinct() {
    let reasons: Vec<&str> = Reason::ALL.iter().map(|r| r.name()).collect();
    assert_eq!(
        reasons,
        vec!["blank", "low_confidence", "format", "range", "crop_size"]
    );
}

#[test]
fn a_weak_digit_is_refused_even_when_its_rest_went_to_the_blank() {
    // The among-digits rule of the bond, NP level and skill level readers is not used here: crops
    // without a banner are told apart by the digit's own confidence, and the rule read 4 of them
    // as turns in the research (docs/qa/engine-digit-recovery.md).
    let read = read_with(
        &mut recognizer(Scripted::on_blank(vec![('3', 0.7)])),
        &NpTurnsConfig::default(),
        &textured(KR.0, KR.1),
    )
    .unwrap();
    assert_eq!(read.observation.text, "3");
    assert_eq!(read.turns, Turns::Unknown(Reason::LowConfidence));
}
