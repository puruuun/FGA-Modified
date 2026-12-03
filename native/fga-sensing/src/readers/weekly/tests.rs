use std::path::Path;

use super::*;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::InputTensor;

/// Classes: 0 blank, 1..=10 "0".."9", 11 "A", 12 "の", 13 "城".
const MODEL_CHARACTERS: &str = "0\n1\n2\n3\n4\n5\n6\n7\n8\n9\nA\nの\n城";

fn class_of(c: char) -> usize {
    match c {
        '0'..='9' => 1 + (c as usize - '0' as usize),
        'A' => 11,
        'の' => 12,
        _ => 13,
    }
}

/// One (character, probability) per emitted character with a blank step between two, as the other
/// reader tests do. It counts its runs.
struct Scripted {
    characters: CharacterList,
    script: Vec<(char, f32)>,
    runs: usize,
    widths: Vec<usize>,
    /// Every row multiplied by this, and with `negative` one value of each emitting row moved
    /// below 0 (the row still sums to `row_scale`): outputs a broken kernel could give.
    row_scale: f32,
    negative: bool,
}

impl Scripted {
    fn new(script: Vec<(char, f32)>) -> Self {
        Self {
            characters: CharacterList::from_metadata(MODEL_CHARACTERS).unwrap(),
            script,
            runs: 0,
            widths: Vec::new(),
            row_scale: 1.0,
            negative: false,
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
        self.widths.push(input.width());
        let steps = input.width() / 8;
        let classes = self.characters.class_count();
        let mut data = vec![0.0f32; steps * classes];
        for step in 0..steps {
            let row = &mut data[step * classes..(step + 1) * classes];
            match (step % 2, self.script.get(step / 2)) {
                (0, Some(&(c, p))) => {
                    row.fill((1.0 - p) / (classes - 1) as f32);
                    row[class_of(c)] = p;
                    if self.negative {
                        row[classes - 1] -= 0.01;
                        row[0] += 0.01;
                    }
                }
                _ => row[0] = 1.0,
            }
            row.iter_mut().for_each(|v| *v *= self.row_scale);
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

fn image(crop: Crop) -> GrayImage {
    let (w, h) = crop.size();
    textured(w, h)
}

fn observation(crop: Crop, text: &str, confidence: f32) -> Observation {
    Observation {
        text: text.to_owned(),
        confidence: f64::from(confidence),
        char_confidences: text.chars().map(|_| confidence).collect(),
        char_candidates: Vec::new(),
        crop_size: crop.size(),
        featureless: false,
    }
}

fn decided(crop: Crop, text: &str, confidence: f32) -> Value {
    decide(
        observation(crop, text, confidence),
        crop,
        &WeeklyConfig::default(),
    )
    .value
}

fn recognizer(script: Scripted) -> Recognizer<Scripted> {
    Recognizer::new(script).unwrap()
}

const AP: [Crop; 2] = [Crop::PanelAp, Crop::VaultAp];
const TEXT: [Crop; 6] = [
    Crop::Name,
    Crop::Spot,
    Crop::KrName,
    Crop::KrSpot,
    Crop::VaultName,
    Crop::KrVaultName,
];

#[test]
fn every_ap_is_read_and_others_are_refused() {
    for crop in AP {
        for ap in 1..=99u8 {
            assert_eq!(
                decided(crop, &ap.to_string(), 0.99),
                Value::Ap(ap),
                "{crop:?}"
            );
        }
        assert_eq!(decided(crop, "0", 0.99), Value::Unknown(Reason::Range));
        for text in ["05", "100", "1 0", "A", "4A", "城"] {
            assert_eq!(
                decided(crop, text, 0.99),
                Value::Unknown(Reason::Format),
                "{crop:?} {text}"
            );
        }
    }
}

#[test]
fn an_ap_below_a_floor_is_unknown_and_one_at_it_is_read() {
    let config = WeeklyConfig::default();
    for crop in AP {
        let mut seen = observation(crop, "21", 0.99);
        seen.char_confidences = vec![0.99, 0.90];
        assert_eq!(decide(seen.clone(), crop, &config).value, Value::Ap(21));
        seen.char_confidences[1] = 0.899;
        assert_eq!(
            decide(seen, crop, &config).value,
            Value::Unknown(Reason::LowConfidence)
        );
        let mut low = observation(crop, "21", 0.99);
        low.confidence = 0.8999;
        assert_eq!(
            decide(low.clone(), crop, &config).value,
            Value::Unknown(Reason::LowConfidence)
        );
        low.confidence = f64::NAN;
        assert_eq!(
            decide(low, crop, &config).value,
            Value::Unknown(Reason::LowConfidence)
        );
    }
}

#[test]
fn nan_or_mismatched_digit_confidences_fail_closed() {
    let config = WeeklyConfig::default();
    let mut nan = observation(Crop::PanelAp, "21", 0.99);
    nan.char_confidences = vec![f32::NAN, 0.99];
    assert_eq!(
        decide(nan, Crop::PanelAp, &config).value,
        Value::Unknown(Reason::LowConfidence)
    );
    for confidences in [vec![], vec![0.99], vec![0.99; 3]] {
        let mut seen = observation(Crop::PanelAp, "21", 0.99);
        seen.char_confidences = confidences.clone();
        assert_eq!(
            decide(seen, Crop::PanelAp, &config).value,
            Value::Unknown(Reason::LowConfidence),
            "{confidences:?}"
        );
    }
}

#[test]
fn a_text_is_answered_whatever_its_confidence_with_its_weakest_character() {
    let config = WeeklyConfig::default();
    for crop in TEXT {
        let mut seen = observation(crop, "赦免の城", 0.3);
        seen.char_confidences = vec![0.9, 0.8, 0.95, 0.3];
        let read = decide(seen, crop, &config);
        assert_eq!(read.value, Value::Text, "{crop:?}");
        assert!((read.weakest.unwrap() - 0.3).abs() < 1e-6);
        let mut odd = observation(crop, "赦免の城", 0.9);
        odd.char_confidences = vec![0.9];
        let read = decide(odd, crop, &config);
        assert_eq!(read.value, Value::Text);
        assert_eq!(read.weakest, None);
    }
}

#[test]
fn an_empty_or_featureless_crop_is_blank() {
    let config = WeeklyConfig::default();
    for crop in Crop::ALL {
        for text in ["", "  "] {
            assert_eq!(
                decided(crop, text, 0.99),
                Value::Unknown(Reason::Blank),
                "{crop:?}"
            );
        }
        let mut flat = observation(crop, "21", 0.99);
        flat.featureless = true;
        assert_eq!(
            decide(flat, crop, &config).value,
            Value::Unknown(Reason::Blank)
        );
    }
    let (w, h) = Crop::PanelAp.size();
    let read = read_with(
        &mut recognizer(Scripted::text("21", 0.99)),
        Crop::PanelAp,
        &config,
        &GrayImage::new(w, h, vec![30; w * h]).unwrap(),
    )
    .unwrap();
    assert!(read.observation.featureless);
    assert_eq!(read.value, Value::Unknown(Reason::Blank));
}

#[test]
fn an_ap_crop_of_another_size_is_unknown_and_not_read() {
    let config = WeeklyConfig::default();
    for crop in AP {
        let (w, h) = crop.size();
        for size in [(w - 2, h), (w + 2, h), (w, h - 2), (w, h + 2)] {
            let mut recognizer = recognizer(Scripted::text("21", 0.99));
            let read =
                read_with(&mut recognizer, crop, &config, &textured(size.0, size.1)).unwrap();
            assert_eq!(
                read.value,
                Value::Unknown(Reason::CropSize),
                "{crop:?} {size:?}"
            );
            assert_eq!(recognizer.backend().runs, 0);
        }
        for size in [(w - 1, h), (w + 1, h + 1)] {
            let read = read_with(
                &mut recognizer(Scripted::text("21", 0.99)),
                crop,
                &config,
                &textured(size.0, size.1),
            )
            .unwrap();
            assert_eq!(read.value, Value::Ap(21), "{crop:?} {size:?}");
        }
    }
}

#[test]
fn a_text_crop_must_fit_its_band() {
    let config = WeeklyConfig::default();
    for crop in TEXT {
        let (w, h) = crop.size();
        for size in [(w + 2, h), (w, h + 2), (3, h), (w, 3)] {
            let mut recognizer = recognizer(Scripted::text("の城", 0.99));
            let read =
                read_with(&mut recognizer, crop, &config, &textured(size.0, size.1)).unwrap();
            assert_eq!(
                read.value,
                Value::Unknown(Reason::CropSize),
                "{crop:?} {size:?}"
            );
            assert_eq!(recognizer.backend().runs, 0);
        }
        for size in [(w + 1, h + 1), (4, 4), (76, 21)] {
            let read = read_with(
                &mut recognizer(Scripted::text("の城", 0.99)),
                crop,
                &config,
                &textured(size.0, size.1),
            )
            .unwrap();
            assert_eq!(read.value, Value::Text, "{crop:?} {size:?}");
            assert_eq!(read.observation.text, "の城");
        }
    }
}

#[test]
fn a_wide_text_crop_is_read_at_the_planned_width() {
    let mut recognizer = recognizer(Scripted::text("の城", 0.99));
    let config = WeeklyConfig::default();
    for crop in TEXT {
        let (w, h) = crop.size();
        read_with(&mut recognizer, crop, &config, &textured(w, h)).unwrap();
    }
    read_with(
        &mut recognizer,
        Crop::PanelAp,
        &config,
        &image(Crop::PanelAp),
    )
    .unwrap();
    let min = recognizer.min_width();
    assert_eq!(recognizer.backend().widths, vec![min; TEXT.len() + 1]);
}

#[test]
fn an_ap_is_read_with_digits_only_and_a_text_free() {
    let script = || Scripted::new(vec![('2', 0.99), ('1', 0.99), ('A', 0.95)]);
    let read = read_with(
        &mut recognizer(script()),
        Crop::PanelAp,
        &WeeklyConfig::default(),
        &image(Crop::PanelAp),
    )
    .unwrap();
    assert_eq!(read.observation.text, "21");
    assert_eq!(read.value, Value::Ap(21));
    let read = read_with(
        &mut recognizer(script()),
        Crop::Name,
        &WeeklyConfig::default(),
        &textured(60, 21),
    )
    .unwrap();
    assert_eq!(read.observation.text, "21A");
    assert_eq!(read.value, Value::Text);
}

#[test]
fn a_text_read_carries_each_characters_candidates_and_an_ap_read_none() {
    let script = || Scripted::new(vec![('の', 0.7), ('城', 0.99)]);
    for crop in [
        Crop::Name,
        Crop::Spot,
        Crop::KrName,
        Crop::KrSpot,
        Crop::VaultName,
        Crop::KrVaultName,
    ] {
        let read = read_with(
            &mut recognizer(script()),
            crop,
            &WeeklyConfig::default(),
            &textured(60, 21),
        )
        .unwrap();
        let o = &read.observation;
        assert_eq!(o.text, "の城");
        assert_eq!(o.char_candidates.len(), 2);
        for ((c, candidates), confidence) in o
            .text
            .chars()
            .zip(&o.char_candidates)
            .zip(&o.char_confidences)
        {
            // The character itself first; the rest of the step is spread evenly, so the blank and
            // "0", the two lowest classes, follow it.
            assert_eq!(candidates[0].symbol, CandidateSymbol::Char(c));
            assert_eq!(candidates[0].probability, *confidence);
            assert_eq!(candidates[1].symbol, CandidateSymbol::Blank);
            assert_eq!(candidates[2].symbol, CandidateSymbol::Char('0'));
            assert!(candidates[1].probability >= candidates[2].probability);
        }
    }
    let read = read_with(
        &mut recognizer(Scripted::text("21", 0.99)),
        Crop::PanelAp,
        &WeeklyConfig::default(),
        &image(Crop::PanelAp),
    )
    .unwrap();
    assert_eq!(read.value, Value::Ap(21));
    assert!(read.observation.char_candidates.is_empty());
}

#[test]
fn a_text_read_whose_rows_are_not_distributions_is_an_error() {
    let read_at = |probability: f32, scale: f32, negative: bool, crop: Crop, image: &GrayImage| {
        let mut script = Scripted::text("21", probability);
        script.row_scale = scale;
        script.negative = negative;
        read_with(
            &mut recognizer(script),
            crop,
            &WeeklyConfig::default(),
            image,
        )
    };
    let read = |scale: f32, negative: bool, crop: Crop, image: &GrayImage| {
        read_at(0.9, scale, negative, crop, image)
    };
    let text = textured(60, 21);
    for crop in [
        Crop::Name,
        Crop::Spot,
        Crop::KrName,
        Crop::KrSpot,
        Crop::VaultName,
        Crop::KrVaultName,
    ] {
        // A value above 1 within the sum's tolerance: refused, as the app's wire parser would.
        assert!(read_at(1.0, 1.0, false, crop, &text).is_ok(), "{crop:?}");
        assert!(read_at(0.9, 1.0005, false, crop, &text).is_ok(), "{crop:?}");
        match read_at(1.0, 1.0005, false, crop, &text) {
            Err(Error::InvalidStepProbabilities { character, .. }) => {
                assert_eq!(character, 0, "{crop:?}")
            }
            other => panic!("{crop:?} above 1: {other:?}"),
        }
        assert!(read(1.0, false, crop, &text).is_ok(), "{crop:?}");
        assert!(read(1.0009, false, crop, &text).is_ok(), "{crop:?}");
        assert!(read(0.9991, false, crop, &text).is_ok(), "{crop:?}");
        for (scale, negative) in [(1.002, false), (0.998, false), (1.0, true)] {
            match read(scale, negative, crop, &text) {
                Err(Error::InvalidStepProbabilities { character, .. }) => {
                    assert_eq!(character, 0, "{crop:?}")
                }
                other => panic!("{crop:?} {scale} {negative}: {other:?}"),
            }
        }
    }
    // An AP read weighs no candidates and keeps its own rules.
    assert_eq!(
        read(1.002, false, Crop::PanelAp, &image(Crop::PanelAp))
            .unwrap()
            .value,
        Value::Ap(21)
    );
}

#[test]
fn the_defaults_are_pinned() {
    assert_eq!(
        WeeklyConfig::default(),
        WeeklyConfig {
            min_digit_confidence: 0.90,
            min_text_confidence: 0.90,
            size_slack: 1,
            max_step_sum_deviation: 1e-3,
        }
    );
    assert_eq!(AP_CHARACTERS, "0123456789");
    assert_eq!(AP_VALUES, 1..=99);
    assert_eq!(MIN_TEXT_SIDE, 4);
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
            "panel_ap",
            "vault_ap",
            "name",
            "spot",
            "kr_name",
            "kr_spot",
            "vault_name",
            "kr_vault_name"
        ]
    );
}

#[test]
fn only_the_kr_text_kinds_are_korean_and_they_read_as_their_jp_twins() {
    let korean: Vec<Crop> = Crop::ALL.into_iter().filter(|c| c.is_korean()).collect();
    assert_eq!(korean, vec![Crop::KrName, Crop::KrSpot, Crop::KrVaultName]);
    for (kr, jp) in [
        (Crop::KrName, Crop::Name),
        (Crop::KrSpot, Crop::Spot),
        (Crop::KrVaultName, Crop::VaultName),
    ] {
        assert_eq!(kr.size(), jp.size());
        assert!(!kr.is_ap());
        let (w, h) = kr.size();
        let config = WeeklyConfig::default();
        let read = |crop| {
            read_with(
                &mut recognizer(Scripted::text("の城", 0.99)),
                crop,
                &config,
                &textured(w, h),
            )
            .unwrap()
        };
        assert_eq!(read(kr), read(jp));
        assert_eq!(read(kr).value, Value::Text);
    }
}

#[test]
fn a_vault_name_is_read_as_text_inside_its_band_and_refused_outside() {
    let config = WeeklyConfig::default();
    for crop in [Crop::VaultName, Crop::KrVaultName] {
        assert_eq!(crop.size(), (330, 28));
        let fits = |w: usize, h: usize| {
            read_with(
                &mut recognizer(Scripted::text("宝物庫", 0.99)),
                crop,
                &config,
                &textured(w, h),
            )
            .unwrap()
            .value
        };
        assert_eq!(fits(330, 28), Value::Text, "{crop:?}");
        assert_eq!(fits(331, 29), Value::Text, "{crop:?}");
        assert_eq!(fits(332, 28), Value::Unknown(Reason::CropSize), "{crop:?}");
        assert_eq!(fits(330, 30), Value::Unknown(Reason::CropSize), "{crop:?}");
    }
}
