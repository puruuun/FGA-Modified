use crate::fallible::{reserve, set_room};
use crate::lexer::scan_scalar;
use crate::response::Text;
use std::collections::HashSet;
use std::sync::Arc;

const MAX_ROWS: usize = 65_536;

fn row_id(mut rest: &[u8]) -> Option<(i64, &[u8], &[u8])> {
    rest = rest.strip_prefix(b"{")?;
    let mut id = None;
    loop {
        let field = scan_scalar(rest, true)?;
        rest = rest.get(field.len..)?;
        if field.key? == b"svtId" {
            if id.is_some() || field.string || field.value.starts_with(b"+") {
                return None;
            }
            let digits = field.value.strip_prefix(b"-").unwrap_or(field.value);
            if digits.len() > 1 && digits.starts_with(b"0") {
                return None;
            }
            let value = std::str::from_utf8(field.value).ok()?.parse::<i64>().ok()?;
            id = Some((value, field.value));
        }
        if !field.comma {
            break;
        }
    }
    let (value, bytes) = id?;
    Some((value, bytes, rest.strip_prefix(b"}")?))
}

pub(super) fn project(data: &[u8]) -> Option<Text> {
    let mut rest = data.strip_prefix(b"[")?.strip_suffix(b"]")?;
    let mut seen = HashSet::new();
    let mut out = Vec::new();
    let mut count = 0;
    loop {
        count += 1;
        if count > MAX_ROWS {
            return None;
        }
        let (id, bytes, next) = row_id(rest)?;
        set_room(&mut seen, 1).ok()?;
        if seen.insert(id) {
            let prefix = br#"{"svtId":"#;
            reserve(&mut out, prefix.len() + bytes.len() + 3).ok()?;
            out.push(if out.is_empty() { b'[' } else { b',' });
            out.extend_from_slice(prefix);
            out.extend_from_slice(bytes);
            out.push(b'}');
        }
        if next.is_empty() {
            break;
        }
        rest = next.strip_prefix(b",")?;
    }
    out.push(b']');
    (out.len() < data.len()).then(|| Arc::new(out))
}

#[cfg(test)]
mod tests;
