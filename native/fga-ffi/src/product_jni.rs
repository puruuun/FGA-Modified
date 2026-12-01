//! JNI entry points for `io.github.fate_grand_automata.sensing.RustSensing`, the product binding
//! of issue #568 (see [`crate::score_engine`]): the support score, NP level, skill level, NP
//! change turns, bond, weekly route and gift box count reads, and the load and unload of the Korean
//! recogniser. Each export only hands its Java arguments to an `*_entry` function, which reads them
//! inside the panic guard, and then turns the answer into a Java value after clearing any pending
//! exception.

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jint, jintArray, jstring};

use crate::jni_exports::to_java;
use crate::score_engine::{
    self, bond_wire, gift_wire, np_wire, skill_wire, turns_wire, weekly_wire, wire,
};

/// As `to_java` for the probes: a pending exception (for example an OutOfMemoryError from the copy
/// of the pixels) is cleared before any further JNI call, and the reply then says so instead of
/// carrying a read. Null reaches Kotlin only when the exception cannot be cleared or the array
/// cannot be built; the Kotlin side treats null as an engine error.
fn to_java_ints(
    env: &mut JNIEnv,
    reply: Vec<i32>,
    after_pending_exception: fn(&[i32]) -> Vec<i32>,
) -> jintArray {
    let reply = match env.exception_check() {
        Ok(false) => reply,
        Ok(true) | Err(_) => {
            if env.exception_clear().is_err() {
                return std::ptr::null_mut();
            }
            after_pending_exception(&reply)
        }
    };
    let Ok(length) = i32::try_from(reply.len()) else {
        return std::ptr::null_mut();
    };
    let Ok(array) = env.new_int_array(length) else {
        return std::ptr::null_mut();
    };
    if env.set_int_array_region(&array, 0, &reply).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

fn to_java_code(env: &mut JNIEnv, code: i32) -> jint {
    match env.exception_check() {
        Ok(false) => code,
        Ok(true) | Err(_) => {
            // Even if clearing fails, the answer must not look like a normal one.
            let _ = env.exception_clear();
            score_engine::after_pending_exception_code(code)
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_load<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    model_path: JString<'local>,
) -> jstring {
    let text = score_engine::load_entry(|| {
        env.get_string(&model_path)
            .map(String::from)
            .map_err(|e| format!("modelPath: {e}"))
    });
    to_java(&mut env, text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_readScore<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
) -> jintArray {
    let reply = score_engine::read_entry(
        |expected| fetch_pixels(&mut env, &pixels, expected),
        width,
        height,
    );
    to_java_ints(&mut env, reply, wire::after_pending_exception)
}

/// The length is checked before the copy, so a huge array is refused, not allocated.
fn fetch_pixels(env: &mut JNIEnv, pixels: &JByteArray, expected: usize) -> Result<Vec<u8>, String> {
    let length = env
        .get_array_length(pixels)
        .map_err(|e| format!("pixels: {e}"))?;
    if usize::try_from(length).ok() != Some(expected) {
        return Err(format!(
            "pixels: array of {length} bytes, expected {expected}"
        ));
    }
    env.convert_byte_array(pixels)
        .map_err(|e| format!("pixels: {e}"))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_readNpLevel<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
) -> jintArray {
    let reply = score_engine::read_np_level_entry(
        |expected| fetch_pixels(&mut env, &pixels, expected),
        width,
        height,
    );
    to_java_ints(&mut env, reply, np_wire::after_pending_exception)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_readSkillLevel<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    crop: jint,
    width: jint,
    height: jint,
) -> jintArray {
    let reply = score_engine::read_skill_level_entry(
        |expected| fetch_pixels(&mut env, &pixels, expected),
        crop,
        width,
        height,
    );
    to_java_ints(&mut env, reply, skill_wire::after_pending_exception)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_readNpTurns<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
) -> jintArray {
    let reply = score_engine::read_np_turns_entry(
        |expected| fetch_pixels(&mut env, &pixels, expected),
        width,
        height,
    );
    to_java_ints(&mut env, reply, turns_wire::after_pending_exception)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_readBond<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    crop: jint,
    width: jint,
    height: jint,
) -> jintArray {
    let reply = score_engine::read_bond_entry(
        |expected| fetch_pixels(&mut env, &pixels, expected),
        crop,
        width,
        height,
    );
    to_java_ints(&mut env, reply, bond_wire::after_pending_exception)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_readWeekly<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    crop: jint,
    width: jint,
    height: jint,
) -> jintArray {
    let reply = score_engine::read_weekly_entry(
        |expected| fetch_pixels(&mut env, &pixels, expected),
        crop,
        width,
        height,
    );
    to_java_ints(&mut env, reply, weekly_wire::after_pending_exception)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_readGiftCount<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
) -> jintArray {
    let reply = score_engine::read_gift_count_entry(
        |expected| fetch_pixels(&mut env, &pixels, expected),
        width,
        height,
    );
    to_java_ints(&mut env, reply, gift_wire::after_pending_exception)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_unload<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jint {
    let code = score_engine::unload_entry();
    to_java_code(&mut env, code)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_loadKorean<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    model_path: JString<'local>,
) -> jstring {
    let text = score_engine::load_korean_entry(|| {
        env.get_string(&model_path)
            .map(String::from)
            .map_err(|e| format!("modelPath: {e}"))
    });
    to_java(&mut env, text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_unloadKorean<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jint {
    let code = score_engine::unload_korean_entry();
    to_java_code(&mut env, code)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_sensing_RustSensing_isLoaded<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jint {
    let code = score_engine::is_loaded_entry();
    to_java_code(&mut env, code)
}
