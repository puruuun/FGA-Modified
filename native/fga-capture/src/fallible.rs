use std::collections::{HashMap, HashSet};
use std::hash::{BuildHasher, Hash};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct NoRoom;

#[cfg(test)]
pub(crate) mod inject {
    use std::cell::Cell;

    thread_local! {
        static COUNT: Cell<usize> = const { Cell::new(0) };
        static REFUSE_AT: Cell<Option<usize>> = const { Cell::new(None) };
    }

    pub(crate) fn counted<T>(refuse_at: Option<usize>, work: impl FnOnce() -> T) -> (T, usize) {
        COUNT.with(|c| c.set(0));
        REFUSE_AT.with(|r| r.set(refuse_at));
        let out = work();
        REFUSE_AT.with(|r| r.set(None));
        (out, COUNT.with(Cell::get))
    }

    pub(super) fn allocation() -> bool {
        let at = COUNT.with(|c| {
            let at = c.get();
            c.set(at + 1);
            at
        });
        REFUSE_AT.with(Cell::get) != Some(at)
    }
}

#[cfg(test)]
fn allocation() -> Result<(), NoRoom> {
    if inject::allocation() {
        Ok(())
    } else {
        Err(NoRoom)
    }
}

#[cfg(not(test))]
#[inline(always)]
fn allocation() -> Result<(), NoRoom> {
    Ok(())
}

#[inline]
pub(crate) fn reserve<T>(v: &mut Vec<T>, additional: usize) -> Result<(), NoRoom> {
    if v.capacity() - v.len() >= additional {
        return Ok(());
    }
    allocation()?;
    v.try_reserve(additional).map_err(|_| NoRoom)
}

#[inline]
pub(crate) fn reserve_exact<T>(v: &mut Vec<T>, additional: usize) -> Result<(), NoRoom> {
    if v.capacity() - v.len() >= additional {
        return Ok(());
    }
    allocation()?;
    v.try_reserve_exact(additional).map_err(|_| NoRoom)
}

#[inline]
pub(crate) fn push<T>(v: &mut Vec<T>, item: T) -> Result<(), NoRoom> {
    reserve(v, 1)?;
    v.push(item);
    Ok(())
}

pub(crate) fn copied<T: Clone>(items: &[T]) -> Result<Vec<T>, NoRoom> {
    let mut out = Vec::new();
    reserve_exact(&mut out, items.len())?;
    out.extend_from_slice(items);
    Ok(out)
}

pub(crate) fn map_room<K: Eq + Hash, V, S: BuildHasher>(
    map: &mut HashMap<K, V, S>,
    additional: usize,
) -> Result<(), NoRoom> {
    if map.capacity() - map.len() >= additional {
        return Ok(());
    }
    allocation()?;
    map.try_reserve(additional).map_err(|_| NoRoom)
}

pub(crate) fn set_room<K: Eq + Hash, S: BuildHasher>(
    set: &mut HashSet<K, S>,
    additional: usize,
) -> Result<(), NoRoom> {
    if set.capacity() - set.len() >= additional {
        return Ok(());
    }
    allocation()?;
    set.try_reserve(additional).map_err(|_| NoRoom)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_call_that_needs_no_room_is_not_counted_and_each_growth_is() {
        let ((), count) = inject::counted(None, || {
            let mut v: Vec<u8> = Vec::new();
            reserve(&mut v, 0).unwrap();
            push(&mut v, 1).unwrap();
            reserve(&mut v, 1).unwrap();
            let _ = copied(&v).unwrap();
            let _ = copied::<u8>(&[]).unwrap();
            let mut m: HashMap<u8, u8> = HashMap::new();
            map_room(&mut m, 1).unwrap();
            map_room(&mut m, 1).unwrap();
            let mut s: HashSet<u8> = HashSet::new();
            set_room(&mut s, 2).unwrap();
        });
        assert_eq!(count, 4);
        let (refused, _) = inject::counted(Some(0), || {
            let mut v: Vec<u8> = Vec::new();
            push(&mut v, 1)
        });
        assert_eq!(refused, Err(NoRoom));
    }
}
