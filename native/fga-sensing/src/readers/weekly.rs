//! The weekly route reader: from a gray crop of the quest list (720p) to an AP cost, or to the text
//! of a quest name or spot ribbon, or to "unknown" with a reason. It reads the AP of a free quest
//! panel and of a Chaldea Gate vault panel, and the quest name band and the enlarged spot ribbon as
//! the app cuts them: JP on the engine's own recogniser, KR on the Korean recogniser the engine
//! loads for a KR weekly route ([`Crop::is_korean`]; issue #795).
//!
//! AP is decided here, with the other readers' bar: never a wrong number. A name or a spot is only
//! read here: the text and its confidences go back to the app, which maps them onto its catalogue
//! of quest and spot names and accepts the result only under its own rule; an unmatched text gives
//! no value. A vault panel's name is only logged, so its text goes back as it is. As in [`super::skill_level`], [`observe_with`] runs the
//! recogniser and [`decide`] is a pure function of that [`Observation`], the [`Crop`] kind and a
//! [`WeeklyConfig`].

use crate::Error;
use crate::backend::Backend;
use crate::charset::{BLANK, CharacterList};
use crate::ctc::{CANDIDATES, Candidate};
use crate::image::GrayImage;
use crate::readers::support_score::is_featureless;
use crate::recognizer::Recognizer;

/// The crops the app cuts (`QuestPanelLocations`, `QuestPanelAnchor` and `WeeklyVaultAnchor` in
/// Kotlin, 720p).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Crop {
    /// A free quest panel's AP, `QuestPanelAnchor.ap`: 100x76 at 1440p.
    PanelAp,
    /// A Chaldea Gate vault panel's AP, `WeeklyVaultAnchor.ap`: 70x60 at 1440p.
    VaultAp,
    /// A JP free quest panel's name, the ink bounds inside `QuestPanelAnchor.name` (694x60 at 1440p).
    Name,
    /// The JP enlarged spot ribbon, the ink bounds inside `QuestPanelLocations.enlargedSpotName`
    /// (700x64 at 1440p).
    Spot,
    /// A KR free quest panel's name, cut as [`Crop::Name`]; read by the Korean recogniser.
    KrName,
    /// The KR enlarged spot ribbon, cut as [`Crop::Spot`]; read by the Korean recogniser.
    KrSpot,
    /// A JP Chaldea Gate vault panel's name, the ink bounds inside `WeeklyVaultAnchor.name`
    /// (660x56 at 1440p). The app only logs its text.
    VaultName,
    /// A KR vault panel's name, cut as [`Crop::VaultName`]; read by the Korean recogniser.
    KrVaultName,
}

impl Crop {
    pub const ALL: [Crop; 8] = [
        Crop::PanelAp,
        Crop::VaultAp,
        Crop::Name,
        Crop::Spot,
        Crop::KrName,
        Crop::KrSpot,
        Crop::VaultName,
        Crop::KrVaultName,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Crop::PanelAp => "panel_ap",
            Crop::VaultAp => "vault_ap",
            Crop::Name => "name",
            Crop::Spot => "spot",
            Crop::KrName => "kr_name",
            Crop::KrSpot => "kr_spot",
            Crop::VaultName => "vault_name",
            Crop::KrVaultName => "kr_vault_name",
        }
    }

    pub fn is_ap(self) -> bool {
        matches!(self, Crop::PanelAp | Crop::VaultAp)
    }

    /// Read by the Korean recogniser, not by the engine's PP-OCRv6 one: PP-OCRv6 has no Hangul.
    /// The reading itself is the same as for the JP kind it mirrors.
    pub fn is_korean(self) -> bool {
        matches!(self, Crop::KrName | Crop::KrSpot | Crop::KrVaultName)
    }

    /// For an AP crop, the size the app cuts; for a text crop, the band it is cut from, which
    /// bounds the ink crop. Listed in `weekly/crop-size.txt` too.
    pub fn size(self) -> (usize, usize) {
        match self {
            Crop::PanelAp => (50, 38),
            Crop::VaultAp => (35, 30),
            Crop::Name | Crop::KrName => (320, 30),
            Crop::Spot | Crop::KrSpot => (350, 32),
            Crop::VaultName | Crop::KrVaultName => (330, 28),
        }
    }
}

/// The only characters an AP crop holds.
pub const AP_CHARACTERS: &str = "0123456789";

/// The costs a panel can show: 1 to 99, anything else is refused as a range or format error.
pub const AP_VALUES: std::ops::RangeInclusive<u8> = 1..=99;

/// Every AP digit's own confidence and the AP text's, as the other readers. On the research
/// crops the weakest digit of a right AP read was 0.938 (shifted copies) and no read was wrong
/// (docs/qa/weekly-engine.md).
pub const DEFAULT_MIN_DIGIT_CONFIDENCE: f32 = 0.90;
pub const DEFAULT_MIN_TEXT_CONFIDENCE: f64 = 0.90;

/// Pixels an AP crop may differ from its kind's size in each direction, and a text crop may
/// exceed its band: the 1440p regions are cut from a 720p frame. Listed in `weekly/crop-size.txt`.
pub const SIZE_SLACK: usize = 1;

/// How far from 1 the softmax row of a read name or spot character may sum. The app bounds every
/// class it is not sent by 1 minus the candidates it is sent, which holds only for a probability
/// distribution, so a row that is not one (a value below 0 or above 1, or a sum off by more than
/// float rounding) is refused as an error rather than weighed (issue #803). Measured on every
/// weekly crop of both models: the largest deviation and value are in docs/qa/weekly-engine.md.
pub const MAX_STEP_SUM_DEVIATION: f32 = 1e-3;

/// The smallest ink crop a text read takes: below it there is no glyph to read.
pub const MIN_TEXT_SIDE: usize = 4;

/// Why there is no value. Closed, so a caller can count the reasons.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Reason {
    /// The recogniser found no text, or the crop has no texture to hold any.
    Blank,
    /// An AP text or one of its digits is below its confidence floor.
    LowConfidence,
    /// An AP text is not one or two digits without a leading zero.
    Format,
    /// An AP is 0.
    Range,
    /// The crop is not a size the app cuts for its kind.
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
    /// An AP cost.
    Ap(u8),
    /// A name or spot text, in [`Observation::text`], for the app to match.
    Text,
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

#[derive(Debug, Clone, PartialEq)]
pub struct WeeklyConfig {
    pub min_digit_confidence: f32,
    pub min_text_confidence: f64,
    pub size_slack: usize,
    /// How far from 1 the softmax row of a name or spot character may sum (issue #803).
    pub max_step_sum_deviation: f32,
}

impl Default for WeeklyConfig {
    fn default() -> Self {
        Self {
            min_digit_confidence: DEFAULT_MIN_DIGIT_CONFIDENCE,
            min_text_confidence: DEFAULT_MIN_TEXT_CONFIDENCE,
            size_slack: SIZE_SLACK,
            max_step_sum_deviation: MAX_STEP_SUM_DEVIATION,
        }
    }
}

impl WeeklyConfig {
    pub fn fits(&self, crop: Crop, (width, height): (usize, usize)) -> bool {
        let (w, h) = crop.size();
        if crop.is_ap() {
            width.abs_diff(w) <= self.size_slack && height.abs_diff(h) <= self.size_slack
        } else {
            (MIN_TEXT_SIDE..=w + self.size_slack).contains(&width)
                && (MIN_TEXT_SIDE..=h + self.size_slack).contains(&height)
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
    /// For a name or spot crop, one entry per character of `text`: the three most probable
    /// classes at the step it came from ([`crate::ctc::Decoded::char_candidates`]), the first being
    /// the character itself. Empty for an AP crop, which the app decides from the value alone.
    pub char_candidates: Vec<[TextCandidate; CANDIDATES]>,
    pub crop_size: (usize, usize),
    /// No texture anywhere in the crop: whatever the model read is noise.
    pub featureless: bool,
}

/// What a candidate class is, as the app compares it with its catalogue.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CandidateSymbol {
    /// The CTC blank: a candidate that the step emits nothing.
    Blank,
    /// A class whose text is this one character.
    Char(char),
    /// A class whose text is not exactly one character (the model lists allow it; neither of the
    /// engine's two models has one). Its probability still counts, as no character.
    Other,
}

/// One of a character's candidate classes ([`Observation::char_candidates`]).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct TextCandidate {
    pub symbol: CandidateSymbol,
    pub probability: f32,
}

fn text_candidates(
    characters: &CharacterList,
    candidates: &[[Candidate; CANDIDATES]],
) -> Vec<[TextCandidate; CANDIDATES]> {
    candidates
        .iter()
        .map(|step| {
            step.map(|c| TextCandidate {
                symbol: if c.class == BLANK {
                    CandidateSymbol::Blank
                } else {
                    let symbol = characters.symbol(c.class).unwrap_or_default();
                    let mut chars = symbol.chars();
                    match (chars.next(), chars.next()) {
                        (Some(one), None) => CandidateSymbol::Char(one),
                        _ => CandidateSymbol::Other,
                    }
                },
                probability: c.probability,
            })
        })
        .collect()
}

/// Refuses a text read whose emitted characters' rows are not probability distributions: the
/// app's bound for the classes it is not sent would not hold for them. A NaN fails too. A value
/// above 1 fails as well (the largest is the first candidate), as the app's wire parser refuses
/// one: within the sum's tolerance a row could otherwise hold one.
fn check_steps(decoded: &crate::ctc::Decoded, max_deviation: f32) -> Result<(), Error> {
    for (character, ((&sum, &min), candidates)) in decoded
        .char_step_sums
        .iter()
        .zip(&decoded.char_step_mins)
        .zip(&decoded.char_candidates)
        .enumerate()
    {
        let max = candidates[0].probability;
        if !(min >= 0.0 && max <= 1.0 && (sum - 1.0).abs() <= max_deviation) {
            return Err(Error::InvalidStepProbabilities {
                character,
                sum_bits: sum.to_bits(),
                min_bits: min.to_bits(),
                max_bits: max.to_bits(),
            });
        }
    }
    Ok(())
}

#[derive(Debug, Clone, PartialEq)]
pub struct WeeklyRead {
    pub value: Value,
    /// The weakest character's confidence: of the AP digits, or of the whole text; `None` when
    /// there is no character with a confidence.
    pub weakest: Option<f32>,
    pub observation: Observation,
}

/// An AP text: one or two ASCII digits and nothing else, no leading zero, in [`AP_VALUES`].
pub fn parse_ap(text: &str) -> Result<u8, Reason> {
    let chars: Vec<char> = text.chars().collect();
    if chars.is_empty()
        || chars.len() > 2
        || !chars.iter().all(char::is_ascii_digit)
        || (chars.len() == 2 && chars[0] == '0')
    {
        return Err(Reason::Format);
    }
    let value = chars.iter().fold(0u8, |v, c| v * 10 + (*c as u8 - b'0'));
    if !AP_VALUES.contains(&value) {
        return Err(Reason::Range);
    }
    Ok(value)
}

/// Reads one crop on a recogniser somebody else holds (the engine's, shared with the other
/// readers): an AP crop restricted to [`AP_CHARACTERS`], a text crop free. A text crop is read
/// with [`Recognizer::recognize_fitted`]: a long name or spot ribbon is wider than the engine's
/// one planned width at the model height, and the owner's decision is that single plan (a plan
/// per width costs about 25 MB and 110 ms the first time). A crop that is not a size the app cuts
/// is not read: [`decide`] refuses it by size.
pub fn observe_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    crop: Crop,
    config: &WeeklyConfig,
    image: &GrayImage,
) -> Result<Observation, Error> {
    let crop_size = (image.width(), image.height());
    let (text, confidence, char_confidences, char_candidates) = if config.fits(crop, crop_size) {
        if crop.is_ap() {
            let allowed = recognizer.allowed_set(AP_CHARACTERS)?;
            let decoded = recognizer.recognize(image, Some(&allowed))?;
            (
                decoded.text,
                decoded.confidence,
                decoded.char_confidences,
                Vec::new(),
            )
        } else {
            let decoded = recognizer.recognize_fitted(image, None)?;
            check_steps(&decoded, config.max_step_sum_deviation)?;
            let candidates = text_candidates(recognizer.characters(), &decoded.char_candidates);
            (
                decoded.text,
                decoded.confidence,
                decoded.char_confidences,
                candidates,
            )
        }
    } else {
        (String::new(), 0.0, Vec::new(), Vec::new())
    };
    Ok(Observation {
        text,
        confidence,
        char_confidences,
        char_candidates,
        crop_size,
        featureless: is_featureless(image),
    })
}

pub fn read_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    crop: Crop,
    config: &WeeklyConfig,
    image: &GrayImage,
) -> Result<WeeklyRead, Error> {
    let observation = observe_with(recognizer, crop, config, image)?;
    Ok(decide(observation, crop, config))
}

/// Applies the rules in a fixed order. For AP: size, blank, text confidence, format, range, digit
/// confidence. For a text: size, blank; the text is the answer and the app judges it.
pub fn decide(observation: Observation, crop: Crop, config: &WeeklyConfig) -> WeeklyRead {
    let (value, weakest) = value_of(&observation, crop, config);
    WeeklyRead {
        value,
        weakest,
        observation,
    }
}

fn value_of(observation: &Observation, crop: Crop, config: &WeeklyConfig) -> (Value, Option<f32>) {
    if !config.fits(crop, observation.crop_size) {
        return (Value::Unknown(Reason::CropSize), None);
    }
    if observation.text.trim().is_empty() || observation.featureless {
        return (Value::Unknown(Reason::Blank), None);
    }
    let all: Vec<usize> = (0..observation.text.chars().count()).collect();
    let weakest = weakest(&observation.text, &observation.char_confidences, &all);
    if !crop.is_ap() {
        return (Value::Text, weakest);
    }
    // Written so that a NaN confidence fails.
    let text_confident = observation.confidence >= config.min_text_confidence;
    if !text_confident {
        return (Value::Unknown(Reason::LowConfidence), None);
    }
    let ap = match parse_ap(&observation.text) {
        Ok(ap) => ap,
        Err(reason) => return (Value::Unknown(reason), None),
    };
    if !weakest.is_some_and(|c| c >= config.min_digit_confidence) {
        return (Value::Unknown(Reason::LowConfidence), weakest);
    }
    (Value::Ap(ap), weakest)
}

/// The weakest confidence of the characters at `positions`, or `None` when the confidence list
/// does not have one value per character of `text` (the decoder always gives one; anything else
/// fails closed), there are no positions, or a confidence is NaN (`f32::min` would skip it).
fn weakest(text: &str, char_confidences: &[f32], positions: &[usize]) -> Option<f32> {
    if char_confidences.len() != text.chars().count() || positions.is_empty() {
        return None;
    }
    let mut weakest = f32::INFINITY;
    for &i in positions {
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
