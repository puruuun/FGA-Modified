#[cfg(test)]
mod checks {
    use fga_capture::{MAX_DECODED, MAX_OUTPUT, Refusal, parse_detailed};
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

    #[test]
    fn synthetic_worst_cases_stay_within_their_bounds() {
        if !enabled() {
            println!("measure: skipped, FGA_CAPTURE_MEASURE is not set");
            return;
        }
        let empty_rows = MAX_DECODED / 2;
        let cases: Vec<(&str, &str, Vec<u8>)> = vec![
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
        ];
        for (label, path, body) in cases {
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
}
