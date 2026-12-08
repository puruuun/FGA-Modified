use crate::budget::Budget;
use crate::json::Fail;
use crate::lexer::{Ignore, Lexer, Tok, Units, scan_key, scan_scalar};
use crate::store::{ABSENT, ARR, DEAD, END, KeyIndex, LIT, LIVE, MISMATCH, OBJ, STR, Store};
use crate::view::OTHER_PLAYER_TABLES;
use crate::write::{
    self, Sink, Writer, emit, entries, items, key, lookup, tag, text, value, value_quoted,
};
use crate::{MAX_NESTING, Refusal, SCHEMA};

const OPEN_OBJ: u16 = 0x7B;
const CLOSE_OBJ: u16 = 0x7D;
const OPEN_ARR: u16 = 0x5B;
const CLOSE_ARR: u16 = 0x5D;
const COLON: u16 = 0x3A;

const LOGIN_TOP: [&[u8]; 2] = [b"response", b"cache"];
const CACHE: [&[u8]; 4] = [b"replaced", b"updated", b"deleted", b"serverTime"];
const SLICE: [&[u8]; 1] = [b"cache"];
const OWN_TABLES: [&[u8]; 8] = [
    b"userGame",
    b"userItem",
    b"userSvt",
    b"userSvtCollection",
    b"userQuest",
    b"userEquip",
    b"userEvent",
    b"userCommandCode",
];
const SECTION: [&[u8]; 10] = [
    b"tblFriend",
    b"otherUserGame",
    b"userGame",
    b"userItem",
    b"userSvt",
    b"userSvtCollection",
    b"userQuest",
    b"userEquip",
    b"userEvent",
    b"userCommandCode",
];
const USER_ID: [&[u8]; 1] = [b"userId"];

fn position(at: usize) -> Result<u32, Fail> {
    u32::try_from(at)
        .ok()
        .filter(|&p| p < u32::MAX - 1)
        .ok_or(Fail::Internal)
}

#[derive(Clone, Copy)]
struct Match<'n> {
    names: &'n [&'n [u8]],
    alive: u32,
    len: usize,
}

impl<'n> Match<'n> {
    fn new(names: &'n [&'n [u8]]) -> Match<'n> {
        let alive = if names.len() >= 32 {
            u32::MAX
        } else {
            (1u32 << names.len()) - 1
        };
        Match {
            names,
            alive,
            len: 0,
        }
    }

    fn feed(&mut self, u: u16) {
        for (i, name) in self.names.iter().enumerate().take(32) {
            let bit = 1u32 << i;
            if self.alive & bit != 0 && name.get(self.len).map(|&b| u16::from(b)) != Some(u) {
                self.alive &= !bit;
            }
        }
        self.len = self.len.saturating_add(1);
    }

    fn found(&self) -> Option<usize> {
        self.names
            .iter()
            .enumerate()
            .take(32)
            .find(|(i, name)| self.alive & (1u32 << i) != 0 && name.len() == self.len)
            .map(|(i, _)| i)
    }
}

struct Wtf8 {
    high: Option<u16>,
}

impl Wtf8 {
    fn put(&mut self, store: &mut Store<'_>, u: u16) -> Result<(), Fail> {
        if (0xDC00..=0xDFFF).contains(&u)
            && let Some(h) = self.high.take()
        {
            let scalar = 0x10000 + ((u32::from(h) - 0xD800) << 10) + (u32::from(u) - 0xDC00);
            store.push_char(scalar)?;
            return Ok(());
        }
        if let Some(h) = self.high.take() {
            store.push_char(u32::from(h))?;
        }
        if (0xD800..=0xDBFF).contains(&u) {
            self.high = Some(u);
        } else {
            store.push_char(u32::from(u))?;
        }
        Ok(())
    }

    fn ascii(&mut self, store: &mut Store<'_>, run: &[u8]) -> Result<(), Fail> {
        if let Some(h) = self.high.take() {
            store.push_char(u32::from(h))?;
        }
        store.push_bytes(run)?;
        Ok(())
    }

    fn finish(&mut self, store: &mut Store<'_>) -> Result<(), Fail> {
        if let Some(h) = self.high.take() {
            store.push_char(u32::from(h))?;
        }
        Ok(())
    }
}

struct Collect<'s, 'b, 'n> {
    store: Option<&'s mut Store<'b>>,
    wtf: Wtf8,
    matcher: Option<Match<'n>>,
}

impl Units for Collect<'_, '_, '_> {
    fn unit(&mut self, u: u16) -> Result<(), Fail> {
        if let Some(m) = self.matcher.as_mut() {
            m.feed(u);
        }
        if let Some(store) = self.store.as_mut() {
            self.wtf.put(store, u)?;
        }
        Ok(())
    }

    fn ascii(&mut self, run: &[u8]) -> Result<(), Fail> {
        if let Some(m) = self.matcher.as_mut() {
            for &b in run {
                m.feed(u16::from(b));
            }
        }
        if let Some(store) = self.store.as_mut() {
            self.wtf.ascii(store, run)?;
        }
        Ok(())
    }
}

impl Collect<'_, '_, '_> {
    fn finish(&mut self) -> Result<Option<usize>, Fail> {
        if let Some(store) = self.store.as_mut() {
            self.wtf.finish(store)?;
        }
        Ok(self.matcher.and_then(|m| m.found()))
    }
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Mode {
    Keep,
    Skip,
    Row,
}

struct Frame {
    obj: bool,
    begun: bool,
    kept: bool,
    start: usize,
    index: Option<KeyIndex>,
    template: Option<usize>,
}

enum State {
    Value,
    After,
    Loop,
}

struct Dec<'l, 't, 'a, 'b> {
    lx: &'l mut Lexer<'t, 'a>,
    store: &'l mut Store<'b>,
    budget: &'b Budget,
    frames: Vec<Frame>,
}

pub fn login(lx: &mut Lexer<'_, '_>, store: &mut Store<'_>) -> Result<(), Fail> {
    let budget = store.budget();
    let mut dec = Dec {
        lx,
        store,
        budget,
        frames: Vec::new(),
    };
    let result = dec.login_top();
    dec.release();
    result
}

pub fn friend(lx: &mut Lexer<'_, '_>, store: &mut Store<'_>) -> Result<(), Fail> {
    let budget = store.budget();
    let mut dec = Dec {
        lx,
        store,
        budget,
        frames: Vec::new(),
    };
    let result = dec.slice();
    dec.release();
    result
}

impl Dec<'_, '_, '_, '_> {
    fn release(&mut self) {
        for frame in self.frames.drain(..) {
            if let Some(index) = frame.index {
                self.store.free_index(index);
            }
        }
        self.budget.free(std::mem::take(&mut self.frames));
    }

    fn begin(&mut self, open: u16) -> Result<(), Fail> {
        self.lx.consume_char(open)?;
        if self.lx.peek_token()? == Tok::Comma {
            return Err(Fail::Malformed);
        }
        Ok(())
    }

    fn end(&mut self, close: u16) -> Result<(), Fail> {
        if self.lx.try_consume_comma()? {
            return Err(Fail::Malformed);
        }
        self.lx.consume_char(close)
    }

    fn null(&mut self) -> Result<bool, Fail> {
        if self.lx.try_consume_null()? {
            self.store.push(MISMATCH)?;
            return Ok(true);
        }
        Ok(false)
    }

    fn open_tape(&mut self, obj: bool) -> Result<usize, Fail> {
        let start = self.store.len();
        position(start)?;
        self.store.push(if obj { OBJ } else { ARR })?;
        self.store.push_u32(0)?;
        Ok(start)
    }

    fn close_tape(&mut self, start: usize) -> Result<(), Fail> {
        let end = position(self.store.len())?;
        self.store.set_u32(start + 1, end);
        Ok(())
    }

    fn named_entry(&mut self, index: &mut KeyIndex, name: &[u8]) -> Result<(), Fail> {
        let entry = self.store.len();
        position(entry)?;
        self.store.push_u32(LIVE)?;
        for &b in name {
            self.store.push(b)?;
        }
        self.store.push(END)?;
        self.dedupe(index, entry)
    }

    fn dedupe(&mut self, index: &mut KeyIndex, entry: usize) -> Result<(), Fail> {
        if let Some(head) = index.find_or_insert(self.store, entry)? {
            self.redirect(entry, head)?;
        }
        Ok(())
    }

    fn redirect(&mut self, entry: usize, head: usize) -> Result<(), Fail> {
        self.store.truncate(entry);
        self.store.push_u32(DEAD)?;
        self.store.push(END)?;
        let value = position(self.store.len())?;
        self.store.set_u32(head, value);
        Ok(())
    }

    fn object_index(&mut self, names: &[&[u8]]) -> Result<Option<usize>, Fail> {
        let mut has_comma = self.lx.try_consume_comma()?;
        while self.lx.can_consume_value()? {
            let mut collect = Collect {
                store: None,
                wtf: Wtf8 { high: None },
                matcher: Some(Match::new(names)),
            };
            self.lx.string(&mut collect)?;
            let found = collect.finish()?;
            self.lx.consume_char(COLON)?;
            if found.is_some() {
                return Ok(found);
            }
            self.lx.skip_element()?;
            has_comma = self.lx.try_consume_comma()?;
        }
        if has_comma {
            return Err(Fail::Malformed);
        }
        Ok(None)
    }

    fn list_index(&mut self, first: &mut bool) -> Result<bool, Fail> {
        let has_comma = self.lx.try_consume_comma()?;
        if self.lx.can_consume_value()? {
            if !*first && !has_comma {
                return Err(Fail::Malformed);
            }
            *first = false;
            return Ok(true);
        }
        if has_comma {
            return Err(Fail::Malformed);
        }
        Ok(false)
    }

    fn class<F>(&mut self, names: &[&[u8]], mut field: F) -> Result<(), Fail>
    where
        F: FnMut(&mut Self, usize) -> Result<(), Fail>,
    {
        self.begin(OPEN_OBJ)?;
        let start = self.open_tape(true)?;
        let mut index = KeyIndex::new();
        let result = (|| {
            while let Some(i) = self.object_index(names)? {
                let name = names.get(i).copied().ok_or(Fail::Internal)?;
                self.named_entry(&mut index, name)?;
                field(self, i)?;
            }
            self.end(CLOSE_OBJ)
        })();
        self.store.free_index(index);
        result?;
        self.close_tape(start)
    }

    fn login_top(&mut self) -> Result<(), Fail> {
        self.class(&LOGIN_TOP, |dec, i| {
            if dec.null()? {
                return Ok(());
            }
            if i == 0 {
                dec.array_or_mismatch(0)
            } else {
                dec.login_cache()
            }
        })?;
        self.lx.expect_eof()
    }

    fn array_or_mismatch(&mut self, depth: usize) -> Result<(), Fail> {
        if self.lx.peek_token()? == Tok::BeginArr {
            self.tree(depth, Mode::Keep)?;
        } else {
            self.tree(depth, Mode::Skip)?;
            self.store.push(MISMATCH)?;
        }
        Ok(())
    }

    fn login_cache(&mut self) -> Result<(), Fail> {
        self.class(&CACHE, |dec, i| {
            if dec.null()? {
                return Ok(());
            }
            if i == 3 {
                dec.tree(1, Mode::Keep).map(|_| ())
            } else {
                dec.tables()
            }
        })
    }

    fn tables(&mut self) -> Result<(), Fail> {
        self.begin(OPEN_OBJ)?;
        let start = self.open_tape(true)?;
        let mut index = KeyIndex::new();
        let result = self.table_entries(&mut index);
        self.store.free_index(index);
        result?;
        self.close_tape(start)
    }

    fn table_entries(&mut self, index: &mut KeyIndex) -> Result<(), Fail> {
        let mut first = true;
        loop {
            let has_comma = if first {
                false
            } else {
                self.lx.try_consume_comma()?
            };
            if !self.lx.can_consume_value()? {
                if has_comma {
                    return Err(Fail::Malformed);
                }
                break;
            }
            if has_comma == first {
                return Err(Fail::Malformed);
            }
            first = false;
            let entry = self.store.len();
            position(entry)?;
            self.store.push_u32(LIVE)?;
            let other = {
                let mut collect = Collect {
                    store: Some(&mut *self.store),
                    wtf: Wtf8 { high: None },
                    matcher: Some(Match::new(&OTHER_PLAYER_TABLES)),
                };
                self.lx.string(&mut collect)?;
                collect.finish()?.is_some()
            };
            self.store.push(END)?;
            self.lx.consume_char(COLON)?;
            if !self.lx.can_consume_value()? {
                return Err(Fail::Malformed);
            }
            if other {
                self.store.truncate(entry);
                self.begin(OPEN_ARR)?;
                let mut first_row = true;
                while self.list_index(&mut first_row)? {
                    self.tree(4, Mode::Skip)?;
                }
                self.end(CLOSE_ARR)?;
            } else {
                self.dedupe(index, entry)?;
                self.array_or_mismatch(3)?;
            }
        }
        self.end(CLOSE_OBJ)
    }

    fn slice(&mut self) -> Result<(), Fail> {
        self.class(&SLICE, |dec, _| {
            if dec.null()? {
                return Ok(());
            }
            dec.friend_cache()
        })?;
        self.lx.expect_eof()
    }

    fn friend_cache(&mut self) -> Result<(), Fail> {
        self.class(&CACHE, |dec, i| {
            if dec.null()? {
                return Ok(());
            }
            if i == 3 {
                if matches!(dec.lx.peek_token()?, Tok::BeginObj | Tok::BeginArr) {
                    dec.tree(1, Mode::Skip)?;
                    return Err(Fail::Malformed);
                }
                dec.tree(1, Mode::Keep).map(|_| ())
            } else {
                dec.section(i)
            }
        })
    }

    fn section(&mut self, which: usize) -> Result<(), Fail> {
        self.class(&SECTION, |dec, i| {
            if dec.null()? {
                return Ok(());
            }
            match i {
                0 | 1 => {
                    let keep = (i == 0 && which != 2) || (i == 1 && which == 1);
                    dec.elements(keep)
                }
                _ => dec.ids(),
            }
        })
    }

    fn elements(&mut self, keep: bool) -> Result<(), Fail> {
        self.begin(OPEN_ARR)?;
        let start = if keep {
            Some(self.open_tape(false)?)
        } else {
            None
        };
        let mode = if keep { Mode::Keep } else { Mode::Skip };
        let mut first = true;
        while self.list_index(&mut first)? {
            self.tree(3, mode)?;
        }
        self.end(CLOSE_ARR)?;
        match start {
            Some(start) => self.close_tape(start),
            None => {
                self.store.push(MISMATCH)?;
                Ok(())
            }
        }
    }

    fn ids(&mut self) -> Result<(), Fail> {
        self.begin(OPEN_ARR)?;
        let start = self.open_tape(true)?;
        let mut index = KeyIndex::new();
        let result = (|| {
            let mut first = true;
            while self.list_index(&mut first)? {
                if let Some(entry) = self.tree(3, Mode::Row)?
                    && index.find_or_insert(self.store, entry)?.is_some()
                {
                    self.store.truncate(entry);
                }
            }
            self.end(CLOSE_ARR)
        })();
        self.store.free_index(index);
        result?;
        self.close_tape(start)
    }

    fn push_frame(&mut self, frame: Frame) -> Result<(), Fail> {
        if self.frames.len() == self.frames.capacity() {
            let more = self.frames.capacity().max(8);
            self.budget.reserve_exact(&mut self.frames, more)?;
        }
        self.frames.push(frame);
        Ok(())
    }

    fn fast_entry(&mut self, top: usize, mode: Mode, key: &[u8]) -> Result<(), Fail> {
        if mode != Mode::Keep {
            return Ok(());
        }
        let entry = self.store.len();
        position(entry)?;
        self.store.push_u32(LIVE)?;
        self.store.push_bytes(key)?;
        self.store.push(END)?;
        let index = self
            .frames
            .get_mut(top)
            .and_then(|f| f.index.as_mut())
            .ok_or(Fail::Internal)?;
        if let Some(head) = index.find_or_insert(self.store, entry)? {
            self.redirect(entry, head)?;
        }
        Ok(())
    }

    fn open_frame(&mut self, obj: bool, mode: Mode) -> Result<(), Fail> {
        let (start, index) = if mode == Mode::Keep {
            let template = self
                .frames
                .last()
                .filter(|parent| !parent.obj && parent.kept && self.store.templates)
                .and_then(|parent| parent.template);
            let start = self.open_tape(obj)?;
            let index = obj.then(|| KeyIndex::following(&self.store.tape, template, start));
            (start, index)
        } else {
            (0, None)
        };
        self.push_frame(Frame {
            obj,
            begun: true,
            kept: mode == Mode::Keep,
            start,
            index,
            template: None,
        })
    }

    fn tree(&mut self, depth: usize, mode: Mode) -> Result<Option<usize>, Fail> {
        let row = self.store.len();
        let mut captured = false;
        let mut capture_next = false;
        let base = self.frames.len();
        let mut state = State::Value;
        loop {
            match state {
                State::Value => {
                    if mode != Mode::Row {
                        let ahead = self.lx.fast_ahead();
                        if let (Some(&open), Some(&after)) = (ahead.first(), ahead.get(1))
                            && (open == b'{' || open == b'[')
                            && after < 0x80
                            && !matches!(after, b',' | b' ' | b'\t' | b'\n' | b'\r')
                        {
                            let open_count = self.frames.len() - base + 1;
                            if depth + open_count >= MAX_NESTING {
                                return Err(Fail::Nesting);
                            }
                            self.lx.advance(1);
                            self.open_frame(open == b'{', mode)?;
                            state = State::Loop;
                            continue;
                        }
                    }
                    let token = self.lx.peek_token()?;
                    match token {
                        Tok::Str | Tok::Other => {
                            let string = token == Tok::Str;
                            let keep = mode == Mode::Keep || capture_next;
                            if capture_next {
                                self.store.truncate(row);
                                self.store.push_u32(LIVE)?;
                            } else if keep {
                                self.store.push(if string { STR } else { LIT })?;
                            }
                            let at = self.store.len();
                            {
                                let mut collect = Collect {
                                    store: if keep { Some(&mut *self.store) } else { None },
                                    wtf: Wtf8 { high: None },
                                    matcher: None,
                                };
                                if string {
                                    self.lx.string(&mut collect)?;
                                } else {
                                    self.lx.string_lenient(&mut collect)?;
                                }
                                collect.finish()?;
                            }
                            if capture_next {
                                let is_null = !string && self.store.tape.get(at..) == Some(b"null");
                                captured = !is_null;
                                if is_null {
                                    self.store.truncate(row);
                                }
                                capture_next = false;
                            } else if keep {
                                self.store.push(END)?;
                            }
                            state = State::After;
                        }
                        Tok::BeginObj | Tok::BeginArr => {
                            let open = self.frames.len() - base + 1;
                            if depth + open >= MAX_NESTING {
                                return Err(Fail::Nesting);
                            }
                            if capture_next {
                                self.store.truncate(row);
                                captured = false;
                                capture_next = false;
                            }
                            self.lx.consume_token()?;
                            if self.lx.peek_token()? == Tok::Comma {
                                return Err(Fail::Malformed);
                            }
                            self.open_frame(token == Tok::BeginObj, mode)?;
                            state = State::Loop;
                        }
                        _ => return Err(Fail::Malformed),
                    }
                }
                State::After => {
                    let Some(top) = self.frames.len().checked_sub(1).filter(|&t| t >= base) else {
                        break;
                    };
                    let obj = self.frames.get(top).is_some_and(|f| f.obj);
                    let close = if obj { Tok::EndObj } else { Tok::EndArr };
                    let token = match self.lx.fast_ahead().first() {
                        Some(b',') => Some(Tok::Comma),
                        Some(b'}') if obj => Some(close),
                        Some(b']') if !obj => Some(close),
                        _ => None,
                    };
                    let token = match token {
                        Some(token) => {
                            self.lx.advance(1);
                            token
                        }
                        None => self.lx.consume_token()?,
                    };
                    if token == Tok::Comma {
                        if let Some(frame) = self.frames.get_mut(top) {
                            frame.begun = false;
                        }
                        state = State::Loop;
                    } else if token == close {
                        self.close_frame()?;
                        state = State::After;
                    } else {
                        return Err(Fail::Malformed);
                    }
                }
                State::Loop => {
                    let top = self.frames.len().checked_sub(1).ok_or(Fail::Internal)?;
                    let (obj, begun) = self
                        .frames
                        .get(top)
                        .map(|f| (f.obj, f.begun))
                        .ok_or(Fail::Internal)?;
                    if mode != Mode::Row {
                        let ahead = self.lx.fast_ahead();
                        if let Some(scalar) = scan_scalar(ahead, obj) {
                            let (len, comma) = (scalar.len, scalar.comma);
                            if mode == Mode::Keep {
                                if let Some(key) = scalar.key {
                                    let entry = self.store.len();
                                    position(entry)?;
                                    self.store.push_u32(LIVE)?;
                                    self.store.push_bytes(key)?;
                                    self.store.push(END)?;
                                    let index = self
                                        .frames
                                        .get_mut(top)
                                        .and_then(|f| f.index.as_mut())
                                        .ok_or(Fail::Internal)?;
                                    if let Some(head) = index.find_or_insert(self.store, entry)? {
                                        self.store.truncate(entry);
                                        self.store.push_u32(DEAD)?;
                                        self.store.push(END)?;
                                        let value = position(self.store.len())?;
                                        self.store.set_u32(head, value);
                                    }
                                }
                                self.store.push(if scalar.string { STR } else { LIT })?;
                                self.store.push_bytes(scalar.value)?;
                                self.store.push(END)?;
                            }
                            self.lx.advance(len);
                            if comma {
                                if let Some(frame) = self.frames.get_mut(top) {
                                    frame.begun = false;
                                }
                                state = State::Loop;
                            } else {
                                state = State::After;
                            }
                            continue;
                        }
                        if !obj && matches!(ahead.first(), Some(b'{' | b'[')) {
                            state = State::Value;
                            continue;
                        }
                        if obj
                            && let Some((key, len)) = scan_key(ahead)
                            && matches!(ahead.get(len), Some(b'{' | b'['))
                        {
                            let key_len = key.len();
                            let mut owned = [0u8; 64];
                            if let Some(slot) = owned.get_mut(..key_len) {
                                slot.copy_from_slice(key);
                                self.fast_entry(
                                    top,
                                    mode,
                                    owned.get(..key_len).unwrap_or_default(),
                                )?;
                                self.lx.advance(len);
                                state = State::Value;
                                continue;
                            }
                        }
                    }
                    if self.lx.can_consume_value()? {
                        if obj {
                            self.entry(top, base, mode, &mut capture_next)?;
                        }
                        state = State::Value;
                    } else {
                        if !begun {
                            return Err(Fail::Malformed);
                        }
                        self.lx
                            .expect_token(if obj { Tok::EndObj } else { Tok::EndArr })?;
                        self.close_frame()?;
                        state = State::After;
                    }
                }
            }
        }
        if mode != Mode::Row || !captured {
            return Ok(None);
        }
        let content = self.store.tape.get(row + 4..).unwrap_or_default();
        if is_blank(content) {
            self.store.truncate(row);
            return Ok(None);
        }
        self.store.push(END)?;
        self.store.push(ABSENT)?;
        Ok(Some(row))
    }

    fn entry(
        &mut self,
        top: usize,
        base: usize,
        mode: Mode,
        capture: &mut bool,
    ) -> Result<(), Fail> {
        if mode == Mode::Keep {
            let entry = self.store.len();
            position(entry)?;
            self.store.push_u32(LIVE)?;
            {
                let mut collect = Collect {
                    store: Some(&mut *self.store),
                    wtf: Wtf8 { high: None },
                    matcher: None,
                };
                self.lx.string(&mut collect)?;
                collect.finish()?;
            }
            self.store.push(END)?;
            self.lx.expect_token(Tok::Colon)?;
            let index = self
                .frames
                .get_mut(top)
                .and_then(|f| f.index.as_mut())
                .ok_or(Fail::Internal)?;
            if let Some(head) = index.find_or_insert(self.store, entry)? {
                self.redirect(entry, head)?;
            }
            return Ok(());
        }
        if mode == Mode::Row && top == base {
            let mut collect = Collect {
                store: None,
                wtf: Wtf8 { high: None },
                matcher: Some(Match::new(&USER_ID)),
            };
            self.lx.string(&mut collect)?;
            *capture = collect.finish()?.is_some();
        } else {
            self.lx.string(&mut Ignore)?;
        }
        self.lx.expect_token(Tok::Colon)
    }

    fn close_frame(&mut self) -> Result<(), Fail> {
        let frame = self.frames.pop().ok_or(Fail::Internal)?;
        let mut distinct = false;
        if let Some(index) = frame.index {
            distinct = !index.repeated();
            self.store.free_index(index);
        }
        if frame.kept {
            self.close_tape(frame.start)?;
            if distinct
                && let Some(parent) = self.frames.last_mut()
                && !parent.obj
                && parent.kept
            {
                parent.template = Some(frame.start);
            }
        }
        Ok(())
    }
}

fn is_blank(content: &[u8]) -> bool {
    match std::str::from_utf8(content) {
        Ok(s) => s.chars().all(crate::plan::is_kotlin_whitespace),
        Err(_) => false,
    }
}

fn content_of(tape: &[u8], at: usize) -> Result<Option<&[u8]>, Fail> {
    match tag(tape, at) {
        STR => Ok(Some(scalar_bytes(tape, at))),
        LIT => {
            let bytes = scalar_bytes(tape, at);
            Ok(if bytes == b"null" { None } else { Some(bytes) })
        }
        OBJ | ARR => Err(Fail::Malformed),
        _ => Ok(None),
    }
}

fn scalar_bytes(tape: &[u8], at: usize) -> &[u8] {
    let stop = crate::store::key_end(tape, at + 1);
    tape.get(at + 1..stop).unwrap_or_default()
}

pub(crate) fn login_success(tape: &[u8], response: Option<usize>) -> Result<bool, Fail> {
    let Some(response) = response else {
        return Ok(false);
    };
    for row in items(tape, response) {
        if tag(tape, row) != OBJ {
            continue;
        }
        let nid = match lookup(tape, row, b"nid") {
            Some(at) => content_of(tape, at)?,
            None => None,
        };
        if nid != Some(b"login".as_slice()) {
            continue;
        }
        let code = match lookup(tape, row, b"resCode") {
            Some(at) => content_of(tape, at)?,
            None => None,
        };
        if code == Some(b"00".as_slice()) {
            return Ok(true);
        }
    }
    Ok(false)
}

pub(crate) fn of(tape: &[u8], at: Option<usize>, want: u8) -> Option<usize> {
    at.filter(|&a| tag(tape, a) == want)
}

fn head<S: Sink>(sink: &mut S) {
    sink.put(b"{\"schema\":");
    sink.put(SCHEMA.to_string().as_bytes());
    sink.put(b",\"view\":");
}

pub fn login_output(store: &Store<'_>) -> Result<Vec<u8>, Refusal> {
    let tape = store.tape.as_slice();
    let cache = of(tape, lookup(tape, 0, b"cache"), OBJ);
    let replaced = cache.and_then(|c| of(tape, lookup(tape, c, b"replaced"), OBJ));
    let user_game = replaced.and_then(|r| of(tape, lookup(tape, r, b"userGame"), ARR));
    let response = of(tape, lookup(tape, 0, b"response"), ARR);
    let replaces = match cache {
        None => false,
        Some(_) => {
            login_success(tape, response).map_err(|e| e.refusal())?
                && user_game.is_some_and(|ug| items(tape, ug).any(|i| tag(tape, i) == OBJ))
        }
    };
    emit(
        store.budget(),
        &LoginOut {
            tape,
            cache,
            user_game,
            response,
            replaces,
        },
    )
}

struct LoginOut<'t> {
    tape: &'t [u8],
    cache: Option<usize>,
    user_game: Option<usize>,
    response: Option<usize>,
    replaces: bool,
}

impl Writer for LoginOut<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        let tape = self.tape;
        head(sink);
        match self.cache {
            None => sink.put(b"{}"),
            Some(_) => {
                sink.put(b"{\"cache\":{");
                if let Some(ug) = self.user_game {
                    sink.put(b"\"replaced\":{\"userGame\":");
                    value(tape, ug, sink);
                    sink.put(b"}");
                }
                sink.put(b"}}");
            }
        }
        sink.put(b",\"responseText\":");
        match self.response {
            Some(at) => {
                sink.put(b"\"");
                value_quoted(tape, at, sink);
                sink.put(b"\"");
            }
            None => sink.put(b"null"),
        }
        sink.put(b",\"sections\":");
        write::sections(tape, sink);
        sink.put(b",\"replacesAccount\":");
        sink.put(if self.replaces { b"true" } else { b"false" });
        sink.put(b"}");
    }
}

#[derive(Clone, Copy)]
pub(crate) enum Field {
    Rows(usize),
    Ids(usize),
}

pub(crate) type Fields = [Option<(&'static [u8], Field)>; 10];

pub(crate) fn section_fields(tape: &[u8], section: usize, which: usize, view: bool) -> Fields {
    let mut out: Fields = [None; 10];
    let mut n = 0;
    let mut add = |entry: (&'static [u8], Field)| {
        if let Some(slot) = out.get_mut(n) {
            *slot = Some(entry);
        }
        n += 1;
    };
    if which != 2
        && let Some(at) = of(tape, lookup(tape, section, b"tblFriend"), ARR)
    {
        add((b"tblFriend".as_slice(), Field::Rows(at)));
    }
    if view
        && which == 1
        && let Some(at) = of(tape, lookup(tape, section, b"otherUserGame"), ARR)
    {
        add((b"otherUserGame".as_slice(), Field::Rows(at)));
    }
    for table in OWN_TABLES {
        if let Some(at) = of(tape, lookup(tape, section, table), OBJ) {
            add((table, Field::Ids(at)));
        }
    }
    out
}

pub(crate) fn field<S: Sink, const Q: bool>(tape: &[u8], field: Field, sink: &mut S) {
    match field {
        Field::Rows(at) if Q => value_quoted(tape, at, sink),
        Field::Rows(at) => value(tape, at, sink),
        Field::Ids(at) => {
            sink.put(b"[");
            for (i, entry) in entries(tape, at).enumerate() {
                if i > 0 {
                    sink.put(b",");
                }
                if Q {
                    sink.put(b"{\\\"userId\\\":\\\"");
                    text(entry.key, &mut write::Quoted(&mut *sink));
                    sink.put(b"\\\"}");
                } else {
                    sink.put(b"{\"userId\":\"");
                    text(entry.key, sink);
                    sink.put(b"\"}");
                }
            }
            sink.put(b"]");
        }
    }
}

pub(crate) const NAMES: [&[u8]; 3] = [b"replaced", b"updated", b"deleted"];

pub fn friend_output(store: &Store<'_>) -> Result<Vec<u8>, Refusal> {
    let tape = store.tape.as_slice();
    let cache = of(tape, lookup(tape, 0, b"cache"), OBJ);
    let server_time = cache
        .and_then(|c| lookup(tape, c, b"serverTime"))
        .filter(|&a| matches!(tag(tape, a), STR | LIT));
    let sections: [Option<usize>; 3] =
        NAMES.map(|name| cache.and_then(|c| of(tape, lookup(tape, c, name), OBJ)));
    emit(
        store.budget(),
        &FriendOut {
            tape,
            cache,
            server_time,
            sections,
        },
    )
}

struct FriendOut<'t> {
    tape: &'t [u8],
    cache: Option<usize>,
    server_time: Option<usize>,
    sections: [Option<usize>; 3],
}

impl Writer for FriendOut<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        let tape = self.tape;
        let sections = &self.sections;
        head(sink);
        if self.cache.is_none() {
            sink.put(b"{},\"responseText\":null,\"sections\":null,\"replacesAccount\":false}");
            return;
        }
        sink.put(b"{\"cache\":{");
        let mut first = true;
        for (which, name) in NAMES.iter().enumerate() {
            let Some(section) = sections.get(which).copied().flatten() else {
                continue;
            };
            if !first {
                sink.put(b",");
            }
            first = false;
            key(name, sink);
            sink.put(b"{");
            for (i, (table, f)) in section_fields(tape, section, which, true)
                .into_iter()
                .flatten()
                .enumerate()
            {
                if i > 0 {
                    sink.put(b",");
                }
                key(table, sink);
                field::<S, false>(tape, f, sink);
            }
            sink.put(b"}");
        }
        if let Some(at) = self.server_time {
            if !first {
                sink.put(b",");
            }
            key(b"serverTime", sink);
            value(tape, at, sink);
        }
        sink.put(b"}},\"responseText\":null,\"sections\":");
        for (which, name) in NAMES.iter().enumerate() {
            sink.put(if which == 0 { b"{" } else { b"," });
            key(name, sink);
            sink.put(b"{");
            if let Some(section) = sections.get(which).copied().flatten() {
                for (i, (table, f)) in section_fields(tape, section, which, false)
                    .into_iter()
                    .flatten()
                    .enumerate()
                {
                    if i > 0 {
                        sink.put(b",");
                    }
                    key(table, sink);
                    if which == 0 {
                        sink.put(b"\"");
                        field::<S, true>(tape, f, sink);
                        sink.put(b"\"");
                    } else {
                        field::<S, false>(tape, f, sink);
                    }
                }
            }
            sink.put(b"}");
        }
        sink.put(b",\"serverTime\":");
        match self.server_time {
            Some(at) => value(tape, at, sink),
            None => sink.put(b"null"),
        }
        sink.put(b"},\"replacesAccount\":false}");
    }
}
