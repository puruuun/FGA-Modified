// docs/agents/rust-native.md

#[cfg(test)]
mod common;

#[cfg(test)]
mod model {
    use super::common::helpers::{
        FIXED, first_channel, fixed_samples_match_python, index, local_files, ok_json,
    };
    use fga_ffi::probes::{
        NOT_LOADED, ocr_load, ocr_load_tract, ocr_read, ocr_unload, support_score_read,
    };
    use fga_ffi::run_guarded;

    #[test]
    fn probe_functions_read_fixed_samples_like_python() {
        let Some((model, dir)) = local_files("ocr probe model test") else {
            return;
        };
        let rows = index(&dir);

        let model_path = model.to_str().unwrap().to_owned();
        let loaded = ok_json(&run_guarded(|| ocr_load(&model_path)));
        assert_eq!(loaded["classes"], 18710);
        assert_eq!(loaded["minWidth"], 320);
        let reloaded = ok_json(&run_guarded(|| ocr_load(&model_path)));
        assert_eq!(reloaded["classes"], 18710);

        // #549
        let loaded = ok_json(&run_guarded(|| ocr_load_tract(&model_path, 320, 0)));
        assert_eq!(loaded["minWidth"], 320);
        assert_eq!(loaded["threads"], 1);
        let with_text = fixed_samples_match_python(&dir, &rows, |pixels, width, height| {
            run_guarded(|| ocr_read(pixels, width, height, ""))
        });

        let (pixels, width, height) = first_channel(&dir.join("0002.png"));
        let limited = ok_json(&run_guarded(|| {
            ocr_read(pixels, width, height, "+/0123456789")
        }));
        assert!(
            limited["text"]
                .as_str()
                .unwrap()
                .chars()
                .all(|c| "+/0123456789".contains(c)),
            "{limited}"
        );
        let (pixels, width, height) = first_channel(&dir.join("0000.png"));
        let unknown = run_guarded(|| ocr_read(pixels, width, height, "+/0123456789\u{1}"));
        assert!(
            unknown.starts_with("ERR: the model cannot produce"),
            "{unknown}"
        );

        assert_eq!(ok_json(&run_guarded(ocr_unload))["dropped"], true);
        let (pixels, width, height) = first_channel(&dir.join("0000.png"));
        assert_eq!(
            run_guarded(|| ocr_read(pixels, width, height, "")),
            format!("ERR: {NOT_LOADED}")
        );
        assert_eq!(ok_json(&run_guarded(ocr_unload))["dropped"], false);

        // #555
        let (pixels, width, height) = first_channel(&dir.join("0183.png"));
        assert_eq!(
            run_guarded(|| support_score_read(pixels, width, height)),
            format!("ERR: {NOT_LOADED}")
        );
        ok_json(&run_guarded(|| ocr_load(&model_path)));
        for (file, class, grand, reason) in [
            ("0183.png", Some(62), Some(16), None),
            ("0070.png", None, None, Some("clipped")),
            // docs/agents/rust-native.md
            ("0168.png", Some(62), Some(16), None),
        ] {
            let (pixels, width, height) = first_channel(&dir.join(file));
            let read = ok_json(&run_guarded(|| support_score_read(pixels, width, height)));
            assert_eq!(read["class"].as_u64(), class, "{file}: {read}");
            assert_eq!(read["grand"].as_u64(), grand, "{file}: {read}");
            assert_eq!(read["classReason"].as_str(), reason, "{file}: {read}");
            assert!(read["micros"].as_u64().is_some(), "{file}: {read}");
        }
        assert_eq!(ok_json(&run_guarded(ocr_unload))["dropped"], true);

        ok_json(&run_guarded(|| ocr_load(&model_path)));
        assert!(run_guarded(|| ocr_load("no/such/model.onnx")).starts_with("ERR: "));
        assert_eq!(ok_json(&run_guarded(ocr_unload))["dropped"], false);

        // docs/agents/rust-native.md
        let loaded = ok_json(&run_guarded(|| ocr_load_tract(&model_path, 160, 1)));
        assert_eq!(loaded["minWidth"], 160);
        for &i in &FIXED {
            let file = rows[i]["file"].as_str().unwrap();
            let (pixels, width, height) = first_channel(&dir.join(file));
            let read = ok_json(&run_guarded(|| ocr_read(pixels, width, height, "")));
            assert_eq!(
                read["text"],
                rows[i]["py_text"].as_str().unwrap_or_default(),
                "{file}"
            );
        }
        // docs/agents/rust-native.md
        let (pixels, width, height) = first_channel(&dir.join("0299.png"));
        let mut reads = Vec::new();
        for (call, min_width) in [
            ("ocrLoad", 320),
            ("ocrLoadTract", 320),
            ("ocrLoadTract", 256),
        ] {
            let loaded = if call == "ocrLoad" {
                ok_json(&run_guarded(|| ocr_load(&model_path)))
            } else {
                ok_json(&run_guarded(|| ocr_load_tract(&model_path, min_width, 1)))
            };
            assert_eq!(loaded["minWidth"], min_width, "{call}");
            let read = ok_json(&run_guarded(|| ocr_read(pixels.clone(), width, height, "")));
            println!("ocr probe model test: 0299.png through {call} at {min_width}: {read}");
            reads.push(read);
        }
        assert_eq!(reads[0]["text"], reads[1]["text"]);
        assert_eq!(reads[0]["confidence"], reads[1]["confidence"]);
        assert_ne!(reads[0]["confidence"], reads[2]["confidence"]);
        #[cfg(feature = "tract-threads")]
        {
            let loaded = ok_json(&run_guarded(|| ocr_load_tract(&model_path, 320, 2)));
            assert_eq!(loaded["threads"], 2);
            fixed_samples_match_python(&dir, &rows, |pixels, width, height| {
                run_guarded(|| ocr_read(pixels, width, height, ""))
            });
        }
        assert_eq!(ok_json(&run_guarded(ocr_unload))["dropped"], true);

        println!(
            "ocr probe model test: 25 samples equal to the Python text, {with_text} of them non-empty"
        );
    }
}
