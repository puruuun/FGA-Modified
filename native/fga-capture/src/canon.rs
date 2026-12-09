use crate::budget::Budget;
use std::borrow::Cow;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Malformed;

#[derive(Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Object,
    Array,
    Str,
    Null,
    Literal,
}

pub fn kind(value: &[u8]) -> Kind {
    match value.first() {
        Some(b'{') => Kind::Object,
        Some(b'[') => Kind::Array,
        Some(b'"') => Kind::Str,
        _ if value == b"null" => Kind::Null,
        _ => Kind::Literal,
    }
}

fn string_end(text: &[u8], open: usize) -> Result<usize, Malformed> {
    let mut at = open + 1;
    loop {
        let rest = text.get(at..).ok_or(Malformed)?;
        let offset = rest
            .iter()
            .position(|&b| b == b'"' || b == b'\\')
            .ok_or(Malformed)?;
        at += offset;
        if text.get(at) == Some(&b'"') {
            return Ok(at + 1);
        }
        at += 2;
    }
}

pub fn value_end(text: &[u8], at: usize) -> Result<usize, Malformed> {
    match text.get(at) {
        Some(b'"') => string_end(text, at),
        Some(b'{' | b'[') => {
            let mut depth = 0usize;
            let mut i = at;
            loop {
                let rest = text.get(i..).ok_or(Malformed)?;
                let offset = rest
                    .iter()
                    .position(|&b| matches!(b, b'"' | b'{' | b'[' | b'}' | b']'))
                    .ok_or(Malformed)?;
                i += offset;
                match text.get(i) {
                    Some(b'"') => i = string_end(text, i)?,
                    Some(b'{' | b'[') => {
                        depth += 1;
                        i += 1;
                    }
                    _ => {
                        depth = depth.checked_sub(1).ok_or(Malformed)?;
                        i += 1;
                        if depth == 0 {
                            return Ok(i);
                        }
                    }
                }
            }
        }
        Some(_) => {
            let rest = text.get(at..).ok_or(Malformed)?;
            let len = rest
                .iter()
                .position(|&b| matches!(b, b',' | b']' | b'}' | b':'))
                .unwrap_or(rest.len());
            if len == 0 {
                return Err(Malformed);
            }
            Ok(at + len)
        }
        None => Err(Malformed),
    }
}

pub struct Items<'t> {
    text: &'t [u8],
    at: usize,
    end: usize,
    failed: bool,
}

impl<'t> Iterator for Items<'t> {
    type Item = Result<&'t [u8], Malformed>;

    fn next(&mut self) -> Option<Self::Item> {
        if self.failed || self.at >= self.end {
            return None;
        }
        let result = value_end(self.text, self.at).and_then(|stop| {
            let item = self.text.get(self.at..stop).ok_or(Malformed)?;
            match self.text.get(stop) {
                Some(b',') => self.at = stop + 1,
                Some(b']') if stop == self.end => self.at = stop,
                _ => return Err(Malformed),
            }
            Ok(item)
        });
        if result.is_err() {
            self.failed = true;
        }
        Some(result)
    }
}

pub fn items(array: &[u8]) -> Result<Items<'_>, Malformed> {
    if array.first() != Some(&b'[') || array.last() != Some(&b']') || array.len() < 2 {
        return Err(Malformed);
    }
    Ok(Items {
        text: array,
        at: 1,
        end: array.len() - 1,
        failed: false,
    })
}

pub struct Members<'t> {
    text: &'t [u8],
    at: usize,
    end: usize,
    failed: bool,
}

impl<'t> Iterator for Members<'t> {
    type Item = Result<(&'t [u8], &'t [u8]), Malformed>;

    fn next(&mut self) -> Option<Self::Item> {
        if self.failed || self.at >= self.end {
            return None;
        }
        let result = (|| {
            if self.text.get(self.at) != Some(&b'"') {
                return Err(Malformed);
            }
            let key_stop = string_end(self.text, self.at)?;
            let key = self.text.get(self.at + 1..key_stop - 1).ok_or(Malformed)?;
            if self.text.get(key_stop) != Some(&b':') {
                return Err(Malformed);
            }
            let start = key_stop + 1;
            let stop = value_end(self.text, start)?;
            let value = self.text.get(start..stop).ok_or(Malformed)?;
            match self.text.get(stop) {
                Some(b',') => self.at = stop + 1,
                Some(b'}') if stop == self.end => self.at = stop,
                _ => return Err(Malformed),
            }
            Ok((key, value))
        })();
        if result.is_err() {
            self.failed = true;
        }
        Some(result)
    }
}

pub fn members(object: &[u8]) -> Result<Members<'_>, Malformed> {
    if object.first() != Some(&b'{') || object.last() != Some(&b'}') || object.len() < 2 {
        return Err(Malformed);
    }
    Ok(Members {
        text: object,
        at: 1,
        end: object.len() - 1,
        failed: false,
    })
}

pub fn member<'t>(object: &'t [u8], key: &[u8]) -> Result<Option<&'t [u8]>, Malformed> {
    for entry in members(object)? {
        let (k, v) = entry?;
        if k == key {
            return Ok(Some(v));
        }
    }
    Ok(None)
}

pub fn unescape(escaped: &[u8]) -> Cow<'_, [u8]> {
    if !escaped.contains(&b'\\') {
        return Cow::Borrowed(escaped);
    }
    let mut out = Vec::with_capacity(escaped.len());
    let mut i = 0;
    while let Some(&b) = escaped.get(i) {
        if b != b'\\' {
            out.push(b);
            i += 1;
            continue;
        }
        match escaped.get(i + 1) {
            Some(b'b') => out.push(0x08),
            Some(b't') => out.push(0x09),
            Some(b'n') => out.push(0x0A),
            Some(b'f') => out.push(0x0C),
            Some(b'r') => out.push(0x0D),
            Some(b'u') => {
                let hex = escaped.get(i + 2..i + 6).unwrap_or_default();
                let code = std::str::from_utf8(hex)
                    .ok()
                    .and_then(|h| u32::from_str_radix(h, 16).ok())
                    .and_then(char::from_u32)
                    .unwrap_or('\u{FFFD}');
                let mut buf = [0u8; 4];
                out.extend_from_slice(code.encode_utf8(&mut buf).as_bytes());
                i += 6;
                continue;
            }
            Some(&other) => out.push(other),
            None => {}
        }
        i += 2;
    }
    Cow::Owned(out)
}

pub fn content(value: &[u8]) -> Option<Cow<'_, [u8]>> {
    match kind(value) {
        Kind::Object | Kind::Array | Kind::Null => None,
        Kind::Str => Some(unescape(value.get(1..value.len().saturating_sub(1))?)),
        Kind::Literal => Some(Cow::Borrowed(value)),
    }
}

pub fn equal(a: &[u8], b: &[u8]) -> Result<bool, Malformed> {
    if a == b {
        return Ok(true);
    }
    match (kind(a), kind(b)) {
        (Kind::Object, Kind::Object) => {
            let mut left: Vec<(&[u8], &[u8])> = Vec::new();
            for entry in members(a)? {
                left.push(entry?);
            }
            let mut count = 0usize;
            for entry in members(b)? {
                let (key, value) = entry?;
                count += 1;
                match left.iter().find(|(k, _)| *k == key) {
                    Some((_, other)) => {
                        if !equal(other, value)? {
                            return Ok(false);
                        }
                    }
                    None => return Ok(false),
                }
            }
            Ok(count == left.len())
        }
        (Kind::Array, Kind::Array) => {
            let mut left = items(a)?;
            let mut right = items(b)?;
            loop {
                match (left.next(), right.next()) {
                    (None, None) => return Ok(true),
                    (Some(x), Some(y)) => {
                        if !equal(x?, y?)? {
                            return Ok(false);
                        }
                    }
                    _ => return Ok(false),
                }
            }
        }
        _ => Ok(false),
    }
}

fn token_breaks(c: u8) -> bool {
    matches!(
        c,
        0x00..=0x20 | b'"' | b',' | b':' | b'{' | b'}' | b'[' | b']' | b'\\'
    )
}

fn is_ws(c: u8) -> bool {
    matches!(c, b' ' | b'\n' | b'\r' | b'\t')
}

fn numeric_literal(source: &[u8], from: usize) -> Option<(i64, usize)> {
    let mut current = from;
    while source.get(current).copied().is_some_and(is_ws) {
        current += 1;
    }
    if current >= source.len() {
        return None;
    }
    let quoted = source.get(current) == Some(&b'"');
    if quoted {
        current += 1;
        if current == source.len() {
            return None;
        }
    }
    let mut accumulator: i64 = 0;
    let mut exponent: i64 = 0;
    let mut negative = false;
    let mut exponent_positive = false;
    let mut has_exponent = false;
    let start = current;
    while let Some(&ch) = source.get(current) {
        if (ch == b'e' || ch == b'E') && !has_exponent {
            if current == start {
                return None;
            }
            exponent_positive = true;
            has_exponent = true;
            current += 1;
            continue;
        }
        if ch == b'-' && has_exponent {
            if current == start {
                return None;
            }
            exponent_positive = false;
            current += 1;
            continue;
        }
        if ch == b'+' && has_exponent {
            if current == start {
                return None;
            }
            exponent_positive = true;
            current += 1;
            continue;
        }
        if ch == b'-' {
            if current != start {
                return None;
            }
            negative = true;
            current += 1;
            continue;
        }
        if token_breaks(ch) {
            break;
        }
        current += 1;
        if !ch.is_ascii_digit() {
            return None;
        }
        let digit = i64::from(ch - b'0');
        if has_exponent {
            exponent = exponent.wrapping_mul(10).wrapping_add(digit);
            continue;
        }
        accumulator = accumulator.wrapping_mul(10).wrapping_sub(digit);
        if accumulator > 0 {
            return None;
        }
    }
    if start == current || (negative && start == current - 1) {
        return None;
    }
    if quoted {
        if source.get(current) != Some(&b'"') {
            return None;
        }
        current += 1;
    }
    if has_exponent {
        let power = if exponent_positive {
            10f64.powf(exponent as f64)
        } else {
            10f64.powf(-(exponent as f64))
        };
        let double = accumulator as f64 * power;
        if double > i64::MAX as f64 || double < i64::MIN as f64 {
            return None;
        }
        if double.floor() != double {
            return None;
        }
        accumulator = double as i64;
    }
    let value = if negative {
        accumulator
    } else if accumulator != i64::MIN {
        -accumulator
    } else {
        return None;
    };
    Some((value, current))
}

pub fn long_or_null(content: &[u8]) -> Option<i64> {
    let (value, mut at) = numeric_literal(content, 0)?;
    while content.get(at).copied().is_some_and(is_ws) {
        at += 1;
    }
    (at == content.len()).then_some(value)
}

pub fn element_long(element: &[u8]) -> Option<i64> {
    match element.first() {
        Some(b'{' | b'[') | None => None,
        Some(_) => {
            let (value, at) = numeric_literal(element, 0)?;
            (at == element.len()).then_some(value)
        }
    }
}

pub const FAST_DEPTH: usize = 300;

fn canonical_string(text: &[u8], open: usize) -> Option<usize> {
    let mut at = open + 1;
    let mut ascii = true;
    loop {
        let rest = text.get(at..)?;
        let offset = rest
            .iter()
            .position(|&b| b == b'"' || b == b'\\' || !(0x20..0x80).contains(&b))?;
        at += offset;
        match text.get(at).copied()? {
            b'"' => break,
            b'\\' => match text.get(at + 1).copied()? {
                b'"' | b'\\' | b'b' | b't' | b'n' | b'f' | b'r' => at += 2,
                b'u' => {
                    let hex = text.get(at + 2..at + 6)?;
                    if hex.get(..2) != Some(b"00".as_slice()) {
                        return None;
                    }
                    let digit = |c: u8| match c {
                        b'0'..=b'9' => Some(c - b'0'),
                        b'a'..=b'f' => Some(c - b'a' + 10),
                        _ => None,
                    };
                    let value = digit(*hex.get(2)?)? * 16 + digit(*hex.get(3)?)?;
                    if value >= 0x20 || matches!(value, 0x08 | 0x09 | 0x0A | 0x0C | 0x0D) {
                        return None;
                    }
                    at += 6;
                }
                _ => return None,
            },
            b if b >= 0x80 => {
                ascii = false;
                at += 1;
            }
            _ => return None,
        }
    }
    if !ascii {
        std::str::from_utf8(text.get(open + 1..at)?).ok()?;
    }
    Some(at + 1)
}

struct Open {
    object: bool,
    keys: usize,
}

pub fn canonical(text: &[u8], budget: &Budget) -> bool {
    canonical_value(text, budget) == Some(text.len())
}

#[inline]
fn room<T>(budget: &Budget, list: &mut Vec<T>) -> Option<()> {
    if list.len() == list.capacity() {
        return grow(budget, list);
    }
    Some(())
}

#[cold]
#[inline(never)]
fn grow<T>(budget: &Budget, list: &mut Vec<T>) -> Option<()> {
    budget.reserve_exact(list, list.len().max(4)).ok()
}

fn distinct<'t>(keys: &[&'t [u8]], template: &mut Vec<&'t [u8]>, budget: &Budget) -> Option<bool> {
    if keys == template.as_slice() {
        return Some(true);
    }
    let mut sorted: Vec<&[u8]> = Vec::new();
    budget.reserve_exact(&mut sorted, keys.len()).ok()?;
    sorted.extend_from_slice(keys);
    sorted.sort_unstable();
    let repeated = sorted.windows(2).any(|w| w.first() == w.get(1));
    budget.free(sorted);
    if repeated {
        return Some(false);
    }
    template.clear();
    budget.reserve_exact(template, keys.len()).ok()?;
    template.extend_from_slice(keys);
    Some(true)
}

fn key<'t>(text: &'t [u8], at: usize, keys: &mut Vec<&'t [u8]>, budget: &Budget) -> Option<usize> {
    if text.get(at) != Some(&b'"') {
        return None;
    }
    let stop = canonical_string(text, at)?;
    room(budget, keys)?;
    keys.push(text.get(at + 1..stop - 1)?);
    if text.get(stop) != Some(&b':') {
        return None;
    }
    Some(stop + 1)
}

fn canonical_value(text: &[u8], budget: &Budget) -> Option<usize> {
    let mut stack: Vec<Open> = Vec::new();
    let mut keys: Vec<&[u8]> = Vec::new();
    let mut templates: Vec<Vec<&[u8]>> = Vec::new();
    let mut at = 0usize;
    'value: loop {
        match scalar(text, at)? {
            Some(end) => at = end,
            None => {
                if stack.len() >= FAST_DEPTH {
                    return None;
                }
                let object = text.get(at) == Some(&b'{');
                at += 1;
                room(budget, &mut stack)?;
                stack.push(Open {
                    object,
                    keys: keys.len(),
                });
                let close = if object { b'}' } else { b']' };
                if text.get(at) != Some(&close) {
                    if object {
                        at = key(text, at, &mut keys, budget)?;
                    }
                    continue 'value;
                }
            }
        }
        loop {
            let Some(top) = stack.last() else {
                return Some(at);
            };
            let object = top.object;
            let close = if object { b'}' } else { b']' };
            match text.get(at).copied()? {
                b',' => {
                    at += 1;
                    if object {
                        at = key(text, at, &mut keys, budget)?;
                    }
                    continue 'value;
                }
                c if c == close => {
                    at += 1;
                    let depth = stack.len();
                    let open = stack.pop()?;
                    if open.object {
                        if templates.len() < depth {
                            let more = depth - templates.len();
                            budget.reserve_exact(&mut templates, more).ok()?;
                            templates.resize_with(depth, Vec::new);
                        }
                        let own = keys.get(open.keys..)?;
                        if !distinct(own, templates.get_mut(depth - 1)?, budget)? {
                            return None;
                        }
                        keys.truncate(open.keys);
                    }
                }
                _ => return None,
            }
        }
    }
}

fn scalar(text: &[u8], at: usize) -> Option<Option<usize>> {
    match text.get(at).copied()? {
        b'{' | b'[' => Some(None),
        b'"' => Some(Some(canonical_string(text, at)?)),
        _ => {
            let rest = text.get(at..)?;
            let len = rest
                .iter()
                .position(|&b| matches!(b, b',' | b']' | b'}'))
                .unwrap_or(rest.len());
            let literal = rest.get(..len)?;
            if literal.is_empty()
                || literal.iter().any(|&b| {
                    b <= 0x20 || b >= 0x7F || matches!(b, b'"' | b'\\' | b'{' | b'[' | b':')
                })
            {
                return None;
            }
            Some(Some(at + len))
        }
    }
}

pub fn utf16_cmp(a: &[u8], b: &[u8]) -> std::cmp::Ordering {
    let a = String::from_utf8_lossy(a);
    let b = String::from_utf8_lossy(b);
    a.encode_utf16().cmp(b.encode_utf16())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_canonical_check_counts_the_template_it_keeps() {
        let keys = 1_000;
        let object = |prefix: char| {
            let members: Vec<String> = (0..keys).map(|i| format!(r#""{prefix}{i}":0"#)).collect();
            format!("{{{}}}", members.join(","))
        };
        let text = format!("[{},{}]", object('a'), object('b'));
        let budget = Budget::new(usize::MAX);
        assert!(canonical(text.as_bytes(), &budget));
        assert!(budget.peak() >= 3 * keys * std::mem::size_of::<&[u8]>());
    }

    #[test]
    fn the_canonical_check_counts_the_keys_it_holds_and_stops_at_its_budget() {
        let keys = 4096;
        let mut text = String::from("{");
        for i in 0..keys {
            if i > 0 {
                text.push(',');
            }
            text.push_str("\"k");
            text.push_str(&i.to_string());
            text.push_str("\":0");
        }
        text.push('}');
        let text = text.into_bytes();
        let full = Budget::new(usize::MAX);
        assert!(canonical(&text, &full));
        let need = full.peak();
        assert!(
            need >= 2 * keys * std::mem::size_of::<&[u8]>(),
            "need {need}"
        );
        assert!(canonical(&text, &Budget::new(need)));
        let short = Budget::new(need - 1);
        assert!(!canonical(&text, &short));
        assert!(short.peak() < need);
        let repeated = br#"{"a":1,"b":2,"a":3}"#;
        assert!(!canonical(repeated, &Budget::new(usize::MAX)));
    }

    #[test]
    fn long_or_null_follows_the_kotlinx_numeric_lexer() {
        assert_eq!(long_or_null(b"5"), Some(5));
        assert_eq!(long_or_null(b"-5"), Some(-5));
        assert_eq!(long_or_null(b"+5"), None);
        assert_eq!(long_or_null(b" 5"), Some(5));
        assert_eq!(long_or_null(b"5 "), Some(5));
        assert_eq!(long_or_null(b"1e1"), Some(10));
        assert_eq!(long_or_null(b"5.0"), None);
        assert_eq!(long_or_null(b"0x10"), None);
        assert_eq!(long_or_null(b""), None);
        assert_eq!(long_or_null(b"null"), None);
        assert_eq!(long_or_null(b"9223372036854775807"), Some(i64::MAX));
        assert_eq!(long_or_null(b"9223372036854775808"), None);
        assert_eq!(long_or_null(b"-9223372036854775808"), Some(i64::MIN));
        assert_eq!(long_or_null(b"\"5\""), Some(5));
        assert_eq!(long_or_null(b"15e-1"), None);
        assert_eq!(long_or_null(b"1e"), Some(1));
    }

    #[test]
    fn element_long_reads_a_quoted_or_bare_number_without_spaces() {
        assert_eq!(element_long(b"12"), Some(12));
        assert_eq!(element_long(b"\"12\""), Some(12));
        assert_eq!(element_long(b"\" 12\""), None);
        assert_eq!(element_long(b"\"12 \""), None);
        assert_eq!(element_long(b"null"), None);
        assert_eq!(element_long(b"[1]"), None);
    }

    #[test]
    fn structural_equality_ignores_key_order_only() {
        assert_eq!(equal(br#"{"a":1,"b":2}"#, br#"{"b":2,"a":1}"#), Ok(true));
        assert_eq!(equal(br#"{"a":1}"#, br#"{"a":1.0}"#), Ok(false));
        assert_eq!(equal(br#"{"a":1}"#, br#"{"a":"1"}"#), Ok(false));
        assert_eq!(equal(br#"[1,2]"#, br#"[2,1]"#), Ok(false));
        assert_eq!(
            equal(br#"{"a":{"x":1,"y":2}}"#, br#"{"a":{"y":2,"x":1}}"#),
            Ok(true)
        );
        assert_eq!(equal(br#"{"a":1}"#, br#"{"a":1,"b":2}"#), Ok(false));
    }

    #[test]
    fn members_and_items_walk_canonical_text() {
        let object = br#"{"a":"x,}\"","b":[1,{"c":"]"}],"d":null}"#;
        let found: Vec<_> = members(object).unwrap().map(Result::unwrap).collect();
        assert_eq!(found.len(), 3);
        assert_eq!(
            found.get(1).map(|f| f.1),
            Some(br#"[1,{"c":"]"}]"#.as_slice())
        );
        let array = br#"[1,"a",{"b":2},[3]]"#;
        assert_eq!(items(array).unwrap().count(), 4);
        assert_eq!(items(b"[]").unwrap().count(), 0);
        assert!(items(b"[1,").is_err());
    }
}
