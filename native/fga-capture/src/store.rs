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
}

impl<'b> Store<'b> {
    pub fn new(budget: &'b Budget) -> Store<'b> {
        Store {
            tape: Vec::new(),
            budget,
            hasher: RandomState::new(),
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

    pub fn truncate(&mut self, len: usize) {
        self.tape.truncate(len);
    }

    pub fn set_u32(&mut self, at: usize, value: u32) {
        if let Some(slot) = self.tape.get_mut(at..at.saturating_add(4)) {
            slot.copy_from_slice(&value.to_le_bytes());
        }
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

pub fn key_end(tape: &[u8], from: usize) -> usize {
    tape.get(from..)
        .and_then(|rest| rest.iter().position(|&b| b == END))
        .map_or(tape.len(), |offset| from + offset)
}

pub struct KeyIndex {
    slots: Vec<u32>,
    count: usize,
}

fn slot_of(hash: u64, len: usize) -> usize {
    ((u128::from(hash) * len as u128) >> 64) as usize
}

impl KeyIndex {
    pub fn new() -> KeyIndex {
        KeyIndex {
            slots: Vec::new(),
            count: 0,
        }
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
        let tape = &store.tape;
        let key = Self::entry_key(tape, entry);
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
