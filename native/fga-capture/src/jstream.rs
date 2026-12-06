use crate::budget::{Budget, OutOfMemory};
use crate::decode::{DecodeError, ErrorKind, Source};
use crate::plan::{Plan, Step};
use crate::zlib::ZInflater;
use std::cell::Cell;
use std::rc::Rc;

const INFLATER_BUFFER: usize = 512;
const BUFFERED_SIZE: usize = 8192;
const SKIP_BUFFER: usize = 128;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum JErr {
    Io,
    OutOfMemory,
}

impl From<OutOfMemory> for JErr {
    fn from(_: OutOfMemory) -> JErr {
        JErr::OutOfMemory
    }
}

pub trait JIn {
    fn read(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr>;
    fn available(&mut self) -> usize;
    fn release(self: Box<Self>, budget: &Budget);

    fn read_byte(&mut self) -> Result<Option<u8>, JErr> {
        let mut one = [0u8; 1];
        Ok(self.read(&mut one)?.map(|_| one[0]))
    }
}

pub struct ByteArray<'a> {
    data: &'a [u8],
    pos: usize,
}

impl JIn for ByteArray<'_> {
    fn read(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr> {
        let rest = self.data.get(self.pos..).unwrap_or_default();
        if rest.is_empty() {
            return Ok(None);
        }
        let n = out.len().min(rest.len());
        if let (Some(target), Some(source)) = (out.get_mut(..n), rest.get(..n)) {
            target.copy_from_slice(source);
        }
        self.pos += n;
        Ok(Some(n))
    }

    fn available(&mut self) -> usize {
        self.data.len().saturating_sub(self.pos)
    }

    fn release(self: Box<Self>, _: &Budget) {}
}

struct Gzip {
    crc: flate2::Crc,
    eos: bool,
    skip: [u8; SKIP_BUFFER],
}

pub struct Inflating<'a> {
    lower: Box<dyn JIn + 'a>,
    z: ZInflater,
    buf: Vec<u8>,
    len: usize,
    pos: usize,
    pending: bool,
    reach_eof: bool,
    gzip: Option<Gzip>,
}

struct Seq<'s> {
    first: &'s [u8],
    at: usize,
    lower: &'s mut dyn JIn,
}

trait ByteSource {
    fn byte(&mut self) -> Result<Option<u8>, JErr>;
    fn chunk(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr>;
}

impl ByteSource for Seq<'_> {
    fn byte(&mut self) -> Result<Option<u8>, JErr> {
        if let Some(&b) = self.first.get(self.at) {
            self.at += 1;
            return Ok(Some(b));
        }
        self.lower.read_byte()
    }

    fn chunk(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr> {
        let rest = self.first.get(self.at..).unwrap_or_default();
        if !rest.is_empty() {
            let n = out.len().min(rest.len());
            if let (Some(target), Some(source)) = (out.get_mut(..n), rest.get(..n)) {
                target.copy_from_slice(source);
            }
            self.at += n;
            return Ok(Some(n));
        }
        self.lower.read(out)
    }
}

struct Checked<'c, S: ByteSource> {
    source: &'c mut S,
    crc: &'c mut flate2::Crc,
}

impl<S: ByteSource> Checked<'_, S> {
    fn ubyte(&mut self) -> Result<u8, JErr> {
        match self.source.byte()? {
            Some(b) => {
                self.crc.update(&[b]);
                Ok(b)
            }
            None => Err(JErr::Io),
        }
    }

    fn ushort(&mut self) -> Result<u16, JErr> {
        let low = self.ubyte()?;
        let high = self.ubyte()?;
        Ok(u16::from(low) | (u16::from(high) << 8))
    }

    fn skip(&mut self, mut n: usize, tmp: &mut [u8; SKIP_BUFFER]) -> Result<(), JErr> {
        while n > 0 {
            let want = n.min(SKIP_BUFFER);
            let target = tmp.get_mut(..want).unwrap_or_default();
            match self.source.chunk(target)? {
                Some(len) => {
                    self.crc.update(target.get(..len).unwrap_or_default());
                    n = n.saturating_sub(len);
                }
                None => return Err(JErr::Io),
            }
        }
        Ok(())
    }
}

fn read_header<S: ByteSource>(
    source: &mut S,
    crc: &mut flate2::Crc,
    tmp: &mut [u8; SKIP_BUFFER],
) -> Result<i32, JErr> {
    read_header_from(source, crc, tmp, 10)
}

fn read_header_from<S: ByteSource>(
    source: &mut S,
    crc: &mut flate2::Crc,
    tmp: &mut [u8; SKIP_BUFFER],
    start: i32,
) -> Result<i32, JErr> {
    *crc = flate2::Crc::new();
    let mut c = Checked { source, crc };
    if c.ushort()? != 0x8B1F {
        return Err(JErr::Io);
    }
    if c.ubyte()? != 8 {
        return Err(JErr::Io);
    }
    let flags = c.ubyte()?;
    c.skip(6, tmp)?;
    let mut n = start;
    if flags & 4 != 0 {
        let m = c.ushort()?;
        c.skip(usize::from(m), tmp)?;
        n = n.wrapping_add(i32::from(m)).wrapping_add(2);
    }
    if flags & 8 != 0 {
        loop {
            n = n.wrapping_add(1);
            if c.ubyte()? == 0 {
                break;
            }
        }
    }
    if flags & 16 != 0 {
        loop {
            n = n.wrapping_add(1);
            if c.ubyte()? == 0 {
                break;
            }
        }
    }
    if flags & 2 != 0 {
        let v = c.crc.sum() & 0xFFFF;
        if u32::from(c.ushort()?) != v {
            return Err(JErr::Io);
        }
        n = n.wrapping_add(2);
    }
    *crc = flate2::Crc::new();
    Ok(n)
}

fn next_input(len: usize, remaining: usize, header: i32) -> Result<usize, JErr> {
    let n = i32::try_from(remaining).map_err(|_| JErr::Io)?;
    let m = 8i32.wrapping_add(header);
    if n <= m {
        return Ok(len);
    }
    let off = i32::try_from(len)
        .map_err(|_| JErr::Io)?
        .wrapping_sub(n)
        .wrapping_add(m);
    usize::try_from(off).map_err(|_| JErr::Io)
}

struct Direct<'s>(&'s mut dyn JIn);

impl ByteSource for Direct<'_> {
    fn byte(&mut self) -> Result<Option<u8>, JErr> {
        self.0.read_byte()
    }

    fn chunk(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr> {
        self.0.read(out)
    }
}

impl<'a> Inflating<'a> {
    fn new(lower: Box<dyn JIn + 'a>, zlib: bool, budget: &Budget) -> Result<Inflating<'a>, JErr> {
        Ok(Inflating {
            lower,
            z: ZInflater::new(zlib, budget)?,
            buf: budget.filled(INFLATER_BUFFER, 0u8)?,
            len: 0,
            pos: 0,
            pending: false,
            reach_eof: false,
            gzip: None,
        })
    }

    fn gzip(lower: Box<dyn JIn + 'a>, budget: &Budget) -> Result<Inflating<'a>, JErr> {
        let mut stream = Inflating::new(lower, false, budget)?;
        let mut gz = Gzip {
            crc: flate2::Crc::new(),
            eos: false,
            skip: [0; SKIP_BUFFER],
        };
        let header = read_header(
            &mut Direct(stream.lower.as_mut()),
            &mut gz.crc,
            &mut gz.skip,
        );
        stream.gzip = Some(gz);
        match header {
            Ok(_) => Ok(stream),
            Err(e) => {
                Box::new(stream).release(budget);
                Err(e)
            }
        }
    }

    fn fill(&mut self) -> Result<(), JErr> {
        match self.lower.read(&mut self.buf)? {
            Some(n) => {
                self.pos = 0;
                self.len = n;
                Ok(())
            }
            None => Err(JErr::Io),
        }
    }

    fn inflater_read(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr> {
        loop {
            if self.z.finished || self.z.need_dict {
                self.reach_eof = true;
                return Ok(None);
            }
            if self.pos >= self.len && !self.pending {
                self.fill()?;
            }
            let input = self.buf.get(self.pos..self.len).unwrap_or_default();
            let progress = self.z.inflate(input, out).map_err(|_| JErr::Io)?;
            self.pos += progress.consumed;
            self.pending = progress.written == out.len() && !self.z.finished;
            if progress.written > 0 {
                return Ok(Some(progress.written));
            }
        }
    }

    fn read_trailer(&mut self) -> Result<bool, JErr> {
        let remaining = self.len.saturating_sub(self.pos);
        let written = self.z.written_total();
        let Some(gz) = self.gzip.as_mut() else {
            return Ok(true);
        };
        let crc = gz.crc.sum();
        let first = self.buf.get(self.pos..self.len).unwrap_or_default();
        let mut seq = Seq {
            first,
            at: 0,
            lower: self.lower.as_mut(),
        };
        let mut trailer = flate2::Crc::new();
        let mut check = Checked {
            source: &mut seq,
            crc: &mut trailer,
        };
        let crc_low = check.ushort()?;
        let crc_high = check.ushort()?;
        if (u32::from(crc_low) | (u32::from(crc_high) << 16)) != crc {
            return Err(JErr::Io);
        }
        let size_low = check.ushort()?;
        let size_high = check.ushort()?;
        if (u32::from(size_low) | (u32::from(size_high) << 16)) != (written & 0xFFFF_FFFF) as u32 {
            return Err(JErr::Io);
        }
        let header = read_header(&mut seq, &mut gz.crc, &mut gz.skip);
        let header = match header {
            Ok(h) => h,
            Err(JErr::OutOfMemory) => return Err(JErr::OutOfMemory),
            Err(JErr::Io) => return Ok(true),
        };
        self.z.reset();
        self.pending = false;
        self.pos = next_input(self.len, remaining, header)?;
        Ok(false)
    }
}

impl JIn for Inflating<'_> {
    fn read(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr> {
        if out.is_empty() {
            return Ok(Some(0));
        }
        if self.gzip.is_none() {
            return self.inflater_read(out);
        }
        loop {
            if self.gzip.as_ref().is_some_and(|g| g.eos) {
                return Ok(None);
            }
            match self.inflater_read(out)? {
                Some(n) => {
                    if let Some(gz) = self.gzip.as_mut() {
                        gz.crc.update(out.get(..n).unwrap_or_default());
                    }
                    return Ok(Some(n));
                }
                None => {
                    if self.read_trailer()? {
                        if let Some(gz) = self.gzip.as_mut() {
                            gz.eos = true;
                        }
                        return Ok(None);
                    }
                }
            }
        }
    }

    fn available(&mut self) -> usize {
        if self.reach_eof {
            0
        } else if self.z.finished {
            self.reach_eof = true;
            0
        } else {
            1
        }
    }

    fn release(self: Box<Self>, budget: &Budget) {
        let this = *self;
        budget.free(this.buf);
        this.z.free(budget);
        this.lower.release(budget);
    }
}

pub struct Buffered<'a> {
    lower: Box<dyn JIn + 'a>,
    buf: Vec<u8>,
    count: usize,
    pos: usize,
    markpos: Option<usize>,
    marklimit: usize,
}

impl<'a> Buffered<'a> {
    fn new(lower: Box<dyn JIn + 'a>) -> Buffered<'a> {
        Buffered {
            lower,
            buf: Vec::new(),
            count: 0,
            pos: 0,
            markpos: None,
            marklimit: 0,
        }
    }

    fn fill(&mut self, budget: &Budget) -> Result<(), JErr> {
        if self.buf.is_empty() {
            self.buf = budget.filled(BUFFERED_SIZE, 0u8)?;
        }
        match self.markpos {
            None => self.pos = 0,
            Some(mark) if self.pos >= self.buf.len() => {
                if mark > 0 {
                    let size = self.pos - mark;
                    self.buf.copy_within(mark..self.pos, 0);
                    self.pos = size;
                    self.markpos = Some(0);
                } else if self.buf.len() >= self.marklimit {
                    self.markpos = None;
                    self.pos = 0;
                }
            }
            Some(_) => {}
        }
        self.count = self.pos;
        let target = self.buf.get_mut(self.pos..).unwrap_or_default();
        if let Some(n) = self.lower.read(target)?
            && n > 0
        {
            self.count = n + self.pos;
        }
        Ok(())
    }

    fn read1(&mut self, out: &mut [u8], budget: &Budget) -> Result<Option<usize>, JErr> {
        let mut avail = self.count.saturating_sub(self.pos);
        if avail == 0 {
            if out.len() >= BUFFERED_SIZE.max(self.buf.len()) && self.markpos.is_none() {
                return self.lower.read(out);
            }
            self.fill(budget)?;
            avail = self.count.saturating_sub(self.pos);
            if avail == 0 {
                return Ok(None);
            }
        }
        let n = avail.min(out.len());
        if let (Some(target), Some(source)) =
            (out.get_mut(..n), self.buf.get(self.pos..self.pos + n))
        {
            target.copy_from_slice(source);
        }
        self.pos += n;
        Ok(Some(n))
    }

    fn read_with(&mut self, out: &mut [u8], budget: &Budget) -> Result<Option<usize>, JErr> {
        if out.is_empty() {
            return Ok(Some(0));
        }
        let mut n = 0usize;
        loop {
            let target = out.get_mut(n..).unwrap_or_default();
            match self.read1(target, budget)? {
                None => return Ok(if n == 0 { None } else { Some(n) }),
                Some(0) => return Ok(Some(n)),
                Some(read) => n += read,
            }
            if n >= out.len() {
                return Ok(Some(n));
            }
            if self.lower.available() == 0 {
                return Ok(Some(n));
            }
        }
    }
}

pub struct BufferedIn<'a> {
    inner: Buffered<'a>,
    budget: &'a Budget,
}

impl JIn for BufferedIn<'_> {
    fn read(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr> {
        self.inner.read_with(out, self.budget)
    }

    fn available(&mut self) -> usize {
        let n = self.inner.count.saturating_sub(self.inner.pos);
        n.saturating_add(self.inner.lower.available())
            .min(i32::MAX as usize)
    }

    fn release(self: Box<Self>, budget: &Budget) {
        let this = *self;
        budget.free(this.inner.buf);
        this.inner.lower.release(budget);
    }
}

fn deflate<'a>(
    source: Box<dyn JIn + 'a>,
    budget: &'a Budget,
) -> Result<Inflating<'a>, (JErr, Box<dyn JIn + 'a>)> {
    let mut buffered = BufferedIn {
        inner: Buffered::new(source),
        budget,
    };
    buffered.inner.marklimit = 2;
    buffered.inner.markpos = Some(buffered.inner.pos);
    let mut head = [0u8; 2];
    let count = match buffered.read(&mut head) {
        Ok(c) => c,
        Err(e) => return Err((e, Box::new(buffered))),
    };
    buffered.inner.pos = buffered.inner.markpos.unwrap_or(0);
    let zlib = count == Some(2)
        && head[0] & 0x0F == 8
        && ((u32::from(head[0]) << 8) | u32::from(head[1])) % 31 == 0;
    let boxed: Box<dyn JIn + 'a> = Box::new(buffered);
    match ZInflater::new(zlib, budget) {
        Ok(z) => match budget.filled(INFLATER_BUFFER, 0u8) {
            Ok(buf) => Ok(Inflating {
                lower: boxed,
                z,
                buf,
                len: 0,
                pos: 0,
                pending: false,
                reach_eof: false,
                gzip: None,
            }),
            Err(OutOfMemory) => {
                z.free(budget);
                Err((JErr::OutOfMemory, boxed))
            }
        },
        Err(OutOfMemory) => Err((JErr::OutOfMemory, boxed)),
    }
}

pub enum Opened<'a> {
    Stream(Box<dyn JIn + 'a>),
    Failed(JErr),
    Unsupported,
}

type Built<'a> = Result<Box<dyn JIn + 'a>, (JErr, Option<Box<dyn JIn + 'a>>)>;

pub fn open<'a>(plan: &Plan, payload: &'a [u8], budget: &'a Budget) -> Opened<'a> {
    let mut stream: Box<dyn JIn + 'a> = Box::new(ByteArray {
        data: payload,
        pos: 0,
    });
    for step in plan.steps() {
        let built: Built<'a> = match step {
            Step::Gzip => match Inflating::gzip(stream, budget) {
                Ok(s) => Ok(Box::new(s)),
                Err(e) => Err((e, None)),
            },
            Step::Zlib => match Inflating::new(stream, true, budget) {
                Ok(s) => Ok(Box::new(s)),
                Err(e) => Err((e, None)),
            },
            Step::Deflate => match deflate(stream, budget) {
                Ok(s) => Ok(Box::new(s)),
                Err((e, rest)) => Err((e, Some(rest))),
            },
        };
        match built {
            Ok(next) => stream = next,
            Err((e, partial)) => {
                if let Some(p) = partial {
                    p.release(budget);
                }
                return Opened::Failed(e);
            }
        }
    }
    if plan.unsupported {
        stream.release(budget);
        return Opened::Unsupported;
    }
    Opened::Stream(stream)
}

pub struct Limited<'a> {
    stream: Option<Box<dyn JIn + 'a>>,
    budget: &'a Budget,
    limit: u64,
    total: Rc<Cell<u64>>,
}

impl<'a> Limited<'a> {
    pub fn new(
        stream: Box<dyn JIn + 'a>,
        budget: &'a Budget,
        limit: u64,
        total: Rc<Cell<u64>>,
    ) -> Limited<'a> {
        Limited {
            stream: Some(stream),
            budget,
            limit,
            total,
        }
    }
}

impl Drop for Limited<'_> {
    fn drop(&mut self) {
        if let Some(stream) = self.stream.take() {
            stream.release(self.budget);
        }
    }
}

impl Source for Limited<'_> {
    fn read(&mut self, out: &mut [u8]) -> Result<usize, DecodeError> {
        if out.is_empty() {
            return Ok(0);
        }
        let Some(stream) = self.stream.as_mut() else {
            return Ok(0);
        };
        match stream.read(out) {
            Ok(None) => Ok(0),
            Ok(Some(n)) => {
                let total = self.total.get().saturating_add(n as u64);
                self.total.set(total);
                if total > self.limit {
                    return Err(DecodeError {
                        step: 0,
                        kind: ErrorKind::TooLarge,
                    });
                }
                Ok(n)
            }
            Err(JErr::Io) => Err(DecodeError::corrupt(0)),
            Err(JErr::OutOfMemory) => Err(DecodeError::out_of_memory(0)),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Bytes<'b>(&'b [u8], usize);

    impl ByteSource for Bytes<'_> {
        fn byte(&mut self) -> Result<Option<u8>, JErr> {
            let b = self.0.get(self.1).copied();
            self.1 += 1;
            Ok(b)
        }

        fn chunk(&mut self, out: &mut [u8]) -> Result<Option<usize>, JErr> {
            let rest = self.0.get(self.1..).unwrap_or_default();
            if rest.is_empty() {
                return Ok(None);
            }
            let n = out.len().min(rest.len());
            out.get_mut(..n)
                .unwrap()
                .copy_from_slice(rest.get(..n).unwrap());
            self.1 += n;
            Ok(Some(n))
        }
    }

    fn header_from(bytes: &[u8], start: i32) -> Result<i32, JErr> {
        let mut crc = flate2::Crc::new();
        let mut tmp = [0u8; SKIP_BUFFER];
        read_header_from(&mut Bytes(bytes, 0), &mut crc, &mut tmp, start)
    }

    #[test]
    fn the_header_length_wraps_like_a_java_int_in_the_name_and_comment_loops() {
        let named = [0x1f, 0x8b, 8, 8, 0, 0, 0, 0, 0, 0, b'a', 0];
        assert_eq!(header_from(&named, 10).ok(), Some(12));
        assert_eq!(header_from(&named, i32::MAX - 1).ok(), Some(i32::MIN));
        let commented = [0x1f, 0x8b, 8, 16, 0, 0, 0, 0, 0, 0, 0];
        assert_eq!(header_from(&commented, i32::MAX).ok(), Some(i32::MIN));
        let extra = [0x1f, 0x8b, 8, 4, 0, 0, 0, 0, 0, 0, 1, 0, b'x'];
        assert_eq!(header_from(&extra, i32::MAX - 2).ok(), Some(i32::MIN));
    }

    #[test]
    fn a_wrapped_header_length_is_refused_where_set_input_throws() {
        assert!(next_input(512, 100, i32::MAX - 7).is_err());
        assert!(next_input(512, 100, i32::MIN).is_err());
        assert!(next_input(50, 50, -20).is_err());
    }

    #[test]
    fn a_header_length_wrapped_just_below_zero_rewinds_the_input_like_java() {
        assert_eq!(next_input(512, 100, -20).ok(), Some(400));
    }

    #[test]
    fn the_next_member_starts_after_its_header_or_the_input_is_read_again() {
        assert_eq!(next_input(512, 100, 10).ok(), Some(430));
        assert_eq!(next_input(512, 100, 92).ok(), Some(512));
        assert_eq!(next_input(512, 100, 200).ok(), Some(512));
    }
}
