#![allow(dead_code)]

use serde_json::Value;

#[derive(Clone, Debug, PartialEq)]
pub enum J {
    Null,
    Bool(bool),
    Num(String),
    Str(Vec<u16>),
    Arr(Vec<J>),
    Obj(Vec<(Vec<u16>, J)>),
}

static NULL: J = J::Null;

pub fn lossy(units: &[u16]) -> String {
    char::decode_utf16(units.iter().copied())
        .map(|c| c.unwrap_or('?'))
        .collect()
}

pub fn has_lone(units: &[u16]) -> bool {
    char::decode_utf16(units.iter().copied()).any(|c| c.is_err())
}

impl J {
    pub fn get(&self, key: &str) -> &J {
        match self {
            J::Obj(fields) => fields
                .iter()
                .find(|(k, _)| lossy(k) == key)
                .map_or(&NULL, |(_, v)| v),
            _ => &NULL,
        }
    }

    pub fn is_null(&self) -> bool {
        matches!(self, J::Null)
    }

    pub fn text(&self) -> Option<String> {
        match self {
            J::Str(units) => Some(lossy(units)),
            _ => None,
        }
    }

    pub fn units(&self) -> Option<&[u16]> {
        match self {
            J::Str(units) => Some(units),
            _ => None,
        }
    }

    pub fn boolean(&self) -> Option<bool> {
        match self {
            J::Bool(b) => Some(*b),
            _ => None,
        }
    }

    pub fn long(&self) -> Option<i64> {
        match self {
            J::Num(n) => n.parse().ok(),
            _ => None,
        }
    }

    pub fn items(&self) -> &[J] {
        match self {
            J::Arr(items) => items,
            _ => &[],
        }
    }

    pub fn value(&self) -> Value {
        match self {
            J::Null => Value::Null,
            J::Bool(b) => Value::Bool(*b),
            J::Num(n) => serde_json::from_str(n).unwrap(),
            J::Str(units) => Value::String(lossy(units)),
            J::Arr(items) => Value::Array(items.iter().map(J::value).collect()),
            J::Obj(fields) => {
                Value::Object(fields.iter().map(|(k, v)| (lossy(k), v.value())).collect())
            }
        }
    }
}

struct Reader<'b> {
    bytes: &'b [u8],
    at: usize,
}

impl Reader<'_> {
    fn peek(&self) -> u8 {
        self.bytes[self.at]
    }

    fn skip_space(&mut self) {
        while self.at < self.bytes.len() && matches!(self.peek(), b' ' | b'\n' | b'\r' | b'\t') {
            self.at += 1;
        }
    }

    fn expect(&mut self, b: u8) {
        self.skip_space();
        assert_eq!(self.peek(), b, "at {}", self.at);
        self.at += 1;
    }

    fn hex(&mut self) -> u16 {
        let text = std::str::from_utf8(&self.bytes[self.at..self.at + 4]).unwrap();
        self.at += 4;
        u16::from_str_radix(text, 16).unwrap()
    }

    fn string(&mut self) -> Vec<u16> {
        self.expect(b'"');
        let mut units = Vec::new();
        loop {
            let b = self.peek();
            match b {
                b'"' => {
                    self.at += 1;
                    return units;
                }
                b'\\' => {
                    self.at += 1;
                    let e = self.peek();
                    self.at += 1;
                    match e {
                        b'"' => units.push(0x22),
                        b'\\' => units.push(0x5C),
                        b'/' => units.push(0x2F),
                        b'b' => units.push(0x08),
                        b'f' => units.push(0x0C),
                        b'n' => units.push(0x0A),
                        b'r' => units.push(0x0D),
                        b't' => units.push(0x09),
                        b'u' => {
                            let unit = self.hex();
                            units.push(unit);
                        }
                        other => panic!("escape {other}"),
                    }
                }
                _ => {
                    let len = match b {
                        0x00..=0x7F => 1,
                        0xC0..=0xDF => 2,
                        0xE0..=0xEF => 3,
                        _ => 4,
                    };
                    let text = std::str::from_utf8(&self.bytes[self.at..self.at + len]).unwrap();
                    units.extend(text.encode_utf16());
                    self.at += len;
                }
            }
        }
    }

    fn value(&mut self) -> J {
        self.skip_space();
        match self.peek() {
            b'{' => {
                self.at += 1;
                let mut fields = Vec::new();
                self.skip_space();
                if self.peek() == b'}' {
                    self.at += 1;
                    return J::Obj(fields);
                }
                loop {
                    self.skip_space();
                    let key = self.string();
                    self.expect(b':');
                    let value = self.value();
                    fields.push((key, value));
                    self.skip_space();
                    let b = self.peek();
                    self.at += 1;
                    if b == b'}' {
                        return J::Obj(fields);
                    }
                    assert_eq!(b, b',');
                }
            }
            b'[' => {
                self.at += 1;
                let mut items = Vec::new();
                self.skip_space();
                if self.peek() == b']' {
                    self.at += 1;
                    return J::Arr(items);
                }
                loop {
                    items.push(self.value());
                    self.skip_space();
                    let b = self.peek();
                    self.at += 1;
                    if b == b']' {
                        return J::Arr(items);
                    }
                    assert_eq!(b, b',');
                }
            }
            b'"' => J::Str(self.string()),
            b't' => {
                self.at += 4;
                J::Bool(true)
            }
            b'f' => {
                self.at += 5;
                J::Bool(false)
            }
            b'n' => {
                self.at += 4;
                J::Null
            }
            _ => {
                let start = self.at;
                while self.at < self.bytes.len()
                    && matches!(self.peek(), b'-' | b'+' | b'.' | b'e' | b'E' | b'0'..=b'9')
                {
                    self.at += 1;
                }
                J::Num(String::from_utf8(self.bytes[start..self.at].to_vec()).unwrap())
            }
        }
    }
}

pub fn parse_prefix(bytes: &[u8]) -> (J, usize) {
    let mut reader = Reader { bytes, at: 0 };
    let value = reader.value();
    (value, reader.at)
}

pub fn parse(bytes: &[u8]) -> J {
    let (value, end) = parse_prefix(bytes);
    assert_eq!(end, bytes.len(), "trailing bytes");
    value
}

pub fn state_parts(bytes: &[u8]) -> (J, Vec<u8>) {
    let (header, end) = parse_prefix(bytes);
    let rest = if end < bytes.len() {
        assert_eq!(bytes[end], b'\n');
        bytes[end + 1..].to_vec()
    } else {
        Vec::new()
    };
    (header, rest)
}

pub fn state_file_bytes(header: &J, rest: &[u8]) -> Vec<u8> {
    let login = header.get("loginResponse").long().unwrap() as usize;
    let mut at = login;
    let mut out = b"{\"tables\":{".to_vec();
    for (i, table) in header.get("tables").items().iter().enumerate() {
        let pair = table.items();
        let len = pair[1].long().unwrap() as usize;
        if i > 0 {
            out.push(b',');
        }
        out.push(b'"');
        out.extend(name_text(&pair[0]));
        out.extend_from_slice(b"\":");
        out.extend_from_slice(&rest[at..at + len]);
        at += len;
    }
    out.extend_from_slice(b"},\"loginResponse\":");
    out.extend_from_slice(&rest[..login]);
    if !header.get("serverTime").is_null() {
        out.extend_from_slice(b",\"serverTime\":");
        out.extend(raw(header.get("serverTime")));
    }
    out.extend_from_slice(b",\"snapshotTime\":");
    out.extend(
        header
            .get("snapshotTime")
            .long()
            .unwrap()
            .to_string()
            .into_bytes(),
    );
    out.extend_from_slice(b",\"lastUpdateTime\":");
    out.extend(
        header
            .get("lastUpdateTime")
            .long()
            .unwrap()
            .to_string()
            .into_bytes(),
    );
    out.push(b'}');
    assert_eq!(at, rest.len());
    out
}

fn name_text(name: &J) -> Vec<u8> {
    let text = serde_json::to_string(&name.text().unwrap()).unwrap();
    text.as_bytes()[1..text.len() - 1].to_vec()
}

fn raw(value: &J) -> Vec<u8> {
    match value {
        J::Num(n) => n.clone().into_bytes(),
        other => serde_json::to_vec(&other.value()).unwrap(),
    }
}
