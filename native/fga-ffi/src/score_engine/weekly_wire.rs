//! The answer of `RustSensing.readWeekly` as one Java `int[]`, laid out like the skill level reply
//! of [`super::skill_wire`] under a magic of its own, so no other parser takes it for its reply.
//!
//! | Index | Meaning |
//! |---|---|
//! | 0 | [`MAGIC`] |
//! | 1 | [`STATUS_READ`] or [`STATUS_ERROR`] |
//! | 2 | an AP (1..=99), or [`NO_VALUE`] for a text and for unknown |
//! | 3 | reason ([`reason_code`]); [`NO_REASON`] with an AP and with a text |
//! | 4 | text confidence as `f32` bits, NaN when there is none |
//! | 5 | the weakest character's confidence as `f32` bits, NaN when there is none |
//! | 6 | microseconds inside Rust, saturated at `i32::MAX` |
//! | 7 | flags; none is defined yet, so always 0 and the Kotlin parser refuses any other |
//! | 8 | n, the number of code points that follow (the length prefix of the text field) |
//! | 9.. | the recognised text, or the error message, as Unicode code points |
//! | 9 + n | m, the number of character confidences that follow: n or 0 |
//! | 10 + n.. | each character's own confidence as `f32` bits, in text order |
//!
//! The character confidences let the app hold a catalogue entry that differs from another entry
//! in one character to that character's own confidence. They are sent (m = n) whenever the
//! recogniser gave one finite confidence per character of the sent text, and otherwise not
//! (m = 0): an error message or an unread crop has none.
//!
//! A name or spot answer is its text: the value word is [`NO_VALUE`] and the reason [`NO_REASON`],
//! and only the app's catalogue match turns it into a name. The text field is length-prefixed and
//! bounded like every reply of [`super::wire`] ([`MAX_TEXT_CHARS`], errors [`MAX_ERROR_CHARS`]);
//! a longer text is cut, so a cut name can only fail the app's catalogue match. The request names
//! its crop kind by a code ([`crop_code`]). The codes are the `weekly_reason`, `weekly_layout` and
//! `weekly_crop` lines of `wire-codes.txt`, which the tests on both sides read.

use fga_sensing::readers::weekly::{Crop, Observation, Reason, Value, WeeklyRead};

use super::wire::{MAX_ERROR_CHARS, NO_REASON, NO_VALUE, STATUS_ERROR, STATUS_READ};
use super::wire::{float_bits, push_text};

/// `FWK1`.
pub const MAGIC: i32 = 0x4657_4B31;
pub const HEADER_LEN: usize = 9;
pub const FLAGS_INDEX: usize = 7;
/// A JP quest or spot name holds at most about twenty characters.
pub const MAX_TEXT_CHARS: usize = 64;

pub fn reason_code(reason: Reason) -> i32 {
    match reason {
        Reason::Blank => 1,
        Reason::LowConfidence => 2,
        Reason::Format => 3,
        Reason::Range => 4,
        Reason::CropSize => 5,
    }
}

/// The request's code for a crop kind.
pub fn crop_code(crop: Crop) -> i32 {
    match crop {
        Crop::PanelAp => 0,
        Crop::VaultAp => 1,
        Crop::Name => 2,
        Crop::Spot => 3,
        Crop::KrName => 4,
        Crop::KrSpot => 5,
    }
}

pub fn crop_of(code: i32) -> Option<Crop> {
    Crop::ALL.into_iter().find(|c| crop_code(*c) == code)
}

pub fn encode_read(read: &WeeklyRead, micros: u128) -> Vec<i32> {
    let (value, reason) = match read.value {
        Value::Ap(ap) => (i32::from(ap), NO_REASON),
        Value::Text => (NO_VALUE, NO_REASON),
        Value::Unknown(reason) => (NO_VALUE, reason_code(reason)),
    };
    let observation = &read.observation;
    let mut out = Vec::with_capacity(HEADER_LEN + MAX_TEXT_CHARS);
    out.extend([
        MAGIC,
        STATUS_READ,
        value,
        reason,
        float_bits(Some(observation.confidence)),
        float_bits(read.weakest.map(f64::from)),
        i32::try_from(micros).unwrap_or(i32::MAX),
        0,
    ]);
    push_text(&mut out, &observation.text, MAX_TEXT_CHARS);
    push_char_confidences(&mut out, observation);
    out
}

/// The confidences of the characters [`push_text`] sent, or none when the recogniser did not give
/// one finite value per character.
fn push_char_confidences(out: &mut Vec<i32>, observation: &Observation) {
    let sent = observation.text.chars().take(MAX_TEXT_CHARS).count();
    let aligned = observation.char_confidences.len() == observation.text.chars().count()
        && observation.char_confidences.iter().all(|c| c.is_finite());
    if !aligned || sent == 0 {
        out.push(0);
        return;
    }
    out.push(i32::try_from(sent).unwrap_or(i32::MAX));
    out.extend(
        observation.char_confidences[..sent]
            .iter()
            .map(|c| c.to_bits() as i32),
    );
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
    ];
    push_text(&mut out, "", MAX_TEXT_CHARS);
    out.push(0);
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
    ];
    push_text(&mut out, message, MAX_ERROR_CHARS);
    out.push(0);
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

    fn read(value: Value, text: &str) -> WeeklyRead {
        WeeklyRead {
            value,
            weakest: if text.is_empty() { None } else { Some(0.5) },
            observation: Observation {
                text: text.to_owned(),
                confidence: 0.75,
                char_confidences: text.chars().map(|_| 0.5).collect(),
                crop_size: (50, 38),
                featureless: false,
            },
        }
    }

    fn text_of(wire: &[i32]) -> String {
        let n = wire[HEADER_LEN - 1] as usize;
        wire[HEADER_LEN..HEADER_LEN + n]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    /// The same vector is decoded in the Kotlin wire test (`GOLDEN_WEEKLY_AP`).
    #[test]
    fn golden_ap_reply() {
        let wire = encode_read(&read(Value::Ap(21), "21"), 1234);
        assert_eq!(
            wire,
            vec![
                0x4657_4B31,
                0,
                21,
                0,
                0x3F40_0000,
                0x3F00_0000,
                1234,
                0,
                2,
                50,
                49,
                2,
                0x3F00_0000,
                0x3F00_0000
            ]
        );
    }

    /// Also decoded in the Kotlin wire test (`GOLDEN_WEEKLY_TEXT`): `赦免の城`.
    #[test]
    fn golden_text_reply() {
        let wire = encode_read(&read(Value::Text, "赦免の城"), 3);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                -1,
                0,
                0x3F40_0000,
                0x3F00_0000,
                3,
                0,
                4,
                0x8D66,
                0x514D,
                0x306E,
                0x57CE,
                4,
                0x3F00_0000,
                0x3F00_0000,
                0x3F00_0000,
                0x3F00_0000
            ]
        );
    }

    /// Also decoded in the Kotlin wire test (`GOLDEN_WEEKLY_UNKNOWN`).
    #[test]
    fn golden_unknown_reply() {
        let wire = encode_read(&read(Value::Unknown(Reason::Format), "05"), 7);
        assert_eq!(
            wire,
            vec![
                MAGIC,
                0,
                -1,
                3,
                0x3F40_0000,
                0x3F00_0000,
                7,
                0,
                2,
                48,
                53,
                2,
                0x3F00_0000,
                0x3F00_0000
            ]
        );
    }

    fn every_reason() -> Vec<Reason> {
        fn after(reason: Option<Reason>) -> Option<Reason> {
            match reason {
                None => Some(Reason::Blank),
                Some(Reason::Blank) => Some(Reason::LowConfidence),
                Some(Reason::LowConfidence) => Some(Reason::Format),
                Some(Reason::Format) => Some(Reason::Range),
                Some(Reason::Range) => Some(Reason::CropSize),
                Some(Reason::CropSize) => None,
            }
        }
        std::iter::successors(after(None), |r| after(Some(*r))).collect()
    }

    fn every_crop() -> Vec<Crop> {
        fn after(crop: Option<Crop>) -> Option<Crop> {
            match crop {
                None => Some(Crop::PanelAp),
                Some(Crop::PanelAp) => Some(Crop::VaultAp),
                Some(Crop::VaultAp) => Some(Crop::Name),
                Some(Crop::Name) => Some(Crop::Spot),
                Some(Crop::Spot) => Some(Crop::KrName),
                Some(Crop::KrName) => Some(Crop::KrSpot),
                Some(Crop::KrSpot) => None,
            }
        }
        std::iter::successors(after(None), |c| after(Some(*c))).collect()
    }

    #[test]
    fn codes_match_the_shared_table() {
        let table = include_str!("wire-codes.txt");
        let mut reasons = Vec::new();
        let mut layout = Vec::new();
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
                "weekly_reason" => &mut reasons,
                "weekly_layout" => &mut layout,
                "weekly_crop" => &mut crops,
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
        for other in [
            super::super::wire::MAGIC,
            super::super::np_wire::MAGIC,
            super::super::skill_wire::MAGIC,
            super::super::turns_wire::MAGIC,
            super::super::bond_wire::MAGIC,
        ] {
            assert_ne!(MAGIC, other);
        }
    }

    #[test]
    fn crop_codes_round_trip_and_others_are_none() {
        for crop in Crop::ALL {
            assert_eq!(crop_of(crop_code(crop)), Some(crop));
        }
        for code in [-1, 6, 99, i32::MIN, i32::MAX] {
            assert_eq!(crop_of(code), None, "{code}");
        }
    }

    #[test]
    fn every_reason_travels_as_unknown_never_as_an_answer() {
        for reason in Reason::ALL {
            let wire = encode_read(&read(Value::Unknown(reason), ""), 0);
            assert_eq!(wire[2], NO_VALUE, "{reason:?}");
            assert_eq!(wire[3], reason_code(reason), "{reason:?}");
            assert_ne!(wire[3], NO_REASON);
            assert_eq!(wire.len(), HEADER_LEN + 1);
            assert_eq!(wire[HEADER_LEN], 0);
            assert_eq!(wire[FLAGS_INDEX], 0);
        }
    }

    #[test]
    fn text_is_bounded_and_micros_saturate() {
        let long = "城".repeat(100);
        let wire = encode_read(&read(Value::Text, &long), u128::MAX);
        assert_eq!(wire[8], MAX_TEXT_CHARS as i32);
        assert_eq!(wire[HEADER_LEN + MAX_TEXT_CHARS], MAX_TEXT_CHARS as i32);
        assert_eq!(wire.len(), HEADER_LEN + 2 * MAX_TEXT_CHARS + 1);
        assert_eq!(wire[6], i32::MAX);
    }

    #[test]
    fn character_confidences_travel_only_when_there_is_one_finite_value_per_character() {
        let mut odd = read(Value::Text, "の城");
        odd.observation.char_confidences = vec![0.9];
        let wire = encode_read(&odd, 0);
        assert_eq!(wire.len(), HEADER_LEN + 2 + 1);
        assert_eq!(wire[HEADER_LEN + 2], 0);
        odd.observation.char_confidences = vec![0.9, f32::NAN];
        assert_eq!(encode_read(&odd, 0)[HEADER_LEN + 2], 0);
        odd.observation.char_confidences = vec![0.25, 0.75];
        let wire = encode_read(&odd, 0);
        assert_eq!(&wire[HEADER_LEN + 2..], &[2, 0x3E80_0000, 0x3F40_0000]);
    }

    #[test]
    fn crop_size_and_error_replies() {
        let wire = encode_unknown(Reason::CropSize);
        assert_eq!(&wire[..4], &[MAGIC, STATUS_READ, -1, 5]);
        assert_eq!(wire.len(), HEADER_LEN + 1);
        let wire = encode_error("no");
        assert_eq!(&wire[..4], &[MAGIC, STATUS_ERROR, -1, NO_REASON]);
        assert_eq!(text_of(&wire), "no");
        assert_eq!(wire.len(), HEADER_LEN + 2 + 1);
        assert_eq!(wire[HEADER_LEN + 2], 0);
        let wire = after_pending_exception(&encode_read(&read(Value::Ap(5), "5"), 1));
        assert_eq!(wire[1], STATUS_ERROR);
        assert!(text_of(&wire).starts_with("a Java exception was pending"));
    }
}
