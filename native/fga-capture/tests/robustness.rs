#[cfg(test)]
#[path = "support/corpus.rs"]
mod corpus;

#[cfg(test)]
mod checks {
    use super::corpus;

    fn positions(len: usize) -> Vec<usize> {
        (0..16).map(|i| i * len / 16).collect()
    }

    #[test]
    fn truncated_and_flipped_bodies_do_not_panic() {
        let cases = corpus::load(&corpus::corpus_dir());
        let mut runs = 0usize;
        let mut bodies = 0usize;
        for case in cases
            .iter()
            .filter(|c| !c.body.is_empty() && c.body.len() < 64 * 1024)
        {
            bodies += 1;
            let path = if corpus::is_not_yet(&case.path) {
                "home/top"
            } else {
                case.path.as_str()
            };
            let whole =
                fga_capture::parse_detailed(path, &case.body, case.encoding.as_deref(), 8192);
            if whole.decoded_bytes > 256 * 1024 {
                continue;
            }
            for at in positions(case.body.len()) {
                let truncated = &case.body[..at];
                let _ = fga_capture::parse(path, truncated, case.encoding.as_deref());
                let mut flipped = case.body.clone();
                flipped[at] ^= 0xFF;
                let _ = fga_capture::parse(path, &flipped, case.encoding.as_deref());
                let _ = fga_capture::parse_detailed(path, &flipped, case.encoding.as_deref(), 3);
                runs += 3;
            }
        }
        println!("robustness: bodies={bodies} runs={runs}");
        assert!(bodies > 0);
    }
}
