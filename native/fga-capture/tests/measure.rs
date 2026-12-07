#[cfg(test)]
#[path = "support/corpus.rs"]
mod corpus;

#[cfg(test)]
mod checks {
    use super::corpus;
    use fga_capture::{MAX_DECODED, MAX_OUTPUT, Refusal, parse_detailed};
    use std::fmt::Write as _;
    use std::path::{Path, PathBuf};
    use std::time::Instant;

    fn enabled() -> bool {
        std::env::var_os("FGA_CAPTURE_MEASURE").is_some()
    }

    fn repeat_until(head: &str, item: &str, tail: &str, size: usize) -> Vec<u8> {
        let mut body = head.as_bytes().to_vec();
        let mut first = true;
        while body.len() + item.len() + 1 + tail.len() <= size {
            if !first {
                body.push(b',');
            }
            first = false;
            body.extend_from_slice(item.as_bytes());
        }
        body.extend_from_slice(tail.as_bytes());
        body
    }

    fn ids_until(size: usize) -> Vec<u8> {
        let mut body = br#"{"cache":{"replaced":{"userGame":["#.to_vec();
        let mut i = 0u64;
        loop {
            let row = format!(r#"{{"userId":"{i}"}}"#);
            if body.len() + row.len() + 8 > size {
                break;
            }
            if i > 0 {
                body.push(b',');
            }
            body.extend_from_slice(row.as_bytes());
            i += 1;
        }
        body.extend_from_slice(b"]}}}");
        body
    }

    fn spaced_key(run: usize, value: &str, response_to: usize) -> Vec<u8> {
        let mut body = br#"{"cache""#.to_vec();
        body.resize(body.len() + run, b' ');
        body.extend_from_slice(b":");
        body.extend_from_slice(value.as_bytes());
        if response_to > 0 {
            let rows = repeat_until(
                r#","response":["#,
                r#"{"":0}"#,
                "]",
                response_to - body.len() - 1,
            );
            body.extend_from_slice(&rows);
        }
        body.push(b'}');
        body
    }

    fn measure(label: &str, path: &str, body: &[u8]) -> (u64, usize, Result<usize, Refusal>) {
        let started = Instant::now();
        let parsed = parse_detailed(path, body, None, 8192);
        let result = parsed.result.as_ref().map(Vec::len).map_err(|e| *e);
        println!(
            "measure {label} {path}: decoded={} output={:?} held_peak={} took={:?}",
            parsed.decoded_bytes,
            result,
            parsed.held_peak,
            started.elapsed()
        );
        (parsed.decoded_bytes, parsed.held_peak, result)
    }

    fn worst_cases() -> Vec<(&'static str, &'static str, Vec<u8>)> {
        let empty_rows = MAX_DECODED / 2;
        vec![
            (
                "friend empty kept rows",
                "friend/top",
                repeat_until(
                    r#"{"cache":{"replaced":{"tblFriend":["#,
                    "[]",
                    "]}}}",
                    empty_rows,
                ),
            ),
            (
                "friend empty kept objects",
                "friend/top",
                repeat_until(
                    r#"{"cache":{"replaced":{"tblFriend":["#,
                    "{}",
                    "]}}}",
                    empty_rows,
                ),
            ),
            (
                "friend distinct ids",
                "friend/top",
                ids_until(MAX_DECODED / 2),
            ),
            (
                "friend validated rows",
                "friend/top",
                repeat_until(
                    r#"{"cache":{"deleted":{"tblFriend":["#,
                    "[]",
                    "]}}}",
                    MAX_DECODED,
                ),
            ),
            (
                "login empty response rows",
                "login/top",
                repeat_until(r#"{"response":["#, "[]", "]}", MAX_DECODED),
            ),
            (
                "login empty table rows",
                "login/top",
                repeat_until(
                    r#"{"cache":{"updated":{"userItem":["#,
                    "[]",
                    "]}}}",
                    empty_rows,
                ),
            ),
            (
                "login one-key objects",
                "login/top",
                repeat_until(r#"{"response":["#, r#"{"":0}"#, "]}", MAX_DECODED),
            ),
            (
                "login spaced cache key 16 MiB",
                "login/top",
                spaced_key(16 * 1024 * 1024, "1", 0),
            ),
            (
                "login spaced cache key near 32 MiB",
                "login/top",
                spaced_key(MAX_DECODED - 16, "1", 0),
            ),
            (
                "login spaced cache key near 32 MiB kept",
                "login/top",
                spaced_key(MAX_DECODED - 16, "{}", 0),
            ),
            (
                "login spaced cache key 16 MiB then response",
                "login/top",
                spaced_key(16 * 1024 * 1024, "1", MAX_DECODED),
            ),
        ]
    }

    #[test]
    fn synthetic_worst_cases_stay_within_their_bounds() {
        if !enabled() {
            println!("measure: skipped, FGA_CAPTURE_MEASURE is not set");
            return;
        }
        for (label, path, body) in worst_cases() {
            let (decoded, held, result) = measure(label, path, &body);
            let output = result.unwrap_or(0);
            assert!(decoded <= MAX_DECODED as u64);
            assert!(output <= MAX_OUTPUT);
            assert!(
                (held as u64) <= 3 * decoded + output as u64 + 2 * 1024 * 1024,
                "{label}: held {held} decoded {decoded} output {output}"
            );
            if label.starts_with("login spaced") {
                assert!(held < 2 * 1024 * 1024, "{label}: held {held}");
            }
        }
    }

    fn outcome(parsed: &fga_capture::Parsed, hash: bool) -> String {
        match &parsed.result {
            Ok(bytes) if hash => format!("ok {} {:016x}", bytes.len(), fnv(bytes)),
            Ok(bytes) => format!("ok {}", bytes.len()),
            Err(refusal) => format!("refused {}", refusal.code()),
        }
    }

    fn fnv(bytes: &[u8]) -> u64 {
        bytes.iter().fold(0xcbf2_9ce4_8422_2325u64, |h, &b| {
            (h ^ u64::from(b)).wrapping_mul(0x0000_0100_0000_01b3)
        })
    }

    fn sample_metas(dir: &Path, out: &mut Vec<PathBuf>) {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .collect();
        entries.sort();
        for path in entries {
            if path.is_dir() {
                sample_metas(&path, out);
            } else if path.to_string_lossy().ends_with(".meta.json") {
                out.push(path);
            }
        }
    }

    #[test]
    fn dump_results_for_comparison() {
        let Some(target) = std::env::var_os("FGA_CAPTURE_DUMP") else {
            println!("dump: skipped, FGA_CAPTURE_DUMP is not set");
            return;
        };
        let mut text = String::new();
        let cases = corpus::load(&corpus::corpus_dir());
        for size in [1, 2, 3, 7, 64, 8192] {
            for case in &cases {
                let parsed = parse_detailed(&case.path, &case.body, case.encoding.as_deref(), size);
                writeln!(
                    text,
                    "corpus\t{}\t{size}\t{}\t{}\t{}",
                    case.name,
                    outcome(&parsed, true),
                    parsed.decoded_bytes,
                    parsed.held_peak
                )
                .unwrap();
            }
        }
        if let Some(samples) = std::env::var_os("FGA_CAPTURE_SAMPLES") {
            let root = PathBuf::from(samples);
            let mut metas = Vec::new();
            sample_metas(&root, &mut metas);
            for meta in metas {
                let (path, encoding) = corpus::meta_fields(&std::fs::read(&meta).unwrap());
                let stem = meta
                    .to_string_lossy()
                    .trim_end_matches(".meta.json")
                    .to_owned();
                let body = std::fs::read(format!("{stem}.body")).unwrap();
                let parsed = parse_detailed(&path, &body, encoding.as_deref(), 8192);
                let relative = meta.strip_prefix(&root).unwrap().display().to_string();
                writeln!(
                    text,
                    "sample\t{relative}\t8192\t{}\t{}\t{}",
                    outcome(&parsed, false),
                    parsed.decoded_bytes,
                    parsed.held_peak
                )
                .unwrap();
            }
        }
        if enabled() {
            for (label, path, body) in worst_cases() {
                let parsed = parse_detailed(path, &body, None, 8192);
                writeln!(
                    text,
                    "worst\t{label}\t8192\t{}\t{}\t{}",
                    outcome(&parsed, true),
                    parsed.decoded_bytes,
                    parsed.held_peak
                )
                .unwrap();
            }
        }
        std::fs::write(target, text).unwrap();
    }
}
