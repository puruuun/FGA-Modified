#[cfg(test)]
#[path = "support/corpus.rs"]
mod corpus;

#[cfg(test)]
mod checks {
    use super::corpus;

    #[test]
    fn corpus_matches_the_kotlin_goldens() {
        let dir = corpus::corpus_dir();
        let cases = corpus::load(&dir);
        let tally = corpus::run(&cases, fga_capture::DEFAULT_READ_SIZE);
        println!(
            "corpus: cases={} compared={} mismatches={}",
            cases.len(),
            tally.compared,
            tally.mismatches.len()
        );
        for name in &tally.mismatches {
            println!("mismatch: {name}");
        }
        assert_eq!(tally.compared, cases.len());
        assert!(
            tally.mismatches.is_empty(),
            "{} mismatches",
            tally.mismatches.len()
        );
    }

    #[test]
    fn view_table_matches_the_kotlin_table() {
        let on_disk = std::fs::read(corpus::corpus_dir().join("view-table.json")).unwrap();
        assert_eq!(corpus::view_table_json(), on_disk);
    }

    #[test]
    fn read_size_does_not_change_any_result() {
        let cases = corpus::load(&corpus::corpus_dir());
        for size in [1, 2, 3, 7, 64, 8192] {
            let tally = corpus::run(&cases, size);
            println!(
                "read size {size}: compared={} mismatches={}",
                tally.compared,
                tally.mismatches.len()
            );
            for name in &tally.mismatches {
                println!("mismatch at {size}: {name}");
            }
            assert!(tally.mismatches.is_empty(), "read size {size}");
        }
    }

    #[test]
    fn the_exact_path_matches_the_kotlin_goldens_at_every_read_size() {
        let cases = corpus::load(&corpus::corpus_dir());
        for read_size in [1, 2, 3, 7, 64, 8192] {
            let options = fga_capture::Options {
                read_size,
                exact: true,
                ..fga_capture::Options::default()
            };
            let tally = corpus::run_with(&cases, options);
            for name in &tally.mismatches {
                println!("exact mismatch at {read_size}: {name}");
            }
            assert_eq!(tally.compared, cases.len());
            assert!(tally.mismatches.is_empty(), "exact, read size {read_size}");
        }
    }
}
