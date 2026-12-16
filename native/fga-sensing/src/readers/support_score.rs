mod clipping;
mod format;

use crate::Error;
use crate::backend::Backend;
use crate::ctc::AllowedSet;
use crate::image::GrayImage;
use crate::recognizer::Recognizer;

pub use clipping::{ClipReport, inspect as inspect_clipping, is_featureless};
pub use format::{
    FLOORED_SIGN_LOOKALIKES, Format, Parsed, SIGN_LOOKALIKES, SLASH_LOOKALIKE, SlashRepair,
    correct_signs, parse, repair_slash,
};

pub const MAX_CLASS_SCORE: u8 = 62;
pub const MAX_GRAND_SCORE: u8 = 16;

pub const SCORE_CHARACTERS: &str = "+/0123456789";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Reason {
    Blank,
    LowConfidence,
    Format,
    Range,
    Clipped,
    NotShown,
    CropSize,
}

impl Reason {
    pub const ALL: [Reason; 7] = [
        Reason::Blank,
        Reason::LowConfidence,
        Reason::Format,
        Reason::Range,
        Reason::Clipped,
        Reason::NotShown,
        Reason::CropSize,
    ];

    pub fn name(self) -> &'static str {
        match self {
            Reason::Blank => "blank",
            Reason::LowConfidence => "low_confidence",
            Reason::Format => "format",
            Reason::Range => "range",
            Reason::Clipped => "clipped",
            Reason::NotShown => "not_shown",
            Reason::CropSize => "crop_size",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Score {
    Value(u8),
    Unknown(Reason),
}

impl Score {
    pub fn value(self) -> Option<u8> {
        match self {
            Score::Value(value) => Some(value),
            Score::Unknown(_) => None,
        }
    }

    pub fn reason(self) -> Option<Reason> {
        match self {
            Score::Value(_) => None,
            Score::Unknown(reason) => Some(reason),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Display {
    Ordinary,
    Compound,
    Unknown,
}

impl Display {
    pub fn name(self) -> &'static str {
        match self {
            Display::Ordinary => "ordinary",
            Display::Compound => "compound",
            Display::Unknown => "unknown",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RangePolicy {
    Independent,
    Joint,
}

#[derive(Debug, Clone, PartialEq)]
pub struct ScoreConfig {
    pub format: Format,
    pub range_policy: RangePolicy,
    pub min_confidence: f64,
    pub min_char_confidence: f32,
    pub restrict_characters: bool,
    pub check_clipping: bool,
    pub expected_size: (usize, usize),
    pub row_trim: RowTrim,
    pub sign_correction: bool,
    pub slash_correction: bool,
    pub target_loose_floor: Option<f64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RowTrim {
    pub top: usize,
    pub bottom: usize,
}

impl RowTrim {
    pub const NONE: RowTrim = RowTrim { top: 0, bottom: 0 };
    pub const MEASURED: RowTrim = RowTrim { top: 3, bottom: 4 }; // #639, docs/agents/rust-native.md

    pub fn apply(self, crop: &GrayImage) -> Result<GrayImage, Error> {
        let bottom = crop.height().saturating_sub(self.bottom);
        crop.rows(self.top, bottom)
    }
}

pub const EXPECTED_CROP_SIZE: (usize, usize) = (60, 30);

pub const DEFAULT_MIN_CONFIDENCE: f64 = 0.86; // docs/agents/rust-native.md

pub const DEFAULT_MIN_CHAR_CONFIDENCE: f32 = 0.5; // owner 2026-11-19, docs/qa/0025-stage-0-baseline.md

pub const DEFAULT_TARGET_LOOSE_FLOOR: f64 = 0.60; // owner 2026-12-16, #1059, docs/qa/score-target-loose.md

impl Default for ScoreConfig {
    fn default() -> Self {
        Self {
            format: Format::Strict, // docs/agents/rust-native.md
            range_policy: RangePolicy::Joint,
            min_confidence: DEFAULT_MIN_CONFIDENCE,
            min_char_confidence: DEFAULT_MIN_CHAR_CONFIDENCE,
            restrict_characters: false,
            check_clipping: true,
            expected_size: EXPECTED_CROP_SIZE,
            row_trim: RowTrim::MEASURED,
            sign_correction: true, // owner 2026-11-25, docs/qa/0025-stage-0-baseline.md
            // owner 2026-12-15, docs/qa/score-slash-repair.md
            slash_correction: true,
            target_loose_floor: Some(DEFAULT_TARGET_LOOSE_FLOOR),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Observation {
    pub text: String,
    pub confidence: f64,
    pub min_char_confidence: Option<f32>,
    pub char_confidences: Vec<f32>,
    pub clip: ClipReport,
    pub crop_size: (usize, usize),
    pub featureless: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct SupportScore {
    pub class: Score,
    pub grand: Score,
    pub display: Display,
    pub sign_corrected: bool,
    pub slash_corrected: bool,
    pub observation: Observation,
}

pub struct SupportScoreReader<B> {
    recognizer: Recognizer<B>,
    config: ScoreConfig,
    allowed: Option<AllowedSet>,
}

impl<B: Backend> SupportScoreReader<B> {
    pub fn new(recognizer: Recognizer<B>, config: ScoreConfig) -> Result<Self, Error> {
        let allowed = if config.restrict_characters {
            Some(recognizer.allowed_set(SCORE_CHARACTERS)?)
        } else {
            None
        };
        Ok(Self {
            recognizer,
            config,
            allowed,
        })
    }

    pub fn config(&self) -> &ScoreConfig {
        &self.config
    }

    pub fn recognizer(&self) -> &Recognizer<B> {
        &self.recognizer
    }

    pub fn observe(&mut self, crop: &GrayImage) -> Result<Observation, Error> {
        observe_with(
            &mut self.recognizer,
            self.allowed.as_ref(),
            &self.config,
            crop,
        )
    }

    pub fn read(&mut self, crop: &GrayImage) -> Result<SupportScore, Error> {
        let observation = self.observe(crop)?;
        Ok(decide(observation, &self.config))
    }
}

pub fn observe_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    allowed: Option<&AllowedSet>,
    config: &ScoreConfig,
    crop: &GrayImage,
) -> Result<Observation, Error> {
    let crop_size = (crop.width(), crop.height());
    let (text, confidence, min_char_confidence, char_confidences) =
        if crop_size == config.expected_size {
            let seen = config.row_trim.apply(crop)?;
            let decoded = recognizer.recognize(&seen, allowed)?;
            let weakest = decoded.char_confidences.iter().copied().reduce(f32::min);
            (
                decoded.text,
                decoded.confidence,
                weakest,
                decoded.char_confidences,
            )
        } else {
            (String::new(), 0.0, None, Vec::new())
        };
    Ok(Observation {
        text,
        confidence,
        min_char_confidence,
        char_confidences,
        clip: inspect_clipping(crop),
        crop_size,
        featureless: is_featureless(crop),
    })
}

pub fn read_with<B: Backend>(
    recognizer: &mut Recognizer<B>,
    config: &ScoreConfig,
    crop: &GrayImage,
) -> Result<SupportScore, Error> {
    let allowed = if config.restrict_characters {
        Some(recognizer.allowed_set(SCORE_CHARACTERS)?)
    } else {
        None
    };
    let observation = observe_with(recognizer, allowed.as_ref(), config, crop)?;
    Ok(decide(observation, config))
}

pub fn decide(observation: Observation, config: &ScoreConfig) -> SupportScore {
    let strict = decide_strict(observation, config);
    let Some(loose_floor) = config.target_loose_floor else {
        return strict;
    };
    if strict.class.value().is_some() || strict.grand.value().is_some() {
        return strict;
    }
    let loose_config = ScoreConfig {
        min_confidence: loose_floor,
        min_char_confidence: 0.0,
        ..config.clone()
    };
    let loose = decide_strict(strict.observation.clone(), &loose_config);
    keep_targets(strict, loose)
}

fn keep_targets(strict: SupportScore, loose: SupportScore) -> SupportScore {
    let target = |loose: Score, strict: Score, value: u8| match loose {
        Score::Value(v) if v == value => loose,
        Score::Unknown(Reason::NotShown) => loose,
        _ => strict,
    };
    let class = target(loose.class, strict.class, MAX_CLASS_SCORE);
    let grand = target(loose.grand, strict.grand, MAX_GRAND_SCORE);
    if class.value().is_none() && grand.value().is_none() {
        return strict;
    }
    SupportScore {
        class,
        grand,
        display: loose.display,
        sign_corrected: loose.sign_corrected,
        slash_corrected: loose.slash_corrected,
        observation: loose.observation,
    }
}

fn decide_strict(observation: Observation, config: &ScoreConfig) -> SupportScore {
    let unknown = |reason: Reason, observation: Observation| SupportScore {
        class: Score::Unknown(reason),
        grand: Score::Unknown(reason),
        display: Display::Unknown,
        sign_corrected: false,
        slash_corrected: false,
        observation,
    };
    if observation.crop_size != config.expected_size {
        return unknown(Reason::CropSize, observation);
    }
    if is_blank(&observation) {
        return unknown(Reason::Blank, observation);
    }
    let strict = if is_confident(&observation, config) {
        parse(&observation.text, config.format).ok_or(Reason::Format)
    } else {
        Err(Reason::LowConfidence)
    };
    let (parsed, sign_corrected, slash_corrected, class_ambiguous) = match strict {
        Ok(parsed) => (parsed, false, false, false),
        Err(reason) => match corrected_parse(&observation, config) {
            Some(Ok((parsed, marks))) => (parsed, marks.sign, marks.slash, marks.class_ambiguous),
            Some(Err(refusal)) => return unknown(refusal, observation),
            None => return unknown(reason, observation),
        },
    };
    let display = if parsed.grand.is_some() {
        Display::Compound
    } else {
        Display::Ordinary
    };
    let (class, grand) = if class_ambiguous {
        apply_ambiguous_class(parsed)
    } else {
        apply_range(parsed, config.range_policy)
    };
    let display = if class.value().is_none() && grand.value().is_none() {
        Display::Unknown
    } else {
        display
    };
    let mut score = SupportScore {
        class,
        grand,
        display,
        sign_corrected,
        slash_corrected,
        observation,
    };
    if config.check_clipping {
        apply_clipping(&mut score);
    }
    let answered = score.class.value().is_some() || score.grand.value().is_some();
    score.sign_corrected = sign_corrected && answered;
    score.slash_corrected = slash_corrected && answered;
    score
}

fn is_blank(observation: &Observation) -> bool {
    observation.text.is_empty() || observation.featureless
}

fn is_confident(observation: &Observation, config: &ScoreConfig) -> bool {
    observation.confidence >= config.min_confidence
        && observation
            .min_char_confidence
            .is_some_and(|weakest| weakest >= config.min_char_confidence)
}

#[derive(Debug, Clone, Copy)]
struct Marks {
    sign: bool,
    slash: bool,
    class_ambiguous: bool,
}

fn apply_ambiguous_class(parsed: Parsed) -> (Score, Score) {
    let grand = match parsed.grand {
        Some(grand) if grand <= MAX_GRAND_SCORE => Score::Value(grand),
        Some(_) => Score::Unknown(Reason::Range),
        None => Score::Unknown(Reason::NotShown),
    };
    (Score::Unknown(Reason::Format), grand)
}

fn corrected_parse(
    observation: &Observation,
    config: &ScoreConfig,
) -> Option<Result<(Parsed, Marks), Reason>> {
    let text_confident = observation.confidence >= config.min_confidence;
    if !text_confident || observation.char_confidences.len() != observation.text.chars().count() {
        return None;
    }
    let signed = if config.sign_correction {
        correct_signs(&observation.text)
    } else {
        None
    };
    let sign_applied = signed.is_some();
    let (text, mut exempt) = signed.unwrap_or_else(|| (observation.text.clone(), Vec::new())); // docs/qa/0025-stage-0-baseline.md
    let original: Vec<char> = observation.text.chars().collect();
    exempt.retain(|&i| !FLOORED_SIGN_LOOKALIKES.contains(&original[i]));
    let others_confident = observation
        .char_confidences
        .iter()
        .enumerate()
        .filter(|(i, _)| !exempt.contains(i))
        .all(|(_, &confidence)| confidence >= config.min_char_confidence);
    if !others_confident {
        return None;
    }
    if sign_applied && let Some(parsed) = parse(&text, config.format) {
        let marks = Marks {
            sign: true,
            slash: false,
            class_ambiguous: false,
        };
        return Some(Ok((parsed, marks)));
    }
    if !config.slash_correction {
        return None;
    }
    let repair = repair_slash(&text, config.sign_correction)?;
    let parsed = parse(&repair.text, config.format)?;
    let marks = Marks {
        sign: sign_applied || repair.second_sign_corrected,
        slash: true,
        class_ambiguous: repair.class_ambiguous,
    };
    Some(Ok((parsed, marks)))
}

fn apply_range(parsed: Parsed, policy: RangePolicy) -> (Score, Score) {
    let class_ok = parsed.class <= MAX_CLASS_SCORE;
    let grand_ok = parsed.grand.is_none_or(|grand| grand <= MAX_GRAND_SCORE);
    let joint_failure = policy == RangePolicy::Joint && !(class_ok && grand_ok);
    let class = if class_ok && !joint_failure {
        Score::Value(parsed.class)
    } else {
        Score::Unknown(Reason::Range)
    };
    let grand = match parsed.grand {
        None => Score::Unknown(Reason::NotShown),
        Some(grand) if grand_ok && !joint_failure => Score::Value(grand),
        Some(_) => Score::Unknown(Reason::Range),
    };
    (class, grand)
}

fn apply_clipping(score: &mut SupportScore) {
    if score.observation.clip.any() {
        score.class = Score::Unknown(Reason::Clipped);
        score.grand = Score::Unknown(Reason::Clipped);
        score.display = Display::Unknown;
    }
}

#[cfg(test)]
mod tests;
