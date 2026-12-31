use crate::budget::Budget;
use crate::element::{
    array, content, field, is_blank, is_primitive, live, long, object, objects_in,
};
use crate::fallible::{self, NoRoom};
use crate::meter::{Meter, Metered, Over, arc_heap, inserted, pushed, set_heap, vec_heap};
use crate::response::ParsedResponse;
use crate::state::{
    Fault, READ_LIMIT, READ_MEMORY, STATE_CAP, decode_need, file_bytes, file_tape, temp_path,
};
use crate::store::{ARR, LIT, OBJ, STR, index_need, key_end};
use crate::write::{Count, Sink, items, occurrences, tag, text as escaped};
use std::collections::{HashMap, HashSet};
use std::io::{self, Read, Write};
use std::path::Path;
use std::sync::Arc;

pub const ROSTER_FILE: &str = "friends.json";

pub type Str = Vec<u8>;

type BoardScores = [Option<u8>; 18];
const NO_BOARDS: BoardScores = [None; 18];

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
    pub grand_known: bool,
    pub board_scores: BoardScores,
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
            grand_known: false,
            board_scores: NO_BOARDS,
        }
    }
}

#[derive(Debug, PartialEq, Eq)]
pub struct RosterEntry {
    pub key: Str,
    pub friend: Friend,
    written: usize,
    extra: usize,
    charge: usize,
    swell: usize,
}

impl RosterEntry {
    pub fn new(key: Str, friend: Friend) -> RosterEntry {
        let mut count = Count(0);
        write_entry(&key, &friend, &mut count);
        let mut tally = Tally::default();
        tally.members(1);
        friend_tally(&mut tally, &friend);
        let charge = entry_charge(&key, &friend);
        let swell = entry_swell(&key, &friend);
        RosterEntry {
            key,
            friend,
            written: usize::try_from(count.0).unwrap_or(usize::MAX),
            extra: tally.extra(),
            charge,
            swell,
        }
    }
}

#[derive(Default)]
struct Tally {
    plus: usize,
    commas: usize,
}

impl Tally {
    fn container(&mut self, items: usize) {
        self.plus = self.plus.saturating_add(3);
        self.commas = self.commas.saturating_add(items.saturating_sub(1));
    }

    fn members(&mut self, members: usize) {
        self.plus = self.plus.saturating_add(members.saturating_mul(2));
    }

    fn literals(&mut self, literals: usize) {
        self.plus = self.plus.saturating_add(literals.saturating_mul(2));
    }

    fn object(&mut self, members: usize, literals: usize) {
        self.container(members);
        self.members(members);
        self.literals(literals);
    }

    fn numbers(&mut self, items: usize) {
        self.container(items);
        self.literals(items);
    }

    fn extra(&self) -> usize {
        self.plus.saturating_sub(self.commas)
    }
}

fn count(flags: &[bool]) -> usize {
    flags.iter().filter(|&&f| f).count()
}

fn slot_tally(t: &mut Tally, s: &FriendSlot) {
    let literals = 3 + count(&[
        s.lv != 0,
        s.np != 0,
        s.ce_id != 0,
        s.ce_limit_count != 0,
        s.ce_lv != 0,
        s.ce2_id.is_some(),
        s.ce2_limit_count.is_some(),
        s.ce2_lv.is_some(),
        s.updated_at != 0,
        s.grand,
    ]);
    let skills = !s.skills.is_empty();
    let appends = s.appends.as_slice() != NO_APPENDS;
    t.object(literals + count(&[skills, appends]), literals);
    if skills {
        t.numbers(s.skills.len());
    }
    if appends {
        t.numbers(s.appends.len());
    }
}

fn ce_tally(t: &mut Tally, ce: &FriendCe) {
    let fields = count(&[ce.id != 0, ce.limit_count != 0, ce.lv != 0]);
    t.object(fields, fields);
}

fn grand_tally(t: &mut Tally, g: &FriendGrandSlot) {
    let literals = 2 + count(&[g.lv != 0, g.np != 0, g.bond_ce_id.is_some()]);
    let skills = !g.skills.is_empty();
    let appends = g.appends.as_slice() != NO_APPENDS;
    let ce1 = g.ce1 != FriendCe::default();
    let ce3 = g.ce3 != FriendCe::default();
    let bond = g.bond_effect != BondEffect::None;
    t.object(
        literals + count(&[skills, appends, ce1, ce3, bond]),
        literals,
    );
    if skills {
        t.numbers(g.skills.len());
    }
    if appends {
        t.numbers(g.appends.len());
    }
    if ce1 {
        ce_tally(t, &g.ce1);
    }
    if ce3 {
        ce_tally(t, &g.ce3);
    }
}

fn friend_tally(t: &mut Tally, f: &Friend) {
    let literals = count(&[f.lv != 0, f.last_login != 0, f.grand_known]);
    let main = !f.main_deck_ids.is_empty();
    let event = !f.event_deck_ids.is_empty();
    let slots = !f.slots.is_empty();
    let grand = !f.grand_slots.is_empty();
    let boards = f.board_scores != NO_BOARDS;
    let strings = 1 + count(&[!f.name.is_empty(), f.friend_code.is_some()]);
    t.object(
        strings + literals + count(&[main, event, slots, grand, boards]),
        literals,
    );
    if main {
        t.numbers(f.main_deck_ids.len());
    }
    if event {
        t.numbers(f.event_deck_ids.len());
    }
    if slots {
        t.container(f.slots.len());
        f.slots.iter().for_each(|s| slot_tally(t, s));
    }
    if boards {
        t.numbers(f.board_scores.len());
    }
    if grand {
        t.container(f.grand_slots.len());
        f.grand_slots.iter().for_each(|g| grand_tally(t, g));
    }
}

const ROSTER_DEPTH: usize = 6;

fn text_charge(text: &[u8]) -> usize {
    if std::str::from_utf8(text).is_ok() {
        text.len()
    } else {
        text.len().saturating_mul(3)
    }
}

fn appends_charge(appends: &[Option<i32>]) -> usize {
    let kept = NO_APPENDS.len() * std::mem::size_of::<Option<i32>>();
    if appends == NO_APPENDS {
        kept
    } else {
        kept.saturating_add(pushed::<Option<i32>>(appends.len()))
    }
}

fn slot_charge(s: &FriendSlot) -> usize {
    appends_charge(&s.appends).saturating_add(pushed::<i32>(s.skills.len()))
}

fn grand_charge(g: &FriendGrandSlot) -> usize {
    let bond = if g.bond_effect == BondEffect::None {
        0
    } else {
        g.bond_effect.name().len()
    };
    appends_charge(&g.appends)
        .saturating_add(pushed::<i32>(g.skills.len()))
        .saturating_add(bond)
}

fn entry_charge(key: &[u8], f: &Friend) -> usize {
    text_charge(key)
        .saturating_mul(2)
        .saturating_add(text_charge(&f.user_id))
        .saturating_add(text_charge(&f.name))
        .saturating_add(f.friend_code.as_deref().map_or(0, text_charge))
        .saturating_add(pushed::<i64>(f.main_deck_ids.len()))
        .saturating_add(pushed::<i64>(f.event_deck_ids.len()))
        .saturating_add(pushed::<FriendSlot>(f.slots.len()))
        .saturating_add(sum(&f.slots, slot_charge))
        .saturating_add(pushed::<FriendGrandSlot>(f.grand_slots.len()))
        .saturating_add(sum(&f.grand_slots, grand_charge))
        .saturating_add(arc_heap::<RosterEntry>())
}

fn entry_swell(key: &[u8], f: &Friend) -> usize {
    [
        key,
        f.user_id.as_slice(),
        f.name.as_slice(),
        f.friend_code.as_deref().unwrap_or_default(),
    ]
    .iter()
    .map(|text| text_charge(text) - text.len())
    .fold(0, usize::saturating_add)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct ReadBack {
    pub(crate) held: usize,
    pub(crate) tape: usize,
    pub(crate) charge: usize,
    pub(crate) need: usize,
}

#[derive(Clone, Debug, Default)]
pub struct FriendRoster {
    pub updated_at: i64,
    pub friends: Vec<Arc<RosterEntry>>,
}

impl PartialEq for FriendRoster {
    fn eq(&self, other: &FriendRoster) -> bool {
        match self.same(other) {
            Ok(same) => same,
            Err(_) => self.same_in_place(other),
        }
    }
}

impl Eq for FriendRoster {}

impl FriendRoster {
    pub fn same(&self, other: &FriendRoster) -> Result<bool, RosterFailure> {
        if self.updated_at != other.updated_at || self.friends.len() != other.friends.len() {
            return Ok(false);
        }
        let mut mine: HashMap<&[u8], &Friend> = HashMap::new();
        fallible::map_room(&mut mine, self.friends.len())?;
        for e in &self.friends {
            mine.insert(e.key.as_slice(), &e.friend);
        }
        Ok(mine.len() == other.friends.len()
            && other
                .friends
                .iter()
                .all(|e| mine.get(e.key.as_slice()) == Some(&&e.friend)))
    }

    fn same_in_place(&self, other: &FriendRoster) -> bool {
        if self.updated_at != other.updated_at || self.friends.len() != other.friends.len() {
            return false;
        }
        let distinct = self.friends.iter().enumerate().all(|(i, e)| {
            self.friends
                .iter()
                .skip(i + 1)
                .all(|later| later.key != e.key)
        });
        distinct
            && other.friends.iter().all(|e| {
                self.friends
                    .iter()
                    .find(|mine| mine.key == e.key)
                    .is_some_and(|mine| mine.friend == e.friend)
            })
    }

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

    pub(crate) fn read_back(&self) -> ReadBack {
        let count = self.friends.len();
        let dated = usize::from(self.updated_at != 0);
        let mut root = Tally::default();
        root.object(dated + usize::from(count > 0), dated);
        if count > 0 {
            root.container(count);
        }
        let mut held = self.held_bytes();
        let mut tape = held.saturating_add(root.plus);
        let mut charge = 0usize;
        if count > 0 {
            for entry in &self.friends {
                held = held.saturating_add(entry.swell);
                tape = tape.saturating_add(entry.extra);
                charge = charge.saturating_add(entry.charge);
            }
            charge = charge
                .saturating_add(pushed::<Arc<RosterEntry>>(count))
                .saturating_add(inserted::<Str, usize>(count));
        }
        let tape = tape.saturating_sub(root.commas);
        ReadBack {
            held,
            tape,
            charge,
            need: decode_need(tape, index_need(count), ROSTER_DEPTH),
        }
    }

    pub(crate) fn fits_read(&self, cap: usize, memory: usize) -> bool {
        let back = self.read_back();
        back.held <= cap && back.charge <= memory && back.need <= memory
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
    grand_known: bool,
    board_scores: BoardScores,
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

fn has_leader_class(tape: &[u8], class: Option<usize>) -> bool {
    long(tape, class).is_some_and(|id| i32::try_from(id).is_ok())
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
    let Some(seat @ (1..=11 | 10001..=10011)) = long(tape, seat) else {
        return Ok(None);
    };
    if support.svt_id < 0 {
        return Ok(None);
    }
    Ok(Some(FriendGrandSlot {
        seat: seat as i32,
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

fn distinct_slots(mut slots: Vec<FriendSlot>) -> Result<Vec<FriendSlot>, NoRoom> {
    let mut seen: HashSet<(i64, i32)> = HashSet::new();
    fallible::set_room(&mut seen, slots.len())?;
    slots.retain(|s| seen.insert((s.deck_id, s.class_id)));
    Ok(slots)
}

fn slot_copy(s: &FriendSlot) -> Result<FriendSlot, NoRoom> {
    Ok(FriendSlot {
        skills: fallible::copied(&s.skills)?,
        appends: fallible::copied(&s.appends)?,
        ..*s
    })
}

fn grand_copy(g: &FriendGrandSlot) -> Result<FriendGrandSlot, NoRoom> {
    Ok(FriendGrandSlot {
        skills: fallible::copied(&g.skills)?,
        appends: fallible::copied(&g.appends)?,
        ..*g
    })
}

fn grands_copy(list: &[FriendGrandSlot]) -> Result<Vec<FriendGrandSlot>, NoRoom> {
    let mut out = Vec::new();
    fallible::reserve_exact(&mut out, list.len())?;
    for g in list {
        out.push(grand_copy(g)?);
    }
    Ok(out)
}

fn friend_copy(f: &Friend) -> Result<Friend, NoRoom> {
    let mut slots = Vec::new();
    fallible::reserve_exact(&mut slots, f.slots.len())?;
    for s in &f.slots {
        slots.push(slot_copy(s)?);
    }
    Ok(Friend {
        user_id: fallible::copied(&f.user_id)?,
        name: fallible::copied(&f.name)?,
        lv: f.lv,
        friend_code: f.friend_code.as_deref().map(fallible::copied).transpose()?,
        main_deck_ids: fallible::copied(&f.main_deck_ids)?,
        event_deck_ids: fallible::copied(&f.event_deck_ids)?,
        last_login: f.last_login,
        slots,
        grand_slots: grands_copy(&f.grand_slots)?,
        grand_known: f.grand_known,
        board_scores: f.board_scores,
    })
}

fn grand_slots(
    m: &mut Meter,
    tape: &[u8],
    at: Option<usize>,
) -> Metered<(Vec<FriendGrandSlot>, bool)> {
    let mut out = Vec::new();
    let mut known = true;
    let mut add = |row| -> Metered<()> {
        if tag(tape, row) == OBJ
            && let Some(g) = grand_slot(m, tape, row)?
        {
            if !out
                .iter()
                .any(|prev: &FriendGrandSlot| prev.seat % 10000 == g.seat % 10000)
            {
                m.push(&mut out, g)?;
            } else {
                known = false;
            }
        } else {
            known = false;
        }
        Ok(())
    };
    match at.map(|v| (tag(tape, v), v)) {
        Some((ARR, a)) => items(tape, a).try_for_each(add)?,
        Some((OBJ, o)) => live(tape, o).try_for_each(|e| add(e.value))?,
        _ => known = false,
    }
    Ok((out, known))
}

fn board_limit(index: usize) -> u8 {
    if index < 9 { 62 } else { 16 }
}

fn board_scores(tape: &[u8], at: Option<usize>) -> BoardScores {
    let mut scores = NO_BOARDS;
    let Some(list) = array(tape, at) else {
        return scores;
    };
    for row in objects_in(tape, list) {
        let [base, squares] = gather(tape, row, &[b"classBoardBaseId", b"squareIds"]);
        let index = match long(tape, base) {
            Some(id @ 1..=9) => id - 1,
            Some(id @ 10001..=10009) => id - 10001 + 9,
            _ => continue,
        } as usize;
        let Some(ids) = array(tape, squares) else {
            continue;
        };
        let count = items(tape, ids).try_fold(0u8, |count, id| {
            long(tape, Some(id))?;
            (count < board_limit(index)).then_some(count + 1)
        });
        if let Some(score) = scores.get_mut(index) {
            *score = (*score).max(count);
        }
    }
    scores
}

const ROW_FIELDS: [&[u8]; 10] = [
    b"userId",
    b"userName",
    b"userLv",
    b"friendCode",
    b"mainSupportDeckIds",
    b"eventSupportDeckIds",
    b"userSvtLeaderHash",
    b"eventUserSvtLeaderHash",
    b"userSvtGrandHash",
    b"userClassBoardInfo",
];

fn top_friend(m: &mut Meter, tape: &[u8], id: &[u8], f: &[Option<usize>; 10]) -> Metered<Friend> {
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
        boards,
    ] = *f;
    let (grand_slots, grand_known) = grand_slots(m, tape, grand)?;
    let mut all = slot_objects(m, tape, leaders)?;
    for s in slot_objects(m, tape, event_leaders)? {
        m.push(&mut all, s)?;
    }
    let mut seen: HashSet<(i64, i32)> = HashSet::new();
    let mut slots = Vec::new();
    let mut unplaced = None;
    for &s in &all {
        let fields = gather_by(tape, s, slot_field);
        if fields[4].is_none() && fields[5].is_none() && unplaced.is_none() {
            unplaced = slot_of(m, tape, &fields)?;
        } else if has_leader_class(tape, fields[5])
            && let Some(slot) = slot_of(m, tape, &fields)?
            && m.set_insert(&mut seen, (slot.deck_id, slot.class_id))?
        {
            m.push(&mut slots, slot)?;
        }
    }
    if !seen.contains(&(0, 0))
        && let Some(slot) = unplaced
    {
        m.push(&mut slots, slot)?;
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
        grand_slots,
        grand_known,
        board_scores: board_scores(tape, boards),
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

fn group(
    m: &mut Meter,
    tape: &[u8],
    objects: &[usize],
    listed: &[i64],
    main_fresh: &[FriendSlot],
) -> Metered<Option<Group>> {
    if objects.is_empty() {
        return Ok(None);
    }
    let mut replaced: HashSet<i64> = HashSet::new();
    for &id in listed {
        m.set_insert(&mut replaced, id)?;
    }
    for slot in main_fresh {
        replaced.remove(&slot.deck_id);
    }
    for &o in objects {
        if !has_leader_class(tape, field(tape, o, b"classId"))
            && let Some(id) = long(tape, field(tape, o, b"supportDeckId"))
        {
            replaced.remove(&id);
        }
    }
    let mut fresh = Vec::new();
    for &o in objects {
        let fields = gather_by(tape, o, slot_field);
        if !has_leader_class(tape, fields[5]) {
            continue;
        }
        if let Some(id) = long(tape, fields[4]) {
            m.set_insert(&mut replaced, id)?;
        }
        if let Some(slot) = slot_of(m, tape, &fields)? {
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
                boards,
            ] = f;
            let (grand_slots, grand_known) = grand_slots(m, tape, grand)?;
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
            let main_group = group(m, tape, &main_objects, &main_ids, &[])?;
            let main_fresh = main_group.as_ref().map_or(&[][..], |g| g.fresh.as_slice());
            let event_group = group(m, tape, &event_objects, &event_ids, main_fresh)?;
            let info = FollowerInfo {
                user_id: optional_copy(m, string(tape, user))?,
                name: optional_copy(m, string(tape, name))?,
                lv: long(tape, lv),
                friend_code: optional_copy(m, string(tape, code).filter(|c| !is_blank(c)))?,
                grand: grand.map(|_| grand_slots),
                grand_known,
                board_scores: board_scores(tape, boards),
                groups: [main_group, event_group],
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

impl From<NoRoom> for RosterFailure {
    fn from(_: NoRoom) -> RosterFailure {
        RosterFailure::OutOfMemory
    }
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
            let friends = match fallible::copied(friends) {
                Ok(friends) => friends,
                Err(NoRoom) => return RosterUpdate::Failure(RosterFailure::OutOfMemory),
            };
            let next = FriendRoster {
                updated_at: top.server_time.unwrap_or(now),
                friends,
            };
            match previous.map(|p| p.same(&next)) {
                Some(Ok(true)) => return RosterUpdate::NoChange,
                Some(Err(failure)) => return RosterUpdate::Failure(failure),
                Some(Ok(false)) | None => {}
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
                Ok(Some(next)) => next,
                Ok(None) => return RosterUpdate::NoChange,
                Err(failure) => return RosterUpdate::Failure(failure),
            }
        }
    };
    let held_bytes = next.held_bytes();
    if held_bytes.saturating_add(held_elsewhere) > STATE_CAP
        || !next.fits_read(STATE_CAP, READ_MEMORY)
    {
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
) -> Result<Option<FriendRoster>, RosterFailure> {
    if infos.is_empty() {
        return Ok(None);
    }
    let mut list = fallible::copied(&previous.friends)?;
    let mut index: HashMap<&[u8], usize> = HashMap::new();
    fallible::map_room(&mut index, previous.friends.len())?;
    for (i, e) in previous.friends.iter().enumerate() {
        index.insert(e.key.as_slice(), i);
    }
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
            Some(entry) => friend_copy(&entry.friend)?,
            None => Friend::new(fallible::copied(id)?),
        };
        if let Some(name) = &info.name {
            friend.name = fallible::copied(name)?;
        }
        if let Some(lv) = info.lv {
            friend.lv = lv as i32;
        }
        if let Some(code) = &info.friend_code {
            friend.friend_code = Some(fallible::copied(code)?);
        }
        if let Some(grand) = &info.grand {
            friend.grand_slots = grands_copy(grand)?;
            friend.grand_known = info.grand_known;
        }
        for (current, score) in friend.board_scores.iter_mut().zip(info.board_scores) {
            if score.is_some() {
                *current = score;
            }
        }
        if !info.main_ids.is_empty() {
            friend.main_deck_ids = fallible::copied(&info.main_ids)?;
        }
        if !info.event_ids.is_empty() {
            friend.event_deck_ids = fallible::copied(&info.event_ids)?;
        }
        let mut slots = std::mem::take(&mut friend.slots);
        for group in info.groups.iter().flatten() {
            slots.retain(|s| !group.replaced.contains(&s.deck_id));
            fallible::reserve(&mut slots, group.fresh.len())?;
            for s in &group.fresh {
                slots.push(slot_copy(s)?);
            }
        }
        friend.slots = distinct_slots(slots)?;
        friend.last_login = friend.last_login.max(info.last_login);
        match at {
            Some(i) => {
                if let Some(slot) = list.get_mut(i) {
                    let key = fallible::copied(&slot.key)?;
                    *slot = Arc::new(RosterEntry::new(key, friend));
                }
                fallible::push(&mut touched, i)?;
            }
            None => {
                let key = fallible::copied(id)?;
                fallible::map_room(&mut index, 1)?;
                index.insert(id, list.len());
                fallible::push(&mut list, Arc::new(RosterEntry::new(key, friend)))?;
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
    Ok(changed.then_some(FriendRoster {
        updated_at: previous.updated_at,
        friends: list,
    }))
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

fn optional_numbers<S: Sink, T: Copy + Into<i64>>(values: &[Option<T>], sink: &mut S) {
    sink.put(b"[");
    for (i, v) in values.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        match v {
            Some(v) => integer((*v).into(), sink),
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
        optional_numbers(&s.appends, f.key(b"appends"));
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
        optional_numbers(&g.appends, f.key(b"appends"));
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
    if friend.grand_known {
        f.key(b"grandKnown").put(b"true");
    }
    if friend.board_scores != NO_BOARDS {
        optional_numbers(&friend.board_scores, f.key(b"boardScores"));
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
    read_friends_file_capped(path, STATE_CAP)
}

pub fn read_friends_file_capped(path: &Path, cap: usize) -> ReadRoster {
    let Ok(file) = std::fs::File::open(path) else {
        return ReadRoster::Unreadable;
    };
    let Ok(meta) = file.metadata() else {
        return ReadRoster::Unreadable;
    };
    if !meta.is_file() {
        return ReadRoster::Unreadable;
    }
    read_friends_from(file, meta.len(), cap)
}

fn read_friends_from<R: Read>(source: R, len: u64, cap: usize) -> ReadRoster {
    match file_bytes(source, len, READ_LIMIT) {
        Ok(bytes) => read_friends_with_cap(&bytes, cap),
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

fn d_boards(tape: &[u8], at: usize) -> BoardScores {
    if tag(tape, at) != ARR {
        return NO_BOARDS;
    }
    let mut values = items(tape, at);
    let mut scores = NO_BOARDS;
    for (i, score) in scores.iter_mut().enumerate() {
        let Some(value) = values.next() else {
            return NO_BOARDS;
        };
        *score = long(tape, Some(value))
            .and_then(|count| u8::try_from(count).ok())
            .filter(|&count| count <= board_limit(i));
    }
    if values.next().is_some() {
        return NO_BOARDS;
    }
    scores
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
            b"grandKnown" => f.grand_known = d_bool(tape, v)?,
            b"boardScores" => f.board_scores = d_boards(tape, v),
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

    fn metadata(previous: Option<&FriendRoster>, fields: &str) -> Arc<FriendRoster> {
        let (path, table) = if previous.is_some() {
            (
                "follower/list",
                format!(
                    r#""userFollower":[{{"followerInfo":[{{"type":1,"userId":"1",{fields}}}]}}]"#
                ),
            )
        } else {
            (
                "friend/top",
                format!(r#""otherUserGame":[{{"userId":"1",{fields}}}]"#),
            )
        };
        let body = format!(r#"{{"cache":{{"updated":{{{table}}}}}}}"#);
        let parsed = crate::parse_response(path, body.as_bytes(), None).unwrap();
        match update(previous, &parsed, 0, true, 0) {
            RosterUpdate::Changed(change) => change.roster,
            _ => panic!(),
        }
    }

    #[test]
    fn board_counts_ignore_bad_entries_and_partial_refreshes_keep_other_boards() {
        let fields = format!(
            r#""userClassBoardInfo":[
            {{"classBoardBaseId":1,"squareIds":[{}]}},
            {{"classBoardBaseId":1,"squareIds":[1]}},
            {{"classBoardBaseId":2,"squareIds":[{}]}},
            {{"classBoardBaseId":3,"squareIds":[false]}},
            {{"classBoardBaseId":4}},
            {{"classBoardBaseId":9,"squareIds":[]}},
            {{"classBoardBaseId":10001,"squareIds":[{}]}},
            {{"classBoardBaseId":10002,"squareIds":[{}]}},
            {{"classBoardBaseId":10009,"squareIds":["1"]}},
            {{"classBoardBaseId":10010,"squareIds":[1]}}
        ]"#,
            "1,".repeat(61) + "1",
            "1,".repeat(62) + "1",
            "1,".repeat(15) + "1",
            "1,".repeat(16) + "1"
        );
        let roster = metadata(None, &fields);
        let json = String::from_utf8(roster.to_bytes().unwrap()).unwrap();
        assert!(json.contains(r#""boardScores":[62,null,null,null,null,null,null,null,0,16,null,null,null,null,null,null,null,1]"#),"{json}");
        let patch = metadata(
            Some(&roster),
            r#""userClassBoardInfo":[{"classBoardBaseId":1,"squareIds":[]},{"classBoardBaseId":2,"squareIds":[1,2]}]"#,
        );
        let named = metadata(Some(&patch), r#""userName":"B""#);
        let json = String::from_utf8(named.to_bytes().unwrap()).unwrap();
        assert!(json.contains(r#""boardScores":[0,2,null,null,null,null,null,null,0,16,null,null,null,null,null,null,null,1]"#));
    }

    #[test]
    fn only_complete_grand_hashes_establish_vacancies() {
        for hash in [
            "[]",
            "{}",
            r#"[{"grandGraphId":1,"svtId":3},{"grandGraphId":10011,"svtId":4}]"#,
        ] {
            let roster = metadata(None, &format!(r#""userSvtGrandHash":{hash}"#));
            let named = metadata(Some(&roster), r#""userName":"B""#);
            let json = String::from_utf8(named.to_bytes().unwrap()).unwrap();
            assert!(json.contains(r#""grandKnown":true"#), "{json}");
            let cleared = metadata(Some(&named), r#""userSvtGrandHash":null"#);
            let json = String::from_utf8(cleared.to_bytes().unwrap()).unwrap();
            assert!(!json.contains("grandKnown") && !json.contains("grandSlots"));
            let refreshed = metadata(Some(&cleared), r#""userSvtGrandHash":{}"#);
            assert_eq!(
                refreshed,
                metadata(None, r#""userName":"B","userSvtGrandHash":[]"#)
            );
        }
    }

    #[test]
    fn malformed_grand_hash_keeps_only_valid_distinct_seats_without_claiming_vacancies() {
        let roster = metadata(
            None,
            r#""userSvtGrandHash":[null,{"grandGraphId":11,"svtId":5},{"grandGraphId":10011,"svtId":6},{"grandGraphId":12,"svtId":7},{"grandGraphId":4294967297,"svtId":8}]"#,
        );
        let friend = roster.get(b"1").unwrap();
        assert_eq!(friend.grand_slots.len(), 1);
        assert_eq!(friend.grand_slots.first().unwrap().svt_id, 5);
        assert!(
            !String::from_utf8(roster.to_bytes().unwrap())
                .unwrap()
                .contains("grandKnown")
        );
    }

    #[test]
    fn missing_class_does_not_replace_an_explicit_all_slot() {
        let roster = metadata(
            None,
            r#""userSvtLeaderHash":[{"svtId":5},{"svtId":6,"classId":4294967296},{"svtId":7,"classId":0}]"#,
        );
        let friend = roster.get(b"1").unwrap();
        assert_eq!(friend.slots.len(), 1);
        assert_eq!(friend.slots.first().unwrap().svt_id, 7);
    }

    #[test]
    fn malformed_board_cache_does_not_hide_the_roster() {
        for scores in [
            "[]",
            "[1]",
            "[1,2,3,4,5,6,7,8,9,1,2,3,4,5,6,7,8,9,1]",
            "null",
            "[1,63,-1,null,null,null,null,null,null,17,16,null,null,null,null,null,null,0]",
        ] {
            let json = format!(r#"{{"friends":{{"1":{{"userId":"1","boardScores":{scores}}}}}}}"#);
            let ReadRoster::Loaded(roster) = read_friends(json.as_bytes()) else {
                panic!("{scores}")
            };
            let friend = roster.get(b"1").unwrap();
            if scores.contains("63") {
                assert_eq!(
                    friend.board_scores,
                    [
                        Some(1),
                        None,
                        None,
                        None,
                        None,
                        None,
                        None,
                        None,
                        None,
                        None,
                        Some(16),
                        None,
                        None,
                        None,
                        None,
                        None,
                        None,
                        Some(0)
                    ]
                );
            } else {
                assert_eq!(friend.board_scores, NO_BOARDS);
            }
        }
    }

    #[test]
    fn malformed_classes_alone_cannot_replace_follower_decks() {
        let original = metadata(
            None,
            r#""userSvtLeaderHash":[{"supportDeckId":101,"classId":0,"svtId":1},{"supportDeckId":102,"classId":1,"svtId":2},{"supportDeckId":102,"classId":2,"svtId":3}],
            "eventUserSvtLeaderHash":[{"supportDeckId":201,"classId":0,"svtId":4},{"supportDeckId":202,"classId":1,"svtId":5}]"#,
        );
        let ids = |roster: &FriendRoster| {
            let mut ids = roster
                .get(b"1")
                .unwrap()
                .slots
                .iter()
                .map(|slot| slot.svt_id)
                .collect::<Vec<_>>();
            ids.sort_unstable();
            ids
        };
        for listed in [
            "",
            r#""mainSupportDeckIds":[101,102],"eventSupportDeckIds":[201,202],"#,
        ] {
            let patch = metadata(
                Some(&original),
                &format!(
                    r#"{listed}
                "userSvtLeaderHash":[{{"supportDeckId":101,"svtId":6}},{{"supportDeckId":102,"classId":1,"svtId":7}}],
                "eventUserSvtLeaderHash":[{{"supportDeckId":201,"classId":4294967296,"svtId":8}},{{"supportDeckId":202,"classId":1,"svtId":0}}]"#
                ),
            );
            assert_eq!(ids(&patch), [1, 4, 7]);
            let fixed = metadata(
                Some(&patch),
                r#""mainSupportDeckIds":[101,102],"eventSupportDeckIds":[201,202],
                "userSvtLeaderHash":[{"supportDeckId":101,"svtId":6},{"supportDeckId":101,"classId":0,"svtId":9}],
                "eventUserSvtLeaderHash":[{"supportDeckId":201,"classId":0,"svtId":10},{"supportDeckId":201,"classId":4294967296,"svtId":8}]"#,
            );
            assert_eq!(ids(&fixed), [9, 10]);
        }
    }

    #[test]
    fn only_explicit_event_rows_override_shared_main_deck_updates() {
        let old = metadata(
            None,
            r#""userSvtLeaderHash":[{"supportDeckId":1,"classId":8,"svtId":300}]"#,
        );
        let shared = r#",{"supportDeckId":1,"classId":8,"svtId":301}"#;
        let ids = |main: &str, event: &str| {
            let patch = metadata(
                Some(&old),
                &format!(
                    r#""mainSupportDeckIds":[1,2,3],"eventSupportDeckIds":[1,4,5],
                "userSvtLeaderHash":[{{"supportDeckId":2,"classId":8,"svtId":302}},{{"supportDeckId":3,"classId":8,"svtId":303}}{main}],
                "eventUserSvtLeaderHash":[{{"supportDeckId":4,"classId":8,"svtId":304}},{{"supportDeckId":5,"classId":8,"svtId":305}}{event}]"#
                ),
            );
            let mut ids = patch
                .get(b"1")
                .unwrap()
                .slots
                .iter()
                .map(|slot| slot.svt_id)
                .collect::<Vec<_>>();
            ids.sort_unstable();
            ids
        };
        let all = [301, 302, 303, 304, 305];
        let unshared = [302, 303, 304, 305];
        assert_eq!(ids(shared, ""), all);
        assert_eq!(ids("", shared), all);
        assert_eq!(ids("", ""), unshared);
        assert_eq!(ids(shared, r#",{"supportDeckId":1,"svtId":310}"#), all);
        assert_eq!(
            ids(shared, r#",{"supportDeckId":1,"classId":8,"svtId":310}"#),
            [302, 303, 304, 305, 310]
        );
        assert_eq!(
            ids(shared, r#",{"supportDeckId":1,"classId":8,"svtId":0}"#),
            unshared
        );
    }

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
            read_friends_from(&mut source, READ_LIMIT + 1, STATE_CAP),
            ReadRoster::TooLarge
        );
        assert_eq!(source.0, 0);
        let text = br#"{"updatedAt":5,"friends":{"11":{"userId":"11"}}}"#;
        assert!(matches!(
            read_friends_from(&text[..], text.len() as u64, STATE_CAP),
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

    #[derive(Clone, Copy, Debug)]
    enum Kind {
        Real(usize),
        Minimal(usize),
        Bare,
        Grand,
        Odd,
    }

    const KINDS: [Kind; 7] = [
        Kind::Real(8),
        Kind::Real(1),
        Kind::Minimal(8),
        Kind::Minimal(1),
        Kind::Bare,
        Kind::Grand,
        Kind::Odd,
    ];

    fn real_slot(deck: i64) -> FriendSlot {
        FriendSlot {
            deck_id: deck,
            class_id: 1 + (deck % 7) as i32,
            svt_id: 100_100 + deck,
            lv: 90,
            np: 5,
            skills: vec![10, 10, 10],
            appends: vec![Some(10), None, None, Some(1), None],
            ce_id: 9_400_340,
            ce_limit_count: 4,
            ce_lv: 100,
            ce2_id: Some(9_400_350),
            ce2_limit_count: Some(4),
            ce2_lv: Some(100),
            updated_at: 1_765_000_000,
            grand: deck % 2 == 0,
        }
    }

    fn minimal_slot(deck: i64) -> FriendSlot {
        FriendSlot {
            deck_id: deck,
            class_id: 1,
            svt_id: 100_100,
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
        }
    }

    fn grand_slot(seat: i32) -> FriendGrandSlot {
        FriendGrandSlot {
            seat,
            svt_id: 2_000_000 + i64::from(seat),
            lv: 120,
            np: 5,
            skills: vec![10, 10, 10],
            appends: vec![Some(10), Some(10), None, None, Some(1)],
            ce1: FriendCe {
                id: 9_400_340,
                limit_count: 4,
                lv: 100,
            },
            ce3: FriendCe {
                id: 0,
                limit_count: 4,
                lv: 0,
            },
            bond_ce_id: Some(9_300_000),
            bond_effect: BondEffect::NpCharge,
        }
    }

    fn friend_of(kind: Kind, i: usize) -> (Str, Friend) {
        let key = format!("{}", 100_000_000 + i).into_bytes();
        let mut f = Friend::new(key.clone());
        match kind {
            Kind::Real(slots) => {
                f.name = "マシュ・キリエライト".as_bytes().to_vec();
                f.lv = 160;
                f.friend_code = Some(b"123456789".to_vec());
                f.main_deck_ids = vec![1, 2, 3];
                f.event_deck_ids = vec![4];
                f.last_login = 1_765_000_000;
                f.slots = (0..slots as i64).map(real_slot).collect();
            }
            Kind::Minimal(slots) => {
                f.slots = (0..slots as i64).map(minimal_slot).collect();
            }
            Kind::Bare => {}
            Kind::Grand => {
                f.name = b"Grand".to_vec();
                f.grand_known = true;
                f.board_scores = [Some(16); 18];
                f.board_scores[0] = None;
                f.grand_slots = (1..=3).map(grand_slot).collect();
            }
            Kind::Odd => {
                f.name = vec![b'a', 0xED, 0xA0, 0x80, b'"', 0x01, 0xFE, 0xC3];
                f.friend_code = Some(Vec::new());
                f.slots = vec![FriendSlot {
                    appends: Vec::new(),
                    skills: vec![-1],
                    ..minimal_slot(-9)
                }];
            }
        }
        (key, f)
    }

    fn roster_of(kind: Kind, friends: usize) -> FriendRoster {
        FriendRoster {
            updated_at: 1_765_000_000,
            friends: (0..friends)
                .map(|i| {
                    let (key, friend) = friend_of(kind, i);
                    Arc::new(RosterEntry::new(key, friend))
                })
                .collect(),
        }
    }

    fn read_charge(bytes: &[u8]) -> (usize, usize, usize) {
        let budget = Budget::new(usize::MAX);
        let tape = file_tape(bytes, &budget).unwrap();
        let mut meter = Meter::new(usize::MAX);
        assert!(decode_roster(&mut meter, &tape).is_ok());
        (tape.len(), budget.peak(), meter.used())
    }

    #[test]
    fn the_read_of_a_written_roster_charges_what_its_entries_counted() {
        for kind in KINDS {
            for friends in [0, 1, 4, 5, 7, 8, 15, 16, 17, 28, 29, 100, 700] {
                let roster = roster_of(kind, friends);
                let back = roster.read_back();
                let bytes = roster.to_bytes().unwrap();
                let (tape, peak, used) = read_charge(&bytes);
                let read = read_friends(&bytes);
                let ReadRoster::Loaded(read) = read else {
                    panic!("{kind:?} {friends} did not read back");
                };
                assert!(back.need >= peak, "{kind:?} {friends}");
                if let Kind::Odd = kind {
                    assert!(back.tape >= tape, "{kind:?} {friends}");
                    assert!(back.charge >= used, "{kind:?} {friends}");
                    assert!(back.held >= read.held_bytes(), "{kind:?} {friends}");
                } else {
                    assert!(
                        back.need - peak <= (back.tape / 4).max(crate::store::TAPE_STEP),
                        "{kind:?} {friends} need {} peak {peak}",
                        back.need
                    );
                    assert_eq!(read, roster, "{kind:?} {friends}");
                    assert_eq!(back.tape, tape, "{kind:?} {friends}");
                    assert_eq!(back.charge, used, "{kind:?} {friends}");
                    assert_eq!(back.held, bytes.len(), "{kind:?} {friends}");
                }
            }
        }
    }

    fn largest_fitting(kind: Kind, cap: usize, memory: usize) -> usize {
        let fits = |friends: usize| roster_of(kind, friends).fits_read(cap, memory);
        let (mut low, mut high) = (0usize, 1usize);
        while fits(high) {
            low = high;
            high *= 2;
        }
        while high - low > 1 {
            let middle = low + (high - low) / 2;
            if fits(middle) {
                low = middle;
            } else {
                high = middle;
            }
        }
        low
    }

    #[test]
    fn every_roster_that_fits_its_read_reads_back_and_one_more_friend_does_not_fit() {
        let memory = 2 * 1024 * 1024;
        for cap in [memory, memory / 2, memory / 8] {
            for kind in KINDS {
                let friends = largest_fitting(kind, cap, memory);
                assert!(friends > 0, "{kind:?}");
                let roster = roster_of(kind, friends);
                let bytes = roster.to_bytes().unwrap();
                match read_friends_within(&bytes, cap, memory) {
                    ReadRoster::Loaded(read) => {
                        if !matches!(kind, Kind::Odd) {
                            assert_eq!(read, roster, "{kind:?} {friends}");
                        }
                    }
                    other => panic!("{kind:?} {friends} {cap} read as {other:?}"),
                }
                assert!(!roster_of(kind, friends + 1).fits_read(cap, memory));
            }
        }
    }

    fn top(friends: FriendRoster) -> ParsedResponse {
        ParsedResponse {
            response_text: None,
            sections: None,
            replaces_account: false,
            facts: Default::default(),
            friends: Some(Arc::new(FriendInput::Top(FriendTop {
                server_time: Some(friends.updated_at),
                friends: Some(friends.friends),
            }))),
            friend_fields: None,
            battle: None,
        }
    }

    #[test]
    fn an_update_that_would_not_read_back_is_too_large() {
        let kind = Kind::Minimal(1);
        let per_friend =
            roster_of(kind, 2).read_back().charge - roster_of(kind, 1).read_back().charge;
        let friends = READ_MEMORY / per_friend + 1;
        let roster = roster_of(kind, friends);
        assert!(roster.held_bytes() <= STATE_CAP / 2);
        let back = roster.read_back();
        assert!(back.charge > READ_MEMORY, "{back:?}");
        assert_eq!(
            update(None, &top(roster), 1, true, 0),
            RosterUpdate::Failure(RosterFailure::TooLarge)
        );
        let fewer = roster_of(kind, friends / 2);
        let RosterUpdate::Changed(changed) = update(None, &top(fewer), 1, true, 0) else {
            panic!("half the friends did not update");
        };
        assert_eq!(changed.friend_count, friends / 2);
    }

    fn decoded_charge(text: &str) -> usize {
        let tape = tape_of(text.as_bytes());
        let mut meter = Meter::new(usize::MAX);
        assert!(decode_roster(&mut meter, &tape).is_ok());
        meter.used()
    }

    fn bare_file(friends: usize, key_pad: usize) -> String {
        let mut out = String::from(r#"{"friends":{"#);
        for i in 0..friends {
            if i > 0 {
                out.push(',');
            }
            out.push_str(&format!(r#""{}{i}":{{"userId":""}}"#, "0".repeat(key_pad)));
        }
        out.push_str("}}");
        out
    }

    #[test]
    fn a_friends_read_counts_the_friend_index_as_it_grows() {
        let step = |friends: usize| decoded_charge(&bare_file(friends, 0));
        let entry = step(2) - step(1);
        let growth = step(8) - step(7) - entry;
        assert!(
            growth >= 8 * std::mem::size_of::<(Str, usize)>(),
            "entry {entry} growth {growth}"
        );
    }

    #[test]
    fn a_friends_read_counts_the_key_it_keeps_for_each_friend() {
        let pad = 1_000;
        let longer = decoded_charge(&bare_file(1, pad)) - decoded_charge(&bare_file(1, 0));
        assert_eq!(longer, 2 * pad);
    }

    #[test]
    fn a_slot_read_without_appends_counts_its_default_appends() {
        let without = decoded_charge(r#"{"friends":{"1":{"userId":""}}}"#);
        let slot = decoded_charge(
            r#"{"friends":{"1":{"userId":"","slots":[{"deckId":1,"classId":1,"svtId":1}]}}}"#,
        );
        assert_eq!(
            slot - without,
            pushed::<FriendSlot>(1) + NO_APPENDS.len() * std::mem::size_of::<Option<i32>>()
        );
    }

    #[test]
    #[ignore]
    fn every_app_written_roster_shape_reads_back_at_the_real_limits() {
        for kind in [
            Kind::Real(8),
            Kind::Real(1),
            Kind::Minimal(8),
            Kind::Minimal(1),
            Kind::Bare,
        ] {
            let friends = largest_fitting(kind, STATE_CAP, READ_MEMORY);
            let roster = roster_of(kind, friends);
            let back = roster.read_back();
            let bytes = roster.to_bytes().unwrap();
            let (tape, peak, used) = read_charge(&bytes);
            let loaded = matches!(read_friends(&bytes), ReadRoster::Loaded(_));
            let over = roster_of(kind, friends + 1).read_back();
            println!(
                "READBACK {kind:?} friends={friends} file={} held={} charge={} read_charge={used} tape={} read_tape={tape} need={} read_peak={peak} loaded={loaded} next_held={} next_charge={} next_need={}",
                bytes.len(),
                back.held,
                back.charge,
                back.tape,
                back.need,
                over.held,
                over.charge,
                over.need
            );
            assert!(loaded);
            assert!(back.charge >= used && back.need >= peak);
        }
    }

    fn friend_row(id: u32, lv: u32, updated_at: i64) -> String {
        format!(
            r#"{{"type":1,"userId":"{id}","userName":"Friend {id}","userLv":{lv},"friendCode":"123","mainSupportDeckIds":[1],"eventSupportDeckIds":[2],"userSvtLeaderHash":[{{"supportDeckId":1,"classId":1,"svtId":100200,"lv":90,"treasureDeviceLv":1,"skillLv1":10,"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{{"skillId":3001000,"skillLv":10}}],"equipTarget1":{{"svtId":9400340,"limitCount":4,"lv":100}},"updatedAt":{updated_at}}}],"userSvtGrandHash":[{{"supportDeckId":1,"classId":1,"svtId":100300,"lv":120,"treasureDeviceLv":1,"skillLv1":10,"skillLv2":10,"skillLv3":10,"grandGraphId":1,"appendPassiveSkill":[{{"skillId":3001000,"skillLv":10}}],"equipTarget1":{{"svtId":9400340,"limitCount":4,"lv":100}}}}]}}"#
        )
    }

    fn friend_top_body(second_lv: u32) -> ParsedResponse {
        let body = format!(
            r#"{{"response":[{{"nid":"friend","resCode":"00"}}],"cache":{{"replaced":{{"tblFriend":[{{"userId":"70001","friendId":"90001","status":3}},{{"userId":"70001","friendId":"90002","status":3}}]}},"updated":{{"otherUserGame":[{},{}]}},"serverTime":1800000000}}}}"#,
            friend_row(90001, 150, 1_799_990_000),
            friend_row(90002, second_lv, 1_799_990_000)
        );
        crate::parse_response("friend/top", body.as_bytes(), None).unwrap()
    }

    fn follower_list_body() -> ParsedResponse {
        let body = format!(
            r#"{{"response":[{{"nid":"follower","resCode":"00"}}],"cache":{{"updated":{{"userFollower":[{{"userId":"70001","followerInfo":[{},{},{}]}}]}}}}}}"#,
            friend_row(90001, 151, 1_799_999_000),
            friend_row(90003, 140, 1_799_999_000),
            friend_row(90004, 141, 1_799_999_000)
        );
        crate::parse_response("follower/list", body.as_bytes(), None).unwrap()
    }

    fn refused_one_by_one(work: impl Fn() -> RosterUpdate) -> usize {
        let (update, count) = fallible::inject::counted(None, &work);
        assert!(matches!(update, RosterUpdate::Changed(_)), "{update:?}");
        for k in 0..count {
            let (refused, _) = fallible::inject::counted(Some(k), &work);
            assert_eq!(
                refused,
                RosterUpdate::Failure(RosterFailure::OutOfMemory),
                "allocation {k}"
            );
        }
        count
    }

    #[test]
    fn every_input_sized_allocation_of_a_roster_update_is_counted_and_a_refused_one_is_out_of_memory()
     {
        let RosterUpdate::Changed(base) = update(None, &friend_top_body(150), 1, true, 0) else {
            panic!("the friend list made no roster");
        };
        assert_eq!(base.friend_count, 2);
        let top = friend_top_body(151);
        let followers = follower_list_body();
        let counts = [
            refused_one_by_one(|| update(None, &top, 1, true, 0)),
            refused_one_by_one(|| update(Some(&base.roster), &top, 1, true, 0)),
            refused_one_by_one(|| update(Some(&base.roster), &followers, 1, true, 0)),
        ];
        assert_eq!(counts, [1, 2, 53]);
    }

    #[test]
    fn a_roster_comparison_without_room_for_its_index_still_compares_every_friend() {
        let a = roster_of(Kind::Real(2), 30);
        let same = roster_of(Kind::Real(2), 30);
        let mut other = roster_of(Kind::Real(2), 30);
        let (key, mut friend) = friend_of(Kind::Real(2), 7);
        friend.lv = 1;
        *other.friends.get_mut(7).unwrap() = Arc::new(RosterEntry::new(key, friend));
        let mut twins = roster_of(Kind::Real(2), 30);
        let fifth = twins.friends.get(4).unwrap().clone();
        *twins.friends.get_mut(3).unwrap() = fifth;
        let pairs = [
            (&a, &same),
            (&a, &other),
            (&other, &a),
            (&twins, &a),
            (&a, &twins),
        ];
        for refuse in [None, Some(0)] {
            let got = pairs.map(|(x, y)| {
                let (equal, count) = fallible::inject::counted(refuse, || x == y);
                assert_eq!(count, 1);
                equal
            });
            assert_eq!(got, [true, false, false, false, true]);
        }
        assert_eq!(a.same(&same), Ok(true));
        let (refused, _) = fallible::inject::counted(Some(0), || a.same(&same));
        assert_eq!(refused, Err(RosterFailure::OutOfMemory));
    }
}
