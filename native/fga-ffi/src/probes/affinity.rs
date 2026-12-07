// #924, docs/agents/rust-native.md

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OsError {
    pub errno: Option<i32>,
    pub message: String,
}

impl OsError {
    #[cfg(any(target_os = "android", target_os = "linux"))]
    fn last(call: &str) -> OsError {
        let error = std::io::Error::last_os_error();
        OsError {
            errno: error.raw_os_error(),
            message: format!("{call}: {error}"),
        }
    }
}

#[cfg(any(target_os = "android", target_os = "linux"))]
mod imp {
    use super::OsError;

    const SET_BYTES: usize = std::mem::size_of::<libc::cpu_set_t>();
    pub const SET_BITS: usize = 8 * SET_BYTES;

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
            return Err(OsError::last("sched_getaffinity"));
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
            return Err(OsError::last("sched_setaffinity"));
        }
        Ok(())
    }
}

#[cfg(not(any(target_os = "android", target_os = "linux")))]
mod imp {
    use super::OsError;

    fn unsupported(call: &str) -> OsError {
        OsError {
            errno: None,
            message: format!("{call} is not available on {}", std::env::consts::OS),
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

pub use imp::{current_tid, get, set};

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
}

pub fn pin(thread: String, tid: i32, cpus: &[u32]) -> PinRecord {
    let original = get(tid);
    let set = set(tid, cpus);
    PinRecord {
        thread,
        tid,
        requested: cpus.to_vec(),
        original,
        set,
        read_back: get(tid),
        restored: None,
        after_restore: None,
    }
}

pub fn restore(record: &mut PinRecord) {
    let Ok(original) = &record.original else {
        return;
    };
    if record.set.is_err() {
        return;
    }
    record.restored = Some(set(record.tid, original));
    record.after_restore = Some(get(record.tid));
}

#[cfg(all(test, any(target_os = "android", target_os = "linux")))]
mod tests {
    use super::*;

    #[test]
    fn the_calling_thread_can_be_pinned_and_restored() {
        let tid = current_tid();
        let original = get(tid).unwrap();
        let first = original[0];
        let mut record = pin("test".to_owned(), tid, &[first]);
        assert!(record.held(), "{record:?}");
        restore(&mut record);
        assert_eq!(record.after_restore, Some(Ok(original)));
    }

    #[test]
    fn a_core_beyond_the_set_is_refused_without_a_call() {
        let tid = current_tid();
        let record = pin("test".to_owned(), tid, &[u32::MAX]);
        assert_eq!(record.set.as_ref().unwrap_err().errno, None);
        assert!(!record.held());
    }
}

#[cfg(all(test, not(any(target_os = "android", target_os = "linux"))))]
mod tests {
    use super::*;

    #[test]
    fn pinning_is_reported_unavailable_off_linux() {
        let record = pin("test".to_owned(), current_tid(), &[0]);
        assert!(record.set.is_err());
        assert!(!record.held());
        let mut record = record;
        restore(&mut record);
        assert_eq!(record.restored, None);
    }
}
