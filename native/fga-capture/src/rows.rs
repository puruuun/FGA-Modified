use crate::canon::{self, Kind, Malformed};
use crate::element;
use crate::response::Text;
use crate::state::AccountState;

pub(crate) fn object(item: &[u8]) -> Option<&[u8]> {
    (canon::kind(item) == Kind::Object).then_some(item)
}

pub(crate) fn first_item(rows: &[u8]) -> Result<Option<&[u8]>, Malformed> {
    canon::items(rows)?.next().transpose()
}

pub(crate) fn first_object(rows: &[u8]) -> Result<Option<&[u8]>, Malformed> {
    for item in canon::items(rows)? {
        if let Some(row) = object(item?) {
            return Ok(Some(row));
        }
    }
    Ok(None)
}

pub(crate) fn last_item(rows: &[u8]) -> Result<Option<&[u8]>, Malformed> {
    let mut last = None;
    for item in canon::items(rows)? {
        last = Some(item?);
    }
    Ok(last)
}

pub(crate) fn single_item(rows: &[u8]) -> Result<Option<&[u8]>, Malformed> {
    let mut items = canon::items(rows)?;
    let Some(first) = items.next().transpose()? else {
        return Ok(None);
    };
    match items.next() {
        None => Ok(Some(first)),
        Some(next) => {
            next?;
            Ok(None)
        }
    }
}

pub(crate) fn number(value: Option<&[u8]>) -> Option<i64> {
    value
        .and_then(canon::content)
        .and_then(|c| canon::long_or_null(&c))
}

pub(crate) fn is_true(value: Option<&[u8]>) -> bool {
    value
        .and_then(canon::content)
        .is_some_and(|c| c.eq_ignore_ascii_case(b"true"))
}

pub(crate) fn fields<'t, const N: usize>(
    object: &'t [u8],
    names: &[&[u8]; N],
) -> Result<[Option<&'t [u8]>; N], Malformed> {
    let mut out = [None; N];
    for member in canon::members(object)? {
        let (key, value) = member?;
        if let Some(i) = names.iter().position(|n| *n == key)
            && let Some(slot) = out.get_mut(i)
        {
            *slot = Some(value);
        }
    }
    Ok(out)
}

pub(crate) fn field(object: &[u8], name: &[u8]) -> Result<Option<i64>, Malformed> {
    Ok(number(canon::member(object, name)?))
}

pub(crate) fn table<'s>(state: Option<&'s AccountState>, name: &[u8]) -> Option<&'s [u8]> {
    state.and_then(|s| s.table(name)).map(|t| t.as_slice())
}

pub(crate) fn find<'a>(list: &'a [(Text, Text)], name: &[u8]) -> Option<&'a [u8]> {
    list.iter()
        .find(|(n, _)| n.as_slice() == name)
        .map(|(_, t)| t.as_slice())
}

pub(crate) fn tape_long(tape: &[u8], object: usize, key: &[u8]) -> Option<i64> {
    element::long(tape, element::field(tape, object, key))
}

pub(crate) fn tape_true(tape: &[u8], object: usize, key: &[u8]) -> bool {
    element::content(tape, element::field(tape, object, key))
        .is_some_and(|c| c.eq_ignore_ascii_case(b"true"))
}
