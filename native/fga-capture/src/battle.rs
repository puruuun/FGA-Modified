use crate::element::{array, field, object};
use crate::meter::{Meter, Metered, Over, map_heap, vec_heap};
use crate::rows::{tape_long, tape_true};
use crate::store::OBJ;
use crate::write::{items, tag};
use std::collections::HashMap;

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct BondRow {
    pub svt_id: Option<i64>,
    pub friendship: Option<i64>,
    pub rank: Option<i64>,
    pub exceed: Option<i64>,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct DeckRow {
    pub support: bool,
    pub id: Option<i64>,
    pub user_svt_id: Option<i64>,
    pub svt_id: Option<i64>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct GainedItem {
    pub item_type: i32,
    pub object_id: i64,
    pub gained: i64,
    pub holdings: Option<i64>,
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct BattleInput {
    pub(crate) items: Vec<GainedItem>,
    pub(crate) qp: Option<i64>,
    pub(crate) drops: Option<Vec<(i64, i64)>>,
    pub(crate) old_game: Option<Option<i64>>,
    pub(crate) old_collection: Vec<BondRow>,
    pub(crate) old_user_svt: Vec<(i64, i64)>,
    pub(crate) deck: Option<Vec<DeckRow>>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum BattleRead {
    Result(BattleInput),
    Refused(Over),
}

impl BattleRead {
    pub fn held_bytes(&self) -> usize {
        match self {
            BattleRead::Result(input) => input.held_bytes(),
            BattleRead::Refused(_) => 0,
        }
    }
}

impl BattleInput {
    pub fn held_bytes(&self) -> usize {
        vec_heap(&self.items)
            .saturating_add(self.drops.as_ref().map_or(0, vec_heap))
            .saturating_add(vec_heap(&self.old_collection))
            .saturating_add(vec_heap(&self.old_user_svt))
            .saturating_add(self.deck.as_ref().map_or(0, vec_heap))
    }
}

pub(crate) fn success(tape: &[u8]) -> Option<usize> {
    let response = array(tape, field(tape, 0, b"response"))?;
    let first = items(tape, response).next()?;
    let row = object(tape, Some(first))?;
    object(tape, field(tape, row, b"success"))
}

pub(crate) fn extract(tape: &[u8], limit: usize) -> Option<BattleRead> {
    let success = success(tape)?;
    Some(read_with(limit, |m| read(m, tape, success)))
}

pub(crate) fn read_with(
    limit: usize,
    read: impl FnOnce(&mut Meter) -> Metered<BattleInput>,
) -> BattleRead {
    let mut meter = Meter::new(limit);
    match read(&mut meter) {
        Ok(input) => BattleRead::Result(input),
        Err(over) => BattleRead::Refused(over),
    }
}

pub(crate) struct Ordered<K, V> {
    pub(crate) list: Vec<(K, V)>,
    index: HashMap<K, usize>,
}

impl<K: Copy + Eq + std::hash::Hash, V> Ordered<K, V> {
    pub(crate) fn new() -> Ordered<K, V> {
        Ordered {
            list: Vec::new(),
            index: HashMap::new(),
        }
    }

    pub(crate) fn heap(&self) -> usize {
        vec_heap(&self.list).saturating_add(map_heap(&self.index))
    }

    pub(crate) fn get(&self, key: &K) -> Option<&V> {
        self.index
            .get(key)
            .and_then(|&i| self.list.get(i))
            .map(|(_, v)| v)
    }

    pub(crate) fn entry(&mut self, m: &mut Meter, key: K, fresh: V) -> Metered<&mut V> {
        let at = match self.index.get(&key) {
            Some(&at) => at,
            None => {
                m.map_room(&mut self.index)?;
                m.push(&mut self.list, (key, fresh))?;
                let at = self.list.len() - 1;
                self.index.insert(key, at);
                at
            }
        };
        self.list.get_mut(at).map(|(_, v)| v).ok_or(Over::TooLarge)
    }
}

fn read(m: &mut Meter, tape: &[u8], success: usize) -> Metered<BattleInput> {
    let drop_rows = array(tape, field(tape, success, b"resultDropInfos"));
    let mut qp_parts = 0usize;
    let mut qp = 0i64;
    for part in [b"phaseClearQp".as_slice(), b"firstClearRewardQp"] {
        if let Some(value) = tape_long(tape, success, part) {
            qp_parts += 1;
            qp = qp.wrapping_add(value);
        }
    }
    let mut sums: Ordered<(i32, i64), i64> = Ordered::new();
    if let Some(rows) = drop_rows {
        for row in items(tape, rows).filter(|&i| tag(tape, i) == OBJ) {
            let Some(item_type) = tape_long(tape, row, b"type") else {
                continue;
            };
            let Some(id) = tape_long(tape, row, b"objectId") else {
                continue;
            };
            let Some(num) = tape_long(tape, row, b"num").filter(|n| *n >= 0) else {
                continue;
            };
            let item_type = item_type as i32;
            if item_type == 2 && id == 1 {
                qp_parts += 1;
                qp = qp.wrapping_add(num);
                continue;
            }
            let gained = sums.entry(m, (item_type, id), 0)?;
            *gained = gained.wrapping_add(num);
        }
    }
    let mut gains_items = m.exact(sums.list.len())?;
    for &((item_type, object_id), gained) in &sums.list {
        gains_items.push(GainedItem {
            item_type,
            object_id,
            gained,
            holdings: None,
        });
    }
    drop(sums);
    let drops = match drop_rows {
        Some(rows) => captured_drops(m, tape, rows)?,
        None => None,
    };
    let old_game = array(tape, field(tape, success, b"oldUserGame")).and_then(|rows| {
        items(tape, rows)
            .find(|&i| tag(tape, i) == OBJ)
            .map(|row| tape_long(tape, row, b"exp"))
    });
    let mut old_collection = Vec::new();
    if let Some(rows) = array(tape, field(tape, success, b"oldUserSvtCollection")) {
        for row in items(tape, rows).filter(|&i| tag(tape, i) == OBJ) {
            m.push(
                &mut old_collection,
                BondRow {
                    svt_id: tape_long(tape, row, b"svtId"),
                    friendship: tape_long(tape, row, b"friendship"),
                    rank: tape_long(tape, row, b"friendshipRank"),
                    exceed: tape_long(tape, row, b"friendshipExceedCount"),
                },
            )?;
        }
    }
    let mut old_user_svt = Vec::new();
    if let Some(rows) = array(tape, field(tape, success, b"oldUserSvt")) {
        for row in items(tape, rows).filter(|&i| tag(tape, i) == OBJ) {
            let svt = tape_long(tape, row, b"svtId").unwrap_or(0);
            if svt <= 0 {
                continue;
            }
            if let Some(id) = tape_long(tape, row, b"id") {
                m.push(&mut old_user_svt, (id, svt))?;
            }
        }
    }
    let deck = match object(tape, field(tape, success, b"myDeck"))
        .and_then(|d| array(tape, field(tape, d, b"svts")))
    {
        Some(svts) => {
            let mut rows = Vec::new();
            for element in items(tape, svts) {
                let row = if tag(tape, element) == OBJ {
                    DeckRow {
                        support: tape_true(tape, element, b"isFollowerSvt")
                            || tape_long(tape, element, b"followerType").unwrap_or(0) != 0
                            || tape_long(tape, element, b"npcFollowerSvtId").unwrap_or(0) != 0,
                        id: tape_long(tape, element, b"id"),
                        user_svt_id: tape_long(tape, element, b"userSvtId"),
                        svt_id: tape_long(tape, element, b"svtId"),
                    }
                } else {
                    DeckRow::default()
                };
                m.push(&mut rows, row)?;
            }
            Some(rows)
        }
        None => None,
    };
    Ok(BattleInput {
        items: gains_items,
        qp: (qp_parts > 0).then_some(qp),
        drops,
        old_game,
        old_collection,
        old_user_svt,
        deck,
    })
}

fn captured_drops(m: &mut Meter, tape: &[u8], rows: usize) -> Metered<Option<Vec<(i64, i64)>>> {
    let mut counts: Ordered<i64, i64> = Ordered::new();
    for row in items(tape, rows) {
        if tag(tape, row) != OBJ {
            return Ok(None);
        }
        let Some(item_type) = tape_long(tape, row, b"type") else {
            return Ok(None);
        };
        if item_type != 2 {
            continue;
        }
        let Some(id) = tape_long(tape, row, b"objectId") else {
            return Ok(None);
        };
        let Some(num) = tape_long(tape, row, b"num").filter(|n| *n >= 0) else {
            return Ok(None);
        };
        let total = counts.entry(m, id, 0)?;
        if num > i64::MAX - *total {
            return Ok(None);
        }
        *total += num;
    }
    let mut out = m.exact(counts.list.len())?;
    out.extend_from_slice(&counts.list);
    Ok(Some(out))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::DEFAULT_READ_SIZE;
    use crate::budget::Budget;
    use crate::decode::SliceSource;
    use crate::store::Store;
    use crate::view::Selection;
    use crate::{json, text};
    use std::mem::size_of;

    const ROWS: usize = 3000;

    fn tape_of(body: &str) -> Vec<u8> {
        let budget = Budget::new(usize::MAX);
        let source = Box::new(SliceSource::new(body.as_bytes()));
        let mut reader = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget).unwrap();
        let mut store = Store::new(&budget);
        assert!(json::read(&mut reader, &mut store, &Selection::whole()).is_ok());
        reader.release(&budget);
        store.tape.clone()
    }

    fn rows(each: impl Fn(usize) -> String) -> String {
        (0..ROWS).map(each).collect::<Vec<_>>().join(",")
    }

    fn charged(success: &str) -> (BattleInput, usize) {
        let tape = tape_of(&format!(r#"{{"response":[{{"success":{success}}}]}}"#));
        let at = super::success(&tape).unwrap();
        let mut meter = Meter::new(usize::MAX);
        let input = read(&mut meter, &tape, at).unwrap();
        (input, meter.used())
    }

    #[test]
    fn the_summed_drops_are_metered_while_they_are_summed() {
        let drops = rows(|i| format!(r#"{{"type":1,"objectId":{i},"num":1}}"#));
        let (input, used) = charged(&format!(r#"{{"resultDropInfos":[{drops}]}}"#));
        assert_eq!(input.items.len(), ROWS);
        assert_eq!(input.drops.as_deref(), Some([].as_slice()));
        let sums = ROWS * size_of::<((i32, i64), i64)>();
        assert!(used >= vec_heap(&input.items) + sums, "used {used}");
    }

    #[test]
    fn the_captured_drop_counts_are_metered_while_they_are_counted() {
        let drops = rows(|i| format!(r#"{{"type":2,"objectId":{},"num":1}}"#, i + 2));
        let tape = tape_of(&format!(r#"{{"resultDropInfos":[{drops}]}}"#));
        let at = array(&tape, field(&tape, 0, b"resultDropInfos")).unwrap();
        let mut meter = Meter::new(usize::MAX);
        let out = captured_drops(&mut meter, &tape, at).unwrap().unwrap();
        assert_eq!(out.len(), ROWS);
        let counts = ROWS * size_of::<(i64, i64)>();
        assert!(
            meter.used() >= vec_heap(&out) + counts,
            "used {}",
            meter.used()
        );
    }

    #[test]
    fn the_old_collection_rows_are_metered() {
        let old = rows(|_| "{}".to_owned());
        let (input, used) = charged(&format!(r#"{{"oldUserSvtCollection":[{old}]}}"#));
        assert_eq!(input.old_collection.len(), ROWS);
        assert!(used >= vec_heap(&input.old_collection), "used {used}");
    }

    #[test]
    fn the_old_user_svt_pairs_are_metered() {
        let old = rows(|i| format!(r#"{{"id":{i},"svtId":1}}"#));
        let (input, used) = charged(&format!(r#"{{"oldUserSvt":[{old}]}}"#));
        assert_eq!(input.old_user_svt.len(), ROWS);
        assert!(used >= vec_heap(&input.old_user_svt), "used {used}");
    }

    #[test]
    fn a_failed_allocation_in_the_battle_extraction_is_out_of_memory() {
        let read = read_with(usize::MAX, |m| {
            m.exact::<u64>(usize::MAX / 8)?;
            Ok(BattleInput::default())
        });
        assert_eq!(read, BattleRead::Refused(Over::OutOfMemory));
        let over = read_with(16, |m| {
            m.exact::<u64>(3)?;
            Ok(BattleInput::default())
        });
        assert_eq!(over, BattleRead::Refused(Over::TooLarge));
        assert_eq!(over.held_bytes(), 0);
    }

    #[test]
    fn an_ordered_map_keeps_the_first_position_and_counts_its_room() {
        let mut m = Meter::new(usize::MAX);
        let mut map: Ordered<i64, i64> = Ordered::new();
        *map.entry(&mut m, 5, 0).unwrap_or(&mut 0) += 1;
        *map.entry(&mut m, 3, 0).unwrap_or(&mut 0) += 1;
        *map.entry(&mut m, 5, 0).unwrap_or(&mut 0) += 10;
        assert_eq!(map.list, vec![(5, 11), (3, 1)]);
        assert_eq!(map.get(&3), Some(&1));
        assert!(m.used() > 0);
        let mut small = Meter::new(100);
        let mut refused: Ordered<i64, i64> = Ordered::new();
        assert_eq!(refused.entry(&mut small, 1, 0).err(), Some(Over::TooLarge));
        assert!(refused.list.is_empty());
    }
}
