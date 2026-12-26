#[cfg(test)]
#[path = "support/corpus.rs"]
mod corpus;

#[cfg(test)]
mod checks {
    use super::corpus;
    use fga_capture::{
        MAX_DECODED, MAX_NESTING, MAX_OUTPUT, MAX_STEPS, Options, Parsed, Refusal, parse,
        parse_detailed, parse_with,
    };
    use flate2::Compression;
    use flate2::write::{DeflateEncoder, ZlibEncoder};
    use std::io::Write;

    const LOGIN: &str = "login/top";
    const FRIEND: &str = "friend/top";
    const PATHS: [&str; 2] = [LOGIN, FRIEND];
    const READ: usize = 8192;

    fn body_of(size: usize) -> Vec<u8> {
        let mut body = b"{\"a\":\"".to_vec();
        body.resize(size - 2, b'x');
        body.extend_from_slice(b"\"}");
        body
    }

    fn raw_deflate(data: &[u8]) -> Vec<u8> {
        let mut e = DeflateEncoder::new(Vec::new(), Compression::default());
        e.write_all(data).unwrap();
        e.finish().unwrap()
    }

    fn zlib(data: &[u8]) -> Vec<u8> {
        let mut e = ZlibEncoder::new(Vec::new(), Compression::default());
        e.write_all(data).unwrap();
        e.finish().unwrap()
    }

    fn gzip_named(data: &[u8], name_len: usize) -> Vec<u8> {
        let mut out = vec![0x1f, 0x8b, 8, 8, 0, 0, 0, 0, 0, 0xff];
        out.resize(out.len() + name_len, b'n');
        out.push(0);
        out.extend_from_slice(&raw_deflate(data));
        let mut crc = flate2::Crc::new();
        crc.update(data);
        out.extend_from_slice(&crc.sum().to_le_bytes());
        out.extend_from_slice(&(data.len() as u32).to_le_bytes());
        out
    }

    fn gzip(data: &[u8]) -> Vec<u8> {
        gzip_named(data, 1)
    }

    fn run(path: &str, payload: &[u8], encoding: Option<&str>) -> Parsed {
        parse_detailed(path, payload, encoding, READ)
    }

    #[test]
    fn decoded_limit_holds_on_both_streaming_paths() {
        type Encode = fn(&[u8]) -> Vec<u8>;
        let layers: [(&str, Option<&str>, Encode); 4] = [
            ("identity", None, |b| b.to_vec()),
            ("gzip", Some("gzip"), gzip),
            ("deflate-zlib", Some("deflate"), zlib),
            ("deflate-raw", Some("deflate"), raw_deflate),
        ];
        let at = body_of(MAX_DECODED);
        let over = body_of(MAX_DECODED + 1);
        for path in PATHS {
            for (label, encoding, encode) in layers {
                let ok = run(path, &encode(&at), encoding);
                println!(
                    "{path} {label} at the limit: decoded={} held={}",
                    ok.decoded_bytes, ok.held_peak
                );
                assert!(ok.result.is_ok(), "{path} {label} at the limit");
                assert_eq!(ok.decoded_bytes, MAX_DECODED as u64);
                let refused = run(path, &encode(&over), encoding);
                assert_eq!(
                    refused.result,
                    Err(Refusal::DecodedTooLarge),
                    "{path} {label} one over"
                );
            }
        }
    }

    #[test]
    fn decoded_limit_counts_only_the_top_layer() {
        let small = br#"{"cache":{"replaced":{"userGame":[{"userId":"1"}]}}}"#;
        let inner = gzip_named(small, MAX_DECODED + 1);
        assert!(inner.len() > MAX_DECODED);
        let payload = gzip(&inner);
        for path in PATHS {
            let parsed = run(path, &payload, Some("gzip, gzip"));
            assert_eq!(
                parsed.result,
                parse(path, small, None),
                "{path} inner layer over the limit"
            );
            assert_eq!(parsed.decoded_bytes, small.len() as u64);
        }
        assert_eq!(
            parse("home/top", &payload, Some("gzip, gzip")),
            Err(Refusal::DecodedTooLarge)
        );
    }

    fn quotes(count: usize) -> Vec<u8> {
        let mut out = Vec::with_capacity(count * 2);
        for _ in 0..count {
            out.extend_from_slice(b"\\\"");
        }
        out
    }

    fn friend_output_body(q: usize, pad: usize) -> Vec<u8> {
        let mut body = br#"{"cache":{"replaced":{"tblFriend":[""#.to_vec();
        body.extend_from_slice(&quotes(q));
        body.extend_from_slice(br#""]},"updated":{"otherUserGame":[""#);
        body.resize(body.len() + pad, b'y');
        body.extend_from_slice(br#""]}}}"#);
        body
    }

    fn login_output_body(q: usize, pad: usize) -> Vec<u8> {
        let mut body = br#"{"response":[""#.to_vec();
        body.resize(body.len() + pad, b'y');
        body.extend_from_slice(br#""],"cache":{"replaced":{"userGame":[""#);
        body.extend_from_slice(&quotes(q));
        body.extend_from_slice(br#""]}}}"#);
        body
    }

    #[test]
    fn output_limit_holds_on_both_streaming_paths() {
        type Body = fn(usize, usize) -> Vec<u8>;
        let bodies: [(&str, Body); 2] = [(FRIEND, friend_output_body), (LOGIN, login_output_body)];
        for (path, body) in bodies {
            let size = |q, p| parse(path, &body(q, p), None).unwrap().len();
            let constant = size(0, 0);
            assert_eq!(size(1, 0), constant + 6, "{path}");
            assert_eq!(size(0, 1), constant + 1, "{path}");
            let q = (MAX_OUTPUT - constant) / 6;
            let pad = MAX_OUTPUT - constant - q * 6;
            let at = run(path, &body(q, pad), None);
            let len = at.result.as_ref().map(Vec::len).unwrap();
            println!(
                "{path} output at the limit: len={len} decoded={} held={}",
                at.decoded_bytes, at.held_peak
            );
            assert_eq!(len, MAX_OUTPUT);
            assert!(at.decoded_bytes <= MAX_DECODED as u64);
            let over = run(path, &body(q, pad + 1), None);
            println!(
                "{path} output one over: decoded={} held={}",
                over.decoded_bytes, over.held_peak
            );
            assert_eq!(over.result, Err(Refusal::OutputTooLarge));
            assert!(
                over.held_peak < MAX_OUTPUT,
                "{path} held {}",
                over.held_peak
            );
            assert!(
                at.held_peak < 2 * MAX_OUTPUT,
                "{path} held {}",
                at.held_peak
            );
        }
    }

    fn nest(depth: usize) -> String {
        format!("{}{}", "[".repeat(depth), "]".repeat(depth))
    }

    #[test]
    fn nesting_boundaries_follow_the_path_depth_of_each_tree() {
        type Text = fn(usize) -> String;
        let cases: [(&str, &str, usize, Text); 7] = [
            (LOGIN, "response", 0, |n| {
                format!(r#"{{"response":{}}}"#, nest(n))
            }),
            (LOGIN, "serverTime", 1, |n| {
                format!(r#"{{"cache":{{"serverTime":{}}}}}"#, nest(n))
            }),
            (LOGIN, "table", 3, |n| {
                format!(r#"{{"cache":{{"updated":{{"userItem":{}}}}}}}"#, nest(n))
            }),
            (LOGIN, "discarded row", 4, |n| {
                format!(
                    r#"{{"cache":{{"updated":{{"otherUserGame":[{}]}}}}}}"#,
                    nest(n)
                )
            }),
            (FRIEND, "kept row", 3, |n| {
                format!(
                    r#"{{"cache":{{"replaced":{{"tblFriend":[{}]}}}}}}"#,
                    nest(n)
                )
            }),
            (FRIEND, "validated row", 3, |n| {
                format!(r#"{{"cache":{{"deleted":{{"tblFriend":[{}]}}}}}}"#, nest(n))
            }),
            (FRIEND, "own row", 3, |n| {
                format!(r#"{{"cache":{{"replaced":{{"userGame":[{}]}}}}}}"#, nest(n))
            }),
        ];
        for (path, label, depth, text) in cases {
            let last = MAX_NESTING - 1 - depth;
            assert!(
                parse(path, text(last).as_bytes(), None).is_ok(),
                "{path} {label} at {last}"
            );
            assert_eq!(
                parse(path, text(last + 1).as_bytes(), None),
                Err(Refusal::NestingTooDeep),
                "{path} {label} at {}",
                last + 1
            );
        }
        for path in PATHS {
            let deep = format!(
                r#"{{"unk":{},"cache":{{"replaced":{{"userGame":[]}}}}}}"#,
                nest(200_000)
            );
            assert!(parse(path, deep.as_bytes(), None).is_ok(), "{path} skipped");
        }
    }

    fn nested_gzip(data: &[u8], layers: usize) -> Vec<u8> {
        let mut payload = data.to_vec();
        for _ in 0..layers {
            payload = gzip(&payload);
        }
        payload
    }

    #[test]
    fn sixteen_encodings_decode_and_seventeen_are_refused_on_both_paths() {
        let body = br#"{"cache":{"replaced":{"userGame":[{"userId":"1"}],"tblFriend":[1]}}}"#;
        for path in PATHS {
            let expected = parse(path, body, None).unwrap();
            let header = ["gzip"; MAX_STEPS].join(", ");
            assert_eq!(
                parse(path, &nested_gzip(body, MAX_STEPS), Some(&header)).unwrap(),
                expected,
                "{path}"
            );
            let header = ["gzip"; MAX_STEPS + 1].join(", ");
            let parsed = run(path, &nested_gzip(body, MAX_STEPS + 1), Some(&header));
            assert_eq!(parsed.result, Err(Refusal::TooManyEncodings), "{path}");
            assert_eq!(parsed.held_peak, 0);
        }
    }

    fn limited(path: &str, payload: &[u8], encoding: Option<&str>, held_limit: usize) -> Parsed {
        parse_with(
            path,
            payload,
            encoding,
            Options {
                read_size: READ,
                held_limit,
                ..Options::default()
            },
        )
    }

    fn peak(path: &str, payload: &[u8], encoding: Option<&str>) -> usize {
        let parsed = limited(path, payload, encoding, usize::MAX);
        assert!(parsed.result.is_ok(), "{path}");
        parsed.held_peak
    }

    fn assert_peak_is_the_limit(label: &str, path: &str, payload: &[u8], encoding: Option<&str>) {
        let held = peak(path, payload, encoding);
        println!("{label} {path}: held_peak={held}");
        assert_eq!(
            limited(path, payload, encoding, held - 1).result,
            Err(Refusal::OutOfMemory),
            "{label} {path}"
        );
        assert!(limited(path, payload, encoding, held).result.is_ok());
    }

    fn rows_body(count: usize) -> String {
        let mut body = String::from(
            r#"{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userGame":["#,
        );
        for i in 0..count {
            if i > 0 {
                body.push(',');
            }
            body.push_str(&format!(r#"{{"userId":"{i}","n":[{i},{{"a":"{i}"}}]}}"#));
        }
        body.push_str(r#"],"tblFriend":["#);
        for i in 0..count {
            if i > 0 {
                body.push(',');
            }
            body.push_str(&format!(r#"{{"friendId":{i}}}"#));
        }
        body.push_str("]}}}");
        body
    }

    #[test]
    fn held_limit_refuses_the_streaming_paths_with_out_of_memory() {
        let body = rows_body(5_000);
        for path in PATHS {
            assert_peak_is_the_limit("rows", path, body.as_bytes(), None);
            assert_peak_is_the_limit("rows gzip", path, &gzip(body.as_bytes()), Some("gzip"));
            assert_peak_is_the_limit(
                "rows deflate",
                path,
                &raw_deflate(body.as_bytes()),
                Some("deflate"),
            );
            assert_eq!(
                limited(path, b"{}", None, 0).result,
                Err(Refusal::OutOfMemory)
            );
        }
    }

    #[test]
    fn the_login_guard_buffers_are_on_the_budget() {
        let login = peak(LOGIN, b"{}", None);
        let friend = peak(FRIEND, b"{}", None);
        assert_eq!(parse(LOGIN, b"{}", None), parse(FRIEND, b"{}", None));
        assert_eq!(login - friend, 16384 + 17408);
    }

    #[test]
    fn a_large_login_key_respects_the_memory_budget() {
        let plain = peak(LOGIN, br#"{"cache":{}}"#, None);
        for value in ["{}", "1"] {
            let compact = format!(r#"{{"cache":{value}}}"#);
            let fits = format!(r#"{{"cache"{}:{value}}}"#, " ".repeat(10_000));
            assert_eq!(
                parse(LOGIN, fits.as_bytes(), None),
                parse(LOGIN, compact.as_bytes(), None)
            );
            let held = peak(LOGIN, fits.as_bytes(), None);
            println!("held key: plain={plain} fits={held} value={value}");
            assert!(held - plain >= 10_000);
            for run in [17_500, 1_100_000] {
                let long = format!(r#"{{"cache"{}:{value}}}"#, " ".repeat(run));
                let parsed = limited(LOGIN, long.as_bytes(), None, usize::MAX);
                println!("held key: run={run} held_peak={}", parsed.held_peak);
                assert_eq!(parsed.result, parse(LOGIN, compact.as_bytes(), None));
                let limit = plain + 2 * run + 32768;
                assert!(
                    parsed.held_peak <= limit,
                    "login stream memory assertion failed for spaces={run}, value={value}. Peak {} bytes exceeds the limit of {limit} bytes",
                    parsed.held_peak
                );
                let small = limited(LOGIN, long.as_bytes(), None, plain);
                assert_eq!(small.result.err(), Some(Refusal::OutOfMemory));
                assert!(small.held_peak <= plain);
                assert_eq!(
                    parse(LOGIN, long.as_bytes(), None),
                    parse(LOGIN, compact.as_bytes(), None)
                );
            }
        }
    }

    #[test]
    fn the_input_stack_is_released_before_the_output() {
        let mut rows = br#"{"cache":{"replaced":{"tblFriend":["#.to_vec();
        for i in 0..50_000 {
            if i > 0 {
                rows.push(b',');
            }
            rows.extend_from_slice(b"[]");
        }
        rows.extend_from_slice(b"]}}}");
        let mut response = br#"{"response":["#.to_vec();
        for i in 0..50_000 {
            if i > 0 {
                response.push(b',');
            }
            response.extend_from_slice(br#"{"":0}"#);
        }
        response.extend_from_slice(b"]}");
        for (path, body) in [(FRIEND, &rows), (LOGIN, &response)] {
            let identity = peak(path, body, None);
            let gzipped = peak(path, &gzip(body), Some("gzip"));
            let twice = peak(path, &gzip(&gzip(body)), Some("gzip, gzip"));
            println!("released {path}: identity={identity} gzip={gzipped} twice={twice}");
            assert_eq!(identity, gzipped, "{path}");
            assert_eq!(identity, twice, "{path}");
        }
    }

    #[test]
    fn the_skip_stack_is_on_the_budget() {
        let body = |depth: usize| format!(r#"{{"unk":{},"cache":{{}}}}"#, nest(depth));
        for path in PATHS {
            let small = peak(path, body(64 * 100).as_bytes(), None);
            let large = peak(path, body(64 * 200).as_bytes(), None);
            assert_eq!(large - small, 128 * 8, "{path}");
        }
    }

    #[test]
    fn tree_frames_are_on_the_budget() {
        let body = |depth: usize| {
            format!(
                r#"{{"cache":{{"deleted":{{"tblFriend":[{}]}}}}}}"#,
                nest(depth)
            )
        };
        let shallow = peak(FRIEND, body(10).as_bytes(), None);
        let deep = peak(FRIEND, body(300).as_bytes(), None);
        println!("frames: shallow={shallow} deep={deep}");
        assert!(deep - shallow >= 290 * 16);
    }

    #[test]
    fn stream_decoders_are_on_the_budget() {
        let body = br#"{"cache":{"replaced":{"userGame":[{"userId":"1"}]}}}"#;
        let window = 32 * 1024;
        let fast_tables = 3 * 1024 * 2;
        let input = 512;
        let layer = window + fast_tables + input;
        let probe = 8192;
        for path in PATHS {
            let identity = peak(path, body, None);
            assert_eq!(peak(path, &gzip(body), Some("gzip")) - identity, layer);
            assert_eq!(peak(path, &zlib(body), Some("zlib")) - identity, layer);
            assert_eq!(
                peak(path, &raw_deflate(body), Some("deflate")) - identity,
                layer + probe
            );
            assert_eq!(
                peak(path, &nested_gzip(body, 2), Some("gzip, gzip")) - identity,
                2 * layer
            );
        }
    }

    fn positions(len: usize) -> Vec<usize> {
        (0..8).map(|i| i * len / 8).collect()
    }

    #[test]
    fn every_corpus_body_through_both_streaming_paths_does_not_panic() {
        let cases = corpus::load(&corpus::corpus_dir());
        let mut runs = 0usize;
        for case in cases.iter().filter(|c| {
            !c.body.is_empty() && c.body.len() < 4 * 1024 && !c.name.starts_with("limit-")
        }) {
            for path in PATHS {
                let whole = run(path, &case.body, case.encoding.as_deref());
                if whole.decoded_bytes > 64 * 1024 {
                    continue;
                }
                for at in positions(case.body.len()) {
                    let _ = parse(path, &case.body[..at], case.encoding.as_deref());
                    let mut flipped = case.body.clone();
                    flipped[at] ^= 0x5A;
                    let _ = parse(path, &flipped, case.encoding.as_deref());
                    runs += 2;
                }
            }
        }
        println!("streaming robustness: runs={runs}");
        assert!(runs > 0);
    }
}
