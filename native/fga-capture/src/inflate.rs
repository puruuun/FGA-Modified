use crate::budget::{Budget, OutOfMemory};
use crate::decode::{DecodeError, Input};

const WINDOW: usize = 32768;
const FAST_BITS: u32 = 10;
const ORDER: [usize; 19] = [
    16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15,
];
const LEN_BASE: [u16; 29] = [
    3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131,
    163, 195, 227, 258,
];
const LEN_EXTRA: [u8; 29] = [
    0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
];
const DIST_BASE: [u16; 30] = [
    1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537,
    2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
];
const DIST_EXTRA: [u8; 30] = [
    0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13,
    13,
];

#[derive(Clone, Copy, PartialEq, Eq)]
enum Kind {
    Codes,
    Lens,
    Dists,
}

struct Huffman {
    counts: [u16; 16],
    symbols: [u16; 288],
    fast: Vec<u16>,
}

impl Huffman {
    fn empty(budget: &Budget) -> Result<Huffman, OutOfMemory> {
        Ok(Huffman {
            counts: [0; 16],
            symbols: [0; 288],
            fast: budget.filled(1 << FAST_BITS, 0u16)?,
        })
    }

    fn build(&mut self, lengths: &[u8], kind: Kind) -> bool {
        self.counts = [0; 16];
        for &len in lengths {
            if let Some(count) = self.counts.get_mut(usize::from(len)) {
                *count += 1;
            }
        }
        let max = (1..16)
            .rev()
            .find(|&l| self.counts.get(l).copied().unwrap_or(0) > 0)
            .unwrap_or(0);
        self.fast.iter_mut().for_each(|e| *e = 0);
        if max == 0 {
            self.counts = [0; 16];
            return kind != Kind::Codes;
        }
        let mut left: i32 = 1;
        for len in 1..16 {
            left <<= 1;
            left -= i32::from(self.counts.get(len).copied().unwrap_or(0));
            if left < 0 {
                return false;
            }
        }
        if left > 0 && (kind == Kind::Codes || max != 1) {
            return false;
        }
        let mut offsets = [0u16; 16];
        for len in 1..15 {
            let next =
                offsets.get(len).copied().unwrap_or(0) + self.counts.get(len).copied().unwrap_or(0);
            if let Some(slot) = offsets.get_mut(len + 1) {
                *slot = next;
            }
        }
        for (symbol, &len) in lengths.iter().enumerate() {
            if len != 0 {
                let index = usize::from(len);
                if let Some(offset) = offsets.get_mut(index) {
                    if let Some(slot) = self.symbols.get_mut(usize::from(*offset)) {
                        *slot = symbol as u16;
                    }
                    *offset += 1;
                }
            }
        }
        let mut code: u32 = 0;
        let mut index = 0usize;
        for len in 1..=FAST_BITS as usize {
            let count = self.counts.get(len).copied().unwrap_or(0);
            for _ in 0..count {
                let symbol = self.symbols.get(index).copied().unwrap_or(0);
                let reversed = code.reverse_bits() >> (32 - len as u32);
                let entry = ((len as u16) << 9) | symbol;
                let mut slot = reversed as usize;
                while slot < self.fast.len() {
                    if let Some(e) = self.fast.get_mut(slot) {
                        *e = entry;
                    }
                    slot += 1 << len;
                }
                code += 1;
                index += 1;
            }
            code <<= 1;
        }
        true
    }

    fn decode(&self, input: &mut Input, step: usize) -> Result<u16, DecodeError> {
        let have = input.fill(15)?;
        let entry = self
            .fast
            .get((input.peek_bits() & ((1 << FAST_BITS) - 1)) as usize)
            .copied()
            .unwrap_or(0);
        let len = u32::from(entry >> 9);
        if len != 0 && len <= have {
            input.drop_bits(len);
            return Ok(entry & 0x1FF);
        }
        let bits = input.peek_bits();
        let mut code: i32 = 0;
        let mut first: i32 = 0;
        let mut index: i32 = 0;
        for len in 1..16u32 {
            if len > have {
                return Err(DecodeError::corrupt(step));
            }
            code |= ((bits >> (len - 1)) & 1) as i32;
            let count = i32::from(self.counts.get(len as usize).copied().unwrap_or(0));
            if code - first < count {
                input.drop_bits(len);
                let at = (index + code - first) as usize;
                return Ok(self.symbols.get(at).copied().unwrap_or(0));
            }
            index += count;
            first += count;
            first <<= 1;
            code <<= 1;
        }
        Err(DecodeError::corrupt(step))
    }
}

enum State {
    Block,
    Stored(u32),
    Codes,
    Copy { len: u32, dist: u32 },
    Done,
}

pub struct Inflater {
    step: usize,
    state: State,
    last: bool,
    window: Vec<u8>,
    wpos: usize,
    total: u64,
    lit: Huffman,
    dist: Huffman,
    codes: Huffman,
    fast: bool,
}

impl Inflater {
    pub fn new(step: usize, budget: &Budget, fast: bool) -> Result<Inflater, DecodeError> {
        let oom = |OutOfMemory| DecodeError::out_of_memory(step);
        Ok(Inflater {
            step,
            state: State::Block,
            last: false,
            window: budget.filled(WINDOW, 0u8).map_err(oom)?,
            wpos: 0,
            total: 0,
            lit: Huffman::empty(budget).map_err(oom)?,
            dist: Huffman::empty(budget).map_err(oom)?,
            codes: Huffman::empty(budget).map_err(oom)?,
            fast,
        })
    }

    pub fn reset(&mut self) {
        self.state = State::Block;
        self.last = false;
        self.wpos = 0;
        self.total = 0;
    }

    fn corrupt(&self) -> DecodeError {
        DecodeError::corrupt(self.step)
    }

    fn bits(&self, input: &mut Input, n: u32) -> Result<u32, DecodeError> {
        if input.fill(n)? < n {
            return Err(self.corrupt());
        }
        let v = input.peek_bits() & ((1u64 << n) - 1);
        input.drop_bits(n);
        Ok(v as u32)
    }

    fn put(&mut self, byte: u8, out: &mut [u8], produced: &mut usize) {
        if let Some(slot) = self.window.get_mut(self.wpos) {
            *slot = byte;
        }
        self.wpos = (self.wpos + 1) & (WINDOW - 1);
        self.total += 1;
        if let Some(slot) = out.get_mut(*produced) {
            *slot = byte;
        }
        *produced += 1;
    }

    pub fn read(&mut self, input: &mut Input, out: &mut [u8]) -> Result<usize, DecodeError> {
        let mut produced = 0usize;
        while produced < out.len() {
            match self.state {
                State::Done => break,
                State::Block => {
                    if self.last {
                        input.align();
                        self.state = State::Done;
                        break;
                    }
                    let header = self.bits(input, 3)?;
                    self.last = header & 1 == 1;
                    match header >> 1 {
                        0 => {
                            input.align();
                            let lens = self.bits(input, 32)?;
                            if (lens & 0xFFFF) != ((lens >> 16) ^ 0xFFFF) {
                                return Err(self.corrupt());
                            }
                            self.state = State::Stored(lens & 0xFFFF);
                        }
                        1 => {
                            self.fixed();
                            self.state = State::Codes;
                        }
                        2 => {
                            self.dynamic(input)?;
                            self.state = State::Codes;
                        }
                        _ => return Err(self.corrupt()),
                    }
                }
                State::Stored(remaining) => {
                    if remaining == 0 {
                        self.state = State::Block;
                        continue;
                    }
                    match input.byte()? {
                        Some(byte) => {
                            self.put(byte, out, &mut produced);
                            self.state = State::Stored(remaining - 1);
                        }
                        None => return Err(self.corrupt()),
                    }
                }
                State::Codes => {
                    let symbol = self.lit.decode(input, self.step)?;
                    if symbol < 256 {
                        self.put(symbol as u8, out, &mut produced);
                    } else if symbol == 256 {
                        self.state = State::Block;
                    } else {
                        let at = usize::from(symbol - 257);
                        let (base, extra) = match (LEN_BASE.get(at), LEN_EXTRA.get(at)) {
                            (Some(&b), Some(&e)) => (b, e),
                            _ => return Err(self.corrupt()),
                        };
                        let len = u32::from(base) + self.bits(input, u32::from(extra))?;
                        let symbol = self.dist.decode(input, self.step)?;
                        let at = usize::from(symbol);
                        let (base, extra) = match (DIST_BASE.get(at), DIST_EXTRA.get(at)) {
                            (Some(&b), Some(&e)) => (b, e),
                            _ => return Err(self.corrupt()),
                        };
                        let dist = u32::from(base) + self.bits(input, u32::from(extra))?;
                        if u64::from(dist) > self.total {
                            return Err(self.corrupt());
                        }
                        self.state = State::Copy { len, dist };
                    }
                }
                State::Copy { len, dist } => {
                    let mut len = len;
                    if self.fast {
                        len = self.copy_runs(len, dist as usize, out, &mut produced);
                    }
                    while len > 0 && produced < out.len() {
                        let from = (self.wpos + WINDOW - dist as usize) & (WINDOW - 1);
                        let byte = self.window.get(from).copied().unwrap_or(0);
                        self.put(byte, out, &mut produced);
                        len -= 1;
                    }
                    self.state = if len == 0 {
                        State::Codes
                    } else {
                        State::Copy { len, dist }
                    };
                }
            }
        }
        Ok(produced)
    }

    fn copy_runs(&mut self, len: u32, dist: usize, out: &mut [u8], produced: &mut usize) -> u32 {
        let mut len = len as usize;
        while len > 0 {
            let from = (self.wpos + WINDOW - dist) & (WINDOW - 1);
            let n = len
                .min(out.len().saturating_sub(*produced))
                .min(dist)
                .min(WINDOW - from)
                .min(WINDOW - self.wpos);
            let to = self.wpos;
            if n == 0 || from + n > self.window.len() || to + n > self.window.len() {
                break;
            }
            self.window.copy_within(from..from + n, to);
            let (Some(target), Some(source)) = (
                out.get_mut(*produced..*produced + n),
                self.window.get(to..to + n),
            ) else {
                break;
            };
            target.copy_from_slice(source);
            self.wpos = (to + n) & (WINDOW - 1);
            self.total += n as u64;
            *produced += n;
            len -= n;
        }
        len as u32
    }

    fn fixed(&mut self) {
        let mut lengths = [0u8; 288];
        for (symbol, len) in lengths.iter_mut().enumerate() {
            *len = match symbol {
                0..=143 => 8,
                144..=255 => 9,
                256..=279 => 7,
                _ => 8,
            };
        }
        self.lit.build(&lengths, Kind::Lens);
        self.dist.build(&[5u8; 32], Kind::Dists);
    }

    fn dynamic(&mut self, input: &mut Input) -> Result<(), DecodeError> {
        let head = self.bits(input, 14)?;
        let nlen = (head & 0x1F) as usize + 257;
        let ndist = ((head >> 5) & 0x1F) as usize + 1;
        let ncode = ((head >> 10) & 0xF) as usize + 4;
        if nlen > 286 || ndist > 30 {
            return Err(self.corrupt());
        }
        let mut code_lengths = [0u8; 19];
        for &at in ORDER.iter().take(ncode) {
            let len = self.bits(input, 3)? as u8;
            if let Some(slot) = code_lengths.get_mut(at) {
                *slot = len;
            }
        }
        if !self.codes.build(&code_lengths, Kind::Codes) {
            return Err(self.corrupt());
        }
        let total = nlen + ndist;
        let mut lengths = [0u8; 316];
        let mut have = 0usize;
        while have < total {
            let symbol = self.codes.decode(input, self.step)?;
            let (value, copy) = match symbol {
                0..=15 => (symbol as u8, 1usize),
                16 => {
                    let extra = self.bits(input, 2)?;
                    let previous = match have.checked_sub(1).and_then(|at| lengths.get(at)) {
                        Some(&previous) => previous,
                        None => return Err(self.corrupt()),
                    };
                    (previous, 3 + extra as usize)
                }
                17 => (0, 3 + self.bits(input, 3)? as usize),
                _ => (0, 11 + self.bits(input, 7)? as usize),
            };
            if have + copy > total {
                return Err(self.corrupt());
            }
            for slot in lengths.iter_mut().skip(have).take(copy) {
                *slot = value;
            }
            have += copy;
        }
        if lengths.get(256).copied().unwrap_or(0) == 0 {
            return Err(self.corrupt());
        }
        let (lit, dist) = lengths.split_at(nlen);
        let dist = dist.get(..ndist).unwrap_or_default();
        if !self.lit.build(lit, Kind::Lens) || !self.dist.build(dist, Kind::Dists) {
            return Err(self.corrupt());
        }
        Ok(())
    }
}
