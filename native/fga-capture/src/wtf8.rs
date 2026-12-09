use crate::element::utf16_units;
use crate::meter::{Meter, Metered, Over};
use crate::write::{self, Sink};

#[derive(Clone, Debug, Default, PartialEq, Eq, Hash)]
pub struct Wtf8(Vec<u8>);

fn lone_at(bytes: &[u8], i: usize) -> bool {
    bytes.get(i) == Some(&0xED) && bytes.get(i + 1).is_some_and(|&n| n >= 0xA0)
}

impl Wtf8 {
    pub fn from_utf16(units: &[u16]) -> Wtf8 {
        let mut out = Vec::new();
        Wtf8::encode(units, &mut out);
        Wtf8(out)
    }

    pub fn from_utf16_within(units: &[u16], limit: usize) -> Result<Wtf8, Over> {
        Wtf8::from_utf16_metered(&mut Meter::new(limit), units)
    }

    pub(crate) fn from_utf16_metered(m: &mut Meter, units: &[u16]) -> Metered<Wtf8> {
        let mut out = m.exact(units.len().saturating_mul(3))?;
        Wtf8::encode(units, &mut out);
        Ok(Wtf8(out))
    }

    fn encode(units: &[u16], out: &mut Vec<u8>) {
        for unit in char::decode_utf16(units.iter().copied()) {
            match unit {
                Ok(c) => out.extend_from_slice(c.encode_utf8(&mut [0u8; 4]).as_bytes()),
                Err(lone) => {
                    let u = lone.unpaired_surrogate();
                    out.extend_from_slice(&[
                        0xE0 | (u >> 12) as u8,
                        0x80 | ((u >> 6) & 0x3F) as u8,
                        0x80 | (u & 0x3F) as u8,
                    ]);
                }
            }
        }
    }

    pub fn utf16(&self) -> impl Iterator<Item = u16> + '_ {
        utf16_units(&self.0)
    }

    pub fn as_bytes(&self) -> &[u8] {
        &self.0
    }

    pub fn len(&self) -> usize {
        self.0.len()
    }

    pub fn is_empty(&self) -> bool {
        self.0.is_empty()
    }

    pub fn capacity(&self) -> usize {
        self.0.capacity()
    }

    pub fn has_lone_surrogate(&self) -> bool {
        (0..self.0.len()).any(|i| lone_at(&self.0, i))
    }

    pub fn written(&self) -> String {
        let mut out = Vec::new();
        write::chars(&self.0, &mut out);
        String::from_utf8(out).unwrap_or_default()
    }

    pub(crate) fn written_len(&self) -> usize {
        let lone = (0..self.0.len()).filter(|&i| lone_at(&self.0, i)).count();
        self.0.len().saturating_sub(lone.saturating_mul(2))
    }

    pub(crate) fn copy(&self, m: &mut Meter) -> Metered<Wtf8> {
        Ok(Wtf8(m.bytes(&self.0)?))
    }

    pub(crate) fn copy_str(m: &mut Meter, text: &str) -> Metered<Wtf8> {
        Ok(Wtf8(m.bytes(text.as_bytes())?))
    }

    pub(crate) fn from_tape(m: &mut Meter, raw: &[u8]) -> Metered<Wtf8> {
        Ok(Wtf8(m.copy(raw)?))
    }

    pub(crate) fn write_json<S: Sink>(&self, sink: &mut S) {
        sink.put(b"\"");
        if sink.units() {
            write::units_text(&self.0, sink);
        } else {
            write::text(&self.0, sink);
        }
        sink.put(b"\"");
    }
}

impl From<&str> for Wtf8 {
    fn from(text: &str) -> Wtf8 {
        Wtf8(text.as_bytes().to_vec())
    }
}

impl PartialEq<str> for Wtf8 {
    fn eq(&self, other: &str) -> bool {
        self.0 == other.as_bytes()
    }
}

impl PartialEq<&str> for Wtf8 {
    fn eq(&self, other: &&str) -> bool {
        self.0 == other.as_bytes()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::store::REPL_BYTE;

    fn units(text: &str) -> Vec<u16> {
        text.encode_utf16().collect()
    }

    fn cases() -> Vec<Vec<u16>> {
        vec![
            units("a?b"),
            vec![0x61, 0xD800, 0x62],
            vec![0x61, 0xD801, 0x62],
            vec![0x61, 0xDC00, 0x62],
            vec![0x61, 0xDBFF, 0x62],
            vec![0x61, 0xDFFF, 0x62],
            vec![0x61, 0xD83D, 0xDE00, 0x62],
            vec![0x61, 0xDE00, 0xD83D, 0x62],
            vec![0x61, 0x62, 0xD83D],
            vec![0xD83D, 0xD83D, 0xDE00],
            vec![0xFFFD],
            units("a\u{FFFD}b"),
            units("한글 é 😀"),
            Vec::new(),
        ]
    }

    #[test]
    fn equal_bytes_are_equal_utf16_and_each_round_trips() {
        for a in &cases() {
            assert_eq!(&Wtf8::from_utf16(a).utf16().collect::<Vec<_>>(), a);
            for b in &cases() {
                assert_eq!(Wtf8::from_utf16(a) == Wtf8::from_utf16(b), a == b);
            }
        }
        assert_eq!(Wtf8::from_utf16(&units("a😀")), Wtf8::from("a😀"));
    }

    #[test]
    fn a_tape_string_is_the_same_value_as_its_utf16() {
        let mut m = Meter::new(1 << 20);
        let tape = [b'a', REPL_BYTE, 0xED, 0xA0, 0x80, b'b'];
        let read = Wtf8::from_tape(&mut m, &tape).unwrap();
        assert_eq!(read, Wtf8::from_utf16(&[0x61, 0xFFFD, 0xD800, 0x62]));
        assert_eq!(
            read.utf16().collect::<Vec<_>>(),
            [0x61, 0xFFFD, 0xD800, 0x62]
        );
    }

    #[test]
    fn a_lone_surrogate_is_written_as_a_question_mark() {
        let lone = Wtf8::from_utf16(&[0x61, 0xD800, 0x62]);
        assert_eq!(lone.written(), "a?b");
        assert_eq!(lone.written_len(), 3);
        assert!(lone.has_lone_surrogate());
        let reversed = Wtf8::from_utf16(&[0x61, 0xDE00, 0xD83D, 0x62]);
        assert_eq!(reversed.written(), "a??b");
        assert_eq!(reversed.written_len(), 4);
        let pair = Wtf8::from("a😀");
        assert_eq!(pair.written(), "a😀");
        assert_eq!(pair.written_len(), pair.len());
        assert!(!pair.has_lone_surrogate());
        let mut json = Vec::new();
        lone.write_json(&mut json);
        assert_eq!(json, b"\"a?b\"");
    }

    #[test]
    fn a_metered_conversion_charges_three_bytes_a_unit_and_gives_the_same_bytes() {
        for case in cases() {
            let limit = case.len() * 3;
            assert_eq!(
                Wtf8::from_utf16_within(&case, limit),
                Ok(Wtf8::from_utf16(&case))
            );
            if limit > 0 {
                assert_eq!(
                    Wtf8::from_utf16_within(&case, limit - 1),
                    Err(Over::TooLarge)
                );
            }
        }
        assert_eq!(Wtf8::from_utf16_within(&[], 0), Ok(Wtf8::default()));
    }

    #[test]
    fn a_refused_allocation_is_out_of_memory() {
        let mut meter = Meter::refusing_at(1_000, Some(0));
        assert_eq!(
            Wtf8::from_utf16_metered(&mut meter, &units("abc")),
            Err(Over::OutOfMemory)
        );
    }
}
