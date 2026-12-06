use crate::budget::{Budget, OutOfMemory};
use crate::decode::{DecodeError, Source};

const KEY_LIMIT: usize = 64;
const QUOTE: u8 = b'"';
const BACKSLASH: u8 = b'\\';

#[derive(Clone, Copy, PartialEq, Eq)]
enum Key {
    Null,
    Plain,
    Cache,
    Section,
    Other,
}

fn classify(bytes: &[u8]) -> Key {
    match bytes {
        b"cache" => Key::Cache,
        b"replaced" | b"updated" | b"deleted" => Key::Section,
        b"otherUserGame" | b"userFollower" | b"userRecommendFollower" => Key::Other,
        _ => Key::Plain,
    }
}

pub struct Guard<'a> {
    source: Box<dyn Source + 'a>,
    budget: &'a Budget,
    chunk: Vec<u8>,
    out: Vec<u8>,
    out_pos: usize,
    eof: bool,
    depth: i64,
    is_object: [bool; 4],
    expect_key: [bool; 4],
    current_key: [Key; 4],
    in_string: bool,
    escape: bool,
    holding: bool,
    capturing: bool,
    bad_key: bool,
    key_bytes: [u8; KEY_LIMIT],
    key_length: usize,
    held: Vec<u8>,
}

impl<'a> Guard<'a> {
    pub fn new(
        source: Box<dyn Source + 'a>,
        chunk: usize,
        budget: &'a Budget,
    ) -> Result<Guard<'a>, OutOfMemory> {
        let size = chunk.max(1);
        let chunk = budget.filled(size, 0u8)?;
        let mut out = Vec::new();
        if let Err(e) = budget.reserve_exact(&mut out, size) {
            budget.free(chunk);
            return Err(e);
        }
        Ok(Guard {
            source,
            budget,
            chunk,
            out,
            out_pos: 0,
            eof: false,
            depth: 0,
            is_object: [false; 4],
            expect_key: [false; 4],
            current_key: [Key::Null; 4],
            in_string: false,
            escape: false,
            holding: false,
            capturing: false,
            bad_key: false,
            key_bytes: [0; KEY_LIMIT],
            key_length: 0,
            held: Vec::new(),
        })
    }

    fn level(&self) -> usize {
        usize::try_from(self.depth).unwrap_or(0)
    }

    fn push_out(&mut self, bytes: &[u8]) -> Result<(), OutOfMemory> {
        if self.out.len() + bytes.len() > self.out.capacity() {
            let more = bytes.len().max(self.out.capacity());
            self.budget.reserve_exact(&mut self.out, more)?;
        }
        self.out.extend_from_slice(bytes);
        Ok(())
    }

    fn hold(&mut self, c: u8) -> Result<(), OutOfMemory> {
        if self.held.len() == self.held.capacity() {
            let more = self.held.capacity().max(128);
            self.budget.reserve_exact(&mut self.held, more)?;
        }
        self.held.push(c);
        Ok(())
    }

    fn flush_held(&mut self, rename: bool) -> Result<(), OutOfMemory> {
        let held = std::mem::take(&mut self.held);
        let result = if rename && !held.is_empty() {
            let (first, rest) = held.split_at(1);
            self.push_out(first)
                .and_then(|()| self.push_out(b"~"))
                .and_then(|()| self.push_out(rest))
        } else {
            self.push_out(&held)
        };
        let mut held = held;
        held.clear();
        self.held = held;
        self.holding = false;
        self.capturing = false;
        result
    }

    fn open(&mut self, obj: bool) {
        self.depth += 1;
        if (1..=3).contains(&self.depth) {
            let at = self.level();
            if let Some(slot) = self.is_object.get_mut(at) {
                *slot = obj;
            }
            if let Some(slot) = self.expect_key.get_mut(at) {
                *slot = obj;
            }
            if let Some(slot) = self.current_key.get_mut(at) {
                *slot = Key::Null;
            }
        }
    }

    fn obj(&self, at: usize) -> bool {
        self.is_object.get(at).copied().unwrap_or(false)
    }

    fn key(&self, at: usize) -> Key {
        self.current_key.get(at).copied().unwrap_or(Key::Null)
    }

    fn wrong_type(&self, first: u8) -> bool {
        let at = self.level();
        let key = self.key(at);
        if key == Key::Null {
            return false;
        }
        let not_object = first != b'{' && first != b'n';
        match self.depth {
            1 => self.obj(1) && key == Key::Cache && not_object,
            2 => {
                self.obj(1)
                    && self.obj(2)
                    && self.key(1) == Key::Cache
                    && key == Key::Section
                    && not_object
            }
            3 => {
                self.obj(1)
                    && self.obj(2)
                    && self.obj(3)
                    && self.key(1) == Key::Cache
                    && self.key(2) == Key::Section
                    && key == Key::Other
                    && first != b'['
            }
            _ => false,
        }
    }

    fn step(&mut self, c: u8) -> Result<(), OutOfMemory> {
        if self.holding {
            if self.capturing {
                self.hold(c)?;
                if self.escape {
                    self.escape = false;
                } else if c == BACKSLASH {
                    self.escape = true;
                    self.bad_key = true;
                } else if c == QUOTE {
                    self.in_string = false;
                    self.capturing = false;
                    let key = if self.bad_key {
                        Key::Null
                    } else {
                        classify(self.key_bytes.get(..self.key_length).unwrap_or_default())
                    };
                    let at = self.level();
                    if let Some(slot) = self.current_key.get_mut(at) {
                        *slot = key;
                    }
                    if let Some(slot) = self.expect_key.get_mut(at) {
                        *slot = false;
                    }
                } else if self.key_length < KEY_LIMIT {
                    if let Some(slot) = self.key_bytes.get_mut(self.key_length) {
                        *slot = c;
                    }
                    self.key_length += 1;
                } else {
                    self.bad_key = true;
                }
                return Ok(());
            }
            if matches!(c, b' ' | b'\t' | b'\r' | b'\n' | b':') {
                return self.hold(c);
            }
            let rename = self.wrong_type(c);
            self.flush_held(rename)?;
        }
        self.push_out(&[c])?;
        if self.in_string {
            if self.escape {
                self.escape = false;
            } else if c == QUOTE {
                self.in_string = false;
            } else if c == BACKSLASH {
                self.escape = true;
            }
            return Ok(());
        }
        if self.depth > 3 {
            match c {
                QUOTE => self.in_string = true,
                b'{' | b'[' => self.depth += 1,
                b'}' | b']' => self.depth -= 1,
                _ => {}
            }
            return Ok(());
        }
        match c {
            QUOTE => {
                let at = self.level();
                if (1..=3).contains(&self.depth)
                    && self.obj(at)
                    && self.expect_key.get(at).copied().unwrap_or(false)
                {
                    self.out.pop();
                    self.holding = true;
                    self.capturing = true;
                    self.bad_key = false;
                    self.key_length = 0;
                    self.held.clear();
                    self.hold(QUOTE)?;
                }
                self.in_string = true;
            }
            b'{' => self.open(true),
            b'[' => self.open(false),
            b'}' | b']' => {
                if self.depth > 0 {
                    self.depth -= 1;
                }
            }
            b',' => {
                let at = self.level();
                if (1..=3).contains(&self.depth)
                    && self.obj(at)
                    && let Some(slot) = self.expect_key.get_mut(at)
                {
                    *slot = true;
                }
            }
            _ => {}
        }
        Ok(())
    }

    fn scan(&mut self, n: usize) -> Result<(), OutOfMemory> {
        let chunk = std::mem::take(&mut self.chunk);
        let mut result = Ok(());
        for &c in chunk.get(..n).unwrap_or_default() {
            result = self.step(c);
            if result.is_err() {
                break;
            }
        }
        self.chunk = chunk;
        result
    }
}

impl Source for Guard<'_> {
    fn read(&mut self, target: &mut [u8]) -> Result<usize, DecodeError> {
        if target.is_empty() {
            return Ok(0);
        }
        while self.out_pos >= self.out.len() {
            if self.eof {
                return Ok(0);
            }
            self.out.clear();
            self.out_pos = 0;
            let mut chunk = std::mem::take(&mut self.chunk);
            let read = self.source.read(&mut chunk);
            self.chunk = chunk;
            let n = read?;
            let done = if n == 0 {
                self.eof = true;
                if self.holding {
                    self.flush_held(false)
                } else {
                    Ok(())
                }
            } else {
                self.scan(n)
            };
            done.map_err(|OutOfMemory| DecodeError::out_of_memory(0))?;
        }
        let ready = self.out.get(self.out_pos..).unwrap_or_default();
        let n = ready.len().min(target.len());
        if let (Some(to), Some(from)) = (target.get_mut(..n), ready.get(..n)) {
            to.copy_from_slice(from);
        }
        self.out_pos += n;
        Ok(n)
    }
}

impl Drop for Guard<'_> {
    fn drop(&mut self) {
        self.budget.free(std::mem::take(&mut self.chunk));
        self.budget.free(std::mem::take(&mut self.out));
        self.budget.free(std::mem::take(&mut self.held));
    }
}
