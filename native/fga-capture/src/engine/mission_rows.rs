use crate::lexer::scan_scalar;
use crate::response::Text;
use std::sync::Arc;

const MAX_ROWS: usize = 65_536;

pub(super) fn project(name: &[u8], data: &[u8]) -> Option<(Text, Text)> {
    let (fields, width): (&[&[u8]], usize) = match name {
        b"userEventMission" => (&[b"missionId", b"missionProgressType"], 2),
        b"userEventMissionStamp" => (&[b"missionId", b"missionProgressType", b"updatedAt"], 3),
        b"userEventMissionConditionDetail" => (
            &[b"conditionDetailId", b"progressNum", b"missionTargetId"],
            2,
        ),
        b"userQuest" => (&[b"questId", b"clearNum", b"questPhase"], 3),
        _ => return None,
    };
    let mut rest = data.strip_prefix(b"[")?.strip_suffix(b"]")?;
    let count = rest.iter().filter(|&&c| c == b'}').count();
    if count == 0 || count > MAX_ROWS {
        return None;
    }
    let size = 4 + count * width * 8;
    let tag = b"i64le1.";
    if size + tag.len() >= data.len() {
        return None;
    }
    let mut bytes = Vec::new();
    bytes.try_reserve_exact(size).ok()?;
    bytes.extend_from_slice(&u32::try_from(count).ok()?.to_le_bytes());
    for i in 0..count {
        if i > 0 {
            rest = rest.strip_prefix(b",")?;
        }
        rest = rest.strip_prefix(b"{")?;
        let mut row = [None; 3];
        if !rest.starts_with(b"}") {
            loop {
                let scalar = scan_scalar(rest, true)?;
                rest = rest.get(scalar.len..)?;
                let key = scalar.key?;
                if let Some(index) = fields.iter().position(|&field| field == key) {
                    let slot = row.get_mut(index)?;
                    if slot.is_some() || scalar.string || scalar.value.starts_with(b"+") {
                        return None;
                    }
                    *slot = Some(
                        std::str::from_utf8(scalar.value)
                            .ok()?
                            .parse::<i64>()
                            .ok()?,
                    );
                }
                if !scalar.comma {
                    break;
                }
            }
        }
        rest = rest.strip_prefix(b"}")?;
        for field in row.iter().take(width) {
            bytes.extend_from_slice(&field.unwrap_or_default().to_le_bytes());
        }
    }
    if !rest.is_empty() {
        return None;
    }
    let mut key = Vec::new();
    key.try_reserve_exact(tag.len() + name.len()).ok()?;
    key.extend_from_slice(tag);
    key.extend_from_slice(name);
    Some((Arc::new(key), Arc::new(bytes)))
}

#[cfg(test)]
mod tests;
