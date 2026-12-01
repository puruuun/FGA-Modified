//! The answer of `RustSensing.readBond` as one Java `int[]`, laid out like the skill level reply of
//! [`super::skill_wire`] with one more value word, under a magic of its own, so no other parser
//! takes it for its reply.
//!
//! | Index | Meaning |
//! |---|---|
//! | 0 | [`MAGIC`] |
//! | 1 | [`STATUS_READ`] or [`STATUS_ERROR`] |
//! | 2 | a gain's base or a level, or [`NO_VALUE`] |
//! | 3 | a gain's bonus, or [`NO_VALUE`] for a level and for unknown |
//! | 4 | reason ([`reason_code`]), [`NO_REASON`] with a value |
//! | 5 | text confidence as `f32` bits, NaN when there is none |
//! | 6 | the weakest digit's confidence as `f32` bits, NaN when there is none |
//! | 7 | microseconds inside Rust, saturated at `i32::MAX` |
//! | 8 | flags: [`FLAG_AMONG_DIGITS`] or 0; the Kotlin parser refuses any other bit |
//! | 9 | the weakest digit's confidence among the digit classes as `f32` bits, NaN when there is none |
//! | 10 | n, the number of code points that follow |
//! | 11.. | the recognised text, or the error message, as Unicode code points |
//!
//! The request names its crop kind by a code ([`crop_code`]). The value and its reason travel
//! separately, so an unknown can never read as a value. The codes are the `bond_reason`,
//! `bond_layout`, `bond_flag` and `bond_crop` lines of `wire-codes.txt`, which the tests on both
//! sides read.

use fga_sensing::readers::among_digits::Acceptance;
use fga_sensing::readers::bond::{BondRead, Crop, Reason, Value};

use super::wire::{MAX_ERROR_CHARS, NO_REASON, NO_VALUE, STATUS_ERROR, STATUS_READ};
use super::wire::{float_bits, push_text};

/// `FBD1`.
pub const MAGIC: i32 = 0x4642_4431;
pub const HEADER_LEN: usize = 11;
pub const FLAGS_INDEX: usize = 8;
/// The value was accepted by the among-digits rule after the floors refused it.
pub const FLAG_AMONG_DIGITS: i32 = 1;
/// A gain line holds at most a few dozen characters; a longer text is a misread whose tail the log
/// does not need.
pub const MAX_TEXT_CHARS: usize = 48;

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

/// The request's code for a crop kind.
pub fn crop_code(crop: Crop) -> i32 {
    match crop {
        Crop::Gain => 0,
        Crop::Level => 1,
    }
}

pub fn crop_of(code: i32) -> Option<Crop> {
    Crop::ALL.into_iter().find(|c| crop_code(*c) == code)
}

/// A gain side as a Java `int`; the reader keeps both sides within `i32::MAX`.
fn int(value: u32) -> i32 {
    i32::try_from(value).unwrap_or(NO_VALUE)
}

pub fn encode_read(read: &BondRead, micros: u128) -> Vec<i32> {
    let (first, second, reason) = match read.value {
        Value::Gain { base, bonus } => (int(base), int(bonus), NO_REASON),
        Value::Level(level) => (i32::from(level), NO_VALUE, NO_REASON),
        Value::Unknown(reason) => (NO_VALUE, NO_VALUE, reason_code(reason)),
    };
    let observation = &read.observation;
    let mut out = Vec::with_capacity(HEADER_LEN + MAX_TEXT_CHARS);
    out.extend([
        MAGIC,
        STATUS_READ,
        first,
        second,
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

fn flags(read: &BondRead) -> i32 {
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
    use fga_sensing::readers::bond::Observation;

    fn read(value: Value, text: &str) -> BondRead {
        BondRead {
            value,
            digit_confidence: if text.is_empty() { None } else { Some(0.5) },
            digit_confidence_among_digits: if text.is_empty() { None } else { Some(1.0) },
            accepted_by: match value {
                Value::Unknown(_) => None,
                _ => Some(Acceptance::Floor),
            },
            observation: Observation {
                text: text.to_owned(),
                confidence: 0.75,
                char_confidences: text.chars().map(|_| 0.5).collect(),
                char_digit_sums: text.chars().map(|_| 0.5).collect(),
                crop_size: (215, 38),
                featureless: false,
                ink_runs: Vec::new(),
            },
        }
    }

    fn text_of(wire: &[i32]) -> String {
        wire[HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    /// The same vector is decoded in the Kotlin wire test (`GOLDEN_BOND_GAIN`).
    #[test]
    fn golden_gain_reply() {
        let wire = encode_read(
            &read(
                Value::Gain {
                    base: 1830,
                    bonus: 1976,
                },
                "+1,830(+1,976)",
            ),
            1234,
        );
        let mut expected = vec![
            0x4642_4431,
            0,
            1830,
            1976,
            0,
            0x3F40_0000,
            0x3F00_0000,
            1234,
            0,
            0x3F80_0000,
            14,
        ];
        expected.extend("+1,830(+1,976)".chars().map(|c| c as i32));
        assert_eq!(wire, expected);
    }

    /// Also decoded in the Kotlin wire test (`GOLDEN_BOND_LEVEL`).
    #[test]
    fn golden_level_reply() {
        let wire = encode_read(&read(Value::Level(12), "12"), 3);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                12,
                -1,
                0,
                0x3F40_0000,
                0x3F00_0000,
                3,
                0,
                0x3F80_0000,
                2,
                49,
                50
            ]
        );
    }

    /// Also decoded in the Kotlin wire test (`GOLDEN_BOND_UNKNOWN`).
    #[test]
    fn golden_unknown_reply() {
        let wire = encode_read(&read(Value::Unknown(Reason::Format), "+25"), 7);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                -1,
                -1,
                3,
                0x3F40_0000,
                0x3F00_0000,
                7,
                0,
                0x3F80_0000,
                3,
                43,
                50,
                53
            ]
        );
    }

    /// Also decoded in the Kotlin wire test (`GOLDEN_BOND_AMONG_DIGITS`).
    #[test]
    fn golden_among_digits_reply() {
        let mut level = read(Value::Level(7), "7");
        level.accepted_by = Some(Acceptance::AmongDigits);
        let wire = encode_read(&level, 9);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                7,
                -1,
                0,
                0x3F40_0000,
                0x3F00_0000,
                9,
                FLAG_AMONG_DIGITS,
                0x3F80_0000,
                1,
                55
            ]
        );
        assert_eq!(FLAG_AMONG_DIGITS, 1);
    }

    #[test]
    fn only_the_among_digits_rule_sets_the_flag() {
        for (accepted_by, flag) in [
            (Some(Acceptance::Floor), 0),
            (Some(Acceptance::AmongDigits), FLAG_AMONG_DIGITS),
        ] {
            let mut gain = read(Value::Gain { base: 25, bonus: 6 }, "+25(+6)");
            gain.accepted_by = accepted_by;
            assert_eq!(encode_read(&gain, 0)[FLAGS_INDEX], flag);
        }
        for wire in [
            encode_unknown(Reason::CropSize),
            encode_error("no"),
            encode_read(&read(Value::Unknown(Reason::LowConfidence), "+25(+6)"), 0),
        ] {
            assert_eq!(wire[FLAGS_INDEX], 0);
        }
        assert!(f32::from_bits(encode_unknown(Reason::CropSize)[9] as u32).is_nan());
    }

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

    fn every_crop() -> Vec<Crop> {
        fn after(crop: Option<Crop>) -> Option<Crop> {
            match crop {
                None => Some(Crop::Gain),
                Some(Crop::Gain) => Some(Crop::Level),
                Some(Crop::Level) => None,
            }
        }
        std::iter::successors(after(None), |c| after(Some(*c))).collect()
    }

    #[test]
    fn codes_match_the_shared_table() {
        let table = include_str!("wire-codes.txt");
        let mut reasons = Vec::new();
        let mut layout = Vec::new();
        let mut flags = Vec::new();
        let mut crops = Vec::new();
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
            let target = match fields[0] {
                "bond_reason" => &mut reasons,
                "bond_layout" => &mut layout,
                "bond_flag" => &mut flags,
                "bond_crop" => &mut crops,
                _ => continue,
            };
            target.push((fields[1].to_owned(), number(fields[2].trim())));
        }
        let ours: Vec<(String, i32)> = every_reason()
            .into_iter()
            .map(|r| (r.name().to_owned(), reason_code(r)))
            .collect();
        assert_eq!(reasons, ours);
        assert_eq!(every_reason(), Reason::ALL.to_vec());
        let ours: Vec<(String, i32)> = every_crop()
            .into_iter()
            .map(|c| (c.name().to_owned(), crop_code(c)))
            .collect();
        assert_eq!(crops, ours);
        assert_eq!(every_crop(), Crop::ALL.to_vec());
        assert_eq!(
            layout,
            vec![
                ("magic".to_owned(), MAGIC),
                ("header_len".to_owned(), HEADER_LEN as i32),
                ("flags_index".to_owned(), FLAGS_INDEX as i32),
            ]
        );
        assert_eq!(flags, vec![("among_digits".to_owned(), FLAG_AMONG_DIGITS)]);
        for other in [
            super::super::wire::MAGIC,
            super::super::np_wire::MAGIC,
            super::super::skill_wire::MAGIC,
            super::super::turns_wire::MAGIC,
            super::super::weekly_wire::MAGIC,
        ] {
            assert_ne!(MAGIC, other);
        }
    }

    #[test]
    fn crop_codes_round_trip_and_others_are_none() {
        for crop in Crop::ALL {
            assert_eq!(crop_of(crop_code(crop)), Some(crop));
        }
        for code in [-1, 2, 99, i32::MIN, i32::MAX] {
            assert_eq!(crop_of(code), None, "{code}");
        }
    }

    #[test]
    fn every_reason_travels_as_unknown_never_as_a_value() {
        for reason in Reason::ALL {
            let wire = encode_read(&read(Value::Unknown(reason), ""), 0);
            assert_eq!(&wire[2..4], &[NO_VALUE, NO_VALUE], "{reason:?}");
            assert_eq!(wire[4], reason_code(reason), "{reason:?}");
            assert_ne!(wire[4], NO_REASON);
            assert_eq!(wire.len(), HEADER_LEN);
            assert_eq!(wire[FLAGS_INDEX], 0);
        }
    }

    #[test]
    fn text_is_bounded_and_micros_saturate() {
        let long = "9".repeat(100);
        let wire = encode_read(&read(Value::Unknown(Reason::Format), &long), u128::MAX);
        assert_eq!(wire[10], MAX_TEXT_CHARS as i32);
        assert_eq!(wire.len(), HEADER_LEN + MAX_TEXT_CHARS);
        assert_eq!(wire[7], i32::MAX);
    }

    #[test]
    fn crop_size_and_error_replies() {
        let wire = encode_unknown(Reason::CropSize);
        assert_eq!(&wire[..5], &[MAGIC, STATUS_READ, -1, -1, 5]);
        assert_eq!(wire.len(), HEADER_LEN);
        let wire = encode_error("no");
        assert_eq!(&wire[..5], &[MAGIC, STATUS_ERROR, -1, -1, NO_REASON]);
        assert_eq!(text_of(&wire), "no");
        let wire = after_pending_exception(&encode_read(&read(Value::Level(5), "5"), 1));
        assert_eq!(wire[1], STATUS_ERROR);
        assert!(text_of(&wire).starts_with("a Java exception was pending"));
    }
}
