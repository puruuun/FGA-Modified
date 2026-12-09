use crate::store::REPL_BYTE;
use std::collections::{HashMap, HashSet, TryReserveError};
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

#[derive(Debug)]
pub(crate) struct Meter {
    used: usize,
    limit: usize,
    #[cfg(test)]
    allocations: usize,
    #[cfg(test)]
    refuse_at: Option<usize>,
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
        Meter {
            used: 0,
            limit,
            #[cfg(test)]
            allocations: 0,
            #[cfg(test)]
            refuse_at: None,
        }
    }

    #[cfg(test)]
    pub(crate) fn used(&self) -> usize {
        self.used
    }

    #[cfg(test)]
    pub(crate) fn refusing_at(limit: usize, refuse_at: Option<usize>) -> Meter {
        Meter {
            refuse_at,
            ..Meter::new(limit)
        }
    }

    #[cfg(test)]
    pub(crate) fn allocations(&self) -> usize {
        self.allocations
    }

    #[cfg(test)]
    fn allocation(&mut self) -> Metered<()> {
        let at = self.allocations;
        self.allocations += 1;
        if self.refuse_at == Some(at) {
            return Err(Over::OutOfMemory);
        }
        Ok(())
    }

    #[cfg(not(test))]
    #[inline(always)]
    fn allocation(&mut self) -> Metered<()> {
        Ok(())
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
        self.allocation()?;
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
            self.allocation()?;
            v.try_reserve_exact(n).map_err(|_| Over::OutOfMemory)?;
        }
        Ok(v)
    }

    pub(crate) fn bytes(&mut self, bytes: &[u8]) -> Metered<Vec<u8>> {
        let mut out = self.exact(bytes.len())?;
        out.extend_from_slice(bytes);
        Ok(out)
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
        self.allocation()?;
        Ok(Arc::new(value))
    }

    pub(crate) fn map_room<K: Eq + Hash, V>(&mut self, map: &mut HashMap<K, V>) -> Metered<()> {
        self.map_room_by(map, |map, more| map.try_reserve(more))
    }

    fn map_room_by<K: Eq + Hash, V>(
        &mut self,
        map: &mut HashMap<K, V>,
        reserve: impl FnOnce(&mut HashMap<K, V>, usize) -> Result<(), TryReserveError>,
    ) -> Metered<()> {
        if map.len() < map.capacity() {
            return Ok(());
        }
        let before = map.capacity();
        let target = before.saturating_mul(2).max(4);
        self.charge(table_bytes::<(K, V)>(target).saturating_sub(table_bytes::<(K, V)>(before)))?;
        let more = target - map.len();
        self.allocation()?;
        reserve(map, more).map_err(|_| Over::OutOfMemory)?;
        self.charge(
            table_bytes::<(K, V)>(map.capacity()).saturating_sub(table_bytes::<(K, V)>(target)),
        )
    }

    pub(crate) fn set_insert<K: Eq + Hash>(
        &mut self,
        set: &mut HashSet<K>,
        key: K,
    ) -> Metered<bool> {
        self.set_insert_by(set, key, |set, more| set.try_reserve(more))
    }

    fn set_insert_by<K: Eq + Hash>(
        &mut self,
        set: &mut HashSet<K>,
        key: K,
        reserve: impl FnOnce(&mut HashSet<K>, usize) -> Result<(), TryReserveError>,
    ) -> Metered<bool> {
        if set.contains(&key) {
            return Ok(false);
        }
        if set.len() == set.capacity() {
            let before = set.capacity();
            let target = before.saturating_mul(2).max(4);
            self.charge(table_bytes::<K>(target).saturating_sub(table_bytes::<K>(before)))?;
            let more = target - set.len();
            self.allocation()?;
            reserve(set, more).map_err(|_| Over::OutOfMemory)?;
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

pub(crate) fn pushed<T>(items: usize) -> usize {
    if items == 0 {
        return 0;
    }
    items
        .checked_next_power_of_two()
        .unwrap_or(usize::MAX)
        .max(4)
        .saturating_mul(size_of::<T>().max(1))
}

pub(crate) fn inserted<K, V>(entries: usize) -> usize {
    if entries == 0 {
        return 0;
    }
    table_bytes::<(K, V)>(entries.max(4)).saturating_sub(table_bytes::<(K, V)>(0))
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

    fn refused() -> TryReserveError {
        Vec::<u64>::new().try_reserve(usize::MAX).unwrap_err()
    }

    #[test]
    fn a_vec_reservation_that_the_allocator_refuses_is_out_of_memory() {
        let mut meter = Meter::new(usize::MAX);
        let mut v: Vec<u64> = Vec::new();
        assert_eq!(
            meter.reserve(&mut v, usize::MAX / 8),
            Err(Over::OutOfMemory)
        );
        assert_eq!(v.capacity(), 0);
        assert_eq!(Meter::new(16).reserve(&mut v, 3), Err(Over::TooLarge));
    }

    #[test]
    fn a_map_reservation_that_the_allocator_refuses_is_out_of_memory() {
        let mut meter = Meter::new(usize::MAX);
        let mut map: HashMap<u64, u64> = HashMap::new();
        assert_eq!(
            meter.map_room_by(&mut map, |_, _| Err(refused())),
            Err(Over::OutOfMemory)
        );
        assert_eq!(map.capacity(), 0);
        assert_eq!(Meter::new(0).map_room(&mut map), Err(Over::TooLarge));
        assert_eq!(meter.map_room(&mut map), Ok(()));
        assert!(map.capacity() >= 4);
    }

    #[test]
    fn a_set_reservation_that_the_allocator_refuses_is_out_of_memory() {
        let mut meter = Meter::new(usize::MAX);
        let mut set: HashSet<u64> = HashSet::new();
        assert_eq!(
            meter.set_insert_by(&mut set, 1, |_, _| Err(refused())),
            Err(Over::OutOfMemory)
        );
        assert!(set.is_empty());
        assert_eq!(Meter::new(0).set_insert(&mut set, 1), Err(Over::TooLarge));
        assert_eq!(meter.set_insert(&mut set, 1), Ok(true));
        assert!(set.contains(&1));
    }

    #[test]
    fn a_byte_copy_is_exact_and_keeps_every_byte() {
        let mut meter = Meter::new(3);
        assert_eq!(
            meter.bytes(&[b'a', REPL_BYTE, b'b']),
            Ok(vec![b'a', REPL_BYTE, b'b'])
        );
        assert_eq!(meter.used(), 3);
        assert_eq!(meter.bytes(b"c"), Err(Over::TooLarge));
    }

    #[test]
    fn pushed_is_what_a_run_of_pushes_charges() {
        for items in 0..2_100usize {
            let mut meter = Meter::new(usize::MAX);
            let mut v: Vec<u64> = Vec::new();
            for i in 0..items {
                assert_eq!(meter.push(&mut v, i as u64), Ok(()));
            }
            assert_eq!(meter.used(), pushed::<u64>(items), "{items}");
            assert_eq!(meter.used(), vec_heap(&v), "{items}");
        }
    }

    #[test]
    fn inserted_is_what_a_run_of_map_inserts_charges() {
        for entries in 0..5_000usize {
            let mut meter = Meter::new(usize::MAX);
            let mut map: HashMap<Vec<u8>, usize> = HashMap::new();
            for i in 0..entries {
                assert_eq!(meter.map_room(&mut map), Ok(()));
                map.insert(i.to_le_bytes().to_vec(), i);
            }
            assert_eq!(
                meter.used(),
                inserted::<Vec<u8>, usize>(entries),
                "{entries}"
            );
        }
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
