use crate::DEFAULT_READ_SIZE;
use crate::budget::Budget;
use crate::decode::SliceSource;
use crate::element::{
    array, content, field, is_blank, is_primitive, live, long, longs, object, objects_in, owned,
};
use crate::json;
use crate::response::ParsedResponse;
use crate::state::{READ_LIMIT, STATE_CAP, temp_path};
use crate::store::{ARR, LIT, OBJ, STR, Store, key_end};
use crate::text;
use crate::view::Selection;
use crate::write::{Count, Sink, items, tag, text as escaped};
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
    replaced: Vec<i64>,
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
}

impl FriendInput {
    pub fn held_bytes(&self) -> usize {
        let slot = std::mem::size_of::<FriendSlot>() + 32;
        let grand = std::mem::size_of::<FriendGrandSlot>() + 32;
        let friend = |f: &Friend| {
            std::mem::size_of::<RosterEntry>()
                .saturating_add(f.user_id.len().saturating_mul(2))
                .saturating_add(f.name.len())
                .saturating_add(f.friend_code.as_ref().map_or(0, Vec::len))
                .saturating_add(8 * (f.main_deck_ids.len() + f.event_deck_ids.len()))
                .saturating_add(slot.saturating_mul(f.slots.len()))
                .saturating_add(grand.saturating_mul(f.grand_slots.len()))
        };
        match self {
            FriendInput::Top(top) => top
                .friends
                .iter()
                .flatten()
                .map(|e| friend(&e.friend))
                .fold(0, usize::saturating_add),
            FriendInput::Followers(infos) => infos
                .iter()
                .map(|i| {
                    std::mem::size_of::<FollowerInfo>()
                        .saturating_add(i.user_id.as_ref().map_or(0, Vec::len))
                        .saturating_add(i.name.as_ref().map_or(0, Vec::len))
                        .saturating_add(i.friend_code.as_ref().map_or(0, Vec::len))
                        .saturating_add(8 * (i.main_ids.len() + i.event_ids.len()))
                        .saturating_add(grand.saturating_mul(i.grand.as_ref().map_or(0, Vec::len)))
                        .saturating_add(
                            i.groups
                                .iter()
                                .flatten()
                                .map(|g| slot * g.fresh.len() + 8 * g.replaced.len())
                                .fold(0, usize::saturating_add),
                        )
                })
                .fold(0, usize::saturating_add),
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

fn slot_of(tape: &[u8], f: &[Option<usize>; 18]) -> Option<FriendSlot> {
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
    let svt_id = long(tape, svt)?;
    if svt_id == 0 {
        return None;
    }
    let mut appends = NO_APPENDS.to_vec();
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
    Some(FriendSlot {
        deck_id: long(tape, deck).unwrap_or(0),
        class_id: int(long(tape, class)).unwrap_or(0),
        svt_id,
        lv: int(long(tape, lv)).unwrap_or(0),
        np: int(long(tape, np)).unwrap_or(0),
        skills: [s1, s2, s3]
            .iter()
            .map(|s| int(long(tape, *s)).unwrap_or(0))
            .collect(),
        appends,
        ce_id: ce_id.unwrap_or(0),
        ce_limit_count: int(ce_limit).unwrap_or(0),
        ce_lv: int(ce_lv).unwrap_or(0),
        ce2_id,
        ce2_limit_count: int(ce2_limit),
        ce2_lv: int(ce2_lv),
        updated_at: long(tape, updated).unwrap_or(0),
        grand: long(tape, grand).unwrap_or(0) > 0,
    })
}

fn slot(tape: &[u8], row: usize) -> Option<FriendSlot> {
    slot_of(tape, &gather_by(tape, row, slot_field))
}

fn grand_slot(tape: &[u8], row: usize) -> Option<FriendGrandSlot> {
    let f: [Option<usize>; 18] = gather_by(tape, row, slot_field);
    let support = slot_of(tape, &f)?;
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
    Some(FriendGrandSlot {
        seat: int(long(tape, seat))?,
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
    })
}

pub(crate) fn slot_objects(tape: &[u8], at: Option<usize>) -> Vec<usize> {
    let Some(at) = at else {
        return Vec::new();
    };
    match tag(tape, at) {
        ARR => objects_in(tape, at).collect(),
        OBJ => live(tape, at)
            .map(|e| e.value)
            .filter(|&v| tag(tape, v) == OBJ)
            .collect(),
        _ => Vec::new(),
    }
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

fn distinct_seats(slots: Vec<FriendGrandSlot>) -> Vec<FriendGrandSlot> {
    let mut seen: HashSet<i32> = HashSet::new();
    slots.into_iter().filter(|s| seen.insert(s.seat)).collect()
}

fn grand_slots(tape: &[u8], at: Option<usize>) -> Vec<FriendGrandSlot> {
    distinct_seats(
        slot_objects(tape, at)
            .into_iter()
            .filter_map(|r| grand_slot(tape, r))
            .collect(),
    )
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

fn top_friend(tape: &[u8], id: &[u8], f: &[Option<usize>; 9]) -> Friend {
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
    let mut all = slot_objects(tape, leaders);
    all.extend(slot_objects(tape, event_leaders));
    Friend {
        user_id: owned(id),
        name: string(tape, name).map(owned).unwrap_or_default(),
        lv: int(long(tape, lv)).unwrap_or(0),
        friend_code: string(tape, code).filter(|c| !is_blank(c)).map(owned),
        main_deck_ids: longs(tape, main),
        event_deck_ids: longs(tape, event),
        last_login: all
            .iter()
            .map(|&s| long(tape, field(tape, s, b"updatedAt")).unwrap_or(0))
            .max()
            .map_or(0, |m| m.max(0)),
        slots: distinct_slots(all.iter().filter_map(|&s| slot(tape, s)).collect()),
        grand_slots: grand_slots(tape, grand),
    }
}

pub(crate) fn friend_top(tape: &[u8], cache: Option<usize>) -> FriendTop {
    let none = |server_time| FriendTop {
        server_time,
        friends: None,
    };
    let Some(cache) = cache else {
        return none(None);
    };
    let server_time = long(tape, field(tape, cache, b"serverTime"));
    let Some(rows) = object(tape, field(tape, cache, b"updated"))
        .and_then(|u| array(tape, field(tape, u, b"otherUserGame")))
    else {
        return none(server_time);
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
                        requests.insert(owned(id));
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
        let id = owned(id);
        if requests.contains(&id) {
            continue;
        }
        let entry = Arc::new(RosterEntry::new(id.clone(), top_friend(tape, &id, &f)));
        match index.get(&id).copied() {
            Some(i) => {
                if let Some(slot) = friends.get_mut(i) {
                    *slot = entry;
                }
            }
            None => {
                index.insert(id, friends.len());
                friends.push(entry);
            }
        }
    }
    if any && !identified {
        return none(server_time);
    }
    FriendTop {
        server_time,
        friends: Some(friends),
    }
}

fn group(tape: &[u8], objects: &[usize], listed: &[i64]) -> Option<Group> {
    if objects.is_empty() {
        return None;
    }
    let mut replaced: Vec<i64> = listed.to_vec();
    replaced.extend(
        objects
            .iter()
            .filter_map(|&o| long(tape, field(tape, o, b"supportDeckId"))),
    );
    Some(Group {
        replaced,
        fresh: objects.iter().filter_map(|&o| slot(tape, o)).collect(),
    })
}

pub(crate) fn followers(tape: &[u8], cache: Option<usize>) -> Vec<FollowerInfo> {
    let Some(list) = cache
        .and_then(|c| object(tape, field(tape, c, b"updated")))
        .and_then(|u| array(tape, field(tape, u, b"userFollower")))
    else {
        return Vec::new();
    };
    let mut out = Vec::new();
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
            let main_objects = slot_objects(tape, leaders);
            let event_objects = slot_objects(tape, event_leaders);
            let main_ids = longs(tape, main);
            let event_ids = longs(tape, event);
            let last_login = main_objects
                .iter()
                .chain(event_objects.iter())
                .map(|&s| long(tape, field(tape, s, b"updatedAt")).unwrap_or(0))
                .max()
                .unwrap_or(0);
            out.push(FollowerInfo {
                user_id: string(tape, user).map(owned),
                name: string(tape, name).map(owned),
                lv: long(tape, lv),
                friend_code: string(tape, code).filter(|c| !is_blank(c)).map(owned),
                grand: grand.map(|g| grand_slots(tape, Some(g))),
                groups: [
                    group(tape, &main_objects, &main_ids),
                    group(tape, &event_objects, &event_ids),
                ],
                main_ids,
                event_ids,
                last_login,
            });
        }
    }
    out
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
    if meta.len() > READ_LIMIT {
        return ReadRoster::TooLarge;
    }
    let mut bytes = Vec::new();
    let Ok(wanted) = usize::try_from(meta.len()) else {
        return ReadRoster::TooLarge;
    };
    if bytes.try_reserve_exact(wanted).is_err() {
        return ReadRoster::Unreadable;
    }
    if file
        .take(READ_LIMIT.saturating_add(1))
        .read_to_end(&mut bytes)
        .is_err()
    {
        return ReadRoster::Unreadable;
    }
    read_friends(&bytes)
}

pub fn read_friends(bytes: &[u8]) -> ReadRoster {
    read_friends_with_cap(bytes, STATE_CAP)
}

pub fn read_friends_with_cap(bytes: &[u8], cap: usize) -> ReadRoster {
    if bytes.len() as u64 > READ_LIMIT {
        return ReadRoster::TooLarge;
    }
    let budget = Budget::new(usize::MAX);
    let source = Box::new(SliceSource::new(bytes));
    let Ok(mut reader) = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget) else {
        return ReadRoster::Unreadable;
    };
    let mut store = Store::new(&budget);
    let read = json::read(&mut reader, &mut store, &Selection::whole());
    reader.release(&budget);
    if read.is_err() {
        return ReadRoster::Unreadable;
    }
    match decode_roster(&store.tape) {
        Ok(roster) if roster.held_bytes() > cap => ReadRoster::TooLarge,
        Ok(roster) => ReadRoster::Loaded(roster),
        Err(Bad) => ReadRoster::Unreadable,
    }
}

struct Bad;

type Decoded<T> = Result<T, Bad>;

fn scalar_text(tape: &[u8], at: usize) -> &[u8] {
    let stop = key_end(tape, at + 1);
    tape.get(at + 1..stop).unwrap_or_default()
}

fn is_null(tape: &[u8], at: usize) -> bool {
    tag(tape, at) == LIT && scalar_text(tape, at) == b"null"
}

fn d_long(tape: &[u8], at: usize) -> Decoded<i64> {
    let element = match tag(tape, at) {
        LIT => scalar_text(tape, at).to_vec(),
        STR => {
            let inner = scalar_text(tape, at);
            let mut quoted = Vec::with_capacity(inner.len() + 2);
            quoted.push(b'"');
            quoted.extend_from_slice(inner);
            quoted.push(b'"');
            quoted
        }
        _ => return Err(Bad),
    };
    crate::canon::element_long(&element).ok_or(Bad)
}

fn d_int(tape: &[u8], at: usize) -> Decoded<i32> {
    let value = d_long(tape, at)?;
    i32::try_from(value).map_err(|_| Bad)
}

fn d_opt<T>(tape: &[u8], at: usize, read: fn(&[u8], usize) -> Decoded<T>) -> Decoded<Option<T>> {
    if is_null(tape, at) {
        return Ok(None);
    }
    read(tape, at).map(Some)
}

fn d_string(tape: &[u8], at: usize) -> Decoded<Str> {
    if tag(tape, at) != STR {
        return Err(Bad);
    }
    Ok(owned(scalar_text(tape, at)))
}

fn d_bool(tape: &[u8], at: usize) -> Decoded<bool> {
    if !is_primitive(tape, at) {
        return Err(Bad);
    }
    let text = scalar_text(tape, at);
    if text.eq_ignore_ascii_case(b"true") {
        Ok(true)
    } else if text.eq_ignore_ascii_case(b"false") {
        Ok(false)
    } else {
        Err(Bad)
    }
}

fn d_list<T>(tape: &[u8], at: usize, read: fn(&[u8], usize) -> Decoded<T>) -> Decoded<Vec<T>> {
    if tag(tape, at) != ARR {
        return Err(Bad);
    }
    items(tape, at).map(|i| read(tape, i)).collect()
}

fn d_object(tape: &[u8], at: usize) -> Decoded<usize> {
    if tag(tape, at) != OBJ {
        return Err(Bad);
    }
    Ok(at)
}

fn d_ce(tape: &[u8], at: usize) -> Decoded<FriendCe> {
    let mut ce = FriendCe::default();
    for e in live(tape, d_object(tape, at)?) {
        match e.key {
            b"id" => ce.id = d_long(tape, e.value)?,
            b"limitCount" => ce.limit_count = d_int(tape, e.value)?,
            b"lv" => ce.lv = d_int(tape, e.value)?,
            _ => return Err(Bad),
        }
    }
    Ok(ce)
}

fn d_bond(tape: &[u8], at: usize) -> Decoded<BondEffect> {
    match d_string(tape, at)?.as_slice() {
        b"NpCharge" => Ok(BondEffect::NpCharge),
        b"Base" => Ok(BondEffect::Base),
        b"None" => Ok(BondEffect::None),
        _ => Err(Bad),
    }
}

fn d_slot(tape: &[u8], at: usize) -> Decoded<FriendSlot> {
    let (mut deck, mut class, mut svt) = (None, None, None);
    let mut s = FriendSlot {
        deck_id: 0,
        class_id: 0,
        svt_id: 0,
        lv: 0,
        np: 0,
        skills: Vec::new(),
        appends: NO_APPENDS.to_vec(),
        ce_id: 0,
        ce_limit_count: 0,
        ce_lv: 0,
        ce2_id: None,
        ce2_limit_count: None,
        ce2_lv: None,
        updated_at: 0,
        grand: false,
    };
    for e in live(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"deckId" => deck = Some(d_long(tape, v)?),
            b"classId" => class = Some(d_int(tape, v)?),
            b"svtId" => svt = Some(d_long(tape, v)?),
            b"lv" => s.lv = d_int(tape, v)?,
            b"np" => s.np = d_int(tape, v)?,
            b"skills" => s.skills = d_list(tape, v, d_int)?,
            b"appends" => s.appends = d_list(tape, v, |t, i| d_opt(t, i, d_int))?,
            b"ceId" => s.ce_id = d_long(tape, v)?,
            b"ceLimitCount" => s.ce_limit_count = d_int(tape, v)?,
            b"ceLv" => s.ce_lv = d_int(tape, v)?,
            b"ce2Id" => s.ce2_id = d_opt(tape, v, d_long)?,
            b"ce2LimitCount" => s.ce2_limit_count = d_opt(tape, v, d_int)?,
            b"ce2Lv" => s.ce2_lv = d_opt(tape, v, d_int)?,
            b"updatedAt" => s.updated_at = d_long(tape, v)?,
            b"grand" => s.grand = d_bool(tape, v)?,
            _ => return Err(Bad),
        }
    }
    s.deck_id = deck.ok_or(Bad)?;
    s.class_id = class.ok_or(Bad)?;
    s.svt_id = svt.ok_or(Bad)?;
    Ok(s)
}

fn d_grand(tape: &[u8], at: usize) -> Decoded<FriendGrandSlot> {
    let (mut seat, mut svt) = (None, None);
    let mut g = FriendGrandSlot {
        seat: 0,
        svt_id: 0,
        lv: 0,
        np: 0,
        skills: Vec::new(),
        appends: NO_APPENDS.to_vec(),
        ce1: FriendCe::default(),
        ce3: FriendCe::default(),
        bond_ce_id: None,
        bond_effect: BondEffect::None,
    };
    for e in live(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"seat" => seat = Some(d_int(tape, v)?),
            b"svtId" => svt = Some(d_long(tape, v)?),
            b"lv" => g.lv = d_int(tape, v)?,
            b"np" => g.np = d_int(tape, v)?,
            b"skills" => g.skills = d_list(tape, v, d_int)?,
            b"appends" => g.appends = d_list(tape, v, |t, i| d_opt(t, i, d_int))?,
            b"ce1" => g.ce1 = d_ce(tape, v)?,
            b"ce3" => g.ce3 = d_ce(tape, v)?,
            b"bondCeId" => g.bond_ce_id = d_opt(tape, v, d_long)?,
            b"bondEffect" => g.bond_effect = d_bond(tape, v)?,
            _ => return Err(Bad),
        }
    }
    g.seat = seat.ok_or(Bad)?;
    g.svt_id = svt.ok_or(Bad)?;
    Ok(g)
}

fn d_friend(tape: &[u8], at: usize) -> Decoded<Friend> {
    let mut user = None;
    let mut f = Friend::new(Vec::new());
    for e in live(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"userId" => user = Some(d_string(tape, v)?),
            b"name" => f.name = d_string(tape, v)?,
            b"lv" => f.lv = d_int(tape, v)?,
            b"friendCode" => f.friend_code = d_opt(tape, v, d_string)?,
            b"mainDeckIds" => f.main_deck_ids = d_list(tape, v, d_long)?,
            b"eventDeckIds" => f.event_deck_ids = d_list(tape, v, d_long)?,
            b"lastLogin" => f.last_login = d_long(tape, v)?,
            b"slots" => f.slots = d_list(tape, v, d_slot)?,
            b"grandSlots" => f.grand_slots = d_list(tape, v, d_grand)?,
            _ => return Err(Bad),
        }
    }
    f.user_id = user.ok_or(Bad)?;
    Ok(f)
}

fn decode_roster(tape: &[u8]) -> Decoded<FriendRoster> {
    let mut roster = FriendRoster::default();
    for e in live(tape, d_object(tape, 0)?) {
        match e.key {
            b"updatedAt" => roster.updated_at = d_long(tape, e.value)?,
            b"friends" => {
                let mut friends = Vec::new();
                for f in live(tape, d_object(tape, e.value)?) {
                    friends.push(Arc::new(RosterEntry::new(
                        owned(f.key),
                        d_friend(tape, f.value)?,
                    )));
                }
                roster.friends = friends;
            }
            _ => return Err(Bad),
        }
    }
    Ok(roster)
}
