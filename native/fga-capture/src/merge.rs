use crate::canon::{self, Kind, Malformed};
use crate::fallible::{self, NoRoom};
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

impl From<NoRoom> for MergeFailure {
    fn from(_: NoRoom) -> MergeFailure {
        MergeFailure::OutOfMemory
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
    merge_indexed(
        previous,
        Indexing::Off,
        parsed,
        path,
        now,
        held_elsewhere,
        cap,
    )
    .0
}

#[derive(Clone, Copy, Debug)]
pub enum Indexing<'i> {
    Off,
    On(Option<&'i StateIndex>),
}

pub const INDEX_MIN_TEXT: usize = 64 * 1024;
pub const INDEX_SHARE: usize = 8;

#[derive(Debug)]
pub struct RowIndex {
    text: Text,
    starts: Vec<u32>,
    tags: Vec<u64>,
}

impl RowIndex {
    fn new(text: Text, rows: &[&[u8]], tags: Vec<u64>) -> Option<RowIndex> {
        let held = rows
            .len()
            .saturating_mul(std::mem::size_of::<u32>())
            .saturating_add(tags.capacity().saturating_mul(std::mem::size_of::<u64>()));
        if text.len() < INDEX_MIN_TEXT
            || tags.len() != rows.len()
            || held > text.len() / INDEX_SHARE
        {
            return None;
        }
        let mut starts = Vec::new();
        starts.try_reserve_exact(rows.len()).ok()?;
        let mut at = 1usize;
        for row in rows {
            starts.push(u32::try_from(at).ok()?);
            at = at.checked_add(row.len())?.checked_add(1)?;
        }
        if at != text.len() || text.first() != Some(&b'[') {
            return None;
        }
        Some(RowIndex { text, starts, tags })
    }

    fn rows<'t>(
        &self,
        text: &'t [u8],
        out: &mut Vec<&'t [u8]>,
        extra: usize,
    ) -> Result<(), MergeFailure> {
        fallible::reserve_exact(out, self.starts.len().saturating_add(extra))?;
        let close = text.len().saturating_sub(1);
        for (i, &start) in self.starts.iter().enumerate() {
            let end = match self.starts.get(i + 1) {
                Some(&next) => (next as usize).saturating_sub(1),
                None => close,
            };
            out.push(text.get(start as usize..end).ok_or(Malformed)?);
        }
        Ok(())
    }

    pub fn held_bytes(&self) -> usize {
        self.starts
            .capacity()
            .saturating_mul(std::mem::size_of::<u32>())
            .saturating_add(
                self.tags
                    .capacity()
                    .saturating_mul(std::mem::size_of::<u64>()),
            )
    }
}

#[derive(Debug, Default)]
pub struct StateIndex {
    tables: Vec<(Text, Arc<RowIndex>)>,
}

impl StateIndex {
    pub(crate) fn get(&self, name: &[u8], text: &Text) -> Option<&Arc<RowIndex>> {
        self.tables
            .iter()
            .find(|(n, index)| n.as_slice() == name && Arc::ptr_eq(&index.text, text))
            .map(|(_, index)| index)
    }

    pub fn tables(&self) -> usize {
        self.tables.len()
    }

    pub fn held_bytes(&self) -> usize {
        self.tables
            .iter()
            .map(|(_, index)| index.held_bytes())
            .fold(0usize, usize::saturating_add)
    }
}

pub fn merge_indexed(
    previous: Option<&Arc<AccountState>>,
    indexing: Indexing<'_>,
    parsed: &ParsedResponse,
    path: &str,
    now: i64,
    held_elsewhere: usize,
    cap: usize,
) -> (Merged, Option<StateIndex>) {
    let mut built: Vec<(Text, Arc<RowIndex>)> = Vec::new();
    let index = match indexing {
        Indexing::Off => None,
        Indexing::On(index) => index,
    };
    let on = matches!(indexing, Indexing::On(_));
    match reduce(previous, index, on, parsed, kind_of(path), now, &mut built) {
        Ok(Reduced::Same) => {
            let merged = Merged {
                result: if previous.is_some() {
                    Merge::Unchanged
                } else {
                    Merge::NoState
                },
                new_login: false,
            };
            let kept = previous.and_then(|state| carried(state, index, built));
            (merged, kept)
        }
        Ok(Reduced::New { state, login }) => {
            if state.table_bytes().saturating_add(held_elsewhere) > cap
                || !state.fits_read(ReadOptions::default())
            {
                return (
                    Merged {
                        result: Merge::Failure(MergeFailure::TooLarge),
                        new_login: false,
                    },
                    None,
                );
            }
            let kept = carried(&state, index, built);
            (
                Merged {
                    result: Merge::Changed(Arc::new(state)),
                    new_login: login,
                },
                kept,
            )
        }
        Err(failure) => (
            Merged {
                result: Merge::Failure(failure),
                new_login: false,
            },
            None,
        ),
    }
}

fn carried(
    state: &AccountState,
    old: Option<&StateIndex>,
    built: Vec<(Text, Arc<RowIndex>)>,
) -> Option<StateIndex> {
    let mut tables: Vec<(Text, Arc<RowIndex>)> = Vec::new();
    for (name, text) in state.tables() {
        let found = built
            .iter()
            .find(|(n, index)| n.as_slice() == name.as_slice() && Arc::ptr_eq(&index.text, text))
            .map(|(_, index)| index)
            .or_else(|| old.and_then(|o| o.get(name, text)));
        if let Some(index) = found {
            tables.try_reserve(1).ok()?;
            tables.push((name.clone(), index.clone()));
        }
    }
    (!tables.is_empty()).then_some(StateIndex { tables })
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

fn put(tables: &mut Vec<(Text, Text)>, name: &Text, rows: Text) -> Result<(), NoRoom> {
    match tables
        .iter_mut()
        .find(|(n, _)| n.as_slice() == name.as_slice())
    {
        Some(slot) => slot.1 = rows,
        None => fallible::push(tables, (name.clone(), rows))?,
    }
    Ok(())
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

#[allow(clippy::too_many_arguments)]
fn reduce(
    previous: Option<&Arc<AccountState>>,
    index: Option<&StateIndex>,
    indexing: bool,
    parsed: &ParsedResponse,
    kind: ApiKind,
    now: i64,
    built: &mut Vec<(Text, Arc<RowIndex>)>,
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
            fallible::copied(previous.tables())?,
            previous.login_response().clone(),
            previous.server_time().cloned(),
            previous.snapshot_time(),
        ),
        (false, None, _) => return Ok(Reduced::Same),
    };
    for (name, rows) in &sections.replaced {
        if !other_player(name) {
            put(&mut tables, name, rows.clone())?;
        }
    }
    for (name, rows) in &sections.updated {
        if other_player(name) {
            continue;
        }
        let existing = find(&tables, name).cloned();
        let known = existing
            .as_ref()
            .and_then(|text| index.and_then(|i| i.get(name, text)));
        let mut current: Vec<&[u8]> = Vec::new();
        match (existing.as_deref(), known) {
            (Some(text), Some(known)) => {
                let incoming = canon::items(rows)?.count();
                known.rows(text, &mut current, incoming)?
            }
            (Some(text), None) => {
                for row in canon::items(text)? {
                    fallible::push(&mut current, row?)?;
                }
            }
            (None, _) => {}
        }
        let keep = indexing
            && existing
                .as_ref()
                .is_some_and(|text| text.len() >= INDEX_MIN_TEXT);
        let tags = match known {
            Some(known) => Tags::Known(&known.tags),
            None if keep => Tags::Build,
            None => Tags::Skip,
        };
        let (changed, tags) = merge_updated_rows(name, &mut current, rows, tags)?;
        #[cfg(test)]
        tests::ROOM.with(|r| r.borrow_mut().push((current.len(), current.capacity())));
        let changed = changed || existing.is_none();
        if changed {
            let text: Text = Arc::new(join(&current)?);
            if let Some(index) = tags.and_then(|t| RowIndex::new(text.clone(), &current, t))
                && built.try_reserve(1).is_ok()
            {
                built.push((name.clone(), Arc::new(index)));
            }
            put(&mut tables, name, text)?;
        } else if let (Some(text), None, Some(tags)) = (existing.clone(), known, tags)
            && let Some(index) = RowIndex::new(text, &current, tags)
            && built.try_reserve(1).is_ok()
        {
            built.push((name.clone(), Arc::new(index)));
        }
    }
    for (name, rows) in &sections.deleted {
        if other_player(name) {
            continue;
        }
        let Some(existing) = find(&tables, name).cloned() else {
            continue;
        };
        let mut keys: HashSet<Vec<u8>> = HashSet::new();
        let mut buffer = Vec::new();
        for row in canon::items(rows)? {
            if row_key(name, row?, &mut buffer)? && !keys.contains(buffer.as_slice()) {
                fallible::set_room(&mut keys, 1)?;
                keys.insert(fallible::copied(&buffer)?);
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
                fallible::push(&mut kept, row)?;
            }
        }
        if kept.len() != rest {
            let text = join(&kept)?;
            put(&mut tables, name, Arc::new(text))?;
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

#[derive(Clone, Copy)]
enum Tags<'k> {
    Skip,
    Build,
    Known(&'k [u64]),
}

#[cfg(not(test))]
fn tag(key: &[u8]) -> u64 {
    mixed_tag(key)
}

#[cfg(test)]
fn tag(key: &[u8]) -> u64 {
    if tests::COLLIDE.with(std::cell::Cell::get) {
        1
    } else {
        mixed_tag(key)
    }
}

fn mixed_tag(key: &[u8]) -> u64 {
    let mut hash = key.len() as u64;
    for chunk in key.chunks(8) {
        let mut word = [0u8; 8];
        for (to, from) in word.iter_mut().zip(chunk) {
            *to = *from;
        }
        hash = (hash.rotate_left(5) ^ u64::from_le_bytes(word)).wrapping_mul(0x517c_c1b7_2722_0a95);
    }
    hash | 1
}

fn merge_updated_rows<'a>(
    table: &[u8],
    current: &mut Vec<&'a [u8]>,
    rows: &'a Text,
    tags: Tags<'_>,
) -> Result<(bool, Option<Vec<u64>>), MergeFailure> {
    let mut incoming: Vec<&'a [u8]> = Vec::new();
    for row in canon::items(rows)? {
        fallible::push(&mut incoming, row?)?;
    }
    if incoming.is_empty() {
        return Ok((false, None));
    }
    let mut first: HashMap<Vec<u8>, usize> = HashMap::new();
    let reserved = match tags {
        Tags::Known(_) => incoming.len(),
        Tags::Skip | Tags::Build => current.len().saturating_add(incoming.len()),
    };
    first
        .try_reserve(reserved)
        .map_err(|_| MergeFailure::OutOfMemory)?;
    let mut buffer = Vec::new();
    let mut wanted: HashSet<Vec<u8>> = HashSet::new();
    wanted
        .try_reserve(incoming.len())
        .map_err(|_| MergeFailure::OutOfMemory)?;
    for row in &incoming {
        if row_key(table, row, &mut buffer)? {
            wanted.insert(fallible::copied(&buffer)?);
        }
    }
    let mut out: Option<Vec<u64>> = None;
    match tags {
        Tags::Known(known) => {
            let mut sought: HashSet<u64> = HashSet::new();
            sought
                .try_reserve(wanted.len())
                .map_err(|_| MergeFailure::OutOfMemory)?;
            let mut mask = 0u64;
            for key in &wanted {
                let t = tag(key);
                sought.insert(t);
                mask |= 1 << (t >> 58);
            }
            for (i, &t) in known.iter().enumerate() {
                if t == 0 || mask & (1 << (t >> 58)) == 0 || !sought.contains(&t) {
                    continue;
                }
                let row = current.get(i).ok_or(Malformed)?;
                if row_key(table, row, &mut buffer)?
                    && wanted.contains(buffer.as_slice())
                    && !first.contains_key(buffer.as_slice())
                {
                    first.insert(fallible::copied(&buffer)?, i);
                }
            }
            let mut appended = Vec::new();
            if appended.try_reserve_exact(incoming.len()).is_ok() {
                out = Some(appended);
            }
        }
        Tags::Skip | Tags::Build => {
            if matches!(tags, Tags::Build) {
                let mut all = Vec::new();
                if all
                    .try_reserve_exact(current.len().saturating_add(incoming.len()))
                    .is_ok()
                {
                    out = Some(all);
                }
            }
            for (i, row) in current.iter().enumerate() {
                let keyed = row_key(table, row, &mut buffer)?;
                if let Some(all) = out.as_mut() {
                    all.push(if keyed { tag(&buffer) } else { 0 });
                }
                if keyed
                    && wanted.contains(buffer.as_slice())
                    && !first.contains_key(buffer.as_slice())
                {
                    first.insert(fallible::copied(&buffer)?, i);
                }
            }
        }
    }
    fallible::reserve_exact(current, incoming.len())?;
    let mut changed = false;
    for row in incoming {
        if !row_key(table, row, &mut buffer)? {
            continue;
        }
        match first.get(&buffer).copied() {
            None => {
                first.insert(fallible::copied(&buffer)?, current.len());
                current.push(row);
                if let Some(all) = out.as_mut() {
                    all.push(tag(&buffer));
                }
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
    if let (Tags::Known(known), true) = (tags, changed) {
        out = out.and_then(|appended| {
            let mut all = Vec::new();
            all.try_reserve_exact(known.len().saturating_add(appended.len()))
                .ok()?;
            all.extend_from_slice(known);
            all.extend_from_slice(&appended);
            Some(all)
        });
    } else if matches!(tags, Tags::Known(_)) {
        out = None;
    }
    Ok((changed, out))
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
    use std::cell::Cell;

    thread_local! {
        pub(super) static COLLIDE: Cell<bool> = const { Cell::new(false) };
        pub(super) static ROOM: std::cell::RefCell<Vec<(usize, usize)>> = const { std::cell::RefCell::new(Vec::new()) };
    }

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

    fn updated_rows_before<'a>(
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

    type Outcome = Result<(bool, Vec<Vec<u8>>), MergeFailure>;

    fn tags_of(table: &[u8], rows: &[&[u8]]) -> Option<Vec<u64>> {
        let mut buffer = Vec::new();
        rows.iter()
            .map(|row| match row_key(table, row, &mut buffer) {
                Ok(true) => Some(tag(&buffer)),
                Ok(false) => Some(0),
                Err(_) => None,
            })
            .collect()
    }

    fn owned(rows: &[&[u8]]) -> Vec<Vec<u8>> {
        rows.iter().map(|r| r.to_vec()).collect()
    }

    fn by_tags(table: &str, current: &[&str], rows: &Text, tags: Tags<'_>) -> Outcome {
        let mut list: Vec<&[u8]> = current.iter().map(|r| r.as_bytes()).collect();
        let (changed, out) = merge_updated_rows(table.as_bytes(), &mut list, rows, tags)?;
        let expected = match tags {
            Tags::Skip => None,
            Tags::Build => tags_of(table.as_bytes(), &list),
            Tags::Known(_) if changed => tags_of(table.as_bytes(), &list),
            Tags::Known(_) => None,
        };
        let incoming_empty = canon::items(rows).is_ok_and(|mut i| i.next().is_none());
        if incoming_empty {
            assert_eq!(out, None, "{table} {current:?}");
        } else {
            assert_eq!(out, expected, "{table} {current:?}");
        }
        Ok((changed, owned(&list)))
    }

    fn both(table: &str, current: &[&str], incoming: &str) -> (Outcome, Outcome) {
        let rows: Text = Arc::new(incoming.as_bytes().to_vec());
        let mut before_rows: Vec<&[u8]> = current.iter().map(|r| r.as_bytes()).collect();
        let mut whole_rows = before_rows.clone();
        let before = updated_rows_before(table.as_bytes(), &mut before_rows, &rows)
            .map(|changed| (changed, owned(&before_rows)));
        let whole = whole_table_key_map(table.as_bytes(), &mut whole_rows, &rows)
            .map(|changed| (changed, owned(&whole_rows)));
        let fast = by_tags(table, current, &rows, Tags::Skip);
        assert_eq!(fast, before, "skip {table} {current:?} {incoming}");
        assert_eq!(
            by_tags(table, current, &rows, Tags::Build),
            before,
            "build {table} {current:?} {incoming}"
        );
        let bytes: Vec<&[u8]> = current.iter().map(|r| r.as_bytes()).collect();
        if let Some(known) = tags_of(table.as_bytes(), &bytes) {
            assert_eq!(
                by_tags(table, current, &rows, Tags::Known(&known)),
                before,
                "known {table} {current:?} {incoming}"
            );
        }
        (fast, whole)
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
        for round in 0..20_000 {
            COLLIDE.with(|c| c.set(round % 3 == 0));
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
        COLLIDE.with(|c| c.set(false));
        assert!(
            changed > 2_000 && same > 2_000 && failed > 2_000,
            "{changed} {same} {failed}"
        );
    }

    fn pad(n: u64) -> String {
        format!("{:0>80}", n)
    }

    fn big_row(rng: &mut Rng, keys: u64) -> String {
        let key = rng.below(keys);
        let value = rng.below(5);
        match rng.below(20) {
            0 => format!(r#"{{"userId":1,"lv":{value},"pad":"{}"}}"#, pad(key)),
            1 => format!(
                r#"{{"userId":1,"id":"{key}","lv":{value},"pad":"{}"}}"#,
                pad(key)
            ),
            2 => format!(
                r#"{{"userId":1,"id":{key},"lv":{value},"pad":"é{}"}}"#,
                pad(key)
            ),
            _ => format!(
                r#"{{"userId":1,"id":{key},"lv":{value},"pad":"{}"}}"#,
                pad(key)
            ),
        }
    }

    fn update_row(rng: &mut Rng, keys: u64) -> String {
        match rng.below(30) {
            0 => r#"[1,{"id":3}]"#.to_owned(),
            1 => r#"{"lv":3}"#.to_owned(),
            2 => "7".to_owned(),
            _ => big_row(rng, keys + 40),
        }
    }

    fn rows_of(rows: &[String]) -> String {
        format!("[{}]", rows.join(","))
    }

    fn login_with(svt: &str) -> ParsedResponse {
        let body = format!(
            r#"{{"response":[{{"nid":"login","resCode":"00"}}],"cache":{{"replaced":{{"userGame":[{{"userId":1,"exp":1}}],"userSvt":{svt}}},"serverTime":1800000000}}}}"#
        );
        crate::parse_response("login/top", body.as_bytes(), None).unwrap()
    }

    fn response_with(rng: &mut Rng, keys: u64, last: &Option<String>) -> String {
        if let Some(last) = last
            && rng.below(6) == 0
        {
            return last.clone();
        }
        let mut sections = Vec::new();
        let updates: Vec<String> = (0..rng.below(7)).map(|_| update_row(rng, keys)).collect();
        sections.push(format!(
            r#""updated":{{"userSvt":{},"userGame":[{{"userId":1,"exp":{}}}]}}"#,
            rows_of(&updates),
            rng.below(3)
        ));
        if rng.below(8) == 0 {
            let gone: Vec<String> = (0..rng.below(3))
                .map(|_| format!(r#"{{"userId":1,"id":{}}}"#, rng.below(keys)))
                .collect();
            sections.push(format!(r#""deleted":{{"userSvt":{}}}"#, rows_of(&gone)));
        }
        if rng.below(25) == 0 {
            let fresh: Vec<String> = (0..700).map(|_| big_row(rng, keys)).collect();
            sections.push(format!(r#""replaced":{{"userSvt":{}}}"#, rows_of(&fresh)));
        }
        format!(r#"{{"cache":{{{}}}}}"#, sections.join(","))
    }

    #[test]
    fn a_carried_row_index_merges_every_response_as_the_plain_merge_does() {
        let mut rng = Rng(0x2545_F491_4F6C_DD1D);
        let (mut known, mut steps, mut changed) = (0, 0, 0);
        for sequence in 0..60 {
            COLLIDE.with(|c| c.set(sequence % 5 == 4));
            let keys = 200 + rng.below(800);
            let rows: Vec<String> = (0..700).map(|_| big_row(&mut rng, keys)).collect();
            let login = login_with(&rows_of(&rows));
            let first = merge(None, &login, "login/top", 1, 0);
            let Merge::Changed(start) = first.result else {
                panic!("the login did not make a state");
            };
            let mut plain = start.clone();
            let mut indexed = start;
            let mut index: Option<StateIndex> = None;
            let mut last = None;
            for step in 0..14 {
                let body = response_with(&mut rng, keys, &last);
                let parsed = crate::parse_response("home/top", body.as_bytes(), None).unwrap();
                last = Some(body);
                let svt = indexed.table(b"userSvt").cloned();
                if let (Some(text), Some(i)) = (svt.as_ref(), index.as_ref())
                    && i.get(b"userSvt", text).is_some()
                {
                    known += 1;
                }
                let now = 2 + step;
                let expected = merge(Some(&plain), &parsed, "home/top", now, 0);
                let (got, next) = merge_indexed(
                    Some(&indexed),
                    Indexing::On(index.as_ref()),
                    &parsed,
                    "home/top",
                    now,
                    0,
                    STATE_CAP,
                );
                assert_eq!(got, expected, "sequence {sequence} step {step}");
                steps += 1;
                match got.result {
                    Merge::Changed(state) => {
                        changed += 1;
                        plain = state.clone();
                        indexed = state;
                        index = next;
                    }
                    Merge::Unchanged => index = next,
                    Merge::Failure(_) | Merge::NoState => {}
                }
                if let Some(i) = index.as_ref() {
                    for (name, entry) in &i.tables {
                        let text = indexed.table(name).unwrap();
                        assert!(Arc::ptr_eq(&entry.text, text));
                        let mut split = Vec::new();
                        for row in canon::items(text).unwrap() {
                            split.push(row.unwrap());
                        }
                        let mut from_index = Vec::new();
                        entry.rows(text, &mut from_index, 0).unwrap();
                        assert_eq!(split, from_index);
                        assert_eq!(Some(entry.tags.clone()), tags_of(name, &split));
                        assert!(entry.held_bytes() <= text.len() / INDEX_SHARE);
                    }
                }
            }
        }
        COLLIDE.with(|c| c.set(false));
        assert!(known > 400 && changed > 400, "{known} {steps} {changed}");
    }

    #[test]
    fn an_index_of_another_text_is_never_used() {
        let mut rng = Rng(0x1234_5678_9ABC_DEF1);
        let rows: Vec<String> = (0..700).map(|_| big_row(&mut rng, 300)).collect();
        let Merge::Changed(a) = merge(None, &login_with(&rows_of(&rows)), "login/top", 1, 0).result
        else {
            panic!("no state");
        };
        let update = r#"{"cache":{"updated":{"userSvt":[{"userId":1,"id":5,"lv":9,"pad":"x"}]}}}"#;
        let parsed = crate::parse_response("home/top", update.as_bytes(), None).unwrap();
        let (got, index) = merge_indexed(
            Some(&a),
            Indexing::On(None),
            &parsed,
            "home/top",
            2,
            0,
            STATE_CAP,
        );
        let Merge::Changed(c) = got.result else {
            panic!("the update changed nothing");
        };
        let index = index.unwrap();
        assert!(
            index
                .get(b"userSvt", c.table(b"userSvt").unwrap())
                .is_some()
        );
        let mut other = rows.clone();
        other.rotate_left(350);
        let Merge::Changed(b) =
            merge(None, &login_with(&rows_of(&other)), "login/top", 1, 0).result
        else {
            panic!("no state");
        };
        let expected = merge(Some(&b), &parsed, "home/top", 2, 0);
        let (got, _) = merge_indexed(
            Some(&b),
            Indexing::On(Some(&index)),
            &parsed,
            "home/top",
            2,
            0,
            STATE_CAP,
        );
        assert_eq!(got, expected);
        let both: Vec<String> = (0..700)
            .map(|k| format!(r#"{{"id":{k},"itemId":{k},"num":1,"pad":"{}"}}"#, pad(k)))
            .collect();
        let shared: Text = Arc::new(rows_of(&both).into_bytes());
        let d = Arc::new(AccountState::new(
            vec![
                (Arc::new(b"userSvt".to_vec()), shared.clone()),
                (Arc::new(b"userItem".to_vec()), shared),
            ],
            Arc::new(b"[]".to_vec()),
            None,
            1,
            1,
        ));
        let same = format!(
            r#"{{"cache":{{"updated":{{"userSvt":[{{"id":5,"itemId":5,"num":1,"pad":"{}"}}]}}}}}}"#,
            pad(5)
        );
        let same = crate::parse_response("home/top", same.as_bytes(), None).unwrap();
        let (got, index) = merge_indexed(
            Some(&d),
            Indexing::On(None),
            &same,
            "home/top",
            2,
            0,
            STATE_CAP,
        );
        assert_eq!(got.result, Merge::Unchanged);
        let index = index.unwrap();
        assert_eq!(index.tables(), 1);
        assert!(
            index
                .get(b"userSvt", d.table(b"userSvt").unwrap())
                .is_some()
        );
        let item = r#"{"cache":{"updated":{"userItem":[{"id":9,"itemId":5,"num":3}]}}}"#;
        let item = crate::parse_response("home/top", item.as_bytes(), None).unwrap();
        let expected = merge(Some(&d), &item, "home/top", 3, 0);
        let (got, _) = merge_indexed(
            Some(&d),
            Indexing::On(Some(&index)),
            &item,
            "home/top",
            3,
            0,
            STATE_CAP,
        );
        assert_eq!(got, expected);
        let Merge::Changed(e) = expected.result else {
            panic!("the item update changed nothing");
        };
        assert_eq!(
            canon::items(e.table(b"userItem").unwrap()).unwrap().count(),
            both.len()
        );
    }

    #[test]
    fn a_merge_with_the_index_off_builds_none_and_matches_the_merge_with_it_on() {
        let mut rng = Rng(0x0F1E_2D3C_4B5A_6978);
        let rows: Vec<String> = (0..700).map(|_| big_row(&mut rng, 300)).collect();
        let Merge::Changed(a) = merge(None, &login_with(&rows_of(&rows)), "login/top", 1, 0).result
        else {
            panic!("no state");
        };
        assert!(a.table(b"userSvt").unwrap().len() >= INDEX_MIN_TEXT);
        let update = |svt: &str| {
            let body = format!(r#"{{"cache":{{"updated":{{"userSvt":[{svt}]}}}}}}"#);
            crate::parse_response("home/top", body.as_bytes(), None).unwrap()
        };
        let same = update(rows.get(3).unwrap());
        let changed = update(r#"{"userId":1,"id":5,"lv":9,"pad":"x"}"#);
        for (parsed, result) in [(&same, "unchanged"), (&changed, "changed")] {
            let (on, built) = merge_indexed(
                Some(&a),
                Indexing::On(None),
                parsed,
                "home/top",
                2,
                0,
                STATE_CAP,
            );
            assert!(built.is_some());
            let (off, none) =
                merge_indexed(Some(&a), Indexing::Off, parsed, "home/top", 2, 0, STATE_CAP);
            assert!(none.is_none());
            assert_eq!(off, on);
            assert_eq!(off, merge(Some(&a), parsed, "home/top", 2, 0));
            assert_eq!(
                matches!(off.result, Merge::Changed(_)),
                result == "changed",
                "{result}"
            );
        }
    }

    #[test]
    fn a_table_of_short_rows_gets_no_index_and_a_long_one_stays_within_its_share() {
        let short: Vec<String> = (0..20_000).map(|k| format!(r#"{{"id":{k}}}"#)).collect();
        let long: Vec<String> = (0..1_000)
            .map(|k| format!(r#"{{"userId":1,"id":{k},"lv":1,"pad":"{}"}}"#, pad(k)))
            .collect();
        let update = r#"{"cache":{"updated":{"userSvt":[{"id":5,"lv":2}]}}}"#;
        let parsed = crate::parse_response("home/top", update.as_bytes(), None).unwrap();
        for (rows, indexed) in [(short, false), (long, true)] {
            let Merge::Changed(state) =
                merge(None, &login_with(&rows_of(&rows)), "login/top", 1, 0).result
            else {
                panic!("no state");
            };
            let text = state.table(b"userSvt").unwrap().clone();
            assert!(text.len() >= INDEX_MIN_TEXT);
            let (got, index) = merge_indexed(
                Some(&state),
                Indexing::On(None),
                &parsed,
                "home/top",
                2,
                0,
                STATE_CAP,
            );
            assert!(matches!(got.result, Merge::Changed(_)));
            let held = index.as_ref().map_or(0, StateIndex::held_bytes);
            assert_eq!(held > 0, indexed);
            assert!(held <= text.len() / INDEX_SHARE);
        }
    }

    fn refused_one_by_one(work: impl Fn() -> Merged) -> usize {
        let (merged, count) = crate::fallible::inject::counted(None, &work);
        assert!(matches!(merged.result, Merge::Changed(_)), "{merged:?}");
        for k in 0..count {
            let (refused, _) = crate::fallible::inject::counted(Some(k), &work);
            assert_eq!(
                refused.result,
                Merge::Failure(MergeFailure::OutOfMemory),
                "allocation {k}"
            );
        }
        count
    }

    #[test]
    fn every_input_sized_allocation_of_a_merge_is_counted_and_a_refused_one_is_out_of_memory() {
        let rows: Vec<String> = (0..700)
            .map(|k| format!(r#"{{"userId":1,"id":{k},"lv":1,"pad":"{}"}}"#, pad(k)))
            .collect();
        let Merge::Changed(start) =
            merge(None, &login_with(&rows_of(&rows)), "login/top", 1, 0).result
        else {
            panic!("the login made no state");
        };
        let same = format!(
            r#"{{"cache":{{"updated":{{"userSvt":[{{"userId":1,"id":5,"lv":1,"pad":"{}"}}]}}}}}}"#,
            pad(5)
        );
        let same = crate::parse_response("home/top", same.as_bytes(), None).unwrap();
        let (kept, index) = merge_indexed(
            Some(&start),
            Indexing::On(None),
            &same,
            "home/top",
            2,
            0,
            STATE_CAP,
        );
        assert_eq!(kept.result, Merge::Unchanged);
        let index = index.unwrap();
        let body = r#"{"cache":{"updated":{"userSvt":[{"userId":1,"id":5,"lv":2},{"userId":1,"id":6,"lv":2},{"userId":1,"id":900,"lv":1}],"userItem":[{"userId":1,"itemId":100,"num":3},{"userId":1,"itemId":101,"num":1}]},"deleted":{"userSvt":[{"userId":1,"id":7},{"userId":1,"id":7},{"userId":1,"id":8}]}}}"#;
        let parsed = crate::parse_response("home/top", body.as_bytes(), None).unwrap();
        let counts = [
            refused_one_by_one(|| merge(Some(&start), &parsed, "home/top", 3, 0)),
            refused_one_by_one(|| {
                merge_indexed(
                    Some(&start),
                    Indexing::On(Some(&index)),
                    &parsed,
                    "home/top",
                    3,
                    0,
                    STATE_CAP,
                )
                .0
            }),
        ];
        assert_eq!(counts, [36, 28]);
    }

    #[test]
    fn an_indexed_merge_holds_its_rows_in_one_exact_block_and_never_doubles_it() {
        let rows: Vec<String> = (0..2_000)
            .map(|k| format!(r#"{{"userId":1,"id":{k},"lv":1,"pad":"{}"}}"#, pad(k)))
            .collect();
        let Merge::Changed(start) =
            merge(None, &login_with(&rows_of(&rows)), "login/top", 1, 0).result
        else {
            panic!("the login made no state");
        };
        let same = crate::parse_response(
            "home/top",
            format!(
                r#"{{"cache":{{"updated":{{"userSvt":[{{"userId":1,"id":5,"lv":1,"pad":"{}"}}]}}}}}}"#,
                pad(5)
            )
            .as_bytes(),
            None,
        )
        .unwrap();
        let (kept, index) = merge_indexed(
            Some(&start),
            Indexing::On(None),
            &same,
            "home/top",
            2,
            0,
            STATE_CAP,
        );
        assert_eq!(kept.result, Merge::Unchanged);
        let index = index.unwrap();
        for (incoming, appended) in [
            (r#"{"userId":1,"id":5,"lv":2,"exp":1}"#, 0),
            (
                r#"{"userId":1,"id":6,"lv":2,"exp":1},{"userId":1,"id":90000,"lv":1,"exp":1},{"userId":1,"id":7,"lv":3,"exp":1}"#,
                1,
            ),
        ] {
            let body = format!(r#"{{"cache":{{"updated":{{"userSvt":[{incoming}]}}}}}}"#);
            let parsed = crate::parse_response("home/top", body.as_bytes(), None).unwrap();
            ROOM.with(|r| r.borrow_mut().clear());
            let (merged, _) = merge_indexed(
                Some(&start),
                Indexing::On(Some(&index)),
                &parsed,
                "home/top",
                3,
                0,
                STATE_CAP,
            );
            assert!(matches!(merged.result, Merge::Changed(_)));
            let incoming_rows = canon::items(
                parsed
                    .sections
                    .as_ref()
                    .unwrap()
                    .updated
                    .first()
                    .unwrap()
                    .1
                    .as_slice(),
            )
            .unwrap()
            .count();
            let room = ROOM.with(|r| r.borrow().clone());
            let [(len, capacity)] = room.as_slice() else {
                panic!("{} merges of userSvt", room.len());
            };
            let (len, capacity) = (*len, *capacity);
            assert_eq!(len, rows.len() + appended);
            assert!(
                capacity <= rows.len() + incoming_rows,
                "{capacity} for {len} rows and {incoming_rows} incoming"
            );
        }
    }
}
