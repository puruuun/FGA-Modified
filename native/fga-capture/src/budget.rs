use std::cell::Cell;
use std::mem::size_of;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct OutOfMemory;

pub struct Budget {
    used: Cell<usize>,
    peak: Cell<usize>,
    limit: usize,
}

impl Budget {
    pub fn new(limit: usize) -> Budget {
        Budget {
            used: Cell::new(0),
            peak: Cell::new(0),
            limit,
        }
    }

    pub fn peak(&self) -> usize {
        self.peak.get()
    }

    fn charge(&self, bytes: usize) -> Result<(), OutOfMemory> {
        let used = self.used.get().checked_add(bytes).ok_or(OutOfMemory)?;
        if used > self.limit {
            return Err(OutOfMemory);
        }
        self.used.set(used);
        self.peak.set(self.peak.get().max(used));
        Ok(())
    }

    fn force(&self, bytes: usize) {
        let used = self.used.get().saturating_add(bytes);
        self.used.set(used);
        self.peak.set(self.peak.get().max(used));
    }

    pub fn release(&self, bytes: usize) {
        self.used.set(self.used.get().saturating_sub(bytes));
    }

    pub fn reserve_exact<T>(&self, v: &mut Vec<T>, additional: usize) -> Result<(), OutOfMemory> {
        let before = v.capacity();
        let wanted = v.len().checked_add(additional).ok_or(OutOfMemory)?;
        if wanted <= before {
            return Ok(());
        }
        let size = size_of::<T>().max(1);
        let charged = (wanted - before).checked_mul(size).ok_or(OutOfMemory)?;
        self.charge(charged)?;
        if v.try_reserve_exact(additional).is_err() {
            self.release(charged);
            return Err(OutOfMemory);
        }
        let actual = v.capacity().saturating_sub(before).saturating_mul(size);
        if actual > charged {
            self.force(actual - charged);
        } else {
            self.release(charged - actual);
        }
        Ok(())
    }

    pub fn filled<T: Clone>(&self, n: usize, value: T) -> Result<Vec<T>, OutOfMemory> {
        let mut v = Vec::new();
        self.reserve_exact(&mut v, n)?;
        v.resize(n, value);
        Ok(v)
    }

    pub fn free<T>(&self, v: Vec<T>) {
        self.release(v.capacity().saturating_mul(size_of::<T>().max(1)));
    }
}
