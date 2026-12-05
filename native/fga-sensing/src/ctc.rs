// docs/agents/rust-native.md

use crate::Error;
use crate::charset::{BLANK, CharacterList};

// docs/agents/rust-native.md
#[derive(Debug, Clone, PartialEq)]
pub struct Probabilities {
    steps: usize,
    classes: usize,
    data: Vec<f32>,
}

impl Probabilities {
    // docs/agents/rust-native.md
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

    // #570
    pub fn row(&self, step: usize) -> Option<&[f32]> {
        self.data.chunks_exact(self.classes).nth(step)
    }

    fn rows(&self) -> impl Iterator<Item = &[f32]> {
        self.data.chunks_exact(self.classes)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AllowedSet {
    classes: Vec<usize>,
    class_count: usize,
    fingerprint: u64,
}

impl AllowedSet {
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
    pub text: String,
    // docs/agents/rust-native.md
    pub confidence: f64,
    pub char_confidences: Vec<f32>,
    pub char_digit_sums: Vec<f32>,
    // #803
    pub char_candidates: Vec<[Candidate; CANDIDATES]>,
    // docs/agents/rust-native.md
    pub char_step_sums: Vec<f32>,
    // #803
    // docs/agents/rust-native.md
    pub char_step_mins: Vec<f32>,
}

pub const CANDIDATES: usize = 3;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Candidate {
    pub class: usize,
    pub probability: f32,
}

// docs/qa/engine-digit-recovery.md
pub fn among_digits(probability: f32, digit_sum: f32) -> Option<f32> {
    let share = probability / digit_sum;
    (probability.is_finite() && digit_sum > 0.0 && share.is_finite()).then_some(share)
}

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

// docs/agents/rust-native.md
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

// docs/agents/rust-native.md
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

    fn characters() -> CharacterList {
        CharacterList::from_metadata("+\n/\n6\n2\nA").unwrap()
    }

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
