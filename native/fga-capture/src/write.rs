use crate::budget::Budget;
use crate::store::{
    ABSENT, ARR, DEAD, LIT, LIVE, MISMATCH, OBJ, REPL_BYTE, STR, Store, key_end, read_u32,
};
use crate::view::{OTHER_PLAYER_TABLES, Selection, ViewNode};
use crate::{MAX_NESTING, MAX_OUTPUT, Refusal, SCHEMA};

pub trait Sink {
    fn put(&mut self, bytes: &[u8]);

    #[inline]
    fn units(&self) -> bool {
        false
    }
}

pub struct Units<S: Sink>(pub S);

impl<S: Sink> Sink for Units<S> {
    #[inline]
    fn put(&mut self, bytes: &[u8]) {
        self.0.put(bytes);
    }

    #[inline]
    fn units(&self) -> bool {
        true
    }
}

pub struct Count(pub u64);

impl Sink for Count {
    #[inline]
    fn put(&mut self, bytes: &[u8]) {
        self.0 = self.0.saturating_add(bytes.len() as u64);
    }
}

impl Sink for Vec<u8> {
    #[inline]
    fn put(&mut self, bytes: &[u8]) {
        self.extend_from_slice(bytes);
    }
}

pub struct Quoted<'s, S: Sink>(pub &'s mut S);

impl<S: Sink> Sink for Quoted<'_, S> {
    #[inline]
    fn put(&mut self, bytes: &[u8]) {
        let mut from = 0;
        while let Some(offset) = bytes
            .get(from..)
            .and_then(|rest| rest.iter().position(|&b| b == b'"' || b == b'\\'))
        {
            let at = from + offset;
            self.0.put(bytes.get(from..at).unwrap_or_default());
            self.0.put(if bytes.get(at) == Some(&b'"') {
                b"\\\""
            } else {
                b"\\\\"
            });
            from = at + 1;
        }
        self.0.put(bytes.get(from..).unwrap_or_default());
    }
}

pub trait Writer {
    fn write<S: Sink>(&self, sink: &mut S);
}

pub fn output(store: &Store<'_>, selection: &Selection) -> Result<Vec<u8>, Refusal> {
    let tape = store.tape.as_slice();
    if tape.first() != Some(&OBJ) {
        return Err(Refusal::NotAnObject);
    }
    emit(store.budget(), &Golden { tape, selection })
}

pub(crate) fn view_output(store: &Store<'_>, selection: &Selection) -> Result<Vec<u8>, Refusal> {
    let tape = store.tape.as_slice();
    if tape.first() != Some(&OBJ) {
        return Err(Refusal::NotAnObject);
    }
    emit(store.budget(), &ViewOnly { tape, selection })
}

struct ViewOnly<'t, 's> {
    tape: &'t [u8],
    selection: &'s Selection,
}

impl Writer for ViewOnly<'_, '_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        if self.selection.view_whole {
            value(self.tape, 0, sink);
        } else {
            cut(self.tape, 0, &self.selection.view, 0, sink);
        }
    }
}

pub fn emit<W: Writer>(budget: &Budget, writer: &W) -> Result<Vec<u8>, Refusal> {
    let mut count = Count(0);
    writer.write(&mut count);
    if count.0 > MAX_OUTPUT as u64 {
        return Err(Refusal::OutputTooLarge);
    }
    let size = usize::try_from(count.0).map_err(|_| Refusal::Internal)?;
    let mut out: Vec<u8> = Vec::new();
    budget
        .reserve_exact(&mut out, size)
        .map_err(|_| Refusal::OutOfMemory)?;
    writer.write(&mut out);
    if out.len() != size {
        return Err(Refusal::Internal);
    }
    Ok(out)
}

pub fn items(tape: &[u8], array: usize) -> impl Iterator<Item = usize> + '_ {
    let end = (read_u32(tape, array + 1) as usize).min(tape.len());
    let mut next = array + 5;
    std::iter::from_fn(move || {
        if tag(tape, array) != ARR || next >= end {
            return None;
        }
        let at = next;
        next = skip(tape, at);
        Some(at)
    })
}

struct Golden<'t, 's> {
    tape: &'t [u8],
    selection: &'s Selection,
}

impl Writer for Golden<'_, '_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        let tape = self.tape;
        sink.put(b"{\"schema\":");
        sink.put(SCHEMA.to_string().as_bytes());
        sink.put(b",\"view\":");
        if self.selection.view_whole {
            value(tape, 0, sink);
        } else {
            cut(tape, 0, &self.selection.view, 0, sink);
        }
        sink.put(b",\"responseText\":null,\"sections\":");
        sections(tape, sink);
        sink.put(b",\"replacesAccount\":false}");
    }
}

pub fn tag(tape: &[u8], at: usize) -> u8 {
    tape.get(at).copied().unwrap_or(MISMATCH)
}

pub fn skip(tape: &[u8], at: usize) -> usize {
    extent(tape, at).0
}

#[inline]
fn extent(tape: &[u8], at: usize) -> (usize, usize) {
    match tag(tape, at) {
        OBJ | ARR => ((read_u32(tape, at + 1) as usize).max(at + 1), 0),
        STR | LIT => {
            let stop = key_end(tape, at + 1);
            ((stop + 1).max(at + 1), stop)
        }
        _ => (at + 1, 0),
    }
}

pub struct Entry<'t> {
    pub key: &'t [u8],
    pub value: usize,
}

pub struct Entries<'t> {
    tape: &'t [u8],
    next: usize,
    end: usize,
}

pub fn entries(tape: &[u8], object: usize) -> Entries<'_> {
    Entries {
        tape,
        next: object + 5,
        end: (read_u32(tape, object + 1) as usize).min(tape.len()),
    }
}

impl<'t> Iterator for Entries<'t> {
    type Item = Entry<'t>;

    fn next(&mut self) -> Option<Entry<'t>> {
        while self.next < self.end {
            let at = self.next;
            let redirect = read_u32(self.tape, at);
            let key_start = at + 4;
            let key_stop = key_end(self.tape, key_start);
            let inline = key_stop + 1;
            self.next = skip(self.tape, inline);
            if redirect == DEAD {
                continue;
            }
            let value = if redirect == LIVE {
                inline
            } else {
                redirect as usize
            };
            let key = self.tape.get(key_start..key_stop).unwrap_or_default();
            return Some(Entry { key, value });
        }
        None
    }
}

pub struct Occurrences<'t> {
    tape: &'t [u8],
    next: usize,
    end: usize,
}

pub fn occurrences(tape: &[u8], object: usize) -> Occurrences<'_> {
    Occurrences {
        tape,
        next: object + 5,
        end: (read_u32(tape, object + 1) as usize).min(tape.len()),
    }
}

impl<'t> Iterator for Occurrences<'t> {
    type Item = Entry<'t>;

    fn next(&mut self) -> Option<Entry<'t>> {
        if self.next >= self.end {
            return None;
        }
        let key_start = self.next + 4;
        let key_stop = key_end(self.tape, key_start);
        let value = key_stop + 1;
        self.next = skip(self.tape, value);
        let key = self.tape.get(key_start..key_stop).unwrap_or_default();
        Some(Entry { key, value })
    }
}

pub fn lookup(tape: &[u8], object: usize, key: &[u8]) -> Option<usize> {
    if tag(tape, object) != OBJ {
        return None;
    }
    entries(tape, object)
        .find(|entry| entry.key == key)
        .map(|entry| entry.value)
}

#[inline]
fn plain(b: u8) -> bool {
    !matches!(b, 0x00..=0x1F | b'"' | b'\\' | 0xED | REPL_BYTE)
}

#[inline]
pub fn text<S: Sink>(bytes: &[u8], sink: &mut S) {
    text_in::<S, false>(bytes, sink);
}

#[inline]
fn mark<const Q: bool>(plain: &'static [u8], quoted: &'static [u8]) -> &'static [u8] {
    if Q { quoted } else { plain }
}

#[inline]
fn text_in<S: Sink, const Q: bool>(bytes: &[u8], sink: &mut S) {
    match bytes.iter().position(|&b| !plain(b)) {
        None => sink.put(bytes),
        Some(first) if Q => escaped(bytes, first, &mut Quoted(sink)),
        Some(first) => escaped(bytes, first, sink),
    }
}

#[inline]
fn unpaired(bytes: &[u8], i: usize) -> Option<&'static [u8]> {
    match bytes.get(i) {
        Some(&REPL_BYTE) => Some("\u{FFFD}".as_bytes()),
        Some(0xED) if bytes.get(i + 1).is_some_and(|&n| n >= 0xA0) => Some(b"?"),
        _ => None,
    }
}

pub(crate) fn chars<S: Sink>(bytes: &[u8], sink: &mut S) {
    let mut from = 0;
    let mut i = 0;
    while i < bytes.len() {
        match unpaired(bytes, i) {
            Some(replacement) => {
                sink.put(bytes.get(from..i).unwrap_or_default());
                sink.put(replacement);
                i += if bytes.get(i) == Some(&0xED) { 3 } else { 1 };
                from = i.min(bytes.len());
            }
            None => i += 1,
        }
    }
    sink.put(bytes.get(from..).unwrap_or_default());
}

const HEX: &[u8; 16] = b"0123456789abcdef";

fn hex_unit(unit: u16) -> [u8; 6] {
    let digit = |shift: u16| {
        HEX.get(usize::from((unit >> shift) & 0xF))
            .copied()
            .unwrap_or(b'0')
    };
    [b'\\', b'u', digit(12), digit(8), digit(4), digit(0)]
}

pub(crate) fn units_text<S: Sink>(bytes: &[u8], sink: &mut S) {
    let mut from = 0;
    let mut i = 0;
    while i < bytes.len() {
        let b = bytes.get(i).copied().unwrap_or(0);
        if plain(b) {
            i += 1;
            continue;
        }
        let mut step = 1;
        let escape: Option<[u8; 6]> = match b {
            0xED if bytes.get(i + 1).is_some_and(|&n| n >= 0xA0) => {
                let high = u16::from(bytes.get(i + 1).copied().unwrap_or(0) & 0x3F);
                let low = u16::from(bytes.get(i + 2).copied().unwrap_or(0) & 0x3F);
                step = 3;
                Some(hex_unit(0xD000 | (high << 6) | low))
            }
            0xED => {
                i += 1;
                continue;
            }
            REPL_BYTE | b'"' | b'\\' | 0x08 | 0x09 | 0x0A | 0x0C | 0x0D => None,
            _ => Some(hex_unit(u16::from(b))),
        };
        sink.put(bytes.get(from..i).unwrap_or_default());
        match (escape, b) {
            (Some(unit), _) => sink.put(&unit),
            (None, REPL_BYTE) => sink.put("\u{FFFD}".as_bytes()),
            (None, b'"') => sink.put(b"\\\""),
            (None, b'\\') => sink.put(b"\\\\"),
            (None, 0x08) => sink.put(b"\\b"),
            (None, 0x09) => sink.put(b"\\t"),
            (None, 0x0A) => sink.put(b"\\n"),
            (None, 0x0C) => sink.put(b"\\f"),
            (None, _) => sink.put(b"\\r"),
        }
        i += step;
        from = i.min(bytes.len());
    }
    sink.put(bytes.get(from..).unwrap_or_default());
}

fn escaped<S: Sink>(bytes: &[u8], first: usize, sink: &mut S) {
    let mut from = 0;
    let mut i = first;
    while i < bytes.len() {
        let b = bytes.get(i).copied().unwrap_or(0);
        if plain(b) {
            i += 1;
            continue;
        }
        let replacement: Option<&[u8]> = match b {
            REPL_BYTE => Some("\u{FFFD}".as_bytes()),
            0xED if bytes.get(i + 1).is_some_and(|&n| n >= 0xA0) => Some(b"?"),
            0xED => {
                i += 1;
                continue;
            }
            b'"' => Some(b"\\\""),
            b'\\' => Some(b"\\\\"),
            0x08 => Some(b"\\b"),
            0x09 => Some(b"\\t"),
            0x0A => Some(b"\\n"),
            0x0C => Some(b"\\f"),
            0x0D => Some(b"\\r"),
            _ => None,
        };
        sink.put(bytes.get(from..i).unwrap_or_default());
        match replacement {
            Some(r) => sink.put(r),
            None => {
                const HEX: &[u8; 16] = b"0123456789abcdef";
                let hi = HEX.get(usize::from(b >> 4)).copied().unwrap_or(b'0');
                let lo = HEX.get(usize::from(b & 0xF)).copied().unwrap_or(b'0');
                sink.put(&[b'\\', b'u', b'0', b'0', hi, lo]);
            }
        }
        i += if b == 0xED { 3 } else { 1 };
        from = i.min(bytes.len());
    }
    sink.put(bytes.get(from..).unwrap_or_default());
}

#[inline]
fn scalar<S: Sink, const Q: bool>(tape: &[u8], at: usize, stop: usize, sink: &mut S) {
    let bytes = tape.get(at + 1..stop).unwrap_or_default();
    if tag(tape, at) == STR {
        let quote = mark::<Q>(b"\"", b"\\\"");
        sink.put(quote);
        text_in::<S, Q>(bytes, sink);
        sink.put(quote);
    } else {
        text_in::<S, Q>(bytes, sink);
    }
}

pub fn key<S: Sink>(bytes: &[u8], sink: &mut S) {
    sink.put(b"\"");
    text(bytes, sink);
    sink.put(b"\":");
}

#[derive(Clone, Copy)]
struct Open {
    obj: bool,
    next: usize,
    end: usize,
    first: bool,
}

const CLOSED: Open = Open {
    obj: false,
    next: 0,
    end: 0,
    first: false,
};

struct Stack {
    items: [Open; MAX_NESTING + 1],
    len: usize,
}

impl Stack {
    fn push(&mut self, open: Open) {
        if let Some(slot) = self.items.get_mut(self.len) {
            *slot = open;
            self.len += 1;
        }
    }

    fn last_mut(&mut self) -> Option<&mut Open> {
        let top = self.len.checked_sub(1)?;
        self.items.get_mut(top)
    }

    fn pop(&mut self) {
        self.len = self.len.saturating_sub(1);
    }
}

#[inline]
fn open<S: Sink, const Q: bool>(
    tape: &[u8],
    at: usize,
    stop: usize,
    sink: &mut S,
    stack: &mut Stack,
) {
    match tag(tape, at) {
        OBJ | ARR => {
            let obj = tag(tape, at) == OBJ;
            sink.put(if obj { b"{" } else { b"[" });
            stack.push(Open {
                obj,
                next: at + 5,
                end: (read_u32(tape, at + 1) as usize).min(tape.len()),
                first: true,
            });
        }
        STR | LIT => scalar::<S, Q>(tape, at, stop, sink),
        _ => sink.put(b"null"),
    }
}

pub fn value<S: Sink>(tape: &[u8], at: usize, sink: &mut S) {
    value_in::<S, false>(tape, at, sink);
}

pub fn value_quoted<S: Sink>(tape: &[u8], at: usize, sink: &mut S) {
    value_in::<S, true>(tape, at, sink);
}

fn value_in<S: Sink, const Q: bool>(tape: &[u8], at: usize, sink: &mut S) {
    let mut stack = Stack {
        items: [CLOSED; MAX_NESTING + 1],
        len: 0,
    };
    let (_, stop) = extent(tape, at);
    open::<S, Q>(tape, at, stop, sink, &mut stack);
    while let Some(top) = stack.last_mut() {
        if top.next >= top.end {
            sink.put(if top.obj { b"}" } else { b"]" });
            stack.pop();
            continue;
        }
        let item = top.next;
        let first = top.first;
        let (target, stop) = if top.obj {
            let redirect = read_u32(tape, item);
            let key_start = item + 4;
            let key_stop = key_end(tape, key_start);
            let inline = key_stop + 1;
            let (next, inline_stop) = extent(tape, inline);
            top.next = next;
            if redirect == DEAD {
                continue;
            }
            top.first = false;
            sink.put(if first {
                mark::<Q>(b"\"", b"\\\"")
            } else {
                mark::<Q>(b",\"", b",\\\"")
            });
            text_in::<S, Q>(tape.get(key_start..key_stop).unwrap_or_default(), sink);
            sink.put(mark::<Q>(b"\":", b"\\\":"));
            if redirect == LIVE {
                (inline, inline_stop)
            } else {
                let target = redirect as usize;
                (target, extent(tape, target).1)
            }
        } else {
            let (next, stop) = extent(tape, item);
            top.next = next;
            top.first = false;
            if !first {
                sink.put(b",");
            }
            (item, stop)
        };
        open::<S, Q>(tape, target, stop, sink, &mut stack);
    }
}

fn cut<S: Sink>(tape: &[u8], at: usize, view: &[ViewNode], node: usize, sink: &mut S) {
    let Some(n) = view.get(node) else {
        sink.put(b"null");
        return;
    };
    if n.whole {
        value(tape, at, sink);
        return;
    }
    match (n.first, tag(tape, at)) {
        (Some(first), ARR) => {
            sink.put(b"[");
            let end = read_u32(tape, at + 1) as usize;
            if at + 5 < end {
                cut(tape, at + 5, view, first, sink);
            }
            sink.put(b"]");
        }
        (None, OBJ) => {
            sink.put(b"{");
            let mut first = true;
            for entry in entries(tape, at) {
                if let Some((_, child)) = n.children.iter().find(|(k, _)| *k == entry.key) {
                    if !first {
                        sink.put(b",");
                    }
                    first = false;
                    key(entry.key, sink);
                    cut(tape, entry.value, view, *child, sink);
                }
            }
            sink.put(b"}");
        }
        (_, STR | LIT) => scalar::<S, false>(tape, at, extent(tape, at).1, sink),
        _ => sink.put(b"null"),
    }
}

pub fn sections<S: Sink>(tape: &[u8], sink: &mut S) {
    let cache = match lookup(tape, 0, b"cache") {
        Some(at) if tag(tape, at) == OBJ => at,
        _ => {
            sink.put(b"null");
            return;
        }
    };
    for (i, name) in [b"replaced".as_slice(), b"updated", b"deleted"]
        .iter()
        .enumerate()
    {
        sink.put(if i == 0 { b"{" } else { b"," });
        key(name, sink);
        sink.put(b"{");
        if let Some(section) = lookup(tape, cache, name).filter(|&at| tag(tape, at) == OBJ) {
            let mut first = true;
            for entry in entries(tape, section) {
                if tag(tape, entry.value) != ARR || OTHER_PLAYER_TABLES.contains(&entry.key) {
                    continue;
                }
                if !first {
                    sink.put(b",");
                }
                first = false;
                key(entry.key, sink);
                if i == 0 {
                    sink.put(b"\"");
                    value_quoted(tape, entry.value, sink);
                    sink.put(b"\"");
                } else {
                    value(tape, entry.value, sink);
                }
            }
        }
        sink.put(b"}");
    }
    sink.put(b",\"serverTime\":");
    match lookup(tape, cache, b"serverTime") {
        Some(at) if tag(tape, at) != ABSENT => value(tape, at, sink),
        _ => sink.put(b"null"),
    }
    sink.put(b"}");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unit_text_escapes_quotes_backslashes_controls_and_lone_surrogates() {
        let mut bytes: Vec<u8> = br#"a"b\c"#.to_vec();
        bytes.extend_from_slice(&[0x01, 0x08, 0x09, 0x0A, 0x0C, 0x0D, 0x1F, REPL_BYTE]);
        bytes.extend_from_slice(&[0xED, 0xA0, 0x80, b'x', 0xED, 0xB0, 0x80]);
        bytes.extend_from_slice("\u{1F600}".as_bytes());
        let mut out = Vec::new();
        units_text(&bytes, &mut out);
        assert_eq!(
            String::from_utf8(out).unwrap(),
            concat!(
                r#"a\"b\\c\u0001\b\t\n\f\r\u001f"#,
                "\u{FFFD}",
                r#"\ud800x\udc00"#,
                "\u{1F600}"
            )
        );
    }

    #[test]
    fn the_file_writer_and_the_value_writer_replace_the_same_bytes() {
        let cases: [(&[u8], &str); 9] = [
            (&[b'a', REPL_BYTE, b'b'], "a\u{FFFD}b"),
            (&[b'a', 0xED, 0xA0, 0x80, b'b'], "a?b"),
            (&[0xED, 0xAF, 0xBF], "?"),
            (&[0xED, 0xB0, 0x80, 0xED, 0xBF, 0xBF], "??"),
            (&[0xED, 0x80, 0x80], "\u{D000}"),
            (&[0xED, 0x9F, 0xBF], "\u{D7FF}"),
            ("a😀b".as_bytes(), "a😀b"),
            (b"plain text", "plain text"),
            (
                &[
                    0xED, 0xA0, 0xBD, REPL_BYTE, 0xED, 0x9F, 0xBF, 0xF0, 0x9F, 0x98, 0x80,
                ],
                "?\u{FFFD}\u{D7FF}😀",
            ),
        ];
        for (bytes, expected) in cases {
            let mut file = Vec::new();
            text(bytes, &mut file);
            let mut value = Vec::new();
            chars(bytes, &mut value);
            assert_eq!(file, value, "{bytes:?}");
            assert_eq!(value, expected.as_bytes(), "{bytes:?}");
        }
    }
}
