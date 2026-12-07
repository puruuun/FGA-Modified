// #924, docs/agents/rust-native.md

#[cfg(test)]
mod common;

#[cfg(test)]
mod stages {
    use std::path::Path;
    use std::time::Instant;

    use super::common::onnx;
    use fga_ffi::probes::stages::{Body, load_engine, main_load_stages, read_body};
    use fga_ffi::probes::{
        STAGE_NOT_LOADED, ocr_stage_load, ocr_stage_load_korean, ocr_stage_read, ocr_stage_unload,
    };
    use fga_ffi::run_guarded;
    use fga_sensing::backend::TractSettings;
    use fga_sensing::image::GrayImage;
    use fga_sensing::readers::weekly::Crop;
    use fga_sensing::stages::Point;
    use serde_json::Value;

    fn ok_json(text: &str) -> Value {
        serde_json::from_str(text.strip_prefix("OK: ").unwrap()).unwrap()
    }

    #[test]
    fn the_stage_probe_loads_reads_and_marks_the_tract_stages() {
        let stand_in = onnx::write("ocr_stages", "stand-in.onnx", &onnx::stand_in());

        let load = ok_json(&run_guarded(|| ocr_stage_load(&stand_in, 320, 1)));
        for key in ["parseUs", "analyseUs", "planUs", "finishUs"] {
            assert!(load["stages"][key].is_u64(), "{key}: {load}");
        }
        assert_eq!(load["minWidth"], 320);
        assert_eq!(load["threads"], 1);
        assert_eq!(load["classes"], 6);
        assert!(load["cores"].is_array());

        let read = run_guarded(|| {
            ocr_stage_read(Instant::now(), vec![0; 1800], 60, 30, Body::Recognize, "+")
        });
        assert!(
            read.starts_with("ERR: inference backend: expected an output of shape"),
            "{read}"
        );
        let korean = run_guarded(|| {
            ocr_stage_read(
                Instant::now(),
                vec![0; 40 * 20],
                40,
                20,
                Body::Weekly(Crop::KrName),
                "",
            )
        });
        assert_eq!(korean, "ERR: the Korean recogniser is not loaded");
        let loaded = ok_json(&run_guarded(|| ocr_stage_load_korean(&stand_in)));
        assert!(loaded["stages"]["planUs"].is_u64(), "{loaded}");
        let korean = run_guarded(|| {
            ocr_stage_read(
                Instant::now(),
                vec![0; 40 * 20],
                40,
                20,
                Body::Weekly(Crop::KrName),
                "",
            )
        });
        assert!(
            korean.starts_with("ERR: inference backend: expected an output of shape"),
            "{korean}"
        );

        assert_eq!(run_guarded(ocr_stage_unload), "OK: {\"dropped\":true}");
        let after =
            run_guarded(|| ocr_stage_read(Instant::now(), vec![0; 1800], 60, 30, Body::Score, ""));
        assert_eq!(after, format!("ERR: {STAGE_NOT_LOADED}"));

        let mut engine = load_engine(
            Path::new(&stand_in),
            TractSettings {
                min_width: 320,
                threads: 1,
            },
        )
        .unwrap();
        assert!(main_load_stages(&engine).is_some());
        let crop = GrayImage::new(60, 30, vec![0; 1800]).unwrap();
        assert!(read_body(&mut engine, Body::Recognize, &crop, "+").is_err());
        let clock = engine.recognizer(false).unwrap().backend().clock();
        let order = [
            Point::AllowedStart,
            Point::AllowedEnd,
            Point::ReadStart,
            Point::Prepared,
            Point::InputBuilt,
            Point::Inferred,
            Point::OutputCopied,
            Point::OutputChecked,
            Point::OutputReleased,
        ];
        for pair in order.windows(2) {
            let (Some(a), Some(b)) = (clock.at(pair[0]), clock.at(pair[1])) else {
                panic!("{pair:?} not marked")
            };
            assert!(a <= b, "{pair:?}");
        }
        assert_eq!(clock.at(Point::Decoded), None);
        assert_eq!(clock.read(), None);
        assert_eq!(clock.recognitions(), 1);

        assert!(read_body(&mut engine, Body::Recognize, &crop, "+").is_err());
        let clock = engine.recognizer(false).unwrap().backend().clock();
        assert_eq!(clock.recognitions(), 1);
        assert_eq!(clock.allowed_sets(), 1);
        assert_eq!(main_load_stages(&engine), None);
    }
}
