#[cfg(test)]
#[path = "support/c2.rs"]
mod c2;

#[cfg(test)]
mod checks {
    use super::c2;
    use fga_capture::state::{ReadOptions, ReadState, read_state_with, takes_fast_path};
    use std::path::{Path, PathBuf};

    fn both(bytes: &[u8]) -> (ReadState, ReadState) {
        let fast = read_state_with(bytes, ReadOptions::default());
        let exact = read_state_with(
            bytes,
            ReadOptions {
                exact: true,
                ..ReadOptions::default()
            },
        );
        (fast, exact)
    }

    fn state_files(dir: &Path, out: &mut Vec<PathBuf>) {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .collect();
        entries.sort();
        for path in entries {
            if path.is_dir() {
                state_files(&path, out);
            } else {
                let name = path.file_name().unwrap().to_string_lossy().into_owned();
                if name == "account-state.json"
                    || name.ends_with(".prev.json")
                    || name.ends_with(".next.json")
                {
                    out.push(path);
                }
            }
        }
    }

    #[test]
    fn both_read_paths_agree_on_every_committed_state_file() {
        let mut files = Vec::new();
        state_files(&c2::c2_dir(), &mut files);
        let mut fast = 0usize;
        for file in &files {
            let bytes = std::fs::read(file).unwrap();
            fast += usize::from(takes_fast_path(&bytes));
            let (a, b) = both(&bytes);
            assert_eq!(a, b, "{}", file.display());
        }
        println!("c2 read paths: files={} fast={fast}", files.len());
        assert!(files.len() > 250);
        assert!(fast > 200);
    }

    const BASE: &str = r#"{"tables":{"userGame":[{"userId":"7001","name":"A\"b\\c\n\u001f\t/é😀","lv":5,"x":null,"y":true,"z":-1.5e3}],"userItem":[{"userId":"7001","itemId":1,"num":2},{"userId":"7001","itemId":2,"num":3,"deep":[[{"a":{"b":[]}}],{}]}],"userFollower":[{"a":1}],"weird":[abc,"",{"":""}]},"loginResponse":[{"nid":"login","resCode":"00"}],"serverTime":"1800000000","snapshotTime":1,"lastUpdateTime":"2"}"#;

    const ODD: [&str; 14] = [
        r#"{"tables":{"userGame":[{"userId":"1","userId":"2"}]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{"userGame":[{"a":1}]},"tables":{"userItem":[]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{ "tables":{},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{"a":["\/"]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{"a":["\u0041"]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{"a":["\u001F"]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{"a":["\ud800"]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{"a":[1]},"loginResponse":null,"serverTime":null,"snapshotTime":"1","lastUpdateTime":2}"#,
        r#"{"tables":{"a":[1]},"loginResponse":[],"snapshotTime":"1","lastUpdateTime":2}"#,
        r#"{"tables":{"a":[1]},"loginResponse":[],"snapshotTime":1}"#,
        r#"{"tables":{"a":{}},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{"userFollower":{}},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"extra":1,"tables":{},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#,
        r#"{"tables":{},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2} "#,
    ];

    #[test]
    fn both_read_paths_agree_on_odd_inputs_and_the_odd_ones_leave_the_fast_path() {
        assert!(takes_fast_path(BASE.as_bytes()));
        let (a, b) = both(BASE.as_bytes());
        assert!(matches!(a, ReadState::Loaded(_)));
        assert_eq!(a, b);
        for (i, text) in ODD.iter().enumerate() {
            let (a, b) = both(text.as_bytes());
            assert_eq!(a, b, "odd input {i}");
        }
        for i in [0, 1, 2, 3, 4, 5, 6, 13] {
            assert!(
                !takes_fast_path(ODD[i].as_bytes()),
                "odd input {i} took the fast path"
            );
        }
        let mut deep = String::from(r#"{"tables":{"a":["#);
        for _ in 0..350 {
            deep.push('[');
        }
        for _ in 0..350 {
            deep.push(']');
        }
        deep.push_str(r#"]},"loginResponse":[],"snapshotTime":1,"lastUpdateTime":2}"#);
        assert!(!takes_fast_path(deep.as_bytes()));
        let (a, b) = both(deep.as_bytes());
        assert_eq!(a, b);
        let mut invalid = BASE.as_bytes().to_vec();
        let at = BASE.find('é').unwrap();
        invalid[at] = 0xFF;
        assert!(!takes_fast_path(&invalid));
        let (a, b) = both(&invalid);
        assert_eq!(a, b);
    }

    struct Rng(u64);

    impl Rng {
        fn next(&mut self) -> u64 {
            self.0 ^= self.0 << 13;
            self.0 ^= self.0 >> 7;
            self.0 ^= self.0 << 17;
            self.0
        }

        fn below(&mut self, n: usize) -> usize {
            (self.next() % n as u64) as usize
        }
    }

    #[test]
    fn both_read_paths_agree_on_single_byte_mutations() {
        const BYTES: [u8; 24] = [
            b'"', b'\\', b'{', b'}', b'[', b']', b',', b':', b' ', b'\n', b'u', b'0', b'a', b'/',
            0x1f, 0x7f, 0xc3, 0xed, 0xff, b'n', b'l', b'1', b'e', b'-',
        ];
        let base = BASE.as_bytes();
        let mut rng = Rng(0x9E37_79B9_7F4A_7C15);
        let mut fast = 0usize;
        let mut loaded = 0usize;
        for round in 0..20_000 {
            let mut bytes = base.to_vec();
            let at = rng.below(bytes.len());
            let byte = BYTES[rng.below(BYTES.len())];
            match rng.below(3) {
                0 => bytes[at] = byte,
                1 => bytes.insert(at, byte),
                _ => {
                    bytes.remove(at);
                }
            }
            fast += usize::from(takes_fast_path(&bytes));
            let (a, b) = both(&bytes);
            loaded += usize::from(matches!(a, ReadState::Loaded(_)));
            assert_eq!(a, b, "round {round}: {}", String::from_utf8_lossy(&bytes));
        }
        println!("c2 read path mutations: rounds=20000 fast={fast} loaded={loaded}");
        assert!(fast > 1000);
        assert!(loaded > 1000);
    }
}
