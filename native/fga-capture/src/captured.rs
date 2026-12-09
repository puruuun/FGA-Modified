use crate::battle::{BondRow, DeckRow};
use crate::gains::{Deck, Gained, bond_rows, copy_of, input, updated};
use crate::meter::Meter;
use crate::response::ParsedResponse;
use crate::rows::{find, table};
use crate::state::AccountState;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct CapturedBond {
    pub slot: i32,
    pub svt_id: Option<i64>,
    pub old_rank: Option<i32>,
    pub new_rank: Option<i32>,
    pub cap: Option<i32>,
    pub gained: Option<i64>,
    pub init_pos: Option<i32>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CapturedBattle {
    pub drops: Option<Vec<(i64, i64)>>,
    pub bond: Option<Vec<CapturedBond>>,
}

const MAX_SLOTS: usize = 5;

fn int_of(value: Option<i64>, max: i64) -> Option<i32> {
    value
        .filter(|v| (0..=max).contains(v))
        .and_then(|v| i32::try_from(v).ok())
}

pub fn captured_battle(
    parsed: &ParsedResponse,
    previous: Option<&AccountState>,
) -> Gained<Option<CapturedBattle>> {
    let Some(input) = input(parsed)? else {
        return Ok(None);
    };
    let mut m = Meter::new(crate::gains::GAINS_LIMIT);
    let drops = match &input.drops {
        Some(list) => Some(copy_of(&mut m, list)?),
        None => None,
    };
    let own: Option<Vec<&DeckRow>> = match &input.deck {
        Some(deck) => {
            let count = deck.iter().filter(|r| !r.support).count();
            if (1..=MAX_SLOTS).contains(&count) {
                let mut rows = m.exact(count)?;
                rows.extend(deck.iter().filter(|r| !r.support));
                Some(rows)
            } else {
                None
            }
        }
        None => None,
    };
    let Some(own) = own else {
        return Ok(Some(CapturedBattle { drops, bond: None }));
    };
    let resolver = Deck::new(&mut m, previous, input, &own)?;
    let mut ids = [None; MAX_SLOTS];
    for (slot, row) in ids.iter_mut().zip(own.iter()) {
        *slot = resolver.svt_id(row);
    }
    let ids = ids.get(..own.len()).unwrap_or_default();
    let mut old: [Option<BondRow>; MAX_SLOTS] = [None; MAX_SLOTS];
    bond_rows(table(previous, b"userSvtCollection"), |row| {
        for (i, id) in ids.iter().enumerate() {
            if row.svt_id == *id
                && let Some(slot) = old.get_mut(i)
            {
                *slot = Some(row);
            }
        }
        Ok(())
    })?;
    for row in &input.old_collection {
        for (i, id) in ids.iter().enumerate() {
            if row.svt_id == *id
                && let Some(slot) = old.get_mut(i)
            {
                *slot = Some(*row);
            }
        }
    }
    let mut new: [Option<BondRow>; MAX_SLOTS] = [None; MAX_SLOTS];
    bond_rows(find(updated(parsed), b"userSvtCollection"), |row| {
        for (i, id) in ids.iter().enumerate() {
            if row.svt_id == *id
                && let Some(slot) = new.get_mut(i)
            {
                *slot = Some(row);
            }
        }
        Ok(())
    })?;
    let mut bond = m.exact(own.len())?;
    for (index, row) in own.iter().enumerate() {
        let before = old.get(index).copied().flatten();
        let after = new.get(index).copied().flatten();
        let old_points = before.and_then(|b| b.friendship);
        let new_points = after.and_then(|a| a.friendship);
        let exceed = after
            .and_then(|a| a.exceed)
            .or_else(|| before.and_then(|b| b.exceed));
        bond.push(CapturedBond {
            slot: index as i32 + 1,
            svt_id: ids.get(index).copied().flatten(),
            old_rank: int_of(before.and_then(|b| b.rank), i64::from(i32::MAX)),
            new_rank: int_of(after.and_then(|a| a.rank), i64::from(i32::MAX)),
            cap: int_of(exceed, i64::from(i32::MAX) - 10).map(|e| e + 10),
            gained: match (old_points, new_points) {
                (Some(o), Some(n)) if n >= o => Some(n.wrapping_sub(o)),
                _ => None,
            },
            init_pos: int_of(
                resolver.setup_row(row).and_then(|s| s.init_pos),
                i64::from(i32::MAX),
            ),
        });
    }
    Ok(Some(CapturedBattle {
        drops,
        bond: Some(bond),
    }))
}
