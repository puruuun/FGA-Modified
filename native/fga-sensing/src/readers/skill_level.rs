//! The skill level reader: from a gray crop of the skill enhance screens (720p) to a level, or to
//! "unknown" with a reason. It reads the enhance dialog's current and next level (skill and append
//! mode) and the skill panel's `Lv. N/10`; the append panel is read by a template matcher in Kotlin.
//!
//! The bar is the other readers': never a wrong level. An unknown level sends the crop to the
//! existing Tesseract read of the app, so every rule below only ever turns a level into "unknown".
//! As in [`super::np_level`], [`observe_with`] runs the recogniser and [`decide`] is a pure function
//! of that [`Observation`], the [`Crop`] kind and a [`SkillLevelConfig`].

use crate::Error;
use crate::backend::Backend;
use crate::image::GrayImage;
use crate::readers::among_digits::{Acceptance, AmongDigitsRule, weakest_among_digits};
use crate::readers::support_score::is_featureless;
use crate::recognizer::Recognizer;

/// The crops the app cuts, each at one size (`SkillLevelLocations` in Kotlin, 720p).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Crop {
    /// The enhance dialog's current level, skill mode.
    SkillCurrent,
    /// The enhance dialog's next level, skill mode.
    SkillNext,
    /// The enhance dialog's current level, append mode.
    AppendCurrent,
    /// The enhance dialog's next level, append mode.
    AppendNext,
    /// A skill's level on the skill panel, `Lv. N/10`.
    SkillPanel,
}

impl Crop {
    pub const ALL: [Crop; 5] = [
        Crop::SkillCurrent,
        Crop::SkillNext,
        Crop::AppendCurrent,
        Crop::AppendNext,
        Crop::SkillPanel,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Crop::SkillCurrent => "skill_current",
            Crop::SkillNext => "skill_next",
            Crop::AppendCurrent => "append_current",
            Crop::AppendNext => "append_next",
            Crop::SkillPanel => "skill_panel",
        }
    }

    /// The size the app cuts (width, height). Listed in `skill_level/crop-size.txt` too.
    pub fn size(self) -> (usize, usize) {
        match self {
            Crop::SkillCurrent => (52, 60),
            Crop::SkillNext => (82, 60),
            Crop::AppendCurrent => (32, 60),
            Crop::AppendNext => (96, 68),
            Crop::SkillPanel => (145, 34),
        }
    }

    /// The levels this crop can show. A current level of 0 is a level: the app's visible-zero
    /// guard (an append that is not unlocked yet) acts on it.
    pub fn levels(self) -> std::ops::RangeInclusive<u8> {
        match self {
            Crop::SkillCurrent | Crop::AppendCurrent => 0..=9,
            Crop::SkillNext | Crop::AppendNext | Crop::SkillPanel => 1..=10,
        }
    }

    fn is_panel(self) -> bool {
        self == Crop::SkillPanel
    }
}

/// Why a level is unknown. Closed, so a caller can count the reasons.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Reason {
    /// The recogniser found no text, or the crop has no texture to hold any.
    Blank,
    /// A level digit, or the panel text, is below its confidence floor.
    LowConfidence,
    /// The text is not what the crop shows (see [`parse_dialog`], [`parse_panel`]).
    Format,
    /// The number is outside [`Crop::levels`].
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

/// Every level digit's own confidence, on the dialog and the panel (the owner's design, 2026-11-30).
/// The weakest digit of a right read on the 1,991 measured crops was 0.979; one right `9` at 0.897
/// is refused by it (docs/qa/skill-level-engine.md).
pub const DEFAULT_MIN_DIGIT_CONFIDENCE: f32 = 0.90;

/// The panel text's confidence: `Lv.` and `/10` are read too, and a text the model is unsure of as
/// a whole is not trusted for its digits (the owner's design, 2026-11-30).
pub const DEFAULT_MIN_PANEL_CONFIDENCE: f64 = 0.85;

/// Pixels a crop may differ from its kind's size in each direction: the 1440p regions are cut from
/// a 720p frame, so a side can round one pixel either way. Listed in `skill_level/crop-size.txt`.
pub const SIZE_SLACK: usize = 1;

#[derive(Debug, Clone, PartialEq)]
pub struct SkillLevelConfig {
    pub min_digit_confidence: f32,
    pub min_panel_confidence: f64,
    pub size_slack: usize,
    /// Reads the four dialog crops with the recogniser restricted to [`DIALOG_CHARACTERS`]; the panel
    /// is always read free, since `Lv.` and `/10` are part of its grammar.
    pub dialog_digits_only: bool,
    /// The second chance for a crop refused for low confidence (see [`decide`]); `None` turns it
    /// off, for the measurement of the floors alone.
    pub among_digits: Option<AmongDigitsRule>,
}

/// The only characters a dialog crop holds.
pub const DIALOG_CHARACTERS: &str = "0123456789";

impl Default for SkillLevelConfig {
    fn default() -> Self {
        Self {
            min_digit_confidence: DEFAULT_MIN_DIGIT_CONFIDENCE,
            min_panel_confidence: DEFAULT_MIN_PANEL_CONFIDENCE,
            size_slack: SIZE_SLACK,
            // Planner decision, 2026-11-30: KR next-level crops pick up background glyphs when read
            // free (`7叶`, `7人`, a tablet `2X` with X at 0.49) while the digit reads at 0.99. With the
            // digit set the range rules keep a fusion out: two digits are out of range everywhere but
            // a next of 10, which needs a true next of 1, and a next of 1 cannot occur. Research with
            // the digit set: 1,341 of 1,342 right, 1 unknown, 0 wrong.
            dialog_digits_only: true,
            // Owner, 2026-12-01: the engine must read alone. No real crop needed it; it recovered
            // synthetic crops refused for a weak digit and added no wrong level
            // (docs/qa/engine-digit-recovery.md).
            among_digits: Some(AmongDigitsRule::default()),
        }
    }
}

impl SkillLevelConfig {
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
    /// One value per character of `text`: the summed probability of the digit classes at its step
    /// ([`crate::ctc::Decoded::char_digit_sums`]).
    pub char_digit_sums: Vec<f32>,
    pub crop_size: (usize, usize),
    /// No texture anywhere in the crop: whatever the model read is noise.
    pub featureless: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct SkillLevel {
    pub level: Level,
    /// The weakest confidence of the level's digits; `None` when the text has no level digits that
    /// could be checked.
    pub digit_confidence: Option<f32>,
    /// The weakest of the same digits' confidences among the digit classes; `None` as above.
    pub digit_confidence_among_digits: Option<f32>,
    /// Which rule accepted the level; `None` for unknown.
    pub accepted_by: Option<Acceptance>,
    pub observation: Observation,
}

/// A dialog text: one or two ASCII digits and nothing else, no space, no leading zero on two
/// digits (the dialog shows `5`, never `05`). Returns the number and the character positions of
/// its digits.
pub fn parse_dialog(text: &str) -> Option<(u8, Vec<usize>)> {
    let chars: Vec<char> = text.chars().collect();
    let digits: Option<Vec<u32>> = chars.iter().map(|c| c.to_digit(10)).collect();
    let digits = digits.filter(|d| !d.is_empty() && d.len() <= 2)?;
    if !chars.iter().all(char::is_ascii_digit) || (digits.len() == 2 && digits.first() == Some(&0))
    {
        return None;
    }
    let value = digits.iter().fold(0u32, |v, d| v * 10 + d);
    Some((u8::try_from(value).ok()?, (0..chars.len()).collect()))
}

/// A panel text, the app's grammar `(?:Lv[.]?)?(10|[1-9])/10` with `Lv` in any case, after
/// whitespace is removed. Returns the level and the positions of its digits in the original text.
pub fn parse_panel(text: &str) -> Option<(u8, Vec<usize>)> {
    let kept: Vec<(usize, char)> = text
        .chars()
        .enumerate()
        .filter(|(_, c)| !c.is_whitespace())
        .collect();
    let mut rest: &[(usize, char)] = &kept;
    if let [(_, l), (_, v), tail @ ..] = rest
        && l.eq_ignore_ascii_case(&'L')
        && v.eq_ignore_ascii_case(&'V')
    {
        rest = tail;
        if let [(_, '.'), tail @ ..] = rest {
            rest = tail;
        }
    }
    let (level, digits, rest) = match rest {
        [(a, '1'), (b, '0'), tail @ ..] => (10u8, vec![*a, *b], tail),
        [(a, c), tail @ ..] if ('1'..='9').contains(c) => (*c as u8 - b'0', vec![*a], tail),
        _ => return None,
    };
    match rest {
        [(_, '/'), (_, '1'), (_, '0')] => Some((level, digits)),
        _ => None,
    }
}

/// Reads one crop on a recogniser somebody else holds (the engine's, shared with the support
/// readers). A crop that is not its kind's size is not read: [`decide`] refuses it by size.
pub fn observe_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    crop: Crop,
    config: &SkillLevelConfig,
    image: &GrayImage,
) -> Result<Observation, Error> {
    let crop_size = (image.width(), image.height());
    let (text, confidence, char_confidences, char_digit_sums) = if config.fits(crop, crop_size) {
        let allowed = if config.dialog_digits_only && !crop.is_panel() {
            Some(recognizer.allowed_set(DIALOG_CHARACTERS)?)
        } else {
            None
        };
        let decoded = recognizer.recognize(image, allowed.as_ref())?;
        (
            decoded.text,
            decoded.confidence,
            decoded.char_confidences,
            decoded.char_digit_sums,
        )
    } else {
        (String::new(), 0.0, Vec::new(), Vec::new())
    };
    Ok(Observation {
        text,
        confidence,
        char_confidences,
        char_digit_sums,
        crop_size,
        featureless: is_featureless(image),
    })
}

pub fn read_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    crop: Crop,
    config: &SkillLevelConfig,
    image: &GrayImage,
) -> Result<SkillLevel, Error> {
    let observation = observe_with(recognizer, crop, config, image)?;
    Ok(decide(observation, crop, config))
}

/// Applies the rules in a fixed order: size, blank, panel text confidence, format, range, digit
/// confidence. No lookalike is corrected; only the recogniser's characters on the dialog are
/// restricted ([`SkillLevelConfig::dialog_digits_only`]).
///
/// A crop these rules refuse for low confidence, and only for that, is checked once more with
/// [`SkillLevelConfig::among_digits`]: the same rules in the same order, the panel's text floor
/// included, except that every level digit must pass the among-digits rule in place of the digit
/// floor. The reason of a refused crop is the first pass's.
pub fn decide(observation: Observation, crop: Crop, config: &SkillLevelConfig) -> SkillLevel {
    let floors = level_of(&observation, crop, config, None);
    let (step, accepted_by) = match (floors.level, config.among_digits.as_ref()) {
        (Level::Unknown(Reason::LowConfidence), Some(rule)) => {
            let second = level_of(&observation, crop, config, Some(rule));
            if matches!(second.level, Level::Value(_)) {
                (second, Some(Acceptance::AmongDigits))
            } else {
                let step = Step {
                    level: floors.level,
                    digit_confidence: floors.digit_confidence.or(second.digit_confidence),
                    among_digits: floors.among_digits.or(second.among_digits),
                };
                (step, None)
            }
        }
        (Level::Unknown(_), _) => (floors, None),
        _ => (floors, Some(Acceptance::Floor)),
    };
    SkillLevel {
        level: step.level,
        digit_confidence: step.digit_confidence,
        digit_confidence_among_digits: step.among_digits,
        accepted_by,
        observation,
    }
}

struct Step {
    level: Level,
    digit_confidence: Option<f32>,
    among_digits: Option<f32>,
}

impl Step {
    fn unknown(reason: Reason) -> Self {
        Self {
            level: Level::Unknown(reason),
            digit_confidence: None,
            among_digits: None,
        }
    }
}

/// One pass of the rules: with `recovery`, the among-digits rule takes the digit floor's place.
fn level_of(
    observation: &Observation,
    crop: Crop,
    config: &SkillLevelConfig,
    recovery: Option<&AmongDigitsRule>,
) -> Step {
    if !config.fits(crop, observation.crop_size) {
        return Step::unknown(Reason::CropSize);
    }
    if observation.text.is_empty() || observation.featureless {
        return Step::unknown(Reason::Blank);
    }
    if crop.is_panel() {
        // Written so that a NaN or infinite confidence fails.
        let text_confident = observation.confidence.is_finite()
            && observation.confidence >= config.min_panel_confidence;
        if !text_confident {
            return Step::unknown(Reason::LowConfidence);
        }
    }
    let parsed = if crop.is_panel() {
        parse_panel(&observation.text)
    } else {
        parse_dialog(&observation.text)
    };
    let Some((value, digits)) = parsed else {
        return Step::unknown(Reason::Format);
    };
    if !crop.levels().contains(&value) {
        return Step::unknown(Reason::Range);
    }
    let weakest = digit_confidence(&observation.text, &observation.char_confidences, &digits);
    let among = weakest_among_digits(
        &observation.text,
        &observation.char_confidences,
        &observation.char_digit_sums,
        &digits,
    );
    let digits_confident = match recovery {
        None => weakest.is_some_and(|c| c >= config.min_digit_confidence),
        Some(rule) => rule.accepts(
            &observation.text,
            &observation.char_confidences,
            &observation.char_digit_sums,
            &digits,
        ),
    };
    let level = if digits_confident {
        Level::Value(value)
    } else {
        Level::Unknown(Reason::LowConfidence)
    };
    Step {
        level,
        digit_confidence: weakest,
        among_digits: among,
    }
}

/// The weakest confidence of the characters at `digits`, or `None` when the confidence list does
/// not have one value per character of `text` (the decoder always gives one; anything else fails
/// closed) or a confidence is not finite.
fn digit_confidence(text: &str, char_confidences: &[f32], digits: &[usize]) -> Option<f32> {
    if char_confidences.len() != text.chars().count() || digits.is_empty() {
        return None;
    }
    let mut weakest = f32::INFINITY;
    for &i in digits {
        let c = *char_confidences.get(i)?;
        if !c.is_finite() {
            return None;
        }
        weakest = weakest.min(c);
    }
    Some(weakest)
}

#[cfg(test)]
mod tests;
