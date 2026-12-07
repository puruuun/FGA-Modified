// #924, docs/agents/rust-native.md

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OsError {
    pub errno: Option<i32>,
    pub message: String,
}

#[cfg(all(
    feature = "tract-threads",
    any(target_os = "android", target_os = "linux")
))]
mod imp {
    use super::OsError;

    const SET_BYTES: usize = std::mem::size_of::<libc::cpu_set_t>();
    const SET_BITS: usize = 8 * SET_BYTES;

    fn last(call: &str) -> OsError {
        let error = std::io::Error::last_os_error();
        OsError {
            errno: error.raw_os_error(),
            message: format!("{call}: {error}"),
        }
    }

    pub fn current_tid() -> i32 {
        // SAFETY: gettid takes no arguments, has no preconditions and cannot fail.
        unsafe { libc::gettid() }
    }

    fn empty() -> libc::cpu_set_t {
        // SAFETY: cpu_set_t is a plain array of integers, for which all-zero bits are a valid empty set.
        unsafe { std::mem::zeroed() }
    }

    pub fn get(tid: i32) -> Result<Vec<u32>, OsError> {
        let mut set = empty();
        // SAFETY: `set` is a live, writable cpu_set_t and SET_BYTES is its exact size, so the kernel writes only inside it.
        let rc = unsafe { libc::sched_getaffinity(tid, SET_BYTES, &mut set) };
        if rc != 0 {
            return Err(last("sched_getaffinity"));
        }
        let mut cpus = Vec::new();
        for cpu in 0..SET_BITS {
            // SAFETY: cpu < SET_BITS, so CPU_ISSET reads a word inside `set`.
            if unsafe { libc::CPU_ISSET(cpu, &set) } {
                cpus.extend(u32::try_from(cpu).ok());
            }
        }
        Ok(cpus)
    }

    pub fn set(tid: i32, cpus: &[u32]) -> Result<(), OsError> {
        let mut set = empty();
        for &cpu in cpus {
            let Some(cpu) = usize::try_from(cpu).ok().filter(|&c| c < SET_BITS) else {
                return Err(OsError {
                    errno: None,
                    message: format!("cpu{cpu} does not fit a cpu_set_t of {SET_BITS} cores"),
                });
            };
            // SAFETY: cpu < SET_BITS, so CPU_SET writes a word inside `set`.
            unsafe { libc::CPU_SET(cpu, &mut set) };
        }
        // SAFETY: `set` is a live cpu_set_t of SET_BYTES bytes that the kernel only reads.
        let rc = unsafe { libc::sched_setaffinity(tid, SET_BYTES, &set) };
        if rc != 0 {
            return Err(last("sched_setaffinity"));
        }
        Ok(())
    }
}

#[cfg(not(all(
    feature = "tract-threads",
    any(target_os = "android", target_os = "linux")
)))]
mod imp {
    use super::OsError;

    fn unsupported(call: &str) -> OsError {
        OsError {
            errno: None,
            message: format!(
                "{call} is not available in this build on {}",
                std::env::consts::OS
            ),
        }
    }

    pub fn current_tid() -> i32 {
        0
    }

    pub fn get(_tid: i32) -> Result<Vec<u32>, OsError> {
        Err(unsupported("sched_getaffinity"))
    }

    pub fn set(_tid: i32, _cpus: &[u32]) -> Result<(), OsError> {
        Err(unsupported("sched_setaffinity"))
    }
}

pub use imp::current_tid;

pub trait MaskOps: Sync {
    fn get(&self, tid: i32) -> Result<Vec<u32>, OsError>;
    fn set(&self, tid: i32, cpus: &[u32]) -> Result<(), OsError>;
}

pub struct Os;

impl MaskOps for Os {
    fn get(&self, tid: i32) -> Result<Vec<u32>, OsError> {
        imp::get(tid)
    }

    fn set(&self, tid: i32, cpus: &[u32]) -> Result<(), OsError> {
        imp::set(tid, cpus)
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PinRecord {
    pub thread: String,
    pub tid: i32,
    pub requested: Vec<u32>,
    pub original: Result<Vec<u32>, OsError>,
    pub set: Result<(), OsError>,
    pub read_back: Result<Vec<u32>, OsError>,
    pub restored: Option<Result<(), OsError>>,
    pub after_restore: Option<Result<Vec<u32>, OsError>>,
}

impl PinRecord {
    pub fn held(&self) -> bool {
        self.set.is_ok() && self.read_back.as_ref() == Ok(&self.requested)
    }

    pub fn restore_verified(&self) -> bool {
        let Ok(original) = &self.original else {
            return false;
        };
        matches!(self.restored, Some(Ok(())))
            && matches!(&self.after_restore, Some(Ok(mask)) if mask == original)
    }

    pub fn pin_problem(&self) -> Option<String> {
        if self.held() {
            return None;
        }
        let what = match (&self.original, &self.set, &self.read_back) {
            (Err(e), _, _) => format!(
                "was not pinned: the original mask could not be read: {}",
                e.message
            ),
            (_, Err(e), _) => format!("was refused: {}", e.message),
            (_, _, Err(e)) => format!("was not read back: {}", e.message),
            (_, _, Ok(mask)) => {
                format!("read back {mask:?}, not the requested {:?}", self.requested)
            }
        };
        Some(format!("pin of {} (tid {}) {what}", self.thread, self.tid))
    }

    pub fn restore_problem(&self) -> Option<String> {
        if self.set.is_err() || self.restore_verified() {
            return None;
        }
        let what = match (&self.restored, &self.after_restore) {
            (None, _) => "was not restored".to_owned(),
            (Some(Err(e)), _) => format!("restore failed: {}", e.message),
            (Some(Ok(())), Some(Err(e))) => format!("restore not read back: {}", e.message),
            (Some(Ok(())), Some(Ok(mask))) => match &self.original {
                Ok(original) => format!("restored to {mask:?}, not to {original:?}"),
                Err(e) => format!("restored to {mask:?}, original unknown: {}", e.message),
            },
            (Some(Ok(())), None) => "restore not read back".to_owned(),
        };
        Some(format!("pin of {} (tid {}) {what}", self.thread, self.tid))
    }
}

fn not_read_back() -> OsError {
    OsError {
        errno: None,
        message: "the mask was not read back".to_owned(),
    }
}

fn start_pin<O: MaskOps + ?Sized>(ops: &O, thread: String, tid: i32, cpus: &[u32]) -> PinRecord {
    let original = ops.get(tid);
    let set = match &original {
        Ok(_) => ops.set(tid, cpus),
        Err(e) => Err(OsError {
            errno: e.errno,
            message: format!(
                "not pinned: the original mask could not be read: {}",
                e.message
            ),
        }),
    };
    PinRecord {
        thread,
        tid,
        requested: cpus.to_vec(),
        original,
        set,
        read_back: Err(not_read_back()),
        restored: None,
        after_restore: None,
    }
}

pub fn restore_with<O: MaskOps + ?Sized>(ops: &O, record: &mut PinRecord) {
    if record.set.is_err() || record.restored.is_some() {
        return;
    }
    let Ok(original) = &record.original else {
        return;
    };
    record.restored = Some(ops.set(record.tid, original));
    record.after_restore = Some(ops.get(record.tid));
}

pub struct PinSet<'a, O: MaskOps + ?Sized> {
    ops: &'a O,
    records: Vec<PinRecord>,
}

impl<'a, O: MaskOps + ?Sized> PinSet<'a, O> {
    pub fn new(ops: &'a O) -> Self {
        PinSet {
            ops,
            records: Vec::new(),
        }
    }

    pub fn pin(&mut self, thread: String, tid: i32, cpus: &[u32]) {
        self.records.push(start_pin(self.ops, thread, tid, cpus));
        if let Some(record) = self.records.last_mut() {
            record.read_back = self.ops.get(record.tid);
        }
    }

    pub fn finish(mut self) -> Vec<PinRecord> {
        self.restore_all();
        std::mem::take(&mut self.records)
    }

    fn restore_all(&mut self) {
        for record in self.records.iter_mut().rev() {
            restore_with(self.ops, record);
        }
    }
}

impl<O: MaskOps + ?Sized> Drop for PinSet<'_, O> {
    fn drop(&mut self) {
        self.restore_all();
    }
}

#[cfg(test)]
pub mod fake {
    use std::collections::HashMap;
    use std::sync::Mutex;

    use super::{MaskOps, OsError};

    pub struct FakeMasks {
        pub masks: Mutex<HashMap<i32, Vec<u32>>>,
        pub unreadable: Vec<i32>,
        pub refuse_restore: bool,
        pub panic_on_set_of: Option<i32>,
        pub panic_on_cpus: Option<Vec<u32>>,
        pub panic_on_read_of: Option<Vec<u32>>,
        pub refuse_sets: bool,
        pub default: Option<Vec<u32>>,
    }

    impl FakeMasks {
        pub fn new(threads: &[(i32, Vec<u32>)]) -> Self {
            FakeMasks {
                masks: Mutex::new(threads.iter().cloned().collect()),
                unreadable: Vec::new(),
                refuse_restore: false,
                panic_on_set_of: None,
                panic_on_cpus: None,
                panic_on_read_of: None,
                refuse_sets: false,
                default: None,
            }
        }

        pub fn mask(&self, tid: i32) -> Option<Vec<u32>> {
            let masks = self.masks.lock().unwrap();
            masks.get(&tid).cloned().or_else(|| self.default.clone())
        }
    }

    fn refused(call: &str) -> OsError {
        OsError {
            errno: Some(1),
            message: format!("{call}: Operation not permitted (os error 1)"),
        }
    }

    impl MaskOps for FakeMasks {
        fn get(&self, tid: i32) -> Result<Vec<u32>, OsError> {
            if self.unreadable.contains(&tid) {
                return Err(refused("sched_getaffinity"));
            }
            let mask = self.mask(tid).ok_or_else(|| OsError {
                errno: Some(3),
                message: "sched_getaffinity: No such process (os error 3)".to_owned(),
            })?;
            assert_ne!(
                self.panic_on_read_of.as_ref(),
                Some(&mask),
                "read of {mask:?}"
            );
            Ok(mask)
        }

        fn set(&self, tid: i32, cpus: &[u32]) -> Result<(), OsError> {
            assert_ne!(self.panic_on_set_of, Some(tid), "set of {tid}");
            assert_ne!(self.panic_on_cpus.as_deref(), Some(cpus), "set to {cpus:?}");
            if self.refuse_sets {
                return Err(refused("sched_setaffinity"));
            }
            let mut masks = self.masks.lock().unwrap();
            if let Some(default) = &self.default {
                masks.entry(tid).or_insert_with(|| default.clone());
            }
            let Some(mask) = masks.get_mut(&tid) else {
                return Err(refused("sched_setaffinity"));
            };
            if self.refuse_restore && cpus.len() > 2 {
                return Err(refused("sched_setaffinity"));
            }
            *mask = cpus.to_vec();
            Ok(())
        }
    }
}

#[cfg(test)]
mod tests {
    use std::panic::{AssertUnwindSafe, catch_unwind};

    use super::fake::FakeMasks;
    use super::*;

    fn all() -> Vec<u32> {
        (0..8).collect()
    }

    #[test]
    fn a_finished_pin_set_restores_and_verifies_every_thread() {
        let ops = FakeMasks::new(&[(1, all()), (2, all())]);
        let mut pins = PinSet::new(&ops);
        pins.pin("caller".to_owned(), 1, &[6, 7]);
        pins.pin("pool".to_owned(), 2, &[6, 7]);
        assert_eq!(ops.mask(1), Some(vec![6, 7]));
        let records = pins.finish();
        assert!(records.iter().all(PinRecord::held));
        assert!(records.iter().all(PinRecord::restore_verified));
        assert!(records.iter().all(|r| r.restore_problem().is_none()));
        assert_eq!(ops.mask(1), Some(all()));
        assert_eq!(ops.mask(2), Some(all()));
    }

    #[test]
    fn a_panic_after_the_pin_still_restores_the_original_mask() {
        let ops = FakeMasks::new(&[(1, all()), (2, all())]);
        let unwound = catch_unwind(AssertUnwindSafe(|| {
            let mut pins = PinSet::new(&ops);
            pins.pin("caller".to_owned(), 1, &[6, 7]);
            assert_eq!(ops.mask(1), Some(vec![6, 7]));
            std::panic::panic_any("a read panicked");
        }));
        assert!(unwound.is_err());
        assert_eq!(ops.mask(1), Some(all()));
    }

    #[test]
    fn a_panic_while_pinning_the_pool_restores_the_caller() {
        let mut ops = FakeMasks::new(&[(1, all()), (2, all())]);
        ops.panic_on_set_of = Some(2);
        let unwound = catch_unwind(AssertUnwindSafe(|| {
            let mut pins = PinSet::new(&ops);
            pins.pin("caller".to_owned(), 1, &[6, 7]);
            pins.pin("pool".to_owned(), 2, &[6, 7]);
        }));
        assert!(unwound.is_err());
        assert_eq!(ops.mask(1), Some(all()));
    }

    #[test]
    fn a_thread_whose_mask_cannot_be_read_is_not_pinned() {
        let mut ops = FakeMasks::new(&[(1, all())]);
        ops.unreadable = vec![1];
        let mut pins = PinSet::new(&ops);
        pins.pin("caller".to_owned(), 1, &[6]);
        let records = pins.finish();
        assert_eq!(ops.mask(1), Some(all()));
        let record = &records[0];
        assert!(
            record
                .set
                .as_ref()
                .unwrap_err()
                .message
                .starts_with("not pinned: ")
        );
        assert!(!record.held());
        assert_eq!(record.restored, None);
        assert_eq!(record.restore_problem(), None);
    }

    #[test]
    fn a_panic_while_reading_back_restores_the_thread_just_pinned() {
        let mut ops = FakeMasks::new(&[(1, all())]);
        ops.panic_on_read_of = Some(vec![6, 7]);
        let unwound = catch_unwind(AssertUnwindSafe(|| {
            let mut pins = PinSet::new(&ops);
            pins.pin("caller".to_owned(), 1, &[6, 7]);
        }));
        assert!(unwound.is_err());
        assert_eq!(ops.mask(1), Some(all()));
    }

    #[test]
    fn every_pin_that_did_not_hold_names_its_reason() {
        let mut unreadable = FakeMasks::new(&[(1, all())]);
        unreadable.unreadable = vec![1];
        let record = PinSet::new(&unreadable).pin_one(1, &[6]);
        let problem = record.pin_problem().unwrap();
        assert!(
            problem.contains("original mask could not be read"),
            "{problem}"
        );
        assert_eq!(record.restore_problem(), None);

        let mut refusing = FakeMasks::new(&[(1, all())]);
        refusing.refuse_sets = true;
        let record = PinSet::new(&refusing).pin_one(1, &[6]);
        assert!(record.pin_problem().unwrap().contains("was refused"));
        assert_eq!(record.restore_problem(), None);

        let held = PinSet::new(&FakeMasks::new(&[(1, all())])).pin_one(1, &[6]);
        assert_eq!(held.pin_problem(), None);
        let mut moved = held.clone();
        moved.read_back = Ok(vec![0, 6]);
        assert_eq!(
            moved.pin_problem().unwrap(),
            "pin of caller (tid 1) read back [0, 6], not the requested [6]"
        );
    }

    impl<O: MaskOps> PinSet<'_, O> {
        fn pin_one(mut self, tid: i32, cpus: &[u32]) -> PinRecord {
            self.pin("caller".to_owned(), tid, cpus);
            self.finish().remove(0)
        }
    }

    #[test]
    fn a_failed_or_wrong_restore_is_a_problem() {
        let mut ops = FakeMasks::new(&[(1, all())]);
        ops.refuse_restore = true;
        let mut pins = PinSet::new(&ops);
        pins.pin("caller".to_owned(), 1, &[6]);
        let records = pins.finish();
        assert!(!records[0].restore_verified());
        let problem = records[0].restore_problem().unwrap();
        assert!(problem.contains("restore failed"), "{problem}");

        let mut record = records[0].clone();
        record.restored = Some(Ok(()));
        record.after_restore = Some(Ok(vec![6]));
        assert!(
            record
                .restore_problem()
                .unwrap()
                .contains("restored to [6], not to [0, 1, 2, 3, 4, 5, 6, 7]")
        );
        record.after_restore = Some(Ok(all()));
        assert!(record.restore_verified());
    }

    #[cfg(all(
        feature = "tract-threads",
        any(target_os = "android", target_os = "linux")
    ))]
    #[test]
    fn the_calling_thread_is_pinned_and_restored_after_a_panic() {
        let tid = current_tid();
        let original = Os.get(tid).unwrap();
        let first = original[0];
        let unwound = catch_unwind(|| {
            let mut pins = PinSet::new(&Os);
            pins.pin("test".to_owned(), tid, &[first]);
            assert_eq!(Os.get(tid).unwrap(), vec![first]);
            std::panic::panic_any("after the pin");
        });
        assert!(unwound.is_err());
        assert_eq!(Os.get(tid).unwrap(), original);
        let record = PinSet::new(&Os).pin_one(tid, &[u32::MAX]);
        assert_eq!(record.set.as_ref().unwrap_err().errno, None);
        assert!(!record.held());
    }

    #[cfg(not(all(
        feature = "tract-threads",
        any(target_os = "android", target_os = "linux")
    )))]
    #[test]
    fn pinning_is_reported_unavailable_in_this_build() {
        let mut pins = PinSet::new(&Os);
        pins.pin("test".to_owned(), current_tid(), &[0]);
        let records = pins.finish();
        assert!(records[0].set.is_err());
        assert!(!records[0].held());
        assert_eq!(records[0].restored, None);
    }
}
