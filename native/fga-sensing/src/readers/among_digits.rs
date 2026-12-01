//! The among-digits rule: a second chance for a digit that a reader's own digit floor refused,
//! decided from the same model output, with no second read.
//!
//! The owner's direction (2026-12-01) is that every reader must work with the engine alone, without
//! counting on Tesseract to read what the engine refuses, and without slowing farming down with
//! extra reads. On the real crops the engine refused, the digit was right and the probability it
//! lacked had gone to the CTC blank, not to another digit (the second digit candidate was 0.000 to
//! 0.001). A digit's confidence among the digit classes ([`crate::ctc::among_digits`]) leaves the
//! blank's share out and keeps the competition between digits, which is what a misread is.
//!
//! The rule accepts a digit when that confidence is at least [`DEFAULT_MIN_AMONG_DIGITS`] and its
//! own probability is at least [`DEFAULT_MIN_EMITTED`] (a digit the model mostly did not see stays
//! refused). Readers apply it only to a crop their floors refused for low confidence, and only after
//! every other rule (format, range, truncation) has passed again; see each reader. It is used by the
//! bond, NP level and skill level readers. The NP change turns reader does not use it (the crops
//! without a banner are told apart from the banners by the digit's confidence alone, and the rule
//! gave 4 wrong turns there at 0.90), nor does the support score reader (no crop needed it).
//! Measurements: docs/qa/engine-digit-recovery.md.

use crate::ctc::among_digits;

/// The lowest confidence among the digit classes the rule accepts. At 0.90 the research found one
/// wrong read on the harsh shifted bond crops; at 0.95 and 0.98 none on any set.
pub const DEFAULT_MIN_AMONG_DIGITS: f32 = 0.95;

/// The lowest probability of the digit itself the rule accepts.
pub const DEFAULT_MIN_EMITTED: f32 = 0.5;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct AmongDigitsRule {
    pub min_among_digits: f32,
    pub min_emitted: f32,
}

impl Default for AmongDigitsRule {
    fn default() -> Self {
        Self {
            min_among_digits: DEFAULT_MIN_AMONG_DIGITS,
            min_emitted: DEFAULT_MIN_EMITTED,
        }
    }
}

/// Which rule let a value through: the reader's own floors, or the among-digits rule after the
/// floors refused it for low confidence.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Acceptance {
    Floor,
    AmongDigits,
}

impl Acceptance {
    pub fn name(self) -> &'static str {
        match self {
            Acceptance::Floor => "floor",
            Acceptance::AmongDigits => "among_digits",
        }
    }
}

impl AmongDigitsRule {
    /// Every character at `digits` reaches both floors. False when a list does not have one value
    /// per character of `text`, there are no digits, or a value is NaN.
    pub fn accepts(
        &self,
        text: &str,
        char_confidences: &[f32],
        char_digit_sums: &[f32],
        digits: &[usize],
    ) -> bool {
        if !lists_fit(text, char_confidences, char_digit_sums) || digits.is_empty() {
            return false;
        }
        digits.iter().all(|&i| {
            let (Some(&emitted), Some(&sum)) = (char_confidences.get(i), char_digit_sums.get(i))
            else {
                return false;
            };
            self.accepts_digit(emitted, sum)
        })
    }

    /// One digit, from its own probability and the digit classes' sum at its step.
    pub fn accepts_digit(&self, emitted: f32, digit_sum: f32) -> bool {
        // Written so that a NaN fails.
        emitted >= self.min_emitted
            && among_digits(emitted, digit_sum).is_some_and(|share| share >= self.min_among_digits)
    }
}

/// The weakest confidence among the digit classes of the characters at `digits`, for the log; `None`
/// when a list does not have one value per character of `text`, there are no digits, or a value
/// cannot be computed.
pub fn weakest_among_digits(
    text: &str,
    char_confidences: &[f32],
    char_digit_sums: &[f32],
    digits: &[usize],
) -> Option<f32> {
    if !lists_fit(text, char_confidences, char_digit_sums) || digits.is_empty() {
        return None;
    }
    let mut weakest = f32::INFINITY;
    for &i in digits {
        let share = among_digits(*char_confidences.get(i)?, *char_digit_sums.get(i)?)?;
        weakest = weakest.min(share);
    }
    Some(weakest)
}

fn lists_fit(text: &str, char_confidences: &[f32], char_digit_sums: &[f32]) -> bool {
    let n = text.chars().count();
    char_confidences.len() == n && char_digit_sums.len() == n
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_defaults() {
        assert_eq!(DEFAULT_MIN_AMONG_DIGITS, 0.95);
        assert_eq!(DEFAULT_MIN_EMITTED, 0.5);
        assert_eq!(
            AmongDigitsRule::default(),
            AmongDigitsRule {
                min_among_digits: 0.95,
                min_emitted: 0.5
            }
        );
        assert_eq!(Acceptance::Floor.name(), "floor");
        assert_eq!(Acceptance::AmongDigits.name(), "among_digits");
    }

    #[test]
    fn a_digit_whose_missing_mass_went_to_the_blank_is_accepted() {
        let rule = AmongDigitsRule::default();
        // The research's JP gain digit: 0.7264 with every digit class summing to 0.7264.
        assert!(rule.accepts("4", &[0.7264], &[0.7264], &[0]));
        // The research's KR level 7: 0.8793 of 0.8826.
        assert!(rule.accepts("7", &[0.8793], &[0.8826], &[0]));
    }

    #[test]
    fn the_among_digits_floor_at_and_below() {
        let rule = AmongDigitsRule::default();
        assert!(rule.accepts("4", &[0.95], &[1.0], &[0]));
        assert!(!rule.accepts("4", &[0.9499], &[1.0], &[0]));
        // 0.6 of 0.64 is 0.9375: another digit holds the rest.
        assert!(!rule.accepts("4", &[0.6], &[0.64], &[0]));
    }

    #[test]
    fn the_emitted_floor_at_and_below() {
        let rule = AmongDigitsRule::default();
        assert!(rule.accepts("4", &[0.5], &[0.5], &[0]));
        assert!(!rule.accepts("4", &[0.4999], &[0.4999], &[0]));
    }

    #[test]
    fn every_digit_must_pass() {
        let rule = AmongDigitsRule::default();
        let text = "+12(3)";
        let confidences = [0.3, 0.99, 0.7, 0.2, 0.9, 0.2];
        let sums = [0.0, 0.99, 0.7, 0.0, 0.9, 0.0];
        assert!(rule.accepts(text, &confidences, &sums, &[1, 2, 4]));
        let mut weak = sums;
        weak[4] = 1.0;
        assert!(!rule.accepts(text, &confidences, &weak, &[1, 2, 4]));
        assert_eq!(
            weakest_among_digits(text, &confidences, &weak, &[1, 2, 4]),
            Some(0.9)
        );
    }

    #[test]
    fn mismatched_lists_nan_and_no_digits_fail_closed() {
        let rule = AmongDigitsRule::default();
        assert!(!rule.accepts("44", &[0.9], &[0.9, 0.9], &[0, 1]));
        assert!(!rule.accepts("44", &[0.9, 0.9], &[0.9], &[0, 1]));
        assert!(!rule.accepts("4", &[0.9], &[0.9], &[]));
        assert!(!rule.accepts("4", &[f32::NAN], &[0.9], &[0]));
        assert!(!rule.accepts("4", &[0.9], &[f32::NAN], &[0]));
        assert!(!rule.accepts("4", &[0.9], &[0.0], &[0]));
        assert!(!rule.accepts("4", &[0.9], &[0.9], &[1]));
        assert_eq!(weakest_among_digits("44", &[0.9], &[0.9], &[0]), None);
        assert_eq!(weakest_among_digits("4", &[0.9], &[0.9], &[]), None);
        assert_eq!(weakest_among_digits("4", &[0.9], &[0.0], &[0]), None);
    }
}
