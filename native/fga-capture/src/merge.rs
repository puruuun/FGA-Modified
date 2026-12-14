use crate::canon::{self, Kind, Malformed};
use crate::response::{ParsedResponse, Text};
use crate::state::{AccountState, ReadOptions, STATE_CAP};
use crate::view::OTHER_PLAYER_TABLES;
use std::collections::{HashMap, HashSet};
use std::sync::Arc;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ApiKind {
    Account,
    Login,
    Game,
}

const ACCOUNT_PREFIXES: [&str; 3] = ["NMAccount", "NetmarbleService", "NetmarbleUserDataService"];

pub fn kind_of(path: &str) -> ApiKind {
    let account = ACCOUNT_PREFIXES.iter().any(|prefix| {
        path.get(..prefix.len())
            .is_some_and(|head| head.eq_ignore_ascii_case(prefix))
    });
    if account {
        ApiKind::Account
    } else if path == "login/top" {
        ApiKind::Login
    } else {
        ApiKind::Game
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum MergeFailure {
    Malformed,
    TooLarge,
    OutOfMemory,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Merge {
    Failure(MergeFailure),
    NoState,
    Unchanged,
    Changed(Arc<AccountState>),
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Merged {
    pub result: Merge,
    pub new_login: bool,
}

impl From<Malformed> for MergeFailure {
    fn from(_: Malformed) -> MergeFailure {
        MergeFailure::Malformed
    }
}

pub fn merge(
    previous: Option<&Arc<AccountState>>,
    parsed: &ParsedResponse,
    path: &str,
    now: i64,
    held_elsewhere: usize,
) -> Merged {
    merge_capped(previous, parsed, path, now, held_elsewhere, STATE_CAP)
}

pub fn merge_capped(
    previous: Option<&Arc<AccountState>>,
    parsed: &ParsedResponse,
    path: &str,
    now: i64,
    held_elsewhere: usize,
    cap: usize,
) -> Merged {
    match reduce(previous, parsed, kind_of(path), now) {
        Ok(Reduced::Same) => Merged {
            result: if previous.is_some() {
                Merge::Unchanged
            } else {
                Merge::NoState
            },
            new_login: false,
        },
        Ok(Reduced::New { state, login }) => {
            if state.table_bytes().saturating_add(held_elsewhere) > cap
                || !state.fits_read(ReadOptions::default())
            {
                return Merged {
                    result: Merge::Failure(MergeFailure::TooLarge),
                    new_login: false,
                };
            }
            Merged {
                result: Merge::Changed(Arc::new(state)),
                new_login: login,
            }
        }
        Err(failure) => Merged {
            result: Merge::Failure(failure),
            new_login: false,
        },
    }
}

enum Reduced {
    Same,
    New { state: AccountState, login: bool },
}

fn find<'a>(list: &'a [(Text, Text)], name: &[u8]) -> Option<&'a Text> {
    list.iter()
        .find(|(n, _)| n.as_slice() == name)
        .map(|(_, t)| t)
}

fn put(tables: &mut Vec<(Text, Text)>, name: &Text, rows: Text) {
    match tables
        .iter_mut()
        .find(|(n, _)| n.as_slice() == name.as_slice())
    {
        Some(slot) => slot.1 = rows,
        None => tables.push((name.clone(), rows)),
    }
}

fn other_player(name: &[u8]) -> bool {
    OTHER_PLAYER_TABLES.contains(&name)
}

fn is_login_success(response: Option<&Text>) -> Result<bool, Malformed> {
    let Some(response) = response else {
        return Ok(false);
    };
    if canon::kind(response) != Kind::Array {
        return Ok(false);
    }
    for row in canon::items(response)? {
        let row = row?;
        if canon::kind(row) != Kind::Object {
            continue;
        }
        let nid = primitive_content(canon::member(row, b"nid")?)?;
        if nid.as_deref() != Some(b"login".as_slice()) {
            continue;
        }
        let code = primitive_content(canon::member(row, b"resCode")?)?;
        if code.as_deref() == Some(b"00".as_slice()) {
            return Ok(true);
        }
    }
    Ok(false)
}

fn primitive_content(
    value: Option<&[u8]>,
) -> Result<Option<std::borrow::Cow<'_, [u8]>>, Malformed> {
    match value {
        None => Ok(None),
        Some(v) => match canon::kind(v) {
            Kind::Object | Kind::Array => Err(Malformed),
            _ => Ok(canon::content(v)),
        },
    }
}

fn has_object_row(rows: Option<&Text>) -> Result<bool, Malformed> {
    let Some(rows) = rows else {
        return Ok(false);
    };
    for row in canon::items(rows)? {
        if canon::kind(row?) == Kind::Object {
            return Ok(true);
        }
    }
    Ok(false)
}

fn same_tables(a: &[(Text, Text)], b: &[(Text, Text)]) -> bool {
    a.len() == b.len()
        && a.iter().all(|(name, rows)| {
            find(b, name).is_some_and(|other| Arc::ptr_eq(rows, other) || rows == other)
        })
}

fn same_time(a: Option<&Text>, b: Option<&Text>) -> Result<bool, Malformed> {
    match (a, b) {
        (None, None) => Ok(true),
        (Some(x), Some(y)) => canon::equal(x, y),
        _ => Ok(false),
    }
}

fn reduce(
    previous: Option<&Arc<AccountState>>,
    parsed: &ParsedResponse,
    kind: ApiKind,
    now: i64,
) -> Result<Reduced, MergeFailure> {
    let Some(sections) = parsed.sections.as_ref() else {
        return Ok(Reduced::Same);
    };
    if kind == ApiKind::Account {
        return Ok(Reduced::Same);
    }
    let response = if kind == ApiKind::Login {
        parsed.response_text.as_ref()
    } else {
        None
    };
    let login = kind == ApiKind::Login && is_login_success(response)?;
    if login && !has_object_row(find(&sections.replaced, b"userGame"))? {
        return Ok(Reduced::Same);
    }
    let (mut tables, login_response, base_time, snapshot) = match (login, previous, response) {
        (true, _, Some(response)) => (Vec::new(), response.clone(), None, now),
        (true, _, None) => return Err(MergeFailure::Malformed),
        (false, Some(previous), _) => (
            previous.tables().to_vec(),
            previous.login_response().clone(),
            previous.server_time().cloned(),
            previous.snapshot_time(),
        ),
        (false, None, _) => return Ok(Reduced::Same),
    };
    for (name, rows) in &sections.replaced {
        if !other_player(name) {
            put(&mut tables, name, rows.clone());
        }
    }
    for (name, rows) in &sections.updated {
        if other_player(name) {
            continue;
        }
        let existing = find(&tables, name).cloned();
        let mut current: Vec<&[u8]> = Vec::new();
        if let Some(existing) = existing.as_deref() {
            for row in canon::items(existing)? {
                current.push(row?);
            }
        }
        let changed = merge_updated_rows(name, &mut current, rows)? || existing.is_none();
        if changed {
            let text = join(&current)?;
            put(&mut tables, name, Arc::new(text));
        }
    }
    for (name, rows) in &sections.deleted {
        if other_player(name) {
            continue;
        }
        let Some(existing) = find(&tables, name).cloned() else {
            continue;
        };
        let mut keys = std::collections::HashSet::new();
        let mut buffer = Vec::new();
        for row in canon::items(rows)? {
            if row_key(name, row?, &mut buffer)? {
                keys.insert(buffer.clone());
            }
        }
        if keys.is_empty() {
            continue;
        }
        let mut rest = 0usize;
        let mut kept: Vec<&[u8]> = Vec::new();
        for row in canon::items(&existing)? {
            let row = row?;
            rest += 1;
            if !(row_key(name, row, &mut buffer)? && keys.contains(&buffer)) {
                kept.push(row);
            }
        }
        if kept.len() != rest {
            let text = join(&kept)?;
            put(&mut tables, name, Arc::new(text));
        }
    }
    let time = sections.server_time.clone().or(base_time.clone());
    if !login
        && let Some(previous) = previous
        && same_tables(&tables, previous.tables())
        && same_time(time.as_ref(), base_time.as_ref())?
    {
        return Ok(Reduced::Same);
    }
    Ok(Reduced::New {
        state: AccountState::new(tables, login_response, time, snapshot, now),
        login,
    })
}

fn join(rows: &[&[u8]]) -> Result<Vec<u8>, MergeFailure> {
    let size = rows
        .iter()
        .map(|r| r.len())
        .fold(2usize.saturating_add(rows.len()), usize::saturating_add);
    let mut out = Vec::new();
    out.try_reserve_exact(size)
        .map_err(|_| MergeFailure::OutOfMemory)?;
    out.push(b'[');
    for (i, row) in rows.iter().enumerate() {
        if i > 0 {
            out.push(b',');
        }
        out.extend_from_slice(row);
    }
    out.push(b']');
    Ok(out)
}

fn merge_updated_rows<'a>(
    table: &[u8],
    current: &mut Vec<&'a [u8]>,
    rows: &'a Text,
) -> Result<bool, MergeFailure> {
    let mut incoming: Vec<&'a [u8]> = Vec::new();
    for row in canon::items(rows)? {
        incoming.push(row?);
    }
    if incoming.is_empty() {
        return Ok(false);
    }
    let mut first: HashMap<Vec<u8>, usize> = HashMap::new();
    first
        .try_reserve(current.len().saturating_add(incoming.len()))
        .map_err(|_| MergeFailure::OutOfMemory)?;
    let mut buffer = Vec::new();
    let mut wanted: HashSet<Vec<u8>> = HashSet::new();
    wanted
        .try_reserve(incoming.len())
        .map_err(|_| MergeFailure::OutOfMemory)?;
    for row in &incoming {
        if row_key(table, row, &mut buffer)? {
            wanted.insert(buffer.clone());
        }
    }
    for (i, row) in current.iter().enumerate() {
        if row_key(table, row, &mut buffer)?
            && wanted.contains(buffer.as_slice())
            && !first.contains_key(buffer.as_slice())
        {
            first.insert(buffer.clone(), i);
        }
    }
    let mut changed = false;
    for row in incoming {
        if !row_key(table, row, &mut buffer)? {
            continue;
        }
        match first.get(&buffer).copied() {
            None => {
                first.insert(buffer.clone(), current.len());
                current.push(row);
                changed = true;
            }
            Some(index) => {
                let slot = current.get_mut(index).ok_or(Malformed)?;
                if !canon::equal(slot, row)? {
                    *slot = row;
                    changed = true;
                }
            }
        }
    }
    Ok(changed)
}

fn fixed_field(table: &[u8]) -> Option<&'static [u8]> {
    Some(match table {
        b"userGame" | b"tblUserGame" | b"userLogin" => b"userId",
        b"userItem" => b"itemId",
        b"userSvtCollection" | b"userSvtCoin" | b"userSvtVoicePlayed" => b"svtId",
        b"userSvtAppendPassiveSkillLv" => b"userSvtId",
        b"userQuest" | b"userQuestInfo" => b"questId",
        b"userEvent" => b"eventId",
        b"userCommandCodeCollection" => b"commandCodeId",
        _ => return None,
    })
}

fn push_part(out: &mut Vec<u8>, bytes: &[u8]) {
    out.extend_from_slice(&(bytes.len() as u64).to_le_bytes());
    out.extend_from_slice(bytes);
}

fn push_field(out: &mut Vec<u8>, field: &[u8], value: Option<&[u8]>) -> Result<bool, Malformed> {
    let Some(value) = value else {
        return Ok(false);
    };
    let Some(content) = canon::content(value) else {
        return Ok(false);
    };
    push_part(out, field);
    push_part(out, &content);
    Ok(true)
}

pub(crate) fn row_key(table: &[u8], row: &[u8], out: &mut Vec<u8>) -> Result<bool, Malformed> {
    out.clear();
    if canon::kind(row) != Kind::Object {
        return Ok(false);
    }
    if let Some(field) = fixed_field(table) {
        return push_field(out, field, canon::member(row, field)?);
    }
    let mut id: Option<&[u8]> = None;
    let mut has_id = false;
    let mut suffixed: Vec<(&[u8], &[u8])> = Vec::new();
    for entry in canon::members(row)? {
        let (key, value) = entry?;
        if key == b"id" {
            has_id = true;
            id = Some(value);
            break;
        }
        if key.ends_with(b"Id") && key != b"userId" {
            suffixed.push((key, value));
        }
    }
    if has_id {
        return push_field(out, b"id", id);
    }
    if suffixed.is_empty() {
        return Ok(false);
    }
    suffixed.sort_by(|a, b| canon::utf16_cmp(&canon::unescape(a.0), &canon::unescape(b.0)));
    for (field, value) in suffixed {
        if !push_field(out, field, Some(value))? {
            out.clear();
            return Ok(false);
        }
    }
    Ok(true)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn key(table: &str, row: &str) -> Option<Vec<u8>> {
        let mut out = Vec::new();
        row_key(table.as_bytes(), row.as_bytes(), &mut out)
            .unwrap()
            .then_some(out)
    }

    #[test]
    fn row_keys_follow_the_kotlin_rules() {
        assert_eq!(
            key("userItem", r#"{"itemId":1}"#),
            key("userItem", r#"{"itemId":"1"}"#)
        );
        assert_eq!(key("userItem", r#"{"num":1}"#), None);
        assert_eq!(key("userItem", r#"{"itemId":null}"#), None);
        assert_eq!(key("userItem", r#"{"itemId":[1]}"#), None);
        assert_eq!(key("userSvt", r#"{"id":null,"svtId":1}"#), None);
        assert!(key("userSvt", r#"{"userId":1,"id":5}"#).is_some());
        assert_eq!(
            key("other", r#"{"bId":1,"aId":2,"userId":3}"#),
            key("other", r#"{"aId":2,"bId":1}"#)
        );
        assert_eq!(key("other", r#"{"userId":3}"#), None);
        assert_eq!(key("other", "[1]"), None);
    }

    #[test]
    fn kinds_match_capture_names_classify() {
        assert_eq!(kind_of("login/top"), ApiKind::Login);
        assert_eq!(kind_of("nmaccount/x"), ApiKind::Account);
        assert_eq!(kind_of("NetmarbleServiceX"), ApiKind::Account);
        assert_eq!(kind_of("home/top"), ApiKind::Game);
    }

    fn whole_table_key_map<'a>(
        table: &[u8],
        current: &mut Vec<&'a [u8]>,
        rows: &'a Text,
    ) -> Result<bool, MergeFailure> {
        let mut incoming: Vec<&'a [u8]> = Vec::new();
        for row in canon::items(rows)? {
            incoming.push(row?);
        }
        if incoming.is_empty() {
            return Ok(false);
        }
        let mut first: HashMap<Vec<u8>, usize> = HashMap::new();
        first
            .try_reserve(current.len().saturating_add(incoming.len()))
            .map_err(|_| MergeFailure::OutOfMemory)?;
        let mut buffer = Vec::new();
        for (i, row) in current.iter().enumerate() {
            if row_key(table, row, &mut buffer)? {
                first.entry(buffer.clone()).or_insert(i);
            }
        }
        let mut changed = false;
        for row in incoming {
            if !row_key(table, row, &mut buffer)? {
                continue;
            }
            match first.get(&buffer).copied() {
                None => {
                    first.insert(buffer.clone(), current.len());
                    current.push(row);
                    changed = true;
                }
                Some(index) => {
                    let slot = current.get_mut(index).ok_or(Malformed)?;
                    if !canon::equal(slot, row)? {
                        *slot = row;
                        changed = true;
                    }
                }
            }
        }
        Ok(changed)
    }

    type Outcome = Result<(bool, Vec<Vec<u8>>), MergeFailure>;

    fn both(table: &str, current: &[&str], incoming: &str) -> (Outcome, Outcome) {
        let rows: Text = Arc::new(incoming.as_bytes().to_vec());
        let mut fast_rows: Vec<&[u8]> = current.iter().map(|r| r.as_bytes()).collect();
        let mut whole_rows = fast_rows.clone();
        let fast = merge_updated_rows(table.as_bytes(), &mut fast_rows, &rows);
        let whole = whole_table_key_map(table.as_bytes(), &mut whole_rows, &rows);
        let owned = |rows: Vec<&[u8]>| rows.iter().map(|r| r.to_vec()).collect();
        (
            fast.map(|changed| (changed, owned(fast_rows))),
            whole.map(|changed| (changed, owned(whole_rows))),
        )
    }

    #[test]
    fn the_first_current_row_with_a_key_takes_the_update_and_later_twins_stay() {
        let (fast, whole) = both(
            "userSvt",
            &[
                r#"{"id":1,"lv":1}"#,
                r#"{"id":2,"lv":1}"#,
                r#"{"id":1,"lv":2}"#,
            ],
            r#"[{"id":1,"lv":9},{"id":3,"lv":1},{"id":3,"lv":4}]"#,
        );
        assert_eq!(fast, whole);
        let (changed, rows) = fast.unwrap();
        assert!(changed);
        let text: Vec<String> = rows
            .into_iter()
            .map(|r| String::from_utf8(r).unwrap())
            .collect();
        assert_eq!(
            text,
            [
                r#"{"id":1,"lv":9}"#,
                r#"{"id":2,"lv":1}"#,
                r#"{"id":1,"lv":2}"#,
                r#"{"id":3,"lv":4}"#
            ]
        );
    }

    #[test]
    fn a_malformed_current_row_fails_the_merge_even_when_no_update_names_it() {
        for incoming in [r#"[{"id":7}]"#, r#"[{"lv":7}]"#, "[1]"] {
            let (fast, whole) = both("userSvt", &[r#"{"id":1}"#, r#"{"a"}"#], incoming);
            assert_eq!(fast, Err(MergeFailure::Malformed), "{incoming}");
            assert_eq!(fast, whole, "{incoming}");
        }
    }

    #[test]
    fn an_empty_update_leaves_even_a_malformed_table_alone() {
        let (fast, whole) = both("userSvt", &[r#"{"a"}"#], "[]");
        assert_eq!(fast, Ok((false, vec![br#"{"a"}"#.to_vec()])));
        assert_eq!(fast, whole);
    }

    struct Rng(u64);

    impl Rng {
        fn next(&mut self) -> u64 {
            self.0 ^= self.0 << 13;
            self.0 ^= self.0 >> 7;
            self.0 ^= self.0 << 17;
            self.0
        }

        fn below(&mut self, n: u64) -> u64 {
            self.next() % n
        }
    }

    fn random_row(rng: &mut Rng, table: &str) -> String {
        let key = rng.below(6);
        let value = rng.below(3);
        let quoted = rng.below(4) == 0;
        let id = if quoted {
            format!("\"{key}\"")
        } else {
            key.to_string()
        };
        match rng.below(14) {
            0 => r#"{"lv":1}"#.to_owned(),
            1 => r#"{"a"}"#.to_owned(),
            2 => "[1]".to_owned(),
            3 => "7".to_owned(),
            4 => format!(r#"{{"id":null,"lv":{value}}}"#),
            5 => format!(r#"{{"id":[{key}],"lv":{value}}}"#),
            6 => format!(r#"{{"userId":1,"bId":{value},"aId":{id}}}"#),
            7 => format!(r#"{{"aId":{id},"bId":{value},"lv":1}}"#),
            8 => format!(r#"{{"lv":{value},"{}":{id}}}"#, fixed_or_id(table)),
            _ => format!(
                r#"{{"userId":1,"{}":{id},"lv":{value}}}"#,
                fixed_or_id(table)
            ),
        }
    }

    fn fixed_or_id(table: &str) -> &'static str {
        match fixed_field(table.as_bytes()) {
            Some(b"itemId") => "itemId",
            Some(b"userId") => "userId",
            Some(b"questId") => "questId",
            _ => "id",
        }
    }

    #[test]
    fn the_updated_rows_merge_matches_the_whole_table_key_map_on_random_tables() {
        let mut rng = Rng(0x9E37_79B9_7F4A_7C15);
        let tables = ["userSvt", "userItem", "userGame", "userQuest", "other"];
        let (mut changed, mut failed, mut same) = (0, 0, 0);
        for _ in 0..20_000 {
            let table = tables.get(rng.below(tables.len() as u64) as usize).unwrap();
            let current: Vec<String> = (0..rng.below(9))
                .map(|_| random_row(&mut rng, table))
                .collect();
            let incoming: Vec<String> = (0..rng.below(5))
                .map(|_| random_row(&mut rng, table))
                .collect();
            let incoming = format!("[{}]", incoming.join(","));
            let current: Vec<&str> = current.iter().map(String::as_str).collect();
            let (fast, whole) = both(table, &current, &incoming);
            assert_eq!(fast, whole, "{table} {current:?} {incoming}");
            match fast {
                Ok((true, _)) => changed += 1,
                Ok((false, _)) => same += 1,
                Err(_) => failed += 1,
            }
        }
        assert!(
            changed > 2_000 && same > 2_000 && failed > 2_000,
            "{changed} {same} {failed}"
        );
    }
}
