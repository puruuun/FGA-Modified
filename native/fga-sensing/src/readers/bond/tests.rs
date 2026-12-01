use std::path::Path;

use super::*;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::InputTensor;

/// Classes: 0 blank, 1..=10 "0".."9", 11 "+", 12 "(", 13 ")", 14 ",", 15 " ", 16 "A", 17 "—".
const MODEL_CHARACTERS: &str = "0\n1\n2\n3\n4\n5\n6\n7\n8\n9\n+\n(\n)\n,\n \nA\n—";

fn class_of(c: char) -> usize {
    match c {
        '0'..='9' => 1 + (c as usize - '0' as usize),
        '+' => 11,
        '(' => 12,
        ')' => 13,
        ',' => 14,
        ' ' => 15,
        'A' => 16,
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

fn image(crop: Crop) -> GrayImage {
    let (w, h) = crop.size();
    textured(w, h)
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
        ink_runs: Vec::new(),
    }
}

fn decided(crop: Crop, text: &str, confidence: f32) -> Value {
    decide(
        observation(crop, text, confidence),
        crop,
        &BondConfig::default(),
    )
    .value
}

fn gain(base: u32, bonus: u32) -> Value {
    Value::Gain { base, bonus }
}

fn recognizer(script: Scripted) -> Recognizer<Scripted> {
    Recognizer::new(script).unwrap()
}

#[test]
fn every_spelling_of_the_gain_grammar_is_read() {
    for (text, value) in [
        ("+25(+6)", gain(25, 6)),
        ("25(6)", gain(25, 6)),
        ("+ 1,830(+1,976)", gain(1830, 1976)),
        ("1,098(+263)", gain(1098, 263)),
        ("+4748(+4632)", gain(4748, 4632)),
        ("+ 365 ( + 372 )", gain(365, 372)),
        ("+0(+0)", gain(0, 0)),
        ("+1,234,567(+12)", gain(1_234_567, 12)),
    ] {
        assert_eq!(decided(Crop::Gain, text, 0.99), value, "{text}");
    }
}

#[test]
fn a_gain_off_the_grammar_is_format() {
    for text in [
        "+25",
        "(+6)",
        "+25(+6",
        "+25+6)",
        "25(6)7",
        "+25(+6)(+1)",
        "++25(+6)",
        "+25(++6)",
        ",098(+263)",
        "1,98(+263)",
        "1,0981(+263)",
        "12,34(+5)",
        "1234,567(+12)",
        "+1,830,(+1)",
        "-1,755(+1,400)",
        "+25(+6)A",
        "+()",
        "+25()",
        "A",
    ] {
        assert_eq!(
            decided(Crop::Gain, text, 0.99),
            Value::Unknown(Reason::Format),
            "{text}"
        );
    }
}

#[test]
fn a_gain_beyond_an_int_is_range() {
    assert_eq!(
        decided(Crop::Gain, "+2147483647(+1)", 0.99),
        gain(2_147_483_647, 1)
    );
    for text in ["+2147483648(+1)", "+1(+99999999999)"] {
        assert_eq!(
            decided(Crop::Gain, text, 0.99),
            Value::Unknown(Reason::Range),
            "{text}"
        );
    }
    // A malformed side is format even when the other is out of range.
    assert_eq!(
        decided(Crop::Gain, "+99999999999(+1,2)", 0.99),
        Value::Unknown(Reason::Format)
    );
}

#[test]
fn parse_gain_names_only_the_digits() {
    let (base, bonus, digits) = parse_gain("+ 1,830(+1,976)").unwrap();
    assert_eq!((base, bonus), (1830, 1976));
    assert_eq!(digits, vec![2, 4, 5, 6, 9, 11, 12, 13]);
}

#[test]
fn every_level_is_read_and_others_are_refused() {
    for level in 2..=99u8 {
        assert_eq!(
            decided(Crop::Level, &level.to_string(), 0.99),
            Value::Level(level)
        );
    }
    for text in ["0", "1"] {
        assert_eq!(
            decided(Crop::Level, text, 0.99),
            Value::Unknown(Reason::Range),
            "{text}"
        );
    }
    for text in ["07", "100", "1 0", "—7", "A", "+7"] {
        assert_eq!(
            decided(Crop::Level, text, 0.99),
            Value::Unknown(Reason::Format),
            "{text}"
        );
    }
}

#[test]
fn a_digit_below_the_floor_is_unknown_and_one_at_it_is_read() {
    let config = BondConfig::default();
    let mut seen = observation(Crop::Gain, "+25(+6)", 0.99);
    seen.char_confidences = vec![0.2, 0.99, 0.99, 0.2, 0.2, 0.90, 0.2];
    let read = decide(seen.clone(), Crop::Gain, &config);
    assert_eq!(read.value, gain(25, 6));
    assert!((read.digit_confidence.unwrap() - 0.90).abs() < 1e-6);
    seen.char_confidences[5] = 0.899;
    let read = decide(seen, Crop::Gain, &config);
    assert_eq!(read.value, Value::Unknown(Reason::LowConfidence));
    assert!((read.digit_confidence.unwrap() - 0.899).abs() < 1e-6);
    let mut level = observation(Crop::Level, "7", 0.95);
    level.char_confidences = vec![0.879];
    assert_eq!(
        decide(level, Crop::Level, &config).value,
        Value::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn a_text_below_its_floor_is_unknown_and_one_at_it_is_read() {
    let config = BondConfig::default();
    for crop in Crop::ALL {
        let text = if crop == Crop::Gain { "+25(+6)" } else { "12" };
        let mut seen = observation(crop, text, 0.99);
        seen.confidence = 0.90;
        assert_ne!(
            decide(seen.clone(), crop, &config).value.reason(),
            Some(Reason::LowConfidence)
        );
        seen.confidence = 0.8999;
        assert_eq!(
            decide(seen.clone(), crop, &config).value,
            Value::Unknown(Reason::LowConfidence),
            "{crop:?}"
        );
        seen.confidence = f64::NAN;
        assert_eq!(
            decide(seen, crop, &config).value,
            Value::Unknown(Reason::LowConfidence),
            "{crop:?}"
        );
    }
}

#[test]
fn nan_or_mismatched_digit_confidences_fail_closed() {
    let config = BondConfig::default();
    let mut nan = observation(Crop::Gain, "+25(+6)", 0.99);
    nan.char_confidences[1] = f32::NAN;
    assert_eq!(
        decide(nan, Crop::Gain, &config).value,
        Value::Unknown(Reason::LowConfidence)
    );
    for confidences in [vec![], vec![0.99; 6], vec![0.99; 8]] {
        let mut seen = observation(Crop::Gain, "+25(+6)", 0.99);
        seen.char_confidences = confidences.clone();
        assert_eq!(
            decide(seen, Crop::Gain, &config).value,
            Value::Unknown(Reason::LowConfidence),
            "{confidences:?}"
        );
    }
}

#[test]
fn infinite_confidences_are_unknown() {
    // The recogniser never gives one (`Probabilities::new` refuses non-finite values); `decide` is a
    // pure function and checks for itself.
    let config = BondConfig::default();
    for (crop, text, digit) in [(Crop::Gain, "+25(+6)", 1), (Crop::Level, "12", 0)] {
        let mut text_inf = observation(crop, text, 0.99);
        text_inf.confidence = f64::INFINITY;
        assert_eq!(
            decide(text_inf, crop, &config).value,
            Value::Unknown(Reason::LowConfidence),
            "{crop:?} text"
        );
        let mut digit_inf = observation(crop, text, 0.99);
        digit_inf.char_confidences[digit] = f32::INFINITY;
        assert_eq!(
            decide(digit_inf, crop, &config).value,
            Value::Unknown(Reason::LowConfidence),
            "{crop:?} digit"
        );
    }
}

#[test]
fn truncation_reads_runs_that_overlap_or_are_out_of_order_without_underflow() {
    // `ink_runs` gives ordered runs with a gap between them; `truncated` is public and takes any list.
    assert!(truncated("830(+2,708)", 215, &[(0, 20), (5, 8)]));
    assert!(truncated("830(+2,708)", 215, &[(0, 7), (7, 200)]));
    assert!(!truncated("830(+2,708)", 215, &[(0, 7), (26, 200)]));
}

#[test]
fn a_gain_crop_without_ink_runs_is_not_truncated() {
    // Measured (docs/qa/bond-engine.md): of 18,861 bond crops one has a contrast in 33..39, where the
    // featureless rule no longer refuses and `ink_runs` is still empty; it is a level that was
    // refused anyway, and no gain crop is in that band, so the rule is kept as it is.
    assert!(!truncated("25(6)", 215, &[]));
}

#[test]
fn an_empty_or_featureless_crop_is_blank() {
    let config = BondConfig::default();
    for crop in Crop::ALL {
        for text in ["", "  "] {
            assert_eq!(
                decided(crop, text, 0.99),
                Value::Unknown(Reason::Blank),
                "{crop:?} {text:?}"
            );
        }
        let mut flat = observation(crop, "12", 0.99);
        flat.featureless = true;
        assert_eq!(
            decide(flat, crop, &config).value,
            Value::Unknown(Reason::Blank)
        );
    }
    let (w, h) = Crop::Gain.size();
    let read = read_with(
        &mut recognizer(Scripted::text("+25(+6)", 0.99)),
        Crop::Gain,
        &config,
        &GrayImage::new(w, h, vec![30; w * h]).unwrap(),
    )
    .unwrap();
    assert!(read.observation.featureless);
    assert_eq!(read.value, Value::Unknown(Reason::Blank));
}

#[test]
fn a_crop_of_another_size_is_unknown_and_not_read() {
    let config = BondConfig::default();
    for crop in Crop::ALL {
        let (w, h) = crop.size();
        for size in [(w - 2, h), (w + 2, h), (w, h - 2), (w, h + 2), (w - 40, h)] {
            let mut recognizer = recognizer(Scripted::text("12", 0.99));
            let read =
                read_with(&mut recognizer, crop, &config, &textured(size.0, size.1)).unwrap();
            assert_eq!(
                read.value,
                Value::Unknown(Reason::CropSize),
                "{crop:?} {size:?}"
            );
            assert_eq!(recognizer.backend().runs, 0, "{crop:?} {size:?}");
        }
        let other = if crop == Crop::Gain {
            Crop::Level
        } else {
            Crop::Gain
        };
        let mut seen = observation(crop, "12", 0.99);
        seen.crop_size = other.size();
        assert_eq!(
            decide(seen, crop, &config).value,
            Value::Unknown(Reason::CropSize)
        );
    }
}

#[test]
fn a_crop_one_pixel_off_is_read() {
    let config = BondConfig::default();
    let (w, h) = Crop::Gain.size();
    for size in [
        (w - 1, h),
        (w + 1, h),
        (w, h - 1),
        (w, h + 1),
        (w + 1, h + 1),
    ] {
        let mut recognizer = recognizer(Scripted::text("+25(+6)", 0.99));
        let read = read_with(
            &mut recognizer,
            Crop::Gain,
            &config,
            &textured(size.0, size.1),
        )
        .unwrap();
        assert_eq!(read.value, gain(25, 6), "{size:?}");
        assert_eq!(recognizer.backend().runs, 1, "{size:?}");
    }
}

#[test]
fn the_recogniser_is_restricted_to_the_crop_s_characters() {
    let script = || Scripted::new(vec![('1', 0.99), ('2', 0.99), ('A', 0.95)]);
    let free = BondConfig {
        restricted: false,
        ..BondConfig::default()
    };
    let read = read_with(
        &mut recognizer(script()),
        Crop::Level,
        &free,
        &image(Crop::Level),
    )
    .unwrap();
    assert_eq!(read.observation.text, "12A");
    assert_eq!(read.value, Value::Unknown(Reason::Format));
    let read = read_with(
        &mut recognizer(script()),
        Crop::Level,
        &BondConfig::default(),
        &image(Crop::Level),
    )
    .unwrap();
    assert_eq!(read.observation.text, "12");
    assert_eq!(read.value, Value::Level(12));
    // The gain set keeps its punctuation, the level set drops it.
    let read = read_with(
        &mut recognizer(Scripted::text("+25(+6)", 0.99)),
        Crop::Gain,
        &BondConfig::default(),
        &image(Crop::Gain),
    )
    .unwrap();
    assert_eq!(read.value, gain(25, 6));
    let read = read_with(
        &mut recognizer(Scripted::new(vec![('—', 0.99), ('7', 0.99)])),
        Crop::Level,
        &BondConfig::default(),
        &image(Crop::Level),
    )
    .unwrap();
    assert_eq!(read.observation.text.chars().last(), Some('7'));
    assert_ne!(read.observation.text.chars().next(), Some('—'));
}

#[test]
fn the_defaults_are_pinned() {
    assert_eq!(
        BondConfig::default(),
        BondConfig {
            min_digit_confidence: 0.90,
            min_text_confidence: 0.90,
            size_slack: 1,
            restricted: true,
            among_digits: Some(crate::readers::among_digits::AmongDigitsRule {
                min_among_digits: 0.95,
                min_emitted: 0.5,
            }),
            level_left_cut: Some(17),
        }
    );
    assert_eq!(LEVEL_LEFT_CUT_LAST_COLUMN, 17);
    assert_eq!(GAIN_CHARACTERS, "+(),0123456789 ");
    assert_eq!(LEVEL_CHARACTERS, "0123456789");
    assert_eq!(LEVELS, 2..=99);
    assert_eq!(MIN_CUT_PLUS_GAP, 10);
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
        vec![
            "blank",
            "low_confidence",
            "format",
            "range",
            "crop_size",
            "truncated"
        ]
    );
    let crops: Vec<&str> = Crop::ALL.iter().map(|c| c.name()).collect();
    assert_eq!(crops, vec!["gain", "level"]);
}

fn gain_with_runs(text: &str, runs: Vec<(usize, usize)>) -> Value {
    let mut seen = observation(Crop::Gain, text, 0.99);
    seen.ink_runs = runs;
    decide(seen, Crop::Gain, &BondConfig::default()).value
}

#[test]
fn a_gain_whose_ink_runs_into_a_side_is_truncated() {
    // Ink in the last column: the right side runs on.
    assert_eq!(
        gain_with_runs("+25(+6)", vec![(60, 70), (80, 214)]),
        Value::Unknown(Reason::Truncated)
    );
    assert_eq!(
        gain_with_runs("+25(+6)", vec![(60, 70), (80, 213)]),
        gain(25, 6)
    );
    // No `+` read: the left side must be a cut-off `+`, at the edge and a wide gap before the base.
    assert_eq!(
        gain_with_runs("1,098(+263)", vec![(0, 7), (26, 200)]),
        gain(1098, 263)
    );
    assert_eq!(
        gain_with_runs("1,098(+263)", vec![(1, 7), (18, 200)]),
        gain(1098, 263)
    );
    for runs in [
        vec![(0, 7), (16, 200)],
        vec![(2, 7), (26, 200)],
        vec![(3, 17), (19, 140)],
        vec![(0, 200)],
    ] {
        assert_eq!(
            gain_with_runs("830(+2,708)", runs.clone()),
            Value::Unknown(Reason::Truncated),
            "{runs:?}"
        );
    }
    // A read `+` keeps the left side.
    assert_eq!(
        gain_with_runs("+830(+2,708)", vec![(3, 17), (19, 140)]),
        gain(830, 2708)
    );
}

#[test]
fn ink_runs_follow_the_app_s_ink_bounds() {
    let (w, h) = (40, 20);
    let mut pixels = vec![10u8; w * h];
    for y in 4..16 {
        for x in (0..3).chain(10..14).chain(37..40) {
            pixels[y * w + x] = 200;
        }
    }
    let image = GrayImage::new(w, h, pixels).unwrap();
    assert_eq!(ink_runs(&image), vec![(0, 2), (10, 13), (37, 39)]);
    assert!(ink_runs(&GrayImage::new(w, h, vec![10; w * h]).unwrap()).is_empty());
}

#[test]
fn a_level_crop_without_contrast_has_no_ink_runs() {
    let read = read_with(
        &mut recognizer(Scripted::text("12", 0.99)),
        Crop::Level,
        &BondConfig::default(),
        &image(Crop::Level),
    )
    .unwrap();
    assert!(read.observation.ink_runs.is_empty());
    assert_eq!(read.value, Value::Level(12));
}

/// A level crop, dark, with one bright block from column `start` 12 columns wide.
fn level_with_ink_from(start: usize) -> GrayImage {
    let (w, h) = Crop::Level.size();
    let mut pixels = vec![10u8; w * h];
    for y in 15..40 {
        for x in start..start + 12 {
            pixels[y * w + x] = 200;
        }
    }
    GrayImage::new(w, h, pixels).unwrap()
}

#[test]
fn a_level_whose_ink_starts_near_the_left_edge_is_truncated() {
    let config = BondConfig::default();
    for start in [0, 1, 9, LEVEL_LEFT_CUT_LAST_COLUMN] {
        let read = read_with(
            &mut recognizer(Scripted::text("6", 0.9999)),
            Crop::Level,
            &config,
            &level_with_ink_from(start),
        )
        .unwrap();
        assert_eq!(read.observation.ink_runs.first().map(|r| r.0), Some(start));
        assert_eq!(read.value, Value::Unknown(Reason::Truncated), "{start}");
        assert_eq!(read.accepted_by, None, "{start}");
    }
    for start in [LEVEL_LEFT_CUT_LAST_COLUMN + 1, 24, 40] {
        let read = read_with(
            &mut recognizer(Scripted::text("16", 0.9999)),
            Crop::Level,
            &config,
            &level_with_ink_from(start),
        )
        .unwrap();
        assert_eq!(read.value, Value::Level(16), "{start}");
    }
}

#[test]
fn the_left_cut_rule_also_holds_for_the_among_digits_pass() {
    let mut seen = kr_level_seven();
    seen.ink_runs = vec![(5, 16)];
    assert_eq!(
        decide(seen, Crop::Level, &BondConfig::default()).value,
        Value::Unknown(Reason::Truncated)
    );
}

#[test]
fn the_left_cut_rule_is_the_level_s_only() {
    let config = BondConfig {
        level_left_cut: None,
        ..BondConfig::default()
    };
    let read = read_with(
        &mut recognizer(Scripted::text("6", 0.9999)),
        Crop::Level,
        &config,
        &level_with_ink_from(0),
    )
    .unwrap();
    assert_eq!(read.value, Value::Level(6));
    // A gain's left side is the gain's own truncation rule: a `+` read at the start passes it.
    let mut gain = observation(Crop::Gain, "+25(+6)", 0.99);
    gain.ink_runs = vec![(0, 5), (20, 60), (80, 100)];
    assert_eq!(
        decide(gain, Crop::Gain, &BondConfig::default()).value,
        Value::Gain { base: 25, bonus: 6 }
    );
    assert!(level_cut_on_the_left(&[(17, 20)], 17));
    assert!(!level_cut_on_the_left(&[(18, 20)], 17));
    assert!(!level_cut_on_the_left(&[], 17));
}

#[test]
fn a_gain_crop_with_ink_in_its_last_column_is_read_as_truncated() {
    let (w, h) = Crop::Gain.size();
    let mut pixels = vec![10u8; w * h];
    for y in 8..30 {
        for x in (40..50).chain(60..w) {
            pixels[y * w + x] = 200;
        }
    }
    let read = read_with(
        &mut recognizer(Scripted::text("+25(+6)", 0.99)),
        Crop::Gain,
        &BondConfig::default(),
        &GrayImage::new(w, h, pixels).unwrap(),
    )
    .unwrap();
    assert_eq!(read.observation.ink_runs, vec![(40, 49), (60, w - 1)]);
    assert_eq!(read.value, Value::Unknown(Reason::Truncated));
}

// The among-digits rule (crate::readers::among_digits).

use crate::readers::among_digits::{Acceptance, AmongDigitsRule};

/// An observation with each character's own confidence and digit-class sum.
fn observed(crop: Crop, text: &str, confidence: f64, chars: &[(f32, f32)]) -> Observation {
    assert_eq!(chars.len(), text.chars().count());
    Observation {
        text: text.to_owned(),
        confidence,
        char_confidences: chars.iter().map(|&(p, _)| p).collect(),
        char_digit_sums: chars.iter().map(|&(_, s)| s).collect(),
        crop_size: crop.size(),
        featureless: false,
        ink_runs: Vec::new(),
    }
}

/// The research's JP wide gain `+ 4,748(+4,632)`: every digit at 0.999 or more except the bonus's
/// first, 0.7264, whose missing probability was on the blank.
fn jp_wide_gain(weak: (f32, f32)) -> Observation {
    let digit = |p: f32| (p, p);
    let other = |p: f32| (p, 0.0);
    observed(
        Crop::Gain,
        "+ 4,748(+4,632)",
        0.97796,
        &[
            other(0.9979),
            other(0.9474),
            digit(1.0),
            other(0.9995),
            digit(1.0),
            digit(1.0),
            digit(1.0),
            other(0.9996),
            other(0.9992),
            weak,
            other(0.9995),
            digit(1.0),
            digit(1.0),
            digit(1.0),
            other(0.9999),
        ],
    )
}

#[test]
fn a_gain_refused_for_a_digit_whose_rest_went_to_the_blank_is_read() {
    let read = decide(
        jp_wide_gain((0.7264, 0.7264)),
        Crop::Gain,
        &BondConfig::default(),
    );
    assert_eq!(read.value, gain(4748, 4632));
    assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits));
    assert_eq!(read.digit_confidence, Some(0.7264));
    assert_eq!(read.digit_confidence_among_digits, Some(1.0));
}

#[test]
fn the_floors_alone_refuse_it() {
    let config = BondConfig {
        among_digits: None,
        ..BondConfig::default()
    };
    let read = decide(jp_wide_gain((0.7264, 0.7264)), Crop::Gain, &config);
    assert_eq!(read.value, Value::Unknown(Reason::LowConfidence));
    assert_eq!(read.accepted_by, None);
    assert_eq!(read.digit_confidence, Some(0.7264));
    assert_eq!(read.digit_confidence_among_digits, Some(1.0));
}

#[test]
fn a_value_the_floors_accept_says_so() {
    let read = decide(
        observation(Crop::Gain, "+25(+6)", 0.99),
        Crop::Gain,
        &BondConfig::default(),
    );
    assert_eq!(read.value, gain(25, 6));
    assert_eq!(read.accepted_by, Some(Acceptance::Floor));
    assert_eq!(read.digit_confidence_among_digits, Some(0.99));
}

#[test]
fn the_among_digits_floor_at_and_below_on_a_gain() {
    // 0.59375 of 0.625 is exactly 0.95 (both exact in binary).
    let at = decide(
        jp_wide_gain((0.59375, 0.625)),
        Crop::Gain,
        &BondConfig::default(),
    );
    assert_eq!(at.value, gain(4748, 4632));
    let below = decide(
        jp_wide_gain((0.59375, 0.626)),
        Crop::Gain,
        &BondConfig::default(),
    );
    assert_eq!(below.value, Value::Unknown(Reason::LowConfidence));
    assert_eq!(below.accepted_by, None);
}

#[test]
fn the_emitted_floor_at_and_below_on_a_gain() {
    let at = decide(jp_wide_gain((0.5, 0.5)), Crop::Gain, &BondConfig::default());
    assert_eq!(at.value, gain(4748, 4632));
    let below = decide(
        jp_wide_gain((0.4999, 0.4999)),
        Crop::Gain,
        &BondConfig::default(),
    );
    assert_eq!(below.value, Value::Unknown(Reason::LowConfidence));
}

#[test]
fn a_gain_keeps_its_text_confidence_floor() {
    let mut seen = jp_wide_gain((0.7264, 0.7264));
    seen.confidence = 0.8999;
    let read = decide(seen, Crop::Gain, &BondConfig::default());
    assert_eq!(read.value, Value::Unknown(Reason::LowConfidence));
}

#[test]
fn other_refusals_are_not_recovered() {
    let config = BondConfig::default();
    let weak = (0.7, 0.7);
    let strong = (1.0, 1.0);
    let paren = (1.0, 0.0);
    // Format: the bonus's closing parenthesis is missing.
    let format = observed(Crop::Gain, "25(6", 0.95, &[weak, strong, paren, strong]);
    assert_eq!(
        decide(format, Crop::Gain, &config).value,
        Value::Unknown(Reason::Format)
    );
    // Range: a lone 1 on a level, and a 0.
    for text in ["1", "0"] {
        let range = observed(Crop::Level, text, 0.95, &[weak]);
        assert_eq!(
            decide(range, Crop::Level, &config).value,
            Value::Unknown(Reason::Range),
            "{text}"
        );
    }
    // Truncated: ink in the last column.
    let mut cut = jp_wide_gain((0.7264, 0.7264));
    cut.ink_runs = vec![(20, 30), (40, Crop::Gain.size().0 - 1)];
    assert_eq!(
        decide(cut, Crop::Gain, &config).value,
        Value::Unknown(Reason::Truncated)
    );
    // Blank and size come first on both passes.
    let mut flat = jp_wide_gain((0.7264, 0.7264));
    flat.featureless = true;
    assert_eq!(
        decide(flat, Crop::Gain, &config).value,
        Value::Unknown(Reason::Blank)
    );
    let mut small = jp_wide_gain((0.7264, 0.7264));
    small.crop_size = (100, 38);
    assert_eq!(
        decide(small, Crop::Gain, &config).value,
        Value::Unknown(Reason::CropSize)
    );
}

/// The research's KR level-up popup `7`: 0.8793, with every digit class summing to 0.8826, so the
/// whole text's confidence is below the text floor too.
fn kr_level_seven() -> Observation {
    observed(Crop::Level, "7", 0.8793, &[(0.8793, 0.8826)])
}

#[test]
fn a_one_digit_level_takes_its_digit_s_share_as_its_text_confidence() {
    let read = decide(kr_level_seven(), Crop::Level, &BondConfig::default());
    assert_eq!(read.value, Value::Level(7));
    assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits));
    let share = read.digit_confidence_among_digits.unwrap();
    assert!((share - 0.8793 / 0.8826).abs() < 1e-6, "{share}");
}

#[test]
fn a_one_digit_level_s_share_must_reach_the_text_floor() {
    // The rule's own floor lowered, so only the recomputed text confidence can refuse it: 0.875 of
    // 1.0 is below the text floor of 0.90, 0.9375 of 1.0 is not.
    let config = BondConfig {
        among_digits: Some(AmongDigitsRule {
            min_among_digits: 0.5,
            min_emitted: 0.5,
        }),
        ..BondConfig::default()
    };
    let below = observed(Crop::Level, "7", 0.89, &[(0.875, 1.0)]);
    assert_eq!(
        decide(below, Crop::Level, &config).value,
        Value::Unknown(Reason::LowConfidence)
    );
    let at = observed(Crop::Level, "7", 0.89, &[(0.9375, 1.0)]);
    assert_eq!(decide(at, Crop::Level, &config).value, Value::Level(7));
}

#[test]
fn a_two_digit_level_keeps_its_text_confidence() {
    let seen = observed(Crop::Level, "12", 0.85, &[(0.85, 0.85), (0.85, 0.85)]);
    let read = decide(seen, Crop::Level, &BondConfig::default());
    assert_eq!(read.value, Value::Unknown(Reason::LowConfidence));
    // The same digits with the text above its floor.
    let seen = observed(Crop::Level, "12", 0.92, &[(0.85, 0.85), (0.85, 0.85)]);
    let read = decide(seen, Crop::Level, &BondConfig::default());
    assert_eq!(read.value, Value::Level(12));
    assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits));
}

#[test]
fn a_one_digit_level_without_a_usable_sum_stays_refused() {
    for sums in [vec![0.0], vec![f32::NAN], vec![], vec![0.8826, 0.8826]] {
        let mut seen = kr_level_seven();
        seen.char_digit_sums = sums.clone();
        assert_eq!(
            decide(seen, Crop::Level, &BondConfig::default()).value,
            Value::Unknown(Reason::LowConfidence),
            "{sums:?}"
        );
    }
}

#[test]
fn the_recogniser_s_digit_sums_reach_the_rule() {
    // Rest on the blank: the share is 1 and the 0.8 digit is read.
    let read = read_with(
        &mut recognizer(Scripted::on_blank(vec![('7', 0.8)])),
        Crop::Level,
        &BondConfig::default(),
        &image(Crop::Level),
    )
    .unwrap();
    assert_eq!(read.value, Value::Level(7));
    assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits));
    assert_eq!(read.observation.char_digit_sums.len(), 1);
    // Rest spread over every class, nine other digits among them: 0.8 of about 0.906 is refused.
    let read = read_with(
        &mut recognizer(Scripted::text("7", 0.8)),
        Crop::Level,
        &BondConfig::default(),
        &image(Crop::Level),
    )
    .unwrap();
    assert_eq!(read.value, Value::Unknown(Reason::LowConfidence));
}
