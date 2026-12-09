use crate::element::{array, field, live, long, object, objects_in, owned, utf16_order};
use crate::response::ParsedResponse;
use crate::roster::{Str, slot_objects, write_file_atomically};
use crate::write::{Sink, text};
use std::io;
use std::path::{Path, PathBuf};

pub const DIAGNOSTIC_FILE: &str = "diagnostics/friend-fields.json";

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

fn sorted_keys(tape: &[u8], object: Option<usize>) -> Vec<Str> {
    let Some(object) = object else {
        return Vec::new();
    };
    let mut keys: Vec<Str> = live(tape, object).map(|e| owned(e.key)).collect();
    keys.sort_by(|a, b| utf16_order(a, b));
    keys
}

fn count(counts: &mut Vec<(Str, i32)>, key: Str) {
    match counts.iter_mut().find(|(k, _)| *k == key) {
        Some((_, n)) => *n = n.wrapping_add(1),
        None => counts.push((key, 1)),
    }
}

fn slots(tape: &[u8], row: usize) -> Vec<usize> {
    let mut out = slot_objects(tape, field(tape, row, b"userSvtLeaderHash"));
    out.extend(slot_objects(
        tape,
        field(tape, row, b"eventUserSvtLeaderHash"),
    ));
    out
}

pub(crate) fn extract(tape: &[u8], cache: Option<usize>, source: Source) -> Option<FriendFields> {
    let updated = object(tape, cache.and_then(|c| field(tape, c, b"updated")))?;
    let rows: Vec<usize> = match source {
        Source::FriendTop => array(tape, field(tape, updated, b"otherUserGame"))
            .map(|a| objects_in(tape, a).collect())
            .unwrap_or_default(),
        Source::Followers => {
            let followers = array(tape, field(tape, updated, b"userFollower"))?;
            objects_in(tape, followers)
                .flat_map(|f| {
                    array(tape, field(tape, f, b"followerInfo"))
                        .map(|i| objects_in(tape, i).collect::<Vec<_>>())
                        .unwrap_or_default()
                })
                .collect()
        }
    };
    let grand_rows: Vec<usize> = rows
        .iter()
        .flat_map(|&r| slot_objects(tape, field(tape, r, b"userSvtGrandHash")))
        .collect();
    let grand_script = grand_rows
        .first()
        .and_then(|&g| object(tape, field(tape, g, b"script")));
    let mut bond: Vec<(Str, i32)> = Vec::new();
    for &row in &grand_rows {
        let value = object(tape, field(tape, row, b"script"))
            .and_then(|s| long(tape, field(tape, s, b"equipTarget2SkillChange")));
        count(
            &mut bond,
            value.map_or_else(|| b"none".to_vec(), |v| v.to_string().into_bytes()),
        );
    }
    let mut grand_values: Vec<(Str, i32)> = vec![(b"0".to_vec(), 0), (b"1".to_vec(), 0)];
    for &row in &rows {
        for slot in slots(tape, row) {
            if let Some(v) = long(tape, field(tape, slot, b"grandSvt")) {
                count(&mut grand_values, v.to_string().into_bytes());
            }
        }
    }
    bond.sort_by(|a, b| utf16_order(&a.0, &b.0));
    grand_values.sort_by(|a, b| utf16_order(&a.0, &b.0));
    let first = rows.first().copied();
    Some(FriendFields {
        source,
        friend_fields: sorted_keys(tape, first),
        slot_fields: sorted_keys(tape, first.and_then(|r| slots(tape, r).first().copied())),
        grand_fields: sorted_keys(tape, grand_rows.first().copied()),
        grand_script_keys: sorted_keys(tape, grand_script),
        bond_effect_values: bond,
        grand_values,
    })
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
        sink.put(n.to_string().as_bytes());
    }
    sink.put(b"}");
}

impl FriendFields {
    pub fn to_bytes(&self, server: &[u8], now: i64) -> Vec<u8> {
        let mut out: Vec<u8> = Vec::new();
        out.put(b"{\"server\":");
        string(server, &mut out);
        out.put(b",\"source\":\"");
        out.put(self.source.name());
        out.put(b"\",\"time\":");
        out.put(now.to_string().as_bytes());
        names(b"friendFields", &self.friend_fields, &mut out);
        names(b"slotFields", &self.slot_fields, &mut out);
        names(b"grandFields", &self.grand_fields, &mut out);
        names(b"grandScriptKeys", &self.grand_script_keys, &mut out);
        counts(b"bondEffectValues", &self.bond_effect_values, &mut out);
        counts(b"grandValues", &self.grand_values, &mut out);
        out.put(b"}");
        out
    }
}

pub fn diagnostic_bytes(parsed: &ParsedResponse, server: &[u8], now: i64) -> Option<Vec<u8>> {
    parsed
        .friend_fields
        .as_deref()
        .map(|f| f.to_bytes(server, now))
}

pub fn diagnostic_path(capture_root: &Path) -> PathBuf {
    capture_root.join(DIAGNOSTIC_FILE)
}

pub fn write_diagnostic(capture_root: &Path, bytes: &[u8]) -> io::Result<()> {
    write_file_atomically(&diagnostic_path(capture_root), bytes)
}
