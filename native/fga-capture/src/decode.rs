use crate::budget::{Budget, OutOfMemory};
use crate::inflate::Inflater;
use crate::{MAX_DECODED, Refusal};

const INPUT_BUFFER: usize = 8192;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ErrorKind {
    Corrupt,
    TooLarge,
    OutOfMemory,
    Internal,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DecodeError {
    pub step: usize,
    pub kind: ErrorKind,
}

impl DecodeError {
    pub fn corrupt(step: usize) -> DecodeError {
        DecodeError {
            step,
            kind: ErrorKind::Corrupt,
        }
    }

    pub fn out_of_memory(step: usize) -> DecodeError {
        DecodeError {
            step,
            kind: ErrorKind::OutOfMemory,
        }
    }

    pub fn internal(step: usize) -> DecodeError {
        DecodeError {
            step,
            kind: ErrorKind::Internal,
        }
    }

    pub fn refusal(self) -> Refusal {
        match self.kind {
            ErrorKind::Corrupt => Refusal::DecompressionFailed,
            ErrorKind::TooLarge => Refusal::DecodedTooLarge,
            ErrorKind::OutOfMemory => Refusal::OutOfMemory,
            ErrorKind::Internal => Refusal::Internal,
        }
    }
}

pub trait Source {
    fn read(&mut self, out: &mut [u8]) -> Result<usize, DecodeError>;
}

pub fn drain(source: &mut dyn Source, budget: &Budget, step: usize) -> Result<(), DecodeError> {
    let mut scratch = budget
        .filled(INPUT_BUFFER, 0u8)
        .map_err(|OutOfMemory| DecodeError::out_of_memory(step))?;
    let result = drain_into(source, &mut scratch);
    budget.free(scratch);
    result
}

fn drain_into(source: &mut dyn Source, scratch: &mut [u8]) -> Result<(), DecodeError> {
    while source.read(scratch)? != 0 {}
    Ok(())
}

pub struct SliceSource<'a> {
    rest: &'a [u8],
}

impl<'a> SliceSource<'a> {
    pub fn new(payload: &'a [u8]) -> SliceSource<'a> {
        SliceSource { rest: payload }
    }
}

impl Source for SliceSource<'_> {
    fn read(&mut self, out: &mut [u8]) -> Result<usize, DecodeError> {
        let n = out.len().min(self.rest.len());
        let (head, tail) = self.rest.split_at(n);
        if let Some(target) = out.get_mut(..n) {
            target.copy_from_slice(head);
        }
        self.rest = tail;
        Ok(n)
    }
}

pub struct Input<'a> {
    lower: Box<dyn Source + 'a>,
    budget: &'a Budget,
    step: usize,
    buf: Vec<u8>,
    pos: usize,
    len: usize,
    eof: bool,
    bits: u64,
    nbits: u32,
    fast: bool,
}

impl<'a> Input<'a> {
    fn new(lower: Box<dyn Source + 'a>, budget: &'a Budget, step: usize) -> Input<'a> {
        Input {
            lower,
            budget,
            step,
            buf: Vec::new(),
            pos: 0,
            len: 0,
            eof: false,
            bits: 0,
            nbits: 0,
            fast: false,
        }
    }

    pub fn fast(&self) -> bool {
        self.fast
    }

    fn raw_byte(&mut self) -> Result<Option<u8>, DecodeError> {
        if self.pos == self.len {
            if self.eof {
                return Ok(None);
            }
            self.ensure_buffer()?;
            let n = self.lower.read(&mut self.buf)?;
            self.pos = 0;
            self.len = n;
            if n == 0 {
                self.eof = true;
                return Ok(None);
            }
        }
        let byte = self.buf.get(self.pos).copied();
        self.pos += 1;
        Ok(byte)
    }

    fn ensure_buffer(&mut self) -> Result<(), DecodeError> {
        if self.buf.is_empty() {
            self.buf = self
                .budget
                .filled(INPUT_BUFFER, 0u8)
                .map_err(|OutOfMemory| DecodeError::out_of_memory(self.step))?;
        }
        Ok(())
    }

    #[inline]
    pub fn fill(&mut self, want: u32) -> Result<u32, DecodeError> {
        if self.nbits >= want {
            return Ok(self.nbits);
        }
        if self.fast {
            while self.nbits <= 56 && self.pos < self.len {
                let Some(&byte) = self.buf.get(self.pos) else {
                    break;
                };
                self.bits |= u64::from(byte) << self.nbits;
                self.nbits += 8;
                self.pos += 1;
            }
        }
        while self.nbits < want && self.nbits <= 56 {
            match self.raw_byte()? {
                Some(byte) => {
                    self.bits |= u64::from(byte) << self.nbits;
                    self.nbits += 8;
                }
                None => break,
            }
        }
        Ok(self.nbits)
    }

    #[inline]
    pub fn peek_bits(&self) -> u64 {
        self.bits
    }

    #[inline]
    pub fn drop_bits(&mut self, n: u32) {
        let n = n.min(self.nbits);
        self.bits = self.bits.checked_shr(n).unwrap_or(0);
        self.nbits -= n;
    }

    pub fn align(&mut self) {
        self.drop_bits(self.nbits % 8);
    }

    pub fn byte(&mut self) -> Result<Option<u8>, DecodeError> {
        if self.nbits >= 8 {
            let byte = (self.bits & 0xFF) as u8;
            self.drop_bits(8);
            return Ok(Some(byte));
        }
        self.raw_byte()
    }

    fn drain(&mut self) -> Result<(), DecodeError> {
        self.bits = 0;
        self.nbits = 0;
        self.pos = self.len;
        if !self.eof {
            self.ensure_buffer()?;
            drain_into(self.lower.as_mut(), &mut self.buf)?;
            self.eof = true;
        }
        Ok(())
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Wrap {
    Gzip,
    Zlib,
    Raw,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum State {
    Start,
    Member,
    End,
}

enum Header {
    Read,
    Malformed,
}

pub struct Layer<'a> {
    input: Input<'a>,
    step: usize,
    wrap: Wrap,
    state: State,
    inflater: Option<Box<Inflater>>,
    total: u64,
    crc: flate2::Crc,
    member_size: u32,
    adler: Adler,
}

impl<'a> Layer<'a> {
    pub fn new(
        lower: Box<dyn Source + 'a>,
        step: usize,
        wrap: Wrap,
        budget: &'a Budget,
    ) -> Layer<'a> {
        Layer {
            input: Input::new(lower, budget, step),
            step,
            wrap,
            state: State::Start,
            inflater: None,
            total: 0,
            crc: flate2::Crc::new(),
            member_size: 0,
            adler: Adler::new(),
        }
    }

    pub fn with_fast(mut self, fast: bool) -> Layer<'a> {
        self.input.fast = fast;
        self
    }

    fn corrupt(&self) -> DecodeError {
        DecodeError::corrupt(self.step)
    }

    fn take(&mut self) -> Result<u8, DecodeError> {
        match self.input.byte()? {
            Some(byte) => Ok(byte),
            None => Err(self.corrupt()),
        }
    }

    fn take_u32_le(&mut self) -> Result<u32, DecodeError> {
        let mut v = 0u32;
        for shift in [0, 8, 16, 24] {
            v |= u32::from(self.take()?) << shift;
        }
        Ok(v)
    }

    fn gzip_header(&mut self) -> Result<Header, DecodeError> {
        let mut crc = flate2::Crc::new();
        let mut next = |input: &mut Input| -> Result<Option<u8>, DecodeError> {
            let byte = input.byte()?;
            if let Some(b) = byte {
                crc.update(&[b]);
            }
            Ok(byte)
        };
        macro_rules! byte {
            () => {
                match next(&mut self.input)? {
                    Some(b) => b,
                    None => return Ok(Header::Malformed),
                }
            };
        }
        let magic0 = byte!();
        let magic1 = byte!();
        if magic0 != 0x1F || magic1 != 0x8B {
            return Ok(Header::Malformed);
        }
        if byte!() != 8 {
            return Ok(Header::Malformed);
        }
        let flags = byte!();
        for _ in 0..6 {
            byte!();
        }
        if flags & 4 != 0 {
            let low = byte!();
            let high = byte!();
            let extra = u16::from(low) | (u16::from(high) << 8);
            for _ in 0..extra {
                byte!();
            }
        }
        if flags & 8 != 0 {
            while byte!() != 0 {}
        }
        if flags & 16 != 0 {
            while byte!() != 0 {}
        }
        if flags & 2 != 0 {
            let expected = crc.sum() & 0xFFFF;
            let low = match self.input.byte()? {
                Some(b) => b,
                None => return Ok(Header::Malformed),
            };
            let high = match self.input.byte()? {
                Some(b) => b,
                None => return Ok(Header::Malformed),
            };
            if u32::from(low) | (u32::from(high) << 8) != expected {
                return Ok(Header::Malformed);
            }
        }
        Ok(Header::Read)
    }

    fn start(&mut self) -> Result<(), DecodeError> {
        match self.wrap {
            Wrap::Gzip => match self.gzip_header()? {
                Header::Read => self.state = State::Member,
                Header::Malformed => return Err(self.corrupt()),
            },
            Wrap::Zlib => {
                let cmf = self.take()?;
                let flg = self.take()?;
                if (u32::from(cmf) * 256 + u32::from(flg)) % 31 != 0
                    || cmf & 0x0F != 8
                    || (cmf >> 4) + 8 > 15
                {
                    return Err(self.corrupt());
                }
                if flg & 0x20 != 0 {
                    for _ in 0..4 {
                        self.take()?;
                    }
                    self.state = State::End;
                } else {
                    self.state = State::Member;
                }
            }
            Wrap::Raw => self.state = State::Member,
        }
        Ok(())
    }

    fn member_end(&mut self) -> Result<(), DecodeError> {
        match self.wrap {
            Wrap::Raw => self.state = State::End,
            Wrap::Zlib => {
                let mut v = 0u32;
                for _ in 0..4 {
                    v = (v << 8) | u32::from(self.take()?);
                }
                if v != self.adler.sum() {
                    return Err(self.corrupt());
                }
                self.state = State::End;
            }
            Wrap::Gzip => {
                let crc = self.take_u32_le()?;
                let size = self.take_u32_le()?;
                if crc != self.crc.sum() || size != self.member_size {
                    return Err(self.corrupt());
                }
                match self.gzip_header()? {
                    Header::Read => {
                        self.crc = flate2::Crc::new();
                        self.member_size = 0;
                        if let Some(inflater) = self.inflater.as_mut() {
                            inflater.reset();
                        }
                    }
                    Header::Malformed => self.state = State::End,
                }
            }
        }
        Ok(())
    }

    fn produce(&mut self, out: &mut [u8]) -> Result<usize, DecodeError> {
        loop {
            match self.state {
                State::Start => self.start()?,
                State::End => return Ok(0),
                State::Member => {
                    if self.inflater.is_none() {
                        let inflater =
                            Inflater::new(self.step, self.input.budget, self.input.fast())?;
                        self.inflater = Some(Box::new(inflater));
                    }
                    let Some(inflater) = self.inflater.as_mut() else {
                        return Err(self.corrupt());
                    };
                    let n = inflater.read(&mut self.input, out)?;
                    if n > 0 {
                        let done = out.get(..n).unwrap_or_default();
                        match self.wrap {
                            Wrap::Gzip => {
                                self.crc.update(done);
                                self.member_size = self.member_size.wrapping_add(n as u32);
                            }
                            Wrap::Zlib => self.adler.update(done),
                            Wrap::Raw => {}
                        }
                        return Ok(n);
                    }
                    self.member_end()?;
                }
            }
        }
    }
}

impl Source for Layer<'_> {
    fn read(&mut self, out: &mut [u8]) -> Result<usize, DecodeError> {
        if out.is_empty() {
            return Ok(0);
        }
        let result = self.produce(out).and_then(|n| {
            self.total = self.total.saturating_add(n as u64);
            if self.total > MAX_DECODED as u64 {
                Err(DecodeError {
                    step: self.step,
                    kind: ErrorKind::TooLarge,
                })
            } else {
                Ok(n)
            }
        });
        match result {
            Ok(0) => {
                self.input.drain()?;
                Ok(0)
            }
            Ok(n) => Ok(n),
            Err(error) => {
                self.state = State::End;
                if error.step == self.step && error.kind != ErrorKind::OutOfMemory {
                    self.input.drain()?;
                }
                Err(error)
            }
        }
    }
}

struct Adler {
    a: u32,
    b: u32,
}

impl Adler {
    fn new() -> Adler {
        Adler { a: 1, b: 0 }
    }

    fn update(&mut self, data: &[u8]) {
        for chunk in data.chunks(5552) {
            for &byte in chunk {
                self.a += u32::from(byte);
                self.b += self.a;
            }
            self.a %= 65521;
            self.b %= 65521;
        }
    }

    fn sum(&self) -> u32 {
        (self.b << 16) | self.a
    }
}
