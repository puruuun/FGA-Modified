use crate::battle::{BattleInput, BattleRead, BondRow, DeckRow, GainedItem, Ordered};
use crate::canon::{self, Kind, Malformed};
use crate::meter::{Meter, Metered, Over, vec_heap};
use crate::response::ParsedResponse;
use crate::rows::{self, fields, find, first_object, number, object, table};
use crate::state::{AccountState, STATE_CAP};
use crate::write::{Count, Sink, Writer};
use std::collections::HashMap;
use std::mem::size_of;

pub const GAINS_LIMIT: usize = crate::MAX_OUTPUT;
pub const OUTPUT_LIMIT: usize = crate::MAX_OUTPUT;
pub const RUN_LIMIT: usize = STATE_CAP;
pub const FRUIT_IDS: [i64; 4] = [100, 101, 102, 104];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum BattleFailure {
    TooLarge,
    OutOfMemory,
    Malformed,
}

impl From<Over> for BattleFailure {
    fn from(over: Over) -> BattleFailure {
        match over {
            Over::TooLarge => BattleFailure::TooLarge,
            Over::OutOfMemory => BattleFailure::OutOfMemory,
        }
    }
}

impl From<Malformed> for BattleFailure {
    fn from(_: Malformed) -> BattleFailure {
        BattleFailure::Malformed
    }
}

pub type Gained<T> = Result<T, BattleFailure>;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct BattleGains {
    pub time: i64,
    pub quest_id: Option<i64>,
    pub items: Vec<GainedItem>,
    pub qp: Option<i64>,
    pub master_exp: Option<i64>,
    pub bond: Vec<(i64, i64)>,
    pub bond_max: Vec<i64>,
}

impl BattleGains {
    pub fn held_bytes(&self) -> usize {
        size_of::<BattleGains>()
            .saturating_add(vec_heap(&self.items))
            .saturating_add(vec_heap(&self.bond))
            .saturating_add(vec_heap(&self.bond_max))
    }

    fn try_clone(&self, m: &mut Meter) -> Metered<BattleGains> {
        Ok(BattleGains {
            time: self.time,
            quest_id: self.quest_id,
            items: copy_of(m, &self.items)?,
            qp: self.qp,
            master_exp: self.master_exp,
            bond: copy_of(m, &self.bond)?,
            bond_max: copy_of(m, &self.bond_max)?,
        })
    }

    pub fn to_kotlin_json(&self) -> Gained<Vec<u8>> {
        self.to_kotlin_json_within(OUTPUT_LIMIT)
    }

    pub fn to_kotlin_json_within(&self, limit: usize) -> Gained<Vec<u8>> {
        bounded(limit, self)
    }
}

pub(crate) fn measured<W: Writer>(limit: usize, writer: &W) -> Gained<usize> {
    let mut count = Count(0);
    writer.write(&mut count);
    if count.0 > limit as u64 {
        return Err(BattleFailure::TooLarge);
    }
    usize::try_from(count.0).map_err(|_| BattleFailure::TooLarge)
}

pub(crate) fn bounded<W: Writer>(limit: usize, writer: &W) -> Gained<Vec<u8>> {
    let size = measured(limit, writer)?;
    let mut out = room(size)?;
    writer.write(&mut out);
    Ok(out)
}

pub(crate) fn room(size: usize) -> Gained<Vec<u8>> {
    let mut out = Vec::new();
    out.try_reserve_exact(size)
        .map_err(|_| BattleFailure::OutOfMemory)?;
    Ok(out)
}

pub(crate) fn copy_of<T: Copy>(m: &mut Meter, list: &[T]) -> Metered<Vec<T>> {
    let mut out = m.exact(list.len())?;
    out.extend_from_slice(list);
    Ok(out)
}

pub(crate) fn input(parsed: &ParsedResponse) -> Gained<Option<&BattleInput>> {
    match parsed.battle.as_deref() {
        None => Ok(None),
        Some(BattleRead::Refused(over)) => Err((*over).into()),
        Some(BattleRead::Result(input)) => Ok(Some(input)),
    }
}

pub(crate) fn updated(
    parsed: &ParsedResponse,
) -> &[(crate::response::Text, crate::response::Text)] {
    parsed
        .sections
        .as_ref()
        .map_or(&[], |s| s.updated.as_slice())
}

pub(crate) fn delta(new: Option<i64>, old: Option<i64>) -> Option<i64> {
    match (new, old) {
        (Some(n), Some(o)) if n >= o => Some(n.wrapping_sub(o)),
        _ => None,
    }
}

const BOND_FIELDS: [&[u8]; 4] = [
    b"svtId",
    b"friendship",
    b"friendshipRank",
    b"friendshipExceedCount",
];

pub(crate) fn bond_row(row: &[u8]) -> Result<BondRow, Malformed> {
    let [svt, friendship, rank, exceed] = fields(row, &BOND_FIELDS)?;
    Ok(BondRow {
        svt_id: number(svt),
        friendship: number(friendship),
        rank: number(rank),
        exceed: number(exceed),
    })
}

pub(crate) fn bond_rows(
    text: Option<&[u8]>,
    mut each: impl FnMut(BondRow) -> Gained<()>,
) -> Gained<()> {
    let Some(text) = text else {
        return Ok(());
    };
    for item in canon::items(text)? {
        if let Some(row) = object(item?) {
            each(bond_row(row)?)?;
        }
    }
    Ok(())
}

pub(crate) struct SetupRow {
    pub(crate) id: Option<i64>,
    pub(crate) user_svt_id: Option<i64>,
    pub(crate) svt_id: Option<i64>,
    pub(crate) init_pos: Option<i64>,
    pub(crate) support: bool,
}

const SETUP_FIELDS: [&[u8]; 7] = [
    b"id",
    b"userSvtId",
    b"svtId",
    b"initPos",
    b"isFollowerSvt",
    b"followerType",
    b"npcFollowerSvtId",
];

fn member_object<'t>(value: Option<&'t [u8]>, key: &[u8]) -> Result<Option<&'t [u8]>, Malformed> {
    match value.and_then(object) {
        Some(o) => Ok(canon::member(o, key)?),
        None => Ok(None),
    }
}

pub(crate) struct Deck {
    setup: Vec<SetupRow>,
    index: HashMap<(Option<i64>, i64), usize>,
    user_svts: HashMap<i64, Option<i64>>,
}

impl Deck {
    pub(crate) fn new(
        m: &mut Meter,
        previous: Option<&AccountState>,
        input: &BattleInput,
        rows: &[&DeckRow],
    ) -> Gained<Deck> {
        let mut setup = Vec::new();
        if let Some(battle) = table(previous, b"battle")
            && let Some(last) = rows::last_item(battle)?
        {
            let info = member_object(Some(last), b"battleInfo")?;
            let deck = member_object(info, b"myDeck")?;
            let svts = member_object(deck, b"svts")?;
            if let Some(svts) = svts.filter(|s| canon::kind(s) == Kind::Array) {
                for item in canon::items(svts)? {
                    let Some(row) = object(item?) else {
                        continue;
                    };
                    let [id, user, svt, init, follower, follower_type, npc] =
                        fields(row, &SETUP_FIELDS)?;
                    m.push(
                        &mut setup,
                        SetupRow {
                            id: number(id),
                            user_svt_id: number(user),
                            svt_id: number(svt),
                            init_pos: number(init),
                            support: rows::is_true(follower)
                                || number(follower_type).unwrap_or(0) != 0
                                || number(npc).unwrap_or(0) != 0,
                        },
                    )?;
                }
            }
        }
        let mut index: HashMap<(Option<i64>, i64), usize> = HashMap::new();
        for (i, row) in setup.iter().enumerate() {
            let Some(user) = row.user_svt_id.filter(|_| !row.support) else {
                continue;
            };
            if !index.contains_key(&(row.id, user)) {
                m.map_room(&mut index)?;
                index.insert((row.id, user), i);
            }
        }
        let mut deck = Deck {
            setup,
            index,
            user_svts: HashMap::new(),
        };
        let mut wanted = 0usize;
        for row in rows {
            if row.support || deck.direct(row).is_some() {
                continue;
            }
            if let Some(user) = row.user_svt_id
                && !deck.user_svts.contains_key(&user)
            {
                m.map_room(&mut deck.user_svts)?;
                deck.user_svts.insert(user, None);
                wanted += 1;
            }
        }
        if wanted > 0 {
            deck.find_user_svts(previous, input, wanted)?;
        }
        Ok(deck)
    }

    pub(crate) fn setup_row(&self, row: &DeckRow) -> Option<&SetupRow> {
        let user = row.user_svt_id?;
        self.index
            .get(&(row.id, user))
            .and_then(|&i| self.setup.get(i))
    }

    fn direct(&self, row: &DeckRow) -> Option<i64> {
        row.svt_id.filter(|s| *s > 0).or_else(|| {
            self.setup_row(row)
                .and_then(|s| s.svt_id)
                .filter(|s| *s > 0)
        })
    }

    pub(crate) fn svt_id(&self, row: &DeckRow) -> Option<i64> {
        self.direct(row).or_else(|| {
            row.user_svt_id
                .and_then(|u| self.user_svts.get(&u).copied().flatten())
        })
    }

    fn found(&mut self, id: i64, svt: i64, left: &mut usize) {
        if let Some(slot) = self.user_svts.get_mut(&id)
            && slot.is_none()
        {
            *slot = Some(svt);
            *left -= 1;
        }
    }

    fn scan_table(&mut self, text: Option<&[u8]>, left: &mut usize) -> Gained<()> {
        let Some(text) = text else {
            return Ok(());
        };
        for item in canon::items(text)? {
            if *left == 0 {
                break;
            }
            let Some(row) = object(item?) else {
                continue;
            };
            let [id, svt] = fields(row, &[b"id".as_slice(), b"svtId"])?;
            let svt = number(svt).unwrap_or(0);
            if svt <= 0 {
                continue;
            }
            if let Some(id) = number(id) {
                self.found(id, svt, left);
            }
        }
        Ok(())
    }

    fn find_user_svts(
        &mut self,
        previous: Option<&AccountState>,
        input: &BattleInput,
        wanted: usize,
    ) -> Gained<()> {
        let mut left = wanted;
        self.scan_table(table(previous, b"userSvt"), &mut left)?;
        for &(id, svt) in &input.old_user_svt {
            if left == 0 {
                break;
            }
            self.found(id, svt, &mut left);
        }
        self.scan_table(table(previous, b"userSvtStorage"), &mut left)
    }
}

pub fn battle_gains(
    parsed: &ParsedResponse,
    previous: Option<&AccountState>,
    now: i64,
) -> Gained<Option<BattleGains>> {
    let Some(input) = input(parsed)? else {
        return Ok(None);
    };
    let mut m = Meter::new(GAINS_LIMIT);
    let updated = updated(parsed);
    let old_exp = match input.old_game {
        Some(exp) => exp,
        None => {
            let mut row = None;
            for name in [b"userGame".as_slice(), b"tblUserGame"] {
                if let Some(text) = table(previous, name)
                    && let Some(first) = rows::first_item(text)?.and_then(object)
                {
                    row = Some(first);
                    break;
                }
            }
            match row {
                Some(r) => rows::field(r, b"exp")?,
                None => None,
            }
        }
    };
    let mut new_game = None;
    for name in [b"userGame".as_slice(), b"tblUserGame"] {
        if let Some(text) = find(updated, name)
            && let Some(row) = first_object(text)?
        {
            new_game = Some(row);
            break;
        }
    }
    let new_exp = match new_game {
        Some(r) => rows::field(r, b"exp")?,
        None => None,
    };
    let new_text = find(updated, b"userSvtCollection");
    let own = match new_text {
        Some(text) if rows::first_object(text)?.is_some() => own_ids(&mut m, previous, input)?,
        _ => None,
    };
    let mut old: HashMap<i64, Option<BondRow>> = HashMap::new();
    bond_rows(new_text, |row| {
        if let Some(id) = row.svt_id
            && own.as_ref().is_none_or(|o| o.contains_key(&id))
            && !old.contains_key(&id)
        {
            m.map_room(&mut old)?;
            old.insert(id, None);
        }
        Ok(())
    })?;
    if !old.is_empty() {
        bond_rows(table(previous, b"userSvtCollection"), |row| {
            if let Some(slot) = row.svt_id.and_then(|id| old.get_mut(&id)) {
                *slot = Some(row);
            }
            Ok(())
        })?;
        for row in &input.old_collection {
            if let Some(slot) = row.svt_id.and_then(|id| old.get_mut(&id)) {
                *slot = Some(*row);
            }
        }
    }
    let mut bond: Ordered<i64, i64> = Ordered::new();
    let mut bond_max: Ordered<i64, ()> = Ordered::new();
    bond_rows(new_text, |row| {
        let Some(id) = row.svt_id else {
            return Ok(());
        };
        if own.as_ref().is_some_and(|o| !o.contains_key(&id)) {
            return Ok(());
        }
        let before = old.get(&id).copied().flatten();
        let Some(points) = delta(row.friendship, before.and_then(|b| b.friendship)) else {
            return Ok(());
        };
        *bond.entry(&mut m, id, 0)? = points;
        let old_rank = before.and_then(|b| b.rank);
        let exceed = row
            .exceed
            .or_else(|| before.and_then(|b| b.exceed))
            .filter(|e| (0..=1000).contains(e));
        if let (Some(old_rank), Some(new_rank), Some(exceed)) = (old_rank, row.rank, exceed) {
            let cap = 10 + exceed;
            if old_rank < cap && new_rank >= cap {
                bond_max.entry(&mut m, id, ())?;
            }
        }
        Ok(())
    })?;
    let quest_id = quest_id(updated, previous)?;
    let mut bond_max_list = m.exact(bond_max.list.len())?;
    bond_max_list.extend(bond_max.list.iter().map(|(id, ())| *id));
    Ok(Some(BattleGains {
        time: now,
        quest_id,
        items: copy_of(&mut m, &input.items)?,
        qp: input.qp,
        master_exp: delta(new_exp, old_exp),
        bond: copy_of(&mut m, &bond.list)?,
        bond_max: bond_max_list,
    }))
}

fn own_ids(
    m: &mut Meter,
    previous: Option<&AccountState>,
    input: &BattleInput,
) -> Gained<Option<HashMap<i64, ()>>> {
    let Some(deck) = input.deck.as_ref().filter(|d| !d.is_empty()) else {
        return Ok(None);
    };
    let mut rows = m.exact(deck.len())?;
    rows.extend(deck.iter());
    let resolver = Deck::new(m, previous, input, &rows)?;
    let mut ids: HashMap<i64, ()> = HashMap::new();
    for row in rows.iter().filter(|r| !r.support) {
        if let Some(id) = resolver.svt_id(row)
            && !ids.contains_key(&id)
        {
            m.map_room(&mut ids)?;
            ids.insert(id, ());
        }
    }
    Ok((!ids.is_empty()).then_some(ids))
}

fn quest_id(
    updated: &[(crate::response::Text, crate::response::Text)],
    previous: Option<&AccountState>,
) -> Gained<Option<i64>> {
    for name in [b"userQuest".as_slice(), b"battle", b"userBattle"] {
        if let Some(text) = find(updated, name)
            && let Some(row) = first_object(text)?
            && let Some(id) = rows::field(row, b"questId")?
        {
            return Ok(Some(id));
        }
    }
    for name in [b"battle".as_slice(), b"userBattle"] {
        if let Some(text) = table(previous, name)
            && let Some(row) = rows::last_item(text)?.and_then(object)
            && let Some(id) = rows::field(row, b"questId")?
        {
            return Ok(Some(id));
        }
    }
    if let Some(text) = table(previous, b"userQuest")
        && let Some(row) = rows::single_item(text)?.and_then(object)
    {
        return Ok(rows::field(row, b"questId")?);
    }
    Ok(None)
}

pub(crate) fn holdings(m: &mut Meter, state: Option<&AccountState>) -> Gained<Option<Holdings>> {
    let Some(text) = table(state, b"userItem") else {
        return Ok(None);
    };
    let mut map: Ordered<i64, i64> = Ordered::new();
    for item in canon::items(text)? {
        let Some(row) = object(item?) else {
            continue;
        };
        let [id, num] = fields(row, &[b"itemId".as_slice(), b"num"])?;
        let (Some(id), Some(num)) = (number(id), number(num)) else {
            continue;
        };
        *map.entry(m, id, 0)? = num;
    }
    Ok(Some(Holdings(map)))
}

pub struct Holdings(Ordered<i64, i64>);

impl Holdings {
    fn get(&self, id: i64) -> Option<i64> {
        self.0.get(&id).copied()
    }

    fn held_bytes(&self) -> usize {
        self.0.heap()
    }

    fn try_clone(&self, m: &mut Meter) -> Metered<Holdings> {
        let mut map: Ordered<i64, i64> = Ordered::new();
        for &(id, num) in &self.0.list {
            *map.entry(m, id, 0)? = num;
        }
        Ok(Holdings(map))
    }
}

impl std::fmt::Debug for Holdings {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_list().entries(self.0.list.iter()).finish()
    }
}

impl PartialEq for Holdings {
    fn eq(&self, other: &Holdings) -> bool {
        self.0.list == other.0.list
    }
}

impl Eq for Holdings {}

#[derive(Debug, PartialEq, Eq)]
pub struct RunGains {
    pub battles: Vec<BattleGains>,
    pub items: Vec<GainedItem>,
    pub qp: Option<i64>,
    pub master_exp: Option<i64>,
    pub bond: Vec<(i64, i64)>,
    pub bond_max: Vec<i64>,
    pub fruit_used: Vec<(i64, Option<i64>)>,
    pub items_used: Vec<(i64, i64)>,
    pub missing_battles: i32,
    pub stored_battle_count: i32,
    pub last_quest_id: Option<i64>,
    start_holdings: Option<Holdings>,
}

impl RunGains {
    pub fn start(state: Option<&AccountState>) -> Gained<RunGains> {
        RunGains::start_within(state, GAINS_LIMIT)
    }

    pub(crate) fn start_within(state: Option<&AccountState>, limit: usize) -> Gained<RunGains> {
        let mut m = Meter::new(limit);
        let start_holdings = holdings(&mut m, state)?;
        Ok(RunGains {
            battles: Vec::new(),
            items: Vec::new(),
            qp: None,
            master_exp: None,
            bond: Vec::new(),
            bond_max: Vec::new(),
            fruit_used: Vec::new(),
            items_used: Vec::new(),
            missing_battles: 0,
            stored_battle_count: 0,
            last_quest_id: None,
            start_holdings,
        })
    }

    pub fn held_bytes(&self) -> usize {
        self.battles
            .iter()
            .map(BattleGains::held_bytes)
            .fold(vec_heap(&self.battles), usize::saturating_add)
            .saturating_add(vec_heap(&self.items))
            .saturating_add(vec_heap(&self.bond))
            .saturating_add(vec_heap(&self.bond_max))
            .saturating_add(vec_heap(&self.fruit_used))
            .saturating_add(vec_heap(&self.items_used))
            .saturating_add(self.start_holdings.as_ref().map_or(0, Holdings::held_bytes))
    }

    pub fn add(&mut self, battle: BattleGains) -> Gained<()> {
        self.add_capped(battle, RUN_LIMIT)
    }

    pub fn add_capped(&mut self, battle: BattleGains, cap: usize) -> Gained<()> {
        let grown = if self.battles.len() == self.battles.capacity() {
            self.battles
                .capacity()
                .max(4)
                .saturating_mul(size_of::<BattleGains>())
        } else {
            0
        };
        let held = self
            .held_bytes()
            .saturating_add(battle.held_bytes())
            .saturating_add(grown);
        if held > cap {
            return Err(BattleFailure::TooLarge);
        }
        self.battles
            .try_reserve(1)
            .map_err(|_| BattleFailure::OutOfMemory)?;
        self.battles.push(battle);
        Ok(())
    }

    pub fn finish(&self, end_state: Option<&AccountState>) -> Gained<RunGains> {
        let mut m = Meter::new(GAINS_LIMIT);
        let end = holdings(&mut m, end_state)?;
        let mut totals: Ordered<(i32, i64), i64> = Ordered::new();
        let mut qp: Option<i64> = None;
        let mut exp: Option<i64> = None;
        let mut bond: Ordered<i64, i64> = Ordered::new();
        let mut bond_max: Ordered<i64, ()> = Ordered::new();
        for battle in &self.battles {
            for item in &battle.items {
                let sum = totals.entry(&mut m, (item.item_type, item.object_id), 0)?;
                *sum = sum.wrapping_add(item.gained);
            }
            if let Some(v) = battle.qp {
                qp = Some(qp.unwrap_or(0).wrapping_add(v));
            }
            if let Some(v) = battle.master_exp {
                exp = Some(exp.unwrap_or(0).wrapping_add(v));
            }
            for &(id, points) in &battle.bond {
                let sum = bond.entry(&mut m, id, 0)?;
                *sum = sum.wrapping_add(points);
            }
            for &id in &battle.bond_max {
                bond_max.entry(&mut m, id, ())?;
            }
        }
        let mut items = m.exact(totals.list.len())?;
        for &((item_type, object_id), gained) in &totals.list {
            items.push(GainedItem {
                item_type,
                object_id,
                gained,
                holdings: if item_type == 2 {
                    end.as_ref().map(|e| e.get(object_id).unwrap_or(0))
                } else {
                    None
                },
            });
        }
        let gained = |id: i64| totals.get(&(2, id)).copied().unwrap_or(0);
        let both = match (&self.start_holdings, &end) {
            (Some(start), Some(end)) => Some((start, end)),
            _ => None,
        };
        let mut fruit_used = m.exact(FRUIT_IDS.len())?;
        for id in FRUIT_IDS {
            fruit_used.push((
                id,
                both.map(|(start, end)| used(start, end, id, gained(id))),
            ));
        }
        let mut items_used = Vec::new();
        if let Some((start, end)) = both {
            let mut seen: HashMap<i64, ()> = HashMap::new();
            for &(id, _) in start.0.list.iter().chain(end.0.list.iter()) {
                if seen.contains_key(&id) {
                    continue;
                }
                m.map_room(&mut seen)?;
                seen.insert(id, ());
                let value = used(start, end, id, gained(id));
                if value > 0 {
                    m.push(&mut items_used, (id, value))?;
                }
            }
        }
        let mut battles = m.exact(self.battles.len())?;
        for battle in &self.battles {
            battles.push(battle.try_clone(&mut m)?);
        }
        let mut bond_max_list = m.exact(bond_max.list.len())?;
        bond_max_list.extend(bond_max.list.iter().map(|(id, ())| *id));
        Ok(RunGains {
            battles,
            items,
            qp,
            master_exp: exp,
            bond: copy_of(&mut m, &bond.list)?,
            bond_max: bond_max_list,
            fruit_used,
            items_used,
            missing_battles: self.missing_battles,
            stored_battle_count: self.stored_battle_count,
            last_quest_id: self.last_quest_id,
            start_holdings: None,
        })
    }

    pub fn try_clone(&self) -> Gained<RunGains> {
        let mut m = Meter::new(GAINS_LIMIT);
        let mut battles = m.exact(self.battles.len())?;
        for battle in &self.battles {
            battles.push(battle.try_clone(&mut m)?);
        }
        Ok(RunGains {
            battles,
            items: copy_of(&mut m, &self.items)?,
            qp: self.qp,
            master_exp: self.master_exp,
            bond: copy_of(&mut m, &self.bond)?,
            bond_max: copy_of(&mut m, &self.bond_max)?,
            fruit_used: copy_of(&mut m, &self.fruit_used)?,
            items_used: copy_of(&mut m, &self.items_used)?,
            missing_battles: self.missing_battles,
            stored_battle_count: self.stored_battle_count,
            last_quest_id: self.last_quest_id,
            start_holdings: match &self.start_holdings {
                Some(h) => Some(h.try_clone(&mut m)?),
                None => None,
            },
        })
    }

    pub fn captured_battles(&self) -> i32 {
        if self.battles.is_empty() {
            self.stored_battle_count
        } else {
            i32::try_from(self.battles.len()).unwrap_or(i32::MAX)
        }
    }

    pub fn with_run_count(&self, times_ran: i32) -> Gained<RunGains> {
        let mut out = self.try_clone()?;
        out.missing_battles = times_ran.wrapping_sub(self.captured_battles()).max(0);
        Ok(out)
    }

    pub fn summarized(&self) -> Gained<RunGains> {
        let mut newest: Option<&BattleGains> = None;
        for battle in &self.battles {
            if newest.is_none_or(|n| battle.time > n.time) {
                newest = Some(battle);
            }
        }
        let mut m = Meter::new(GAINS_LIMIT);
        Ok(RunGains {
            battles: Vec::new(),
            items: copy_of(&mut m, &self.items)?,
            qp: self.qp,
            master_exp: self.master_exp,
            bond: copy_of(&mut m, &self.bond)?,
            bond_max: copy_of(&mut m, &self.bond_max)?,
            fruit_used: copy_of(&mut m, &self.fruit_used)?,
            items_used: copy_of(&mut m, &self.items_used)?,
            missing_battles: self.missing_battles,
            stored_battle_count: self.captured_battles(),
            last_quest_id: newest.and_then(|b| b.quest_id).or(self.last_quest_id),
            start_holdings: match &self.start_holdings {
                Some(h) => Some(h.try_clone(&mut m)?),
                None => None,
            },
        })
    }

    pub fn to_kotlin_json(&self) -> Gained<Vec<u8>> {
        self.to_kotlin_json_within(OUTPUT_LIMIT)
    }

    pub fn to_kotlin_json_within(&self, limit: usize) -> Gained<Vec<u8>> {
        bounded(limit, self)
    }

    pub fn detail_json(&self) -> Gained<Vec<u8>> {
        self.detail_json_within(OUTPUT_LIMIT)
    }

    pub fn detail_json_within(&self, limit: usize) -> Gained<Vec<u8>> {
        bounded(limit, &Detail(&self.battles))
    }

    pub fn kotlin_json_fits_within(&self, limit: usize) -> Gained<()> {
        measured(limit, self).map(|_| ())
    }
}

struct Detail<'b>(&'b [BattleGains]);

impl Writer for Detail<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        sink.put(b"[");
        for (i, battle) in self.0.iter().enumerate() {
            if i > 0 {
                sink.put(b",");
            }
            battle.write(sink);
        }
        sink.put(b"]");
    }
}

fn used(start: &Holdings, end: &Holdings, id: i64, gained: i64) -> i64 {
    start
        .get(id)
        .unwrap_or(0)
        .wrapping_sub(end.get(id).unwrap_or(0))
        .wrapping_add(gained)
}

fn int<S: Sink>(sink: &mut S, value: i64) {
    let mut buf = [0u8; 20];
    let mut at = buf.len();
    let mut rest = value.unsigned_abs();
    loop {
        at -= 1;
        if let Some(slot) = buf.get_mut(at) {
            *slot = b'0' + (rest % 10) as u8;
        }
        rest /= 10;
        if rest == 0 {
            break;
        }
    }
    if value < 0 {
        sink.put(b"-");
    }
    sink.put(buf.get(at..).unwrap_or_default());
}

fn key_int<S: Sink>(sink: &mut S, value: i64) {
    sink.put(b"\"");
    int(sink, value);
    sink.put(b"\":");
}

struct Fields<'s, S: Sink> {
    sink: &'s mut S,
    any: bool,
}

impl<S: Sink> Fields<'_, S> {
    fn name(&mut self, name: &[u8]) -> &mut S {
        if self.any {
            self.sink.put(b",");
        }
        self.any = true;
        self.sink.put(b"\"");
        self.sink.put(name);
        self.sink.put(b"\":");
        self.sink
    }
}

fn long_map<S: Sink>(sink: &mut S, map: &[(i64, i64)]) {
    sink.put(b"{");
    for (i, &(key, value)) in map.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        key_int(sink, key);
        int(sink, value);
    }
    sink.put(b"}");
}

fn long_list<S: Sink>(sink: &mut S, list: &[i64]) {
    sink.put(b"[");
    for (i, &value) in list.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        int(sink, value);
    }
    sink.put(b"]");
}

fn item_list<S: Sink>(sink: &mut S, list: &[GainedItem]) {
    sink.put(b"[");
    for (i, item) in list.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        sink.put(b"{\"type\":");
        int(sink, i64::from(item.item_type));
        sink.put(b",\"objectId\":");
        int(sink, item.object_id);
        sink.put(b",\"gained\":");
        int(sink, item.gained);
        if let Some(h) = item.holdings {
            sink.put(b",\"holdings\":");
            int(sink, h);
        }
        sink.put(b"}");
    }
    sink.put(b"]");
}

impl Writer for BattleGains {
    fn write<S: Sink>(&self, sink: &mut S) {
        sink.put(b"{\"time\":");
        int(sink, self.time);
        let mut f = Fields { sink, any: true };
        if let Some(q) = self.quest_id {
            int(f.name(b"questId"), q);
        }
        if !self.items.is_empty() {
            item_list(f.name(b"items"), &self.items);
        }
        if let Some(q) = self.qp {
            int(f.name(b"qp"), q);
        }
        if let Some(e) = self.master_exp {
            int(f.name(b"masterExp"), e);
        }
        if !self.bond.is_empty() {
            long_map(f.name(b"bond"), &self.bond);
        }
        if !self.bond_max.is_empty() {
            long_list(f.name(b"bondMax"), &self.bond_max);
        }
        f.sink.put(b"}");
    }
}

impl Writer for RunGains {
    fn write<S: Sink>(&self, sink: &mut S) {
        sink.put(b"{");
        let mut f = Fields { sink, any: false };
        if !self.battles.is_empty() {
            let out = f.name(b"battles");
            out.put(b"[");
            for (i, battle) in self.battles.iter().enumerate() {
                if i > 0 {
                    out.put(b",");
                }
                battle.write(out);
            }
            out.put(b"]");
        }
        if !self.items.is_empty() {
            item_list(f.name(b"items"), &self.items);
        }
        if let Some(q) = self.qp {
            int(f.name(b"qp"), q);
        }
        if let Some(e) = self.master_exp {
            int(f.name(b"masterExp"), e);
        }
        if !self.bond.is_empty() {
            long_map(f.name(b"bond"), &self.bond);
        }
        if !self.bond_max.is_empty() {
            long_list(f.name(b"bondMax"), &self.bond_max);
        }
        if !self.fruit_used.is_empty() {
            let out = f.name(b"fruitUsed");
            out.put(b"{");
            for (i, &(key, value)) in self.fruit_used.iter().enumerate() {
                if i > 0 {
                    out.put(b",");
                }
                key_int(out, key);
                match value {
                    Some(v) => int(out, v),
                    None => out.put(b"null"),
                }
            }
            out.put(b"}");
        }
        if !self.items_used.is_empty() {
            long_map(f.name(b"itemsUsed"), &self.items_used);
        }
        if self.missing_battles != 0 {
            int(f.name(b"missingBattles"), i64::from(self.missing_battles));
        }
        if self.stored_battle_count != 0 {
            int(
                f.name(b"storedBattleCount"),
                i64::from(self.stored_battle_count),
            );
        }
        if let Some(q) = self.last_quest_id {
            int(f.name(b"lastQuestId"), q);
        }
        if let Some(h) = &self.start_holdings {
            long_map(f.name(b"startHoldings"), &h.0.list);
        }
        f.sink.put(b"}");
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn integers_are_written_like_kotlin_longs() {
        for value in [0i64, 7, -7, 10, i64::MAX, i64::MIN, -1_000_000] {
            let mut out = Vec::new();
            int(&mut out, value);
            assert_eq!(out, value.to_string().into_bytes());
        }
    }

    #[test]
    fn output_is_counted_then_refused_over_its_limit_then_reserved_exactly() {
        let gains = BattleGains {
            time: 5,
            quest_id: Some(9),
            items: vec![GainedItem {
                item_type: 2,
                object_id: 6001,
                gained: 3,
                holdings: None,
            }],
            qp: None,
            master_exp: None,
            bond: vec![(1, 2)],
            bond_max: vec![1],
        };
        let text = br#"{"time":5,"questId":9,"items":[{"type":2,"objectId":6001,"gained":3}],"bond":{"1":2},"bondMax":[1]}"#;
        let exact = gains.to_kotlin_json_within(text.len());
        assert_eq!(exact.as_deref().ok(), Some(text.as_slice()));
        assert_eq!(exact.map(|v| v.capacity()), Ok(text.len()));
        assert_eq!(
            gains.to_kotlin_json_within(text.len() - 1),
            Err(BattleFailure::TooLarge)
        );
        assert_eq!(room(usize::MAX).err(), Some(BattleFailure::OutOfMemory));
    }

    #[test]
    fn a_failed_allocation_is_out_of_memory_for_the_gains() {
        let mut m = Meter::new(usize::MAX);
        let impossible = m.exact::<u64>(usize::MAX / 8).map(|_| ());
        let failure: BattleFailure = impossible
            .err()
            .map_or(BattleFailure::Malformed, Into::into);
        assert_eq!(failure, BattleFailure::OutOfMemory);
        let read = BattleRead::Refused(Over::OutOfMemory);
        let parsed = ParsedResponse {
            response_text: None,
            sections: None,
            replaces_account: false,
            facts: Default::default(),
            friends: None,
            friend_fields: None,
            battle: Some(std::sync::Arc::new(read)),
        };
        assert_eq!(
            battle_gains(&parsed, None, 1),
            Err(BattleFailure::OutOfMemory)
        );
        assert_eq!(
            crate::captured::captured_battle(&parsed, None),
            Err(BattleFailure::OutOfMemory)
        );
        let mut session = crate::run::RunSession::new();
        assert_eq!(session.start(true, None, Some("7001"), None), Ok(()));
        let responded = session.respond("battle/result", None, &parsed, None, None, "7001", 1);
        assert_eq!(responded.failure, Some(BattleFailure::OutOfMemory));
        assert_eq!(responded.delivered, None);
        assert_eq!(session.run().map(|r| r.battles.len()), Some(0));
    }
}
