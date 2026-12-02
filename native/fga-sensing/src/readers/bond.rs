//! The bond reader: from a gray crop of the battle result's bond screen (720p) to a value, or to
//! "unknown" with a reason. It reads a result column's gain line, `+base(+bonus)`, and the level-up
//! popup's reached level. MAX columns are found by a template in Kotlin and never reach it.
//!
//! The bar is the other readers': never a wrong value. The app reads these crops with this reader
//! alone (issue #811): an unknown crop leaves that column, or the level, unknown, so every rule
//! below only ever turns a value into "unknown". The app keeps every guard after the read (the
//! column base cross-check, the level's digit-width check, the agreement of two adjacent frames,
//! the four-frame schedule), so a value from here is checked by those guards, not a final answer. As in [`super::skill_level`], [`observe_with`] runs the
//! recogniser and [`decide`] is a pure function of that [`Observation`], the [`Crop`] kind and a
//! [`BondConfig`].

use crate::Error;
use crate::backend::Backend;
use crate::ctc::among_digits;
use crate::image::GrayImage;
use crate::readers::among_digits::{Acceptance, AmongDigitsRule, weakest_among_digits};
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

/// The levels the engine answers. The popup can show 1, but a lone `1` is also what a 10 to 19
/// cut on the right reads as (the verifier's same-size shifted crops of #788 read 10, 11, 12 and
/// 16 as `1` at 0.997 and more), and the MAX stop hangs on telling 1x from 1; a `1` goes to the
/// app's own read, which has the digit-width rule.
pub const LEVELS: std::ops::RangeInclusive<u8> = 2..=99;

/// The narrowest gap after a cut-off `+` at the left edge of a gain crop: the space between the
/// `+` and the base. On the real crops whose `+` was cut and not read it was 16 to 19 pixels
/// (11 on a scaled copy); a digit cut at the edge leaves a gap of 1 to 8 to the next glyph.
pub const MIN_CUT_PLUS_GAP: usize = 10;

/// The last column a level's ink may start in and still be refused as cut on the left: a level whose
/// first ink column is at most this is `truncated`. A 10 to 19 moved left until its `1` is cut or
/// gone reads as its second digit alone (`jp16-lv-L43` to `L59` of the #788 sweep read `6`); its
/// ink then starts anywhere from column 0 to 17. The real popups and their shifted copies start at
/// column 24 or later (docs/qa/engine-digit-recovery.md), so 17 refuses every such wrong read of the
/// sweeps and leaves 7 columns to the nearest real one.
pub const LEVEL_LEFT_CUT_LAST_COLUMN: usize = 17;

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
    /// The gain's ink runs into a side of the crop, or a level's ink starts at its left edge, so a
    /// digit may be missing (see [`truncated`], [`level_cut_on_the_left`]).
    Truncated,
}

impl Reason {
    pub const ALL: [Reason; 6] = [
        Reason::Blank,
        Reason::LowConfidence,
        Reason::Format,
        Reason::Range,
        Reason::CropSize,
        Reason::Truncated,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Reason::Blank => "blank",
            Reason::LowConfidence => "low_confidence",
            Reason::Format => "format",
            Reason::Range => "range",
            Reason::CropSize => "crop_size",
            Reason::Truncated => "truncated",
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
/// a right gain read was 0.726 and no gain read was wrong, so the floor leaves a few right reads
/// unknown and separates nothing; it is kept at the other readers' value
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
    /// The second chance for a crop the floors refused for low confidence (see [`decide`]); `None`
    /// turns it off, for the measurement of the floors alone.
    pub among_digits: Option<AmongDigitsRule>,
    /// [`LEVEL_LEFT_CUT_LAST_COLUMN`] for the level's left-cut rule ([`level_cut_on_the_left`]);
    /// `None` turns it off, for the measurement.
    pub level_left_cut: Option<usize>,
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
            // Owner, 2026-12-01: the engine must read alone. It recovered the two real crops the
            // floors refused and added no wrong read on the research sets; on the same-size cut
            // crops of #788 it read two left-cut levels wrong, which `level_left_cut` refuses
            // (docs/qa/engine-digit-recovery.md).
            among_digits: Some(AmongDigitsRule::default()),
            // Planner, 2026-12-01 (PR #790): refuse a level whose leading digit may be cut on the
            // left, as `truncated` does for the gain.
            level_left_cut: Some(LEVEL_LEFT_CUT_LAST_COLUMN),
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
    /// One value per character of `text`: the summed probability of the digit classes at its step
    /// ([`crate::ctc::Decoded::char_digit_sums`]).
    pub char_digit_sums: Vec<f32>,
    pub crop_size: (usize, usize),
    /// No texture anywhere in the crop: whatever the model read is noise.
    pub featureless: bool,
    /// The crop's ink columns as runs of consecutive columns, `(first, last)`, left to right (see
    /// [`ink_runs`]); empty when the crop has no bright glyph. Both kinds: the gain's truncation and
    /// the level's left-cut rule read it.
    pub ink_runs: Vec<(usize, usize)>,
}

/// The bright-glyph columns of a crop as the app's `inkBounds` finds them (threshold at the median
/// plus 0.6 of the way to the 99.5th percentile, a column counting with two bright pixels or more),
/// grouped into runs of consecutive columns. Empty when the crop has too little contrast to hold a
/// glyph.
pub fn ink_runs(image: &GrayImage) -> Vec<(usize, usize)> {
    let (width, height) = (image.width(), image.height());
    let pixels = image.pixels();
    let mut sorted: Vec<u8> = pixels.to_vec();
    sorted.sort_unstable();
    let (Some(&median), Some(&high)) = (
        sorted.get(sorted.len() / 2),
        sorted.get(((sorted.len() * 995) / 1000).min(sorted.len().saturating_sub(1))),
    ) else {
        return Vec::new();
    };
    if u16::from(high) < u16::from(median) + 40 {
        return Vec::new();
    }
    let threshold = f64::from(median) + 0.6 * f64::from(high - median);
    let inked: Vec<bool> = (0..width)
        .map(|x| {
            (0..height)
                .filter(|&y| {
                    pixels
                        .get(y * width + x)
                        .is_some_and(|&p| f64::from(p) >= threshold)
                })
                .count()
                >= 2
        })
        .collect();
    let mut runs = Vec::new();
    let mut start = None;
    for (x, &ink) in inked.iter().enumerate() {
        match (ink, start) {
            (true, None) => start = Some(x),
            (false, Some(s)) => {
                runs.push((s, x - 1));
                start = None;
            }
            _ => {}
        }
    }
    if let Some(s) = start {
        runs.push((s, width - 1));
    }
    runs
}

/// A gain read that may have lost a digit to a side of the crop (the verifier's same-size shifted
/// crops of #788 read `830(+2,708)` for `1,830(+2,708)` at 0.9999): ink in the last column (the
/// right side runs on), or, when the text does not start with `+`, a left side that is not a
/// cut-off `+` (ink in the first two columns followed by a gap of [`MIN_CUT_PLUS_GAP`] or more).
pub fn truncated(text: &str, width: usize, runs: &[(usize, usize)]) -> bool {
    let (Some(&(first_start, first_end)), Some(&(_, last_end))) = (runs.first(), runs.last())
    else {
        return false;
    };
    if last_end + 1 >= width {
        return true;
    }
    if text.trim_start().starts_with('+') {
        return false;
    }
    // Runs from `ink_runs` are ordered and apart; a caller's need not be, and a gap is never negative.
    let gap = runs
        .get(1)
        .map(|&(next, _)| next.saturating_sub(first_end).saturating_sub(1));
    !(first_start <= 1 && gap.is_some_and(|g| g >= MIN_CUT_PLUS_GAP))
}

/// A level crop whose ink starts at or before `last_column`: its leading digit may be cut off or
/// lie outside the crop. An empty run list (no ink found) is not a cut.
pub fn level_cut_on_the_left(runs: &[(usize, usize)], last_column: usize) -> bool {
    runs.first().is_some_and(|&(start, _)| start <= last_column)
}

#[derive(Debug, Clone, PartialEq)]
pub struct BondRead {
    pub value: Value,
    /// The weakest confidence of the value's digits; `None` when there are no digits that could be
    /// checked.
    pub digit_confidence: Option<f32>,
    /// The weakest of the same digits' confidences among the digit classes; `None` as above.
    pub digit_confidence_among_digits: Option<f32>,
    /// Which rule accepted the value; `None` for unknown.
    pub accepted_by: Option<Acceptance>,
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
    let (text, confidence, char_confidences, char_digit_sums) = if config.fits(crop, crop_size) {
        let allowed = if config.restricted {
            Some(recognizer.allowed_set(crop.characters())?)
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
        ink_runs: ink_runs(image),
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

/// Applies the rules in a fixed order: size, blank, left cut (level only), text confidence,
/// format, range, truncation (gain only), digit confidence. No lookalike is corrected.
///
/// A crop these rules refuse for low confidence, and only for that, is checked once more with
/// [`BondConfig::among_digits`]: the same rules in the same order, except that every digit must
/// pass the among-digits rule in place of the digit floor, and that a one-character level's text
/// confidence is its digit's confidence among the digit classes (its text is that digit alone). A
/// gain keeps its text confidence. Every other refusal (`format`, `range`, `truncated`, size,
/// blank) refuses on both passes. The reason of a refused crop is the first pass's.
pub fn decide(observation: Observation, crop: Crop, config: &BondConfig) -> BondRead {
    let floors = value_of(&observation, crop, config, None);
    let (step, accepted_by) = match (floors.value, config.among_digits.as_ref()) {
        (Value::Unknown(Reason::LowConfidence), Some(rule)) => {
            let second = value_of(&observation, crop, config, Some(rule));
            if second.value.reason().is_none() {
                (second, Some(Acceptance::AmongDigits))
            } else {
                let step = Step {
                    value: floors.value,
                    digit_confidence: floors.digit_confidence.or(second.digit_confidence),
                    among_digits: floors.among_digits.or(second.among_digits),
                };
                (step, None)
            }
        }
        (Value::Unknown(_), _) => (floors, None),
        _ => (floors, Some(Acceptance::Floor)),
    };
    BondRead {
        value: step.value,
        digit_confidence: step.digit_confidence,
        digit_confidence_among_digits: step.among_digits,
        accepted_by,
        observation,
    }
}

struct Step {
    value: Value,
    digit_confidence: Option<f32>,
    among_digits: Option<f32>,
}

impl Step {
    fn unknown(reason: Reason) -> Self {
        Self {
            value: Value::Unknown(reason),
            digit_confidence: None,
            among_digits: None,
        }
    }
}

/// One pass of the rules: with `recovery`, the among-digits rule takes the digit floor's place.
fn value_of(
    observation: &Observation,
    crop: Crop,
    config: &BondConfig,
    recovery: Option<&AmongDigitsRule>,
) -> Step {
    if !config.fits(crop, observation.crop_size) {
        return Step::unknown(Reason::CropSize);
    }
    if observation.text.trim().is_empty() || observation.featureless {
        return Step::unknown(Reason::Blank);
    }
    if crop == Crop::Level
        && config
            .level_left_cut
            .is_some_and(|last| level_cut_on_the_left(&observation.ink_runs, last))
    {
        return Step::unknown(Reason::Truncated);
    }
    let text_confidence = match (recovery, crop) {
        (Some(_), Crop::Level) => level_text_among_digits(observation),
        _ => observation.confidence,
    };
    // Written so that a NaN or infinite confidence fails.
    let text_confident =
        text_confidence.is_finite() && text_confidence >= config.min_text_confidence;
    if !text_confident {
        return Step::unknown(Reason::LowConfidence);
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
        Err(reason) => return Step::unknown(reason),
    };
    if crop == Crop::Gain
        && truncated(
            &observation.text,
            observation.crop_size.0,
            &observation.ink_runs,
        )
    {
        return Step::unknown(Reason::Truncated);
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
    let value = if digits_confident {
        value
    } else {
        Value::Unknown(Reason::LowConfidence)
    };
    Step {
        value,
        digit_confidence: weakest,
        among_digits: among,
    }
}

/// A one-character level's text confidence on the second pass: its character's confidence among
/// the digit classes, the measure the digit itself is judged by there. A longer text keeps the
/// decoder's confidence, and a confidence that cannot be computed is NaN, which fails the floor.
fn level_text_among_digits(observation: &Observation) -> f64 {
    if observation.text.chars().count() != 1 {
        return observation.confidence;
    }
    match (
        observation.char_confidences.as_slice(),
        observation.char_digit_sums.as_slice(),
    ) {
        ([emitted], [sum]) => among_digits(*emitted, *sum).map_or(f64::NAN, f64::from),
        _ => f64::NAN,
    }
}

/// The weakest confidence of the characters at `digits`, or `None` when the confidence list does
/// not have one value per character of `text` (the decoder always gives one; anything else fails
/// closed), there are no digits, or a confidence is not finite (`f32::min` would skip a NaN).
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
