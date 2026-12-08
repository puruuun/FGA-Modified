// #924, docs/agents/rust-native.md

#![cfg(feature = "tract-threads")]

#[cfg(test)]
mod common;

#[cfg(test)]
mod shared {
    use super::common::helpers::{FIXED, first_channel, index, local_files};
    use super::common::onnx;
    use fga_ffi::probes::cores::split_crops;
    use fga_ffi::probes::{ocr_shared_korean_load, ocr_shared_run};
    use fga_ffi::run_guarded;
    use fga_sensing::image::GrayImage;
    use serde_json::Value;
    use std::sync::{Mutex, MutexGuard, PoisonError};

    static LOADS: Mutex<()> = Mutex::new(());

    fn one_load_at_a_time() -> MutexGuard<'static, ()> {
        LOADS.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn ok_json(text: &str) -> Value {
        serde_json::from_str(
            text.strip_prefix("OK: ")
                .unwrap_or_else(|| panic!("{text}")),
        )
        .unwrap()
    }

    fn texts(value: &Value) -> Vec<String> {
        value["texts"]
            .as_array()
            .unwrap()
            .iter()
            .map(|t| t.as_str().unwrap().to_owned())
            .collect()
    }

    fn marks(stages: &Value) -> Vec<String> {
        stages["marks"]
            .as_array()
            .unwrap()
            .iter()
            .map(|m| m["point"].as_str().unwrap().to_owned())
            .collect()
    }

    #[test]
    fn every_mode_reports_its_loads_memory_and_crops() {
        let _loads = one_load_at_a_time();
        let stand_in = onnx::write("ocr_shared", "stand-in.onnx", &onnx::stand_in());
        let crops: Vec<GrayImage> = (0..5)
            .map(|_| GrayImage::new(60, 30, vec![128; 1800]).unwrap())
            .collect();
        for (model, workers, loads, drop_mark) in
            [(0, 2, 2, false), (1, 2, 1, false), (2, 2, 1, true)]
        {
            let value = ok_json(&run_guarded(|| {
                ocr_shared_run(&stand_in, &crops, workers, model)
            }));
            assert_eq!(value["applicable"], true, "{value}");
            assert_eq!(value["loads"].as_array().unwrap().len(), loads, "{value}");
            let stages = value["loadStages"].as_array().unwrap();
            assert_eq!(stages.len(), loads, "{value}");
            let mut expected = vec![
                "LoadStart",
                "Parsed",
                "Analysed",
                "Planned",
                "Loaded",
                "afterLoad",
            ];
            if drop_mark {
                expected.push("afterDrop");
            }
            assert_eq!(marks(&stages[0]), expected, "{value}");
            for point in ["beforeLoad", "afterLoad", "afterReads", "afterUnload"] {
                assert!(value["memory"][point].is_object(), "{point} {value}");
            }
            assert_eq!(value["warmups"].as_array().unwrap().len(), workers as usize);
            assert!(value["peakScope"].is_string(), "{value}");
            for (load, stage) in value["loads"].as_array().unwrap().iter().zip(stages) {
                let in_load: u64 = stage["marks"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .filter(|m| m["inLoad"] == true)
                    .map(|m| m["sampleUs"].as_u64().unwrap())
                    .sum();
                let sample = load["loadSampleUs"].as_u64().unwrap();
                assert_eq!(stage["loadSampleUs"].as_u64(), Some(sample), "{value}");
                assert!(sample <= load["loadUs"].as_u64().unwrap(), "{value}");
                assert!(in_load <= sample, "{value}");
            }
            let extra_errors = value["errors"]
                .as_array()
                .unwrap()
                .iter()
                .filter(|e| e.as_str().unwrap().starts_with("extra width"))
                .count();
            assert_eq!(extra_errors, 0, "{value}");
            if model == 0 {
                assert!(value["extraWidth"].is_null(), "{value}");
            } else {
                let extra = &value["extraWidth"];
                assert_eq!(extra["width"], 640, "{value}");
                assert_eq!(extra["reloaded"], model == 2, "{value}");
                assert_eq!(extra["holdsParsed"], model == 1, "{value}");
                assert_eq!(extra["plannedWidthsBefore"], serde_json::json!([320]));
                assert_eq!(extra["plannedWidthsAfter"], serde_json::json!([320, 640]));
            }
        }
    }

    #[test]
    fn a_bad_model_mode_is_refused_before_any_load() {
        let crops = [GrayImage::new(2, 2, vec![0; 4]).unwrap()];
        let text = run_guarded(|| ocr_shared_run("no/such/model.onnx", &crops, 2, 5));
        assert!(text.starts_with("ERR: unknown model mode 5"), "{text}");
        let text = run_guarded(|| ocr_shared_run("no/such/model.onnx", &crops, 2, 1));
        assert!(text.starts_with("ERR: inference backend: "), "{text}");
    }

    #[test]
    fn the_korean_load_reports_both_loads() {
        let _loads = one_load_at_a_time();
        let stand_in = onnx::write("ocr_shared_korean", "stand-in.onnx", &onnx::stand_in());
        let value = ok_json(&run_guarded(|| ocr_shared_korean_load(&stand_in)));
        assert_eq!(value["errors"], serde_json::json!([]), "{value}");
        let loads = value["loads"].as_array().unwrap();
        assert_eq!(loads[0]["dropParsed"], false);
        assert_eq!(loads[1]["dropParsed"], true);
        assert_eq!(loads[1]["dropped"], true);
        for load in loads {
            assert!(
                load["loadSampleUs"].as_u64().unwrap() <= load["loadUs"].as_u64().unwrap(),
                "{value}"
            );
        }
        assert_eq!(marks(&loads[1]["stages"]).last().unwrap(), "afterDrop");
    }

    #[test]
    fn shared_workers_read_the_fixed_samples_as_python_does() {
        let _loads = one_load_at_a_time();
        let Some((model, dir)) = local_files("ocr shared model test") else {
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
        for mode in [0, 1, 2] {
            let value = ok_json(&run_guarded(|| ocr_shared_run(model, &crops, 2, mode)));
            assert_eq!(texts(&value), expected, "mode {mode}");
            assert_eq!(value["errors"], serde_json::json!([]), "mode {mode}");
            if mode > 0 {
                assert_eq!(value["planLookupUs"]["reads"], FIXED.len(), "mode {mode}");
                assert_eq!(
                    value["extraWidth"]["plannedWidthsBefore"],
                    serde_json::json!([320])
                );
            }
        }
    }
}
