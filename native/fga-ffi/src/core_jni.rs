// #924, docs/agents/rust-native.md

use jni::JNIEnv;
use jni::objects::{JByteArray, JIntArray, JObject, JString};
use jni::sys::{jint, jstring};

use crate::guard::run_guarded;
use crate::jni_exports::to_java;
use crate::probes;

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrCoreSurvey<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jstring {
    let text = run_guarded(probes::ocr_core_survey);
    to_java(&mut env, text)
}

fn int_array(env: &mut JNIEnv<'_>, array: &JIntArray<'_>, name: &str) -> Result<Vec<i32>, String> {
    let length = env
        .get_array_length(array)
        .map_err(|e| format!("{name}: {e}"))?;
    let mut values = vec![0; usize::try_from(length).unwrap_or(0)];
    env.get_int_array_region(array, 0, &mut values)
        .map_err(|e| format!("{name}: {e}"))?;
    Ok(values)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrCoreRun<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    model_path: JString<'local>,
    pixels: JByteArray<'local>,
    widths: JIntArray<'local>,
    heights: JIntArray<'local>,
    threads: jint,
    workers: jint,
    pin: jint,
) -> jstring {
    let text = run_guarded(|| {
        let path: String = env
            .get_string(&model_path)
            .map_err(|e| format!("modelPath: {e}"))?
            .into();
        let pixel_count = env
            .get_array_length(&pixels)
            .map_err(|e| format!("pixels: {e}"))?;
        let width_count = env
            .get_array_length(&widths)
            .map_err(|e| format!("widths: {e}"))?;
        let height_count = env
            .get_array_length(&heights)
            .map_err(|e| format!("heights: {e}"))?;
        probes::cores::check_array_lengths(pixel_count, width_count, height_count)?;
        let widths = int_array(&mut env, &widths, "widths")?;
        let heights = int_array(&mut env, &heights, "heights")?;
        let pixels = env
            .convert_byte_array(&pixels)
            .map_err(|e| format!("pixels: {e}"))?;
        let crops = probes::cores::split_crops(&pixels, &widths, &heights)?;
        drop(pixels);
        probes::ocr_core_run(&path, &crops, threads, workers, pin)
    });
    to_java(&mut env, text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrSharedRun<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    model_path: JString<'local>,
    pixels: JByteArray<'local>,
    widths: JIntArray<'local>,
    heights: JIntArray<'local>,
    workers: jint,
    model: jint,
) -> jstring {
    let text = run_guarded(|| {
        let path: String = env
            .get_string(&model_path)
            .map_err(|e| format!("modelPath: {e}"))?
            .into();
        let pixel_count = env
            .get_array_length(&pixels)
            .map_err(|e| format!("pixels: {e}"))?;
        let width_count = env
            .get_array_length(&widths)
            .map_err(|e| format!("widths: {e}"))?;
        let height_count = env
            .get_array_length(&heights)
            .map_err(|e| format!("heights: {e}"))?;
        probes::cores::check_array_lengths(pixel_count, width_count, height_count)?;
        let widths = int_array(&mut env, &widths, "widths")?;
        let heights = int_array(&mut env, &heights, "heights")?;
        let pixels = env
            .convert_byte_array(&pixels)
            .map_err(|e| format!("pixels: {e}"))?;
        let crops = probes::cores::split_crops(&pixels, &widths, &heights)?;
        drop(pixels);
        probes::ocr_shared_run(&path, &crops, workers, model)
    });
    to_java(&mut env, text)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_qa_NativeProbe_ocrSharedKoreanLoad<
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
        probes::ocr_shared_korean_load(&path)
    });
    to_java(&mut env, text)
}
