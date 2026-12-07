// #568, #795, docs/agents/rust-native.md

pub mod bond_wire;
pub mod gift_wire;
pub mod np_wire;
pub mod skill_wire;
pub mod turns_wire;
pub mod weekly_wire;
pub mod wire;

use std::path::Path;
use std::sync::{Mutex, MutexGuard, TryLockError};
use std::time::Instant;

use fga_sensing::Recognizer;
use fga_sensing::backend::{Backend, TractBackend, TractSettings};
use fga_sensing::image::GrayImage;
use fga_sensing::readers::bond::{self, BondConfig, BondRead};
use fga_sensing::readers::gift_count::{self, GiftCount, GiftCountConfig};
use fga_sensing::readers::np_level::{self, CROP_BOUNDS, NpLevel, NpLevelConfig};
use fga_sensing::readers::np_turns::{self, NpTurns, NpTurnsConfig};
use fga_sensing::readers::skill_level::{self, Crop, SkillLevel, SkillLevelConfig};
use fga_sensing::readers::support_score::{
    EXPECTED_CROP_SIZE, Reason, ScoreConfig, SupportScore, read_with,
};
use fga_sensing::readers::weekly::{self, WeeklyConfig, WeeklyRead};

use crate::guard::{catch_panic, lock_slot, recover_slot, run_guarded};

pub trait ScoreModel: Send {
    fn read(&mut self, crop: &GrayImage) -> Result<SupportScore, String>;
    fn read_np_level(&mut self, crop: &GrayImage) -> Result<NpLevel, String>;
    fn read_skill_level(&mut self, crop: &GrayImage, kind: Crop) -> Result<SkillLevel, String>;
    fn read_np_turns(&mut self, crop: &GrayImage) -> Result<NpTurns, String>;
    fn read_bond(&mut self, crop: &GrayImage, kind: bond::Crop) -> Result<BondRead, String>;
    fn read_weekly(&mut self, crop: &GrayImage, kind: weekly::Crop) -> Result<WeeklyRead, String>;
    fn read_gift_count(&mut self, crop: &GrayImage) -> Result<GiftCount, String>;

    fn load_korean(&mut self, _path: &Path) -> Result<(), String> {
        Err(NO_KOREAN.to_owned())
    }

    fn unload_korean(&mut self) -> bool {
        false
    }
}

pub struct Engine<B> {
    main: Recognizer<B>,
    korean: Option<Recognizer<B>>,
    korean_loader: fn(&Path) -> Result<Recognizer<B>, String>,
}

impl<B: Backend> Engine<B> {
    pub fn new(
        main: Recognizer<B>,
        korean_loader: fn(&Path) -> Result<Recognizer<B>, String>,
    ) -> Self {
        Self {
            main,
            korean: None,
            korean_loader,
        }
    }

    pub fn has_korean(&self) -> bool {
        self.korean.is_some()
    }

    // #924
    pub fn recognizer(&self, korean: bool) -> Option<&Recognizer<B>> {
        if korean {
            self.korean.as_ref()
        } else {
            Some(&self.main)
        }
    }

    pub fn recognizer_mut(&mut self, korean: bool) -> Option<&mut Recognizer<B>> {
        if korean {
            self.korean.as_mut()
        } else {
            Some(&mut self.main)
        }
    }
}

fn tract_recognizer(path: &Path) -> Result<Recognizer<TractBackend>, String> {
    let backend = TractBackend::load_file_with(path, settings()).map_err(|e| e.to_string())?;
    Recognizer::new(backend).map_err(|e| e.to_string())
}

impl<B: Backend + Send> ScoreModel for Engine<B> {
    fn read(&mut self, crop: &GrayImage) -> Result<SupportScore, String> {
        read_with(&mut self.main, &ScoreConfig::default(), crop).map_err(|e| e.to_string())
    }

    fn read_np_level(&mut self, crop: &GrayImage) -> Result<NpLevel, String> {
        np_level::read_with(&mut self.main, &NpLevelConfig::default(), crop)
            .map_err(|e| e.to_string())
    }

    fn read_skill_level(&mut self, crop: &GrayImage, kind: Crop) -> Result<SkillLevel, String> {
        skill_level::read_with(&mut self.main, kind, &SkillLevelConfig::default(), crop)
            .map_err(|e| e.to_string())
    }

    fn read_np_turns(&mut self, crop: &GrayImage) -> Result<NpTurns, String> {
        np_turns::read_with(&mut self.main, &NpTurnsConfig::default(), crop)
            .map_err(|e| e.to_string())
    }

    fn read_bond(&mut self, crop: &GrayImage, kind: bond::Crop) -> Result<BondRead, String> {
        bond::read_with(&mut self.main, kind, &BondConfig::default(), crop)
            .map_err(|e| e.to_string())
    }

    fn read_weekly(&mut self, crop: &GrayImage, kind: weekly::Crop) -> Result<WeeklyRead, String> {
        let recognizer = if kind.is_korean() {
            self.korean.as_mut().ok_or(KOREAN_NOT_LOADED)?
        } else {
            &mut self.main
        };
        weekly::read_with(recognizer, kind, &WeeklyConfig::default(), crop)
            .map_err(|e| e.to_string())
    }

    fn load_korean(&mut self, path: &Path) -> Result<(), String> {
        if self.korean.is_some() {
            return Err(KOREAN_ALREADY_LOADED.to_owned());
        }
        self.korean = Some((self.korean_loader)(path)?);
        Ok(())
    }

    fn unload_korean(&mut self) -> bool {
        self.korean.take().is_some()
    }

    fn read_gift_count(&mut self, crop: &GrayImage) -> Result<GiftCount, String> {
        gift_count::read_with(&mut self.main, &GiftCountConfig::default(), crop)
            .map_err(|e| e.to_string())
    }
}

type Slot = Option<Box<dyn ScoreModel>>;

static ENGINE: Mutex<Slot> = Mutex::new(None);

pub const NOT_LOADED: &str = "the support-score engine is not loaded";
pub const ALREADY_LOADED: &str =
    "the support-score engine is already loaded; unload it before loading again";
pub const KOREAN_NOT_LOADED: &str = "the Korean recogniser is not loaded";
pub const KOREAN_ALREADY_LOADED: &str =
    "the Korean recogniser is already loaded; unload it before loading again";
pub const NO_KOREAN: &str = "this engine has no Korean recogniser";

pub const CODE_NO: i32 = 0;
pub const CODE_YES: i32 = 1;
pub const CODE_BUSY: i32 = 2;
pub const CODE_ERROR: i32 = -1;
pub const CODE_PENDING_EXCEPTION: i32 = -2;

fn engine() -> MutexGuard<'static, Slot> {
    lock_slot(&ENGINE)
}

#[cfg(feature = "test-hooks")]
#[doc(hidden)]
#[expect(
    clippy::panic,
    reason = "a panic while holding the lock is what poisons it"
)]
pub fn poison_engine_lock_for_tests() -> Result<String, String> {
    let _held = ENGINE.lock();
    panic!("poisoning the support-score engine lock")
}

#[cfg(feature = "test-hooks")]
#[doc(hidden)]
pub fn with_engine_locked_for_tests<R>(body: impl FnOnce() -> R) -> Result<R, String> {
    let _held = engine();
    Ok(body())
}

#[cfg(feature = "test-hooks")]
#[doc(hidden)]
pub fn install_for_tests(model: Box<dyn ScoreModel>) -> Result<String, String> {
    let mut slot = engine();
    if slot.is_some() {
        return Err(ALREADY_LOADED.to_owned());
    }
    *slot = Some(model);
    Ok("0".to_owned())
}

// docs/qa/0025-stage-0-baseline.md
pub fn settings() -> TractSettings {
    TractSettings::default()
}

pub fn load(model_path: &str) -> Result<String, String> {
    let mut slot = engine();
    if slot.is_some() {
        return Err(ALREADY_LOADED.to_owned());
    }
    let started = Instant::now();
    let main = tract_recognizer(Path::new(model_path))?;
    *slot = Some(Box::new(Engine::new(main, tract_recognizer)));
    Ok(started.elapsed().as_millis().to_string())
}

pub fn unload() -> Result<bool, String> {
    Ok(engine().take().is_some())
}

// #795
pub fn load_korean(model_path: &str) -> Result<String, String> {
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    loaded.load_korean(Path::new(model_path))?;
    Ok(started.elapsed().as_millis().to_string())
}

pub fn unload_korean() -> Result<bool, String> {
    Ok(engine()
        .as_mut()
        .is_some_and(|loaded| loaded.unload_korean()))
}

pub fn is_loaded() -> Result<Option<bool>, String> {
    match ENGINE.try_lock() {
        Ok(slot) => Ok(Some(slot.is_some())),
        Err(TryLockError::WouldBlock) => Ok(None),
        Err(TryLockError::Poisoned(poisoned)) => {
            Ok(Some(recover_slot(&ENGINE, poisoned).is_some()))
        }
    }
}

pub fn read<F>(fetch: F, width: i32, height: i32) -> Result<Vec<i32>, String>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    let (expected_width, expected_height) = EXPECTED_CROP_SIZE;
    if usize::try_from(width).ok() != Some(expected_width)
        || usize::try_from(height).ok() != Some(expected_height)
    {
        return Ok(wire::encode_unknown(Reason::CropSize));
    }
    let length = expected_width * expected_height;
    let pixels = fetch(length)?;
    let crop =
        GrayImage::new(expected_width, expected_height, pixels).map_err(|e| e.to_string())?;
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    let score = loaded.read(&crop)?;
    Ok(wire::encode_score(&score, started.elapsed().as_micros()))
}

pub fn read_np_level<F>(fetch: F, width: i32, height: i32) -> Result<Vec<i32>, String>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    let size = match (usize::try_from(width), usize::try_from(height)) {
        (Ok(w), Ok(h)) if CROP_BOUNDS.contains((w, h)) => (w, h),
        _ => return Ok(np_wire::encode_unknown(np_level::Reason::CropSize)),
    };
    let pixels = fetch(size.0 * size.1)?;
    let crop = GrayImage::new(size.0, size.1, pixels).map_err(|e| e.to_string())?;
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    let level = loaded.read_np_level(&crop)?;
    Ok(np_wire::encode_level(&level, started.elapsed().as_micros()))
}

pub fn read_skill_level<F>(fetch: F, crop: i32, width: i32, height: i32) -> Result<Vec<i32>, String>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    let kind =
        skill_wire::crop_of(crop).ok_or_else(|| format!("unknown skill level crop {crop}"))?;
    let config = SkillLevelConfig::default();
    let size = match (usize::try_from(width), usize::try_from(height)) {
        (Ok(w), Ok(h)) if config.fits(kind, (w, h)) => (w, h),
        _ => {
            return Ok(skill_wire::encode_unknown(skill_level::Reason::CropSize));
        }
    };
    let pixels = fetch(size.0 * size.1)?;
    let image = GrayImage::new(size.0, size.1, pixels).map_err(|e| e.to_string())?;
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    let level = loaded.read_skill_level(&image, kind)?;
    Ok(skill_wire::encode_level(
        &level,
        started.elapsed().as_micros(),
    ))
}

pub fn read_np_turns<F>(fetch: F, width: i32, height: i32) -> Result<Vec<i32>, String>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    let config = NpTurnsConfig::default();
    let size = match (usize::try_from(width), usize::try_from(height)) {
        (Ok(w), Ok(h)) if config.fits((w, h)) => (w, h),
        _ => return Ok(turns_wire::encode_unknown(np_turns::Reason::CropSize)),
    };
    let pixels = fetch(size.0 * size.1)?;
    let image = GrayImage::new(size.0, size.1, pixels).map_err(|e| e.to_string())?;
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    let turns = loaded.read_np_turns(&image)?;
    Ok(turns_wire::encode_turns(
        &turns,
        started.elapsed().as_micros(),
    ))
}

pub fn read_bond<F>(fetch: F, crop: i32, width: i32, height: i32) -> Result<Vec<i32>, String>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    let kind = bond_wire::crop_of(crop).ok_or_else(|| format!("unknown bond crop {crop}"))?;
    let config = BondConfig::default();
    let size = match (usize::try_from(width), usize::try_from(height)) {
        (Ok(w), Ok(h)) if config.fits(kind, (w, h)) => (w, h),
        _ => return Ok(bond_wire::encode_unknown(bond::Reason::CropSize)),
    };
    let pixels = fetch(size.0 * size.1)?;
    let image = GrayImage::new(size.0, size.1, pixels).map_err(|e| e.to_string())?;
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    let read = loaded.read_bond(&image, kind)?;
    Ok(bond_wire::encode_read(&read, started.elapsed().as_micros()))
}

pub fn read_weekly<F>(fetch: F, crop: i32, width: i32, height: i32) -> Result<Vec<i32>, String>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    let kind = weekly_wire::crop_of(crop).ok_or_else(|| format!("unknown weekly crop {crop}"))?;
    let config = WeeklyConfig::default();
    let size = match (usize::try_from(width), usize::try_from(height)) {
        (Ok(w), Ok(h)) if config.fits(kind, (w, h)) => (w, h),
        _ => return Ok(weekly_wire::encode_unknown(weekly::Reason::CropSize)),
    };
    let pixels = fetch(size.0 * size.1)?;
    let image = GrayImage::new(size.0, size.1, pixels).map_err(|e| e.to_string())?;
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    let read = loaded.read_weekly(&image, kind)?;
    Ok(weekly_wire::encode_read(
        &read,
        started.elapsed().as_micros(),
    ))
}

pub fn read_gift_count<F>(fetch: F, width: i32, height: i32) -> Result<Vec<i32>, String>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    let config = GiftCountConfig::default();
    let size = match (usize::try_from(width), usize::try_from(height)) {
        (Ok(w), Ok(h)) if config.fits((w, h)) => (w, h),
        _ => return Ok(gift_wire::encode_unknown(gift_count::Reason::CropSize)),
    };
    let pixels = fetch(size.0 * size.1)?;
    let image = GrayImage::new(size.0, size.1, pixels).map_err(|e| e.to_string())?;
    let mut slot = engine();
    let loaded = slot.as_mut().ok_or(NOT_LOADED)?;
    let started = Instant::now();
    let count = loaded.read_gift_count(&image)?;
    Ok(gift_wire::encode_count(
        &count,
        started.elapsed().as_micros(),
    ))
}

pub fn load_entry<F>(fetch_path: F) -> String
where
    F: FnOnce() -> Result<String, String>,
{
    run_guarded(|| load(&fetch_path()?))
}

pub fn read_entry<F>(fetch: F, width: i32, height: i32) -> Vec<i32>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    catch_panic(|| read(fetch, width, height)).unwrap_or_else(|e| wire::encode_error(&e))
}

fn code(result: Result<bool, String>) -> i32 {
    match result {
        Ok(true) => CODE_YES,
        Ok(false) => CODE_NO,
        Err(_) => CODE_ERROR,
    }
}

pub fn read_np_level_entry<F>(fetch: F, width: i32, height: i32) -> Vec<i32>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    catch_panic(|| read_np_level(fetch, width, height))
        .unwrap_or_else(|e| np_wire::encode_error(&e))
}

pub fn read_skill_level_entry<F>(fetch: F, crop: i32, width: i32, height: i32) -> Vec<i32>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    catch_panic(|| read_skill_level(fetch, crop, width, height))
        .unwrap_or_else(|e| skill_wire::encode_error(&e))
}

pub fn read_np_turns_entry<F>(fetch: F, width: i32, height: i32) -> Vec<i32>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    catch_panic(|| read_np_turns(fetch, width, height))
        .unwrap_or_else(|e| turns_wire::encode_error(&e))
}

pub fn read_bond_entry<F>(fetch: F, crop: i32, width: i32, height: i32) -> Vec<i32>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    catch_panic(|| read_bond(fetch, crop, width, height))
        .unwrap_or_else(|e| bond_wire::encode_error(&e))
}

pub fn read_weekly_entry<F>(fetch: F, crop: i32, width: i32, height: i32) -> Vec<i32>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    catch_panic(|| read_weekly(fetch, crop, width, height))
        .unwrap_or_else(|e| weekly_wire::encode_error(&e))
}

pub fn read_gift_count_entry<F>(fetch: F, width: i32, height: i32) -> Vec<i32>
where
    F: FnOnce(usize) -> Result<Vec<u8>, String>,
{
    catch_panic(|| read_gift_count(fetch, width, height))
        .unwrap_or_else(|e| gift_wire::encode_error(&e))
}

pub fn unload_entry() -> i32 {
    code(catch_panic(unload))
}

pub fn load_korean_entry<F>(fetch_path: F) -> String
where
    F: FnOnce() -> Result<String, String>,
{
    run_guarded(|| load_korean(&fetch_path()?))
}

pub fn unload_korean_entry() -> i32 {
    code(catch_panic(unload_korean))
}

pub fn is_loaded_entry() -> i32 {
    match catch_panic(is_loaded) {
        Ok(Some(filled)) => code(Ok(filled)),
        Ok(None) => CODE_BUSY,
        Err(_) => CODE_ERROR,
    }
}

pub fn after_pending_exception_code(_code: i32) -> i32 {
    CODE_PENDING_EXCEPTION
}

#[cfg(test)]
mod tests {
    use super::*;

    // #591
    static SLOT_TESTS: Mutex<()> = Mutex::new(());

    fn slot_test() -> MutexGuard<'static, ()> {
        SLOT_TESTS
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    #[test]
    fn the_engine_plans_the_reader_width_on_one_thread() {
        assert_eq!(
            settings(),
            TractSettings {
                min_width: 320,
                threads: 1
            }
        );
    }

    fn text_of(wire: &[i32]) -> String {
        wire[wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn read_before_load_is_an_error() {
        let _slot = slot_test();
        let wire = read_entry(|n| Ok(vec![0; n]), 60, 30);
        assert_eq!(wire[1], wire::STATUS_ERROR);
        assert_eq!(text_of(&wire), NOT_LOADED);
    }

    #[test]
    fn another_size_is_crop_size_without_touching_the_pixels() {
        for (w, h) in [
            (59, 30),
            (60, 31),
            (0, 0),
            (-60, 30),
            (60, -30),
            (i32::MAX, 30),
        ] {
            let wire = read_entry(|_| panic!("fetched pixels for {w}x{h}"), w, h);
            assert_eq!(wire, wire::encode_unknown(Reason::CropSize), "{w}x{h}");
        }
    }

    #[test]
    fn the_fetch_gets_the_crop_length_and_its_error_is_kept() {
        let wire = read_entry(
            |n| {
                assert_eq!(n, 1800);
                Err("pixels: array of 5 bytes, expected 1800".to_owned())
            },
            60,
            30,
        );
        assert_eq!(wire[1], wire::STATUS_ERROR);
        assert_eq!(text_of(&wire), "pixels: array of 5 bytes, expected 1800");
    }

    #[test]
    fn a_short_array_from_the_fetch_is_an_error() {
        let wire = read_entry(|_| Ok(vec![0; 1799]), 60, 30);
        assert_eq!(wire[1], wire::STATUS_ERROR);
        assert_eq!(
            text_of(&wire),
            "invalid image: 60x30 with 1799 pixel values"
        );
    }

    #[test]
    fn a_panic_in_a_read_is_an_error_reply() {
        let wire = read_entry(|_| panic!("boom in fetch"), 60, 30);
        assert_eq!(wire[1], wire::STATUS_ERROR);
        assert_eq!(text_of(&wire), "panic: boom in fetch");
    }

    #[test]
    fn a_panic_in_a_load_is_an_error() {
        assert_eq!(
            load_entry(|| panic!("boom in path")),
            "ERR: panic: boom in path"
        );
        assert_eq!(
            load_entry(|| Err("modelPath: null".to_owned())),
            "ERR: modelPath: null"
        );
    }

    #[test]
    fn missing_model_is_an_error_and_loads_nothing() {
        let _slot = slot_test();
        let text = load_entry(|| Ok("no/such/model.onnx".to_owned()));
        assert!(text.starts_with("ERR: inference backend: "), "{text}");
        assert_eq!(is_loaded_entry(), CODE_NO);
    }

    #[test]
    fn unload_while_unloaded_drops_nothing() {
        let _slot = slot_test();
        assert_eq!(unload_entry(), CODE_NO);
        assert_eq!(is_loaded_entry(), CODE_NO);
    }

    fn np_text_of(reply: &[i32]) -> String {
        reply[np_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn an_np_level_read_before_load_is_an_error() {
        let _slot = slot_test();
        let reply = read_np_level_entry(|n| Ok(vec![0; n]), 52, 28);
        assert_eq!(&reply[..2], &[np_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(np_text_of(&reply), NOT_LOADED);
    }

    #[test]
    fn an_np_crop_outside_the_bounds_is_crop_size_without_touching_the_pixels() {
        let b = CROP_BOUNDS;
        let (w, h) = (b.min_width as i32, b.min_height as i32);
        let (max_w, max_h) = (b.max_width as i32, b.max_height as i32);
        for (width, height) in [
            (w - 1, h),
            (max_w + 1, h),
            (w, h - 1),
            (w, max_h + 1),
            (0, 0),
            (-52, 28),
            (52, -28),
            (i32::MAX, i32::MAX),
            (60, 30 + 20),
        ] {
            let reply = read_np_level_entry(
                |_| panic!("fetched pixels for {width}x{height}"),
                width,
                height,
            );
            assert_eq!(
                reply,
                np_wire::encode_unknown(np_level::Reason::CropSize),
                "{width}x{height}"
            );
        }
    }

    #[test]
    fn the_np_fetch_gets_the_crop_length_and_its_error_is_kept() {
        let reply = read_np_level_entry(
            |n| {
                assert_eq!(n, 52 * 28);
                Err("pixels: array of 5 bytes, expected 1456".to_owned())
            },
            52,
            28,
        );
        assert_eq!(reply[1], wire::STATUS_ERROR);
        assert_eq!(
            np_text_of(&reply),
            "pixels: array of 5 bytes, expected 1456"
        );
    }

    #[test]
    fn a_short_array_for_an_np_crop_is_an_error() {
        let reply = read_np_level_entry(|n| Ok(vec![0; n - 1]), 52, 28);
        assert_eq!(reply[1], wire::STATUS_ERROR);
        assert_eq!(
            np_text_of(&reply),
            "invalid image: 52x28 with 1455 pixel values"
        );
    }

    #[test]
    fn a_panic_in_an_np_read_is_an_error_reply() {
        let reply = read_np_level_entry(|_| panic!("boom in np fetch"), 52, 28);
        assert_eq!(&reply[..2], &[np_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(np_text_of(&reply), "panic: boom in np fetch");
    }

    fn skill_text_of(reply: &[i32]) -> String {
        reply[skill_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn a_skill_level_read_before_load_is_an_error() {
        let _slot = slot_test();
        let reply = read_skill_level_entry(|n| Ok(vec![0; n]), 0, 52, 60);
        assert_eq!(&reply[..2], &[skill_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(skill_text_of(&reply), NOT_LOADED);
    }

    #[test]
    fn an_unknown_skill_crop_is_an_error_without_touching_the_pixels() {
        for code in [-1, 5, i32::MAX] {
            let reply = read_skill_level_entry(|_| panic!("fetched for crop {code}"), code, 52, 60);
            assert_eq!(
                &reply[..2],
                &[skill_wire::MAGIC, wire::STATUS_ERROR],
                "{code}"
            );
            assert_eq!(
                skill_text_of(&reply),
                format!("unknown skill level crop {code}")
            );
        }
    }

    #[test]
    fn a_skill_crop_of_another_size_is_crop_size_without_touching_the_pixels() {
        for crop in Crop::ALL {
            let (w, h) = crop.size();
            let (w, h) = (w as i32, h as i32);
            for (width, height) in [
                (w - 2, h),
                (w + 2, h),
                (w, h - 2),
                (w, h + 2),
                (0, 0),
                (-w, h),
                (w, -h),
                (i32::MAX, i32::MAX),
            ] {
                let reply = read_skill_level_entry(
                    |_| panic!("fetched pixels for {width}x{height}"),
                    skill_wire::crop_code(crop),
                    width,
                    height,
                );
                assert_eq!(
                    reply,
                    skill_wire::encode_unknown(skill_level::Reason::CropSize),
                    "{crop:?} {width}x{height}"
                );
            }
        }
    }

    #[test]
    fn the_skill_fetch_gets_the_crop_length_and_its_error_is_kept() {
        let reply = read_skill_level_entry(
            |n| {
                assert_eq!(n, 53 * 60);
                Err("pixels: array of 5 bytes, expected 3180".to_owned())
            },
            0,
            53,
            60,
        );
        assert_eq!(reply[1], wire::STATUS_ERROR);
        assert_eq!(
            skill_text_of(&reply),
            "pixels: array of 5 bytes, expected 3180"
        );
        let reply = read_skill_level_entry(|n| Ok(vec![0; n - 1]), 4, 145, 34);
        assert_eq!(
            skill_text_of(&reply),
            "invalid image: 145x34 with 4929 pixel values"
        );
    }

    #[test]
    fn a_panic_in_a_skill_read_is_an_error_reply() {
        let reply = read_skill_level_entry(|_| panic!("boom in skill fetch"), 1, 82, 60);
        assert_eq!(&reply[..2], &[skill_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(skill_text_of(&reply), "panic: boom in skill fetch");
    }

    fn turns_text_of(reply: &[i32]) -> String {
        reply[turns_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn an_np_turns_read_before_load_is_an_error() {
        let _slot = slot_test();
        let reply = read_np_turns_entry(|n| Ok(vec![0; n]), 13, 17);
        assert_eq!(&reply[..2], &[turns_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(turns_text_of(&reply), NOT_LOADED);
    }

    #[test]
    fn an_np_turns_crop_of_another_size_is_crop_size_without_touching_the_pixels() {
        for (width, height) in [
            (11, 17),
            (16, 17),
            (13, 15),
            (14, 19),
            (26, 34),
            (0, 0),
            (-13, 17),
            (13, -17),
            (i32::MAX, i32::MAX),
        ] {
            let reply = read_np_turns_entry(
                |_| panic!("fetched pixels for {width}x{height}"),
                width,
                height,
            );
            assert_eq!(
                reply,
                turns_wire::encode_unknown(np_turns::Reason::CropSize),
                "{width}x{height}"
            );
        }
    }

    #[test]
    fn the_np_turns_fetch_gets_the_crop_length_and_its_error_is_kept() {
        let reply = read_np_turns_entry(
            |n| {
                assert_eq!(n, 14 * 17);
                Err("pixels: array of 5 bytes, expected 238".to_owned())
            },
            14,
            17,
        );
        assert_eq!(reply[1], wire::STATUS_ERROR);
        assert_eq!(
            turns_text_of(&reply),
            "pixels: array of 5 bytes, expected 238"
        );
        let reply = read_np_turns_entry(|n| Ok(vec![0; n - 1]), 13, 17);
        assert_eq!(
            turns_text_of(&reply),
            "invalid image: 13x17 with 220 pixel values"
        );
    }

    #[test]
    fn a_panic_in_an_np_turns_read_is_an_error_reply() {
        let reply = read_np_turns_entry(|_| panic!("boom in turns fetch"), 13, 17);
        assert_eq!(&reply[..2], &[turns_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(turns_text_of(&reply), "panic: boom in turns fetch");
    }

    fn bond_text_of(reply: &[i32]) -> String {
        reply[bond_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn a_bond_read_before_load_is_an_error() {
        let _slot = slot_test();
        let reply = read_bond_entry(|n| Ok(vec![0; n]), 0, 215, 38);
        assert_eq!(&reply[..2], &[bond_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(bond_text_of(&reply), NOT_LOADED);
    }

    #[test]
    fn an_unknown_bond_crop_is_an_error_without_touching_the_pixels() {
        for code in [-1, 2, i32::MAX] {
            let reply = read_bond_entry(|_| panic!("fetched for crop {code}"), code, 215, 38);
            assert_eq!(
                &reply[..2],
                &[bond_wire::MAGIC, wire::STATUS_ERROR],
                "{code}"
            );
            assert_eq!(bond_text_of(&reply), format!("unknown bond crop {code}"));
        }
    }

    #[test]
    fn a_bond_crop_of_another_size_is_crop_size_without_touching_the_pixels() {
        for crop in bond::Crop::ALL {
            let (w, h) = crop.size();
            let (w, h) = (w as i32, h as i32);
            for (width, height) in [
                (w - 2, h),
                (w + 2, h),
                (w, h - 2),
                (w, h + 2),
                (w - 40, h),
                (0, 0),
                (-w, h),
                (w, -h),
                (i32::MAX, i32::MAX),
            ] {
                let reply = read_bond_entry(
                    |_| panic!("fetched pixels for {width}x{height}"),
                    bond_wire::crop_code(crop),
                    width,
                    height,
                );
                assert_eq!(
                    reply,
                    bond_wire::encode_unknown(bond::Reason::CropSize),
                    "{crop:?} {width}x{height}"
                );
            }
        }
    }

    #[test]
    fn the_bond_fetch_gets_the_crop_length_and_its_error_is_kept() {
        let reply = read_bond_entry(
            |n| {
                assert_eq!(n, 216 * 38);
                Err("pixels: array of 5 bytes, expected 8208".to_owned())
            },
            0,
            216,
            38,
        );
        assert_eq!(reply[1], wire::STATUS_ERROR);
        assert_eq!(
            bond_text_of(&reply),
            "pixels: array of 5 bytes, expected 8208"
        );
        let reply = read_bond_entry(|n| Ok(vec![0; n - 1]), 1, 90, 55);
        assert_eq!(
            bond_text_of(&reply),
            "invalid image: 90x55 with 4949 pixel values"
        );
    }

    #[test]
    fn a_panic_in_a_bond_read_is_an_error_reply() {
        let reply = read_bond_entry(|_| panic!("boom in bond fetch"), 0, 215, 38);
        assert_eq!(&reply[..2], &[bond_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(bond_text_of(&reply), "panic: boom in bond fetch");
    }

    fn weekly_text_of(reply: &[i32]) -> String {
        let n = reply[weekly_wire::HEADER_LEN - 1] as usize;
        reply[weekly_wire::HEADER_LEN..weekly_wire::HEADER_LEN + n]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn a_weekly_read_before_load_is_an_error() {
        let _slot = slot_test();
        let reply = read_weekly_entry(|n| Ok(vec![0; n]), 0, 50, 38);
        assert_eq!(&reply[..2], &[weekly_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(weekly_text_of(&reply), NOT_LOADED);
    }

    #[test]
    fn an_unknown_weekly_crop_is_an_error_without_touching_the_pixels() {
        for code in [-1, 8, i32::MAX] {
            let reply = read_weekly_entry(|_| panic!("fetched for crop {code}"), code, 50, 38);
            assert_eq!(
                &reply[..2],
                &[weekly_wire::MAGIC, wire::STATUS_ERROR],
                "{code}"
            );
            assert_eq!(
                weekly_text_of(&reply),
                format!("unknown weekly crop {code}")
            );
        }
    }

    #[test]
    fn a_weekly_crop_of_another_size_is_crop_size_without_touching_the_pixels() {
        for crop in weekly::Crop::ALL {
            let (w, h) = crop.size();
            let (w, h) = (w as i32, h as i32);
            let mut sizes = vec![
                (w + 2, h),
                (w, h + 2),
                (0, 0),
                (-w, h),
                (w, -h),
                (i32::MAX, i32::MAX),
            ];
            if crop.is_ap() {
                sizes.extend([(w - 2, h), (w, h - 2)]);
            } else {
                sizes.extend([(3, h), (w, 3)]);
            }
            for (width, height) in sizes {
                let reply = read_weekly_entry(
                    |_| panic!("fetched pixels for {width}x{height}"),
                    weekly_wire::crop_code(crop),
                    width,
                    height,
                );
                assert_eq!(
                    reply,
                    weekly_wire::encode_unknown(weekly::Reason::CropSize),
                    "{crop:?} {width}x{height}"
                );
            }
        }
    }

    #[test]
    fn the_weekly_fetch_gets_the_crop_length_and_its_error_is_kept() {
        let reply = read_weekly_entry(
            |n| {
                assert_eq!(n, 76 * 21);
                Err("pixels: array of 5 bytes, expected 1596".to_owned())
            },
            2,
            76,
            21,
        );
        assert_eq!(reply[1], wire::STATUS_ERROR);
        assert_eq!(
            weekly_text_of(&reply),
            "pixels: array of 5 bytes, expected 1596"
        );
        let reply = read_weekly_entry(|n| Ok(vec![0; n - 1]), 0, 50, 38);
        assert_eq!(
            weekly_text_of(&reply),
            "invalid image: 50x38 with 1899 pixel values"
        );
    }

    #[test]
    fn a_panic_in_a_weekly_read_is_an_error_reply() {
        let reply = read_weekly_entry(|_| panic!("boom in weekly fetch"), 3, 120, 21);
        assert_eq!(&reply[..2], &[weekly_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(weekly_text_of(&reply), "panic: boom in weekly fetch");
    }

    struct Fixed {
        characters: fga_sensing::charset::CharacterList,
        text: &'static str,
    }

    impl Fixed {
        fn recognizer(text: &'static str) -> Recognizer<Fixed> {
            let characters = fga_sensing::charset::CharacterList::from_metadata(
                "0\n1\n2\n3\n4\n5\n6\n7\n8\n9\n+\n/\n(\n)\n,\nL\nv\n.\nの\n가",
            )
            .unwrap();
            Recognizer::new(Fixed { characters, text }).unwrap()
        }
    }

    impl Backend for Fixed {
        fn load_file(_: &Path) -> Result<Self, fga_sensing::Error> {
            unreachable!("built by Fixed::recognizer")
        }

        fn load_bytes(_: &[u8]) -> Result<Self, fga_sensing::Error> {
            unreachable!("built by Fixed::recognizer")
        }

        fn run(
            &mut self,
            input: &fga_sensing::preprocess::InputTensor,
        ) -> Result<fga_sensing::ctc::Probabilities, fga_sensing::Error> {
            let steps = input.width() / 8;
            let classes = self.characters.class_count();
            let mut data = vec![0.0f32; steps * classes];
            let symbols: Vec<char> = self.text.chars().collect();
            for step in 0..steps {
                let row = &mut data[step * classes..(step + 1) * classes];
                match (step % 2, symbols.get(step / 2)) {
                    (0, Some(&c)) => {
                        row.fill(0.01 / (classes - 1) as f32);
                        row[self.characters.classes_of(c)[0]] = 0.99;
                    }
                    _ => row[0] = 1.0,
                }
            }
            fga_sensing::ctc::Probabilities::new(steps, classes, data)
        }

        fn characters(&self) -> &fga_sensing::charset::CharacterList {
            &self.characters
        }
    }

    fn korean_loader(_: &Path) -> Result<Recognizer<Fixed>, String> {
        Ok(Fixed::recognizer("가가"))
    }

    fn broken_loader(_: &Path) -> Result<Recognizer<Fixed>, String> {
        Err("broken Korean model".to_owned())
    }

    fn textured(width: usize, height: usize) -> GrayImage {
        let pixels = (0..width * height)
            .map(|i| 100 + ((i % width) * 7 + (i / width) * 13) as u8 % 50)
            .collect();
        GrayImage::new(width, height, pixels).unwrap()
    }

    fn other_reads(engine: &mut Engine<Fixed>) -> Vec<String> {
        let mut out = vec![
            format!("{:?}", engine.read(&textured(60, 30))),
            format!("{:?}", engine.read_np_level(&textured(52, 28))),
            format!(
                "{:?}",
                engine.read_skill_level(&textured(52, 60), Crop::SkillCurrent)
            ),
            format!("{:?}", engine.read_np_turns(&textured(13, 17))),
            format!(
                "{:?}",
                engine.read_bond(&textured(215, 38), bond::Crop::Gain)
            ),
            format!("{:?}", engine.read_gift_count(&textured(150, 50))),
        ];
        for kind in weekly::Crop::ALL.into_iter().filter(|k| !k.is_korean()) {
            let (w, h) = kind.size();
            out.push(format!("{:?}", engine.read_weekly(&textured(w, h), kind)));
        }
        out
    }

    fn weekly_text(engine: &mut Engine<Fixed>, kind: weekly::Crop) -> Result<String, String> {
        let (w, h) = kind.size();
        engine
            .read_weekly(&textured(w, h), kind)
            .map(|read| read.observation.text)
    }

    #[test]
    fn korean_kinds_read_on_the_korean_recogniser_only_while_it_is_loaded() {
        let mut engine = Engine::new(Fixed::recognizer("の21"), korean_loader);
        let before = other_reads(&mut engine);
        for kind in [
            weekly::Crop::KrName,
            weekly::Crop::KrSpot,
            weekly::Crop::KrVaultName,
        ] {
            assert_eq!(
                weekly_text(&mut engine, kind),
                Err(KOREAN_NOT_LOADED.to_owned())
            );
        }

        assert_eq!(engine.load_korean(Path::new("kr.onnx")), Ok(()));
        assert!(engine.has_korean());
        for kind in [
            weekly::Crop::KrName,
            weekly::Crop::KrSpot,
            weekly::Crop::KrVaultName,
        ] {
            assert_eq!(weekly_text(&mut engine, kind), Ok("가가".to_owned()));
        }
        assert_eq!(
            weekly_text(&mut engine, weekly::Crop::Name),
            Ok("の21".to_owned())
        );
        assert_eq!(other_reads(&mut engine), before);

        assert_eq!(
            engine.load_korean(Path::new("kr.onnx")),
            Err(KOREAN_ALREADY_LOADED.to_owned())
        );
        assert!(engine.has_korean());

        assert!(engine.unload_korean());
        assert!(!engine.unload_korean());
        assert_eq!(
            weekly_text(&mut engine, weekly::Crop::KrName),
            Err(KOREAN_NOT_LOADED.to_owned())
        );
        assert_eq!(other_reads(&mut engine), before);
        assert_eq!(engine.load_korean(Path::new("kr.onnx")), Ok(()));
        assert_eq!(
            weekly_text(&mut engine, weekly::Crop::KrSpot),
            Ok("가가".to_owned())
        );
    }

    #[test]
    fn a_failed_korean_load_leaves_the_engine_as_it_was() {
        let mut engine = Engine::new(Fixed::recognizer("の21"), broken_loader);
        let before = other_reads(&mut engine);
        assert_eq!(
            engine.load_korean(Path::new("kr.onnx")),
            Err("broken Korean model".to_owned())
        );
        assert!(!engine.has_korean());
        assert_eq!(
            weekly_text(&mut engine, weekly::Crop::KrName),
            Err(KOREAN_NOT_LOADED.to_owned())
        );
        assert_eq!(other_reads(&mut engine), before);
    }

    #[test]
    fn the_korean_calls_need_a_loaded_engine() {
        let _slot = slot_test();
        assert_eq!(
            load_korean_entry(|| Ok("no/such/korean.onnx".to_owned())),
            format!("ERR: {NOT_LOADED}")
        );
        assert_eq!(unload_korean_entry(), CODE_NO);
        let reply = read_weekly_entry(
            |n| Ok(vec![0; n]),
            weekly_wire::crop_code(weekly::Crop::KrName),
            120,
            21,
        );
        assert_eq!(&reply[..2], &[weekly_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(weekly_text_of(&reply), NOT_LOADED);
    }

    #[test]
    fn a_panic_while_fetching_the_korean_path_is_an_error() {
        assert_eq!(
            load_korean_entry(|| panic!("boom in the path")),
            "ERR: panic: boom in the path"
        );
    }

    fn gift_text_of(reply: &[i32]) -> String {
        reply[gift_wire::HEADER_LEN..]
            .iter()
            .map(|c| char::from_u32(*c as u32).unwrap())
            .collect()
    }

    #[test]
    fn a_gift_count_read_before_load_is_an_error() {
        let _slot = slot_test();
        let reply = read_gift_count_entry(|n| Ok(vec![0; n]), 150, 50);
        assert_eq!(&reply[..2], &[gift_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(gift_text_of(&reply), NOT_LOADED);
    }

    #[test]
    fn a_gift_count_crop_of_another_size_is_crop_size_without_touching_the_pixels() {
        for (width, height) in [
            (148, 50),
            (152, 50),
            (150, 48),
            (150, 52),
            (300, 100),
            (0, 0),
            (-150, 50),
            (150, -50),
            (i32::MAX, i32::MAX),
        ] {
            let reply = read_gift_count_entry(
                |_| panic!("fetched pixels for {width}x{height}"),
                width,
                height,
            );
            assert_eq!(
                reply,
                gift_wire::encode_unknown(gift_count::Reason::CropSize),
                "{width}x{height}"
            );
        }
    }

    #[test]
    fn the_gift_count_fetch_gets_the_crop_length_and_its_error_is_kept() {
        let reply = read_gift_count_entry(
            |n| {
                assert_eq!(n, 151 * 49);
                Err("pixels: array of 5 bytes, expected 7399".to_owned())
            },
            151,
            49,
        );
        assert_eq!(reply[1], wire::STATUS_ERROR);
        assert_eq!(
            gift_text_of(&reply),
            "pixels: array of 5 bytes, expected 7399"
        );
        let reply = read_gift_count_entry(|n| Ok(vec![0; n - 1]), 150, 50);
        assert_eq!(
            gift_text_of(&reply),
            "invalid image: 150x50 with 7499 pixel values"
        );
    }

    #[test]
    fn a_panic_in_a_gift_count_read_is_an_error_reply() {
        let reply = read_gift_count_entry(|_| panic!("boom in gift fetch"), 150, 50);
        assert_eq!(&reply[..2], &[gift_wire::MAGIC, wire::STATUS_ERROR]);
        assert_eq!(gift_text_of(&reply), "panic: boom in gift fetch");
    }

    #[test]
    fn a_pending_exception_turns_any_code_into_its_own() {
        for code in [CODE_NO, CODE_YES, CODE_ERROR] {
            assert_eq!(after_pending_exception_code(code), CODE_PENDING_EXCEPTION);
        }
    }
}
