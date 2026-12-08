// #924, docs/agents/rust-native.md

#[cfg(test)]
mod widths {
    use std::collections::BTreeMap;
    use std::path::Path;
    use std::sync::Mutex;

    use fga_ffi::score_engine::{
        self, Engine, bond_wire, install_for_tests, settings, skill_wire, weekly_wire,
    };
    use fga_sensing::Error;
    use fga_sensing::Recognizer;
    use fga_sensing::backend::Backend;
    use fga_sensing::charset::CharacterList;
    use fga_sensing::ctc::Probabilities;
    use fga_sensing::preprocess::{InputTensor, MAX_CROP_HEIGHT, MAX_CROP_WIDTH};
    use fga_sensing::readers::{bond, skill_level, weekly};

    const SCAN_WIDTH: usize = MAX_CROP_WIDTH;
    const SCAN_HEIGHT: usize = MAX_CROP_HEIGHT;
    const PRODUCT_WIDTH: usize = 320;

    static WIDTHS: Mutex<Vec<usize>> = Mutex::new(Vec::new());

    struct Recorder {
        characters: CharacterList,
    }

    impl Backend for Recorder {
        fn load_file(_: &Path) -> Result<Self, Error> {
            Ok(Self {
                characters: CharacterList::from_metadata(
                    "0\n1\n2\n3\n4\n5\n6\n7\n8\n9\n+\n/\n(\n)\n,\nx\n×",
                )?,
            })
        }

        fn load_bytes(_: &[u8]) -> Result<Self, Error> {
            Err(Error::Backend("the recorder loads only from a path".into()))
        }

        fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
            WIDTHS.lock().unwrap().push(input.width());
            let steps = input.width() / 8;
            let classes = self.characters.class_count();
            let mut data = vec![0.0f32; steps * classes];
            for step in 0..steps {
                data[step * classes] = 1.0;
            }
            Probabilities::new(steps, classes, data)
        }

        fn characters(&self) -> &CharacterList {
            &self.characters
        }

        fn min_width(&self) -> usize {
            settings().min_width
        }
    }

    fn product_recognizer(path: &Path) -> Result<Recognizer<Recorder>, String> {
        let backend = Recorder::load_file(path).map_err(|e| e.to_string())?;
        Recognizer::new(backend).map_err(|e| e.to_string())
    }

    type Fetch<'a> = &'a dyn Fn(usize) -> Result<Vec<u8>, String>;

    #[derive(Clone, Copy)]
    enum Read {
        Score,
        NpLevel,
        NpTurns,
        GiftCount,
        SkillLevel(i32),
        Bond(i32),
        Weekly(i32),
    }

    struct Kind {
        name: String,
        read: Read,
    }

    impl Kind {
        fn read(&self, fetch: Fetch<'_>, width: i32, height: i32) -> Result<Vec<i32>, String> {
            match self.read {
                Read::Score => score_engine::read(fetch, width, height),
                Read::NpLevel => score_engine::read_np_level(fetch, width, height),
                Read::NpTurns => score_engine::read_np_turns(fetch, width, height),
                Read::GiftCount => score_engine::read_gift_count(fetch, width, height),
                Read::SkillLevel(code) => {
                    score_engine::read_skill_level(fetch, code, width, height)
                }
                Read::Bond(code) => score_engine::read_bond(fetch, code, width, height),
                Read::Weekly(code) => score_engine::read_weekly(fetch, code, width, height),
            }
        }
    }

    fn kind(name: String, read: Read) -> Kind {
        Kind { name, read }
    }

    fn kinds() -> Vec<Kind> {
        let mut kinds = vec![
            kind("support_score".into(), Read::Score),
            kind("np_level".into(), Read::NpLevel),
            kind("np_turns".into(), Read::NpTurns),
            kind("gift_count".into(), Read::GiftCount),
        ];
        for crop in skill_level::Crop::ALL {
            kinds.push(kind(
                format!("skill_level {}", crop.name()),
                Read::SkillLevel(skill_wire::crop_code(crop)),
            ));
        }
        for crop in bond::Crop::ALL {
            kinds.push(kind(
                format!("bond {}", crop.name()),
                Read::Bond(bond_wire::crop_code(crop)),
            ));
        }
        for crop in weekly::Crop::ALL {
            kinds.push(kind(
                format!("weekly {}", crop.name()),
                Read::Weekly(weekly_wire::crop_code(crop)),
            ));
        }
        kinds
    }

    fn accepted(kind: &Kind) -> BTreeMap<usize, usize> {
        let mut widest = BTreeMap::new();
        for height in 1..=SCAN_HEIGHT {
            for width in 1..=SCAN_WIDTH {
                let fetched = std::cell::Cell::new(false);
                let fetch = |_: usize| {
                    fetched.set(true);
                    Err("size accepted".to_owned())
                };
                let reply = kind.read(&fetch, width as i32, height as i32);
                if fetched.get() {
                    assert_eq!(reply, Err("size accepted".to_owned()), "{}", kind.name);
                    widest.insert(height, width);
                } else {
                    assert!(reply.is_ok(), "{} {width}x{height}: {reply:?}", kind.name);
                }
            }
        }
        widest
    }

    fn stripes(width: usize, height: usize) -> Vec<u8> {
        (0..width * height)
            .map(|i| {
                if (i % width / 5).is_multiple_of(2) {
                    230
                } else {
                    30
                }
            })
            .collect()
    }

    #[test]
    fn every_product_read_runs_at_the_planned_width() {
        assert_eq!(settings().min_width, PRODUCT_WIDTH);
        install_for_tests(Box::new(Engine::new(
            product_recognizer(Path::new("main")).unwrap(),
            product_recognizer,
        )))
        .unwrap();
        score_engine::load_korean("korean").unwrap();
        let mut table = Vec::new();
        for kind in kinds() {
            let widest = accepted(&kind);
            assert!(!widest.is_empty(), "{} accepts no size", kind.name);
            let max_width = widest.values().copied().max().unwrap();
            let max_height = widest.keys().copied().max().unwrap();
            assert!(max_width < SCAN_WIDTH, "{}", kind.name);
            assert!(max_height < SCAN_HEIGHT, "{}", kind.name);
            let mut model_widths = Vec::new();
            for (&height, &width) in &widest {
                WIDTHS.lock().unwrap().clear();
                let pixels = stripes(width, height);
                let fetch = |length: usize| {
                    assert_eq!(length, pixels.len());
                    Ok(pixels.clone())
                };
                kind.read(&fetch, width as i32, height as i32).unwrap();
                let seen = WIDTHS.lock().unwrap().clone();
                assert!(
                    !seen.is_empty(),
                    "{} {width}x{height} ran nothing",
                    kind.name
                );
                model_widths.extend(seen);
            }
            let (ratio_height, ratio_width) = widest
                .iter()
                .max_by(|a, b| (a.1 * b.0).cmp(&(b.1 * a.0)))
                .map(|(h, w)| (*h, *w))
                .unwrap();
            let largest = model_widths.iter().copied().max().unwrap();
            table.push(format!(
                "{} | {max_width}x{max_height} | {ratio_width}x{ratio_height} | {largest}",
                kind.name
            ));
            assert!(
                model_widths.iter().all(|&w| w == PRODUCT_WIDTH),
                "{}: model widths {model_widths:?}",
                kind.name
            );
        }
        score_engine::unload().unwrap();
        println!("reader | largest accepted | widest ratio | model width");
        for row in table {
            println!("{row}");
        }
    }
}
