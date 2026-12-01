//! The model's class list.
//!
//! PaddleOCR ONNX exports carry their characters in the metadata entry `character`, one per
//! line. RapidOCR reads it with Python's `str.splitlines()`, then puts the CTC blank in front
//! (class 0) and a space at the end (the last class). For PP-OCRv6 small that is 18708 lines,
//! so the model has 18710 classes. The same layout is kept here so a class number means the same
//! character as in the Python check.

use std::hash::{DefaultHasher, Hash, Hasher};

use crate::Error;

/// The metadata key that holds the character list.
pub const METADATA_KEY: &str = "character";

/// Class 0 of every CTC output.
pub const BLANK: usize = 0;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CharacterList {
    /// Classes 1..=len; the blank and the trailing space are implied.
    entries: Vec<String>,
    /// Identifies these entries, so an [`crate::ctc::AllowedSet`] built for one model is not
    /// used with another whose class numbers mean other characters.
    fingerprint: u64,
    /// The classes whose text is one character that NFKC maps to an ASCII digit ([`digit_form`]):
    /// the denominator of a digit's confidence among the digit classes
    /// ([`crate::ctc::Decoded::char_digit_sums`]). Found once here, since searching the 18,708
    /// entries on every read would cost more than the sum.
    digit_classes: Vec<usize>,
}

impl CharacterList {
    /// Parses the metadata text exactly as RapidOCR does.
    pub fn from_metadata(text: &str) -> Result<Self, Error> {
        let entries: Vec<String> = split_lines(text).map(str::to_owned).collect();
        if entries.is_empty() {
            return Err(Error::EmptyCharacterList);
        }
        // SipHash with fixed keys: the same entries give the same value within this build, and
        // the value is never stored or compared across builds.
        let mut hasher = DefaultHasher::new();
        entries.hash(&mut hasher);
        let mut digit_classes = Vec::new();
        for digit in 0..=9 {
            digit_classes.extend(
                entries
                    .iter()
                    .enumerate()
                    .filter(|(_, entry)| single_digit_form(entry) == Some(digit))
                    .map(|(i, _)| i + 1),
            );
        }
        Ok(Self {
            entries,
            fingerprint: hasher.finish(),
            digit_classes,
        })
    }

    /// Every class whose text is one character with a digit form ([`digit_form`]), grouped by
    /// that digit, `0` first. The PP-OCRv6 small list has 49: the ten ASCII digits, ten
    /// superscripts (`¹²³`, U+2070, U+2074..U+2079), ten subscripts, nine circled digits (`①` to
    /// `⑨`) and ten fullwidth digits.
    pub fn digit_classes(&self) -> &[usize] {
        &self.digit_classes
    }

    /// A 64-bit hash of the entries: two different lists get the same value only by a collision.
    pub fn fingerprint(&self) -> u64 {
        self.fingerprint
    }

    /// Number of model classes: the entries plus the blank and the space.
    pub fn class_count(&self) -> usize {
        self.entries.len() + 2
    }

    /// The text of a class; `None` for the blank and for numbers past the end.
    pub fn symbol(&self, class: usize) -> Option<&str> {
        if class == BLANK {
            None
        } else if class == self.entries.len() + 1 {
            Some(" ")
        } else {
            self.entries.get(class - 1).map(String::as_str)
        }
    }

    /// Every class whose text is exactly `c`.
    pub fn classes_of(&self, c: char) -> Vec<usize> {
        let mut buffer = [0u8; 4];
        let wanted: &str = c.encode_utf8(&mut buffer);
        (1..self.class_count())
            .filter(|&class| self.symbol(class) == Some(wanted))
            .collect()
    }
}

/// The ASCII digit that NFKC maps `c` to, when it maps it to exactly one ASCII digit: the digits
/// themselves and every compatibility form of one in Unicode 15.1 (superscript, subscript,
/// circled, fullwidth, mathematical and segmented digits; 110 code points with the ASCII ones).
/// A weak digit whose missing probability went to another digit's fullwidth or superscript form
/// was nearly read as that digit, so these forms count as digits in the among-digits denominator.
/// Listed here rather than normalised, so no Unicode table crate is needed.
pub fn digit_form(c: char) -> Option<u8> {
    let cp = u32::from(c);
    let from = |base: u32| u8::try_from(cp - base).ok();
    match cp {
        0x30..=0x39 => from(0x30),
        0xB2 => Some(2),
        0xB3 => Some(3),
        0xB9 => Some(1),
        0x2070 => Some(0),
        0x2074..=0x2079 => from(0x2070),
        0x2080..=0x2089 => from(0x2080),
        0x2460..=0x2468 => from(0x245F),
        0x24EA => Some(0),
        0xFF10..=0xFF19 => from(0xFF10),
        0x1D7CE..=0x1D7FF => u8::try_from((cp - 0x1D7CE) % 10).ok(),
        0x1FBF0..=0x1FBF9 => from(0x1FBF0),
        _ => None,
    }
}

/// [`digit_form`] of an entry that is exactly one character.
fn single_digit_form(entry: &str) -> Option<u8> {
    let mut chars = entry.chars();
    match (chars.next(), chars.next()) {
        (Some(c), None) => digit_form(c),
        _ => None,
    }
}

/// Python's `str.splitlines()`: every line boundary it knows, and no empty item after a
/// trailing boundary.
fn split_lines(text: &str) -> impl Iterator<Item = &str> {
    let mut rest = text;
    std::iter::from_fn(move || {
        if rest.is_empty() {
            return None;
        }
        match rest.char_indices().find(|&(_, c)| is_line_boundary(c)) {
            Some((at, c)) => {
                let line = rest.get(..at).unwrap_or_default();
                let mut next = at + c.len_utf8();
                if c == '\r' && rest.get(next..next + 1) == Some("\n") {
                    next += 1;
                }
                rest = rest.get(next..).unwrap_or_default();
                Some(line)
            }
            None => {
                let line = rest;
                rest = "";
                Some(line)
            }
        }
    })
}

fn is_line_boundary(c: char) -> bool {
    matches!(
        c,
        '\n' | '\r'
            | '\u{0b}'
            | '\u{0c}'
            | '\u{1c}'
            | '\u{1d}'
            | '\u{1e}'
            | '\u{85}'
            | '\u{2028}'
            | '\u{2029}'
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn blank_first_and_space_last() {
        let list = CharacterList::from_metadata("+\n/\n0\n1").unwrap();
        assert_eq!(list.class_count(), 6);
        assert_eq!(list.symbol(0), None);
        assert_eq!(list.symbol(1), Some("+"));
        assert_eq!(list.symbol(4), Some("1"));
        assert_eq!(list.symbol(5), Some(" "));
        assert_eq!(list.symbol(6), None);
    }

    #[test]
    fn splits_like_python_splitlines() {
        let list = CharacterList::from_metadata("a\r\nb\rc\u{2028}d\u{85}e\n").unwrap();
        let symbols: Vec<_> = (1..=5).map(|c| list.symbol(c).unwrap()).collect();
        assert_eq!(symbols, ["a", "b", "c", "d", "e"]);
        // A trailing newline adds no empty entry, so the space is class 6.
        assert_eq!(list.class_count(), 7);
    }

    #[test]
    fn keeps_empty_lines_between_boundaries() {
        let list = CharacterList::from_metadata("a\n\nb").unwrap();
        assert_eq!(list.symbol(2), Some(""));
        assert_eq!(list.class_count(), 5);
    }

    #[test]
    fn multibyte_entries_survive() {
        let list = CharacterList::from_metadata("屋\n敷\n\u{1f694}").unwrap();
        assert_eq!(list.symbol(3), Some("\u{1f694}"));
        assert_eq!(list.classes_of('敷'), vec![2]);
    }

    #[test]
    fn empty_text_is_an_error() {
        assert_eq!(
            CharacterList::from_metadata(""),
            Err(Error::EmptyCharacterList)
        );
    }

    #[test]
    fn finds_the_space_class() {
        let list = CharacterList::from_metadata("a\nb").unwrap();
        assert_eq!(list.classes_of(' '), vec![3]);
        assert!(list.classes_of('z').is_empty());
    }

    #[test]
    fn digit_classes_are_the_single_character_digit_forms_in_digit_order() {
        // A digit with a suffix is no digit form; a fullwidth digit and a superscript are.
        let list = CharacterList::from_metadata("9\n+\n0\n４\n1a\n⁴\n4\n9\n①").unwrap();
        assert_eq!(list.digit_classes(), &[3, 9, 4, 6, 7, 1, 8]);
        let none = CharacterList::from_metadata("a\nb\n10\n⑩").unwrap();
        assert!(none.digit_classes().is_empty());
    }

    #[test]
    fn digit_forms_are_the_nfkc_digits_of_unicode_15_1() {
        let forms: Vec<u8> = (0..=0x10FFFF)
            .filter_map(char::from_u32)
            .filter_map(digit_form)
            .collect();
        // Python 3.13, unicodedata 15.1: 110 code points NFKC-normalise to one ASCII digit,
        // eleven for each digit.
        assert_eq!(forms.len(), 110);
        for d in 0..=9u8 {
            assert_eq!(forms.iter().filter(|&&f| f == d).count(), 11, "{d}");
        }
        for (c, d) in [
            ('０', 0),
            ('７', 7),
            ('¹', 1),
            ('²', 2),
            ('³', 3),
            ('⁰', 0),
            ('₉', 9),
            ('①', 1),
            ('⑨', 9),
            ('⓪', 0),
            ('𝟎', 0),
            ('𝟿', 9),
            ('🯹', 9),
        ] {
            assert_eq!(digit_form(c), Some(d), "{c}");
        }
        for c in ['a', '⑩', '⁺', '/', '٣', 'Ⅶ'] {
            assert_eq!(digit_form(c), None, "{c}");
        }
    }
}
