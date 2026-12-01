use std::path::Path;

use super::*;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::InputTensor;
use crate::readers::among_digits::Acceptance;

/// Classes: 0 blank, 1 "x", 2 "×", 3 "X", 4..=13 "0".."9", 14 "く", 15 "A".
const MODEL_CHARACTERS: &str = "x\n×\nX\n0\n1\n2\n3\n4\n5\n6\n7\n8\n9\nく\nA";

fn class_of(c: char) -> usize {
    match c {
        'x' => 1,
        '×' => 2,
        'X' => 3,
        '0'..='9' => 4 + (c as usize - '0' as usize),
        'く' => 14,
        _ => 15,
    }
}

/// A backend that outputs what the test scripted, one (character, probability) per emitted
/// character with a blank step between two. It counts its runs and keeps the height of the last
/// input, so a test sees which rows the recogniser was given.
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

const W: usize = CROP_SIZE.0;
const H: usize = CROP_SIZE.1;

fn panel(width: usize, height: usize) -> GrayImage {
    let pixels = (0..width * height)
        .map(|i| 100 + ((i % width) * 7 + (i / width) * 13) as u8 % 50)
        .collect();
    GrayImage::new(width, height, pixels).unwrap()
}

/// Every character at `confidence`, every digit class summing to the same value.
fn observation(text: &str, confidence: f32) -> Observation {
    Observation {
        text: text.to_owned(),
        confidence: f64::from(confidence),
        char_confidences: text.chars().map(|_| confidence).collect(),
        char_digit_sums: text.chars().map(|_| 1.0).collect(),
        crop_size: (W, H),
        featureless: false,
        // Well inside the crop, as every real count crop is (the last ink column is at most 89).
        ink_end: Some(60),
    }
}

fn decided(text: &str, confidence: f32) -> Count {
    decide(observation(text, confidence), &GiftCountConfig::default()).count
}

fn floors_only() -> GiftCountConfig {
    GiftCountConfig {
        among_digits: None,
        ..GiftCountConfig::default()
    }
}

fn recognizer(script: Scripted) -> Recognizer<Scripted> {
    Recognizer::new(script).unwrap()
}

#[test]
fn counts_of_one_to_three_digits_are_read_after_either_sign() {
    for sign in ["×", "x"] {
        for count in [1u16, 9, 10, 16, 28, 99, 100, 200, 999] {
            assert_eq!(
                decided(&format!("{sign}{count}"), 0.99),
                Count::Value(count),
                "{sign}{count}"
            );
        }
    }
}

#[test]
fn one_space_after_the_sign_is_allowed() {
    assert_eq!(decided("x 16", 0.99), Count::Value(16));
    assert_eq!(decided("× 6", 0.99), Count::Value(6));
}

#[test]
fn what_stands_before_the_sign_makes_the_text_unknown() {
    // The crop starts inside the item's name: a stray glyph before the sign means the crop is not
    // where the count is, so the card goes to the Tesseract read.
    for text in ["3×10", "く×200", "1x28", "x×16", " ×16", "A×1"] {
        assert_eq!(
            decided(text, 0.99),
            Count::Unknown(Reason::Format),
            "{text:?}"
        );
    }
}

#[test]
fn a_text_without_a_sign_or_digits_after_it_is_unknown_with_the_reason_format() {
    // A digit run without its sign can have lost its first digit or gained a stray one.
    for text in [
        "10", "100", "x", "×", "x ", "×A", "x1A", "x1 6", "x  16", "x16 ", "x16x", "A", "く",
        "x१६", "X28", "X2", "X 5",
    ] {
        assert_eq!(
            decided(text, 0.99),
            Count::Unknown(Reason::Format),
            "{text:?}"
        );
    }
}

#[test]
fn the_digits_are_those_after_the_leading_sign() {
    assert_eq!(parse("×10"), Some((vec![1, 2], 10)));
    assert_eq!(parse("x 16"), Some((vec![2, 3], 16)));
    assert_eq!(parse("3×10"), None);
    assert_eq!(parse("x×7"), None);
    assert_eq!(parse("x1×"), None);
    assert_eq!(parse(""), None);
    assert_eq!(parse("1234567890123"), None);
    assert_eq!(parse("x1234567890123"), Some(((1..14).collect(), u32::MAX)));
}

#[test]
fn a_count_of_zero_a_leading_zero_or_four_digits_is_unknown_with_the_reason_range() {
    for text in [
        "x0", "x00", "x01", "x05", "x010", "x1000", "x9999", "x12345",
    ] {
        assert_eq!(
            decided(text, 0.99),
            Count::Unknown(Reason::Range),
            "{text:?}"
        );
    }
}

#[test]
fn a_digit_below_the_digit_floor_is_unknown_and_one_at_it_is_read() {
    let config = floors_only();
    let mut below = observation("x16", 0.99);
    below.char_confidences[2] = DEFAULT_MIN_DIGIT_CONFIDENCE - 0.001;
    assert_eq!(
        decide(below, &config).count,
        Count::Unknown(Reason::LowConfidence)
    );
    let mut at = observation("x16", 0.99);
    at.char_confidences[2] = DEFAULT_MIN_DIGIT_CONFIDENCE;
    assert_eq!(decide(at, &config).count, Count::Value(16));
}

#[test]
fn every_digit_must_reach_the_floor_not_only_the_last() {
    let mut weak_first = observation("x200", 0.99);
    weak_first.char_confidences[1] = 0.80;
    assert_eq!(
        decide(weak_first, &floors_only()).count,
        Count::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn the_sign_does_not_count_against_the_floors() {
    let mut weak_sign = observation("×10", 0.99);
    weak_sign.char_confidences[0] = 0.40;
    assert_eq!(decide(weak_sign, &floors_only()).count, Count::Value(10));
}

#[test]
fn a_missing_nan_or_infinite_digit_confidence_is_unknown() {
    for bad in [f32::NAN, f32::INFINITY, f32::NEG_INFINITY] {
        let mut seen = observation("x16", 0.99);
        seen.char_confidences[2] = bad;
        assert_eq!(
            decide(seen, &GiftCountConfig::default()).count,
            Count::Unknown(Reason::LowConfidence),
            "{bad}"
        );
    }
    for lengths in [0usize, 2, 4] {
        let mut seen = observation("x16", 0.99);
        seen.char_confidences.resize(lengths, 0.99);
        seen.char_digit_sums.resize(lengths, 1.0);
        assert_eq!(
            decide(seen, &GiftCountConfig::default()).count,
            Count::Unknown(Reason::LowConfidence),
            "{lengths}"
        );
    }
}

#[test]
fn an_empty_text_is_blank() {
    assert_eq!(decided("", 0.0), Count::Unknown(Reason::Blank));
}

#[test]
fn a_crop_without_texture_is_blank_whatever_the_text() {
    let mut flat = observation("x16", 0.99);
    flat.featureless = true;
    assert_eq!(
        decide(flat, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::Blank)
    );
    let flat_crop = GrayImage::new(W, H, vec![120; W * H]).unwrap();
    let read = read_with(
        &mut recognizer(Scripted::text("×16", 0.99)),
        &GiftCountConfig::default(),
        &flat_crop,
    )
    .unwrap();
    assert!(read.observation.featureless);
    assert_eq!(read.count, Count::Unknown(Reason::Blank));
}

#[test]
fn a_crop_of_another_size_is_unknown_and_not_read() {
    for size in [
        (W - 2, H),
        (W + 2, H),
        (W, H - 2),
        (W, H + 2),
        (300, 100),
        (60, 30),
    ] {
        let mut recognizer = recognizer(Scripted::text("×16", 0.99));
        let read = read_with(
            &mut recognizer,
            &GiftCountConfig::default(),
            &panel(size.0, size.1),
        )
        .unwrap();
        assert_eq!(read.count, Count::Unknown(Reason::CropSize), "{size:?}");
        assert_eq!(recognizer.backend().runs, 0, "{size:?}");
        assert_eq!(read.observation.text, "", "{size:?}");
        let mut seen = observation("x16", 0.99);
        seen.crop_size = size;
        assert_eq!(
            decide(seen, &GiftCountConfig::default()).count,
            Count::Unknown(Reason::CropSize),
            "{size:?}"
        );
    }
}

#[test]
fn a_side_one_pixel_off_is_still_read() {
    for size in [
        (W - 1, H),
        (W + 1, H),
        (W, H - 1),
        (W, H + 1),
        (W + 1, H - 1),
    ] {
        let mut recognizer = recognizer(Scripted::text("×16", 0.99));
        let read = read_with(
            &mut recognizer,
            &GiftCountConfig::default(),
            &panel(size.0, size.1),
        )
        .unwrap();
        assert_eq!(read.count, Count::Value(16), "{size:?}");
        assert_eq!(recognizer.backend().runs, 1, "{size:?}");
    }
}

#[test]
fn the_reader_reads_through_any_backend_and_the_set_holds_back_other_characters() {
    let read = read_with(
        &mut recognizer(Scripted::text("×28", 0.97)),
        &GiftCountConfig::default(),
        &panel(W, H),
    )
    .unwrap();
    assert_eq!(read.count, Count::Value(28));
    assert_eq!(read.observation.text, "×28");
    assert_eq!(read.observation.crop_size, (W, H));
    assert_eq!(read.observation.char_confidences.len(), 3);
    assert_eq!(read.accepted_by, Some(Acceptance::Floor));
    // A letter the model would rank first is not in the allowed set, so it cannot be emitted.
    let read = read_with(
        &mut recognizer(Scripted::text("A×28", 0.97)),
        &GiftCountConfig::default(),
        &panel(W, H),
    )
    .unwrap();
    assert!(
        !read.observation.text.contains('A'),
        "{:?}",
        read.observation.text
    );
}

#[test]
fn the_recogniser_is_given_the_trimmed_rows_only() {
    struct Height(Scripted, Vec<usize>);
    impl Backend for Height {
        fn load_file(_: &Path) -> Result<Self, Error> {
            Ok(Self(Scripted::new(Vec::new()), Vec::new()))
        }
        fn load_bytes(_: &[u8]) -> Result<Self, Error> {
            Ok(Self(Scripted::new(Vec::new()), Vec::new()))
        }
        fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
            self.1.push(input.width());
            self.0.run(input)
        }
        fn characters(&self) -> &CharacterList {
            self.0.characters()
        }
    }
    // The whole crop is 150x50, the trimmed one 150x28: at the model height 48 they are 144 and
    // 257 wide, so the width the backend sees tells which rows the recogniser was given (planned at 8, so
    // nothing pads it).
    let read_width = |trim: RowTrim| {
        let mut recognizer = Recognizer::new(Height(Scripted::text("×16", 0.99), Vec::new()))
            .unwrap()
            .with_min_width(8)
            .unwrap();
        let config = GiftCountConfig {
            row_trim: trim,
            ..GiftCountConfig::default()
        };
        read_with(&mut recognizer, &config, &panel(W, H)).unwrap();
        recognizer.backend().1[0]
    };
    assert_ne!(read_width(RowTrim::NONE), read_width(ROW_TRIM));
    assert_eq!(GiftCountConfig::default().row_trim, ROW_TRIM);
    assert_eq!(ROW_TRIM, RowTrim { top: 8, bottom: 14 });
}

#[test]
fn the_defaults_are_pinned() {
    assert_eq!(
        GiftCountConfig::default(),
        GiftCountConfig {
            min_digit_confidence: 0.90,
            min_sign_confidence: 0.30,
            min_text_confidence: 0.50,
            size_slack: 1,
            row_trim: RowTrim { top: 8, bottom: 14 },
            among_digits: Some(AmongDigitsRule {
                min_among_digits: 0.95,
                min_emitted: 0.5,
            }),
        }
    );
    assert_eq!(CROP_SIZE, (150, 50));
    assert_eq!((COUNTS.start(), COUNTS.end()), (&1, &999));
    assert_eq!(MAX_DIGITS, 3);
    assert_eq!(MIN_RIGHT_MARGIN, 24);
    assert_eq!(CHARACTERS, "x×0123456789 ");
}

#[test]
fn crop_size_matches_the_shared_table() {
    let mut sizes = Vec::new();
    let mut slack = None;
    for line in include_str!("crop-size.txt")
        .lines()
        .filter(|l| !l.starts_with('#') && !l.trim().is_empty())
    {
        let fields: Vec<&str> = line.split(' ').collect();
        match fields.as_slice() {
            ["slack", value] => slack = Some(value.parse::<usize>().unwrap()),
            [server, width, height] => sizes.push((
                (*server).to_owned(),
                (
                    width.parse::<usize>().unwrap(),
                    height.parse::<usize>().unwrap(),
                ),
            )),
            _ => panic!("{line}"),
        }
    }
    assert_eq!(
        sizes,
        vec![("kr".to_owned(), CROP_SIZE), ("jp".to_owned(), CROP_SIZE)]
    );
    assert_eq!(slack, Some(SIZE_SLACK));
    assert_eq!(GiftCountConfig::default().size_slack, SIZE_SLACK);
}

#[test]
fn reason_names_are_distinct_and_listed() {
    let names: Vec<&str> = Reason::ALL.iter().map(|r| r.name()).collect();
    assert_eq!(
        names,
        vec![
            "blank",
            "low_confidence",
            "format",
            "range",
            "crop_size",
            "truncated"
        ]
    );
}

// The among-digits rule (crate::readers::among_digits).

/// `x` and the digits of `text`, every confidence 0.99 except the digit at `index`, which has
/// `digit` as its own probability and digit-class sum.
fn weak_digit(text: &str, index: usize, digit: (f32, f32)) -> Observation {
    let mut seen = observation(text, 0.99);
    seen.char_confidences[index] = digit.0;
    seen.char_digit_sums[index] = digit.1;
    seen
}

#[test]
fn a_count_refused_for_a_digit_whose_rest_went_to_the_blank_is_read() {
    // 0.7264 of 0.7264: the whole missing mass is on the blank, none on another digit.
    let seen = weak_digit("×16", 2, (0.7264, 0.7264));
    assert_eq!(
        decide(seen.clone(), &floors_only()).count,
        Count::Unknown(Reason::LowConfidence)
    );
    let read = decide(seen, &GiftCountConfig::default());
    assert_eq!(read.count, Count::Value(16));
    assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits));
    assert!((read.digit_confidence.unwrap() - 0.7264).abs() < 1e-4);
    assert!((read.digit_confidence_among_digits.unwrap() - 0.99).abs() < 1e-4);
}

#[test]
fn a_digit_that_competes_with_another_digit_is_not_recovered() {
    // 0.6 for the digit and 0.39 for another digit: the share is 0.6 of 0.99.
    let seen = weak_digit("×16", 2, (0.6, 0.99));
    let read = decide(seen, &GiftCountConfig::default());
    assert_eq!(read.count, Count::Unknown(Reason::LowConfidence));
    assert_eq!(read.accepted_by, None);
}

#[test]
fn a_digit_the_model_mostly_did_not_see_is_not_recovered() {
    let seen = weak_digit("×16", 2, (0.40, 0.40));
    assert_eq!(
        decide(seen, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn every_digit_of_a_recovered_count_must_pass_the_rule() {
    let mut seen = weak_digit("×200", 2, (0.7, 0.7));
    seen.char_confidences[1] = 0.6;
    seen.char_digit_sums[1] = 0.99;
    assert_eq!(
        decide(seen, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn the_rule_does_not_lift_any_other_refusal() {
    let weak = (0.7264, 0.7264);
    for (text, reason) in [
        ("16", Reason::Format),
        ("×0", Reason::Range),
        ("×1000", Reason::Range),
    ] {
        let mut seen = weak_digit(text, text.chars().count() - 1, weak);
        seen.confidence = 0.99;
        assert_eq!(
            decide(seen, &GiftCountConfig::default()).count,
            Count::Unknown(reason),
            "{text}"
        );
    }
    let mut flat = weak_digit("×16", 2, weak);
    flat.featureless = true;
    assert_eq!(
        decide(flat, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::Blank)
    );
    let mut sized = weak_digit("×16", 2, weak);
    sized.crop_size = (60, 30);
    assert_eq!(
        decide(sized, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::CropSize)
    );
}

#[test]
fn a_recovery_with_lists_that_do_not_fit_the_text_fails_closed() {
    let mut seen = weak_digit("×16", 2, (0.7264, 0.7264));
    seen.char_digit_sums.pop();
    assert_eq!(
        decide(seen, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn the_reader_recovers_a_weak_digit_that_went_to_the_blank_through_a_backend() {
    let mut script = Scripted::new(vec![('×', 0.99), ('1', 0.99), ('6', 0.72)]);
    script.rest_on_blank = true;
    let read = read_with(
        &mut recognizer(script),
        &GiftCountConfig::default(),
        &panel(W, H),
    )
    .unwrap();
    assert_eq!(read.observation.text, "×16");
    assert_eq!(read.count, Count::Value(16));
    assert_eq!(read.accepted_by, Some(Acceptance::AmongDigits));
}

// The right side of the crop (the ink guard).

#[test]
fn ink_up_to_the_margin_is_read_and_ink_inside_it_is_truncated() {
    let last_readable = W - 1 - MIN_RIGHT_MARGIN;
    let mut at = observation("×10", 0.99);
    at.ink_end = Some(last_readable);
    assert_eq!(
        decide(at, &GiftCountConfig::default()).count,
        Count::Value(10)
    );
    for end in [last_readable + 1, W - 2, W - 1] {
        let mut seen = observation("×1", 0.99);
        seen.ink_end = Some(end);
        assert_eq!(
            decide(seen, &GiftCountConfig::default()).count,
            Count::Unknown(Reason::Truncated),
            "{end}"
        );
    }
}

#[test]
fn a_crop_without_ink_is_not_truncated() {
    let mut seen = observation("×10", 0.99);
    seen.ink_end = None;
    assert_eq!(
        decide(seen, &GiftCountConfig::default()).count,
        Count::Value(10)
    );
}

#[test]
fn truncation_comes_after_the_range_rule_and_before_the_digit_floor() {
    let mut zero = observation("×0", 0.99);
    zero.ink_end = Some(W - 1);
    assert_eq!(
        decide(zero, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::Range)
    );
    // A weak digit on a cut crop is the cut's reason, and the among-digits rule does not lift it.
    let mut weak = weak_digit("×1", 1, (0.7264, 0.7264));
    weak.ink_end = Some(W - 1);
    assert_eq!(
        decide(weak.clone(), &GiftCountConfig::default()).count,
        Count::Unknown(Reason::Truncated)
    );
    assert_eq!(
        decide(weak, &floors_only()).count,
        Count::Unknown(Reason::Truncated)
    );
}

/// White text with a dark outline on a light card: columns 20..=`end` hold two dark pixels or more.
fn ink_crop(end: usize) -> GrayImage {
    let pixels = (0..W * H)
        .map(|i| {
            let (x, y) = (i % W, i / W);
            if (20..=end).contains(&x) && (12..30).contains(&y) && x % 3 == 0 {
                60
            } else {
                200
            }
        })
        .collect();
    GrayImage::new(W, H, pixels).unwrap()
}

#[test]
fn the_last_dark_column_of_the_read_rows_is_found() {
    assert_eq!(ink_end(&ink_crop(80)), Some(78));
    assert_eq!(ink_end(&ink_crop(149)), Some(147));
    // No glyph: a flat card, and a crop whose darkest pixels are barely darker than its median.
    assert_eq!(
        ink_end(&GrayImage::new(W, H, vec![200; W * H]).unwrap()),
        None
    );
    let faint =
        GrayImage::new(W, H, (0..W * H).map(|i| 200 - (i % 2) as u8 * 30).collect()).unwrap();
    assert_eq!(ink_end(&faint), None);
}

#[test]
fn the_reader_refuses_a_count_whose_ink_reaches_the_right_side() {
    let cut = ink_crop(149);
    let read = read_with(
        &mut recognizer(Scripted::text("×1", 0.99)),
        &GiftCountConfig::default(),
        &cut,
    )
    .unwrap();
    assert_eq!(
        read.observation.ink_end,
        ink_end(&GiftCountConfig::default().row_trim.apply(&cut).unwrap())
    );
    assert_eq!(read.count, Count::Unknown(Reason::Truncated));
    let whole = ink_crop(80);
    let read = read_with(
        &mut recognizer(Scripted::text("×1", 0.99)),
        &GiftCountConfig::default(),
        &whole,
    )
    .unwrap();
    assert_eq!(read.count, Count::Value(1));
}

// The sign and the whole text.

#[test]
fn a_sign_below_its_floor_is_unknown_and_one_at_it_is_read() {
    let mut below = observation("×16", 0.99);
    below.char_confidences[0] = DEFAULT_MIN_SIGN_CONFIDENCE - 0.001;
    assert_eq!(
        decide(below, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
    let mut at = observation("×16", 0.99);
    at.char_confidences[0] = DEFAULT_MIN_SIGN_CONFIDENCE;
    assert_eq!(
        decide(at, &GiftCountConfig::default()).count,
        Count::Value(16)
    );
}

#[test]
fn a_missing_nan_or_infinite_sign_confidence_is_unknown() {
    for bad in [f32::NAN, f32::INFINITY, f32::NEG_INFINITY] {
        let mut seen = observation("×16", 0.99);
        seen.char_confidences[0] = bad;
        assert_eq!(
            decide(seen, &GiftCountConfig::default()).count,
            Count::Unknown(Reason::LowConfidence),
            "{bad}"
        );
    }
}

#[test]
fn a_text_below_its_floor_is_unknown_and_one_at_it_is_read() {
    let mut below = observation("×16", 0.99);
    below.confidence = DEFAULT_MIN_TEXT_CONFIDENCE - 0.001;
    assert_eq!(
        decide(below, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
    let mut at = observation("×16", 0.99);
    at.confidence = DEFAULT_MIN_TEXT_CONFIDENCE;
    assert_eq!(
        decide(at, &GiftCountConfig::default()).count,
        Count::Value(16)
    );
    let mut nan = observation("×16", 0.99);
    nan.confidence = f64::NAN;
    assert_eq!(
        decide(nan, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn the_among_digits_rule_does_not_lift_a_weak_sign_or_text() {
    let mut weak_sign = weak_digit("×16", 2, (0.7264, 0.7264));
    weak_sign.char_confidences[0] = 0.10;
    assert_eq!(
        decide(weak_sign, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
    let mut weak_text = weak_digit("×16", 2, (0.7264, 0.7264));
    weak_text.confidence = 0.40;
    assert_eq!(
        decide(weak_text, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::LowConfidence)
    );
}

#[test]
fn the_reported_digit_confidence_is_none_for_any_non_finite_digit() {
    let read = decide(observation("×16", 0.99), &GiftCountConfig::default());
    assert_eq!(read.digit_confidence, Some(0.99));
    let mut nan_first = observation("×16", 0.99);
    nan_first.char_confidences[1] = f32::NAN;
    assert_eq!(
        decide(nan_first, &GiftCountConfig::default()).digit_confidence,
        None
    );
    let mut nan_last = observation("×16", 0.99);
    nan_last.char_confidences[2] = f32::NAN;
    assert_eq!(
        decide(nan_last, &GiftCountConfig::default()).digit_confidence,
        None
    );
    let mut infinite = observation("×16", 0.99);
    infinite.char_confidences[2] = f32::INFINITY;
    assert_eq!(
        decide(infinite, &GiftCountConfig::default()).digit_confidence,
        None
    );
}

#[test]
fn an_ink_column_at_the_end_of_the_address_space_does_not_overflow() {
    let mut seen = observation("×16", 0.99);
    seen.ink_end = Some(usize::MAX);
    assert_eq!(
        decide(seen, &GiftCountConfig::default()).count,
        Count::Unknown(Reason::Truncated)
    );
}
