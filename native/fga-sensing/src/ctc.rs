//! Greedy CTC decoding of the recognition model's output, as RapidOCR's `CTCLabelDecode` does it.

use crate::Error;
use crate::charset::{BLANK, CharacterList};

/// Per-step class probabilities for one crop: `steps` rows of `classes` values. The PaddleOCR
/// export ends in a softmax, so each row already sums to one.
#[derive(Debug, Clone, PartialEq)]
pub struct Probabilities {
    steps: usize,
    classes: usize,
    data: Vec<f32>,
}

impl Probabilities {
    /// Refuses NaN and infinity here rather than in [`decode`], so no `Probabilities` value can
    /// hold one: NaN loses every comparison, so a row of it would decode as the blank and the
    /// crop would read as empty. A broken SIMD kernel on an emulator is the expected cause, and
    /// it has to surface as an error. The scan costs far less than the inference.
    pub fn new(steps: usize, classes: usize, data: Vec<f32>) -> Result<Self, Error> {
        if classes == 0 || steps.checked_mul(classes) != Some(data.len()) {
            return Err(Error::InvalidOutput {
                steps,
                classes,
                values: data.len(),
            });
        }
        if let Some(index) = data.iter().position(|v| !v.is_finite()) {
            return Err(Error::NonFiniteOutput {
                step: index / classes,
                class: index % classes,
            });
        }
        Ok(Self {
            steps,
            classes,
            data,
        })
    }

    pub fn steps(&self) -> usize {
        self.steps
    }

    pub fn classes(&self) -> usize {
        self.classes
    }

    /// One step's class probabilities; `None` past the last step. Read-only access for the
    /// measurement examples (issue #570), which decode the same output under other rules.
    pub fn row(&self, step: usize) -> Option<&[f32]> {
        self.data.chunks_exact(self.classes).nth(step)
    }

    fn rows(&self) -> impl Iterator<Item = &[f32]> {
        self.data.chunks_exact(self.classes)
    }
}

/// The classes allowed to win a step, besides the blank. A reader that only wants a score passes
/// `+/0123456789`, and the decoded text then cannot hold anything else.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AllowedSet {
    classes: Vec<usize>,
    /// The list the class numbers belong to. Models for different servers (Japanese and digits,
    /// Korean) number their classes differently, and [`decode`] refuses a set from another list.
    class_count: usize,
    fingerprint: u64,
}

impl AllowedSet {
    /// Fails on a character the model cannot produce, so a typo cannot silently shrink the set.
    /// The set is only valid with `characters`.
    pub fn new(characters: &CharacterList, allowed: &str) -> Result<Self, Error> {
        let mut classes = Vec::new();
        for c in allowed.chars() {
            let found = characters.classes_of(c);
            if found.is_empty() {
                return Err(Error::UnknownCharacter(c));
            }
            classes.extend(found);
        }
        classes.sort_unstable();
        classes.dedup();
        Ok(Self {
            classes,
            class_count: characters.class_count(),
            fingerprint: characters.fingerprint(),
        })
    }

    fn belongs_to(&self, characters: &CharacterList) -> bool {
        self.class_count == characters.class_count() && self.fingerprint == characters.fingerprint()
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Decoded {
    /// Empty when every step was the blank; that is a normal result, not an error.
    pub text: String,
    /// RapidOCR's score: the mean of the kept steps' probabilities, each rounded to five
    /// decimals, the mean rounded again; 0 for an empty text.
    pub confidence: f64,
    /// One value per emitted class symbol, in text order: the probability of the step that
    /// symbol came from. Every entry of the PP-OCRv6 list is one character, but the list format
    /// allows longer entries, and such an entry would still have one value.
    pub char_confidences: Vec<f32>,
    /// One value per emitted class symbol, in text order: the summed probability of every digit
    /// class ([`CharacterList::digit_classes`]: the ASCII digits and their fullwidth, superscript,
    /// subscript and circled forms) at the step that symbol came from, read from the same output
    /// as `char_confidences` (no second inference). The sum is over the whole softmax row, also
    /// when an allowed set restricted which class could win the step. A digit's confidence among
    /// the digit classes is its probability divided by this sum ([`among_digits`]).
    pub char_digit_sums: Vec<f32>,
    /// One entry per emitted class symbol, in text order: the [`CANDIDATES`] most probable
    /// classes of the step that symbol came from, over the whole softmax row (the blank
    /// included, and every class also when an allowed set restricted which could win), most
    /// probable first, a tie to the lower class number as in [`decode`]. Read from the same
    /// output as `char_confidences` (no second inference). Without an allowed set the first
    /// candidate is the emitted class with its `char_confidences` value, and the classes that are
    /// not listed have 1 minus the three probabilities between them. The weekly route reader sends them,
    /// so the app can count a variant form of a character with it and weigh a character against
    /// the one a close catalogue neighbour has there (issue #803).
    pub char_candidates: Vec<[Candidate; CANDIDATES]>,
    /// One entry per emitted class symbol, in text order: the sum of the whole softmax row of the
    /// step that symbol came from, which a sound output holds at 1 up to rounding.
    pub char_step_sums: Vec<f32>,
    /// One entry per emitted class symbol: the smallest value of that step's row, which a sound
    /// output never has below 0. With [`Self::char_step_sums`], what a reader that weighs the
    /// candidates checks before it trusts them (issue #803).
    pub char_step_mins: Vec<f32>,
}

/// How many classes [`Decoded::char_candidates`] keeps per character.
pub const CANDIDATES: usize = 3;

/// A class and its probability at one output step.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Candidate {
    pub class: usize,
    pub probability: f32,
}

/// A digit's confidence among the digit classes: its probability over the summed probability of
/// every digit class at its step. The softmax also gives mass to the blank and to every other
/// character; on the real refused crops the missing mass had gone to the blank, not to another
/// digit (docs/qa/engine-digit-recovery.md), and this measure leaves that mass out. `None` when
/// the sum is not positive or either value is not finite. Only meaningful for a digit: for any
/// other symbol the sum does not hold its own probability.
pub fn among_digits(probability: f32, digit_sum: f32) -> Option<f32> {
    let share = probability / digit_sum;
    (probability.is_finite() && digit_sum > 0.0 && share.is_finite()).then_some(share)
}

/// Takes the best class per step, merges runs of the same class, and drops blanks. With an
/// allowed set only the blank and the allowed classes compete at each step.
pub fn decode(
    probabilities: &Probabilities,
    characters: &CharacterList,
    allowed: Option<&AllowedSet>,
) -> Result<Decoded, Error> {
    if probabilities.classes() != characters.class_count() {
        return Err(Error::ClassCountMismatch {
            model: probabilities.classes(),
            characters: characters.class_count(),
        });
    }
    if let Some(set) = allowed
        && !set.belongs_to(characters)
    {
        return Err(Error::AllowedSetMismatch);
    }
    let mut text = String::new();
    let mut char_confidences = Vec::new();
    let mut char_digit_sums = Vec::new();
    let mut char_candidates = Vec::new();
    let mut char_step_sums = Vec::new();
    let mut char_step_mins = Vec::new();
    let mut previous = None;
    for row in probabilities.rows() {
        let (class, probability) = match allowed {
            Some(set) => best_of(
                row,
                std::iter::once(BLANK).chain(set.classes.iter().copied()),
            ),
            None => best_of(row, 0..row.len()),
        };
        if previous != Some(class) && class != BLANK {
            text.push_str(characters.symbol(class).unwrap_or_default());
            char_confidences.push(probability);
            char_digit_sums.push(
                characters
                    .digit_classes()
                    .iter()
                    .map(|&d| row.get(d).copied().unwrap_or(0.0))
                    .sum(),
            );
            char_candidates.push(top_candidates(row));
            char_step_sums.push(row.iter().sum());
            char_step_mins.push(row.iter().copied().fold(f32::INFINITY, f32::min));
        }
        previous = Some(class);
    }
    let confidence = if char_confidences.is_empty() {
        0.0
    } else {
        let rounded: f64 = char_confidences.iter().map(|&p| round5(f64::from(p))).sum();
        round5(rounded / char_confidences.len() as f64)
    };
    Ok(Decoded {
        text,
        confidence,
        char_confidences,
        char_digit_sums,
        char_candidates,
        char_step_sums,
        char_step_mins,
    })
}

/// The [`CANDIDATES`] most probable classes of `row`, most probable first; the earlier class wins
/// a tie, as in [`best_of`]. A row shorter than that (no real model has one) is padded with the
/// blank at probability 0.
fn top_candidates(row: &[f32]) -> [Candidate; CANDIDATES] {
    let mut top = [Candidate {
        class: BLANK,
        probability: f32::NEG_INFINITY,
    }; CANDIDATES];
    for (class, &probability) in row.iter().enumerate() {
        let Some(at) = top.iter().position(|c| probability > c.probability) else {
            continue;
        };
        top.copy_within(at..CANDIDATES - 1, at + 1);
        if let Some(slot) = top.get_mut(at) {
            *slot = Candidate { class, probability };
        }
    }
    top.map(|c| {
        if c.probability == f32::NEG_INFINITY {
            Candidate {
                class: BLANK,
                probability: 0.0,
            }
        } else {
            c
        }
    })
}

/// numpy's `argmax`: the first of equal maxima wins.
fn best_of(row: &[f32], candidates: impl Iterator<Item = usize>) -> (usize, f32) {
    let mut best = (BLANK, f32::NEG_INFINITY);
    for class in candidates {
        if let Some(&p) = row.get(class)
            && p > best.1
        {
            best = (class, p);
        }
    }
    best
}

/// numpy's `round(5)`: scale, round half to even, scale back.
fn round5(value: f64) -> f64 {
    (value * 1e5).round_ties_even() / 1e5
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_row_is_one_step_and_none_past_the_last() {
        let probabilities = Probabilities::new(2, 3, vec![0.1, 0.2, 0.7, 0.6, 0.3, 0.1]).unwrap();
        assert_eq!(probabilities.row(0), Some(&[0.1, 0.2, 0.7][..]));
        assert_eq!(probabilities.row(1), Some(&[0.6, 0.3, 0.1][..]));
        assert_eq!(probabilities.row(2), None);
        assert_eq!(probabilities.row(usize::MAX), None);
    }

    /// Classes: 0 blank, 1 "+", 2 "/", 3 "6", 4 "2", 5 "A", 6 space.
    fn characters() -> CharacterList {
        CharacterList::from_metadata("+\n/\n6\n2\nA").unwrap()
    }

    /// One step per entry, each a one-hot-ish row that gives `p` to its class and spreads the rest.
    fn steps(winners: &[(usize, f32)]) -> Probabilities {
        let classes = 7;
        let mut data = Vec::new();
        for &(class, p) in winners {
            let rest = (1.0 - p) / (classes - 1) as f32;
            data.extend((0..classes).map(|c| if c == class { p } else { rest }));
        }
        Probabilities::new(winners.len(), classes, data).unwrap()
    }

    #[test]
    fn merges_repeats_and_drops_blanks() {
        let output = steps(&[
            (0, 0.9),
            (1, 0.8),
            (1, 0.7),
            (3, 0.9),
            (0, 0.9),
            (3, 0.6),
            (4, 1.0),
        ]);
        let decoded = decode(&output, &characters(), None).unwrap();
        assert_eq!(decoded.text, "+662");
        assert_eq!(decoded.char_confidences, vec![0.8, 0.9, 0.6, 1.0]);
        assert_eq!(decoded.confidence, 0.825);
    }

    #[test]
    fn digit_sums_come_from_the_emitting_step() {
        // Step 0: "6" 0.6, blank 0.3, "2" 0.05, "A" 0.05. Step 1: "6" again (merged, not counted).
        // Step 2: "+" 0.5, "2" 0.2, "6" 0.1, blank 0.2.
        let mut data = vec![0.0f32; 21];
        data[3] = 0.6;
        data[0] = 0.3;
        data[4] = 0.05;
        data[5] = 0.05;
        data[7 + 3] = 0.9;
        data[7] = 0.1;
        data[14 + 1] = 0.5;
        data[14 + 4] = 0.2;
        data[14 + 3] = 0.1;
        data[14] = 0.2;
        let output = Probabilities::new(3, 7, data).unwrap();
        let decoded = decode(&output, &characters(), None).unwrap();
        assert_eq!(decoded.text, "6+");
        assert_eq!(decoded.char_confidences, vec![0.6, 0.5]);
        assert_eq!(decoded.char_digit_sums.len(), 2);
        assert!((decoded.char_digit_sums[0] - 0.65).abs() < 1e-6);
        assert!((decoded.char_digit_sums[1] - 0.3).abs() < 1e-6);
        let share = among_digits(decoded.char_confidences[0], decoded.char_digit_sums[0]).unwrap();
        assert!((share - 0.6 / 0.65).abs() < 1e-6);
    }

    #[test]
    fn candidates_are_the_three_strongest_classes_of_the_emitting_step() {
        // Step 0: "6" 0.6, blank 0.25, "2" 0.1, "A" 0.05. Step 1: "6" again (merged, not counted).
        // Step 2: "+" 0.5, "2" 0.2 and "6" 0.2 (tie: the lower class first), blank 0.1.
        let mut data = vec![0.0f32; 21];
        data[3] = 0.6;
        data[0] = 0.25;
        data[4] = 0.1;
        data[5] = 0.05;
        data[7 + 3] = 0.9;
        data[7] = 0.1;
        data[14 + 1] = 0.5;
        data[14 + 4] = 0.2;
        data[14 + 3] = 0.2;
        data[14] = 0.1;
        let output = Probabilities::new(3, 7, data).unwrap();
        let decoded = decode(&output, &characters(), None).unwrap();
        assert_eq!(decoded.text, "6+");
        let candidate = |class, probability| Candidate { class, probability };
        assert_eq!(
            decoded.char_candidates,
            vec![
                [candidate(3, 0.6), candidate(0, 0.25), candidate(4, 0.1)],
                [candidate(1, 0.5), candidate(3, 0.2), candidate(4, 0.2)],
            ]
        );
        for (candidates, confidence) in decoded
            .char_candidates
            .iter()
            .zip(&decoded.char_confidences)
        {
            assert_eq!(candidates[0].probability, *confidence);
        }
    }

    #[test]
    fn candidates_cover_the_whole_row_with_an_allowed_set() {
        // "A" leads the step, "2" is emitted under the allowed set: the candidates still name "A".
        let mut data = vec![0.0f32; 7];
        data[5] = 0.5;
        data[4] = 0.3;
        data[0] = 0.2;
        let output = Probabilities::new(1, 7, data).unwrap();
        let list = characters();
        let set = AllowedSet::new(&list, "62").unwrap();
        let decoded = decode(&output, &list, Some(&set)).unwrap();
        assert_eq!(decoded.text, "2");
        let classes: Vec<usize> = decoded.char_candidates[0].iter().map(|c| c.class).collect();
        assert_eq!(classes, vec![5, 4, 0]);
    }

    #[test]
    fn a_row_shorter_than_the_candidates_pads_with_a_zero_blank() {
        let list = CharacterList::from_metadata("A").unwrap();
        // Classes: 0 blank, 1 "A", 2 space; only three, so all of them are candidates.
        let output = Probabilities::new(1, 3, vec![0.1, 0.8, 0.1]).unwrap();
        let decoded = decode(&output, &list, None).unwrap();
        assert_eq!(
            decoded.char_candidates[0],
            [
                Candidate {
                    class: 1,
                    probability: 0.8
                },
                Candidate {
                    class: 0,
                    probability: 0.1
                },
                Candidate {
                    class: 2,
                    probability: 0.1
                },
            ]
        );
        assert_eq!(
            top_candidates(&[0.7, 0.3]),
            [
                Candidate {
                    class: 0,
                    probability: 0.7
                },
                Candidate {
                    class: 1,
                    probability: 0.3
                },
                Candidate {
                    class: BLANK,
                    probability: 0.0
                },
            ]
        );
    }

    #[test]
    fn digit_sums_are_the_same_with_an_allowed_set() {
        let output = steps(&[(3, 0.7), (0, 0.9), (4, 0.8)]);
        let list = characters();
        let set = AllowedSet::new(&list, "62").unwrap();
        let free = decode(&output, &list, None).unwrap();
        let restricted = decode(&output, &list, Some(&set)).unwrap();
        assert_eq!(free.char_digit_sums, restricted.char_digit_sums);
        assert_eq!(free.char_digit_sums.len(), 2);
    }

    #[test]
    fn a_fullwidth_competitor_counts_in_the_digit_sum() {
        // Classes: 0 blank, 1 "1", 2 "７" (fullwidth 7), 3 "A". The model nearly read the `1`
        // as a 7: its share among the digit forms is about 0.61, not 1.
        let list = CharacterList::from_metadata("1\n７\nA").unwrap();
        let output = Probabilities::new(1, 5, vec![0.01, 0.6, 0.39, 0.0, 0.0]).unwrap();
        let set = AllowedSet::new(&list, "1").unwrap();
        for decoded in [
            decode(&output, &list, None).unwrap(),
            decode(&output, &list, Some(&set)).unwrap(),
        ] {
            assert_eq!(decoded.text, "1");
            assert_eq!(decoded.char_confidences, vec![0.6]);
            assert!((decoded.char_digit_sums[0] - 0.99).abs() < 1e-6);
            let share = among_digits(0.6, decoded.char_digit_sums[0]).unwrap();
            assert!(share < 0.62, "{share}");
        }
    }

    #[test]
    fn among_digits_needs_a_positive_finite_sum() {
        assert_eq!(among_digits(0.5, 0.5), Some(1.0));
        assert_eq!(among_digits(0.3, 0.6), Some(0.5));
        assert_eq!(among_digits(0.0, 0.0), None);
        assert_eq!(among_digits(0.5, 0.0), None);
        assert_eq!(among_digits(0.5, -0.1), None);
        assert_eq!(among_digits(f32::NAN, 0.5), None);
        assert_eq!(among_digits(0.5, f32::NAN), None);
        // The quotient overflows to infinity.
        assert_eq!(among_digits(0.5, f32::from_bits(1)), None);
    }

    #[test]
    fn a_blank_separates_a_doubled_character() {
        let output = steps(&[(3, 0.9), (3, 0.9), (0, 0.9), (3, 0.9)]);
        assert_eq!(decode(&output, &characters(), None).unwrap().text, "66");
    }

    #[test]
    fn all_blank_is_an_empty_text_with_zero_confidence() {
        let output = steps(&[(0, 0.99), (0, 0.98), (0, 0.97)]);
        let decoded = decode(&output, &characters(), None).unwrap();
        assert_eq!(decoded.text, "");
        assert_eq!(decoded.confidence, 0.0);
        assert!(decoded.char_confidences.is_empty());
    }

    #[test]
    fn zero_steps_is_an_empty_text() {
        let output = Probabilities::new(0, 7, vec![]).unwrap();
        assert_eq!(decode(&output, &characters(), None).unwrap().text, "");
    }

    #[test]
    fn decodes_the_space_class() {
        let output = steps(&[(3, 0.9), (6, 0.9), (4, 0.9)]);
        assert_eq!(decode(&output, &characters(), None).unwrap().text, "6 2");
    }

    #[test]
    fn allowed_set_falls_back_to_the_best_allowed_class() {
        // Step 2: "A" leads with 0.5, "2" is the best allowed class with 0.3, blank has 0.2.
        let mut data = vec![0.0f32; 21];
        data[3] = 1.0;
        data[7 + 5] = 0.5;
        data[7 + 4] = 0.3;
        data[7] = 0.2;
        data[14 + 1] = 1.0;
        let output = Probabilities::new(3, 7, data).unwrap();
        let list = characters();
        assert_eq!(decode(&output, &list, None).unwrap().text, "6A+");
        let set = AllowedSet::new(&list, "+/62").unwrap();
        let decoded = decode(&output, &list, Some(&set)).unwrap();
        assert_eq!(decoded.text, "62+");
        assert_eq!(decoded.char_confidences, vec![1.0, 0.3, 1.0]);
    }

    #[test]
    fn allowed_set_falls_back_to_the_blank() {
        // Step 2: "A" leads, the blank beats every allowed class, so nothing is emitted there
        // and the two "6" steps on either side stay separate characters.
        let mut data = vec![0.0f32; 21];
        data[3] = 1.0;
        data[7 + 5] = 0.6;
        data[7] = 0.3;
        data[7 + 3] = 0.1;
        data[14 + 3] = 1.0;
        let output = Probabilities::new(3, 7, data).unwrap();
        let list = characters();
        let set = AllowedSet::new(&list, "+/62").unwrap();
        assert_eq!(decode(&output, &list, None).unwrap().text, "6A6");
        assert_eq!(decode(&output, &list, Some(&set)).unwrap().text, "66");
    }

    #[test]
    fn allowed_set_from_a_longer_list_is_refused() {
        let other = CharacterList::from_metadata("+\n/\n6\n2\nA\nB").unwrap();
        let set = AllowedSet::new(&other, "+/62").unwrap();
        let output = steps(&[(3, 0.9)]);
        assert_eq!(
            decode(&output, &characters(), Some(&set)),
            Err(Error::AllowedSetMismatch)
        );
    }

    #[test]
    fn allowed_set_from_a_list_of_the_same_length_is_refused() {
        // Same five entries in another order: "6" and "2" have other class numbers here.
        let other = CharacterList::from_metadata("2\n6\n/\n+\nA").unwrap();
        assert_eq!(other.class_count(), characters().class_count());
        let set = AllowedSet::new(&other, "+/62").unwrap();
        let output = steps(&[(3, 0.9)]);
        assert_eq!(
            decode(&output, &characters(), Some(&set)),
            Err(Error::AllowedSetMismatch)
        );
    }

    #[test]
    fn allowed_set_from_an_equal_list_is_accepted() {
        // Built from a separately parsed copy of the same text, as a second load of a model gives.
        let set = AllowedSet::new(&characters(), "+/62").unwrap();
        let output = steps(&[(3, 0.9), (0, 0.9), (4, 0.9)]);
        assert_eq!(
            decode(&output, &characters(), Some(&set)).unwrap().text,
            "62"
        );
    }

    #[test]
    fn nan_anywhere_is_an_error() {
        for index in [0, 3, 20] {
            let mut data = vec![0.1f32; 21];
            data[index] = f32::NAN;
            assert_eq!(
                Probabilities::new(3, 7, data),
                Err(Error::NonFiniteOutput {
                    step: index / 7,
                    class: index % 7
                })
            );
        }
    }

    #[test]
    fn infinity_anywhere_is_an_error() {
        for (index, value) in [
            (0, f32::INFINITY),
            (11, f32::NEG_INFINITY),
            (20, f32::INFINITY),
        ] {
            let mut data = vec![0.1f32; 21];
            data[index] = value;
            assert_eq!(
                Probabilities::new(3, 7, data),
                Err(Error::NonFiniteOutput {
                    step: index / 7,
                    class: index % 7
                })
            );
        }
    }

    #[test]
    fn allowed_set_rejects_unknown_characters() {
        assert_eq!(
            AllowedSet::new(&characters(), "+9"),
            Err(Error::UnknownCharacter('9'))
        );
    }

    #[test]
    fn class_count_must_match_the_list() {
        let output = Probabilities::new(1, 5, vec![0.2; 5]).unwrap();
        assert_eq!(
            decode(&output, &characters(), None),
            Err(Error::ClassCountMismatch {
                model: 5,
                characters: 7
            })
        );
    }

    #[test]
    fn rejects_output_of_the_wrong_length() {
        assert!(Probabilities::new(2, 7, vec![0.0; 13]).is_err());
        assert!(Probabilities::new(1, 0, vec![]).is_err());
    }

    #[test]
    fn confidence_rounds_like_numpy() {
        assert_eq!(round5(0.123_456), 0.12346);
        assert_eq!(round5(0.0), 0.0);
    }
}
