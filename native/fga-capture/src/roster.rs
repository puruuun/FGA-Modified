use crate::budget::Budget;
use crate::element::{
    array, content, field, is_blank, is_primitive, live, long, object, objects_in,
};
use crate::meter::{Meter, Metered, Over, arc_heap, set_heap, vec_heap};
use crate::response::ParsedResponse;
use crate::state::{Fault, READ_LIMIT, READ_MEMORY, STATE_CAP, file_bytes, file_tape, temp_path};
use crate::store::{ARR, LIT, OBJ, STR, key_end};
use crate::write::{Count, Sink, items, occurrences, tag, text as escaped};
use std::collections::{HashMap, HashSet};
use std::io::{self, Read, Write};
use std::path::Path;
use std::sync::Arc;

pub const ROSTER_FILE: &str = "friends.json";

pub type Str = Vec<u8>;

const NO_APPENDS: [Option<i32>; 5] = [None; 5];

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FriendSlot {
    pub deck_id: i64,
    pub class_id: i32,
    pub svt_id: i64,
    pub lv: i32,
    pub np: i32,
    pub skills: Vec<i32>,
    pub appends: Vec<Option<i32>>,
    pub ce_id: i64,
    pub ce_limit_count: i32,
    pub ce_lv: i32,
    pub ce2_id: Option<i64>,
    pub ce2_limit_count: Option<i32>,
    pub ce2_lv: Option<i32>,
    pub updated_at: i64,
    pub grand: bool,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct FriendCe {
    pub id: i64,
    pub limit_count: i32,
    pub lv: i32,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum BondEffect {
    NpCharge,
    Base,
    #[default]
    None,
}

impl BondEffect {
    fn name(self) -> &'static [u8] {
        match self {
            BondEffect::NpCharge => b"NpCharge",
            BondEffect::Base => b"Base",
            BondEffect::None => b"None",
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FriendGrandSlot {
    pub seat: i32,
    pub svt_id: i64,
    pub lv: i32,
    pub np: i32,
    pub skills: Vec<i32>,
    pub appends: Vec<Option<i32>>,
    pub ce1: FriendCe,
    pub ce3: FriendCe,
    pub bond_ce_id: Option<i64>,
    pub bond_effect: BondEffect,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Friend {
    pub user_id: Str,
    pub name: Str,
    pub lv: i32,
    pub friend_code: Option<Str>,
    pub main_deck_ids: Vec<i64>,
    pub event_deck_ids: Vec<i64>,
    pub last_login: i64,
    pub slots: Vec<FriendSlot>,
    pub grand_slots: Vec<FriendGrandSlot>,
}

impl Friend {
    fn new(user_id: Str) -> Friend {
        Friend {
            user_id,
            name: Vec::new(),
            lv: 0,
            friend_code: None,
            main_deck_ids: Vec::new(),
            event_deck_ids: Vec::new(),
            last_login: 0,
            slots: Vec::new(),
            grand_slots: Vec::new(),
        }
    }
}

#[derive(Debug, PartialEq, Eq)]
pub struct RosterEntry {
    pub key: Str,
    pub friend: Friend,
    written: usize,
}

impl RosterEntry {
    pub fn new(key: Str, friend: Friend) -> RosterEntry {
        let mut count = Count(0);
        write_entry(&key, &friend, &mut count);
        RosterEntry {
            key,
            friend,
            written: usize::try_from(count.0).unwrap_or(usize::MAX),
        }
    }
}

#[derive(Clone, Debug, Default)]
pub struct FriendRoster {
    pub updated_at: i64,
    pub friends: Vec<Arc<RosterEntry>>,
}

impl PartialEq for FriendRoster {
    fn eq(&self, other: &FriendRoster) -> bool {
        if self.updated_at != other.updated_at || self.friends.len() != other.friends.len() {
            return false;
        }
        let mine: HashMap<&[u8], &Friend> = self
            .friends
            .iter()
            .map(|e| (e.key.as_slice(), &e.friend))
            .collect();
        mine.len() == other.friends.len()
            && other
                .friends
                .iter()
                .all(|e| mine.get(e.key.as_slice()) == Some(&&e.friend))
    }
}

impl Eq for FriendRoster {}

impl FriendRoster {
    pub fn friend_count(&self) -> usize {
        self.friends.len()
    }

    pub fn get(&self, key: &[u8]) -> Option<&Friend> {
        self.friends
            .iter()
            .find(|e| e.key == key)
            .map(|e| &e.friend)
    }

    pub fn held_bytes(&self) -> usize {
        let mut count = Count(0);
        write_roster(
            &FriendRoster {
                updated_at: self.updated_at,
                friends: Vec::new(),
            },
            &mut count,
        );
        let mut held = usize::try_from(count.0).unwrap_or(usize::MAX);
        if !self.friends.is_empty() {
            let separator = usize::from(self.updated_at != 0);
            held =
                held.saturating_add(separator + b"\"friends\":{}".len() + self.friends.len() - 1);
            for entry in &self.friends {
                held = held.saturating_add(entry.written);
            }
        }
        held
    }

    pub fn write_to<W: Write>(&self, out: &mut W) -> io::Result<()> {
        out.write_all(&self.to_bytes()?)
    }

    pub fn to_bytes(&self) -> io::Result<Vec<u8>> {
        let mut out: Vec<u8> = Vec::new();
        out.try_reserve_exact(self.held_bytes())
            .map_err(|_| io::Error::from(io::ErrorKind::OutOfMemory))?;
        write_roster(self, &mut out);
        Ok(out)
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Group {
    replaced: HashSet<i64>,
    fresh: Vec<FriendSlot>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FollowerInfo {
    user_id: Option<Str>,
    name: Option<Str>,
    lv: Option<i64>,
    friend_code: Option<Str>,
    grand: Option<Vec<FriendGrandSlot>>,
    main_ids: Vec<i64>,
    event_ids: Vec<i64>,
    groups: [Option<Group>; 2],
    last_login: i64,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct FriendTop {
    server_time: Option<i64>,
    friends: Option<Vec<Arc<RosterEntry>>>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum FriendInput {
    Top(FriendTop),
    Followers(Vec<FollowerInfo>),
    Refused {
        followers: bool,
        failure: RosterFailure,
    },
}

fn optional_heap(text: &Option<Str>) -> usize {
    text.as_ref().map_or(0, vec_heap)
}

fn slot_heap(s: &FriendSlot) -> usize {
    vec_heap(&s.skills).saturating_add(vec_heap(&s.appends))
}

fn grand_heap(g: &FriendGrandSlot) -> usize {
    vec_heap(&g.skills).saturating_add(vec_heap(&g.appends))
}

fn sum<T>(list: &[T], each: impl Fn(&T) -> usize) -> usize {
    list.iter().map(each).fold(0, usize::saturating_add)
}

fn slots_heap(list: &Vec<FriendSlot>) -> usize {
    vec_heap(list).saturating_add(sum(list, slot_heap))
}

fn grands_heap(list: &Vec<FriendGrandSlot>) -> usize {
    vec_heap(list).saturating_add(sum(list, grand_heap))
}

fn friend_heap(f: &Friend) -> usize {
    vec_heap(&f.user_id)
        .saturating_add(vec_heap(&f.name))
        .saturating_add(optional_heap(&f.friend_code))
        .saturating_add(vec_heap(&f.main_deck_ids))
        .saturating_add(vec_heap(&f.event_deck_ids))
        .saturating_add(slots_heap(&f.slots))
        .saturating_add(grands_heap(&f.grand_slots))
}

fn entry_heap(e: &Arc<RosterEntry>) -> usize {
    arc_heap::<RosterEntry>()
        .saturating_add(vec_heap(&e.key))
        .saturating_add(friend_heap(&e.friend))
}

fn follower_heap(i: &FollowerInfo) -> usize {
    optional_heap(&i.user_id)
        .saturating_add(optional_heap(&i.name))
        .saturating_add(optional_heap(&i.friend_code))
        .saturating_add(i.grand.as_ref().map_or(0, grands_heap))
        .saturating_add(vec_heap(&i.main_ids))
        .saturating_add(vec_heap(&i.event_ids))
        .saturating_add(sum(&i.groups, |g| {
            g.as_ref().map_or(0, |g| {
                set_heap(&g.replaced).saturating_add(slots_heap(&g.fresh))
            })
        }))
}

impl FriendInput {
    pub fn held_bytes(&self) -> usize {
        let held = match self {
            FriendInput::Top(top) => top.friends.as_ref().map_or(0, |list| {
                vec_heap(list).saturating_add(sum(list, entry_heap))
            }),
            FriendInput::Followers(infos) => {
                vec_heap(infos).saturating_add(sum(infos, follower_heap))
            }
            FriendInput::Refused { .. } => 0,
        };
        held.saturating_add(arc_heap::<FriendInput>())
    }

    pub(crate) fn extract(
        limit: usize,
        followers: bool,
        read: impl FnOnce(&mut Meter) -> Metered<FriendInput>,
    ) -> FriendInput {
        let mut meter = Meter::new(limit);
        match read(&mut meter) {
            Ok(input) => input,
            Err(over) => FriendInput::Refused {
                followers,
                failure: match over {
                    Over::TooLarge => RosterFailure::TooLarge,
                    Over::OutOfMemory => RosterFailure::OutOfMemory,
                },
            },
        }
    }
}

fn gather<const N: usize>(tape: &[u8], obj: usize, names: &[&[u8]; N]) -> [Option<usize>; N] {
    gather_by(tape, obj, |key| names.iter().position(|n| *n == key))
}

fn gather_by<const N: usize>(
    tape: &[u8],
    obj: usize,
    index: impl Fn(&[u8]) -> Option<usize>,
) -> [Option<usize>; N] {
    let mut out = [None; N];
    for entry in live(tape, obj) {
        if let Some(i) = index(entry.key)
            && let Some(slot) = out.get_mut(i)
        {
            *slot = Some(entry.value);
        }
    }
    out
}

fn slot_field(key: &[u8]) -> Option<usize> {
    Some(match key {
        b"svtId" => 0,
        b"appendPassiveSkill" => 1,
        b"equipTarget1" => 2,
        b"equipTarget2" => 3,
        b"supportDeckId" => 4,
        b"classId" => 5,
        b"lv" => 6,
        b"treasureDeviceLv" => 7,
        b"skillLv1" => 8,
        b"skillLv2" => 9,
        b"skillLv3" => 10,
        b"updatedAt" => 11,
        b"grandSvt" => 12,
        b"grandGraphId" => 13,
        b"equipTarget3" => 14,
        b"script" => 15,
        b"skillId" => 16,
        b"skillLv" => 17,
        _ => return None,
    })
}

fn int(value: Option<i64>) -> Option<i32> {
    value.map(|v| v as i32)
}

pub fn append_slot(skill_id: i64) -> usize {
    match skill_id {
        3_001_000 => 1,
        3_002_000 => 2,
        3_033_000 => 4,
        3_034_000 => 5,
        _ => 3,
    }
}

fn slot_of(m: &mut Meter, tape: &[u8], f: &[Option<usize>; 18]) -> Metered<Option<FriendSlot>> {
    let [
        svt,
        append,
        ce1,
        ce2,
        deck,
        class,
        lv,
        np,
        s1,
        s2,
        s3,
        updated,
        grand,
        ..,
    ] = *f;
    let Some(svt_id) = long(tape, svt) else {
        return Ok(None);
    };
    if svt_id == 0 {
        return Ok(None);
    }
    let mut appends = m.exact(NO_APPENDS.len())?;
    appends.extend_from_slice(&NO_APPENDS);
    if let Some(list) = array(tape, append) {
        for skill in objects_in(tape, list) {
            let [id, level] = gather(tape, skill, &[b"skillId", b"skillLv"]);
            let Some(id) = long(tape, id) else {
                continue;
            };
            if let Some(slot) = appends.get_mut(append_slot(id) - 1) {
                *slot = int(long(tape, level));
            }
        }
    }
    let ce_of = |at: Option<usize>| -> [Option<i64>; 3] {
        match object(tape, at) {
            Some(c) => {
                let [id, limit, level] = gather(tape, c, &[b"svtId", b"limitCount", b"lv"]);
                [long(tape, id), long(tape, limit), long(tape, level)]
            }
            None => [None; 3],
        }
    };
    let [ce_id, ce_limit, ce_lv] = ce_of(ce1);
    let [ce2_id, ce2_limit, ce2_lv] = match object(tape, ce2) {
        Some(_) => match ce_of(ce2) {
            [Some(id), limit, level] if id != 0 => [Some(id), limit, level],
            _ => [None; 3],
        },
        None => [None; 3],
    };
    let mut skills = m.exact(3)?;
    skills.extend(
        [s1, s2, s3]
            .iter()
            .map(|s| int(long(tape, *s)).unwrap_or(0)),
    );
    Ok(Some(FriendSlot {
        deck_id: long(tape, deck).unwrap_or(0),
        class_id: int(long(tape, class)).unwrap_or(0),
        svt_id,
        lv: int(long(tape, lv)).unwrap_or(0),
        np: int(long(tape, np)).unwrap_or(0),
        skills,
        appends,
        ce_id: ce_id.unwrap_or(0),
        ce_limit_count: int(ce_limit).unwrap_or(0),
        ce_lv: int(ce_lv).unwrap_or(0),
        ce2_id,
        ce2_limit_count: int(ce2_limit),
        ce2_lv: int(ce2_lv),
        updated_at: long(tape, updated).unwrap_or(0),
        grand: long(tape, grand).unwrap_or(0) > 0,
    }))
}

fn slot(m: &mut Meter, tape: &[u8], row: usize) -> Metered<Option<FriendSlot>> {
    slot_of(m, tape, &gather_by(tape, row, slot_field))
}

fn grand_slot(m: &mut Meter, tape: &[u8], row: usize) -> Metered<Option<FriendGrandSlot>> {
    let f: [Option<usize>; 18] = gather_by(tape, row, slot_field);
    let Some(support) = slot_of(m, tape, &f)? else {
        return Ok(None);
    };
    let [_, _, ce1, ce2, .., seat, ce3, script, _, _] = f;
    let ce = |at: Option<usize>| {
        let value = object(tape, at);
        let get = |key: &[u8]| value.and_then(|v| long(tape, field(tape, v, key)));
        FriendCe {
            id: get(b"svtId").unwrap_or(0),
            limit_count: int(get(b"limitCount")).unwrap_or(0),
            lv: int(get(b"lv")).unwrap_or(0),
        }
    };
    let bond = object(tape, ce2)
        .and_then(|c| long(tape, field(tape, c, b"svtId")))
        .filter(|&id| id != 0);
    let changed = object(tape, script)
        .and_then(|s| long(tape, field(tape, s, b"equipTarget2SkillChange")))
        == Some(1);
    let Some(seat) = int(long(tape, seat)) else {
        return Ok(None);
    };
    Ok(Some(FriendGrandSlot {
        seat,
        svt_id: support.svt_id,
        lv: support.lv,
        np: support.np,
        skills: support.skills,
        appends: support.appends,
        ce1: ce(ce1),
        ce3: ce(ce3),
        bond_ce_id: bond,
        bond_effect: match (bond, changed) {
            (None, _) => BondEffect::None,
            (Some(_), true) => BondEffect::NpCharge,
            (Some(_), false) => BondEffect::Base,
        },
    }))
}

pub(crate) fn slot_objects(m: &mut Meter, tape: &[u8], at: Option<usize>) -> Metered<Vec<usize>> {
    let mut out = Vec::new();
    let Some(at) = at else {
        return Ok(out);
    };
    match tag(tape, at) {
        ARR => {
            for item in objects_in(tape, at) {
                m.push(&mut out, item)?;
            }
        }
        OBJ => {
            for value in live(tape, at).map(|e| e.value) {
                if tag(tape, value) == OBJ {
                    m.push(&mut out, value)?;
                }
            }
        }
        _ => {}
    }
    Ok(out)
}

fn metered_longs(m: &mut Meter, tape: &[u8], at: Option<usize>) -> Metered<Vec<i64>> {
    let mut out = Vec::new();
    if let Some(list) = array(tape, at) {
        for item in items(tape, list) {
            if let Some(value) = long(tape, Some(item)) {
                m.push(&mut out, value)?;
            }
        }
    }
    Ok(out)
}

fn string(tape: &[u8], at: Option<usize>) -> Option<&[u8]> {
    content(tape, at)
}

fn distinct_slots(slots: Vec<FriendSlot>) -> Vec<FriendSlot> {
    let mut seen: HashSet<(i64, i32)> = HashSet::new();
    slots
        .into_iter()
        .filter(|s| seen.insert((s.deck_id, s.class_id)))
        .collect()
}

fn grand_slots(m: &mut Meter, tape: &[u8], at: Option<usize>) -> Metered<Vec<FriendGrandSlot>> {
    let mut seen: HashSet<i32> = HashSet::new();
    let mut out = Vec::new();
    for row in slot_objects(m, tape, at)? {
        if let Some(g) = grand_slot(m, tape, row)?
            && m.set_insert(&mut seen, g.seat)?
        {
            m.push(&mut out, g)?;
        }
    }
    Ok(out)
}

const ROW_FIELDS: [&[u8]; 9] = [
    b"userId",
    b"userName",
    b"userLv",
    b"friendCode",
    b"mainSupportDeckIds",
    b"eventSupportDeckIds",
    b"userSvtLeaderHash",
    b"eventUserSvtLeaderHash",
    b"userSvtGrandHash",
];

fn top_friend(m: &mut Meter, tape: &[u8], id: &[u8], f: &[Option<usize>; 9]) -> Metered<Friend> {
    let [
        _,
        name,
        lv,
        code,
        main,
        event,
        leaders,
        event_leaders,
        grand,
    ] = *f;
    let mut all = slot_objects(m, tape, leaders)?;
    for s in slot_objects(m, tape, event_leaders)? {
        m.push(&mut all, s)?;
    }
    let mut seen: HashSet<(i64, i32)> = HashSet::new();
    let mut slots = Vec::new();
    for &s in &all {
        if let Some(slot) = slot(m, tape, s)?
            && m.set_insert(&mut seen, (slot.deck_id, slot.class_id))?
        {
            m.push(&mut slots, slot)?;
        }
    }
    Ok(Friend {
        user_id: m.copy(id)?,
        name: match string(tape, name) {
            Some(text) => m.copy(text)?,
            None => Vec::new(),
        },
        lv: int(long(tape, lv)).unwrap_or(0),
        friend_code: match string(tape, code).filter(|c| !is_blank(c)) {
            Some(text) => Some(m.copy(text)?),
            None => None,
        },
        main_deck_ids: metered_longs(m, tape, main)?,
        event_deck_ids: metered_longs(m, tape, event)?,
        last_login: all
            .iter()
            .map(|&s| long(tape, field(tape, s, b"updatedAt")).unwrap_or(0))
            .max()
            .map_or(0, |m| m.max(0)),
        slots,
        grand_slots: grand_slots(m, tape, grand)?,
    })
}

pub(crate) fn friend_top(m: &mut Meter, tape: &[u8], cache: Option<usize>) -> Metered<FriendTop> {
    let none = |server_time| FriendTop {
        server_time,
        friends: None,
    };
    let Some(cache) = cache else {
        return Ok(none(None));
    };
    let server_time = long(tape, field(tape, cache, b"serverTime"));
    let Some(rows) = object(tape, field(tape, cache, b"updated"))
        .and_then(|u| array(tape, field(tape, u, b"otherUserGame")))
    else {
        return Ok(none(server_time));
    };
    let mut requests: HashSet<Str> = HashSet::new();
    if let Some(list) = object(tape, field(tape, cache, b"replaced"))
        .and_then(|r| array(tape, field(tape, r, b"tblFriend")))
    {
        for row in objects_in(tape, list) {
            let [user, friend, status] = gather(tape, row, &[b"userId", b"friendId", b"status"]);
            if matches!(long(tape, status), Some(1 | 2)) {
                for side in [user, friend] {
                    if let Some(id) = string(tape, side) {
                        let id = m.copy(id)?;
                        m.set_insert(&mut requests, id)?;
                    }
                }
            }
        }
    }
    let mut any = false;
    let mut identified = false;
    let mut friends: Vec<Arc<RosterEntry>> = Vec::new();
    let mut index: HashMap<Str, usize> = HashMap::new();
    for row in items(tape, rows) {
        any = true;
        if tag(tape, row) != OBJ {
            continue;
        }
        let f = gather(tape, row, &ROW_FIELDS);
        let Some(id) = string(tape, f[0]) else {
            continue;
        };
        identified = true;
        let id = m.copy(id)?;
        if requests.contains(&id) {
            continue;
        }
        let friend = top_friend(m, tape, &id, &f)?;
        let entry = m.arc(RosterEntry::new(id, friend))?;
        match index.get(entry.key.as_slice()).copied() {
            Some(i) => {
                if let Some(slot) = friends.get_mut(i) {
                    *slot = entry;
                }
            }
            None => {
                m.map_room(&mut index)?;
                let key = m.copy(&entry.key)?;
                index.insert(key, friends.len());
                m.push(&mut friends, entry)?;
            }
        }
    }
    if any && !identified {
        return Ok(none(server_time));
    }
    Ok(FriendTop {
        server_time,
        friends: Some(friends),
    })
}

fn group(m: &mut Meter, tape: &[u8], objects: &[usize], listed: &[i64]) -> Metered<Option<Group>> {
    if objects.is_empty() {
        return Ok(None);
    }
    let mut replaced: HashSet<i64> = HashSet::new();
    for &id in listed {
        m.set_insert(&mut replaced, id)?;
    }
    for &o in objects {
        if let Some(id) = long(tape, field(tape, o, b"supportDeckId")) {
            m.set_insert(&mut replaced, id)?;
        }
    }
    let mut fresh = Vec::new();
    for &o in objects {
        if let Some(slot) = slot(m, tape, o)? {
            m.push(&mut fresh, slot)?;
        }
    }
    Ok(Some(Group { replaced, fresh }))
}

fn optional_copy(m: &mut Meter, text: Option<&[u8]>) -> Metered<Option<Str>> {
    match text {
        Some(text) => Ok(Some(m.copy(text)?)),
        None => Ok(None),
    }
}

pub(crate) fn followers(
    m: &mut Meter,
    tape: &[u8],
    cache: Option<usize>,
) -> Metered<Vec<FollowerInfo>> {
    let mut out = Vec::new();
    let Some(list) = cache
        .and_then(|c| object(tape, field(tape, c, b"updated")))
        .and_then(|u| array(tape, field(tape, u, b"userFollower")))
    else {
        return Ok(out);
    };
    for follower in objects_in(tape, list) {
        let Some(infos) = array(tape, field(tape, follower, b"followerInfo")) else {
            continue;
        };
        for info in objects_in(tape, infos) {
            if long(tape, field(tape, info, b"type")) != Some(1) {
                continue;
            }
            let f = gather(tape, info, &ROW_FIELDS);
            let [
                user,
                name,
                lv,
                code,
                main,
                event,
                leaders,
                event_leaders,
                grand,
            ] = f;
            let main_objects = slot_objects(m, tape, leaders)?;
            let event_objects = slot_objects(m, tape, event_leaders)?;
            let main_ids = metered_longs(m, tape, main)?;
            let event_ids = metered_longs(m, tape, event)?;
            let last_login = main_objects
                .iter()
                .chain(event_objects.iter())
                .map(|&s| long(tape, field(tape, s, b"updatedAt")).unwrap_or(0))
                .max()
                .unwrap_or(0);
            let info = FollowerInfo {
                user_id: optional_copy(m, string(tape, user))?,
                name: optional_copy(m, string(tape, name))?,
                lv: long(tape, lv),
                friend_code: optional_copy(m, string(tape, code).filter(|c| !is_blank(c)))?,
                grand: match grand {
                    Some(g) => Some(grand_slots(m, tape, Some(g))?),
                    None => None,
                },
                groups: [
                    group(m, tape, &main_objects, &main_ids)?,
                    group(m, tape, &event_objects, &event_ids)?,
                ],
                main_ids,
                event_ids,
                last_login,
            };
            m.push(&mut out, info)?;
        }
    }
    Ok(out)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RosterFailure {
    TooLarge,
    OutOfMemory,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum RosterUpdate {
    NoChange,
    Changed(Changed),
    Failure(RosterFailure),
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Changed {
    pub roster: Arc<FriendRoster>,
    pub friend_count: usize,
    pub updated_at: i64,
    pub held_bytes: usize,
}

pub fn update(
    previous: Option<&FriendRoster>,
    parsed: &ParsedResponse,
    now: i64,
    allow_new: bool,
    held_elsewhere: usize,
) -> RosterUpdate {
    let next = match parsed.friends.as_deref() {
        None => return RosterUpdate::NoChange,
        Some(FriendInput::Top(top)) => {
            let Some(friends) = &top.friends else {
                return RosterUpdate::NoChange;
            };
            let next = FriendRoster {
                updated_at: top.server_time.unwrap_or(now),
                friends: friends.clone(),
            };
            if previous == Some(&next) {
                return RosterUpdate::NoChange;
            }
            next
        }
        Some(FriendInput::Refused { followers, failure }) => {
            if *followers && previous.is_none() {
                return RosterUpdate::NoChange;
            }
            return RosterUpdate::Failure(*failure);
        }
        Some(FriendInput::Followers(infos)) => {
            let Some(previous) = previous else {
                return RosterUpdate::NoChange;
            };
            match merge_followers(previous, infos, allow_new) {
                Some(next) => next,
                None => return RosterUpdate::NoChange,
            }
        }
    };
    let held_bytes = next.held_bytes();
    if held_bytes.saturating_add(held_elsewhere) > STATE_CAP {
        return RosterUpdate::Failure(RosterFailure::TooLarge);
    }
    RosterUpdate::Changed(Changed {
        friend_count: next.friends.len(),
        updated_at: next.updated_at,
        held_bytes,
        roster: Arc::new(next),
    })
}

fn merge_followers(
    previous: &FriendRoster,
    infos: &[FollowerInfo],
    allow_new: bool,
) -> Option<FriendRoster> {
    if infos.is_empty() {
        return None;
    }
    let mut list = previous.friends.clone();
    let mut index: HashMap<&[u8], usize> = previous
        .friends
        .iter()
        .enumerate()
        .map(|(i, e)| (e.key.as_slice(), i))
        .collect();
    let mut touched: Vec<usize> = Vec::new();
    let mut added = false;
    for info in infos {
        let Some(id) = info.user_id.as_deref() else {
            continue;
        };
        let at = index.get(id).copied();
        if !allow_new && at.is_none() {
            continue;
        }
        let mut friend = match at.and_then(|i| list.get(i)) {
            Some(entry) => entry.friend.clone(),
            None => Friend::new(id.to_vec()),
        };
        if let Some(name) = &info.name {
            friend.name = name.clone();
        }
        if let Some(lv) = info.lv {
            friend.lv = lv as i32;
        }
        if let Some(code) = &info.friend_code {
            friend.friend_code = Some(code.clone());
        }
        if let Some(grand) = &info.grand {
            friend.grand_slots = grand.clone();
        }
        if !info.main_ids.is_empty() {
            friend.main_deck_ids = info.main_ids.clone();
        }
        if !info.event_ids.is_empty() {
            friend.event_deck_ids = info.event_ids.clone();
        }
        let mut slots = std::mem::take(&mut friend.slots);
        for group in info.groups.iter().flatten() {
            slots.retain(|s| !group.replaced.contains(&s.deck_id));
            slots.extend(group.fresh.iter().cloned());
        }
        friend.slots = distinct_slots(slots);
        friend.last_login = friend.last_login.max(info.last_login);
        match at {
            Some(i) => {
                if let Some(slot) = list.get_mut(i) {
                    let key = slot.key.clone();
                    *slot = Arc::new(RosterEntry::new(key, friend));
                }
                touched.push(i);
            }
            None => {
                index.insert(id, list.len());
                list.push(Arc::new(RosterEntry::new(id.to_vec(), friend)));
                added = true;
            }
        }
    }
    let changed = added
        || touched
            .iter()
            .any(|&i| match (list.get(i), previous.friends.get(i)) {
                (Some(a), Some(b)) => a.friend != b.friend,
                _ => true,
            });
    changed.then_some(FriendRoster {
        updated_at: previous.updated_at,
        friends: list,
    })
}

fn quoted<S: Sink>(bytes: &[u8], sink: &mut S) {
    sink.put(b"\"");
    escaped(bytes, sink);
    sink.put(b"\"");
}

struct Fields<'s, S: Sink> {
    sink: &'s mut S,
    first: bool,
}

impl<'s, S: Sink> Fields<'s, S> {
    fn open(sink: &'s mut S) -> Fields<'s, S> {
        sink.put(b"{");
        Fields { sink, first: true }
    }

    fn key(&mut self, key: &[u8]) -> &mut S {
        if !self.first {
            self.sink.put(b",");
        }
        self.first = false;
        self.sink.put(b"\"");
        self.sink.put(key);
        self.sink.put(b"\":");
        self.sink
    }

    fn number(&mut self, key: &[u8], value: impl Into<i64>) {
        integer(value.into(), self.key(key));
    }

    fn close(self) {
        self.sink.put(b"}");
    }
}

fn integer<S: Sink>(value: i64, sink: &mut S) {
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
        sink.put(b"-");
    }
    sink.put(buffer.get(at..).unwrap_or_default());
}

fn numbers<S: Sink, T: Copy + Into<i64>>(values: &[T], sink: &mut S) {
    sink.put(b"[");
    for (i, v) in values.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        integer((*v).into(), sink);
    }
    sink.put(b"]");
}

fn appends<S: Sink>(values: &[Option<i32>], sink: &mut S) {
    sink.put(b"[");
    for (i, v) in values.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        match v {
            Some(v) => integer(i64::from(*v), sink),
            None => sink.put(b"null"),
        }
    }
    sink.put(b"]");
}

fn write_ce<S: Sink>(ce: &FriendCe, sink: &mut S) {
    let mut f = Fields::open(sink);
    if ce.id != 0 {
        f.number(b"id", ce.id);
    }
    if ce.limit_count != 0 {
        f.number(b"limitCount", ce.limit_count);
    }
    if ce.lv != 0 {
        f.number(b"lv", ce.lv);
    }
    f.close();
}

fn write_slot<S: Sink>(s: &FriendSlot, sink: &mut S) {
    let mut f = Fields::open(sink);
    f.number(b"deckId", s.deck_id);
    f.number(b"classId", s.class_id);
    f.number(b"svtId", s.svt_id);
    if s.lv != 0 {
        f.number(b"lv", s.lv);
    }
    if s.np != 0 {
        f.number(b"np", s.np);
    }
    if !s.skills.is_empty() {
        numbers(&s.skills, f.key(b"skills"));
    }
    if s.appends.as_slice() != NO_APPENDS {
        appends(&s.appends, f.key(b"appends"));
    }
    if s.ce_id != 0 {
        f.number(b"ceId", s.ce_id);
    }
    if s.ce_limit_count != 0 {
        f.number(b"ceLimitCount", s.ce_limit_count);
    }
    if s.ce_lv != 0 {
        f.number(b"ceLv", s.ce_lv);
    }
    if let Some(v) = s.ce2_id {
        f.number(b"ce2Id", v);
    }
    if let Some(v) = s.ce2_limit_count {
        f.number(b"ce2LimitCount", v);
    }
    if let Some(v) = s.ce2_lv {
        f.number(b"ce2Lv", v);
    }
    if s.updated_at != 0 {
        f.number(b"updatedAt", s.updated_at);
    }
    if s.grand {
        f.key(b"grand").put(b"true");
    }
    f.close();
}

fn write_grand<S: Sink>(g: &FriendGrandSlot, sink: &mut S) {
    let mut f = Fields::open(sink);
    f.number(b"seat", g.seat);
    f.number(b"svtId", g.svt_id);
    if g.lv != 0 {
        f.number(b"lv", g.lv);
    }
    if g.np != 0 {
        f.number(b"np", g.np);
    }
    if !g.skills.is_empty() {
        numbers(&g.skills, f.key(b"skills"));
    }
    if g.appends.as_slice() != NO_APPENDS {
        appends(&g.appends, f.key(b"appends"));
    }
    if g.ce1 != FriendCe::default() {
        write_ce(&g.ce1, f.key(b"ce1"));
    }
    if g.ce3 != FriendCe::default() {
        write_ce(&g.ce3, f.key(b"ce3"));
    }
    if let Some(v) = g.bond_ce_id {
        f.number(b"bondCeId", v);
    }
    if g.bond_effect != BondEffect::None {
        quoted(g.bond_effect.name(), f.key(b"bondEffect"));
    }
    f.close();
}

fn list<S: Sink, T>(values: &[T], sink: &mut S, write: fn(&T, &mut S)) {
    sink.put(b"[");
    for (i, v) in values.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        write(v, sink);
    }
    sink.put(b"]");
}

fn write_friend<S: Sink>(friend: &Friend, sink: &mut S) {
    let mut f = Fields::open(sink);
    quoted(&friend.user_id, f.key(b"userId"));
    if !friend.name.is_empty() {
        quoted(&friend.name, f.key(b"name"));
    }
    if friend.lv != 0 {
        f.number(b"lv", friend.lv);
    }
    if let Some(code) = &friend.friend_code {
        quoted(code, f.key(b"friendCode"));
    }
    if !friend.main_deck_ids.is_empty() {
        numbers(&friend.main_deck_ids, f.key(b"mainDeckIds"));
    }
    if !friend.event_deck_ids.is_empty() {
        numbers(&friend.event_deck_ids, f.key(b"eventDeckIds"));
    }
    if friend.last_login != 0 {
        f.number(b"lastLogin", friend.last_login);
    }
    if !friend.slots.is_empty() {
        list(&friend.slots, f.key(b"slots"), write_slot);
    }
    if !friend.grand_slots.is_empty() {
        list(&friend.grand_slots, f.key(b"grandSlots"), write_grand);
    }
    f.close();
}

fn write_entry<S: Sink>(key: &[u8], friend: &Friend, sink: &mut S) {
    quoted(key, sink);
    sink.put(b":");
    write_friend(friend, sink);
}

fn write_roster<S: Sink>(roster: &FriendRoster, sink: &mut S) {
    let mut f = Fields::open(sink);
    if roster.updated_at != 0 {
        f.number(b"updatedAt", roster.updated_at);
    }
    if !roster.friends.is_empty() {
        let out = f.key(b"friends");
        out.put(b"{");
        for (i, entry) in roster.friends.iter().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            write_entry(&entry.key, &entry.friend, out);
        }
        out.put(b"}");
    }
    f.close();
}

pub fn write_file_atomically(target: &Path, bytes: &[u8]) -> io::Result<()> {
    if let Some(parent) = target.parent()
        && !parent.is_dir()
    {
        std::fs::create_dir_all(parent)?;
    }
    let temp = temp_path(target);
    {
        let mut out = std::fs::File::create(&temp)?;
        out.write_all(bytes)?;
        out.flush()?;
    }
    std::fs::rename(&temp, target)
}

pub fn write_friends_file(target: &Path, roster: &FriendRoster) -> io::Result<()> {
    write_file_atomically(target, &roster.to_bytes()?)
}

#[derive(Debug, PartialEq, Eq)]
pub enum ReadRoster {
    Loaded(FriendRoster),
    Unreadable,
    TooLarge,
}

pub fn read_friends_file(path: &Path) -> ReadRoster {
    let Ok(file) = std::fs::File::open(path) else {
        return ReadRoster::Unreadable;
    };
    let Ok(meta) = file.metadata() else {
        return ReadRoster::Unreadable;
    };
    if !meta.is_file() {
        return ReadRoster::Unreadable;
    }
    read_friends_from(file, meta.len())
}

fn read_friends_from<R: Read>(source: R, len: u64) -> ReadRoster {
    match file_bytes(source, len, READ_LIMIT) {
        Ok(bytes) => read_friends(&bytes),
        Err(Fault::Unreadable) => ReadRoster::Unreadable,
        Err(Fault::Over) => ReadRoster::TooLarge,
    }
}

pub fn read_friends(bytes: &[u8]) -> ReadRoster {
    read_friends_with_cap(bytes, STATE_CAP)
}

pub fn read_friends_with_cap(bytes: &[u8], cap: usize) -> ReadRoster {
    read_friends_within(bytes, cap, READ_MEMORY)
}

fn read_friends_within(bytes: &[u8], cap: usize, memory: usize) -> ReadRoster {
    if bytes.len() as u64 > READ_LIMIT {
        return ReadRoster::TooLarge;
    }
    let budget = Budget::new(memory);
    let tape = match file_tape(bytes, &budget) {
        Ok(tape) => tape,
        Err(Fault::Unreadable) => return ReadRoster::Unreadable,
        Err(Fault::Over) => return ReadRoster::TooLarge,
    };
    let mut meter = Meter::new(memory);
    decoded(decode_roster(&mut meter, &tape), cap)
}

fn decoded(read: Decoded<FriendRoster>, cap: usize) -> ReadRoster {
    match read {
        Ok(roster) if roster.held_bytes() > cap => ReadRoster::TooLarge,
        Ok(roster) => ReadRoster::Loaded(roster),
        Err(Bad::Malformed) => ReadRoster::Unreadable,
        Err(Bad::Over) => ReadRoster::TooLarge,
    }
}

#[derive(Debug)]
enum Bad {
    Malformed,
    Over,
}

impl From<Over> for Bad {
    fn from(_: Over) -> Bad {
        Bad::Over
    }
}

type Decoded<T> = Result<T, Bad>;

fn scalar_text(tape: &[u8], at: usize) -> &[u8] {
    let stop = key_end(tape, at + 1);
    tape.get(at + 1..stop).unwrap_or_default()
}

fn is_null(tape: &[u8], at: usize) -> bool {
    tag(tape, at) == LIT && scalar_text(tape, at) == b"null"
}

fn d_long(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<i64> {
    let value = match tag(tape, at) {
        LIT => crate::canon::element_long(scalar_text(tape, at)),
        STR => {
            let inner = scalar_text(tape, at);
            let mut quoted = m.exact(inner.len().saturating_add(2))?;
            quoted.push(b'"');
            quoted.extend_from_slice(inner);
            quoted.push(b'"');
            crate::canon::element_long(&quoted)
        }
        _ => return Err(Bad::Malformed),
    };
    value.ok_or(Bad::Malformed)
}

fn d_int(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<i32> {
    let value = d_long(m, tape, at)?;
    i32::try_from(value).map_err(|_| Bad::Malformed)
}

type Field<T> = fn(&mut Meter, &[u8], usize) -> Decoded<T>;

fn d_opt<T>(m: &mut Meter, tape: &[u8], at: usize, read: Field<T>) -> Decoded<Option<T>> {
    if is_null(tape, at) {
        return Ok(None);
    }
    read(m, tape, at).map(Some)
}

fn d_string(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<Str> {
    if tag(tape, at) != STR {
        return Err(Bad::Malformed);
    }
    Ok(m.copy(scalar_text(tape, at))?)
}

fn d_bool(tape: &[u8], at: usize) -> Decoded<bool> {
    if !is_primitive(tape, at) {
        return Err(Bad::Malformed);
    }
    let text = scalar_text(tape, at);
    if text.eq_ignore_ascii_case(b"true") {
        Ok(true)
    } else if text.eq_ignore_ascii_case(b"false") {
        Ok(false)
    } else {
        Err(Bad::Malformed)
    }
}

fn d_list<T>(m: &mut Meter, tape: &[u8], at: usize, read: Field<T>) -> Decoded<Vec<T>> {
    if tag(tape, at) != ARR {
        return Err(Bad::Malformed);
    }
    let mut out = Vec::new();
    for item in items(tape, at) {
        let value = read(m, tape, item)?;
        m.push(&mut out, value)?;
    }
    Ok(out)
}

fn d_object(tape: &[u8], at: usize) -> Decoded<usize> {
    if tag(tape, at) != OBJ {
        return Err(Bad::Malformed);
    }
    Ok(at)
}

fn d_ce(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<FriendCe> {
    let mut ce = FriendCe::default();
    for e in occurrences(tape, d_object(tape, at)?) {
        match e.key {
            b"id" => ce.id = d_long(m, tape, e.value)?,
            b"limitCount" => ce.limit_count = d_int(m, tape, e.value)?,
            b"lv" => ce.lv = d_int(m, tape, e.value)?,
            _ => return Err(Bad::Malformed),
        }
    }
    Ok(ce)
}

fn d_bond(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<BondEffect> {
    match d_string(m, tape, at)?.as_slice() {
        b"NpCharge" => Ok(BondEffect::NpCharge),
        b"Base" => Ok(BondEffect::Base),
        b"None" => Ok(BondEffect::None),
        _ => Err(Bad::Malformed),
    }
}

fn no_appends(m: &mut Meter) -> Metered<Vec<Option<i32>>> {
    let mut appends = m.exact(NO_APPENDS.len())?;
    appends.extend_from_slice(&NO_APPENDS);
    Ok(appends)
}

fn d_append(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<Option<i32>> {
    d_opt(m, tape, at, d_int)
}

fn d_slot(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<FriendSlot> {
    let (mut deck, mut class, mut svt) = (None, None, None);
    let mut s = FriendSlot {
        deck_id: 0,
        class_id: 0,
        svt_id: 0,
        lv: 0,
        np: 0,
        skills: Vec::new(),
        appends: no_appends(m)?,
        ce_id: 0,
        ce_limit_count: 0,
        ce_lv: 0,
        ce2_id: None,
        ce2_limit_count: None,
        ce2_lv: None,
        updated_at: 0,
        grand: false,
    };
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"deckId" => deck = Some(d_long(m, tape, v)?),
            b"classId" => class = Some(d_int(m, tape, v)?),
            b"svtId" => svt = Some(d_long(m, tape, v)?),
            b"lv" => s.lv = d_int(m, tape, v)?,
            b"np" => s.np = d_int(m, tape, v)?,
            b"skills" => s.skills = d_list(m, tape, v, d_int)?,
            b"appends" => s.appends = d_list(m, tape, v, d_append)?,
            b"ceId" => s.ce_id = d_long(m, tape, v)?,
            b"ceLimitCount" => s.ce_limit_count = d_int(m, tape, v)?,
            b"ceLv" => s.ce_lv = d_int(m, tape, v)?,
            b"ce2Id" => s.ce2_id = d_opt(m, tape, v, d_long)?,
            b"ce2LimitCount" => s.ce2_limit_count = d_opt(m, tape, v, d_int)?,
            b"ce2Lv" => s.ce2_lv = d_opt(m, tape, v, d_int)?,
            b"updatedAt" => s.updated_at = d_long(m, tape, v)?,
            b"grand" => s.grand = d_bool(tape, v)?,
            _ => return Err(Bad::Malformed),
        }
    }
    s.deck_id = deck.ok_or(Bad::Malformed)?;
    s.class_id = class.ok_or(Bad::Malformed)?;
    s.svt_id = svt.ok_or(Bad::Malformed)?;
    Ok(s)
}

fn d_grand(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<FriendGrandSlot> {
    let (mut seat, mut svt) = (None, None);
    let mut g = FriendGrandSlot {
        seat: 0,
        svt_id: 0,
        lv: 0,
        np: 0,
        skills: Vec::new(),
        appends: no_appends(m)?,
        ce1: FriendCe::default(),
        ce3: FriendCe::default(),
        bond_ce_id: None,
        bond_effect: BondEffect::None,
    };
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"seat" => seat = Some(d_int(m, tape, v)?),
            b"svtId" => svt = Some(d_long(m, tape, v)?),
            b"lv" => g.lv = d_int(m, tape, v)?,
            b"np" => g.np = d_int(m, tape, v)?,
            b"skills" => g.skills = d_list(m, tape, v, d_int)?,
            b"appends" => g.appends = d_list(m, tape, v, d_append)?,
            b"ce1" => g.ce1 = d_ce(m, tape, v)?,
            b"ce3" => g.ce3 = d_ce(m, tape, v)?,
            b"bondCeId" => g.bond_ce_id = d_opt(m, tape, v, d_long)?,
            b"bondEffect" => g.bond_effect = d_bond(m, tape, v)?,
            _ => return Err(Bad::Malformed),
        }
    }
    g.seat = seat.ok_or(Bad::Malformed)?;
    g.svt_id = svt.ok_or(Bad::Malformed)?;
    Ok(g)
}

fn d_friend(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<Friend> {
    let mut user = None;
    let mut f = Friend::new(Vec::new());
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"userId" => user = Some(d_string(m, tape, v)?),
            b"name" => f.name = d_string(m, tape, v)?,
            b"lv" => f.lv = d_int(m, tape, v)?,
            b"friendCode" => f.friend_code = d_opt(m, tape, v, d_string)?,
            b"mainDeckIds" => f.main_deck_ids = d_list(m, tape, v, d_long)?,
            b"eventDeckIds" => f.event_deck_ids = d_list(m, tape, v, d_long)?,
            b"lastLogin" => f.last_login = d_long(m, tape, v)?,
            b"slots" => f.slots = d_list(m, tape, v, d_slot)?,
            b"grandSlots" => f.grand_slots = d_list(m, tape, v, d_grand)?,
            _ => return Err(Bad::Malformed),
        }
    }
    f.user_id = user.ok_or(Bad::Malformed)?;
    Ok(f)
}

fn decode_roster(m: &mut Meter, tape: &[u8]) -> Decoded<FriendRoster> {
    let mut roster = FriendRoster::default();
    for e in occurrences(tape, d_object(tape, 0)?) {
        match e.key {
            b"updatedAt" => roster.updated_at = d_long(m, tape, e.value)?,
            b"friends" => {
                let mut friends: Vec<Arc<RosterEntry>> = Vec::new();
                let mut index: HashMap<Str, usize> = HashMap::new();
                for f in occurrences(tape, d_object(tape, e.value)?) {
                    let key = m.copy(f.key)?;
                    let entry_key = m.bytes(&key)?;
                    let friend = d_friend(m, tape, f.value)?;
                    let entry = m.arc(RosterEntry::new(entry_key, friend))?;
                    match index.get(&key).copied().and_then(|i| friends.get_mut(i)) {
                        Some(slot) => *slot = entry,
                        None => {
                            m.map_room(&mut index)?;
                            index.insert(key, friends.len());
                            m.push(&mut friends, entry)?;
                        }
                    }
                }
                roster.friends = friends;
            }
            _ => return Err(Bad::Malformed),
        }
    }
    Ok(roster)
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Spaces(usize);

    impl Read for Spaces {
        fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
            let n = buf.len().min(4096);
            buf.iter_mut().take(n).for_each(|b| *b = b' ');
            self.0 += n;
            Ok(n)
        }
    }

    fn tape_of(bytes: &[u8]) -> Vec<u8> {
        file_tape(bytes, &Budget::new(usize::MAX)).unwrap()
    }

    fn held_heap(roster: &FriendRoster) -> usize {
        vec_heap(&roster.friends) + sum(&roster.friends, entry_heap)
    }

    fn amplifying_friends(friends: usize) -> Vec<u8> {
        let mut out = String::from(r#"{"updatedAt":1,"friends":{"#);
        for i in 0..friends {
            if i > 0 {
                out.push(',');
            }
            out.push('"');
            out.push_str(&i.to_string());
            out.push_str(r#"":{"userId":""}"#);
        }
        out.push_str("}}");
        out.into_bytes()
    }

    const FRIEND: &str = r#"{"userId":"11","name":"A","lv":90,"friendCode":"123","mainDeckIds":[1,2],"eventDeckIds":[3],"lastLogin":7,"slots":[{"deckId":1,"classId":1,"svtId":100100,"lv":90,"np":1,"skills":[10,9,8],"appends":[null,10,null,null,null],"ceId":9400340,"ceLimitCount":4,"ceLv":100,"ce2Id":5,"ce2LimitCount":"1","ce2Lv":null,"updatedAt":6,"grand":true}],"grandSlots":[{"seat":1,"svtId":2,"skills":[1],"appends":[1,2,3,4,5],"ce1":{"id":1,"lv":2},"ce3":{"limitCount":4},"bondCeId":3,"bondEffect":"NpCharge"}]}"#;

    const FILE: &str = r#"{"updatedAt":5,"friends":{"11":{"userId":"11","name":"A","lv":90,"friendCode":"123","mainDeckIds":[1,2],"eventDeckIds":[3],"lastLogin":7,"slots":[{"deckId":1,"classId":1,"svtId":100100,"lv":90,"np":1,"skills":[10,9,8],"appends":[null,10,null,null,null],"ceId":9400340,"ceLimitCount":4,"ceLv":100,"ce2Id":5,"ce2LimitCount":"1","ce2Lv":null,"updatedAt":6,"grand":true}],"grandSlots":[{"seat":1,"svtId":2,"skills":[1],"appends":[1,2,3,4,5],"ce1":{"id":1,"lv":2},"ce3":{"limitCount":4},"bondCeId":3,"bondEffect":"NpCharge"}]},"12":{"userId":"12"},"11":{"userId":"11","name":"B"}}}"#;

    const DISTINCT: &str = r#"{"updatedAt":5,"friends":{"11":{"userId":"11","name":"A","lv":90,"friendCode":"123","mainDeckIds":[1,2],"eventDeckIds":[3],"lastLogin":7,"slots":[{"deckId":1,"classId":1,"svtId":100100,"lv":90,"np":1,"skills":[10,9,8],"appends":[null,10,null,null,null],"ceId":9400340,"ceLimitCount":4,"ceLv":100,"ce2Id":5,"ce2LimitCount":"1","ce2Lv":null,"updatedAt":6,"grand":true}],"grandSlots":[{"seat":1,"svtId":2,"skills":[1],"appends":[1,2,3,4,5],"ce1":{"id":1,"lv":2},"ce3":{"limitCount":4},"bondCeId":3,"bondEffect":"NpCharge"}]},"12":{"userId":"12"}}}"#;

    #[test]
    fn an_amplifying_friends_file_is_refused_before_its_limit() {
        let bytes = amplifying_friends(600_000);
        assert!(bytes.len() as u64 <= READ_LIMIT);
        let budget = Budget::new(READ_MEMORY);
        let tape = file_tape(&bytes, &budget).unwrap();
        assert!(budget.peak() <= READ_MEMORY);
        let mut full = Meter::new(usize::MAX);
        let Ok(roster) = decode_roster(&mut full, &tape) else {
            panic!("the file did not decode without a limit");
        };
        println!(
            "c2 read friends: file={} tape={} held={} metered={}",
            bytes.len(),
            budget.peak(),
            roster.held_bytes(),
            full.used()
        );
        assert_eq!(roster.friend_count(), 600_000);
        assert!(roster.held_bytes() <= STATE_CAP);
        assert!(full.used() >= held_heap(&roster));
        assert!(full.used() > READ_MEMORY, "used {}", full.used());
        drop(roster);
        let mut limited = Meter::new(READ_MEMORY);
        assert!(matches!(decode_roster(&mut limited, &tape), Err(Bad::Over)));
        assert!(limited.used() <= READ_MEMORY);
        assert_eq!(read_friends(&bytes), ReadRoster::TooLarge);
    }

    #[test]
    fn the_read_roster_is_metered_while_it_is_built() {
        let tape = tape_of(FRIEND.as_bytes());
        let mut meter = Meter::new(usize::MAX);
        let Ok(friend) = d_friend(&mut meter, &tape, 0) else {
            panic!("the friend did not decode");
        };
        assert_eq!(friend.slots.len(), 1);
        assert_eq!(friend.grand_slots.len(), 1);
        assert!(
            meter.used() >= friend_heap(&friend),
            "used {} held {}",
            meter.used(),
            friend_heap(&friend)
        );
        let tape = tape_of(DISTINCT.as_bytes());
        let mut meter = Meter::new(usize::MAX);
        let Ok(roster) = decode_roster(&mut meter, &tape) else {
            panic!("the file did not decode");
        };
        assert_eq!(roster.friend_count(), 2);
        assert!(
            meter.used() >= held_heap(&roster),
            "used {} held {}",
            meter.used(),
            held_heap(&roster)
        );
        assert_eq!(
            read_friends(DISTINCT.as_bytes()),
            ReadRoster::Loaded(roster)
        );
        let ReadRoster::Loaded(repeated) = read_friends(FILE.as_bytes()) else {
            panic!("the file with a repeated friend did not read");
        };
        assert_eq!(repeated.friend_count(), 2);
        assert_eq!(
            repeated.get(b"11").map(|f| f.name.as_slice()),
            Some(b"B".as_slice())
        );
    }

    #[test]
    fn a_quoted_number_is_metered_while_it_is_read() {
        let used = |zeros: usize| {
            let text = format!(
                r#"{{"friends":{{"1":{{"userId":"1","lastLogin":"{}7"}}}}}}"#,
                "0".repeat(zeros)
            );
            let tape = tape_of(text.as_bytes());
            let mut meter = Meter::new(usize::MAX);
            let Ok(roster) = decode_roster(&mut meter, &tape) else {
                panic!("the file did not decode");
            };
            assert_eq!(roster.get(b"1").map(|f| f.last_login), Some(7));
            meter.used()
        };
        assert!(used(100_000) >= used(0) + 100_000);
    }

    #[test]
    fn a_friends_decode_over_its_budget_is_too_large() {
        let bytes = FILE.as_bytes();
        let decode = Budget::new(usize::MAX);
        let tape = file_tape(bytes, &decode).unwrap();
        let need = decode.peak();
        let mut meter = Meter::new(usize::MAX);
        assert!(decode_roster(&mut meter, &tape).is_ok());
        assert!(meter.used() < need, "meter {} decode {need}", meter.used());
        assert!(matches!(
            read_friends_within(bytes, STATE_CAP, need),
            ReadRoster::Loaded(_)
        ));
        assert_eq!(
            read_friends_within(bytes, STATE_CAP, need - 1),
            ReadRoster::TooLarge
        );
    }

    #[test]
    fn a_failed_allocation_in_a_friends_read_is_too_large_and_not_unreadable() {
        assert!(matches!(Bad::from(Over::OutOfMemory), Bad::Over));
        assert!(matches!(Bad::from(Over::TooLarge), Bad::Over));
        assert_eq!(
            decoded(Err(Bad::from(Over::OutOfMemory)), STATE_CAP),
            ReadRoster::TooLarge
        );
        assert_eq!(
            decoded(Err(Bad::Malformed), STATE_CAP),
            ReadRoster::Unreadable
        );
    }

    #[test]
    fn a_friends_file_over_the_read_limit_is_refused_before_it_is_read() {
        let mut source = Spaces(0);
        assert_eq!(
            read_friends_from(&mut source, READ_LIMIT + 1),
            ReadRoster::TooLarge
        );
        assert_eq!(source.0, 0);
        let text = br#"{"updatedAt":5,"friends":{"11":{"userId":"11"}}}"#;
        assert!(matches!(
            read_friends_from(&text[..], text.len() as u64),
            ReadRoster::Loaded(_)
        ));
    }

    #[test]
    fn a_failed_allocation_in_the_extraction_is_out_of_memory_for_the_roster() {
        let mut meter = Meter::new(usize::MAX);
        let impossible = meter.exact::<u64>(usize::MAX / 8);
        assert_eq!(impossible.err(), Some(Over::OutOfMemory));
        let input = FriendInput::extract(usize::MAX, false, |m| {
            m.exact::<u64>(usize::MAX / 8)?;
            Ok(FriendInput::Followers(Vec::new()))
        });
        assert_eq!(
            input,
            FriendInput::Refused {
                followers: false,
                failure: RosterFailure::OutOfMemory,
            }
        );
        let parsed = ParsedResponse {
            response_text: None,
            sections: None,
            replaces_account: false,
            facts: Default::default(),
            friends: Some(Arc::new(input)),
            friend_fields: None,
            battle: None,
        };
        assert_eq!(
            update(None, &parsed, 1, true, 0),
            RosterUpdate::Failure(RosterFailure::OutOfMemory)
        );
    }
}
