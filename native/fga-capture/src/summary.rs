use crate::canon::{self, Kind, Malformed};
use crate::state::AccountState;

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct AccountSummary {
    pub master_name: String,
    pub level: i64,
    pub ap: i64,
    pub ap_max: i64,
    pub carry_over_act_point: i64,
    pub stone: i64,
    pub free_stone: i64,
    pub charge_stone: i64,
    pub fragments: i64,
    pub golden_apples: i64,
    pub silver_apples: i64,
    pub bronze_apples: i64,
    pub copper_apples: i64,
    pub bronze_saplings: i64,
    pub tickets: i64,
    pub mana_prisms: i64,
    pub rare_prisms: i64,
    pub qp: i64,
    pub snapshot_time: i64,
    pub last_update_time: i64,
    pub act_recover_at: i64,
}

pub fn ap_at(max: i64, recover: i64, now: i64) -> Option<i64> {
    if recover <= now {
        return Some(max);
    }
    if max < 0 {
        return None;
    }
    let behind = ((recover as f64 - now as f64) / 300.0).ceil() as i64;
    Some(max.wrapping_sub(behind).clamp(0, max))
}

fn first_object(rows: &[u8]) -> Result<Option<&[u8]>, Malformed> {
    match canon::items(rows)?.next() {
        Some(row) => {
            let row = row?;
            Ok((canon::kind(row) == Kind::Object).then_some(row))
        }
        None => Ok(None),
    }
}

fn number(object: Option<&[u8]>, field: &[u8]) -> Result<Option<i64>, Malformed> {
    let Some(object) = object else {
        return Ok(None);
    };
    Ok(canon::member(object, field)?
        .and_then(canon::content)
        .and_then(|c| canon::long_or_null(&c)))
}

fn text(object: Option<&[u8]>, field: &[u8]) -> Result<Option<String>, Malformed> {
    let Some(object) = object else {
        return Ok(None);
    };
    Ok(canon::member(object, field)?
        .and_then(canon::content)
        .map(|c| String::from_utf8_lossy(&c).into_owned()))
}

impl AccountSummary {
    pub fn from(state: &AccountState, now: i64) -> Result<AccountSummary, Malformed> {
        let table = state
            .table(b"userGame")
            .or_else(|| state.table(b"tblUserGame"));
        let game = match table {
            Some(rows) => first_object(rows)?,
            None => None,
        };
        let n = |field: &[u8]| -> Result<i64, Malformed> { Ok(number(game, field)?.unwrap_or(0)) };
        let mut fragments = 0;
        let mut golden = 0;
        let mut silver = 0;
        let mut copper = 0;
        let mut saplings = 0;
        let mut bronze = 0;
        let mut tickets = 0;
        if let Some(rows) = state.table(b"userItem") {
            for row in canon::items(rows)? {
                let row = row?;
                if canon::kind(row) != Kind::Object {
                    continue;
                }
                let id = number(Some(row), b"itemId")?.unwrap_or(-1);
                let num = number(Some(row), b"num")?.unwrap_or(0);
                let slot = match id {
                    16 => &mut fragments,
                    100 => &mut golden,
                    101 => &mut silver,
                    102 => &mut copper,
                    103 => &mut saplings,
                    104 => &mut bronze,
                    4001 => &mut tickets,
                    _ => continue,
                };
                *slot = num;
            }
        }
        let max = n(b"actMax")?.max(0);
        let recover = n(b"actRecoverAt")?;
        Ok(AccountSummary {
            master_name: text(game, b"name")?.unwrap_or_default(),
            level: n(b"lv")?,
            ap: ap_at(max, recover, now).unwrap_or(max),
            ap_max: max,
            carry_over_act_point: n(b"carryOverActPoint")?,
            stone: n(b"stone")?,
            free_stone: n(b"freeStone")?,
            charge_stone: n(b"chargeStone")?,
            fragments,
            golden_apples: golden,
            silver_apples: silver,
            bronze_apples: bronze,
            copper_apples: copper,
            bronze_saplings: saplings,
            tickets,
            mana_prisms: n(b"mana")?,
            rare_prisms: n(b"rarePri")?,
            qp: n(b"qp")?,
            snapshot_time: state.snapshot_time(),
            last_update_time: state.last_update_time(),
            act_recover_at: recover,
        })
    }

    pub fn at_time(&self, now: i64) -> Option<AccountSummary> {
        Some(AccountSummary {
            ap: ap_at(self.ap_max, self.act_recover_at, now)?,
            ..self.clone()
        })
    }
}

pub fn game_name(state: &AccountState) -> Result<Option<String>, Malformed> {
    let game = match state.table(b"userGame") {
        Some(rows) => first_object(rows)?,
        None => None,
    };
    text(game, b"name")
}

pub fn snapshot_id(state: &AccountState) -> Result<Option<String>, Malformed> {
    let Some(rows) = state.table(b"userGame") else {
        return Ok(None);
    };
    let mut found: Option<Vec<u8>> = None;
    for row in canon::items(rows)? {
        let row = row?;
        if canon::kind(row) != Kind::Object {
            continue;
        }
        let Some(id) = canon::member(row, b"userId")?.and_then(canon::content) else {
            continue;
        };
        match &found {
            None => found = Some(id.into_owned()),
            Some(seen) if seen.as_slice() == id.as_ref() => {}
            Some(_) => return Ok(None),
        }
    }
    Ok(found.map(|id| String::from_utf8_lossy(&id).into_owned()))
}

pub fn safe_id(id: &str) -> bool {
    !id.is_empty()
        && id
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;

    #[test]
    fn the_last_row_of_an_item_wins_and_other_items_are_left_out() {
        let items = br#"[{"itemId":100,"num":1},{"itemId":16,"num":4},{"itemId":100,"num":7},{"itemId":4001,"num":2},{"itemId":999,"num":5},{"num":8},{"itemId":101},{"itemId":101,"num":3},{"itemId":4001,"num":0}]"#;
        let state = AccountState::new(
            vec![(Arc::new(b"userItem".to_vec()), Arc::new(items.to_vec()))],
            Arc::new(b"[]".to_vec()),
            None,
            1,
            1,
        );
        let summary = AccountSummary::from(&state, 1).unwrap();
        assert_eq!(
            [
                summary.golden_apples,
                summary.fragments,
                summary.silver_apples,
                summary.tickets,
                summary.bronze_apples,
                summary.copper_apples,
                summary.bronze_saplings,
            ],
            [7, 4, 3, 0, 0, 0, 0]
        );
    }
}
