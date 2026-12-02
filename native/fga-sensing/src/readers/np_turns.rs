//! The NP type change banner reader: from the gray crop of the banner's remaining-turns digit in a
//! Servant's details dialog (720p) to a number of turns, or to "unknown" with a reason. The banner
//! covers the NP card art for a few turns after a skill that changes the NP type; the app reads its
//! digit only when the card type itself could not be read.
//!
//! The bar is the other readers': never a wrong number. The app reads the banner with this reader
//! alone (issue #811): an unknown number leaves the turns unknown and the banner is checked again
//! the next turn, so every rule below only ever turns a number into "unknown". Most details dialogs show no banner, and the crop then holds part of the NP card art:
//! the rules must refuse it. As in [`super::skill_level`], [`observe_with`] runs the recogniser and
//! [`decide`] is a pure function of that [`Observation`] and an [`NpTurnsConfig`].

use crate::Error;
use crate::backend::Backend;
use crate::image::GrayImage;
use crate::readers::support_score::is_featureless;
use crate::recognizer::Recognizer;

/// The sizes the app cuts (`BattleScreenLocations.servantNpChangeTurnsRegion` in Kotlin, at 720p):
/// KR's region is 26x34 at 1440p, JP's 28x34. Listed in `np_turns/crop-size.txt` too.
pub const CROP_SIZES: [(&str, (usize, usize)); 2] = [("kr", (13, 17)), ("jp", (14, 17))];

/// Pixels a crop may differ from a listed size in each direction: the 1440p region is cut from a
/// 720p frame, so a side can round one pixel either way. Listed in `np_turns/crop-size.txt`.
pub const SIZE_SLACK: usize = 1;

/// The turns a banner can show: one digit, never 0 (a banner leaves when its turns run out).
pub const TURNS: std::ops::RangeInclusive<u8> = 1..=9;

/// The only characters the recogniser may give for this crop.
pub const CHARACTERS: &str = "0123456789";

/// The digit's own confidence. Research (2026-11-30): the 3 committed banner crops read at 0.950 and
/// up, 7 crops without a banner never gave a digit above 0.724, and 100 shifted or scaled copies
/// kept both sides (docs/qa/np-turns-engine.md).
pub const DEFAULT_MIN_DIGIT_CONFIDENCE: f32 = 0.90;

/// Why the number is unknown. Closed, so a caller can count the reasons.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Reason {
    /// The recogniser found no text, or the crop has no texture to hold any.
    Blank,
    /// The digit is below its confidence floor.
    LowConfidence,
    /// The text is not exactly one digit.
    Format,
    /// The digit is 0.
    Range,
    /// The crop is not a size the app cuts.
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
pub enum Turns {
    Value(u8),
    Unknown(Reason),
}

impl Turns {
    pub fn value(self) -> Option<u8> {
        match self {
            Turns::Value(value) => Some(value),
            Turns::Unknown(_) => None,
        }
    }

    pub fn reason(self) -> Option<Reason> {
        match self {
            Turns::Value(_) => None,
            Turns::Unknown(reason) => Some(reason),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct NpTurnsConfig {
    pub min_digit_confidence: f32,
    pub size_slack: usize,
}

impl Default for NpTurnsConfig {
    fn default() -> Self {
        Self {
            min_digit_confidence: DEFAULT_MIN_DIGIT_CONFIDENCE,
            size_slack: SIZE_SLACK,
        }
    }
}

impl NpTurnsConfig {
    pub fn fits(&self, (width, height): (usize, usize)) -> bool {
        CROP_SIZES.iter().any(|(_, (w, h))| {
            width.abs_diff(*w) <= self.size_slack && height.abs_diff(*h) <= self.size_slack
        })
    }
}

/// What the recogniser and the pixels said about one crop, before any rule is applied.
#[derive(Debug, Clone, PartialEq)]
pub struct Observation {
    pub text: String,
    pub confidence: f64,
    /// One confidence per character of `text`, in order.
    pub char_confidences: Vec<f32>,
    pub crop_size: (usize, usize),
    /// No texture anywhere in the crop: whatever the model read is noise.
    pub featureless: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct NpTurns {
    pub turns: Turns,
    /// The digit's confidence; `None` when the text is not one character with one confidence.
    pub digit_confidence: Option<f32>,
    pub observation: Observation,
}

/// Reads one crop on a recogniser somebody else holds (the engine's, shared with the other
/// readers), restricted to [`CHARACTERS`]. A crop that is not a size the app cuts is not read:
/// [`decide`] refuses it by size.
pub fn observe_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    config: &NpTurnsConfig,
    image: &GrayImage,
) -> Result<Observation, Error> {
    let crop_size = (image.width(), image.height());
    let (text, confidence, char_confidences) = if config.fits(crop_size) {
        let allowed = recognizer.allowed_set(CHARACTERS)?;
        let decoded = recognizer.recognize(image, Some(&allowed))?;
        (decoded.text, decoded.confidence, decoded.char_confidences)
    } else {
        (String::new(), 0.0, Vec::new())
    };
    Ok(Observation {
        text,
        confidence,
        char_confidences,
        crop_size,
        featureless: is_featureless(image),
    })
}

pub fn read_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    config: &NpTurnsConfig,
    image: &GrayImage,
) -> Result<NpTurns, Error> {
    let observation = observe_with(recognizer, config, image)?;
    Ok(decide(observation, config))
}

/// Applies the rules in a fixed order: size, blank, format, range, digit confidence. No lookalike
/// is corrected.
pub fn decide(observation: Observation, config: &NpTurnsConfig) -> NpTurns {
    let (turns, digit_confidence) = turns_of(&observation, config);
    NpTurns {
        turns,
        digit_confidence,
        observation,
    }
}

fn turns_of(observation: &Observation, config: &NpTurnsConfig) -> (Turns, Option<f32>) {
    if !config.fits(observation.crop_size) {
        return (Turns::Unknown(Reason::CropSize), None);
    }
    if observation.text.is_empty() || observation.featureless {
        return (Turns::Unknown(Reason::Blank), None);
    }
    let mut chars = observation.text.chars();
    let (Some(digit), None) = (chars.next(), chars.next()) else {
        return (Turns::Unknown(Reason::Format), None);
    };
    if !digit.is_ascii_digit() {
        return (Turns::Unknown(Reason::Format), None);
    }
    let value = digit as u8 - b'0';
    if !TURNS.contains(&value) {
        return (Turns::Unknown(Reason::Range), None);
    }
    let confidence = match observation.char_confidences.as_slice() {
        [c] => Some(*c),
        _ => None,
    };
    // Written so that a missing, NaN or infinite confidence fails.
    if !confidence.is_some_and(|c| c.is_finite() && c >= config.min_digit_confidence) {
        return (Turns::Unknown(Reason::LowConfidence), confidence);
    }
    (Turns::Value(value), confidence)
}

#[cfg(test)]
mod tests;
