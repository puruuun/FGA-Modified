#[cfg(test)]
#[path = "support/corpus.rs"]
mod corpus;

#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::{c2, corpus};
    use std::path::{Path, PathBuf};

    fn same_as_golden(path: &str, body: &[u8], encoding: Option<&str>) -> Result<bool, String> {
        let golden = fga_capture::parse(path, body, encoding);
        let built = fga_capture::parse_response(path, body, encoding);
        match (golden, built) {
            (Err(a), Err(b)) => Ok(a == b),
            (Ok(golden), Ok(built)) => Ok(golden.ends_with(&c2::golden_tail(&built))),
            (a, b) => Err(format!("golden {:?} vs built {:?}", a.err(), b.err())),
        }
    }

    #[test]
    fn the_structured_result_equals_the_golden_on_the_whole_c1_corpus() {
        let cases = corpus::load(&corpus::corpus_dir());
        let mut mismatches = Vec::new();
        for case in &cases {
            match same_as_golden(&case.path, &case.body, case.encoding.as_deref()) {
                Ok(true) => {}
                Ok(false) => mismatches.push(case.name.clone()),
                Err(e) => mismatches.push(format!("{}: {e}", case.name)),
            }
        }
        println!(
            "c2 response: corpus cases={} mismatches={}",
            cases.len(),
            mismatches.len()
        );
        assert!(cases.len() > 2000);
        assert_eq!(mismatches, Vec::<String>::new());
    }

    #[test]
    fn the_merge_corpus_bodies_parse_to_the_same_structure_as_the_golden() {
        let dir = c2::c2_dir().join("merge");
        let mut names: Vec<String> = std::fs::read_dir(&dir)
            .unwrap()
            .filter_map(|e| {
                let n = e.unwrap().file_name().to_string_lossy().into_owned();
                n.strip_suffix(".body").map(str::to_owned)
            })
            .collect();
        names.sort();
        let mut mismatches = Vec::new();
        for name in &names {
            let meta = c2::read_json(&dir.join(format!("{name}.meta.json")));
            let path = c2::path_of(meta["target"].as_str().unwrap());
            let body = std::fs::read(dir.join(format!("{name}.body"))).unwrap();
            if same_as_golden(&path, &body, None) != Ok(true) {
                mismatches.push(name.clone());
            }
        }
        assert_eq!(names.len(), 168);
        assert_eq!(mismatches, Vec::<String>::new());
    }

    #[test]
    fn a_null_server_time_is_no_server_time_and_a_quoted_one_is_kept() {
        let none = fga_capture::parse_response(
            "home/top",
            br#"{"cache":{"updated":{},"serverTime":null}}"#,
            None,
        )
        .unwrap();
        assert_eq!(none.sections.unwrap().server_time, None);
        let quoted = fga_capture::parse_response(
            "home/top",
            br#"{"cache":{"updated":{},"serverTime":"null"}}"#,
            None,
        )
        .unwrap();
        assert_eq!(
            quoted
                .sections
                .unwrap()
                .server_time
                .as_deref()
                .map(Vec::as_slice),
            Some(br#""null""#.as_slice())
        );
    }

    fn metas(dir: &Path, out: &mut Vec<PathBuf>) {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .collect();
        entries.sort();
        for path in entries {
            if path.is_dir() {
                metas(&path, out);
            } else if path
                .file_name()
                .is_some_and(|n| n.to_string_lossy().ends_with(".meta.json"))
            {
                out.push(path);
            }
        }
    }

    #[test]
    fn local_samples_parse_to_the_same_structure_as_their_golden_output() {
        let Some(samples) = std::env::var_os("FGA_CAPTURE_SAMPLES") else {
            println!("c2 response local samples: skipped, FGA_CAPTURE_SAMPLES is not set");
            return;
        };
        let mut files = Vec::new();
        metas(Path::new(&samples), &mut files);
        let mut compared = 0usize;
        let mut mismatches = 0usize;
        for meta in &files {
            let (path, encoding) = corpus::meta_fields(&std::fs::read(meta).unwrap());
            let stem = meta.to_string_lossy().replace(".meta.json", ".body");
            let Ok(body) = std::fs::read(&stem) else {
                continue;
            };
            compared += 1;
            if same_as_golden(&path, &body, encoding.as_deref()) != Ok(true) {
                mismatches += 1;
            }
        }
        println!("c2 response local samples: compared={compared} mismatches={mismatches}");
        assert!(compared > 0);
        assert_eq!(mismatches, 0);
    }
}
