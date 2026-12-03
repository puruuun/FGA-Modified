//! The answer of `RustSensing.readScore` as one Java `int[]`, so the Kotlin side reads a score on
//! the hot path without a JSON parser and without a second call for the text.
//!
//! | Index | Meaning |
//! |---|---|
//! | 0 | [`MAGIC`] |
//! | 1 | [`STATUS_READ`] or [`STATUS_ERROR`] |
//! | 2 | class score 0..=62, or [`NO_VALUE`] |
//! | 3 | Grand score 0..=16, or [`NO_VALUE`] |
//! | 4 | display form ([`display_code`]) |
//! | 5 | class reason ([`reason_code`]), [`NO_REASON`] with a value |
//! | 6 | Grand reason, as index 5 |
//! | 7 | text confidence as `f32` bits, NaN when there is none |
//! | 8 | weakest character confidence as `f32` bits, NaN when there is none |
//! | 9 | microseconds inside Rust, saturated at `i32::MAX` |
//! | 10 | flags: [`FLAG_SIGN_CORRECTED`], 0 otherwise |
//! | 11 | n, the number of code points that follow |
//! | 12.. | the recognised text, or the error message, as Unicode code points |
//!
//! A value and its reason travel separately, so an unknown field (`NO_VALUE` with a reason) can
//! never read as 0, and a value always comes with [`NO_REASON`]. The Kotlin parser
//! (`ScoreWire.kt`) refuses every other combination. The codes are part of the contract: the
//! tests on both sides pin the same numbers.
//!
//! Index 10 came with the sign correction (QA 0025, section 4.19), and with it the magic changed
//! from `FSC1` to `FSC2`, so a library and a parser of different layouts cannot meet without the
//! parser refusing the reply (an engine error, which sends the row to the existing reader).

use fga_sensing::readers::support_score::{Display, Reason, Score, SupportScore};

pub const MAGIC: i32 = 0x4653_4332;
pub const HEADER_LEN: usize = 12;
/// Where the flags word sits in a reply.
pub const FLAGS_INDEX: usize = 10;
pub const STATUS_READ: i32 = 0;
pub const STATUS_ERROR: i32 = 1;
pub const NO_VALUE: i32 = -1;
pub const NO_REASON: i32 = 0;
/// The reader decided on the text with a misread sign read as `+`; the text in the reply is the one
/// the recogniser read. For the diagnostics records only: the values mean the same either way.
pub const FLAG_SIGN_CORRECTED: i32 = 1;
/// A score text holds at most `+NN/+MM`; a longer one is a misread whose tail the log does not
/// need, and the bound keeps the Java array small whatever the model emits.
pub const MAX_TEXT_CHARS: usize = 64;
/// Error messages name a path or a size; longer ones are cut.
pub const MAX_ERROR_CHARS: usize = 256;

pub fn reason_code(reason: Reason) -> i32 {
    match reason {
        Reason::Blank => 1,
        Reason::LowConfidence => 2,
        Reason::Format => 3,
        Reason::Range => 4,
        Reason::Clipped => 5,
        Reason::NotShown => 6,
        Reason::CropSize => 7,
    }
}

pub fn display_code(display: Display) -> i32 {
    match display {
        Display::Ordinary => 0,
        Display::Compound => 1,
        Display::Unknown => 2,
    }
}

fn field(score: Score) -> (i32, i32) {
    match score {
        Score::Value(value) => (i32::from(value), NO_REASON),
        Score::Unknown(reason) => (NO_VALUE, reason_code(reason)),
    }
}

pub(crate) fn float_bits(value: Option<f64>) -> i32 {
    let value = value
        .filter(|v| v.is_finite())
        .map_or(f32::NAN, |v| v as f32);
    // Reinterpreted, not converted: Kotlin rebuilds the float with Float.fromBits.
    value.to_bits() as i32
}

pub(crate) fn push_text(out: &mut Vec<i32>, text: &str, max: usize) {
    let chars: Vec<i32> = text
        .chars()
        .take(max)
        .map(|c| u32::from(c) as i32)
        .collect();
    // `max` is far below i32::MAX, so the length always fits.
    out.push(i32::try_from(chars.len()).unwrap_or(i32::MAX));
    out.extend(chars);
}

pub fn encode_score(score: &SupportScore, micros: u128) -> Vec<i32> {
    let (class, class_reason) = field(score.class);
    let (grand, grand_reason) = field(score.grand);
    let observation = &score.observation;
    let mut out = Vec::with_capacity(HEADER_LEN + MAX_TEXT_CHARS);
    out.extend([
        MAGIC,
        STATUS_READ,
        class,
        grand,
        display_code(score.display),
        class_reason,
        grand_reason,
        float_bits(Some(observation.confidence)),
        float_bits(observation.min_char_confidence.map(f64::from)),
        i32::try_from(micros).unwrap_or(i32::MAX),
        if score.sign_corrected {
            FLAG_SIGN_CORRECTED
        } else {
            0
        },
    ]);
    push_text(&mut out, &observation.text, MAX_TEXT_CHARS);
    out
}

/// Both fields unknown for `reason` without a model run: a crop of the wrong size never reaches
/// the recogniser, as the reader's own size rule would have decided anyway.
pub fn encode_unknown(reason: Reason) -> Vec<i32> {
    let code = reason_code(reason);
    let mut out = vec![
        MAGIC,
        STATUS_READ,
        NO_VALUE,
        NO_VALUE,
        display_code(Display::Unknown),
        code,
        code,
        float_bits(None),
        float_bits(None),
        0,
        0,
    ];
    push_text(&mut out, "", MAX_TEXT_CHARS);
    out
}

pub fn encode_error(message: &str) -> Vec<i32> {
    let mut out = vec![
        MAGIC,
        STATUS_ERROR,
        NO_VALUE,
        NO_VALUE,
        display_code(Display::Unknown),
        NO_REASON,
        NO_REASON,
        float_bits(None),
        float_bits(None),
        0,
        0,
    ];
    push_text(&mut out, message, MAX_ERROR_CHARS);
    out
}

/// What a reply becomes when a Java exception was pending after it was built: an error that says
/// so, never the read itself, because the JNI calls that produced it may have failed half-way.
pub fn after_pending_exception(wire: &[i32]) -> Vec<i32> {
    encode_error(&format!(
        "a Java exception was pending and has been cleared (reply status {})",
        wire.get(1).copied().unwrap_or(NO_VALUE)
    ))
}

#[cfg(test)]
mod tests {
    use super::*;
    use fga_sensing::readers::support_score::{ClipReport, Observation};

    fn score(class: Score, grand: Score, display: Display, text: &str) -> SupportScore {
        SupportScore {
            class,
            grand,
            display,
            sign_corrected: false,
            observation: Observation {
                text: text.to_owned(),
                confidence: 0.75,
                min_char_confidence: Some(0.5),
                char_confidences: text.chars().map(|_| 0.5).collect(),
                clip: ClipReport::default(),
                crop_size: (60, 30),
                featureless: false,
            },
        }
    }

    /// The same vector is decoded in app/src/test/.../ScoreWireTest.kt (`GOLDEN_COMPOUND`).
    #[test]
    fn golden_compound_reply() {
        let wire = encode_score(
            &score(
                Score::Value(62),
                Score::Value(16),
                Display::Compound,
                "+62/+16",
            ),
            1234,
        );
        assert_eq!(
            wire,
            vec![
                0x4653_4332,
                0,
                62,
                16,
                1,
                0,
                0,
                0x3F40_0000,
                0x3F00_0000,
                1234,
                0,
                7,
                43,
                54,
                50,
                47,
                43,
                49,
                54
            ]
        );
    }

    /// Also decoded in ScoreWireTest.kt (`GOLDEN_ORDINARY`).
    #[test]
    fn golden_ordinary_reply() {
        let wire = encode_score(
            &score(
                Score::Value(0),
                Score::Unknown(Reason::NotShown),
                Display::Ordinary,
                "+0",
            ),
            5,
        );
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                0,
                -1,
                0,
                0,
                6,
                0x3F40_0000,
                0x3F00_0000,
                5,
                0,
                2,
                43,
                48
            ]
        );
    }

    /// Every `Display` variant, walked through a match without a wildcard: a new variant does not
    /// compile here until it is chained in, and the table test then fails until wire-codes.txt
    /// gives it a code. Rust cannot list an enum's variants on its own.
    fn every_display() -> Vec<Display> {
        fn after(display: Option<Display>) -> Option<Display> {
            match display {
                None => Some(Display::Ordinary),
                Some(Display::Ordinary) => Some(Display::Compound),
                Some(Display::Compound) => Some(Display::Unknown),
                Some(Display::Unknown) => None,
            }
        }
        std::iter::successors(after(None), |d| after(Some(*d))).collect()
    }

    #[test]
    fn codes_match_the_shared_table() {
        let table = include_str!("wire-codes.txt");
        let mut reasons = Vec::new();
        let mut displays = Vec::new();
        let mut answers = Vec::new();
        let mut texts = Vec::new();
        let mut layout = Vec::new();
        let mut flags = Vec::new();
        for line in table
            .lines()
            .filter(|l| !l.starts_with('#') && !l.trim().is_empty())
        {
            let fields: Vec<&str> = line.splitn(3, ' ').collect();
            assert_eq!(fields.len(), 3, "{line}");
            if fields[0] == "text" {
                texts.push((fields[1].to_owned(), fields[2].to_owned()));
                continue;
            }
            let value = fields[2].trim();
            let code: i32 = match value.strip_prefix("0x") {
                Some(hex) => i32::from_str_radix(hex, 16).unwrap(),
                None => value.parse().unwrap(),
            };
            match fields[0] {
                "reason" => reasons.push((fields[1].to_owned(), code)),
                "display" => displays.push((fields[1].to_owned(), code)),
                "answer" => answers.push((fields[1].to_owned(), code)),
                "layout" => layout.push((fields[1].to_owned(), code)),
                "flag" => flags.push((fields[1].to_owned(), code)),
                // The other replies' codes, checked in np_wire.rs, skill_wire.rs, turns_wire.rs,
                // bond_wire.rs, weekly_wire.rs and gift_wire.rs.
                "np_reason" | "np_layout" | "np_flag" | "skill_reason" | "skill_layout"
                | "skill_flag" | "skill_crop" | "turns_reason" | "turns_layout" | "bond_reason"
                | "bond_layout" | "bond_flag" | "bond_crop" | "weekly_reason" | "weekly_layout"
                | "weekly_crop" | "weekly_candidate" | "gift_reason" | "gift_layout"
                | "gift_flag" => {}
                other => panic!("unknown kind {other}"),
            }
        }
        let ours: Vec<(String, i32)> = Reason::ALL
            .iter()
            .map(|r| (r.name().to_owned(), reason_code(*r)))
            .collect();
        assert_eq!(reasons, ours);
        let ours: Vec<(String, i32)> = every_display()
            .into_iter()
            .map(|d| (d.name().to_owned(), display_code(d)))
            .collect();
        assert_eq!(displays, ours);
        use crate::score_engine::{
            ALREADY_LOADED, CODE_BUSY, CODE_ERROR, CODE_NO, CODE_PENDING_EXCEPTION, CODE_YES,
        };
        let ours: Vec<(String, i32)> = [
            ("no", CODE_NO),
            ("yes", CODE_YES),
            ("busy", CODE_BUSY),
            ("error", CODE_ERROR),
            ("pending_exception", CODE_PENDING_EXCEPTION),
        ]
        .iter()
        .map(|(name, code)| ((*name).to_owned(), *code))
        .collect();
        assert_eq!(answers, ours);
        assert_eq!(
            texts,
            vec![("already_loaded".to_owned(), ALREADY_LOADED.to_owned())]
        );
        assert_eq!(
            layout,
            vec![
                ("magic".to_owned(), MAGIC),
                ("header_len".to_owned(), HEADER_LEN as i32),
                ("flags_index".to_owned(), FLAGS_INDEX as i32),
            ]
        );
        assert_eq!(
            flags,
            vec![("sign_corrected".to_owned(), FLAG_SIGN_CORRECTED)]
        );
        let mut corrected = score(
            Score::Value(62),
            Score::Value(16),
            Display::Compound,
            "+62/-16",
        );
        corrected.sign_corrected = true;
        let wire = encode_score(&corrected, 0);
        assert_eq!(wire[0], MAGIC);
        assert_eq!(wire[FLAGS_INDEX], FLAG_SIGN_CORRECTED);
        assert_eq!(wire.len(), HEADER_LEN + 7);
    }

    #[test]
    fn reason_codes_are_pinned_and_distinct() {
        let codes: Vec<i32> = Reason::ALL.iter().map(|r| reason_code(*r)).collect();
        assert_eq!(codes, vec![1, 2, 3, 4, 5, 6, 7]);
        assert_eq!(display_code(Display::Ordinary), 0);
        assert_eq!(display_code(Display::Compound), 1);
        assert_eq!(display_code(Display::Unknown), 2);
    }

    #[test]
    fn every_reason_travels_as_unknown_never_as_a_value() {
        for reason in Reason::ALL {
            let wire = encode_score(
                &score(
                    Score::Unknown(reason),
                    Score::Unknown(reason),
                    Display::Unknown,
                    "",
                ),
                0,
            );
            assert_eq!(wire[2], NO_VALUE, "{reason:?}");
            assert_eq!(wire[3], NO_VALUE, "{reason:?}");
            assert_eq!(wire[5], reason_code(reason), "{reason:?}");
            assert_eq!(wire[6], reason_code(reason), "{reason:?}");
            assert_ne!(wire[5], NO_REASON);
            assert_eq!(wire.len(), HEADER_LEN);
        }
    }

    #[test]
    fn a_zero_value_carries_no_reason() {
        let wire = encode_score(
            &score(Score::Value(0), Score::Value(0), Display::Compound, "+0/+0"),
            0,
        );
        assert_eq!(&wire[2..7], &[0, 0, 1, NO_REASON, NO_REASON]);
    }

    #[test]
    fn missing_or_non_finite_confidences_are_nan() {
        let mut s = score(
            Score::Unknown(Reason::Blank),
            Score::Unknown(Reason::Blank),
            Display::Unknown,
            "",
        );
        s.observation.confidence = f64::NAN;
        s.observation.min_char_confidence = None;
        let wire = encode_score(&s, 0);
        assert!(f32::from_bits(wire[7] as u32).is_nan());
        assert!(f32::from_bits(wire[8] as u32).is_nan());
    }

    #[test]
    fn text_is_code_points_and_bounded() {
        let wire = encode_score(
            &score(
                Score::Unknown(Reason::Format),
                Score::Unknown(Reason::Format),
                Display::Unknown,
                "屋+😀",
            ),
            0,
        );
        assert_eq!(&wire[11..], &[3, 0x5C4B, 43, 0x1F600]);
        let long = "9".repeat(200);
        let wire = encode_score(
            &score(
                Score::Unknown(Reason::Format),
                Score::Unknown(Reason::Format),
                Display::Unknown,
                &long,
            ),
            0,
        );
        assert_eq!(wire[11], MAX_TEXT_CHARS as i32);
        assert_eq!(wire.len(), HEADER_LEN + MAX_TEXT_CHARS);
    }

    /// Also decoded in ScoreWireTest.kt (`GOLDEN_SIGN_CORRECTED`).
    #[test]
    fn golden_sign_corrected_reply() {
        let mut corrected = score(
            Score::Value(62),
            Score::Value(16),
            Display::Compound,
            "+62/-16",
        );
        corrected.sign_corrected = true;
        let wire = encode_score(&corrected, 9);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                62,
                16,
                1,
                0,
                0,
                0x3F40_0000,
                0x3F00_0000,
                9,
                1,
                7,
                43,
                54,
                50,
                47,
                45,
                49,
                54
            ]
        );
        assert_eq!(FLAG_SIGN_CORRECTED, 1);
    }

    #[test]
    fn unknown_and_error_replies_carry_no_flag() {
        assert_eq!(encode_unknown(Reason::CropSize)[FLAGS_INDEX], 0);
        assert_eq!(encode_error("no")[FLAGS_INDEX], 0);
    }

    #[test]
    fn micros_saturate() {
        let wire = encode_score(
            &score(Score::Value(1), Score::Value(1), Display::Compound, "+1/+1"),
            u128::MAX,
        );
        assert_eq!(wire[9], i32::MAX);
    }

    #[test]
    fn crop_size_reply() {
        let wire = encode_unknown(Reason::CropSize);
        assert_eq!(&wire[..7], &[MAGIC, STATUS_READ, -1, -1, 2, 7, 7]);
        assert_eq!(wire.len(), HEADER_LEN);
    }

    #[test]
    fn error_reply_holds_the_message() {
        let wire = encode_error("no");
        assert_eq!(&wire[..7], &[MAGIC, STATUS_ERROR, -1, -1, 2, 0, 0]);
        assert_eq!(&wire[11..], &[2, 110, 111]);
        let wire = encode_error(&"x".repeat(1000));
        assert_eq!(wire.len(), HEADER_LEN + MAX_ERROR_CHARS);
    }

    #[test]
    fn a_pending_exception_turns_a_read_into_an_error() {
        let read = encode_score(
            &score(
                Score::Value(62),
                Score::Value(16),
                Display::Compound,
                "+62/+16",
            ),
            1,
        );
        let wire = after_pending_exception(&read);
        assert_eq!(wire[1], STATUS_ERROR);
        assert_eq!(wire[2], NO_VALUE);
        let text: String = wire[12..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect();
        assert!(text.starts_with("a Java exception was pending"), "{text}");
    }
}
