// #924, docs/agents/rust-native.md

use std::time::Instant;

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jint, jstring};

use crate::guard::run_guarded;
use crate::jni_exports::to_java;
use crate::probes;

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrStageLoad<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    model_path: JString<'local>,
    min_width: jint,
    threads: jint,
) -> jstring {
    let text = run_guarded(|| {
        let path: String = env
            .get_string(&model_path)
            .map_err(|e| format!("modelPath: {e}"))?
            .into();
        probes::ocr_stage_load(&path, min_width, threads)
    });
    to_java(&mut env, text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrStageLoadKorean<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    model_path: JString<'local>,
) -> jstring {
    let text = run_guarded(|| {
        let path: String = env
            .get_string(&model_path)
            .map_err(|e| format!("modelPath: {e}"))?
            .into();
        probes::ocr_stage_load_korean(&path)
    });
    to_java(&mut env, text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrStageRead<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    pixels: JByteArray<'local>,
    width: jint,
    height: jint,
    body: jint,
    crop: jint,
    allowed: JString<'local>,
) -> jstring {
    let entered = Instant::now();
    let text = run_guarded(|| {
        let body = probes::check_read_arguments(width, height, body, crop)?;
        let length = env
            .get_array_length(&pixels)
            .map_err(|e| format!("pixels: {e}"))?;
        probes::check_pixel_length(length, width, height)?;
        let pixels = env
            .convert_byte_array(&pixels)
            .map_err(|e| format!("pixels: {e}"))?;
        let allowed: String = env
            .get_string(&allowed)
            .map_err(|e| format!("allowed: {e}"))?
            .into();
        probes::ocr_stage_read(entered, pixels, width, height, body, &allowed)
    });
    to_java(&mut env, text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrStageUnload<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jstring {
    let text = run_guarded(probes::ocr_stage_unload);
    to_java(&mut env, text)
}
