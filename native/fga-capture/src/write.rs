use crate::budget::Budget;
use crate::store::{
    ABSENT, ARR, DEAD, LIT, LIVE, MISMATCH, OBJ, REPL_BYTE, STR, Store, key_end, read_u32,
};
use crate::view::{OTHER_PLAYER_TABLES, Selection, ViewNode};
use crate::{MAX_NESTING, MAX_OUTPUT, Refusal, SCHEMA};

pub trait Sink {
    fn put(&mut self, bytes: &[u8]);
}

pub struct Count(pub u64);

impl Sink for Count {
    fn put(&mut self, bytes: &[u8]) {
        self.0 = self.0.saturating_add(bytes.len() as u64);
    }
}

impl Sink for Vec<u8> {
    fn put(&mut self, bytes: &[u8]) {
        self.extend_from_slice(bytes);
    }
}

pub struct Quoted<'s>(pub &'s mut dyn Sink);

impl Sink for Quoted<'_> {
    fn put(&mut self, bytes: &[u8]) {
        let mut from = 0;
        for (i, &b) in bytes.iter().enumerate() {
            if b == b'"' || b == b'\\' {
                self.0.put(bytes.get(from..i).unwrap_or_default());
                self.0.put(&[b'\\', b]);
                from = i + 1;
            }
        }
        self.0.put(bytes.get(from..).unwrap_or_default());
    }
}

pub fn output(store: &Store<'_>, selection: &Selection) -> Result<Vec<u8>, Refusal> {
    let tape = store.tape.as_slice();
    if tape.first() != Some(&OBJ) {
        return Err(Refusal::NotAnObject);
    }
    emit(store.budget(), &|sink| golden(tape, selection, sink))
}

pub fn emit(budget: &Budget, write: &dyn Fn(&mut dyn Sink)) -> Result<Vec<u8>, Refusal> {
    let mut count = Count(0);
    write(&mut count);
    if count.0 > MAX_OUTPUT as u64 {
        return Err(Refusal::OutputTooLarge);
    }
    let size = usize::try_from(count.0).map_err(|_| Refusal::Internal)?;
    let mut out: Vec<u8> = Vec::new();
    budget
        .reserve_exact(&mut out, size)
        .map_err(|_| Refusal::OutOfMemory)?;
    write(&mut out);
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

fn golden(tape: &[u8], selection: &Selection, sink: &mut dyn Sink) {
    sink.put(b"{\"schema\":");
    sink.put(SCHEMA.to_string().as_bytes());
    sink.put(b",\"view\":");
    if selection.view_whole {
        value(tape, 0, sink);
    } else {
        cut(tape, 0, &selection.view, 0, sink);
    }
    sink.put(b",\"responseText\":null,\"sections\":");
    sections(tape, sink);
    sink.put(b",\"replacesAccount\":false}");
}

pub fn tag(tape: &[u8], at: usize) -> u8 {
    tape.get(at).copied().unwrap_or(MISMATCH)
}

pub fn skip(tape: &[u8], at: usize) -> usize {
    let next = match tag(tape, at) {
        OBJ | ARR => read_u32(tape, at + 1) as usize,
        STR | LIT => key_end(tape, at + 1) + 1,
        _ => at + 1,
    };
    next.max(at + 1)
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

pub fn lookup(tape: &[u8], object: usize, key: &[u8]) -> Option<usize> {
    if tag(tape, object) != OBJ {
        return None;
    }
    entries(tape, object)
        .find(|entry| entry.key == key)
        .map(|entry| entry.value)
}

pub fn text(bytes: &[u8], sink: &mut dyn Sink) {
    let mut from = 0;
    let mut i = 0;
    while i < bytes.len() {
        let b = bytes.get(i).copied().unwrap_or(0);
        let replacement: Option<&[u8]> = match b {
            REPL_BYTE => Some("\u{FFFD}".as_bytes()),
            0xED if bytes.get(i + 1).is_some_and(|&n| n >= 0xA0) => Some(b"?"),
            b'"' => Some(b"\\\""),
            b'\\' => Some(b"\\\\"),
            0x08 => Some(b"\\b"),
            0x09 => Some(b"\\t"),
            0x0A => Some(b"\\n"),
            0x0C => Some(b"\\f"),
            0x0D => Some(b"\\r"),
            0x00..=0x1F => None,
            _ => {
                i += 1;
                continue;
            }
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

fn scalar(tape: &[u8], at: usize, sink: &mut dyn Sink) {
    let stop = key_end(tape, at + 1);
    let bytes = tape.get(at + 1..stop).unwrap_or_default();
    if tag(tape, at) == STR {
        sink.put(b"\"");
        text(bytes, sink);
        sink.put(b"\"");
    } else {
        text(bytes, sink);
    }
}

pub fn key(bytes: &[u8], sink: &mut dyn Sink) {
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

fn open(tape: &[u8], at: usize, sink: &mut dyn Sink, stack: &mut Stack) {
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
        STR | LIT => scalar(tape, at, sink),
        _ => sink.put(b"null"),
    }
}

pub fn value(tape: &[u8], at: usize, sink: &mut dyn Sink) {
    let mut stack = Stack {
        items: [CLOSED; MAX_NESTING + 1],
        len: 0,
    };
    open(tape, at, sink, &mut stack);
    while let Some(top) = stack.last_mut() {
        if top.next >= top.end {
            sink.put(if top.obj { b"}" } else { b"]" });
            stack.pop();
            continue;
        }
        let item = top.next;
        let target = if top.obj {
            let redirect = read_u32(tape, item);
            let key_start = item + 4;
            let key_stop = key_end(tape, key_start);
            let inline = key_stop + 1;
            top.next = skip(tape, inline);
            if redirect == DEAD {
                continue;
            }
            if !top.first {
                sink.put(b",");
            }
            top.first = false;
            key(tape.get(key_start..key_stop).unwrap_or_default(), sink);
            if redirect == LIVE {
                inline
            } else {
                redirect as usize
            }
        } else {
            top.next = skip(tape, item);
            if !top.first {
                sink.put(b",");
            }
            top.first = false;
            item
        };
        open(tape, target, sink, &mut stack);
    }
}

fn cut(tape: &[u8], at: usize, view: &[ViewNode], node: usize, sink: &mut dyn Sink) {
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
        (_, STR | LIT) => scalar(tape, at, sink),
        _ => sink.put(b"null"),
    }
}

pub fn sections(tape: &[u8], sink: &mut dyn Sink) {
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
                    value(tape, entry.value, &mut Quoted(sink));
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
