use crate::element::{array, field, live, long, object, objects_in, utf16_order};
use crate::meter::{Meter, Metered, arc_heap, vec_heap};
use crate::response::ParsedResponse;
use crate::roster::{Str, slot_objects, write_file_atomically};
use crate::write::{Count, Sink, text};
use std::collections::HashMap;
use std::io;
use std::path::{Path, PathBuf};

pub const DIAGNOSTIC_FILE: &str = "diagnostics/friend-fields.json";

pub const DIAGNOSTIC_LIMIT: usize = crate::MAX_OUTPUT;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Source {
    FriendTop,
    Followers,
}

impl Source {
    fn name(self) -> &'static [u8] {
        match self {
            Source::FriendTop => b"friendTop",
            Source::Followers => b"followers",
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FriendFields {
    pub source: Source,
    pub friend_fields: Vec<Str>,
    pub slot_fields: Vec<Str>,
    pub grand_fields: Vec<Str>,
    pub grand_script_keys: Vec<Str>,
    pub bond_effect_values: Vec<(Str, i32)>,
    pub grand_values: Vec<(Str, i32)>,
}

fn sorted_keys(m: &mut Meter, tape: &[u8], object: Option<usize>) -> Metered<Vec<Str>> {
    let mut keys: Vec<Str> = Vec::new();
    let Some(object) = object else {
        return Ok(keys);
    };
    for entry in live(tape, object) {
        let key = m.copy(entry.key)?;
        m.push(&mut keys, key)?;
    }
    keys.sort_unstable_by(|a, b| utf16_order(a, b));
    Ok(keys)
}

fn count(m: &mut Meter, counts: &mut HashMap<Str, i32>, key: &[u8]) -> Metered<()> {
    if let Some(n) = counts.get_mut(key) {
        *n = n.wrapping_add(1);
        return Ok(());
    }
    m.map_room(counts)?;
    let key = m.copy(key)?;
    counts.insert(key, 1);
    Ok(())
}

fn decimal(value: i64) -> ([u8; 20], usize) {
    let mut buffer = [0u8; 20];
    let mut at = buffer.len();
    let mut rest = value.unsigned_abs();
    loop {
        at -= 1;
        if let Some(digit) = buffer.get_mut(at) {
            *digit = b'0' + (rest % 10) as u8;
        }
        rest /= 10;
        if rest == 0 {
            break;
        }
    }
    if value < 0 {
        at -= 1;
        if let Some(sign) = buffer.get_mut(at) {
            *sign = b'-';
        }
    }
    (buffer, at)
}

fn sorted_counts(m: &mut Meter, counts: HashMap<Str, i32>) -> Metered<Vec<(Str, i32)>> {
    let mut out = m.exact(counts.len())?;
    out.extend(counts);
    out.sort_unstable_by(|a, b| utf16_order(&a.0, &b.0));
    Ok(out)
}

fn slots(m: &mut Meter, tape: &[u8], row: usize) -> Metered<Vec<usize>> {
    let mut out = slot_objects(m, tape, field(tape, row, b"userSvtLeaderHash"))?;
    for s in slot_objects(m, tape, field(tape, row, b"eventUserSvtLeaderHash"))? {
        m.push(&mut out, s)?;
    }
    Ok(out)
}

pub(crate) fn extract(
    tape: &[u8],
    cache: Option<usize>,
    source: Source,
    limit: usize,
) -> Option<FriendFields> {
    let mut meter = Meter::new(limit);
    read(&mut meter, tape, cache, source).ok().flatten()
}

fn read(
    m: &mut Meter,
    tape: &[u8],
    cache: Option<usize>,
    source: Source,
) -> Metered<Option<FriendFields>> {
    let Some(updated) = object(tape, cache.and_then(|c| field(tape, c, b"updated"))) else {
        return Ok(None);
    };
    let mut rows: Vec<usize> = Vec::new();
    match source {
        Source::FriendTop => {
            if let Some(list) = array(tape, field(tape, updated, b"otherUserGame")) {
                for row in objects_in(tape, list) {
                    m.push(&mut rows, row)?;
                }
            }
        }
        Source::Followers => {
            let Some(followers) = array(tape, field(tape, updated, b"userFollower")) else {
                return Ok(None);
            };
            for f in objects_in(tape, followers) {
                if let Some(infos) = array(tape, field(tape, f, b"followerInfo")) {
                    for info in objects_in(tape, infos) {
                        m.push(&mut rows, info)?;
                    }
                }
            }
        }
    }
    let mut grand_rows: Vec<usize> = Vec::new();
    for &r in &rows {
        for g in slot_objects(m, tape, field(tape, r, b"userSvtGrandHash"))? {
            m.push(&mut grand_rows, g)?;
        }
    }
    let grand_script = grand_rows
        .first()
        .and_then(|&g| object(tape, field(tape, g, b"script")));
    let mut bond: HashMap<Str, i32> = HashMap::new();
    for &row in &grand_rows {
        let value = object(tape, field(tape, row, b"script"))
            .and_then(|s| long(tape, field(tape, s, b"equipTarget2SkillChange")));
        match value {
            Some(v) => {
                let (digits, at) = decimal(v);
                count(m, &mut bond, digits.get(at..).unwrap_or_default())?;
            }
            None => count(m, &mut bond, b"none")?,
        }
    }
    let mut grand_values: HashMap<Str, i32> = HashMap::new();
    m.map_room(&mut grand_values)?;
    grand_values.insert(m.copy(b"0")?, 0);
    grand_values.insert(m.copy(b"1")?, 0);
    for &row in &rows {
        for slot in slots(m, tape, row)? {
            if let Some(v) = long(tape, field(tape, slot, b"grandSvt")) {
                let (digits, at) = decimal(v);
                count(m, &mut grand_values, digits.get(at..).unwrap_or_default())?;
            }
        }
    }
    let first = rows.first().copied();
    let first_slot = match first {
        Some(r) => slots(m, tape, r)?.first().copied(),
        None => None,
    };
    Ok(Some(FriendFields {
        source,
        friend_fields: sorted_keys(m, tape, first)?,
        slot_fields: sorted_keys(m, tape, first_slot)?,
        grand_fields: sorted_keys(m, tape, grand_rows.first().copied())?,
        grand_script_keys: sorted_keys(m, tape, grand_script)?,
        bond_effect_values: sorted_counts(m, bond)?,
        grand_values: sorted_counts(m, grand_values)?,
    }))
}

impl FriendFields {
    pub fn held_bytes(&self) -> usize {
        let names = |list: &Vec<Str>| {
            vec_heap(list).saturating_add(list.iter().map(vec_heap).fold(0, usize::saturating_add))
        };
        let counts = |list: &Vec<(Str, i32)>| {
            vec_heap(list).saturating_add(
                list.iter()
                    .map(|(k, _)| vec_heap(k))
                    .fold(0, usize::saturating_add),
            )
        };
        arc_heap::<FriendFields>()
            .saturating_add(names(&self.friend_fields))
            .saturating_add(names(&self.slot_fields))
            .saturating_add(names(&self.grand_fields))
            .saturating_add(names(&self.grand_script_keys))
            .saturating_add(counts(&self.bond_effect_values))
            .saturating_add(counts(&self.grand_values))
    }
}

fn string<S: Sink>(bytes: &[u8], sink: &mut S) {
    sink.put(b"\"");
    text(bytes, sink);
    sink.put(b"\"");
}

fn names<S: Sink>(key: &[u8], list: &[Str], sink: &mut S) {
    sink.put(b",\"");
    sink.put(key);
    sink.put(b"\":[");
    for (i, name) in list.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        string(name, sink);
    }
    sink.put(b"]");
}

fn counts<S: Sink>(key: &[u8], list: &[(Str, i32)], sink: &mut S) {
    sink.put(b",\"");
    sink.put(key);
    sink.put(b"\":{");
    for (i, (name, n)) in list.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        string(name, sink);
        sink.put(b":");
        number(i64::from(*n), sink);
    }
    sink.put(b"}");
}

fn number<S: Sink>(value: i64, sink: &mut S) {
    let (digits, at) = decimal(value);
    sink.put(digits.get(at..).unwrap_or_default());
}

impl FriendFields {
    fn write_to<S: Sink>(&self, server: &[u8], now: i64, out: &mut S) {
        out.put(b"{\"server\":");
        string(server, out);
        out.put(b",\"source\":\"");
        out.put(self.source.name());
        out.put(b"\",\"time\":");
        number(now, out);
        names(b"friendFields", &self.friend_fields, out);
        names(b"slotFields", &self.slot_fields, out);
        names(b"grandFields", &self.grand_fields, out);
        names(b"grandScriptKeys", &self.grand_script_keys, out);
        counts(b"bondEffectValues", &self.bond_effect_values, out);
        counts(b"grandValues", &self.grand_values, out);
        out.put(b"}");
    }

    pub fn to_bytes(&self, server: &[u8], now: i64) -> Option<Vec<u8>> {
        self.to_bytes_within(server, now, DIAGNOSTIC_LIMIT)
    }

    pub fn to_bytes_within(&self, server: &[u8], now: i64, limit: usize) -> Option<Vec<u8>> {
        let mut count = Count(0);
        self.write_to(server, now, &mut count);
        let size = usize::try_from(count.0)
            .ok()
            .filter(|&size| size <= limit)?;
        let mut out: Vec<u8> = Vec::new();
        out.try_reserve_exact(size).ok()?;
        self.write_to(server, now, &mut out);
        Some(out)
    }
}

pub fn diagnostic_bytes(parsed: &ParsedResponse, server: &[u8], now: i64) -> Option<Vec<u8>> {
    parsed
        .friend_fields
        .as_deref()
        .and_then(|f| f.to_bytes(server, now))
}

pub fn diagnostic_path(capture_root: &Path) -> PathBuf {
    capture_root.join(DIAGNOSTIC_FILE)
}

pub fn write_diagnostic(capture_root: &Path, bytes: &[u8]) -> io::Result<()> {
    write_file_atomically(&diagnostic_path(capture_root), bytes)
}
