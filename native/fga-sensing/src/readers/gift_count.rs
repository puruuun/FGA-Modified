//! The gift box count reader: from the gray crop of a gold ember stack's count (720p, the text
//! `×N` left of the stack's check box) to the count N, or to "unknown" with a reason. The count
//! decides whether `AutoGiftBox` picks the stack and when it stops, so a wrong number is the one
//! thing this reader must never give.
//!
//! The bar is the other readers': never a wrong count. The app reads the count with this reader
//! alone (issue #811): a stack whose count is unknown is skipped, so every rule below only ever
//! turns a count into "unknown".
//! As in [`super::np_level`], [`observe_with`] runs the recogniser and [`decide`] is a pure
//! function of that [`Observation`] and a [`GiftCountConfig`].

use crate::Error;
use crate::backend::Backend;
use crate::image::GrayImage;
use crate::readers::among_digits::{Acceptance, AmongDigitsRule, weakest_among_digits};
use crate::readers::support_score::{RowTrim, is_featureless};
use crate::recognizer::Recognizer;

/// The size the app cuts (`AutoGiftBox.pickGifts`: 300x100 at 1440p on KR and JP, at 720p). Listed
/// in `gift_count/crop-size.txt` too.
pub const CROP_SIZE: (usize, usize) = (150, 50);

/// Pixels a crop may differ from [`CROP_SIZE`] in each direction: the 1440p region is cut from a
/// 720p frame, so a side can round one pixel either way. Listed in `gift_count/crop-size.txt` too.
pub const SIZE_SLACK: usize = 1;

/// The rows the recogniser reads of the 150x50 crop: 8 from the top and 14 from the bottom. The
/// count sits in rows 12..38 of the crop, and the crop's own border and the card's lower edge are
/// what moves a read when the check box match is a pixel off. With the rows removed the KR `×` is
/// seen at all: on the whole crop 6 of the 8 real KR crops read the digits without it, which is no
/// count (docs/qa/gift-count-engine.md).
pub const ROW_TRIM: RowTrim = RowTrim { top: 8, bottom: 14 };

/// The counts the engine answers. A stack of gold embers in the gift box shows at most three
/// digits; a count the app can pick is at most 100 (the launcher's slider), so the larger ones are
/// only ever compared with that limit.
pub const COUNTS: std::ops::RangeInclusive<u16> = 1..=999;

/// The most digits a count has.
pub const MAX_DIGITS: usize = 3;

/// The blank columns the count's ink must leave before the right side of the crop. A count whose last
/// digit is cut by that side reads as a smaller count (`×10` cut after the `1` reads `×1`, found on
/// random crops of the captures), and a digit that lies wholly outside shows nothing. A digit is about
/// 14 columns wide at 720p with a gap of 3 to 4 before the next, so 24 blank columns mean no digit
/// follows. The real count crops and their copies end their ink at column 89 or earlier of 150.
pub const MIN_RIGHT_MARGIN: usize = 24;

/// The only characters the recogniser may give for this crop: the multiplication sign the games
/// draw (`×`, and the `x` it is read as) and the digits, with the space between them. A capital `X`
/// is not allowed: the real crops never read one, and on random crops of the captures it was the
/// star icon of the item panel (`X2` for `★ 2,548`).
pub const CHARACTERS: &str = "x×0123456789 ";

/// Each digit's own confidence, as the other readers.
pub const DEFAULT_MIN_DIGIT_CONFIDENCE: f32 = 0.90;

/// The sign's own confidence. Measured on the 1,010 counted crops that read right (real, shifted, scaled,
/// gamma, blur, contrast) the sign's confidence had a minimum of 0.224, 1st percentile 0.414, and on the 22
/// real crops a minimum of 0.498; the 184 genuine counts found on random crops had a minimum of 0.264. A
/// floor of 0.30 sits 0.198 under the weakest real crop and refuses 4 of the 1,010 (0.4%) and 1 of the 184;
/// 0.50 would refuse 91 and 9, 0.70 would refuse 280 and 27 (docs/qa/gift-count-engine.md). It is a margin
/// against a glyph the model hardly saw as a sign, not a boundary fitted to a crop.
pub const DEFAULT_MIN_SIGN_CONFIDENCE: f32 = 0.30;

/// The whole text's confidence (the mean over its characters). The same crops had a minimum of 0.573 and the
/// real ones of 0.743, the 184 random genuine counts 0.635; a floor of 0.50 refuses none of them and leaves
/// 0.073 under the weakest.
pub const DEFAULT_MIN_TEXT_CONFIDENCE: f64 = 0.50;

/// Why the count is unknown. Closed, so a caller can count the reasons.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Reason {
    /// The recogniser found no text, or the crop has no texture to hold any.
    Blank,
    /// A digit is below its confidence floor.
    LowConfidence,
    /// The text is not a multiplication sign, an optional space and digits (see [`parse`]).
    Format,
    /// The number is 0, has a leading zero or has more than [`MAX_DIGITS`] digits.
    Range,
    /// The crop is not a size the app cuts.
    CropSize,
    /// The count's ink runs into the right side of the crop, so a digit may be missing (see
    /// [`MIN_RIGHT_MARGIN`]).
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
pub enum Count {
    Value(u16),
    Unknown(Reason),
}

impl Count {
    pub fn value(self) -> Option<u16> {
        match self {
            Count::Value(value) => Some(value),
            Count::Unknown(_) => None,
        }
    }

    pub fn reason(self) -> Option<Reason> {
        match self {
            Count::Value(_) => None,
            Count::Unknown(reason) => Some(reason),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct GiftCountConfig {
    pub min_digit_confidence: f32,
    pub min_sign_confidence: f32,
    pub min_text_confidence: f64,
    pub size_slack: usize,
    /// The rows the recogniser reads; the size and blank rules still judge the whole crop.
    pub row_trim: RowTrim,
    /// The second chance for a crop refused for low confidence (see [`decide`]); `None` turns it
    /// off, for the measurement of the floors alone.
    pub among_digits: Option<AmongDigitsRule>,
}

impl Default for GiftCountConfig {
    fn default() -> Self {
        Self {
            min_digit_confidence: DEFAULT_MIN_DIGIT_CONFIDENCE,
            min_sign_confidence: DEFAULT_MIN_SIGN_CONFIDENCE,
            min_text_confidence: DEFAULT_MIN_TEXT_CONFIDENCE,
            size_slack: SIZE_SLACK,
            row_trim: ROW_TRIM,
            // Measured on the real and shifted crops: no wrong count with it, and it reads the 3 of
            // 330 variant crops the floors alone refused (docs/qa/gift-count-engine.md).
            among_digits: Some(AmongDigitsRule::default()),
        }
    }
}

impl GiftCountConfig {
    pub fn fits(&self, (width, height): (usize, usize)) -> bool {
        width.abs_diff(CROP_SIZE.0) <= self.size_slack
            && height.abs_diff(CROP_SIZE.1) <= self.size_slack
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
    /// The last column that holds dark outline ink in the rows the recogniser read; `None` when the
    /// crop has too little contrast to hold a glyph (see [`ink_end`]).
    pub ink_end: Option<usize>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct GiftCount {
    pub count: Count,
    /// The weakest digit's own confidence; `None` when the text is not `×N`.
    pub digit_confidence: Option<f32>,
    /// The weakest digit's confidence among the digit classes; `None` when the text is not `×N` or
    /// a list does not match the text.
    pub digit_confidence_among_digits: Option<f32>,
    /// Which rule accepted the count; `None` for unknown.
    pub accepted_by: Option<Acceptance>,
    pub observation: Observation,
}

/// The digits of `×N`: the text starts with a multiplication sign (`×` or `x`), then at most one
/// space, then digits and nothing else. Anything before the sign is refused: the crop starts inside the
/// item's name, and its last glyph (`く` of 叡智の業火, `ㅏ` on KR) is read as a stray digit or letter
/// when the rows are not trimmed. The trimmed read had none on the real crops and their copies shifted
/// by up to 2 px, and had one only at 3 px, so a prefix means the crop is not where the count is. Returns the char indexes of the digits and the number they spell
/// (saturated, so a longer run still reaches the range rule), whatever its value, so that [`decide`] can
/// tell a count out of range from a misread.
pub fn parse(text: &str) -> Option<(Vec<usize>, u32)> {
    let chars: Vec<char> = text.chars().collect();
    if !matches!(chars.first(), Some('x' | '×')) {
        return None;
    }
    let first = match chars.get(1) {
        Some(' ') => 2,
        _ => 1,
    };
    let mut digits = Vec::new();
    let mut value = 0u32;
    for (index, c) in chars.iter().enumerate().skip(first) {
        let digit = c.to_digit(10)?;
        digits.push(index);
        value = value.saturating_mul(10).saturating_add(digit);
    }
    (!digits.is_empty()).then_some((digits, value))
}

/// The last column holding the count's dark outline ink: the text is white with a dark outline on a
/// light card, so a column counts when two of its pixels are darker than the median by 0.6 of the way
/// to the 0.5th percentile. `None` when the crop's darkest pixels are less than 40 below its median
/// (no glyph to find).
pub fn ink_end(image: &GrayImage) -> Option<usize> {
    let (width, height) = (image.width(), image.height());
    let pixels = image.pixels();
    let mut sorted: Vec<u8> = pixels.to_vec();
    sorted.sort_unstable();
    let median = *sorted.get(sorted.len() / 2)?;
    let low = *sorted.get(sorted.len() / 200)?;
    if u16::from(median) < u16::from(low) + 40 {
        return None;
    }
    let threshold = f64::from(median) - 0.6 * f64::from(median - low);
    (0..width).rev().find(|&x| {
        (0..height)
            .filter(|&y| {
                pixels
                    .get(y * width + x)
                    .is_some_and(|&p| f64::from(p) <= threshold)
            })
            .count()
            >= 2
    })
}

/// Reads one crop on a recogniser somebody else holds (the engine's, shared with the other
/// readers), restricted to [`CHARACTERS`]. A crop that is not a size the app cuts is not read:
/// [`decide`] refuses it by size.
pub fn observe_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    config: &GiftCountConfig,
    crop: &GrayImage,
) -> Result<Observation, Error> {
    let crop_size = (crop.width(), crop.height());
    let (text, confidence, char_confidences, char_digit_sums) = if config.fits(crop_size) {
        let allowed = recognizer.allowed_set(CHARACTERS)?;
        let trimmed = config.row_trim.apply(crop)?;
        let decoded = recognizer.recognize(&trimmed, Some(&allowed))?;
        (
            decoded.text,
            decoded.confidence,
            decoded.char_confidences,
            decoded.char_digit_sums,
        )
    } else {
        (String::new(), 0.0, Vec::new(), Vec::new())
    };
    let ink_end = config
        .row_trim
        .apply(crop)
        .ok()
        .and_then(|rows| ink_end(&rows));
    Ok(Observation {
        text,
        confidence,
        char_confidences,
        char_digit_sums,
        crop_size,
        featureless: is_featureless(crop),
        ink_end,
    })
}

pub fn read_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    config: &GiftCountConfig,
    crop: &GrayImage,
) -> Result<GiftCount, Error> {
    let observation = observe_with(recognizer, config, crop)?;
    Ok(decide(observation, config))
}

/// Applies the rules in a fixed order: size, blank, format, range, truncation, sign, text and digit
/// confidence. No lookalike
/// is corrected.
///
/// A crop these rules refuse for low confidence, and only for that, is checked once more with
/// [`GiftCountConfig::among_digits`]: the same rules in the same order, except that every digit
/// must pass the among-digits rule in place of the digit floor. The reason of a refused crop is
/// the first pass's.
pub fn decide(observation: Observation, config: &GiftCountConfig) -> GiftCount {
    let floors = count_of(&observation, config, None);
    let (count, accepted_by) = match (floors, config.among_digits.as_ref()) {
        (Count::Unknown(Reason::LowConfidence), Some(rule)) => {
            match count_of(&observation, config, Some(rule)) {
                count @ Count::Value(_) => (count, Some(Acceptance::AmongDigits)),
                Count::Unknown(_) => (floors, None),
            }
        }
        (Count::Unknown(_), _) => (floors, None),
        (count @ Count::Value(_), _) => (count, Some(Acceptance::Floor)),
    };
    let digits = parse(&observation.text).map(|(digits, _)| digits);
    let digit_confidence = digits.as_deref().and_then(|digits| {
        if observation.char_confidences.len() != observation.text.chars().count() {
            return None;
        }
        // Any missing or non-finite digit confidence leaves none: `f32::min` would skip a NaN.
        let mut weakest = f32::INFINITY;
        for &i in digits {
            let c = *observation.char_confidences.get(i)?;
            if !c.is_finite() {
                return None;
            }
            weakest = weakest.min(c);
        }
        (!digits.is_empty()).then_some(weakest)
    });
    // Only a parsed digit has a digit-class sum to divide by: at any other character the sum is a
    // softmax tail and the share would be meaningless.
    let digit_confidence_among_digits = digits.as_deref().and_then(|digits| {
        weakest_among_digits(
            &observation.text,
            &observation.char_confidences,
            &observation.char_digit_sums,
            digits,
        )
    });
    GiftCount {
        count,
        digit_confidence,
        digit_confidence_among_digits,
        accepted_by,
        observation,
    }
}

/// One pass of the rules: with `recovery`, the among-digits rule takes the digit floor's place.
fn count_of(
    observation: &Observation,
    config: &GiftCountConfig,
    recovery: Option<&AmongDigitsRule>,
) -> Count {
    if !config.fits(observation.crop_size) {
        return Count::Unknown(Reason::CropSize);
    }
    if observation.text.is_empty() || observation.featureless {
        return Count::Unknown(Reason::Blank);
    }
    let Some((digits, value)) = parse(&observation.text) else {
        return Count::Unknown(Reason::Format);
    };
    let leading_zero = digits
        .first()
        .and_then(|&i| observation.text.chars().nth(i))
        == Some('0');
    let count = u16::try_from(value).ok().filter(|v| COUNTS.contains(v));
    let Some(count) = count.filter(|_| digits.len() <= MAX_DIGITS && !leading_zero) else {
        return Count::Unknown(Reason::Range);
    };
    if observation
        .ink_end
        .is_some_and(|end| end.saturating_add(MIN_RIGHT_MARGIN) >= observation.crop_size.0)
    {
        return Count::Unknown(Reason::Truncated);
    }
    // Written so that a missing, NaN or infinite confidence fails.
    let sign_and_text_confident = observation.char_confidences.len()
        == observation.text.chars().count()
        && observation
            .char_confidences
            .first()
            .is_some_and(|c| c.is_finite() && *c >= config.min_sign_confidence)
        && observation.confidence >= config.min_text_confidence;
    let confident = sign_and_text_confident
        && match recovery {
            None => {
                observation.char_confidences.len() == observation.text.chars().count()
                    && digits.iter().all(|&i| {
                        observation
                            .char_confidences
                            .get(i)
                            .is_some_and(|c| c.is_finite() && *c >= config.min_digit_confidence)
                    })
            }
            Some(rule) => rule.accepts(
                &observation.text,
                &observation.char_confidences,
                &observation.char_digit_sums,
                &digits,
            ),
        };
    if !confident {
        return Count::Unknown(Reason::LowConfidence);
    }
    Count::Value(count)
}

#[cfg(test)]
mod tests;
