#[cfg(test)]
mod checks {
    use fga_capture::merge::merge;
    use fga_capture::state::{
        ReadOptions, ReadState, read_state, read_state_file, read_state_file_with, write_state_file,
    };
    use fga_capture::summary::AccountSummary;
    use std::hint::black_box;
    use std::path::PathBuf;
    use std::sync::Arc;
    use std::time::Instant;

    const NOW: i64 = 1_800_000_100;
    const WARM_UP: usize = 5;
    const ROUNDS: usize = 5;

    fn measure<T>(mut block: impl FnMut() -> T) -> Vec<f64> {
        for _ in 0..WARM_UP {
            black_box(block());
        }
        (0..ROUNDS)
            .map(|_| {
                let start = Instant::now();
                black_box(block());
                start.elapsed().as_secs_f64() * 1e3
            })
            .collect()
    }

    fn median(values: &[f64]) -> f64 {
        let mut sorted = values.to_vec();
        sorted.sort_by(f64::total_cmp);
        sorted[sorted.len() / 2]
    }

    #[test]
    #[ignore]
    fn rust_state_times_on_the_pc() {
        let Some(dir) = std::env::var_os("FGA_C2_SPEED_DIR").map(PathBuf::from) else {
            println!("c2 speed: skipped, FGA_C2_SPEED_DIR is not set");
            return;
        };
        let body = |name: &str| std::fs::read(dir.join(format!("{name}.json"))).unwrap();
        let parsed =
            |path: &str, name: &str| fga_capture::parse_response(path, &body(name), None).unwrap();
        let login = parsed("login/top", "login");
        let state_bytes = std::fs::read(dir.join("state.json")).unwrap();
        let ReadState::Loaded(loaded) = read_state(&state_bytes) else {
            panic!("the Kotlin state did not read");
        };
        let state = Arc::new(loaded.state);
        assert_eq!(state.to_bytes().unwrap(), state_bytes);
        let mut results: Vec<(String, Vec<f64>)> = Vec::new();
        results.push((
            "merge login/top onto no state".into(),
            measure(|| merge(None, &login, "login/top", NOW, 0)),
        ));
        for (name, path) in [
            ("home", "home/top"),
            ("battle", "battle/result"),
            ("item", "item/use"),
        ] {
            let response = parsed(path, name);
            results.push((
                format!("merge {path} onto the 5 MB state"),
                measure(|| merge(Some(&state), &response, path, NOW, 0)),
            ));
        }
        let folder = dir.join("rust-write");
        std::fs::create_dir_all(&folder).unwrap();
        let target = folder.join("account-state.json");
        results.push((
            "write account-state.json".into(),
            measure(|| write_state_file(&target, &state).unwrap()),
        ));
        let file = dir.join("state.json");
        results.push((
            "read account-state.json".into(),
            measure(|| read_state_file(&file)),
        ));
        let exact = ReadOptions {
            exact: true,
            ..ReadOptions::default()
        };
        results.push((
            "read account-state.json, exact path only".into(),
            measure(|| read_state_file_with(&file, exact)),
        ));
        results.push((
            "AccountSummary".into(),
            measure(|| AccountSummary::from(&state, NOW).unwrap()),
        ));
        for (label, values) in &results {
            let rounds: Vec<String> = values.iter().map(|v| format!("{v:.3}")).collect();
            println!(
                "C2 PC RUST {label:<40} median {:.3} ms rounds {}",
                median(values),
                rounds.join(", ")
            );
        }
        println!("C2 PC RUST state bytes={}", state_bytes.len());
    }
}
