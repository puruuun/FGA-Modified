#[cfg(test)]
mod checks {
    use fga_capture::{Options, Parsed, Refusal, parse_with};

    fn run(path: &str, body: &[u8], encoding: Option<&str>, options: Options) -> (Parsed, Parsed) {
        let fast = parse_with(
            path,
            body,
            encoding,
            Options {
                exact: false,
                ..options
            },
        );
        let exact = parse_with(
            path,
            body,
            encoding,
            Options {
                exact: true,
                ..options
            },
        );
        (fast, exact)
    }

    fn read_size(read_size: usize) -> Options {
        Options {
            read_size,
            ..Options::default()
        }
    }

    fn assert_same(label: &str, fast: &Parsed, exact: &Parsed) {
        assert_eq!(fast.result, exact.result, "{label}: result");
        assert_eq!(fast.decoded_bytes, exact.decoded_bytes, "{label}: decoded");
        assert!(
            fast.held_peak <= exact.held_peak,
            "{label}: held_peak {} over {}",
            fast.held_peak,
            exact.held_peak
        );
    }

    fn edge_body(n: usize, spaces: usize, inner: &str, tail: usize) -> Vec<u8> {
        format!(
            r#"{{"cache":{{"updated":{{"otherUserGame":[{{"userId":"1","p":"{}","q":[{}{inner}}}]}},"deleted":{}null}}}}"#,
            "a".repeat(n),
            " ".repeat(spaces),
            " ".repeat(tail)
        )
        .into_bytes()
    }

    #[test]
    fn whitespace_after_an_open_bracket_keeps_the_exact_window() {
        for path in ["friend/top", "login/top"] {
            let (fast, exact) = run(
                path,
                &edge_body(16_190, 10, "1]", 16_365),
                None,
                read_size(8192),
            );
            assert_eq!(exact.result, Err(Refusal::MalformedJson), "{path} input A");
            assert_same(&format!("{path} input A"), &fast, &exact);
            let (fast, exact) = run(
                path,
                &edge_body(16_192, 3, "]", 16_363),
                None,
                read_size(8192),
            );
            assert!(exact.result.is_ok(), "{path} input B");
            assert_same(&format!("{path} input B"), &fast, &exact);
        }
    }

    #[test]
    fn whitespace_after_an_open_bracket_matches_the_exact_path_across_the_window_edge() {
        let mut outcomes = std::collections::BTreeMap::new();
        for path in ["friend/top", "login/top"] {
            for (form, spaces, inner) in [("A", 10, "1]"), ("B", 3, "]")] {
                for n in 16_190..16_240 {
                    for tail in 16_330..16_420 {
                        let body = edge_body(n, spaces, inner, tail);
                        let (fast, exact) = run(path, &body, None, read_size(8192));
                        assert_same(&format!("{path} {form} n {n} tail {tail}"), &fast, &exact);
                        *outcomes
                            .entry((path, form, exact.result.is_ok()))
                            .or_insert(0usize) += 1;
                    }
                }
            }
        }
        for path in ["friend/top", "login/top"] {
            for form in ["A", "B"] {
                for ok in [true, false] {
                    assert!(
                        outcomes.contains_key(&(path, form, ok)),
                        "the sweep missed the window edge: {outcomes:?}"
                    );
                }
            }
        }
    }

    #[test]
    fn whitespace_after_a_login_open_bracket_keeps_the_exact_window() {
        let mut outcomes = std::collections::BTreeSet::new();
        for spaces in 16_360..16_376 {
            let body = format!(
                r#"{{"response":[["{}",[          1]]],"cache":{}null}}"#,
                "a".repeat(16_233),
                " ".repeat(spaces)
            );
            let (fast, exact) = run("login/top", body.as_bytes(), None, read_size(8192));
            assert_same(&format!("login, {spaces} spaces"), &fast, &exact);
            outcomes.insert(format!("{:?}", exact.result.as_ref().map(|_| ())));
        }
        assert!(
            outcomes.len() >= 2,
            "the sweep missed the window edge: {outcomes:?}"
        );
    }

    const AFTER_OPEN: [&[u8]; 6] = [
        "\u{e9}".as_bytes(),
        "\u{d0c0}".as_bytes(),
        &[0xFF],
        &[0x80],
        &[0x01],
        &[0x1F],
    ];

    fn byte_after_open_body(
        first_at: usize,
        second_at: usize,
        byte: &[u8],
        second: bool,
    ) -> Vec<u8> {
        let head = br#"{"cache":{"updated":{"otherUserGame":[{"userId":"1","p":""#;
        let mut body = head.to_vec();
        let pad = first_at.saturating_sub(body.len() + 7);
        body.extend(std::iter::repeat_n(b'a', pad));
        body.extend_from_slice(br#"","q":["#);
        if !second {
            body.extend_from_slice(byte);
        }
        body.extend_from_slice(br#"1]}]},"deleted":"#);
        let spaces = second_at.saturating_sub(body.len());
        body.extend(std::iter::repeat_n(b' ', spaces));
        if second {
            body.push(b'[');
            body.extend_from_slice(byte);
            body.extend_from_slice(b"1]}}");
        } else {
            body.extend_from_slice(b"null}}");
        }
        body
    }

    #[test]
    fn a_non_ascii_or_control_byte_after_an_open_bracket_matches_the_exact_path_at_both_window_edges()
     {
        let mut runs = 0;
        for path in ["friend/top", "login/top"] {
            for byte in AFTER_OPEN {
                for at in 16_200..=16_460 {
                    let body = byte_after_open_body(at, 32_700, byte, false);
                    assert_eq!(body.get(at - 1), Some(&b'['), "{path} first edge {at}");
                    let (fast, exact) = run(path, &body, None, read_size(8192));
                    assert_same(&format!("{path} {byte:?} first edge {at}"), &fast, &exact);
                    runs += 1;
                }
                for at in 32_640..=32_900 {
                    let body = byte_after_open_body(16_000, at, byte, true);
                    assert_eq!(body.get(at), Some(&b'['), "{path} second edge {at}");
                    let (fast, exact) = run(path, &body, None, read_size(8192));
                    assert_same(&format!("{path} {byte:?} second edge {at}"), &fast, &exact);
                    runs += 1;
                }
            }
        }
        assert_eq!(runs, 2 * 6 * (261 + 261));
    }

    fn comma_after_bracket(tail: usize) -> Vec<u8> {
        format!(
            r#"{{"cache":{{"replaced":{{"tblFriend":[["{}",[,{}]}}}}"#,
            "a".repeat(16_216),
            "x".repeat(tail)
        )
        .into_bytes()
    }

    fn stored_then_broken(data: &[u8], keep: usize) -> Vec<u8> {
        let kept = &data[..keep.min(data.len())];
        let len = kept.len() as u16;
        let mut out = vec![0x00];
        out.extend_from_slice(&len.to_le_bytes());
        out.extend_from_slice(&(!len).to_le_bytes());
        out.extend_from_slice(kept);
        out.push(0x07);
        out.extend_from_slice(&[0u8; 16]);
        out
    }

    #[test]
    fn a_comma_after_an_open_bracket_reads_no_further_than_the_exact_path() {
        let body = comma_after_bracket(243);
        for path in ["friend/top", "login/top"] {
            for size in [64, 8192] {
                let (fast, exact) = run(path, &body, None, read_size(size));
                assert_eq!(exact.result, Err(Refusal::MalformedJson), "{path} {size}");
                assert_same(&format!("{path} identity, read size {size}"), &fast, &exact);
            }
        }
        let mut refusals = std::collections::BTreeSet::new();
        for keep in (16_300..16_400).step_by(4) {
            let payload = stored_then_broken(&body, keep);
            let (fast, exact) = run("friend/top", &payload, Some("deflate"), read_size(64));
            assert_same(&format!("deflate broken after {keep}"), &fast, &exact);
            refusals.insert(format!("{:?}", exact.result.as_ref().err()));
        }
        assert!(
            refusals.contains(&format!("{:?}", Some(Refusal::MalformedJson))),
            "{refusals:?}"
        );
    }

    #[test]
    fn a_comma_after_an_open_bracket_opens_no_frame() {
        for path in ["friend/top", "login/top"] {
            for depth in 1..=12 {
                let body = if path == "friend/top" {
                    format!(
                        r#"{{"cache":{{"replaced":{{"tblFriend":[{}"a",[,]{}]}}}}}}"#,
                        "[".repeat(depth),
                        "]".repeat(depth)
                    )
                } else {
                    format!(
                        r#"{{"response":[{}"a",[,]{}],"cache":{{}}}}"#,
                        "[".repeat(depth),
                        "]".repeat(depth)
                    )
                };
                let label = format!("{path} depth {depth}");
                let (fast, exact) = run(path, body.as_bytes(), None, read_size(8192));
                assert_eq!(exact.result, Err(Refusal::MalformedJson), "{label}");
                assert_same(&label, &fast, &exact);
                let limited = Options {
                    held_limit: exact.held_peak,
                    ..read_size(8192)
                };
                let (fast, exact) = run(path, body.as_bytes(), None, limited);
                assert_eq!(fast.result, exact.result, "{label}: at the exact held_peak");
            }
        }
    }
}
