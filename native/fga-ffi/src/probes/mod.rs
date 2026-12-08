// docs/agents/rust-native.md

#[cfg(any(test, feature = "tract-threads"))]
mod affinity;
mod compare;
#[cfg(any(test, feature = "tract-threads"))]
mod core_run;
#[cfg(any(test, feature = "tract-threads"))]
pub mod cores;
mod cpu;
#[cfg(feature = "crypto-probes")]
mod crypto;
#[cfg(feature = "crypto-probes")]
mod hex;
mod inference;
mod ocr;
#[cfg(feature = "ort-probe")]
mod ocr_ort;
pub mod stages;
mod support_score;
#[cfg(feature = "crypto-probes")]
mod tls;

#[cfg(feature = "tract-threads")]
pub use core_run::{ocr_core_run, ocr_core_survey};
pub use cpu::cpu_probe;
#[cfg(feature = "test-hooks")]
pub use ocr::poison_lock_for_tests;
pub use ocr::{
    NOT_LOADED, THREADS_NOT_BUILT, TRACT_THREADS_BUILT, memory_status, ocr_load, ocr_load_tract,
    ocr_read, ocr_tract_features, ocr_unload, tract_settings,
};
#[cfg(all(feature = "ort-probe", feature = "test-hooks"))]
pub use ocr_ort::poison_ort_lock_for_tests;
#[cfg(feature = "ort-probe")]
pub use ocr_ort::{ORT_NOT_LOADED, ocr_load_ort, ocr_read_ort, ocr_unload_ort};
pub use stages::{
    STAGE_NOT_LOADED, check_pixel_length, check_read_arguments, ocr_stage_load,
    ocr_stage_load_korean, ocr_stage_read, ocr_stage_unload,
};
pub use support_score::support_score_read;

pub fn ping() -> Result<String, String> {
    Ok(format!(
        "fga-ffi {} on {}",
        env!("CARGO_PKG_VERSION"),
        std::env::consts::ARCH
    ))
}

#[expect(clippy::panic, reason = "this probe exists to panic")]
pub fn panic_probe() -> Result<String, String> {
    panic!("deliberate panic from panicProbe")
}

#[cfg(feature = "crypto-probes")]
pub fn ring_probe() -> Result<String, String> {
    crypto::ring_checks()
}

#[cfg(feature = "crypto-probes")]
pub fn rustls_probe() -> Result<String, String> {
    tls::handshake_in_memory()
}

pub fn tract_probe() -> Result<String, String> {
    inference::tiny_model()
}

#[cfg(any(test, feature = "tract-threads"))]
pub mod memory;
#[cfg(feature = "tract-threads")]
mod shared_run;
#[cfg(feature = "tract-threads")]
pub use shared_run::{ocr_shared_korean_load, ocr_shared_run};

#[cfg(test)]
mod tests {
    use super::*;
    use crate::run_guarded;

    #[test]
    fn ping_names_version_and_arch() {
        let text = run_guarded(ping);
        assert!(text.starts_with("OK: fga-ffi 0.1.0 on "), "{text}");
        assert!(text.ends_with(std::env::consts::ARCH), "{text}");
    }

    #[test]
    fn panic_probe_comes_back_as_error() {
        assert_eq!(
            run_guarded(panic_probe),
            "ERR: panic: deliberate panic from panicProbe"
        );
    }

    #[cfg(feature = "crypto-probes")]
    #[test]
    fn ring_probe_passes() {
        let text = run_guarded(ring_probe);
        assert!(text.starts_with("OK: "), "{text}");
    }

    #[cfg(feature = "crypto-probes")]
    #[test]
    fn rustls_probe_passes() {
        let text = run_guarded(rustls_probe);
        assert!(text.starts_with("OK: "), "{text}");
    }

    #[test]
    fn tract_probe_passes() {
        let text = run_guarded(tract_probe);
        assert!(text.starts_with("OK: "), "{text}");
    }

    #[test]
    fn cpu_probe_reports_arch() {
        let text = run_guarded(cpu_probe);
        assert!(text.starts_with("OK: arch="), "{text}");
    }
}
