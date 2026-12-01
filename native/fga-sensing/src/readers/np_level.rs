//! The support NP level reader: from the gray suffix crop the app cuts after the "Lv." it found on
//! a support row (720p) to the Noble Phantasm level 1..=5, or to "unknown" with a reason.
//!
//! The app finds "Lv." by template and cuts the crop; this reader only reads it. The owner's bar
//! is the support score's: never a wrong level. An unknown level sends the row to the existing
//! Tesseract reader, so every rule below only ever turns a level into "unknown".
//!
//! Reading is two steps, as in [`super::support_score`]: [`observe_with`] runs the recogniser and
//! looks at the pixels, [`decide`] is a pure function of that [`Observation`] and an
//! [`NpLevelConfig`], so the evaluation tool can try other floors without running the model again.

use crate::Error;
use crate::backend::Backend;
use crate::ctc::among_digits;
use crate::image::GrayImage;
use crate::readers::among_digits::{Acceptance, AmongDigitsRule};
use crate::readers::support_score::is_featureless;
use crate::recognizer::Recognizer;

pub const MIN_LEVEL: u8 = 1;
pub const MAX_LEVEL: u8 = 5;

/// Why a level is unknown. Closed, so a caller can count the reasons.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Reason {
    /// The recogniser found no text, or the crop has no texture to hold any.
    Blank,
    /// The text, or its digit, is below its confidence floor.
    LowConfidence,
    /// The text is not `Lv.N` (see [`parse`]).
    Format,
    /// The digit is outside 1..=5.
    Range,
    /// The crop is not a size the app cuts ([`CROP_BOUNDS`]).
    CropSize,
}

impl Reason {
    pub const ALL: [Reason; 5] = [
        Reason::Blank,
        Reason::LowConfidence,
        Reason::Format,
        Reason::Range,
        Reason::CropSize,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Reason::Blank => "blank",
            Reason::LowConfidence => "low_confidence",
            Reason::Format => "format",
            Reason::Range => "range",
            Reason::CropSize => "crop_size",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Level {
    Value(u8),
    Unknown(Reason),
}

impl Level {
    pub fn value(self) -> Option<u8> {
        match self {
            Level::Value(value) => Some(value),
            Level::Unknown(_) => None,
        }
    }

    pub fn reason(self) -> Option<Reason> {
        match self {
            Level::Value(_) => None,
            Level::Unknown(reason) => Some(reason),
        }
    }
}

/// The crop sizes (720p, inclusive) the app can cut. The app cuts the suffix region of
/// `SupportNpLayout.suffixRegion` (1440p: the "Lv." match widened by the digit and a 4 px margin,
/// 4 px above and below) from a 720p screen, after a match of the KR template (31x24) or the
/// JP/default one (38x25): unscaled, squeezed to every width down to half (full height), or scaled
/// uniformly by 0.80..=1.10. That gives 28..=63 columns and 23..=32 rows; the bounds keep one
/// pixel of rounding on each side. They are listed in `np_level/crop-size.txt`, which a test here
/// and the Kotlin test of the suffix cut both read, so a new template or scale that leaves them
/// fails on the Kotlin side until both follow.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct CropBounds {
    pub min_width: usize,
    pub max_width: usize,
    pub min_height: usize,
    pub max_height: usize,
}

impl CropBounds {
    pub fn contains(self, (width, height): (usize, usize)) -> bool {
        (self.min_width..=self.max_width).contains(&width)
            && (self.min_height..=self.max_height).contains(&height)
    }
}

pub const CROP_BOUNDS: CropBounds = CropBounds {
    min_width: 27,
    max_width: 64,
    min_height: 22,
    max_height: 33,
};

/// The digit's own confidence. The research measured no wrong level at any floor from 0.5 to 0.98
/// on 1,782 squeezed suffix crops; 0.90 keeps a margin below the 0.915 that the most squeezed KR
/// crops still reach. It refuses three measured crops whose digit is right but weak (0.63, 0.66).
pub const DEFAULT_MIN_DIGIT_CONFIDENCE: f32 = 0.90;

/// The whole text's confidence, chosen by the support score's rule before the counts were read
/// (no wrong read of a valid text on the measured crops, so the lowest correct confidence minus
/// 0.05, rounded down): the lowest correct read on the 1,884 research suffix crops was 0.836, a KR
/// crop squeezed to 0.52 (docs/qa/np-level-engine.md). A margin, not a boundary: it refuses no
/// measured crop, the format and the digit floor do the real work, and the weak character of a
/// correct read is the `v`, not the digit.
pub const DEFAULT_MIN_CONFIDENCE: f64 = 0.78;

#[derive(Debug, Clone, PartialEq)]
pub struct NpLevelConfig {
    /// Minimum confidence of the whole text (the mean over its characters).
    pub min_confidence: f64,
    /// Minimum confidence of the digit, the text's last character.
    pub min_digit_confidence: f32,
    pub crop_bounds: CropBounds,
    /// The second chance for a crop refused for low confidence (see [`decide`]); `None` turns it
    /// off, for the measurement of the floors alone.
    pub among_digits: Option<AmongDigitsRule>,
}

impl Default for NpLevelConfig {
    fn default() -> Self {
        Self {
            min_confidence: DEFAULT_MIN_CONFIDENCE,
            min_digit_confidence: DEFAULT_MIN_DIGIT_CONFIDENCE,
            crop_bounds: CROP_BOUNDS,
            // Owner, 2026-12-01: the engine must read alone. No real crop needed it; it recovered
            // the synthetic crops refused for a weak digit and added no wrong level
            // (docs/qa/engine-digit-recovery.md).
            among_digits: Some(AmongDigitsRule::default()),
        }
    }
}

/// What the recogniser and the pixels said about one crop, before any rule is applied.
#[derive(Debug, Clone, PartialEq)]
pub struct Observation {
    pub text: String,
    pub confidence: f64,
    /// One confidence per character of `text`, in order.
    pub char_confidences: Vec<f32>,
    /// One value per character of `text`: the summed probability of the digit classes at its step
    /// ([`crate::ctc::Decoded::char_digit_sums`]).
    pub char_digit_sums: Vec<f32>,
    /// The confidence of the last character; `None` for an empty text or a confidence list that
    /// does not match the text, which fails the digit floor closed.
    pub digit_confidence: Option<f32>,
    /// Width and height of the crop that was read.
    pub crop_size: (usize, usize),
    /// No texture anywhere in the crop: whatever the model read is noise.
    pub featureless: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct NpLevel {
    pub level: Level,
    /// The digit's confidence among the digit classes; `None` when the text is not `Lv.N` (no
    /// parsed digit to check) or a list does not match the text.
    pub digit_confidence_among_digits: Option<f32>,
    /// Which rule accepted the level; `None` for unknown.
    pub accepted_by: Option<Acceptance>,
    pub observation: Observation,
}

/// The digit of `Lv.N`: `L` and `v` in either case and the dot optional (KR `Lv.` reads as
/// `LV.` on some crops), exactly one ASCII digit, nothing before or after, no space. The digit is
/// returned whatever it is, so that [`decide`] can tell a level out of range from a misread.
pub fn parse(text: &str) -> Option<u8> {
    let mut chars = text.chars();
    if !matches!(chars.next(), Some('L' | 'l')) || !matches!(chars.next(), Some('V' | 'v')) {
        return None;
    }
    let rest = chars.as_str();
    let rest = rest.strip_prefix('.').unwrap_or(rest);
    let mut rest = rest.chars();
    let digit = rest.next()?.to_digit(10)?;
    if rest.next().is_some() {
        return None;
    }
    u8::try_from(digit).ok()
}

/// Reads one crop on a recogniser somebody else holds (the engine's, shared with the support
/// score). A crop outside `config.crop_bounds` is not read: [`decide`] refuses it by size.
pub fn observe_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    config: &NpLevelConfig,
    crop: &GrayImage,
) -> Result<Observation, Error> {
    let crop_size = (crop.width(), crop.height());
    let (text, confidence, char_confidences, char_digit_sums) =
        if config.crop_bounds.contains(crop_size) {
            let decoded = recognizer.recognize(crop, None)?;
            (
                decoded.text,
                decoded.confidence,
                decoded.char_confidences,
                decoded.char_digit_sums,
            )
        } else {
            (String::new(), 0.0, Vec::new(), Vec::new())
        };
    let digit_confidence = digit_confidence(&text, &char_confidences);
    Ok(Observation {
        text,
        confidence,
        char_confidences,
        char_digit_sums,
        digit_confidence,
        crop_size,
        featureless: is_featureless(crop),
    })
}

/// The confidence of the text's last character, or `None` when the list does not have one value
/// per character (the decoder always gives one; anything else fails closed).
fn digit_confidence(text: &str, char_confidences: &[f32]) -> Option<f32> {
    if char_confidences.len() == text.chars().count() {
        char_confidences.last().copied()
    } else {
        None
    }
}

pub fn read_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    config: &NpLevelConfig,
    crop: &GrayImage,
) -> Result<NpLevel, Error> {
    let observation = observe_with(recognizer, config, crop)?;
    Ok(decide(observation, config))
}

/// Applies the rules in a fixed order: size, blank, text confidence, format, range, digit
/// confidence. No lookalike is corrected: a text that is not `Lv.N` is unknown.
///
/// A crop these rules refuse for low confidence, and only for that, is checked once more with
/// [`NpLevelConfig::among_digits`]: the same rules in the same order, the text floor included,
/// except that the digit must pass the among-digits rule in place of the digit floor. The reason
/// of a refused crop is the first pass's.
pub fn decide(observation: Observation, config: &NpLevelConfig) -> NpLevel {
    let floors = level_of(&observation, config, None);
    let (level, accepted_by) = match (floors, config.among_digits.as_ref()) {
        (Level::Unknown(Reason::LowConfidence), Some(rule)) => {
            match level_of(&observation, config, Some(rule)) {
                level @ Level::Value(_) => (level, Some(Acceptance::AmongDigits)),
                Level::Unknown(_) => (floors, None),
            }
        }
        (Level::Unknown(_), _) => (floors, None),
        (level @ Level::Value(_), _) => (level, Some(Acceptance::Floor)),
    };
    // Only a parsed digit has a digit-class sum to divide by: at any other character the sum is a
    // softmax tail and the share would be meaningless (bond.rs and skill_level.rs do the same).
    let digit_confidence_among_digits = match (
        parse(&observation.text),
        observation.digit_confidence,
        digit_sum(&observation),
    ) {
        (Some(_), Some(emitted), Some(sum)) => among_digits(emitted, sum),
        _ => None,
    };
    NpLevel {
        level,
        digit_confidence_among_digits,
        accepted_by,
        observation,
    }
}

/// The digit classes' sum at the text's last character, the digit of `Lv.N`; `None` when the list
/// does not have one value per character (fails closed, as [`Observation::digit_confidence`]).
fn digit_sum(observation: &Observation) -> Option<f32> {
    if observation.char_digit_sums.len() == observation.text.chars().count() {
        observation.char_digit_sums.last().copied()
    } else {
        None
    }
}

/// One pass of the rules: with `recovery`, the among-digits rule takes the digit floor's place.
fn level_of(
    observation: &Observation,
    config: &NpLevelConfig,
    recovery: Option<&AmongDigitsRule>,
) -> Level {
    if !config.crop_bounds.contains(observation.crop_size) {
        return Level::Unknown(Reason::CropSize);
    }
    if observation.text.is_empty() || observation.featureless {
        return Level::Unknown(Reason::Blank);
    }
    // Written so that a NaN confidence fails.
    let text_confident = observation.confidence >= config.min_confidence;
    if !text_confident {
        return Level::Unknown(Reason::LowConfidence);
    }
    let Some(digit) = parse(&observation.text) else {
        return Level::Unknown(Reason::Format);
    };
    if !(MIN_LEVEL..=MAX_LEVEL).contains(&digit) {
        return Level::Unknown(Reason::Range);
    }
    let digit_confident = match recovery {
        None => observation
            .digit_confidence
            .is_some_and(|confidence| confidence >= config.min_digit_confidence),
        Some(rule) => match (observation.digit_confidence, digit_sum(observation)) {
            (Some(emitted), Some(sum)) => rule.accepts_digit(emitted, sum),
            _ => false,
        },
    };
    if !digit_confident {
        return Level::Unknown(Reason::LowConfidence);
    }
    Level::Value(digit)
}

#[cfg(test)]
mod tests;
