use crate::budget::OutOfMemory;
use crate::decode::DecodeError;
use crate::lexer::scan_scalar;
use crate::store::{ABSENT, ARR, DEAD, END, KeyIndex, LIT, LIVE, MISMATCH, OBJ, STR, Store};
use crate::text::{Text, literal_plain, string_plain};
use crate::view::{OTHER_PLAYER_TABLES, Selection};
use crate::{MAX_NESTING, Refusal};

pub enum Fail {
    Decode(DecodeError),
    Malformed,
    Nesting,
    Internal,
    OutOfMemory,
}

impl Fail {
    pub fn refusal(&self) -> Refusal {
        match self {
            Fail::Decode(error) => error.refusal(),
            Fail::Malformed => Refusal::MalformedJson,
            Fail::Nesting => Refusal::NestingTooDeep,
            Fail::Internal => Refusal::Internal,
            Fail::OutOfMemory => Refusal::OutOfMemory,
        }
    }
}

impl From<OutOfMemory> for Fail {
    fn from(_: OutOfMemory) -> Fail {
        Fail::OutOfMemory
    }
}

impl From<DecodeError> for Fail {
    fn from(error: DecodeError) -> Fail {
        Fail::Decode(error)
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Tok {
    Str,
    Other,
    BeginObj,
    EndObj,
    BeginArr,
    EndArr,
    Comma,
    Colon,
    Invalid,
    Eof,
}

fn class(c: Option<u32>) -> Tok {
    match c {
        None => Tok::Eof,
        Some(c) => match c {
            0x22 => Tok::Str,
            0x2C => Tok::Comma,
            0x3A => Tok::Colon,
            0x7B => Tok::BeginObj,
            0x7D => Tok::EndObj,
            0x5B => Tok::BeginArr,
            0x5D => Tok::EndArr,
            0x5C => Tok::Invalid,
            0..=0x20 => Tok::Invalid,
            _ => Tok::Other,
        },
    }
}

fn is_ws(c: u32) -> bool {
    c == 0x20 || c == 0x0A || c == 0x0D || c == 0x09
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Mode {
    Skip,
    Keep,
    Sel(usize),
    First(usize),
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum ValueMode {
    Skip,
    Keep,
    Node(usize),
    Absent,
}

struct Frame {
    obj: bool,
    mode: Mode,
    start: usize,
    index: Option<KeyIndex>,
    after_value: bool,
    count: u32,
    template: Option<usize>,
}

pub(crate) fn frames_need(depth: usize) -> usize {
    let mut capacity = 0usize;
    while capacity < depth {
        capacity = capacity.saturating_add(capacity.max(8));
    }
    capacity.saturating_mul(std::mem::size_of::<Frame>())
}

struct Parser<'p, 'a, 'b> {
    text: &'p mut Text<'a>,
    store: &'p mut Store<'b>,
    selection: &'p Selection,
    frames: Vec<Frame>,
}

pub fn read(text: &mut Text<'_>, store: &mut Store<'_>, selection: &Selection) -> Result<(), Fail> {
    let mut parser = Parser {
        text,
        store,
        selection,
        frames: Vec::new(),
    };
    let result = parser.run();
    let frames = std::mem::take(&mut parser.frames);
    parser.store.budget().free(frames);
    result
}

fn position(at: usize) -> Result<u32, Fail> {
    u32::try_from(at)
        .ok()
        .filter(|&p| p < u32::MAX - 1)
        .ok_or(Fail::Internal)
}

impl Parser<'_, '_, '_> {
    fn run(&mut self) -> Result<(), Fail> {
        self.value(ValueMode::Node(0))?;
        while let Some(frame) = self.frames.last() {
            let obj = frame.obj;
            let (mode, after) = (frame.mode, frame.after_value);
            if matches!(mode, Mode::Skip | Mode::Keep)
                && self.fast_member(obj, after, mode == Mode::Keep)?
            {
                continue;
            }
            let end = if obj { Tok::EndObj } else { Tok::EndArr };
            if !after {
                if !self.can_consume_value()? {
                    if self.consume_token()? != end {
                        return Err(Fail::Malformed);
                    }
                    self.close()?;
                    continue;
                }
            } else {
                let token = self.consume_token()?;
                if token == end {
                    self.close()?;
                    continue;
                }
                if token != Tok::Comma || !self.can_consume_value()? {
                    return Err(Fail::Malformed);
                }
            }
            if obj {
                self.entry()?;
            } else {
                self.element()?;
            }
        }
        if self.skip_ws()?.is_some() {
            return Err(Fail::Malformed);
        }
        Ok(())
    }

    fn fast_member(&mut self, obj: bool, after: bool, keep: bool) -> Result<bool, Fail> {
        let ahead = self.text.ahead();
        let close = if obj { b'}' } else { b']' };
        let first = ahead.first().copied();
        if first == Some(close) {
            self.text.advance(1);
            self.close()?;
            return Ok(true);
        }
        let skip = if after {
            if first != Some(b',') {
                return Ok(false);
            }
            1
        } else {
            0
        };
        let Some(scalar) = ahead.get(skip..).and_then(|rest| scan_scalar(rest, obj)) else {
            return Ok(false);
        };
        let used = skip + scalar.len - usize::from(scalar.comma);
        if keep {
            if let Some(key) = scalar.key {
                let entry = self.store.len();
                position(entry)?;
                self.store.push_u32(LIVE)?;
                self.store.push_bytes(key)?;
                self.store.push(END)?;
                let index = self
                    .frames
                    .last_mut()
                    .and_then(|frame| frame.index.as_mut())
                    .ok_or(Fail::Internal)?;
                if let Some(head) = index.find_or_insert(self.store, entry)? {
                    self.store.set_u32(entry, DEAD);
                    let value = position(self.store.len())?;
                    self.store.set_u32(head, value);
                }
            }
            self.store.push(if scalar.string { STR } else { LIT })?;
            self.store.push_bytes(scalar.value)?;
            self.store.push(END)?;
        }
        self.text.advance(used);
        let frame = self.frames.last_mut().ok_or(Fail::Internal)?;
        frame.after_value = true;
        if !obj {
            frame.count = frame.count.saturating_add(1);
        }
        Ok(true)
    }

    fn skip_ws(&mut self) -> Result<Option<u32>, Fail> {
        if let Some(&b) = self.text.ahead().first()
            && b < 0x80
            && !is_ws(u32::from(b))
        {
            return Ok(Some(u32::from(b)));
        }
        loop {
            match self.text.peek()? {
                Some(c) if is_ws(c) => {
                    self.text.next()?;
                }
                other => return Ok(other),
            }
        }
    }

    fn peek_token(&mut self) -> Result<Tok, Fail> {
        Ok(class(self.skip_ws()?))
    }

    fn consume_token(&mut self) -> Result<Tok, Fail> {
        self.skip_ws()?;
        Ok(class(self.text.next()?))
    }

    fn can_consume_value(&mut self) -> Result<bool, Fail> {
        Ok(!matches!(
            self.skip_ws()?,
            None | Some(0x7D) | Some(0x5D) | Some(0x3A) | Some(0x2C)
        ))
    }

    fn string(&mut self, keep: bool) -> Result<(), Fail> {
        let mut high: Option<u32> = None;
        loop {
            let run = self.text.plain_run(usize::MAX, string_plain);
            if !run.is_empty() {
                if keep {
                    if let Some(h) = high.take() {
                        self.store.push_char(h)?;
                    }
                    self.store.push_bytes(run)?;
                }
                continue;
            }
            let c = self.text.next()?.ok_or(Fail::Malformed)?;
            let unit = match c {
                0x22 => break,
                0x5C => {
                    let escape = self.text.next()?.ok_or(Fail::Malformed)?;
                    match escape {
                        0x75 => {
                            let mut unit = 0u32;
                            for _ in 0..4 {
                                let h = self.text.next()?.ok_or(Fail::Malformed)?;
                                let digit = char::from_u32(h)
                                    .and_then(|ch| ch.to_digit(16))
                                    .ok_or(Fail::Malformed)?;
                                unit = (unit << 4) | digit;
                            }
                            unit
                        }
                        0x62 => 0x08,
                        0x74 => 0x09,
                        0x6E => 0x0A,
                        0x66 => 0x0C,
                        0x72 => 0x0D,
                        0x2F | 0x22 | 0x5C => escape,
                        _ => return Err(Fail::Malformed),
                    }
                }
                other => other,
            };
            if !keep {
                continue;
            }
            if (0xDC00..=0xDFFF).contains(&unit)
                && let Some(h) = high.take()
            {
                let scalar = 0x10000 + ((h - 0xD800) << 10) + (unit - 0xDC00);
                self.store.push_char(scalar)?;
                continue;
            }
            if let Some(h) = high.take() {
                self.store.push_char(h)?;
            }
            if (0xD800..=0xDBFF).contains(&unit) {
                high = Some(unit);
            } else {
                self.store.push_char(unit)?;
            }
        }
        if let Some(h) = high {
            self.store.push_char(h)?;
        }
        Ok(())
    }

    fn literal(&mut self, keep: bool) -> Result<(), Fail> {
        loop {
            let run = self.text.plain_run(usize::MAX, literal_plain);
            if !run.is_empty() {
                if keep {
                    self.store.push_bytes(run)?;
                }
                continue;
            }
            let Some(c) = self.text.peek()? else {
                break;
            };
            if class(Some(c)) != Tok::Other {
                break;
            }
            self.text.next()?;
            if keep {
                self.store.push_char(c)?;
            }
        }
        Ok(())
    }

    fn value(&mut self, mode: ValueMode) -> Result<(), Fail> {
        if mode == ValueMode::Absent {
            self.store.push(ABSENT)?;
            return self.value(ValueMode::Skip);
        }
        let token = self.peek_token()?;
        match token {
            Tok::Str | Tok::Other => {
                let keep = mode != ValueMode::Skip;
                if keep {
                    self.store.push(if token == Tok::Str { STR } else { LIT })?;
                }
                if token == Tok::Str {
                    self.text.next()?;
                    self.string(keep)?;
                } else {
                    self.literal(keep)?;
                }
                if keep {
                    self.store.push(END)?;
                }
                Ok(())
            }
            Tok::BeginObj | Tok::BeginArr => {
                if self.frames.len() >= MAX_NESTING {
                    return Err(Fail::Nesting);
                }
                self.text.next()?;
                let obj = token == Tok::BeginObj;
                let frame_mode = match mode {
                    ValueMode::Skip | ValueMode::Absent => Mode::Skip,
                    ValueMode::Keep => Mode::Keep,
                    ValueMode::Node(n) => {
                        let selection = self.selection;
                        let node = selection.nodes.get(n).ok_or(Fail::Internal)?;
                        if node.keep {
                            Mode::Keep
                        } else if obj && node.first.is_none() {
                            Mode::Sel(n)
                        } else if !obj && node.first.is_some() {
                            Mode::First(n)
                        } else {
                            self.store.push(MISMATCH)?;
                            Mode::Skip
                        }
                    }
                };
                let start = self.store.len();
                let mut index = None;
                if frame_mode != Mode::Skip {
                    position(start)?;
                    self.store.push(if obj { OBJ } else { ARR })?;
                    self.store.push_u32(0)?;
                    if obj {
                        let template = self
                            .frames
                            .last()
                            .filter(|parent| !parent.obj && parent.mode == Mode::Keep)
                            .and_then(|parent| parent.template)
                            .filter(|_| frame_mode == Mode::Keep && self.store.templates);
                        index = Some(KeyIndex::following(&self.store.tape, template, start));
                    }
                }
                if self.peek_token()? == Tok::Comma {
                    return Err(Fail::Malformed);
                }
                if self.frames.len() == self.frames.capacity() {
                    let more = self.frames.capacity().max(8);
                    self.store.budget().reserve_exact(&mut self.frames, more)?;
                }
                self.frames.push(Frame {
                    obj,
                    mode: frame_mode,
                    start,
                    index,
                    after_value: false,
                    count: 0,
                    template: None,
                });
                Ok(())
            }
            _ => Err(Fail::Malformed),
        }
    }

    fn close(&mut self) -> Result<(), Fail> {
        let frame = self.frames.pop().ok_or(Fail::Internal)?;
        if frame.mode != Mode::Skip {
            let end = position(self.store.len())?;
            self.store.set_u32(frame.start + 1, end);
        }
        if let Some(index) = frame.index {
            if frame.mode == Mode::Keep
                && !index.repeated()
                && let Some(parent) = self.frames.last_mut()
                && !parent.obj
                && parent.mode == Mode::Keep
            {
                parent.template = Some(frame.start);
            }
            self.store.free_index(index);
        }
        Ok(())
    }

    fn element(&mut self) -> Result<(), Fail> {
        let frame = self.frames.last_mut().ok_or(Fail::Internal)?;
        frame.after_value = true;
        let count = frame.count;
        frame.count = frame.count.saturating_add(1);
        let mode = match frame.mode {
            Mode::Skip | Mode::Sel(_) => ValueMode::Skip,
            Mode::Keep => ValueMode::Keep,
            Mode::First(n) => {
                if count == 0 {
                    let first = self
                        .selection
                        .nodes
                        .get(n)
                        .and_then(|node| node.first)
                        .ok_or(Fail::Internal)?;
                    ValueMode::Node(first)
                } else {
                    ValueMode::Skip
                }
            }
        };
        self.value(mode)
    }

    fn entry(&mut self) -> Result<(), Fail> {
        let frame = self.frames.last_mut().ok_or(Fail::Internal)?;
        frame.after_value = true;
        let mode = frame.mode;
        if self.consume_token()? != Tok::Str {
            return Err(Fail::Malformed);
        }
        if mode == Mode::Skip || matches!(mode, Mode::First(_)) {
            self.string(false)?;
            self.colon()?;
            return self.value(ValueMode::Skip);
        }
        let entry = self.store.len();
        position(entry)?;
        self.store.push_u32(LIVE)?;
        self.string(true)?;
        self.store.push(END)?;
        self.colon()?;
        let child = match mode {
            Mode::Sel(n) => {
                let selection = self.selection;
                let node = selection.nodes.get(n).ok_or(Fail::Internal)?;
                let (found, other) = {
                    let key = self
                        .store
                        .tape
                        .get(entry + 4..self.store.len().saturating_sub(1))
                        .unwrap_or_default();
                    let found = node
                        .children
                        .iter()
                        .find(|(k, _)| *k == key)
                        .map(|(_, i)| *i);
                    (found, OTHER_PLAYER_TABLES.contains(&key))
                };
                if node.all_arrays && !other && self.peek_token()? == Tok::BeginArr {
                    ValueMode::Keep
                } else if let Some(c) = found {
                    ValueMode::Node(c)
                } else if node.all_arrays {
                    ValueMode::Absent
                } else {
                    self.store.truncate(entry);
                    return self.value(ValueMode::Skip);
                }
            }
            _ => ValueMode::Keep,
        };
        self.dedupe(entry)?;
        self.value(child)
    }

    fn dedupe(&mut self, entry: usize) -> Result<(), Fail> {
        let index = self
            .frames
            .last_mut()
            .and_then(|frame| frame.index.as_mut())
            .ok_or(Fail::Internal)?;
        let head = index.find_or_insert(self.store, entry)?;
        if let Some(head) = head {
            self.store.set_u32(entry, DEAD);
            let value = position(self.store.len())?;
            self.store.set_u32(head, value);
        }
        Ok(())
    }

    fn colon(&mut self) -> Result<(), Fail> {
        if self.consume_token()? != Tok::Colon {
            return Err(Fail::Malformed);
        }
        Ok(())
    }
}
