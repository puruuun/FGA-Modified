use crate::battle::Ordered;
use crate::canon::{self, Kind, Malformed};
use crate::meter::{Meter, Metered, Over, vec_heap};
use crate::rows::{fields, number, object};
use crate::state::AccountState;

pub type LongMap = Vec<(i64, i64)>;

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct AccountDelta {
    pub items: LongMap,
    pub qp: i64,
    pub mana: i64,
    pub rare_pri: i64,
    pub free_stone: i64,
    pub charge_stone: i64,
    pub svts: LongMap,
    pub command_codes: LongMap,
    pub friend_point: i64,
}

enum Failed {
    Malformed,
    Over(Over),
}

impl From<Malformed> for Failed {
    fn from(_: Malformed) -> Failed {
        Failed::Malformed
    }
}

impl From<Over> for Failed {
    fn from(over: Over) -> Failed {
        Failed::Over(over)
    }
}

pub(crate) fn get(map: &[(i64, i64)], key: i64) -> Option<i64> {
    map.iter().find(|(k, _)| *k == key).map(|(_, v)| *v)
}

pub(crate) fn union_sum(
    m: &mut Meter,
    a: &[(i64, i64)],
    b: &[(i64, i64)],
    keep_zeros: bool,
) -> Metered<LongMap> {
    let mut sums: Ordered<i64, i64> = Ordered::new();
    for &(key, value) in a.iter().chain(b) {
        let slot = sums.entry(m, key, 0)?;
        *slot = slot.wrapping_add(value);
    }
    finish(m, sums, keep_zeros)
}

fn finish(m: &mut Meter, map: Ordered<i64, i64>, keep_zeros: bool) -> Metered<LongMap> {
    let kept = map
        .list
        .iter()
        .filter(|(_, v)| keep_zeros || *v != 0)
        .count();
    let mut out = m.exact(kept)?;
    out.extend(map.list.into_iter().filter(|(_, v)| keep_zeros || *v != 0));
    Ok(out)
}

pub(crate) fn copy_map(m: &mut Meter, map: &[(i64, i64)]) -> Metered<LongMap> {
    let mut out = m.exact(map.len())?;
    out.extend_from_slice(map);
    Ok(out)
}

impl AccountDelta {
    pub fn is_empty(&self) -> bool {
        self.items.iter().all(|(_, v)| *v == 0)
            && self.svts.iter().all(|(_, v)| *v == 0)
            && self.command_codes.iter().all(|(_, v)| *v == 0)
            && self.qp == 0
            && self.mana == 0
            && self.rare_pri == 0
            && self.free_stone == 0
            && self.charge_stone == 0
            && self.friend_point == 0
    }

    pub fn is_default(&self) -> bool {
        self.items.is_empty()
            && self.svts.is_empty()
            && self.command_codes.is_empty()
            && self.qp == 0
            && self.mana == 0
            && self.rare_pri == 0
            && self.free_stone == 0
            && self.charge_stone == 0
            && self.friend_point == 0
    }

    pub fn plus(&self, other: &AccountDelta) -> Metered<AccountDelta> {
        self.plus_metered(&mut Meter::new(crate::state::STATE_CAP), other)
    }

    pub(crate) fn plus_metered(
        &self,
        m: &mut Meter,
        other: &AccountDelta,
    ) -> Metered<AccountDelta> {
        Ok(AccountDelta {
            items: union_sum(m, &self.items, &other.items, false)?,
            qp: self.qp.wrapping_add(other.qp),
            mana: self.mana.wrapping_add(other.mana),
            rare_pri: self.rare_pri.wrapping_add(other.rare_pri),
            free_stone: self.free_stone.wrapping_add(other.free_stone),
            charge_stone: self.charge_stone.wrapping_add(other.charge_stone),
            svts: union_sum(m, &self.svts, &other.svts, false)?,
            command_codes: union_sum(m, &self.command_codes, &other.command_codes, false)?,
            friend_point: self.friend_point.wrapping_add(other.friend_point),
        })
    }

    pub(crate) fn try_clone(&self, m: &mut Meter) -> Metered<AccountDelta> {
        Ok(AccountDelta {
            items: copy_map(m, &self.items)?,
            svts: copy_map(m, &self.svts)?,
            command_codes: copy_map(m, &self.command_codes)?,
            ..*self
        })
    }

    pub fn held_bytes(&self) -> usize {
        vec_heap(&self.items)
            .saturating_add(vec_heap(&self.svts))
            .saturating_add(vec_heap(&self.command_codes))
    }

    pub fn between(
        previous: Option<&AccountState>,
        next: Option<&AccountState>,
    ) -> Metered<AccountDelta> {
        Self::between_metered(&mut Meter::new(crate::state::STATE_CAP), previous, next)
    }

    pub(crate) fn between_metered(
        m: &mut Meter,
        previous: Option<&AccountState>,
        next: Option<&AccountState>,
    ) -> Metered<AccountDelta> {
        let (Some(previous), Some(next)) = (previous, next) else {
            return Ok(AccountDelta::default());
        };
        match between(m, previous, next) {
            Ok(delta) => Ok(delta),
            Err(Failed::Malformed) => Ok(AccountDelta::default()),
            Err(Failed::Over(over)) => Err(over),
        }
    }
}

fn rows<'s>(state: &'s AccountState, name: &[u8]) -> Result<Option<&'s [u8]>, Malformed> {
    match state.table(name) {
        None => Ok(None),
        Some(text) if canon::kind(text) == Kind::Array => Ok(Some(text.as_slice())),
        Some(_) => Err(Malformed),
    }
}

fn first_object(rows: Option<&[u8]>) -> Result<Option<&[u8]>, Malformed> {
    let Some(rows) = rows else {
        return Ok(None);
    };
    Ok(canon::items(rows)?.next().transpose()?.and_then(object))
}

fn items(m: &mut Meter, state: &AccountState) -> Result<Ordered<i64, i64>, Failed> {
    let mut map: Ordered<i64, i64> = Ordered::new();
    if let Some(text) = rows(state, b"userItem")? {
        for item in canon::items(text)? {
            let Some(row) = object(item?) else {
                continue;
            };
            let [id, num] = fields(row, &[b"itemId".as_slice(), b"num"])?;
            let Some(id) = number(id) else {
                continue;
            };
            *map.entry(m, id, 0)? = number(num).unwrap_or(0);
        }
    }
    Ok(map)
}

fn game(state: &AccountState) -> Result<Option<&[u8]>, Malformed> {
    let table = match rows(state, b"userGame")? {
        Some(text) => Some(text),
        None => rows(state, b"tblUserGame")?,
    };
    first_object(table)
}

fn friend_point(state: &AccountState) -> Result<Option<i64>, Malformed> {
    for name in [b"tblUserGame".as_slice(), b"userGame"] {
        if let Some(row) = first_object(rows(state, name)?)?
            && let Some(value) = number(canon::member(row, b"friendPoint")?)
        {
            return Ok(Some(value));
        }
    }
    Ok(None)
}

fn friend_point_change(previous: &AccountState, next: &AccountState) -> Result<i64, Malformed> {
    let Some(old) = friend_point(previous)? else {
        return Ok(0);
    };
    let Some(new) = friend_point(next)? else {
        return Ok(0);
    };
    Ok(new.wrapping_sub(old))
}

fn change(new: Option<&[u8]>, old: Option<&[u8]>, field: &[u8]) -> Result<i64, Malformed> {
    let read = |row: Option<&[u8]>| -> Result<i64, Malformed> {
        Ok(match row {
            Some(row) => number(canon::member(row, field)?).unwrap_or(0),
            None => 0,
        })
    };
    Ok(read(new)?.wrapping_sub(read(old)?))
}

fn cards(
    m: &mut Meter,
    state: &AccountState,
    tables: &[&[u8]],
    field: &[u8],
) -> Result<Ordered<i64, i64>, Failed> {
    let mut map: Ordered<i64, i64> = Ordered::new();
    for &name in tables {
        let Some(text) = rows(state, name)? else {
            continue;
        };
        for item in canon::items(text)? {
            let Some(row) = object(item?) else {
                continue;
            };
            let Some(id) = number(canon::member(row, field)?) else {
                continue;
            };
            let slot = map.entry(m, id, 0)?;
            *slot = slot.wrapping_add(1);
        }
    }
    Ok(map)
}

fn same_tables(
    previous: &AccountState,
    next: &AccountState,
    tables: &[&[u8]],
) -> Result<bool, Malformed> {
    let mut same = true;
    for &name in tables {
        rows(previous, name)?;
        rows(next, name)?;
        same &= match (previous.table(name), next.table(name)) {
            (None, None) => true,
            (Some(a), Some(b)) => std::sync::Arc::ptr_eq(a, b) || a == b,
            _ => false,
        };
    }
    Ok(same)
}

fn changes(m: &mut Meter, old: &Ordered<i64, i64>, new: &Ordered<i64, i64>) -> Metered<LongMap> {
    let mut out: Ordered<i64, i64> = Ordered::new();
    for &(key, _) in old.list.iter().chain(&new.list) {
        let value = new
            .get(&key)
            .copied()
            .unwrap_or(0)
            .wrapping_sub(old.get(&key).copied().unwrap_or(0));
        *out.entry(m, key, 0)? = value;
    }
    finish(m, out, false)
}

fn card_changes(
    m: &mut Meter,
    previous: &AccountState,
    next: &AccountState,
    tables: &[&[u8]],
    field: &[u8],
) -> Result<LongMap, Failed> {
    if same_tables(previous, next, tables)? {
        return Ok(Vec::new());
    }
    let old = cards(m, previous, tables, field)?;
    let new = cards(m, next, tables, field)?;
    Ok(changes(m, &old, &new)?)
}

fn between(
    m: &mut Meter,
    previous: &AccountState,
    next: &AccountState,
) -> Result<AccountDelta, Failed> {
    let old_items = items(m, previous)?;
    let new_items = items(m, next)?;
    let old_game = game(previous)?;
    let new_game = game(next)?;
    let items = changes(m, &old_items, &new_items)?;
    let qp = change(new_game, old_game, b"qp")?;
    let mana = change(new_game, old_game, b"mana")?;
    let rare_pri = change(new_game, old_game, b"rarePri")?;
    let free_stone = change(new_game, old_game, b"freeStone")?;
    let charge_stone = change(new_game, old_game, b"chargeStone")?;
    let svts = card_changes(
        m,
        previous,
        next,
        &[b"userSvt", b"userSvtStorage"],
        b"svtId",
    )?;
    let command_codes = card_changes(m, previous, next, &[b"userCommandCode"], b"commandCodeId")?;
    let friend_point = friend_point_change(previous, next)?;
    Ok(AccountDelta {
        items,
        qp,
        mana,
        rare_pri,
        free_stone,
        charge_stone,
        svts,
        command_codes,
        friend_point,
    })
}
