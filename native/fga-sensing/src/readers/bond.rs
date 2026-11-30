//! The bond reader: from a gray crop of the battle result's bond screen (720p) to a value, or to
//! "unknown" with a reason. It reads a result column's gain line, `+base(+bonus)`, and the level-up
//! popup's reached level. MAX columns are found by a template in Kotlin and never reach it.
//!
//! The bar is the other readers': never a wrong value. An unknown crop is read by the app's
//! existing Tesseract path for that crop, so every rule below only ever turns a value into
//! "unknown". The app keeps every guard after the read (the column base cross-check, the agreement
//! of two adjacent frames, the four-frame schedule), so a value from here is one more vote those
//! guards check, not a final answer. As in [`super::skill_level`], [`observe_with`] runs the
//! recogniser and [`decide`] is a pure function of that [`Observation`], the [`Crop`] kind and a
//! [`BondConfig`].

use crate::Error;
use crate::backend::Backend;
use crate::image::GrayImage;
use crate::readers::support_score::is_featureless;
use crate::recognizer::Recognizer;

/// The crops the app cuts (`BondLocations` in Kotlin, 720p).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Crop {
    /// A result column's gain line, `gainText(index)`: 430x76 at 1440p.
    Gain,
    /// The level-up popup's reached level, `reachedLevel(arrow)`: 180x110 at 1440p.
    Level,
}

impl Crop {
    pub const ALL: [Crop; 2] = [Crop::Gain, Crop::Level];

    pub fn name(self) -> &'static str {
        match self {
            Crop::Gain => "gain",
            Crop::Level => "level",
        }
    }

    /// The size the app cuts (width, height). Listed in `bond/crop-size.txt` too.
    pub fn size(self) -> (usize, usize) {
        match self {
            Crop::Gain => (215, 38),
            Crop::Level => (90, 55),
        }
    }

    /// The only characters the crop holds: the Tesseract profiles of the app use the same sets.
    pub fn characters(self) -> &'static str {
        match self {
            Crop::Gain => GAIN_CHARACTERS,
            Crop::Level => LEVEL_CHARACTERS,
        }
    }
}

pub const GAIN_CHARACTERS: &str = "+(),0123456789 ";
pub const LEVEL_CHARACTERS: &str = "0123456789";

/// The levels the popup can show, as the app's `confirmedLevel` accepts them.
pub const LEVELS: std::ops::RangeInclusive<u8> = 1..=99;

/// Why a value is unknown. Closed, so a caller can count the reasons.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Reason {
    /// The recogniser found no text, or the crop has no texture to hold any.
    Blank,
    /// The text, or one of its digits, is below its confidence floor.
    LowConfidence,
    /// The text is not what the crop shows (see [`parse_gain`], [`parse_level`]).
    Format,
    /// A number is outside what the field can hold.
    Range,
    /// The crop is not the size the app cuts for its kind.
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
pub enum Value {
    Gain { base: u32, bonus: u32 },
    Level(u8),
    Unknown(Reason),
}

impl Value {
    pub fn reason(self) -> Option<Reason> {
        match self {
            Value::Unknown(reason) => Some(reason),
            _ => None,
        }
    }
}

/// Every digit's own confidence, as the other readers. On the research crops the weakest digit of
/// a right gain read was 0.726 and no gain read was wrong, so the floor sends a few right reads to
/// Tesseract and separates nothing; it is kept at the other readers' value
/// (docs/qa/bond-engine.md).
pub const DEFAULT_MIN_DIGIT_CONFIDENCE: f32 = 0.90;

/// The whole text's confidence: the lowest of a right gain read on the research crops was 0.938.
pub const DEFAULT_MIN_TEXT_CONFIDENCE: f64 = 0.90;

/// Pixels a crop may differ from its kind's size in each direction: the 1440p regions are cut from
/// a 720p frame, so a side can round one pixel either way. Listed in `bond/crop-size.txt`.
pub const SIZE_SLACK: usize = 1;

/// The largest number either side of a gain may hold: the app keeps it in a Kotlin `Int`.
pub const MAX_GAIN: u32 = i32::MAX as u32;

#[derive(Debug, Clone, PartialEq)]
pub struct BondConfig {
    pub min_digit_confidence: f32,
    pub min_text_confidence: f64,
    pub size_slack: usize,
    /// Restricts the recogniser to [`Crop::characters`].
    pub restricted: bool,
}

impl Default for BondConfig {
    fn default() -> Self {
        Self {
            min_digit_confidence: DEFAULT_MIN_DIGIT_CONFIDENCE,
            min_text_confidence: DEFAULT_MIN_TEXT_CONFIDENCE,
            size_slack: SIZE_SLACK,
            // Measured both ways on the research crops (docs/qa/bond-engine.md): the same reads on
            // the real crops and their shifts, fewer format refusals on faded and cut ones; the
            // field holds nothing else, and the app's Tesseract profiles use the same sets.
            restricted: true,
        }
    }
}

impl BondConfig {
    pub fn fits(&self, crop: Crop, (width, height): (usize, usize)) -> bool {
        let (w, h) = crop.size();
        width.abs_diff(w) <= self.size_slack && height.abs_diff(h) <= self.size_slack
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
pub struct BondRead {
    pub value: Value,
    /// The weakest confidence of the value's digits; `None` when there are no digits that could be
    /// checked.
    pub digit_confidence: Option<f32>,
    pub observation: Observation,
}

/// Why a number does not parse.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum NumberError {
    Format,
    Range,
}

/// A number of the gain grammar: plain digits, or groups of three after a first group of one to
/// three, separated by commas (`1,830`). Returns the value.
fn number(chars: &[(usize, char)]) -> Result<u32, NumberError> {
    if chars.is_empty() {
        return Err(NumberError::Format);
    }
    let groups: Vec<&[(usize, char)]> = chars.split(|(_, c)| *c == ',').collect();
    let grouped = groups.len() > 1;
    for (i, group) in groups.iter().enumerate() {
        let size_ok = if !grouped {
            !group.is_empty()
        } else if i == 0 {
            (1..=3).contains(&group.len())
        } else {
            group.len() == 3
        };
        if !size_ok || !group.iter().all(|(_, c)| c.is_ascii_digit()) {
            return Err(NumberError::Format);
        }
    }
    let mut value: u64 = 0;
    for (_, c) in chars.iter().filter(|(_, c)| *c != ',') {
        value = value * 10 + u64::from(*c as u8 - b'0');
        if value > u64::from(MAX_GAIN) {
            return Err(NumberError::Range);
        }
    }
    u32::try_from(value).map_err(|_| NumberError::Range)
}

/// The gain grammar of the app's `parseGain`, `\+?N\(\+?N\)` after whitespace is removed, `N`
/// plain or with thousands separators. Returns the base, the bonus and the positions of their
/// digits in the original text, or the reason it is not a gain.
pub fn parse_gain(text: &str) -> Result<(u32, u32, Vec<usize>), Reason> {
    let kept: Vec<(usize, char)> = text
        .chars()
        .enumerate()
        .filter(|(_, c)| !c.is_whitespace())
        .collect();
    let mut rest: &[(usize, char)] = &kept;
    if let [(_, '+'), tail @ ..] = rest {
        rest = tail;
    }
    let Some(open) = rest.iter().position(|(_, c)| *c == '(') else {
        return Err(Reason::Format);
    };
    let (base_chars, after) = rest.split_at(open);
    let mut inner = &after[1..];
    let [inside @ .., (_, ')')] = inner else {
        return Err(Reason::Format);
    };
    inner = inside;
    if let [(_, '+'), tail @ ..] = inner {
        inner = tail;
    }
    let to_reason = |e| match e {
        NumberError::Format => Reason::Format,
        NumberError::Range => Reason::Range,
    };
    // Format first on both sides, so a malformed bonus is never reported as a base out of range.
    let base = number(base_chars);
    let bonus = number(inner);
    if base == Err(NumberError::Format) || bonus == Err(NumberError::Format) {
        return Err(Reason::Format);
    }
    let base = base.map_err(to_reason)?;
    let bonus = bonus.map_err(to_reason)?;
    let digits = base_chars
        .iter()
        .chain(inner.iter())
        .filter(|(_, c)| c.is_ascii_digit())
        .map(|(i, _)| *i)
        .collect();
    Ok((base, bonus, digits))
}

/// A reached level: one or two ASCII digits and nothing else, no leading zero, in [`LEVELS`].
pub fn parse_level(text: &str) -> Result<(u8, Vec<usize>), Reason> {
    let chars: Vec<char> = text.chars().collect();
    if chars.is_empty()
        || chars.len() > 2
        || !chars.iter().all(char::is_ascii_digit)
        || (chars.len() == 2 && chars[0] == '0')
    {
        return Err(Reason::Format);
    }
    let value = chars.iter().fold(0u8, |v, c| v * 10 + (*c as u8 - b'0'));
    if !LEVELS.contains(&value) {
        return Err(Reason::Range);
    }
    Ok((value, (0..chars.len()).collect()))
}

/// Reads one crop on a recogniser somebody else holds (the engine's, shared with the other
/// readers). A crop that is not its kind's size is not read: [`decide`] refuses it by size.
pub fn observe_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    crop: Crop,
    config: &BondConfig,
    image: &GrayImage,
) -> Result<Observation, Error> {
    let crop_size = (image.width(), image.height());
    let (text, confidence, char_confidences) = if config.fits(crop, crop_size) {
        let allowed = if config.restricted {
            Some(recognizer.allowed_set(crop.characters())?)
        } else {
            None
        };
        let decoded = recognizer.recognize(image, allowed.as_ref())?;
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
    crop: Crop,
    config: &BondConfig,
    image: &GrayImage,
) -> Result<BondRead, Error> {
    let observation = observe_with(recognizer, crop, config, image)?;
    Ok(decide(observation, crop, config))
}

/// Applies the rules in a fixed order: size, blank, text confidence, format, range, digit
/// confidence. No lookalike is corrected.
pub fn decide(observation: Observation, crop: Crop, config: &BondConfig) -> BondRead {
    let (value, digit_confidence) = value_of(&observation, crop, config);
    BondRead {
        value,
        digit_confidence,
        observation,
    }
}

fn value_of(observation: &Observation, crop: Crop, config: &BondConfig) -> (Value, Option<f32>) {
    if !config.fits(crop, observation.crop_size) {
        return (Value::Unknown(Reason::CropSize), None);
    }
    if observation.text.trim().is_empty() || observation.featureless {
        return (Value::Unknown(Reason::Blank), None);
    }
    // Written so that a NaN confidence fails.
    let text_confident = observation.confidence >= config.min_text_confidence;
    if !text_confident {
        return (Value::Unknown(Reason::LowConfidence), None);
    }
    let parsed = match crop {
        Crop::Gain => parse_gain(&observation.text)
            .map(|(base, bonus, digits)| (Value::Gain { base, bonus }, digits)),
        Crop::Level => {
            parse_level(&observation.text).map(|(level, digits)| (Value::Level(level), digits))
        }
    };
    let (value, digits) = match parsed {
        Ok(parsed) => parsed,
        Err(reason) => return (Value::Unknown(reason), None),
    };
    let weakest = digit_confidence(&observation.text, &observation.char_confidences, &digits);
    if !weakest.is_some_and(|c| c >= config.min_digit_confidence) {
        return (Value::Unknown(Reason::LowConfidence), weakest);
    }
    (value, weakest)
}

/// The weakest confidence of the characters at `digits`, or `None` when the confidence list does
/// not have one value per character of `text` (the decoder always gives one; anything else fails
/// closed), there are no digits, or a confidence is NaN (`f32::min` would skip it).
fn digit_confidence(text: &str, char_confidences: &[f32], digits: &[usize]) -> Option<f32> {
    if char_confidences.len() != text.chars().count() || digits.is_empty() {
        return None;
    }
    let mut weakest = f32::INFINITY;
    for &i in digits {
        let c = *char_confidences.get(i)?;
        if c.is_nan() {
            return None;
        }
        weakest = weakest.min(c);
    }
    Some(weakest)
}

#[cfg(test)]
mod tests;
