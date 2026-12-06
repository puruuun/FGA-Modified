use crate::budget::{Budget, OutOfMemory};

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

enum Look {
    Need,
    Sym(u16, u32),
    Invalid,
}

struct Table {
    kind: Kind,
    counts: [u16; 16],
    symbols: [u16; 320],
    fast: Vec<u16>,
    max: u32,
    empty: bool,
}

impl Table {
    fn new(kind: Kind, budget: &Budget) -> Result<Table, OutOfMemory> {
        Ok(Table {
            kind,
            counts: [0; 16],
            symbols: [0; 320],
            fast: budget.filled(1 << FAST_BITS, 0u16)?,
            max: 0,
            empty: true,
        })
    }

    fn build(&mut self, lengths: &[u8]) -> bool {
        self.counts = [0; 16];
        for &len in lengths {
            if let Some(count) = self.counts.get_mut(usize::from(len)) {
                *count += 1;
            }
        }
        if let Some(zero) = self.counts.get_mut(0) {
            *zero = 0;
        }
        self.fast.iter_mut().for_each(|e| *e = 0);
        self.max = (1..16u32)
            .rev()
            .find(|&l| self.counts.get(l as usize).copied().unwrap_or(0) > 0)
            .unwrap_or(0);
        if self.max == 0 {
            self.empty = true;
            return true;
        }
        self.empty = false;
        let mut left: i32 = 1;
        for len in 1..16 {
            left <<= 1;
            left -= i32::from(self.counts.get(len).copied().unwrap_or(0));
            if left < 0 {
                return false;
            }
        }
        if left > 0 && (self.kind == Kind::Codes || self.max != 1) {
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
            if len != 0
                && let Some(offset) = offsets.get_mut(usize::from(len))
            {
                if let Some(slot) = self.symbols.get_mut(usize::from(*offset)) {
                    *slot = symbol as u16;
                }
                *offset += 1;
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

    fn look(&self, hold: u64, bits: u32) -> Look {
        if self.empty {
            if bits < 1 {
                return Look::Need;
            }
            return if self.kind == Kind::Codes {
                Look::Sym(0, 1)
            } else {
                Look::Invalid
            };
        }
        let entry = self
            .fast
            .get((hold & ((1 << FAST_BITS) - 1)) as usize)
            .copied()
            .unwrap_or(0);
        let len = u32::from(entry >> 9);
        if len != 0 {
            return if len <= bits {
                Look::Sym(entry & 0x1FF, len)
            } else {
                Look::Need
            };
        }
        let mut code: i32 = 0;
        let mut first: i32 = 0;
        let mut index: i32 = 0;
        for len in 1..=self.max {
            if len > bits {
                return Look::Need;
            }
            code |= ((hold >> (len - 1)) & 1) as i32;
            let count = i32::from(self.counts.get(len as usize).copied().unwrap_or(0));
            if code - first < count {
                let at = (index + code - first) as usize;
                return Look::Sym(self.symbols.get(at).copied().unwrap_or(0), len);
            }
            index += count;
            first += count;
            first <<= 1;
            code <<= 1;
        }
        Look::Invalid
    }

    fn fixed_lens(&mut self) {
        let mut lengths = [0u8; 288];
        for (symbol, len) in lengths.iter_mut().enumerate() {
            *len = match symbol {
                0..=143 => 8,
                144..=255 => 9,
                256..=279 => 7,
                _ => 8,
            };
        }
        self.build(&lengths);
    }

    fn fixed_dists(&mut self) {
        self.build(&[5u8; 32]);
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Mode {
    Head,
    DictId,
    Dict,
    Type,
    Stored,
    Copy,
    Table,
    LenLens,
    CodeLens,
    Len,
    LenExt,
    Dist,
    DistExt,
    Match,
    Lit,
    Check,
    Done,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DataError;

pub struct ZInflater {
    zlib: bool,
    mode: Mode,
    hold: u64,
    bits: u32,
    last: bool,
    length: u32,
    extra: u32,
    offset: u32,
    nlen: usize,
    ndist: usize,
    ncode: usize,
    have: usize,
    lens: [u8; 320],
    lit: Table,
    dist: Table,
    codes: Table,
    window: Vec<u8>,
    wpos: usize,
    total: u64,
    adler_a: u32,
    adler_b: u32,
    pub finished: bool,
    pub need_dict: bool,
}

pub struct Progress {
    pub consumed: usize,
    pub written: usize,
}

impl ZInflater {
    pub fn new(zlib: bool, budget: &Budget) -> Result<ZInflater, OutOfMemory> {
        Ok(ZInflater {
            zlib,
            mode: if zlib { Mode::Head } else { Mode::Type },
            hold: 0,
            bits: 0,
            last: false,
            length: 0,
            extra: 0,
            offset: 0,
            nlen: 0,
            ndist: 0,
            ncode: 0,
            have: 0,
            lens: [0; 320],
            lit: Table::new(Kind::Lens, budget)?,
            dist: Table::new(Kind::Dists, budget)?,
            codes: Table::new(Kind::Codes, budget)?,
            window: budget.filled(WINDOW, 0u8)?,
            wpos: 0,
            total: 0,
            adler_a: 1,
            adler_b: 0,
            finished: false,
            need_dict: false,
        })
    }

    pub fn free(self, budget: &Budget) {
        budget.free(self.window);
        budget.free(self.lit.fast);
        budget.free(self.dist.fast);
        budget.free(self.codes.fast);
    }

    pub fn reset(&mut self) {
        self.mode = if self.zlib { Mode::Head } else { Mode::Type };
        self.hold = 0;
        self.bits = 0;
        self.last = false;
        self.wpos = 0;
        self.total = 0;
        self.adler_a = 1;
        self.adler_b = 0;
        self.finished = false;
        self.need_dict = false;
    }

    pub fn written_total(&self) -> u64 {
        self.total
    }

    fn adler(&mut self, data: &[u8]) {
        for chunk in data.chunks(5552) {
            for &byte in chunk {
                self.adler_a += u32::from(byte);
                self.adler_b += self.adler_a;
            }
            self.adler_a %= 65521;
            self.adler_b %= 65521;
        }
    }

    fn emit(&mut self, byte: u8, out: &mut [u8], put: &mut usize) {
        if let Some(slot) = self.window.get_mut(self.wpos) {
            *slot = byte;
        }
        self.wpos = (self.wpos + 1) & (WINDOW - 1);
        self.total += 1;
        if let Some(slot) = out.get_mut(*put) {
            *slot = byte;
        }
        *put += 1;
    }

    pub fn inflate(&mut self, input: &[u8], out: &mut [u8]) -> Result<Progress, DataError> {
        let mut next = 0usize;
        let mut put = 0usize;
        let mut checked = 0usize;
        let result = self.run(input, out, &mut next, &mut put, &mut checked);
        if self.zlib
            && let Some(done) = out.get(checked..put)
        {
            self.adler(done);
        }
        result.map(|()| Progress {
            consumed: next,
            written: put,
        })
    }

    fn pull(&mut self, input: &[u8], next: &mut usize) -> bool {
        match input.get(*next) {
            Some(&byte) => {
                self.hold |= u64::from(byte) << self.bits;
                self.bits += 8;
                *next += 1;
                true
            }
            None => false,
        }
    }

    fn need(&mut self, n: u32, input: &[u8], next: &mut usize) -> bool {
        while self.bits < n {
            if !self.pull(input, next) {
                return false;
            }
        }
        true
    }

    fn take(&mut self, n: u32) -> u32 {
        let v = (self.hold & ((1u64 << n) - 1)) as u32;
        self.drop_bits(n);
        v
    }

    fn drop_bits(&mut self, n: u32) {
        self.hold = self.hold.checked_shr(n).unwrap_or(0);
        self.bits = self.bits.saturating_sub(n);
    }

    fn decode(&mut self, which: Kind, input: &[u8], next: &mut usize) -> Option<Look> {
        loop {
            let table = match which {
                Kind::Codes => &self.codes,
                Kind::Lens => &self.lit,
                Kind::Dists => &self.dist,
            };
            match table.look(self.hold, self.bits) {
                Look::Need => {
                    if !self.pull(input, next) {
                        return None;
                    }
                }
                other => return Some(other),
            }
        }
    }

    fn run(
        &mut self,
        input: &[u8],
        out: &mut [u8],
        next: &mut usize,
        put: &mut usize,
        checked: &mut usize,
    ) -> Result<(), DataError> {
        loop {
            match self.mode {
                Mode::Head => {
                    if !self.need(16, input, next) {
                        return Ok(());
                    }
                    let cmf = (self.hold & 0xFF) as u32;
                    let flg = ((self.hold >> 8) & 0xFF) as u32;
                    if !((cmf << 8) + flg).is_multiple_of(31)
                        || cmf & 0x0F != 8
                        || (cmf >> 4) + 8 > 15
                    {
                        return Err(DataError);
                    }
                    let dict = flg & 0x20 != 0;
                    self.hold = 0;
                    self.bits = 0;
                    self.mode = if dict { Mode::DictId } else { Mode::Type };
                }
                Mode::DictId => {
                    if !self.need(32, input, next) {
                        return Ok(());
                    }
                    self.hold = 0;
                    self.bits = 0;
                    self.mode = Mode::Dict;
                }
                Mode::Dict => {
                    self.need_dict = true;
                    return Ok(());
                }
                Mode::Type => {
                    if self.last {
                        let partial = self.bits & 7;
                        self.drop_bits(partial);
                        self.mode = Mode::Check;
                        continue;
                    }
                    if !self.need(3, input, next) {
                        return Ok(());
                    }
                    self.last = self.take(1) == 1;
                    match self.take(2) {
                        0 => self.mode = Mode::Stored,
                        1 => {
                            self.lit.fixed_lens();
                            self.dist.fixed_dists();
                            self.mode = Mode::Len;
                        }
                        2 => self.mode = Mode::Table,
                        _ => return Err(DataError),
                    }
                }
                Mode::Stored => {
                    let partial = self.bits & 7;
                    self.drop_bits(partial);
                    if !self.need(32, input, next) {
                        return Ok(());
                    }
                    let lens = (self.hold & 0xFFFF_FFFF) as u32;
                    if (lens & 0xFFFF) != ((lens >> 16) ^ 0xFFFF) {
                        return Err(DataError);
                    }
                    self.length = lens & 0xFFFF;
                    self.hold = 0;
                    self.bits = 0;
                    self.mode = Mode::Copy;
                }
                Mode::Copy => {
                    if self.length == 0 {
                        self.mode = Mode::Type;
                        continue;
                    }
                    let have = input.len().saturating_sub(*next);
                    let left = out.len().saturating_sub(*put);
                    let copy = (self.length as usize).min(have).min(left);
                    if copy == 0 {
                        return Ok(());
                    }
                    for _ in 0..copy {
                        let byte = input.get(*next).copied().unwrap_or(0);
                        *next += 1;
                        self.emit(byte, out, put);
                    }
                    self.length -= copy as u32;
                }
                Mode::Table => {
                    if !self.need(14, input, next) {
                        return Ok(());
                    }
                    self.nlen = self.take(5) as usize + 257;
                    self.ndist = self.take(5) as usize + 1;
                    self.ncode = self.take(4) as usize + 4;
                    if self.nlen > 286 || self.ndist > 30 {
                        return Err(DataError);
                    }
                    self.have = 0;
                    self.lens = [0; 320];
                    self.mode = Mode::LenLens;
                }
                Mode::LenLens => {
                    while self.have < self.ncode {
                        if !self.need(3, input, next) {
                            return Ok(());
                        }
                        let v = self.take(3) as u8;
                        if let Some(&at) = ORDER.get(self.have)
                            && let Some(slot) = self.lens.get_mut(at)
                        {
                            *slot = v;
                        }
                        self.have += 1;
                    }
                    while self.have < 19 {
                        if let Some(&at) = ORDER.get(self.have)
                            && let Some(slot) = self.lens.get_mut(at)
                        {
                            *slot = 0;
                        }
                        self.have += 1;
                    }
                    let lengths = self.lens;
                    if !self.codes.build(lengths.get(..19).unwrap_or_default()) {
                        return Err(DataError);
                    }
                    self.have = 0;
                    self.mode = Mode::CodeLens;
                }
                Mode::CodeLens => {
                    let total = self.nlen + self.ndist;
                    while self.have < total {
                        let (symbol, len) = match self.decode(Kind::Codes, input, next) {
                            None => return Ok(()),
                            Some(Look::Sym(s, l)) => (s, l),
                            Some(_) => return Err(DataError),
                        };
                        if symbol < 16 {
                            self.drop_bits(len);
                            if let Some(slot) = self.lens.get_mut(self.have) {
                                *slot = symbol as u8;
                            }
                            self.have += 1;
                            continue;
                        }
                        let extra = match symbol {
                            16 => 2,
                            17 => 3,
                            _ => 7,
                        };
                        if !self.need(len + extra, input, next) {
                            return Ok(());
                        }
                        self.drop_bits(len);
                        let (value, copy) = match symbol {
                            16 => {
                                let previous =
                                    match self.have.checked_sub(1).and_then(|at| self.lens.get(at))
                                    {
                                        Some(&p) => p,
                                        None => return Err(DataError),
                                    };
                                (previous, 3 + self.take(2) as usize)
                            }
                            17 => (0, 3 + self.take(3) as usize),
                            _ => (0, 11 + self.take(7) as usize),
                        };
                        if self.have + copy > total {
                            return Err(DataError);
                        }
                        for slot in self.lens.iter_mut().skip(self.have).take(copy) {
                            *slot = value;
                        }
                        self.have += copy;
                    }
                    if self.lens.get(256).copied().unwrap_or(0) == 0 {
                        return Err(DataError);
                    }
                    let lengths = self.lens;
                    let (lit, dist) = lengths.split_at(self.nlen.min(lengths.len()));
                    if !self.lit.build(lit) {
                        return Err(DataError);
                    }
                    if !self.dist.build(dist.get(..self.ndist).unwrap_or_default()) {
                        return Err(DataError);
                    }
                    self.mode = Mode::Len;
                }
                Mode::Len => {
                    let (symbol, len) = match self.decode(Kind::Lens, input, next) {
                        None => return Ok(()),
                        Some(Look::Sym(s, l)) => (s, l),
                        Some(_) => return Err(DataError),
                    };
                    self.drop_bits(len);
                    if symbol < 256 {
                        self.length = u32::from(symbol);
                        self.mode = Mode::Lit;
                    } else if symbol == 256 {
                        self.mode = Mode::Type;
                    } else {
                        let at = usize::from(symbol - 257);
                        match (LEN_BASE.get(at), LEN_EXTRA.get(at)) {
                            (Some(&b), Some(&e)) => {
                                self.length = u32::from(b);
                                self.extra = u32::from(e);
                            }
                            _ => return Err(DataError),
                        }
                        self.mode = Mode::LenExt;
                    }
                }
                Mode::LenExt => {
                    if self.extra > 0 {
                        if !self.need(self.extra, input, next) {
                            return Ok(());
                        }
                        let extra = self.extra;
                        self.length += self.take(extra);
                    }
                    self.mode = Mode::Dist;
                }
                Mode::Dist => {
                    let (symbol, len) = match self.decode(Kind::Dists, input, next) {
                        None => return Ok(()),
                        Some(Look::Sym(s, l)) => (s, l),
                        Some(_) => return Err(DataError),
                    };
                    self.drop_bits(len);
                    let at = usize::from(symbol);
                    match (DIST_BASE.get(at), DIST_EXTRA.get(at)) {
                        (Some(&b), Some(&e)) => {
                            self.offset = u32::from(b);
                            self.extra = u32::from(e);
                        }
                        _ => return Err(DataError),
                    }
                    self.mode = Mode::DistExt;
                }
                Mode::DistExt => {
                    if self.extra > 0 {
                        if !self.need(self.extra, input, next) {
                            return Ok(());
                        }
                        let extra = self.extra;
                        self.offset += self.take(extra);
                    }
                    self.mode = Mode::Match;
                }
                Mode::Match => {
                    if *put >= out.len() {
                        return Ok(());
                    }
                    if u64::from(self.offset) > self.total {
                        return Err(DataError);
                    }
                    while self.length > 0 && *put < out.len() {
                        let from = (self.wpos + WINDOW - self.offset as usize) & (WINDOW - 1);
                        let byte = self.window.get(from).copied().unwrap_or(0);
                        self.emit(byte, out, put);
                        self.length -= 1;
                    }
                    if self.length == 0 {
                        self.mode = Mode::Len;
                    }
                }
                Mode::Lit => {
                    if *put >= out.len() {
                        return Ok(());
                    }
                    let byte = self.length as u8;
                    self.emit(byte, out, put);
                    self.mode = Mode::Len;
                }
                Mode::Check => {
                    if self.zlib {
                        if !self.need(32, input, next) {
                            return Ok(());
                        }
                        if let Some(done) = out.get(*checked..*put) {
                            self.adler(done);
                        }
                        *checked = *put;
                        let v = (self.hold & 0xFFFF_FFFF) as u32;
                        let expected = (self.adler_b << 16) | self.adler_a;
                        if v.swap_bytes() != expected {
                            return Err(DataError);
                        }
                        self.hold = 0;
                        self.bits = 0;
                    }
                    self.mode = Mode::Done;
                }
                Mode::Done => {
                    self.finished = true;
                    return Ok(());
                }
            }
        }
    }
}
