use crate::budget::{Budget, OutOfMemory};
use crate::decode::{DecodeError, Source};

pub const CHUNK: usize = 16384;
pub const OUT: usize = CHUNK + 1024;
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
    out_len: usize,
    out_pos: usize,
    from_chunk: bool,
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
    pub fn new(source: Box<dyn Source + 'a>, budget: &'a Budget) -> Result<Guard<'a>, OutOfMemory> {
        let chunk = budget.filled(CHUNK, 0u8)?;
        let out = match budget.filled(OUT, 0u8) {
            Ok(out) => out,
            Err(e) => {
                budget.free(chunk);
                return Err(e);
            }
        };
        Ok(Guard {
            source,
            budget,
            chunk,
            out,
            out_len: 0,
            out_pos: 0,
            from_chunk: false,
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

    fn write(&mut self, bytes: &[u8]) -> Result<(), OutOfMemory> {
        let end = self.out_len.checked_add(bytes.len()).ok_or(OutOfMemory)?;
        if end > self.out.len() {
            let more = (end - self.out.len()).max(CHUNK);
            self.budget.reserve_exact(&mut self.out, more)?;
            self.out.resize(self.out.len() + more, 0);
        }
        let target = self.out.get_mut(self.out_len..end).ok_or(OutOfMemory)?;
        target.copy_from_slice(bytes);
        self.out_len = end;
        Ok(())
    }

    fn copy_run(&mut self, chunk: &[u8], from: usize, to: usize) -> Result<(), OutOfMemory> {
        self.write(chunk.get(from..to).unwrap_or_default())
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
        self.holding = false;
        self.capturing = false;
        if self.out_len == 0 && self.held.len() > OUT {
            if rename {
                self.budget.reserve_exact(&mut self.held, 1)?;
                self.held.insert(1, b'~');
            }
            std::mem::swap(&mut self.held, &mut self.out);
            self.out_len = self.out.len();
            self.held.clear();
            return Ok(());
        }
        let held = std::mem::take(&mut self.held);
        let result = if rename && let Some((first, rest)) = held.split_first() {
            self.write(&[*first, b'~']).and_then(|()| self.write(rest))
        } else {
            self.write(&held)
        };
        let mut held = held;
        held.clear();
        self.held = held;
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

    fn capture(&mut self, c: u8) -> Result<(), OutOfMemory> {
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
        Ok(())
    }

    fn key_starts(&self, c: u8) -> bool {
        let at = self.level();
        c == QUOTE
            && !self.in_string
            && (1..=3).contains(&self.depth)
            && self.obj(at)
            && self.expect_key.get(at).copied().unwrap_or(false)
    }

    fn track(&mut self, c: u8) {
        if self.in_string {
            if self.escape {
                self.escape = false;
            } else if c == QUOTE {
                self.in_string = false;
            } else if c == BACKSLASH {
                self.escape = true;
            }
            return;
        }
        if self.depth > 3 {
            match c {
                QUOTE => self.in_string = true,
                b'{' | b'[' => self.depth += 1,
                b'}' | b']' => self.depth -= 1,
                _ => {}
            }
            return;
        }
        match c {
            QUOTE => self.in_string = true,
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
    }

    fn scan_in(&mut self, chunk: &[u8]) -> Result<(), OutOfMemory> {
        let mut run_start = 0;
        let mut i = 0;
        while let Some(&c) = chunk.get(i) {
            if self.holding {
                if self.capturing {
                    self.capture(c)?;
                    i += 1;
                } else if matches!(c, b' ' | b'\t' | b'\r' | b'\n' | b':') {
                    self.hold(c)?;
                    i += 1;
                } else {
                    let rename = self.wrong_type(c);
                    self.flush_held(rename)?;
                    run_start = i;
                }
                continue;
            }
            if self.key_starts(c) {
                self.copy_run(chunk, run_start, i)?;
                self.holding = true;
                self.capturing = true;
                self.bad_key = false;
                self.key_length = 0;
                self.held.clear();
                self.hold(QUOTE)?;
                self.in_string = true;
                i += 1;
                continue;
            }
            self.track(c);
            i += 1;
        }
        if self.holding {
            return Ok(());
        }
        if self.out_len == 0 && run_start == 0 {
            self.from_chunk = true;
            self.out_len = chunk.len();
            return Ok(());
        }
        self.copy_run(chunk, run_start, chunk.len())
    }

    fn scan(&mut self, n: usize) -> Result<(), OutOfMemory> {
        let chunk = std::mem::take(&mut self.chunk);
        let result = self.scan_in(chunk.get(..n).unwrap_or_default());
        self.chunk = chunk;
        result
    }
}

impl Source for Guard<'_> {
    fn read(&mut self, target: &mut [u8]) -> Result<usize, DecodeError> {
        if target.is_empty() {
            return Ok(0);
        }
        while self.out_pos >= self.out_len {
            if self.eof {
                return Ok(0);
            }
            self.out_pos = 0;
            self.out_len = 0;
            self.from_chunk = false;
            let mut chunk = std::mem::take(&mut self.chunk);
            let read = self.source.read(&mut chunk);
            self.chunk = chunk;
            let n = read?;
            if n == 0 {
                self.eof = true;
                if self.holding {
                    self.flush_held(false)
                        .map_err(|_| DecodeError::out_of_memory(0))?;
                }
            } else {
                self.scan(n).map_err(|_| DecodeError::out_of_memory(0))?;
            }
        }
        let ready = if self.from_chunk {
            &self.chunk
        } else {
            &self.out
        };
        let ready = ready.get(self.out_pos..self.out_len).unwrap_or_default();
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

#[cfg(test)]
mod tests {
    use super::*;

    struct Chunks<'b>(&'b [u8]);

    impl Source for Chunks<'_> {
        fn read(&mut self, target: &mut [u8]) -> Result<usize, DecodeError> {
            let n = target.len().min(self.0.len());
            let (now, rest) = self.0.split_at(n);
            target.get_mut(..n).unwrap().copy_from_slice(now);
            self.0 = rest;
            Ok(n)
        }
    }

    fn run(body: &[u8]) -> (Result<Vec<u8>, DecodeError>, usize) {
        let budget = Budget::new(usize::MAX);
        let mut guard = Guard::new(Box::new(Chunks(body)), &budget).unwrap();
        let mut target = vec![0u8; 7000];
        let mut out = Vec::new();
        let result = loop {
            match guard.read(&mut target) {
                Ok(0) => break Ok(out),
                Ok(n) => out.extend_from_slice(target.get(..n).unwrap()),
                Err(e) => break Err(e),
            }
        };
        drop(guard);
        (result, budget.peak())
    }

    fn renamed_keys(count: usize) -> Vec<u8> {
        let mut body = b"{".to_vec();
        for _ in 0..count {
            body.extend_from_slice(br#""cache":1,"#);
        }
        body.resize(CHUNK, b' ');
        body.extend_from_slice(br#""z":1}"#);
        body
    }

    #[test]
    fn expanded_keys_may_cross_the_initial_output_capacity() {
        for count in [OUT - CHUNK - 1, OUT - CHUNK, OUT - CHUNK + 1, 1500] {
            let body = renamed_keys(count);
            let (out, _) = run(&body);
            let expected = String::from_utf8(body)
                .unwrap()
                .replace("\"cache\"", "\"~cache\"");
            assert_eq!(out.unwrap(), expected.as_bytes());
        }
    }

    #[test]
    fn long_keys_keep_all_bytes_even_when_renamed() {
        for size in [OUT - 3, OUT - 1, OUT, OUT + 1, 1_000_000] {
            for (value, rename) in [(":{}}", false), (":1}", true)] {
                let mut body = br#"{"cache""#.to_vec();
                body.resize(size, b' ');
                body.extend_from_slice(value.as_bytes());
                let (result, peak) = run(&body);
                if rename {
                    body.insert(2, b'~');
                }
                let received = result.unwrap();
                assert_eq!(received.len(), body.len());
                assert_eq!(received, body);
                let limit = 2 * size + 4 * CHUNK;
                assert!(
                    peak <= limit,
                    "login buffer memory assertion failed for size={size}, rename={rename}. Peak {peak} bytes exceeds the limit of {limit} bytes"
                );
            }
        }
    }

    #[test]
    fn an_incomplete_key_at_eof_preserves_the_actual_input() {
        for n in [OUT - 1, OUT, OUT + 1, OUT * 2] {
            let mut body = br#"{"k""#.to_vec();
            body.resize(1 + n, b' ');
            let (out, _) = run(&body);
            let out = out.unwrap();
            assert_eq!(out.len(), body.len());
            assert!(out == body);
        }
    }

    #[test]
    fn a_chunk_passed_through_whole_does_not_leak_an_earlier_buffer() {
        let mut body = br#"{"a":["#.to_vec();
        body.resize(CHUNK, b' ');
        body.resize(2 * CHUNK, b'1');
        body.extend_from_slice(br#"],"k""#);
        body.resize(2 * CHUNK + 2 + OUT, b' ');
        let (out, _) = run(&body);
        assert!(out.unwrap() == body);
    }

    #[test]
    fn real_key_across_chunks_is_not_truncated_or_renamed() {
        let mut body = br#"{"cache":{"replaced":{""#.to_vec();
        body.resize(3 * CHUNK, b'x');
        body.extend_from_slice(br#"":[1]}}}"#);
        assert!(run(&body).0.unwrap() == body);
    }
}
