#[cfg(test)]
mod checks {
    use fga_capture::{
        MAX_DECODED, MAX_NESTING, MAX_OUTPUT, MAX_STEPS, Options, Refusal, parse, parse_detailed,
        parse_with,
    };
    use flate2::Compression;
    use flate2::write::{DeflateEncoder, ZlibEncoder};
    use std::io::Write;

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

    fn gzip_of_size(inner: &[u8], size: usize) -> Vec<u8> {
        let base = gzip_named(inner, 0).len();
        let stream = gzip_named(inner, size - base);
        assert_eq!(stream.len(), size);
        stream
    }

    fn check(
        label: &str,
        payload: &[u8],
        encoding: Option<&str>,
        size: usize,
    ) -> Result<Vec<u8>, Refusal> {
        let parsed = parse_detailed("home/top", payload, encoding, 8192);
        println!(
            "{label}: size={size} result={:?} held={}",
            parsed.result.as_ref().map(Vec::len),
            parsed.held_peak
        );
        parsed.result
    }

    #[test]
    fn decoded_limit_holds_at_every_layer() {
        type Encode = fn(&[u8]) -> Vec<u8>;
        type Layer<'a> = (&'a str, Option<&'a str>, Encode, Result<Vec<u8>, Refusal>);
        let too_large = Err(Refusal::DecodedTooLarge);
        let raw_retry_fails = Err(Refusal::DecompressionFailed);
        let layers: [Layer; 6] = [
            ("identity", None, |b| b.to_vec(), too_large.clone()),
            (
                "identity-named",
                Some("identity"),
                |b| b.to_vec(),
                too_large.clone(),
            ),
            ("gzip", Some("gzip"), gzip, too_large.clone()),
            ("zlib", Some("zlib"), zlib, too_large.clone()),
            (
                "deflate-zlib",
                Some("deflate"),
                zlib,
                raw_retry_fails.clone(),
            ),
            (
                "deflate-raw",
                Some("deflate"),
                raw_deflate,
                too_large.clone(),
            ),
        ];
        for (label, encoding, encode, expected) in layers {
            let at = encode(&body_of(MAX_DECODED));
            assert!(
                check(label, &at, encoding, MAX_DECODED).is_ok(),
                "{label} at the limit"
            );
            let over = encode(&body_of(MAX_DECODED + 1));
            assert_eq!(
                check(label, &over, encoding, MAX_DECODED + 1),
                expected,
                "{label} one over"
            );
        }
    }

    #[test]
    fn decoded_limit_holds_at_an_inner_layer() {
        let small = body_of(64);
        for (label, encoding, expected) in [
            (
                "deflate-then-gzip",
                "gzip, deflate",
                Refusal::DecompressionFailed,
            ),
            ("gzip-then-gzip", "gzip, gzip", Refusal::DecodedTooLarge),
            ("zlib-then-gzip", "gzip, zlib", Refusal::DecodedTooLarge),
        ] {
            let wrap: fn(&[u8]) -> Vec<u8> = if encoding.ends_with("gzip") {
                gzip
            } else {
                zlib
            };
            let at = wrap(&gzip_of_size(&small, MAX_DECODED));
            assert!(
                check(label, &at, Some(encoding), MAX_DECODED).is_ok(),
                "{label} at the limit"
            );
            let over = wrap(&gzip_of_size(&small, MAX_DECODED + 1));
            assert_eq!(
                check(label, &over, Some(encoding), MAX_DECODED + 1),
                Err(expected),
                "{label} one over"
            );
        }
    }

    fn quotes_body(quotes: usize, pad: usize) -> Vec<u8> {
        let mut body = b"{\"p\":\"".to_vec();
        body.resize(body.len() + pad, b'y');
        body.extend_from_slice(b"\",\"cache\":{\"replaced\":{\"t\":[\"");
        for _ in 0..quotes {
            body.extend_from_slice(b"\\\"");
        }
        body.extend_from_slice(b"\"]}}}");
        body
    }

    #[test]
    fn output_limit_is_refused_and_memory_stays_near_it() {
        let size = |q, p| {
            parse("follower/list", &quotes_body(q, p), None)
                .unwrap()
                .len()
        };
        let constant = size(0, 0);
        assert_eq!(size(1, 0), constant + 6);
        assert_eq!(size(0, 1), constant + 1);
        let quotes = (MAX_OUTPUT - constant) / 6;
        let pad = MAX_OUTPUT - constant - quotes * 6;
        let at = parse_detailed("follower/list", &quotes_body(quotes, pad), None, 8192);
        let out_len = at.result.as_ref().map(Vec::len).unwrap();
        println!(
            "output at the limit: len={out_len} decoded={} held={}",
            at.decoded_bytes, at.held_peak
        );
        assert_eq!(out_len, MAX_OUTPUT);
        let over = parse_detailed("follower/list", &quotes_body(quotes, pad + 1), None, 8192);
        println!(
            "output one over: result={:?} decoded={} held={}",
            over.result.as_ref().map(Vec::len),
            over.decoded_bytes,
            over.held_peak
        );
        assert_eq!(over.result, Err(Refusal::OutputTooLarge));
        assert!(over.held_peak < MAX_OUTPUT, "held {}", over.held_peak);
        assert!(at.held_peak < 2 * MAX_OUTPUT, "held {}", at.held_peak);
    }

    fn nest(depth: usize, open: &str, close: &str) -> String {
        format!("{}{}", open.repeat(depth), close.repeat(depth))
    }

    #[test]
    fn nesting_boundaries() {
        let kept = |n: usize, o, c| {
            format!(
                "{{\"cache\":{{\"updated\":{{\"userItem\":[{}]}}}}}}",
                nest(n, o, c)
            )
        };
        let skipped = |n: usize, o, c| format!("{{\"unk\":[{}],\"cache\":{{}}}}", nest(n, o, c));
        let objects = |n: usize| {
            let mut s = String::from("{\"cache\":{\"updated\":{\"userItem\":[");
            s.push_str(&"{\"a\":".repeat(n));
            s.push('1');
            s.push_str(&"}".repeat(n));
            s.push_str("]}}}");
            s
        };
        let inner = MAX_NESTING - 4;
        for (label, ok, refused) in [
            (
                "kept arrays",
                kept(inner, "[", "]"),
                kept(inner + 1, "[", "]"),
            ),
            (
                "skipped arrays",
                skipped(MAX_NESTING - 2, "[", "]"),
                skipped(MAX_NESTING - 1, "[", "]"),
            ),
            ("kept objects", objects(inner), objects(inner + 1)),
        ] {
            assert!(
                parse("home/top", ok.as_bytes(), None).is_ok(),
                "{label} at the limit"
            );
            assert_eq!(
                parse("home/top", refused.as_bytes(), None),
                Err(Refusal::NestingTooDeep),
                "{label} one over"
            );
        }
        let deep = format!("{{\"a\":{}}}", nest(MAX_NESTING, "[", "]"));
        assert_eq!(
            parse("follower/list", deep.as_bytes(), None),
            Err(Refusal::NestingTooDeep)
        );
        let fine = format!("{{\"a\":{}}}", nest(MAX_NESTING - 1, "[", "]"));
        assert!(parse("follower/list", fine.as_bytes(), None).is_ok());
    }

    fn nested_gzip(data: &[u8], layers: usize) -> Vec<u8> {
        let mut payload = data.to_vec();
        for _ in 0..layers {
            payload = gzip(&payload);
        }
        payload
    }

    fn gzip_header(layers: usize) -> String {
        vec!["gzip"; layers].join(", ")
    }

    #[test]
    fn sixteen_nested_gzip_layers_decode_and_seventeen_are_refused() {
        let body = br#"{"cache":{"replaced":{"t":[1,2,3]}}}"#;
        let expected = parse("follower/list", body, None).unwrap();
        let sixteen = nested_gzip(body, MAX_STEPS);
        let header = gzip_header(MAX_STEPS);
        assert_eq!(
            parse("follower/list", &sixteen, Some(&header)).unwrap(),
            expected
        );
        let padded = format!("identity, ,{header},, identity");
        assert_eq!(
            parse("follower/list", &sixteen, Some(&padded)).unwrap(),
            expected
        );
        let seventeen = nested_gzip(body, MAX_STEPS + 1);
        let parsed = parse_detailed(
            "follower/list",
            &seventeen,
            Some(&gzip_header(MAX_STEPS + 1)),
            8192,
        );
        assert_eq!(parsed.result, Err(Refusal::TooManyEncodings));
        assert_eq!(parsed.held_peak, 0);
        assert_eq!(parsed.decoded_bytes, 0);
    }

    #[test]
    fn unsupported_tokens_count_toward_the_step_cap() {
        let body = br#"{"a":1}"#;
        let sixteen = nested_gzip(body, MAX_STEPS);
        let br_decoded_last = format!("br, {}", gzip_header(MAX_STEPS));
        let parsed = parse_detailed("home/top", &sixteen, Some(&br_decoded_last), 8192);
        assert_eq!(parsed.result, Err(Refusal::TooManyEncodings));
        assert_eq!(parsed.held_peak, 0);
        let br_decoded_first = format!("{}, br", gzip_header(MAX_STEPS + 1));
        let parsed = parse_detailed("home/top", &sixteen, Some(&br_decoded_first), 8192);
        assert_eq!(parsed.result, Err(Refusal::TooManyEncodings));
        assert_eq!(parsed.held_peak, 0);
        let fifteen = nested_gzip(body, MAX_STEPS - 1);
        let at_the_cap = format!("br, {}", gzip_header(MAX_STEPS - 1));
        assert_eq!(
            parse("home/top", &fifteen, Some(&at_the_cap)),
            Err(Refusal::UnsupportedEncoding)
        );
    }

    #[test]
    fn a_header_of_13107_tokens_returns_at_once_on_a_small_stack() {
        let header = vec!["gzip"; 13_107].join(",");
        let worker = std::thread::Builder::new()
            .stack_size(64 * 1024)
            .spawn(move || {
                let started = std::time::Instant::now();
                let parsed = parse_detailed("home/top", b"{}", Some(&header), 8192);
                (parsed.result, parsed.held_peak, started.elapsed())
            })
            .unwrap();
        let (result, held, took) = worker.join().unwrap();
        println!("13107 tokens: held={held} took={took:?}");
        assert_eq!(result, Err(Refusal::TooManyEncodings));
        assert_eq!(held, 0);
        assert!(took < std::time::Duration::from_secs(1));
    }

    fn limited(payload: &[u8], encoding: Option<&str>, held_limit: usize) -> fga_capture::Parsed {
        parse_with(
            "home/top",
            payload,
            encoding,
            Options {
                read_size: 8192,
                held_limit,
                ..Options::default()
            },
        )
    }

    fn assert_peak_is_the_limit(label: &str, payload: &[u8], encoding: Option<&str>) -> usize {
        let free = limited(payload, encoding, usize::MAX);
        let peak = free.held_peak;
        println!("{label}: held_peak={peak}");
        assert!(free.result.is_ok());
        assert_eq!(
            limited(payload, encoding, peak - 1).result,
            Err(Refusal::OutOfMemory)
        );
        assert!(limited(payload, encoding, peak).result.is_ok());
        peak
    }

    #[test]
    fn held_limit_refuses_the_tape_with_out_of_memory() {
        let mut body = br#"{"cache":{"updated":{"userGame":[{"name":""#.to_vec();
        body.resize(1024 * 1024, b'x');
        body.extend_from_slice(br#""}]}}}"#);
        let out = limited(&body, None, usize::MAX)
            .result
            .map(|o| o.len())
            .unwrap();
        let peak = assert_peak_is_the_limit("tape", &body, None);
        assert!(peak >= body.len() + out);
        assert_eq!(
            limited(&body, None, body.len() / 2).result,
            Err(Refusal::OutOfMemory)
        );
    }

    fn many_keys(count: usize) -> String {
        let mut body = String::from(r#"{"cache":{"updated":{"#);
        for i in 0..count {
            if i > 0 {
                body.push(',');
            }
            body.push_str(&format!(r#""k{i}":{i}"#));
        }
        body.push_str("}}}");
        body
    }

    #[test]
    fn held_limit_refuses_the_key_index_with_out_of_memory() {
        let body = many_keys(20_000);
        let peak = assert_peak_is_the_limit("index", body.as_bytes(), None);
        assert!(peak >= body.len() + 20_000 * 4);
    }

    #[test]
    fn held_limit_refuses_the_decoders_with_out_of_memory() {
        let body = br#"{"a":1}"#;
        let payload = nested_gzip(body, 2);
        let peak = assert_peak_is_the_limit("decoders", &payload, Some("gzip, gzip"));
        let identity = limited(body, None, usize::MAX).held_peak;
        let tape_step = 64 * 1024;
        let text_buffer = 8192 + 4;
        assert!(identity >= tape_step + text_buffer);
        let window = 32 * 1024;
        let fast_tables = 3 * 1024 * 2;
        let input = 8192;
        assert_eq!(peak - identity, 2 * (window + fast_tables + input));
        assert_eq!(
            limited(&payload, Some("gzip, gzip"), 16 * 1024).result,
            Err(Refusal::OutOfMemory)
        );
        assert_eq!(
            limited(&payload, Some("br, gzip, gzip"), 16 * 1024).result,
            Err(Refusal::OutOfMemory)
        );
        assert_eq!(limited(body, None, 0).result, Err(Refusal::OutOfMemory));
    }

    #[test]
    fn held_limit_refuses_the_output_with_out_of_memory() {
        let mut body = String::from(r#"{"cache":{"updated":{"userSvt":["#);
        for i in 0..20_000 {
            if i > 0 {
                body.push(',');
            }
            body.push_str(&format!(r#"{{"id":{i}}}"#));
        }
        body.push_str("]}}}");
        let free = limited(body.as_bytes(), None, usize::MAX);
        let out = free.result.as_ref().map(Vec::len).unwrap();
        println!("output: out={out} held_peak={}", free.held_peak);
        assert!(free.held_peak >= body.len() + out);
        assert_peak_is_the_limit("output", body.as_bytes(), None);
    }
}
