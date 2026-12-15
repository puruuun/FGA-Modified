use crate::budget::{Budget, OutOfMemory};
use std::hash::{BuildHasher, RandomState};

pub const OBJ: u8 = 1;
pub const ARR: u8 = 2;
pub const STR: u8 = 3;
pub const LIT: u8 = 4;
pub const MISMATCH: u8 = 5;
pub const ABSENT: u8 = 6;
pub const REPL_BYTE: u8 = 0xFE;
pub const END: u8 = 0xFF;
pub const LIVE: u32 = 0;
pub const DEAD: u32 = u32::MAX;

pub const TAPE_STEP: usize = 64 * 1024;

pub struct Store<'b> {
    pub tape: Vec<u8>,
    budget: &'b Budget,
    hasher: RandomState,
    pub templates: bool,
    pub extract_limit: usize,
}

impl<'b> Store<'b> {
    pub fn new(budget: &'b Budget) -> Store<'b> {
        Store {
            tape: Vec::new(),
            budget,
            hasher: RandomState::new(),
            templates: true,
            extract_limit: crate::meter::EXTRACT_LIMIT,
        }
    }

    pub fn budget(&self) -> &'b Budget {
        self.budget
    }

    pub fn len(&self) -> usize {
        self.tape.len()
    }

    fn room(&mut self, n: usize) -> Result<(), OutOfMemory> {
        let len = self.tape.len();
        if len.saturating_add(n) <= self.tape.capacity() {
            return Ok(());
        }
        let step = (len / 4).max(TAPE_STEP).max(n);
        self.budget.reserve_exact(&mut self.tape, step)
    }

    pub fn push(&mut self, byte: u8) -> Result<(), OutOfMemory> {
        self.room(1)?;
        self.tape.push(byte);
        Ok(())
    }

    pub fn push_u32(&mut self, value: u32) -> Result<(), OutOfMemory> {
        self.room(4)?;
        self.tape.extend_from_slice(&value.to_le_bytes());
        Ok(())
    }

    #[inline]
    pub fn push_key(&mut self, key: &[u8]) -> Result<(), OutOfMemory> {
        if self.fits(key.len().saturating_add(5)) {
            self.tape.extend_from_slice(&LIVE.to_le_bytes());
            self.tape.extend_from_slice(key);
            self.tape.push(END);
            return Ok(());
        }
        self.push_u32(LIVE)?;
        self.push_bytes(key)?;
        self.push(END)
    }

    #[inline]
    pub fn push_scalar(&mut self, tag: u8, value: &[u8]) -> Result<(), OutOfMemory> {
        if self.fits(value.len().saturating_add(2)) {
            self.tape.push(tag);
            self.tape.extend_from_slice(value);
            self.tape.push(END);
            return Ok(());
        }
        self.push(tag)?;
        self.push_bytes(value)?;
        self.push(END)
    }

    #[inline]
    fn fits(&self, n: usize) -> bool {
        self.tape.len().saturating_add(n) <= self.tape.capacity()
    }

    pub fn truncate(&mut self, len: usize) {
        self.tape.truncate(len);
    }

    pub fn set_u32(&mut self, at: usize, value: u32) {
        if let Some(slot) = self.tape.get_mut(at..at.saturating_add(4)) {
            slot.copy_from_slice(&value.to_le_bytes());
        }
    }

    pub fn push_bytes(&mut self, bytes: &[u8]) -> Result<(), OutOfMemory> {
        let mut rest = bytes;
        while !rest.is_empty() {
            let free = self.tape.capacity().saturating_sub(self.tape.len());
            if free == 0 {
                self.room(1)?;
                continue;
            }
            let (now, later) = rest.split_at(free.min(rest.len()));
            self.tape.extend_from_slice(now);
            rest = later;
        }
        Ok(())
    }

    pub fn push_char(&mut self, c: u32) -> Result<(), OutOfMemory> {
        if c == crate::text::REPL {
            return self.push(REPL_BYTE);
        }
        let mut buf = [0u8; 4];
        let encoded = match char::from_u32(c) {
            Some(ch) => ch.encode_utf8(&mut buf).len(),
            None => encode_surrogate(c, &mut buf),
        };
        self.room(encoded)?;
        self.tape
            .extend_from_slice(buf.get(..encoded).unwrap_or_default());
        Ok(())
    }

    pub fn free_index(&self, index: KeyIndex) {
        self.budget.free(index.slots);
    }
}

fn encode_surrogate(c: u32, buf: &mut [u8; 4]) -> usize {
    buf[0] = 0xE0 | ((c >> 12) & 0x0F) as u8;
    buf[1] = 0x80 | ((c >> 6) & 0x3F) as u8;
    buf[2] = 0x80 | (c & 0x3F) as u8;
    3
}

pub fn read_u32(tape: &[u8], at: usize) -> u32 {
    let mut bytes = [0u8; 4];
    if let Some(slot) = tape.get(at..at.saturating_add(4)) {
        bytes.copy_from_slice(slot);
    }
    u32::from_le_bytes(bytes)
}

#[inline]
pub fn key_end(tape: &[u8], from: usize) -> usize {
    let Some(rest) = tape.get(from..) else {
        return tape.len();
    };
    let mut offset = 0;
    for chunk in rest.as_chunks::<8>().0 {
        let inverted = !u64::from_le_bytes(*chunk);
        if inverted.wrapping_sub(0x0101_0101_0101_0101) & !inverted & 0x8080_8080_8080_8080 != 0 {
            break;
        }
        offset += 8;
    }
    rest.get(offset..)
        .and_then(|tail| tail.iter().position(|&b| b == END))
        .map_or(tape.len(), |at| from + offset + at)
}

const SMALL: usize = 16;

pub(crate) fn index_need(keys: usize) -> usize {
    if keys <= SMALL {
        return 0;
    }
    let mut len = 8usize;
    while (SMALL + 1) * 5 > len * 4 {
        len += len / 2;
    }
    let mut peak = len;
    while keys.saturating_mul(5) > len.saturating_mul(4) {
        let next = len.saturating_add(len / 2);
        peak = peak.max(len.saturating_add(next));
        len = next;
    }
    peak.saturating_mul(std::mem::size_of::<u32>())
}

#[derive(Clone, Copy)]
struct Small {
    entry: u32,
    len: u32,
    print: u64,
}

const NO_KEY: Small = Small {
    entry: 0,
    len: 0,
    print: 0,
};

pub struct KeyIndex {
    small: [Small; SMALL],
    slots: Vec<u32>,
    count: usize,
    follow: usize,
    follow_end: usize,
    first: usize,
    repeated: bool,
}

fn value_end(tape: &[u8], at: usize) -> usize {
    match tape.get(at).copied() {
        Some(OBJ | ARR) => (read_u32(tape, at + 1) as usize).max(at + 1),
        Some(STR | LIT) => key_end(tape, at + 1) + 1,
        _ => at + 1,
    }
}

fn slot_of(hash: u64, len: usize) -> usize {
    ((u128::from(hash) * len as u128) >> 64) as usize
}

#[inline]
fn print(key: &[u8]) -> u64 {
    let mut word = [0u8; 8];
    let n = key.len().min(8);
    if let (Some(to), Some(from)) = (word.get_mut(..n), key.get(..n)) {
        to.copy_from_slice(from);
    }
    u64::from_le_bytes(word)
}

impl KeyIndex {
    pub fn new() -> KeyIndex {
        KeyIndex {
            small: [NO_KEY; SMALL],
            slots: Vec::new(),
            count: 0,
            follow: 0,
            follow_end: 0,
            first: 0,
            repeated: false,
        }
    }

    pub fn following(tape: &[u8], template: Option<usize>, object: usize) -> KeyIndex {
        let mut index = KeyIndex::new();
        if let Some(template) = template
            && tape.get(template) == Some(&OBJ)
        {
            let end = read_u32(tape, template + 1) as usize;
            if end <= object {
                index.follow = template + 5;
                index.follow_end = end;
                index.first = object + 5;
            }
        }
        index
    }

    pub fn repeated(&self) -> bool {
        self.repeated
    }

    fn entry_key(tape: &[u8], entry: usize) -> &[u8] {
        let start = entry.saturating_add(4);
        tape.get(start..key_end(tape, start)).unwrap_or_default()
    }

    pub fn find_or_insert(
        &mut self,
        store: &Store<'_>,
        entry: usize,
    ) -> Result<Option<usize>, OutOfMemory> {
        if self.follow != 0 {
            let tape = store.tape.as_slice();
            if self.follow < self.follow_end && read_u32(tape, self.follow) == LIVE {
                let start = self.follow + 4;
                let stop = key_end(tape, start);
                if tape.get(start..stop) == Some(Self::entry_key(tape, entry)) {
                    self.follow = value_end(tape, stop + 1);
                    return Ok(None);
                }
            }
            self.follow = 0;
            let mut at = self.first;
            while at < entry {
                let next = value_end(tape, key_end(tape, at + 4) + 1);
                self.insert(store, at)?;
                at = next;
            }
        }
        let head = self.insert(store, entry)?;
        self.repeated |= head.is_some();
        Ok(head)
    }

    fn insert(&mut self, store: &Store<'_>, entry: usize) -> Result<Option<usize>, OutOfMemory> {
        let tape = &store.tape;
        let key = Self::entry_key(tape, entry);
        if self.slots.is_empty() {
            let print = print(key);
            let len = u32::try_from(key.len()).unwrap_or(u32::MAX);
            for known in self.small.iter().take(self.count) {
                if known.print == print
                    && known.len == len
                    && Self::entry_key(tape, known.entry as usize) == key
                {
                    return Ok(Some(known.entry as usize));
                }
            }
            if let Some(slot) = self.small.get_mut(self.count) {
                *slot = Small {
                    entry: entry as u32,
                    len,
                    print,
                };
                self.count += 1;
                return Ok(None);
            }
            self.spill(store)?;
        }
        let hash = store.hasher.hash_one(key);
        let mut free = None;
        let len = self.slots.len();
        let mut at = slot_of(hash, len);
        for _ in 0..len {
            let slot = self.slots.get(at).copied().unwrap_or(0);
            if slot == 0 {
                free = Some(at);
                break;
            }
            let other = (slot - 1) as usize;
            if Self::entry_key(tape, other) == key {
                return Ok(Some(other));
            }
            at = if at + 1 == len { 0 } else { at + 1 };
        }
        if free.is_none() || (self.count + 1) * 5 > len * 4 {
            self.grow(store)?;
            let len = self.slots.len();
            let mut at = slot_of(hash, len);
            while self.slots.get(at).copied().unwrap_or(1) != 0 {
                at = if at + 1 == len { 0 } else { at + 1 };
            }
            free = Some(at);
        }
        match free.and_then(|at| self.slots.get_mut(at)) {
            Some(slot) => {
                *slot = (entry as u32).wrapping_add(1);
                self.count += 1;
                Ok(None)
            }
            None => Err(OutOfMemory),
        }
    }

    fn spill(&mut self, store: &Store<'_>) -> Result<(), OutOfMemory> {
        let mut size = 8;
        while (self.count + 1) * 5 > size * 4 {
            size += size / 2;
        }
        let mut slots = store.budget.filled(size, 0u32)?;
        for known in self.small.iter().take(self.count) {
            let key = Self::entry_key(&store.tape, known.entry as usize);
            let mut at = slot_of(store.hasher.hash_one(key), size);
            while slots.get(at).copied().unwrap_or(0) != 0 {
                at = if at + 1 == size { 0 } else { at + 1 };
            }
            if let Some(s) = slots.get_mut(at) {
                *s = known.entry.wrapping_add(1);
            }
        }
        self.slots = slots;
        Ok(())
    }

    fn grow(&mut self, store: &Store<'_>) -> Result<(), OutOfMemory> {
        let old_len = self.slots.len();
        let size = if old_len == 0 {
            8
        } else {
            old_len + old_len / 2
        };
        let mut slots = store.budget.filled(size, 0u32)?;
        for slot in self.slots.iter().copied().filter(|&s| s != 0) {
            let key = Self::entry_key(&store.tape, (slot - 1) as usize);
            let mut at = slot_of(store.hasher.hash_one(key), size);
            while slots.get(at).copied().unwrap_or(0) != 0 {
                at = if at + 1 == size { 0 } else { at + 1 };
            }
            if let Some(s) = slots.get_mut(at) {
                *s = slot;
            }
        }
        let old = std::mem::replace(&mut self.slots, slots);
        store.budget.free(old);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const START: usize = 256;

    fn with_room(budget: &Budget, room: usize) -> Store<'_> {
        let mut store = Store::new(budget);
        budget.reserve_exact(&mut store.tape, START).unwrap();
        assert_eq!(store.tape.capacity(), START);
        store.tape.resize(START - room, 7);
        store
    }

    fn by_bytes(store: &mut Store<'_>, key: &[u8], value: &[u8]) -> Result<(), OutOfMemory> {
        store.push_u32(LIVE)?;
        store.push_bytes(key)?;
        store.push(END)?;
        store.push(STR)?;
        store.push_bytes(value)?;
        store.push(END)
    }

    fn whole(store: &mut Store<'_>, key: &[u8], value: &[u8]) -> Result<(), OutOfMemory> {
        store.push_key(key)?;
        store.push_scalar(STR, value)
    }

    fn cases() -> Vec<(Vec<u8>, Vec<u8>, usize)> {
        let keys: [&[u8]; 3] = [b"", b"id", b"userSvtLeaderHash"];
        let values: [&[u8]; 3] = [b"", b"1", &[b'x'; 40]];
        let mut out = Vec::new();
        for key in keys {
            for value in values {
                for room in 0..=key.len() + value.len() + 9 {
                    out.push((key.to_vec(), value.to_vec(), room));
                }
            }
        }
        out
    }

    #[test]
    fn a_member_pushed_whole_grows_and_charges_the_tape_as_byte_pushes_do_at_every_room() {
        for (key, value, room) in cases() {
            let expected_budget = Budget::new(usize::MAX);
            let mut expected = with_room(&expected_budget, room);
            by_bytes(&mut expected, &key, &value).unwrap();
            let budget = Budget::new(usize::MAX);
            let mut store = with_room(&budget, room);
            whole(&mut store, &key, &value).unwrap();
            let label = format!("key {} value {} room {room}", key.len(), value.len());
            assert_eq!(store.tape, expected.tape, "{label}");
            assert_eq!(store.tape.capacity(), expected.tape.capacity(), "{label}");
            assert_eq!(budget.peak(), expected_budget.peak(), "{label}");
        }
    }

    #[test]
    fn a_member_that_does_not_fit_under_the_limit_is_refused_as_byte_pushes_refuse_it() {
        let mut refused = 0;
        for (key, value, room) in cases() {
            let expected_budget = Budget::new(START);
            let mut expected = with_room(&expected_budget, room);
            let expected_result = by_bytes(&mut expected, &key, &value);
            let budget = Budget::new(START);
            let mut store = with_room(&budget, room);
            let result = whole(&mut store, &key, &value);
            let label = format!("key {} value {} room {room}", key.len(), value.len());
            assert_eq!(result, expected_result, "{label}");
            assert_eq!(store.tape, expected.tape, "{label}");
            assert_eq!(store.tape.capacity(), expected.tape.capacity(), "{label}");
            assert_eq!(budget.peak(), expected_budget.peak(), "{label}");
            refused += usize::from(result.is_err());
        }
        assert!(refused > 0, "no member reached the limit");
    }
}
