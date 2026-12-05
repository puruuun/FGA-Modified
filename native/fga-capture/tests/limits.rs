#[cfg(test)]
mod checks {
    use fga_capture::{MAX_DECODED, MAX_NESTING, MAX_OUTPUT, Refusal, parse, parse_detailed};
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
}
