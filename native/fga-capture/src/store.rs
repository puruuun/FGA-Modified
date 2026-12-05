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

pub struct Store {
    pub tape: Vec<u8>,
    index_bytes: usize,
    peak: usize,
}

impl Store {
    pub fn new() -> Store {
        Store {
            tape: Vec::new(),
            index_bytes: 0,
            peak: 0,
        }
    }

    pub fn held(&self) -> usize {
        self.peak
            .max(self.tape.capacity().saturating_add(self.index_bytes))
    }

    pub fn note(&mut self) {
        self.peak = self.held();
    }

    pub fn len(&self) -> usize {
        self.tape.len()
    }

    pub fn push(&mut self, byte: u8) {
        self.tape.push(byte);
    }

    pub fn push_u32(&mut self, value: u32) {
        self.tape.extend_from_slice(&value.to_le_bytes());
    }

    pub fn truncate(&mut self, len: usize) {
        self.tape.truncate(len);
    }

    pub fn set_u32(&mut self, at: usize, value: u32) {
        if let Some(slot) = self.tape.get_mut(at..at.saturating_add(4)) {
            slot.copy_from_slice(&value.to_le_bytes());
        }
    }

    pub fn push_char(&mut self, c: u32) {
        if c == crate::text::REPL {
            self.tape.push(REPL_BYTE);
            return;
        }
        let mut buf = [0u8; 4];
        let encoded = match char::from_u32(c) {
            Some(ch) => ch.encode_utf8(&mut buf).len(),
            None => encode_surrogate(c, &mut buf),
        };
        self.tape
            .extend_from_slice(buf.get(..encoded).unwrap_or_default());
    }

    pub fn index_grew(&mut self, added: usize) {
        self.index_bytes = self.index_bytes.saturating_add(added);
        self.note();
    }

    pub fn index_freed(&mut self, freed: usize) {
        self.note();
        self.index_bytes = self.index_bytes.saturating_sub(freed);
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

fn hash(key: &[u8]) -> u64 {
    let mut h: u64 = 0xcbf2_9ce4_8422_2325;
    for &b in key {
        h ^= u64::from(b);
        h = h.wrapping_mul(0x0100_0000_01b3);
    }
    h
}

impl KeyIndex {
    pub fn new() -> KeyIndex {
        KeyIndex {
            slots: Vec::new(),
            count: 0,
        }
    }

    pub fn bytes(&self) -> usize {
        self.slots.capacity() * 4
    }

    fn entry_key(tape: &[u8], entry: usize) -> &[u8] {
        let start = entry.saturating_add(4);
        tape.get(start..key_end(tape, start)).unwrap_or_default()
    }

    pub fn find_or_insert(&mut self, store: &mut Store, entry: usize) -> Option<usize> {
        if (self.count + 1) * 4 > self.slots.len() * 3 {
            self.grow(store);
        }
        let tape = &store.tape;
        let key = Self::entry_key(tape, entry);
        let mask = self.slots.len().saturating_sub(1);
        let mut at = (hash(key) as usize) & mask;
        loop {
            let slot = self.slots.get(at).copied().unwrap_or(0);
            if slot == 0 {
                if let Some(s) = self.slots.get_mut(at) {
                    *s = (entry as u32).wrapping_add(1);
                }
                self.count += 1;
                return None;
            }
            let other = (slot - 1) as usize;
            if Self::entry_key(tape, other) == key {
                return Some(other);
            }
            at = (at + 1) & mask;
        }
    }

    fn grow(&mut self, store: &mut Store) {
        let old = std::mem::take(&mut self.slots);
        let size = (old.len() * 2).max(8);
        store.index_grew(size * 4);
        let mut slots = vec![0u32; size];
        let mask = size - 1;
        for slot in old.iter().copied().filter(|&s| s != 0) {
            let key = Self::entry_key(&store.tape, (slot - 1) as usize);
            let mut at = (hash(key) as usize) & mask;
            while slots.get(at).copied().unwrap_or(1) != 0 {
                at = (at + 1) & mask;
            }
            if let Some(s) = slots.get_mut(at) {
                *s = slot;
            }
        }
        store.index_freed(old.capacity() * 4);
        self.slots = slots;
    }
}
