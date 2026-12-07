use crate::budget::{Budget, OutOfMemory};
use crate::decode::{DecodeError, Source};

pub const REPL: u32 = 0xFFFD;

#[inline]
pub fn string_plain(b: u8) -> bool {
    b < 0x80 && b != b'"' && b != b'\\'
}

#[inline]
pub fn literal_plain(b: u8) -> bool {
    (0x21..0x80).contains(&b)
        && !matches!(b, b'"' | b',' | b':' | b'[' | b'\\' | b']' | b'{' | b'}')
}

pub struct Text<'a> {
    source: Box<dyn Source + 'a>,
    buf: Vec<u8>,
    pos: usize,
    len: usize,
    read_size: usize,
    eof: bool,
    ended: bool,
    consumed: u64,
    peeked: Option<Option<u32>>,
    fast: bool,
}

impl<'a> Text<'a> {
    pub fn new(
        source: Box<dyn Source + 'a>,
        read_size: usize,
        fast: bool,
        budget: &Budget,
    ) -> Result<Text<'a>, OutOfMemory> {
        Ok(Text {
            source,
            buf: budget.filled(read_size.saturating_add(4), 0u8)?,
            pos: 0,
            len: 0,
            read_size,
            eof: false,
            ended: false,
            consumed: 0,
            peeked: None,
            fast,
        })
    }

    pub fn release(self, budget: &Budget) {
        let Text { source, buf, .. } = self;
        drop(source);
        budget.free(buf);
    }

    pub fn consumed(&self) -> u64 {
        self.consumed
    }

    pub fn drain(&mut self) -> Result<(), DecodeError> {
        self.pos = 0;
        self.len = 0;
        while !self.eof {
            let target = self.buf.get_mut(..self.read_size).unwrap_or_default();
            let n = self.source.read(target)?;
            if n == 0 {
                self.eof = true;
            }
            self.consumed = self.consumed.saturating_add(n as u64);
        }
        Ok(())
    }

    #[inline]
    pub fn plain_run(&mut self, max: usize, plain: impl Fn(u8) -> bool) -> &[u8] {
        if !self.fast || self.peeked.is_some() {
            return &[];
        }
        let start = self.pos;
        let limit = self.len.saturating_sub(start).saturating_sub(3).min(max);
        let n = self
            .buf
            .get(start..start.saturating_add(limit))
            .map_or(0, |window| {
                window
                    .iter()
                    .position(|&b| !plain(b))
                    .unwrap_or(window.len())
            });
        self.pos = start + n;
        self.buf.get(start..start + n).unwrap_or_default()
    }

    #[inline]
    pub fn ahead(&self) -> &[u8] {
        if !self.fast || self.peeked.is_some() {
            return &[];
        }
        self.buf
            .get(self.pos..self.len.saturating_sub(3))
            .unwrap_or_default()
    }

    #[inline]
    pub fn advance(&mut self, n: usize) {
        self.pos = self.pos.saturating_add(n).min(self.len);
    }

    #[inline]
    pub fn peek(&mut self) -> Result<Option<u32>, DecodeError> {
        if let Some(c) = self.peeked {
            return Ok(c);
        }
        let c = self.decode()?;
        self.peeked = Some(c);
        Ok(c)
    }

    #[inline]
    pub fn next(&mut self) -> Result<Option<u32>, DecodeError> {
        match self.peeked.take() {
            Some(c) => Ok(c),
            None => self.decode(),
        }
    }

    fn available(&mut self, want: usize) -> Result<usize, DecodeError> {
        while self.len - self.pos < want && !self.eof {
            if self.pos > 0 {
                self.buf.copy_within(self.pos..self.len, 0);
                self.len -= self.pos;
                self.pos = 0;
            }
            let end = self.len.saturating_add(self.read_size).min(self.buf.len());
            let target = self.buf.get_mut(self.len..end).unwrap_or_default();
            let n = self.source.read(target)?;
            if n == 0 {
                self.eof = true;
            }
            self.len += n;
            self.consumed = self.consumed.saturating_add(n as u64);
        }
        Ok(self.len - self.pos)
    }

    fn byte(&self, offset: usize) -> u8 {
        self.buf
            .get(self.pos.saturating_add(offset))
            .copied()
            .unwrap_or(0)
    }

    #[inline]
    fn decode(&mut self) -> Result<Option<u32>, DecodeError> {
        if self.fast
            && self.len.saturating_sub(self.pos) >= 4
            && let Some(&b) = self.buf.get(self.pos)
            && b < 0x80
        {
            self.pos += 1;
            return Ok(Some(u32::from(b)));
        }
        self.decode_char()
    }

    fn decode_char(&mut self) -> Result<Option<u32>, DecodeError> {
        if self.ended {
            return Ok(None);
        }
        let left = self.available(4)?;
        if left == 0 {
            self.ended = true;
            return Ok(None);
        }
        let b1 = self.byte(0);
        let (c, used, end) = decode_at(b1, left, |i| self.byte(i));
        self.pos += used.min(left);
        if end {
            self.ended = true;
            self.pos = self.len;
        }
        Ok(Some(c))
    }
}

fn cont(b: u8) -> bool {
    b & 0xC0 == 0x80
}

fn decode_at(b1: u8, left: usize, at: impl Fn(usize) -> u8) -> (u32, usize, bool) {
    if b1 < 0x80 {
        return (u32::from(b1), 1, false);
    }
    if (0xC2..=0xDF).contains(&b1) {
        if left >= 2 {
            let b2 = at(1);
            if !cont(b2) {
                return (REPL, 1, false);
            }
            return ((u32::from(b1 & 0x1F) << 6) | u32::from(b2 & 0x3F), 2, false);
        }
        return (REPL, 1, true);
    }
    if (0xE0..=0xEF).contains(&b1) {
        if left >= 3 {
            let b2 = at(1);
            let b3 = at(2);
            let overlong = b1 == 0xE0 && b2 & 0xE0 == 0x80;
            if overlong || !cont(b2) || !cont(b3) {
                let used = if overlong || !cont(b2) { 1 } else { 2 };
                return (REPL, used, false);
            }
            let c =
                (u32::from(b1 & 0x0F) << 12) | (u32::from(b2 & 0x3F) << 6) | u32::from(b3 & 0x3F);
            if (0xD800..=0xDFFF).contains(&c) {
                return (REPL, 3, false);
            }
            return (c, 3, false);
        }
        if left == 2 {
            let b2 = at(1);
            if (b1 == 0xE0 && b2 & 0xE0 == 0x80) || !cont(b2) {
                return (REPL, 1, false);
            }
        }
        return (REPL, left, true);
    }
    if (0xF0..=0xF7).contains(&b1) {
        if left >= 4 {
            let b2 = at(1);
            let b3 = at(2);
            let b4 = at(3);
            let c = (u32::from(b1 & 0x07) << 18)
                | (u32::from(b2 & 0x3F) << 12)
                | (u32::from(b3 & 0x3F) << 6)
                | u32::from(b4 & 0x3F);
            if !cont(b2) || !cont(b3) || !cont(b4) || !(0x10000..=0x10FFFF).contains(&c) {
                let used = if b1 > 0xF4
                    || (b1 == 0xF0 && !(0x90..=0xBF).contains(&b2))
                    || (b1 == 0xF4 && b2 & 0xF0 != 0x80)
                    || !cont(b2)
                {
                    1
                } else if !cont(b3) {
                    2
                } else {
                    3
                };
                return (REPL, used, false);
            }
            return (c, 4, false);
        }
        if b1 > 0xF4 {
            return (REPL, 1, false);
        }
        if left >= 2 {
            let b2 = at(1);
            let bad = (b1 == 0xF0 && !(0x90..=0xBF).contains(&b2))
                || (b1 == 0xF4 && b2 & 0xF0 != 0x80)
                || !cont(b2);
            if bad {
                return (REPL, 1, false);
            }
            if left == 3 && !cont(at(2)) {
                return (REPL, 2, false);
            }
        }
        return (REPL, left, true);
    }
    (REPL, 1, false)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run(bytes: &[u8]) -> Vec<u32> {
        let mut out = Vec::new();
        let mut pos = 0;
        while pos < bytes.len() {
            let left = bytes.len() - pos;
            let at = |i: usize| bytes.get(pos + i).copied().unwrap_or(0);
            let (c, used, end) = decode_at(at(0), left, at);
            out.push(c);
            if end {
                break;
            }
            pos += used;
        }
        out
    }

    #[test]
    fn near_the_end() {
        assert_eq!(run(&[b'b', 0xF0, 0x9F, b'}']), vec![98, REPL, 125]);
        assert_eq!(run(&[b'b', 0xF0, 0x9F, 0x98]), vec![98, REPL]);
        assert_eq!(run(&[b'b', 0xE3, b'}']), vec![98, REPL, 125]);
        assert_eq!(run(&[b'b', 0xE3, 0x81]), vec![98, REPL]);
        assert_eq!(run(&[0xF0, 0x9F, 0x98, 0x80]), vec![0x1F600]);
        assert_eq!(run(&[0xED, 0xA0, 0x80]), vec![REPL]);
        assert_eq!(run(&[0xF4, 0x90, 0x80, 0x80]), vec![REPL; 4]);
        assert_eq!(run(&[0xE0, 0x80, 0x80]), vec![REPL; 3]);
    }
}
