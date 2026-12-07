use crate::budget::Budget;
use crate::json::Fail;
use crate::text::{Text, literal_plain, string_plain};

const WINDOW: u64 = 16384;
const THRESHOLD: u64 = 128;
const RING: usize = 512;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Tok {
    Other,
    Str,
    Esc,
    Ws,
    Comma,
    Colon,
    BeginObj,
    EndObj,
    BeginArr,
    EndArr,
    Eof,
    Invalid,
}

pub fn class(c: u16) -> Tok {
    match c {
        0x22 => Tok::Str,
        0x5C => Tok::Esc,
        0x20 | 0x09 | 0x0A | 0x0D => Tok::Ws,
        0x2C => Tok::Comma,
        0x3A => Tok::Colon,
        0x7B => Tok::BeginObj,
        0x7D => Tok::EndObj,
        0x5B => Tok::BeginArr,
        0x5D => Tok::EndArr,
        0x00..=0x1F => Tok::Invalid,
        _ => Tok::Other,
    }
}

fn is_ws(c: u16) -> bool {
    class(c) == Tok::Ws
}

pub trait Units {
    fn unit(&mut self, u: u16) -> Result<(), Fail>;

    fn ascii(&mut self, run: &[u8]) -> Result<(), Fail> {
        for &b in run {
            self.unit(u16::from(b))?;
        }
        Ok(())
    }
}

pub struct Ignore;

impl Units for Ignore {
    fn unit(&mut self, _: u16) -> Result<(), Fail> {
        Ok(())
    }

    fn ascii(&mut self, _: &[u8]) -> Result<(), Fail> {
        Ok(())
    }
}

pub struct Scalar<'b> {
    pub key: Option<&'b [u8]>,
    pub string: bool,
    pub value: &'b [u8],
    pub len: usize,
    pub comma: bool,
}

#[inline]
fn plain_end(bytes: &[u8], from: usize, plain: impl Fn(u8) -> bool) -> Option<usize> {
    bytes
        .get(from..)?
        .iter()
        .position(|&b| !plain(b))
        .map(|at| from + at)
}

#[inline]
pub fn scan_key(b: &[u8]) -> Option<(&[u8], usize)> {
    if b.first() != Some(&b'"') {
        return None;
    }
    let stop = plain_end(b, 1, string_plain)?;
    if b.get(stop) != Some(&b'"') || b.get(stop + 1) != Some(&b':') {
        return None;
    }
    Some((b.get(1..stop)?, stop + 2))
}

#[inline]
pub fn scan_scalar(b: &[u8], keyed: bool) -> Option<Scalar<'_>> {
    let (key, i) = if keyed {
        let (key, i) = scan_key(b)?;
        (Some(key), i)
    } else {
        (None, 0)
    };
    let first = *b.get(i)?;
    let (string, value, next) = if first == b'"' {
        let stop = plain_end(b, i + 1, string_plain)?;
        if b.get(stop) != Some(&b'"') {
            return None;
        }
        (true, b.get(i + 1..stop)?, stop + 1)
    } else if literal_plain(first) {
        let stop = plain_end(b, i, literal_plain)?;
        (false, b.get(i..stop)?, stop)
    } else {
        return None;
    };
    let terminator = *b.get(next)?;
    if terminator >= 0x80 {
        return None;
    }
    let comma = terminator == b',';
    Some(Scalar {
        key,
        string,
        value,
        len: if comma { next + 1 } else { next },
        comma,
    })
}

pub struct Lexer<'t, 'a> {
    text: &'t mut Text<'a>,
    ring: [u16; RING],
    base: u64,
    filled: usize,
    done: bool,
    pos: u64,
    end: u64,
    stack: Vec<u64>,
    budget: &'t Budget,
}

impl<'t, 'a> Lexer<'t, 'a> {
    pub fn new(text: &'t mut Text<'a>, budget: &'t Budget) -> Lexer<'t, 'a> {
        Lexer {
            text,
            ring: [0; RING],
            base: 0,
            filled: 0,
            done: false,
            pos: 0,
            end: WINDOW,
            stack: Vec::new(),
            budget,
        }
    }

    pub fn release(&mut self) {
        self.budget.free(std::mem::take(&mut self.stack));
    }

    fn slot(at: u64) -> usize {
        (at % RING as u64) as usize
    }

    #[inline]
    fn unit(&mut self, p: u64) -> Result<Option<u16>, Fail> {
        if p < self.base {
            return Err(Fail::Internal);
        }
        let ahead = p - self.base;
        if ahead >= (RING - 2) as u64 {
            return Err(Fail::Internal);
        }
        while ahead >= self.filled as u64 {
            if self.done {
                return Ok(None);
            }
            match self.text.next()? {
                None => {
                    self.done = true;
                    return Ok(None);
                }
                Some(c) => {
                    if c >= 0x10000 {
                        let v = c - 0x10000;
                        self.put(0xD800 | ((v >> 10) & 0x3FF) as u16);
                        self.put(0xDC00 | (v & 0x3FF) as u16);
                    } else {
                        self.put(c as u16);
                    }
                }
            }
        }
        let at = Self::slot(self.base + ahead);
        Ok(self.ring.get(at).copied())
    }

    #[inline]
    fn put(&mut self, u: u16) {
        let at = Self::slot(self.base + self.filled as u64);
        if let Some(slot) = self.ring.get_mut(at) {
            *slot = u;
        }
        self.filled += 1;
    }

    #[inline]
    fn run(
        &mut self,
        p: u64,
        room: u64,
        plain: fn(u8) -> bool,
        out: &mut dyn Units,
    ) -> Result<u64, Fail> {
        if p != self.base || self.filled != 0 || self.done {
            return Ok(0);
        }
        let room = usize::try_from(room).unwrap_or(usize::MAX);
        let run = self.text.plain_run(room, plain);
        if run.is_empty() {
            return Ok(0);
        }
        out.ascii(run)?;
        let n = run.len() as u64;
        self.set_pos(p + n);
        Ok(n)
    }

    #[inline]
    pub fn fast_ahead(&self) -> &[u8] {
        if self.pos != self.base || self.filled != 0 || self.done {
            return &[];
        }
        let room = self.end.saturating_sub(THRESHOLD).saturating_sub(self.pos);
        let room = usize::try_from(room).unwrap_or(usize::MAX);
        let ahead = self.text.ahead();
        ahead.get(..room.min(ahead.len())).unwrap_or_default()
    }

    #[inline]
    pub fn advance(&mut self, n: usize) {
        self.text.advance(n);
        self.set_pos(self.pos + n as u64);
    }

    fn exists(&mut self, p: u64) -> Result<bool, Fail> {
        Ok(self.unit(p)?.is_some())
    }

    #[inline]
    fn set_pos(&mut self, p: u64) {
        if p > self.base {
            let drop = (p - self.base).min(self.filled as u64);
            self.base += drop;
            self.filled -= drop as usize;
            if p > self.base {
                self.base = p;
            }
        }
        self.pos = p;
    }

    #[inline]
    fn fetch(&mut self, p: u64) -> Result<Option<u16>, Fail> {
        let c = self.unit(p)?;
        if p >= self.end && c.is_some() {
            self.end = p + WINDOW;
        }
        Ok(c)
    }

    fn full_window(&mut self) -> Result<bool, Fail> {
        let last = self.end.saturating_sub(1);
        if last < self.base {
            return Ok(true);
        }
        self.exists(last)
    }

    #[inline]
    fn ensure(&mut self) -> Result<(), Fail> {
        if self.end.saturating_sub(self.pos) <= THRESHOLD && self.full_window()? {
            self.end = self.pos + WINDOW;
        }
        Ok(())
    }

    #[inline]
    fn skip_ws(&mut self) -> Result<Option<u16>, Fail> {
        let mut p = self.pos;
        loop {
            match self.fetch(p)? {
                Some(c) if is_ws(c) => {
                    p += 1;
                    self.set_pos(p);
                }
                other => {
                    self.set_pos(p);
                    return Ok(other);
                }
            }
        }
    }

    #[inline]
    pub fn peek_token(&mut self) -> Result<Tok, Fail> {
        Ok(self.skip_ws()?.map_or(Tok::Eof, class))
    }

    #[inline]
    pub fn consume_token(&mut self) -> Result<Tok, Fail> {
        self.ensure()?;
        match self.skip_ws()? {
            None => Ok(Tok::Eof),
            Some(c) => {
                self.set_pos(self.pos + 1);
                Ok(class(c))
            }
        }
    }

    #[inline]
    pub fn consume_char(&mut self, expected: u16) -> Result<(), Fail> {
        self.ensure()?;
        match self.skip_ws()? {
            Some(c) if c == expected => {
                self.set_pos(self.pos + 1);
                Ok(())
            }
            Some(_) => {
                self.set_pos(self.pos + 1);
                Err(Fail::Malformed)
            }
            None => Err(Fail::Malformed),
        }
    }

    pub fn expect_token(&mut self, expected: Tok) -> Result<(), Fail> {
        if self.consume_token()? != expected {
            return Err(Fail::Malformed);
        }
        Ok(())
    }

    #[inline]
    pub fn can_consume_value(&mut self) -> Result<bool, Fail> {
        self.ensure()?;
        Ok(match self.skip_ws()? {
            None => false,
            Some(c) => !matches!(c, 0x7D | 0x5D | 0x3A | 0x2C),
        })
    }

    #[inline]
    pub fn try_consume_comma(&mut self) -> Result<bool, Fail> {
        if self.skip_ws()? == Some(0x2C) {
            self.set_pos(self.pos + 1);
            return Ok(true);
        }
        Ok(false)
    }

    pub fn try_consume_null(&mut self) -> Result<bool, Fail> {
        if self.skip_ws()?.is_none() {
            return Ok(false);
        }
        let p = self.pos;
        let len = self.end.saturating_sub(p);
        if len < 4 {
            return Ok(false);
        }
        for (i, &n) in [0x6Eu16, 0x75, 0x6C, 0x6C].iter().enumerate() {
            if self.unit(p + i as u64)? != Some(n) {
                return Ok(false);
            }
        }
        if len > 4
            && let Some(c) = self.unit(p + 4)?
            && class(c) == Tok::Other
        {
            return Ok(false);
        }
        self.set_pos(p + 4);
        Ok(true)
    }

    pub fn expect_eof(&mut self) -> Result<(), Fail> {
        if self.consume_token()? != Tok::Eof {
            return Err(Fail::Malformed);
        }
        Ok(())
    }

    pub fn string(&mut self, out: &mut dyn Units) -> Result<(), Fail> {
        self.consume_char(0x22)?;
        let mut p = self.pos;
        loop {
            if p < self.end {
                let n = self.run(p, self.end - p, string_plain, out)?;
                if n > 0 {
                    p += n;
                    continue;
                }
            }
            let c = self.fetch(p)?.ok_or(Fail::Malformed)?;
            match c {
                0x22 => {
                    self.set_pos(p + 1);
                    return Ok(());
                }
                0x5C => {
                    let q = p + 1;
                    self.set_pos(q);
                    let e = self.fetch(q)?.ok_or(Fail::Malformed)?;
                    let next = q + 1;
                    self.set_pos(next);
                    if e == 0x75 {
                        let unit = self.hex(next)?;
                        out.unit(unit)?;
                        p = next + 4;
                    } else {
                        let unit = match e {
                            0x62 => 0x08,
                            0x74 => 0x09,
                            0x6E => 0x0A,
                            0x66 => 0x0C,
                            0x72 => 0x0D,
                            0x2F | 0x22 | 0x5C => e,
                            _ => return Err(Fail::Malformed),
                        };
                        out.unit(unit)?;
                        p = next;
                    }
                    self.set_pos(p);
                }
                _ => {
                    out.unit(c)?;
                    p += 1;
                    self.set_pos(p);
                }
            }
        }
    }

    fn hex(&mut self, start: u64) -> Result<u16, Fail> {
        if start + 4 >= self.end && self.full_window()? {
            self.end = start + WINDOW;
        }
        if !self.exists(start + 4)? {
            return Err(Fail::Malformed);
        }
        let mut unit = 0u16;
        for i in 0..4 {
            let h = self.unit(start + i)?.ok_or(Fail::Malformed)?;
            let digit = match h {
                0x30..=0x39 => h - 0x30,
                0x61..=0x66 => h - 0x61 + 10,
                0x41..=0x46 => h - 0x41 + 10,
                _ => return Err(Fail::Malformed),
            };
            unit = (unit << 4) | digit;
        }
        Ok(unit)
    }

    pub fn string_lenient(&mut self, out: &mut dyn Units) -> Result<bool, Fail> {
        let c = self.skip_ws()?.ok_or(Fail::Malformed)?;
        match class(c) {
            Tok::Str => {
                self.string(out)?;
                Ok(true)
            }
            Tok::Other => {
                let mut p = self.pos;
                loop {
                    if p < self.end {
                        let n = self.run(p, self.end - p, literal_plain, out)?;
                        if n > 0 {
                            p += n;
                            continue;
                        }
                    }
                    match self.fetch(p)? {
                        Some(c) if class(c) == Tok::Other => {
                            out.unit(c)?;
                            p += 1;
                            self.set_pos(p);
                        }
                        _ => break,
                    }
                }
                self.set_pos(p);
                Ok(false)
            }
            _ => Err(Fail::Malformed),
        }
    }

    pub fn skip_element(&mut self) -> Result<(), Fail> {
        let first = self.peek_token()?;
        if first != Tok::BeginArr && first != Tok::BeginObj {
            self.string_lenient(&mut Ignore)?;
            return Ok(());
        }
        let mut depth: u64 = 0;
        loop {
            let token = self.peek_token()?;
            if token == Tok::Str {
                self.string(&mut Ignore)?;
                continue;
            }
            match token {
                Tok::BeginArr | Tok::BeginObj => self.push_bit(token == Tok::BeginObj, depth)?,
                Tok::EndArr | Tok::EndObj => {
                    let top = depth.checked_sub(1).ok_or(Fail::Internal)?;
                    if self.bit(top) != (token == Tok::EndObj) {
                        return Err(Fail::Malformed);
                    }
                }
                Tok::Eof => return Err(Fail::Malformed),
                _ => {}
            }
            match token {
                Tok::BeginArr | Tok::BeginObj => depth += 1,
                Tok::EndArr | Tok::EndObj => depth -= 1,
                _ => {}
            }
            self.consume_token()?;
            if depth == 0 {
                return Ok(());
            }
            if token == Tok::Other && self.end.saturating_sub(self.pos) > THRESHOLD {
                let room = self.end - self.pos - THRESHOLD;
                self.run(self.pos, room, literal_plain, &mut Ignore)?;
            }
        }
    }

    fn push_bit(&mut self, obj: bool, depth: u64) -> Result<(), Fail> {
        let word = usize::try_from(depth / 64).map_err(|_| Fail::OutOfMemory)?;
        if word >= self.stack.len() {
            if self.stack.len() == self.stack.capacity() {
                let more = self.stack.capacity().max(4);
                self.budget.reserve_exact(&mut self.stack, more)?;
            }
            self.stack.push(0);
        }
        if let Some(w) = self.stack.get_mut(word) {
            let bit = 1u64 << (depth % 64);
            if obj {
                *w |= bit;
            } else {
                *w &= !bit;
            }
        }
        Ok(())
    }

    fn bit(&self, depth: u64) -> bool {
        let word = usize::try_from(depth / 64).unwrap_or(usize::MAX);
        self.stack
            .get(word)
            .is_some_and(|w| w & (1u64 << (depth % 64)) != 0)
    }
}
