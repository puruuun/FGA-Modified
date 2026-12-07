// #924, docs/agents/rust-native.md

#![cfg(feature = "tract-threads")]

#[cfg(test)]
mod common;

#[cfg(test)]
mod cores {
    use super::common::helpers::{FIXED, first_channel, index, local_files};
    use super::common::onnx;
    use fga_ffi::probes::cores::split_crops;
    use fga_ffi::probes::ocr_core_run;
    use fga_ffi::run_guarded;
    use fga_sensing::image::GrayImage;
    use serde_json::Value;
    use std::sync::{Mutex, MutexGuard, PoisonError};

    static LOADS: Mutex<()> = Mutex::new(());

    fn one_load_at_a_time() -> MutexGuard<'static, ()> {
        LOADS.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn ok_json(text: &str) -> Value {
        serde_json::from_str(text.strip_prefix("OK: ").unwrap()).unwrap()
    }

    fn texts(value: &Value) -> Vec<String> {
        value["texts"]
            .as_array()
            .unwrap()
            .iter()
            .map(|t| t.as_str().unwrap().to_owned())
            .collect()
    }

    fn blank_crops(n: usize) -> Vec<GrayImage> {
        (0..n)
            .map(|i| {
                GrayImage::new(60, 30, vec![u8::try_from(i * 7 % 256).unwrap(); 1800]).unwrap()
            })
            .collect()
    }

    fn crops_tried(value: &Value) -> (Vec<usize>, usize) {
        let mut crops = Vec::new();
        let mut warmups = 0;
        for error in value["errors"].as_array().unwrap() {
            let error = error.as_str().unwrap();
            if error.starts_with("warm-up: ") {
                warmups += 1;
            } else {
                let index = error
                    .strip_prefix("crop ")
                    .unwrap()
                    .split(':')
                    .next()
                    .unwrap();
                crops.push(index.parse().unwrap());
            }
        }
        crops.sort_unstable();
        (crops, warmups)
    }

    #[test]
    fn every_crop_is_handed_out_once_by_one_or_by_two_workers() {
        let _loads = one_load_at_a_time();
        let stand_in = onnx::write("ocr_cores", "stand-in.onnx", &onnx::stand_in());
        let crops = blank_crops(9);
        let all: Vec<usize> = (0..9).collect();
        for (threads, workers) in [(1, 1), (1, 2), (2, 1), (1, 4)] {
            let value = ok_json(&run_guarded(|| {
                ocr_core_run(&stand_in, &crops, threads, workers, 0)
            }));
            assert_eq!(value["applicable"], true, "{value}");
            assert_eq!(value["reads"], 0, "{value}");
            assert_eq!(
                crops_tried(&value),
                (all.clone(), workers as usize),
                "{value}"
            );
            assert_eq!(value["loads"].as_array().unwrap().len(), workers as usize);
            assert_eq!(value["warmups"].as_array().unwrap().len(), workers as usize);
            assert_eq!(
                value["perWorker"].as_array().unwrap().len(),
                workers as usize
            );
            assert!(value["wallUs"].is_u64(), "{value}");
            let pool = value["loads"][0]["poolThreads"].as_u64().unwrap();
            let expected = if threads > 1 && cfg!(any(target_os = "linux", target_os = "android")) {
                threads as u64
            } else {
                0
            };
            assert_eq!(pool, expected, "{value}");
            assert_eq!(value["restoreFailures"], 0, "{value}");
        }
    }

    #[test]
    fn pinned_runs_report_their_pins_or_why_they_cannot_run() {
        let _loads = one_load_at_a_time();
        let stand_in = onnx::write("ocr_cores_pins", "stand-in.onnx", &onnx::stand_in());
        let crops = blank_crops(3);
        let shared = ok_json(&run_guarded(|| ocr_core_run(&stand_in, &crops, 1, 1, 1)));
        if shared["applicable"] == true {
            assert_eq!(shared["pinCount"], 1, "{shared}");
            assert_eq!(shared["pins"][0]["thread"], "caller");
        } else {
            assert!(
                shared["reason"]
                    .as_str()
                    .unwrap()
                    .starts_with("not applicable: "),
                "{shared}"
            );
            assert!(shared.get("reads").is_none());
        }
    }

    #[test]
    fn two_workers_read_the_fixed_samples_as_python_does() {
        let _loads = one_load_at_a_time();
        let Some((model, dir)) = local_files("ocr cores model test") else {
            return;
        };
        let rows = index(&dir);
        let mut pixels = Vec::new();
        let mut widths = Vec::new();
        let mut heights = Vec::new();
        let mut expected = Vec::new();
        for &i in &FIXED {
            let file = rows[i]["file"].as_str().unwrap();
            let (crop, w, h) = first_channel(&dir.join(file));
            pixels.extend(crop);
            widths.push(w);
            heights.push(h);
            expected.push(rows[i]["py_text"].as_str().unwrap_or_default().to_owned());
        }
        let crops = split_crops(&pixels, &widths, &heights).unwrap();
        let model = model.to_str().unwrap();
        let two = ok_json(&run_guarded(|| ocr_core_run(model, &crops, 1, 2, 0)));
        assert_eq!(texts(&two), expected, "{two}");
        assert_eq!(two["reads"], FIXED.len());
        assert_eq!(
            two["arrays"]["worker"].as_array().unwrap().len(),
            FIXED.len()
        );
        let per_worker: u64 = two["perWorker"]
            .as_array()
            .unwrap()
            .iter()
            .map(|w| w["reads"].as_u64().unwrap())
            .sum();
        assert_eq!(per_worker, FIXED.len() as u64);
        let pooled = ok_json(&run_guarded(|| ocr_core_run(model, &crops, 2, 1, 0)));
        assert_eq!(texts(&pooled), expected);
        let one = ok_json(&run_guarded(|| ocr_core_run(model, &crops, 1, 1, 0)));
        assert_eq!(texts(&one), expected);
    }
}
