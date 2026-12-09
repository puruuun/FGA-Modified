use crate::canon;
use crate::store::{ABSENT, ARR, LIT, OBJ, REPL_BYTE, STR, key_end};
use crate::write::{Entry, entries, items, tag};

pub(crate) fn present(tape: &[u8], at: Option<usize>) -> Option<usize> {
    at.filter(|&a| tag(tape, a) != ABSENT)
}

pub(crate) fn field(tape: &[u8], object: usize, key: &[u8]) -> Option<usize> {
    if tag(tape, object) != OBJ {
        return None;
    }
    present(
        tape,
        entries(tape, object)
            .find(|e| e.key == key)
            .map(|e| e.value),
    )
}

pub(crate) fn object(tape: &[u8], at: Option<usize>) -> Option<usize> {
    at.filter(|&a| tag(tape, a) == OBJ)
}

pub(crate) fn array(tape: &[u8], at: Option<usize>) -> Option<usize> {
    at.filter(|&a| tag(tape, a) == ARR)
}

pub(crate) fn live(tape: &[u8], object: usize) -> impl Iterator<Item = Entry<'_>> + '_ {
    let is_object = tag(tape, object) == OBJ;
    entries(tape, object)
        .take_while(move |_| is_object)
        .filter(move |e| tag(tape, e.value) != ABSENT)
}

pub(crate) fn objects_in(tape: &[u8], array: usize) -> impl Iterator<Item = usize> + '_ {
    items(tape, array).filter(move |&i| tag(tape, i) == OBJ)
}

fn scalar(tape: &[u8], at: usize) -> &[u8] {
    let stop = key_end(tape, at + 1);
    tape.get(at + 1..stop).unwrap_or_default()
}

pub(crate) fn is_primitive(tape: &[u8], at: usize) -> bool {
    matches!(tag(tape, at), STR | LIT)
}

pub(crate) fn content(tape: &[u8], at: Option<usize>) -> Option<&[u8]> {
    let at = at?;
    match tag(tape, at) {
        STR => Some(scalar(tape, at)),
        LIT => {
            let bytes = scalar(tape, at);
            (bytes != b"null").then_some(bytes)
        }
        _ => None,
    }
}

pub(crate) fn long(tape: &[u8], at: Option<usize>) -> Option<i64> {
    let at = at?;
    if !is_primitive(tape, at) {
        return None;
    }
    canon::long_or_null(scalar(tape, at))
}

pub(crate) fn longs(tape: &[u8], at: Option<usize>) -> Vec<i64> {
    match array(tape, at) {
        Some(list) => items(tape, list)
            .filter_map(|i| long(tape, Some(i)))
            .collect(),
        None => Vec::new(),
    }
}

pub(crate) fn is_blank(bytes: &[u8]) -> bool {
    match std::str::from_utf8(bytes) {
        Ok(s) => s.chars().all(crate::plan::is_kotlin_whitespace),
        Err(_) => false,
    }
}

pub(crate) fn owned(bytes: &[u8]) -> Vec<u8> {
    if !bytes.contains(&REPL_BYTE) {
        return bytes.to_vec();
    }
    let mut out = Vec::with_capacity(bytes.len() + 8);
    for &b in bytes {
        if b == REPL_BYTE {
            out.extend_from_slice("\u{FFFD}".as_bytes());
        } else {
            out.push(b);
        }
    }
    out
}

pub(crate) fn utf16_units(bytes: &[u8]) -> Utf16Units<'_> {
    Utf16Units {
        bytes,
        at: 0,
        low: None,
    }
}

pub(crate) struct Utf16Units<'b> {
    bytes: &'b [u8],
    at: usize,
    low: Option<u16>,
}

impl Iterator for Utf16Units<'_> {
    type Item = u16;

    fn next(&mut self) -> Option<u16> {
        if let Some(low) = self.low.take() {
            return Some(low);
        }
        let first = *self.bytes.get(self.at)?;
        let byte =
            |i: usize| u32::from(self.bytes.get(self.at + i).copied().unwrap_or(0x80) & 0x3F);
        let (code, len) = match first {
            0x00..=0x7F => (u32::from(first), 1),
            REPL_BYTE => (0xFFFD, 1),
            0xC0..=0xDF => ((u32::from(first & 0x1F) << 6) | byte(1), 2),
            0xE0..=0xEF => (
                (u32::from(first & 0x0F) << 12) | (byte(1) << 6) | byte(2),
                3,
            ),
            0xF0..=0xF7 => (
                (u32::from(first & 0x07) << 18) | (byte(1) << 12) | (byte(2) << 6) | byte(3),
                4,
            ),
            _ => (0xFFFD, 1),
        };
        self.at += len;
        if code >= 0x10000 {
            let v = code - 0x10000;
            self.low = Some(0xDC00 | (v & 0x3FF) as u16);
            return Some(0xD800 | ((v >> 10) & 0x3FF) as u16);
        }
        Some(code as u16)
    }
}

pub(crate) fn utf16_order(a: &[u8], b: &[u8]) -> std::cmp::Ordering {
    utf16_units(a).cmp(utf16_units(b))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn utf16_order_puts_a_supplementary_character_before_a_high_bmp_one() {
        let emoji = "\u{1F600}".as_bytes();
        let high = "\u{FF21}".as_bytes();
        assert_eq!(utf16_order(emoji, high), std::cmp::Ordering::Less);
        assert_eq!(utf16_order(b"10", b"2"), std::cmp::Ordering::Less);
        assert_eq!(utf16_order(b"", b"a"), std::cmp::Ordering::Less);
    }

    #[test]
    fn utf16_units_read_a_lone_surrogate_as_one_unit() {
        let lone = [0xED, 0xA0, 0x80];
        assert_eq!(utf16_units(&lone).collect::<Vec<_>>(), vec![0xD800]);
    }

    #[test]
    fn owned_turns_the_replacement_marker_into_the_character() {
        assert_eq!(owned(&[b'a', REPL_BYTE]), "a\u{FFFD}".as_bytes());
        assert!(is_blank(b" \t"));
        assert!(!is_blank(&[REPL_BYTE]));
    }
}
