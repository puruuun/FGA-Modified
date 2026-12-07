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

    fn friend_input_a() -> Vec<u8> {
        format!(
            r#"{{"cache":{{"replaced":{{"tblFriend":[["{}",[          1]]}},"deleted":{}null}}}}"#,
            "a".repeat(16_211),
            " ".repeat(16_365)
        )
        .into_bytes()
    }

    fn friend_input_b() -> Vec<u8> {
        format!(
            r#"{{"cache":{{"replaced":{{"tblFriend":[["{}",[   ]]]}},"deleted":{}null}}}}"#,
            "a".repeat(16_216),
            " ".repeat(16_365)
        )
        .into_bytes()
    }

    #[test]
    fn whitespace_after_a_friend_open_bracket_keeps_the_exact_window() {
        let (fast, exact) = run("friend/top", &friend_input_a(), None, read_size(8192));
        assert_eq!(exact.result, Err(Refusal::MalformedJson));
        assert_same("friend input A", &fast, &exact);
        let (fast, exact) = run("friend/top", &friend_input_b(), None, read_size(8192));
        assert!(exact.result.is_ok());
        assert_same("friend input B", &fast, &exact);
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
        let (fast, exact) = run("friend/top", &body, None, read_size(64));
        assert_eq!(exact.result, Err(Refusal::MalformedJson));
        assert_same("identity, read size 64", &fast, &exact);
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
            for depth in 1..12 {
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
