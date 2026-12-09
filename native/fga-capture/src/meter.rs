use crate::store::REPL_BYTE;
use std::collections::{HashMap, HashSet};
use std::hash::Hash;
use std::mem::size_of;
use std::sync::Arc;

pub const EXTRACT_LIMIT: usize = crate::MAX_OUTPUT;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Over {
    TooLarge,
    OutOfMemory,
}

pub(crate) type Metered<T> = Result<T, Over>;

pub(crate) struct Meter {
    used: usize,
    limit: usize,
}

const ARC_COUNTS: usize = 2 * size_of::<usize>();

fn table_bytes<T>(capacity: usize) -> usize {
    let buckets = capacity
        .saturating_mul(8)
        .div_ceil(7)
        .max(4)
        .checked_next_power_of_two()
        .unwrap_or(usize::MAX);
    buckets.saturating_mul(size_of::<T>().saturating_add(1))
}

impl Meter {
    pub(crate) fn new(limit: usize) -> Meter {
        Meter { used: 0, limit }
    }

    #[cfg(test)]
    pub(crate) fn used(&self) -> usize {
        self.used
    }

    fn charge(&mut self, bytes: usize) -> Metered<()> {
        let used = self.used.checked_add(bytes).ok_or(Over::TooLarge)?;
        if used > self.limit {
            return Err(Over::TooLarge);
        }
        self.used = used;
        Ok(())
    }

    pub(crate) fn reserve<T>(&mut self, v: &mut Vec<T>, additional: usize) -> Metered<()> {
        let wanted = v.len().checked_add(additional).ok_or(Over::TooLarge)?;
        let before = v.capacity();
        if wanted <= before {
            return Ok(());
        }
        let target = wanted.max(before.saturating_mul(2)).max(4);
        let size = size_of::<T>().max(1);
        self.charge((target - before).saturating_mul(size))?;
        v.try_reserve_exact(target - v.len())
            .map_err(|_| Over::OutOfMemory)?;
        let extra = v.capacity().saturating_sub(target).saturating_mul(size);
        self.charge(extra)
    }

    pub(crate) fn push<T>(&mut self, v: &mut Vec<T>, item: T) -> Metered<()> {
        self.reserve(v, 1)?;
        v.push(item);
        Ok(())
    }

    pub(crate) fn exact<T>(&mut self, n: usize) -> Metered<Vec<T>> {
        let mut v = Vec::new();
        if n > 0 {
            self.charge(n.saturating_mul(size_of::<T>().max(1)))?;
            v.try_reserve_exact(n).map_err(|_| Over::OutOfMemory)?;
        }
        Ok(v)
    }

    pub(crate) fn copy(&mut self, bytes: &[u8]) -> Metered<Vec<u8>> {
        let marks = bytes.iter().filter(|&&b| b == REPL_BYTE).count();
        let mut out = self.exact(bytes.len().saturating_add(2 * marks))?;
        if marks == 0 {
            out.extend_from_slice(bytes);
            return Ok(out);
        }
        for &b in bytes {
            if b == REPL_BYTE {
                out.extend_from_slice("\u{FFFD}".as_bytes());
            } else {
                out.push(b);
            }
        }
        Ok(out)
    }

    pub(crate) fn arc<T>(&mut self, value: T) -> Metered<Arc<T>> {
        self.charge(size_of::<T>().saturating_add(ARC_COUNTS))?;
        Ok(Arc::new(value))
    }

    pub(crate) fn map_room<K: Eq + Hash, V>(&mut self, map: &mut HashMap<K, V>) -> Metered<()> {
        if map.len() < map.capacity() {
            return Ok(());
        }
        let before = map.capacity();
        let target = before.saturating_mul(2).max(4);
        self.charge(table_bytes::<(K, V)>(target).saturating_sub(table_bytes::<(K, V)>(before)))?;
        map.try_reserve(target - map.len())
            .map_err(|_| Over::OutOfMemory)?;
        self.charge(
            table_bytes::<(K, V)>(map.capacity()).saturating_sub(table_bytes::<(K, V)>(target)),
        )
    }

    pub(crate) fn set_insert<K: Eq + Hash>(
        &mut self,
        set: &mut HashSet<K>,
        key: K,
    ) -> Metered<bool> {
        if set.contains(&key) {
            return Ok(false);
        }
        if set.len() == set.capacity() {
            let before = set.capacity();
            let target = before.saturating_mul(2).max(4);
            self.charge(table_bytes::<K>(target).saturating_sub(table_bytes::<K>(before)))?;
            set.try_reserve(target - set.len())
                .map_err(|_| Over::OutOfMemory)?;
            self.charge(table_bytes::<K>(set.capacity()).saturating_sub(table_bytes::<K>(target)))?;
        }
        Ok(set.insert(key))
    }
}

pub(crate) fn vec_heap<T>(v: &Vec<T>) -> usize {
    v.capacity().saturating_mul(size_of::<T>())
}

pub(crate) fn set_heap<K>(set: &HashSet<K>) -> usize {
    if set.capacity() == 0 {
        0
    } else {
        table_bytes::<K>(set.capacity())
    }
}

pub(crate) fn map_heap<K, V>(map: &HashMap<K, V>) -> usize {
    if map.capacity() == 0 {
        0
    } else {
        table_bytes::<(K, V)>(map.capacity())
    }
}

pub(crate) fn arc_heap<T>() -> usize {
    size_of::<T>().saturating_add(ARC_COUNTS)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_meter_refuses_before_its_limit_and_keeps_what_it_counted() {
        let mut meter = Meter::new(64);
        let mut v: Vec<u64> = Vec::new();
        for i in 0..8 {
            assert_eq!(meter.push(&mut v, i), Ok(()));
        }
        assert_eq!(meter.used(), vec_heap(&v));
        assert_eq!(meter.push(&mut v, 8), Err(Over::TooLarge));
        assert_eq!(v.len(), 8);
        assert_eq!(meter.used(), 64);
    }

    #[test]
    fn a_copy_counts_the_replacement_character() {
        let mut meter = Meter::new(100);
        let out = meter.copy(&[b'a', REPL_BYTE]).unwrap_or_default();
        assert_eq!(out, "a\u{FFFD}".as_bytes());
        assert_eq!(meter.used(), 4);
        assert_eq!(Meter::new(3).copy(&[b'a', REPL_BYTE]), Err(Over::TooLarge));
    }
}
