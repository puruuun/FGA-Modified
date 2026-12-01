//! The answer of `RustSensing.readGiftCount` as one Java `int[]`, laid out like the score reply of
//! [`super::wire`] (magic, status, values, flags, text) under a magic of its own, so a score
//! parser never takes a gift box count reply for a score or the reverse.
//!
//! | Index | Meaning |
//! |---|---|
//! | 0 | [`MAGIC`] |
//! | 1 | [`STATUS_READ`] or [`STATUS_ERROR`] |
//! | 2 | count 1..=999, or [`NO_VALUE`] |
//! | 3 | reason ([`reason_code`]), [`NO_REASON`] with a count |
//! | 4 | text confidence as `f32` bits, NaN when there is none |
//! | 5 | the weakest digit's confidence as `f32` bits, NaN when there is none |
//! | 6 | microseconds inside Rust, saturated at `i32::MAX` |
//! | 7 | flags: [`FLAG_AMONG_DIGITS`] or 0; the Kotlin parser refuses any other bit |
//! | 8 | the digit's confidence among the digit classes as `f32` bits, NaN when there is none |
//! | 9 | n, the number of code points that follow |
//! | 10.. | the recognised text, or the error message, as Unicode code points |
//!
//! The count and its reason travel separately, so an unknown count can never read as a count, and
//! the codes are listed in `wire-codes.txt` (kinds `gift_reason`, `gift_layout` and `gift_flag`), which
//! the tests on both sides read.

use fga_sensing::readers::among_digits::Acceptance;
use fga_sensing::readers::gift_count::{Count, GiftCount, Reason};

use super::wire::{MAX_ERROR_CHARS, NO_REASON, NO_VALUE, STATUS_ERROR, STATUS_READ};
use super::wire::{float_bits, push_text};

/// `FGC1`.
pub const MAGIC: i32 = 0x4647_4331;
pub const HEADER_LEN: usize = 10;
pub const FLAGS_INDEX: usize = 7;
/// The count was accepted by the among-digits rule after the digit floor refused it.
pub const FLAG_AMONG_DIGITS: i32 = 1;
/// A count text holds `x` and at most three digits; a longer one is a misread whose tail the log does not need.
pub const MAX_TEXT_CHARS: usize = 32;

pub fn reason_code(reason: Reason) -> i32 {
    match reason {
        Reason::Blank => 1,
        Reason::LowConfidence => 2,
        Reason::Format => 3,
        Reason::Range => 4,
        Reason::CropSize => 5,
        Reason::Truncated => 6,
    }
}

pub fn encode_count(read: &GiftCount, micros: u128) -> Vec<i32> {
    let (count, reason) = match read.count {
        Count::Value(value) => (i32::from(value), NO_REASON),
        Count::Unknown(reason) => (NO_VALUE, reason_code(reason)),
    };
    let observation = &read.observation;
    let mut out = Vec::with_capacity(HEADER_LEN + MAX_TEXT_CHARS);
    out.extend([
        MAGIC,
        STATUS_READ,
        count,
        reason,
        float_bits(Some(observation.confidence)),
        float_bits(read.digit_confidence.map(f64::from)),
        i32::try_from(micros).unwrap_or(i32::MAX),
        flags(read),
        float_bits(read.digit_confidence_among_digits.map(f64::from)),
    ]);
    push_text(&mut out, &observation.text, MAX_TEXT_CHARS);
    out
}

fn flags(read: &GiftCount) -> i32 {
    match read.accepted_by {
        Some(Acceptance::AmongDigits) => FLAG_AMONG_DIGITS,
        Some(Acceptance::Floor) | None => 0,
    }
}

/// Unknown for `reason` without a model run: a crop of a size the app does not cut never
/// reaches the recogniser, as the reader's own size rule would have decided anyway.
pub fn encode_unknown(reason: Reason) -> Vec<i32> {
    let mut out = vec![
        MAGIC,
        STATUS_READ,
        NO_VALUE,
        reason_code(reason),
        float_bits(None),
        float_bits(None),
        0,
        0,
        float_bits(None),
    ];
    push_text(&mut out, "", MAX_TEXT_CHARS);
    out
}

pub fn encode_error(message: &str) -> Vec<i32> {
    let mut out = vec![
        MAGIC,
        STATUS_ERROR,
        NO_VALUE,
        NO_REASON,
        float_bits(None),
        float_bits(None),
        0,
        0,
        float_bits(None),
    ];
    push_text(&mut out, message, MAX_ERROR_CHARS);
    out
}

/// As [`super::wire::after_pending_exception`]: never the read itself after a pending exception.
pub fn after_pending_exception(wire: &[i32]) -> Vec<i32> {
    encode_error(&format!(
        "a Java exception was pending and has been cleared (reply status {})",
        wire.get(1).copied().unwrap_or(NO_VALUE)
    ))
}

#[cfg(test)]
mod tests {
    use super::*;
    use fga_sensing::readers::gift_count::Observation;

    fn read(count: Count, text: &str) -> GiftCount {
        GiftCount {
            count,
            digit_confidence: if text.is_empty() { None } else { Some(0.5) },
            digit_confidence_among_digits: if text.is_empty() { None } else { Some(1.0) },
            accepted_by: match count {
                Count::Value(_) => Some(Acceptance::Floor),
                Count::Unknown(_) => None,
            },
            observation: Observation {
                text: text.to_owned(),
                confidence: 0.75,
                char_confidences: text.chars().map(|_| 0.5).collect(),
                char_digit_sums: text.chars().map(|_| 0.5).collect(),
                crop_size: (150, 50),
                featureless: false,
                ink_end: Some(60),
            },
        }
    }

    fn text_of(wire: &[i32]) -> String {
        wire[HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    /// The same vector is decoded in the Kotlin wire test (`GOLDEN_GIFT_COUNT`).
    #[test]
    fn golden_count_reply() {
        let wire = encode_count(&read(Count::Value(5), "x5"), 1234);
        assert_eq!(
            wire,
            vec![
                0x4647_4331,
                0,
                5,
                0,
                0x3F40_0000,
                0x3F00_0000,
                1234,
                0,
                0x3F80_0000,
                2,
                120,
                53
            ]
        );
    }

    /// Also decoded in the Kotlin wire test (`GOLDEN_GIFT_AMONG_DIGITS`).
    #[test]
    fn golden_among_digits_reply() {
        let mut count = read(Count::Value(4), "x4");
        count.accepted_by = Some(Acceptance::AmongDigits);
        let wire = encode_count(&count, 9);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                4,
                0,
                0x3F40_0000,
                0x3F00_0000,
                9,
                FLAG_AMONG_DIGITS,
                0x3F80_0000,
                2,
                120,
                52
            ]
        );
        assert_eq!(FLAG_AMONG_DIGITS, 1);
    }

    /// Also decoded in the Kotlin wire test (`GOLDEN_GIFT_UNKNOWN`).
    #[test]
    fn golden_unknown_reply() {
        let wire = encode_count(&read(Count::Unknown(Reason::Range), "x0"), 7);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                -1,
                4,
                0x3F40_0000,
                0x3F00_0000,
                7,
                0,
                0x3F80_0000,
                2,
                120,
                48
            ]
        );
    }

    /// Every `Reason` through a match without a wildcard: a new variant does not compile here
    /// until it is chained in, and the table test then fails until wire-codes.txt gives it a code.
    fn every_reason() -> Vec<Reason> {
        fn after(reason: Option<Reason>) -> Option<Reason> {
            match reason {
                None => Some(Reason::Blank),
                Some(Reason::Blank) => Some(Reason::LowConfidence),
                Some(Reason::LowConfidence) => Some(Reason::Format),
                Some(Reason::Format) => Some(Reason::Range),
                Some(Reason::Range) => Some(Reason::CropSize),
                Some(Reason::CropSize) => Some(Reason::Truncated),
                Some(Reason::Truncated) => None,
            }
        }
        std::iter::successors(after(None), |r| after(Some(*r))).collect()
    }

    #[test]
    fn codes_match_the_shared_table() {
        let table = include_str!("wire-codes.txt");
        let mut reasons = Vec::new();
        let mut layout = Vec::new();
        let mut flags = Vec::new();
        for line in table
            .lines()
            .filter(|l| !l.starts_with('#') && !l.trim().is_empty())
        {
            let fields: Vec<&str> = line.splitn(3, ' ').collect();
            assert_eq!(fields.len(), 3, "{line}");
            let number = |value: &str| match value.strip_prefix("0x") {
                Some(hex) => i32::from_str_radix(hex, 16).unwrap(),
                None => value.parse().unwrap(),
            };
            match fields[0] {
                "gift_reason" => reasons.push((fields[1].to_owned(), number(fields[2].trim()))),
                "gift_layout" => layout.push((fields[1].to_owned(), number(fields[2].trim()))),
                "gift_flag" => flags.push((fields[1].to_owned(), number(fields[2].trim()))),
                _ => {}
            }
        }
        let ours: Vec<(String, i32)> = every_reason()
            .into_iter()
            .map(|r| (r.name().to_owned(), reason_code(r)))
            .collect();
        assert_eq!(reasons, ours);
        assert_eq!(every_reason(), Reason::ALL.to_vec());
        assert_eq!(
            layout,
            vec![
                ("magic".to_owned(), MAGIC),
                ("header_len".to_owned(), HEADER_LEN as i32),
                ("flags_index".to_owned(), FLAGS_INDEX as i32),
            ]
        );
        assert_eq!(flags, vec![("among_digits".to_owned(), FLAG_AMONG_DIGITS)]);
        assert_ne!(MAGIC, super::super::wire::MAGIC);
        assert_ne!(MAGIC, super::super::np_wire::MAGIC);
        assert_ne!(MAGIC, super::super::skill_wire::MAGIC);
        assert_ne!(MAGIC, super::super::turns_wire::MAGIC);
        assert_ne!(MAGIC, super::super::bond_wire::MAGIC);
        assert_ne!(MAGIC, super::super::weekly_wire::MAGIC);
    }

    #[test]
    fn every_reason_travels_as_unknown_never_as_a_count() {
        for reason in Reason::ALL {
            let wire = encode_count(&read(Count::Unknown(reason), ""), 0);
            assert_eq!(wire[2], NO_VALUE, "{reason:?}");
            assert_eq!(wire[3], reason_code(reason), "{reason:?}");
            assert_ne!(wire[3], NO_REASON);
            assert_eq!(wire.len(), HEADER_LEN);
            assert_eq!(wire[FLAGS_INDEX], 0);
        }
    }

    #[test]
    fn missing_or_non_finite_confidences_are_nan() {
        let mut blank = read(Count::Unknown(Reason::Blank), "");
        blank.observation.confidence = f64::INFINITY;
        let wire = encode_count(&blank, 0);
        assert!(f32::from_bits(wire[4] as u32).is_nan());
        assert!(f32::from_bits(wire[5] as u32).is_nan());
        assert!(f32::from_bits(wire[8] as u32).is_nan());
    }

    #[test]
    fn only_the_among_digits_rule_sets_the_flag() {
        for (accepted_by, flag) in [
            (Some(Acceptance::Floor), 0),
            (Some(Acceptance::AmongDigits), FLAG_AMONG_DIGITS),
        ] {
            let mut count = read(Count::Value(3), "x3");
            count.accepted_by = accepted_by;
            assert_eq!(encode_count(&count, 0)[FLAGS_INDEX], flag);
        }
        for wire in [
            encode_unknown(Reason::CropSize),
            encode_error("no"),
            encode_count(&read(Count::Unknown(Reason::LowConfidence), "x3"), 0),
        ] {
            assert_eq!(wire[FLAGS_INDEX], 0);
        }
    }

    #[test]
    fn text_is_bounded() {
        let wire = encode_count(&read(Count::Unknown(Reason::Format), &"9".repeat(100)), 0);
        assert_eq!(wire[9], MAX_TEXT_CHARS as i32);
        assert_eq!(wire.len(), HEADER_LEN + MAX_TEXT_CHARS);
    }

    #[test]
    fn micros_saturate() {
        let wire = encode_count(&read(Count::Value(1), "x1"), u128::MAX);
        assert_eq!(wire[6], i32::MAX);
    }

    #[test]
    fn truncated_travels_as_unknown_with_its_own_code() {
        let wire = encode_count(&read(Count::Unknown(Reason::Truncated), "x1"), 0);
        assert_eq!(&wire[..4], &[MAGIC, STATUS_READ, NO_VALUE, 6]);
    }

    #[test]
    fn crop_size_reply() {
        let wire = encode_unknown(Reason::CropSize);
        assert_eq!(&wire[..4], &[MAGIC, STATUS_READ, -1, 5]);
        assert_eq!(wire.len(), HEADER_LEN);
    }

    #[test]
    fn error_reply_holds_the_message() {
        let wire = encode_error("no");
        assert_eq!(&wire[..4], &[MAGIC, STATUS_ERROR, -1, NO_REASON]);
        assert_eq!(text_of(&wire), "no");
        assert_eq!(
            encode_error(&"x".repeat(1000)).len(),
            HEADER_LEN + MAX_ERROR_CHARS
        );
    }

    #[test]
    fn a_pending_exception_turns_a_read_into_an_error() {
        let wire = after_pending_exception(&encode_count(&read(Count::Value(5), "x5"), 1));
        assert_eq!(wire[1], STATUS_ERROR);
        assert_eq!(wire[2], NO_VALUE);
        assert!(text_of(&wire).starts_with("a Java exception was pending"));
    }
}
