#[cfg(test)]
#[path = "support/corpus.rs"]
mod corpus;

#[cfg(test)]
mod checks {
    use super::corpus;
    use fga_capture::{Options, Parsed, Refusal, parse_with};
    use flate2::Compression;
    use flate2::write::{DeflateEncoder, GzEncoder, ZlibEncoder};
    use std::collections::BTreeMap;
    use std::io::{Read, Write};

    const SEEDS: [u64; 2] = [0x5EED_0C13_0001, 0x0879_C0DE_7A11];
    const PER_GROUP: usize = 5_000;
    const READ_SIZES: [usize; 11] = [1, 2, 3, 7, 64, 511, 512, 513, 4096, 8192, 8193];

    struct Rng(u64);

    impl Rng {
        fn next(&mut self) -> u64 {
            self.0 ^= self.0 >> 12;
            self.0 ^= self.0 << 25;
            self.0 ^= self.0 >> 27;
            self.0.wrapping_mul(0x2545_F491_4F6C_DD1D)
        }

        fn below(&mut self, n: usize) -> usize {
            (self.next() % n.max(1) as u64) as usize
        }

        fn chance(&mut self, percent: u64) -> bool {
            self.next() % 100 < percent
        }

        fn pick<'a, T>(&mut self, items: &'a [T]) -> &'a T {
            &items[self.below(items.len())]
        }
    }

    #[derive(Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Debug)]
    enum Group {
        Tree,
        Login,
        Friend,
    }

    fn group_of(path: &str) -> Group {
        match path {
            "login/top" => Group::Login,
            "friend/top" => Group::Friend,
            _ => Group::Tree,
        }
    }

    const KEYS: [&str; 22] = [
        "userId",
        "id",
        "svtId",
        "lv",
        "exp",
        "name",
        "num",
        "itemId",
        "status",
        "friendId",
        "createdAt",
        "skillLv1",
        "skillLv2",
        "skillLv3",
        "limitCount",
        "treasureDeviceLv1",
        "hp",
        "atk",
        "updatedAt",
        "userSvtLeaderHash",
        "equipTarget1",
        "appendPassiveSkill",
    ];

    const ODD_KEYS: [&str; 6] = [
        "us\\u0065rId",
        "\\u0069d",
        "na\\u006de",
        "\u{c774}\u{b984}",
        "k\\\"ey",
        "",
    ];

    const PIECES: [&[u8]; 20] = [
        b"abc",
        b"Probe",
        b"7001",
        b"\\n",
        b"\\\"",
        b"\\\\",
        b"\\/",
        b"\\u00e9",
        b"\\uD83D\\uDE00",
        b"\\uD800",
        b"\\uDC00x",
        b"\\u0000",
        "\u{e9}".as_bytes(),
        "\u{65e5}\u{672c}".as_bytes(),
        "\u{1F600}".as_bytes(),
        &[0xFF],
        &[0xC3],
        &[0xED, 0xA0, 0x80],
        &[0x01],
        &[0xF0, 0x9F, 0x98],
    ];

    const LONG_KEYS: [&str; 3] = [
        "longKeyThatRunsPastTheSixtyFourByteCopyOfTheFastKeyBranch0000000000",
        "aVeryLongKeyNameUsedToCheckTheSlowKeyPathBeforeAContainerOpensItsFrame",
        "kkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkkk",
    ];

    const RISKY: [&str; 16] = [
        "[          1]",
        "[   ]",
        "[,]",
        "{,}",
        "[ ,1]",
        "{ \"k\":1}",
        "[ \"s\"]",
        "[\n1]",
        "[\t{\"a\":1}]",
        "[{\"a\": [ 2]}]",
        "{\"k\":[ 1]}",
        "{\"k\":{,}}",
        "{\"k\": {\"j\":1}}",
        "{\"longKeyThatRunsPastTheSixtyFourByteCopyOfTheFastKeyBranch0000000000\":[ 1]}",
        "{\"longKeyThatRunsPastTheSixtyFourByteCopyOfTheFastKeyBranch0000000000\":{,}}",
        "[1 ]",
    ];

    const LITERALS: [&str; 12] = [
        "0", "1", "-1", "123456", "1.5", "-0.25e3", "1E10", "true", "false", "null", "12ab", "nul",
    ];

    struct Json<'r> {
        out: Vec<u8>,
        rng: &'r mut Rng,
        spaced: bool,
        long: bool,
        big: bool,
        deep: bool,
        risky: usize,
    }

    impl Json<'_> {
        fn ws(&mut self) {
            if self.spaced && self.rng.chance(15) {
                let pick = *self
                    .rng
                    .pick(&[b" ".as_slice(), b"\n", b"\t", b"\r\n", b"  "]);
                self.out.extend_from_slice(pick);
            }
        }

        fn raw(&mut self, bytes: &[u8]) {
            self.out.extend_from_slice(bytes);
        }

        fn string(&mut self) {
            self.raw(b"\"");
            if self.long && self.rng.chance(5) {
                self.long = false;
                let n = 100 + self.rng.below(20_000);
                self.out.extend(std::iter::repeat_n(b'a', n));
            }
            let parts = self.rng.below(4);
            for _ in 0..parts {
                let piece = *self.rng.pick(&PIECES);
                self.raw(piece);
            }
            self.raw(b"\"");
        }

        fn scalar(&mut self) {
            if self.rng.chance(50) {
                self.string();
            } else {
                let literal = *self.rng.pick(&LITERALS);
                self.raw(literal.as_bytes());
            }
        }

        fn key(&mut self, key: &str) {
            self.ws();
            self.raw(b"\"");
            self.raw(key.as_bytes());
            self.raw(b"\"");
            self.ws();
            self.raw(b":");
            self.ws();
        }

        fn deep(&mut self) {
            let depth = if self.rng.chance(20) {
                395 + self.rng.below(12)
            } else {
                9 + self.rng.below(32)
            };
            let objects = self.rng.chance(30);
            let comma_at = if self.rng.chance(30) {
                Some(self.rng.below(depth))
            } else {
                None
            };
            for level in 0..depth {
                self.raw(if objects { b"{" } else { b"[" });
                if comma_at == Some(level) {
                    self.raw(b",");
                }
                if objects {
                    self.raw(b"\"a\":");
                }
                self.ws();
            }
            self.scalar();
            for _ in 0..depth {
                self.raw(if objects { b"}" } else { b"]" });
            }
        }

        fn value(&mut self, depth: usize) {
            let roll = self.rng.below(10);
            if self.deep && self.rng.chance(5) {
                self.deep = false;
                self.deep();
            } else if self.risky > 0 && self.rng.chance(5) {
                self.risky -= 1;
                let risky = *self.rng.pick(&RISKY);
                self.raw(risky.as_bytes());
            } else if depth >= 4 || roll < 6 {
                self.scalar();
            } else if roll < 8 {
                let keys: Vec<&str> = (0..self.rng.below(5))
                    .map(|_| {
                        if self.rng.chance(10) {
                            *self.rng.pick(&LONG_KEYS)
                        } else {
                            *self.rng.pick(&KEYS)
                        }
                    })
                    .collect();
                self.object(&keys, depth + 1);
            } else {
                self.raw(b"[");
                self.ws();
                let n = self.rng.below(4);
                for i in 0..n {
                    if i > 0 {
                        self.raw(b",");
                    }
                    self.ws();
                    self.value(depth + 1);
                    self.ws();
                }
                self.raw(b"]");
            }
        }

        fn object(&mut self, keys: &[&str], depth: usize) {
            self.raw(b"{");
            self.ws();
            for (i, key) in keys.iter().enumerate() {
                if i > 0 {
                    self.raw(b",");
                }
                self.key(key);
                self.value(depth);
                self.ws();
            }
            self.raw(b"}");
        }

        fn rows(&mut self, count: usize) {
            let width = 1 + self.rng.below(if self.big { 4 } else { 24 });
            let template: Vec<&str> = (0..width).map(|_| *self.rng.pick(&KEYS)).collect();
            self.raw(b"[");
            self.ws();
            for i in 0..count {
                if i > 0 {
                    self.raw(b",");
                }
                self.ws();
                let mut keys = template.clone();
                if self.rng.chance(20) {
                    match self.rng.below(5) {
                        0 => {
                            let at = self.rng.below(keys.len());
                            keys.truncate(at);
                        }
                        1 => {
                            let at = self.rng.below(keys.len());
                            let key = keys[self.rng.below(keys.len())];
                            keys.insert(at, key);
                        }
                        2 => {
                            let a = self.rng.below(keys.len());
                            let b = self.rng.below(keys.len());
                            keys.swap(a, b);
                        }
                        3 => {
                            let at = self.rng.below(keys.len());
                            keys[at] = *self.rng.pick(&ODD_KEYS);
                        }
                        _ => keys.push(*self.rng.pick(&KEYS)),
                    }
                }
                self.object(&keys, 2);
            }
            self.raw(b"]");
        }

        fn tables(&mut self, names: &[&str]) {
            self.raw(b"{");
            let n = self.rng.below(names.len() + 1);
            for i in 0..n {
                if i > 0 {
                    self.raw(b",");
                }
                let name = *self.rng.pick(names);
                self.key(name);
                if self.rng.chance(90) {
                    let count = if self.big {
                        400 + self.rng.below(400)
                    } else {
                        self.rng.below(16)
                    };
                    self.rows(count);
                } else {
                    self.value(2);
                }
            }
            self.raw(b"}");
        }

        fn cache(&mut self, names: &[&str]) {
            self.raw(b"{");
            let sections = ["replaced", "updated", "deleted"];
            let mut first = true;
            for section in sections {
                if self.rng.chance(70) {
                    if !first {
                        self.raw(b",");
                    }
                    first = false;
                    self.key(section);
                    self.tables(names);
                }
            }
            if self.rng.chance(80) {
                if !first {
                    self.raw(b",");
                }
                self.key("serverTime");
                self.scalar();
            }
            self.raw(b"}");
        }

        fn body(&mut self, group: Group) {
            let (nid, names): (&str, &[&str]) = match group {
                Group::Login => ("login", &["userGame", "userSvt", "userItem", "userEquip"]),
                Group::Friend => ("friend", &["tblFriend", "otherUserGame", "userGame"]),
                Group::Tree => (
                    "battle_result",
                    &["userItem", "userSvt", "userQuest", "userGame"],
                ),
            };
            self.ws();
            self.raw(b"{");
            self.key("response");
            self.raw(b"[{\"nid\":\"");
            self.raw(nid.as_bytes());
            self.raw(b"\",\"resCode\":\"00\"");
            if self.rng.chance(50) {
                self.raw(b",");
                self.key("success");
                self.value(1);
            }
            self.raw(b"}]");
            if self.rng.chance(90) {
                self.raw(b",");
                self.key("cache");
                self.cache(names);
            }
            if self.rng.chance(30) {
                self.raw(b",");
                self.key("extra");
                self.value(0);
            }
            self.ws();
            self.raw(b"}");
            self.ws();
        }
    }

    fn decoded(body: &[u8], encoding: Option<&str>) -> Option<Vec<u8>> {
        let mut out = Vec::new();
        match encoding.map(str::trim) {
            None | Some("") | Some("identity") => return Some(body.to_vec()),
            Some("gzip") => flate2::read::MultiGzDecoder::new(body)
                .read_to_end(&mut out)
                .ok()?,
            Some("deflate") => flate2::read::DeflateDecoder::new(body)
                .read_to_end(&mut out)
                .ok()?,
            _ => return None,
        };
        Some(out)
    }

    fn compress(data: &[u8], token: &str, level: u32) -> Vec<u8> {
        let level = Compression::new(level);
        match token {
            "gzip" | "x-gzip" => {
                let mut e = GzEncoder::new(Vec::new(), level);
                e.write_all(data).unwrap();
                e.finish().unwrap()
            }
            "deflate-zlib" => {
                let mut e = ZlibEncoder::new(Vec::new(), level);
                e.write_all(data).unwrap();
                e.finish().unwrap()
            }
            "deflate" => {
                let mut e = DeflateEncoder::new(Vec::new(), level);
                e.write_all(data).unwrap();
                e.finish().unwrap()
            }
            _ => data.to_vec(),
        }
    }

    struct Input {
        path: String,
        payload: Vec<u8>,
        encoding: Option<String>,
        read_size: usize,
        kind: &'static str,
        layers: usize,
        wraps: bool,
    }

    fn mutate_bytes(rng: &mut Rng, bytes: &mut Vec<u8>) -> &'static str {
        if bytes.is_empty() {
            bytes.push(b'{');
            return "inserted";
        }
        match rng.below(5) {
            0 => {
                let at = rng.below(bytes.len());
                bytes.truncate(at);
                "truncated"
            }
            1 => {
                let at = rng.below(bytes.len());
                bytes[at] ^= 1 << rng.below(8);
                "corrupted"
            }
            2 => {
                let at = rng.below(bytes.len());
                bytes[at] = rng.next() as u8;
                "corrupted"
            }
            3 => {
                let at = rng.below(bytes.len() + 1);
                let junk = *rng.pick(&[b' ', b',', b'"', b'}', b']', b'\\', 0x00, 0xFF, 0x80]);
                bytes.insert(at, junk);
                "inserted"
            }
            _ => {
                let extra = rng.below(16) + 1;
                for _ in 0..extra {
                    bytes.push(rng.next() as u8);
                }
                "trailing"
            }
        }
    }

    fn generate(rng: &mut Rng, group: Group, cases: &[&corpus::Case]) -> Input {
        let tree_paths = ["battle/result", "home/top", "gamedata/top", "shop/purchase"];
        let from_corpus = !cases.is_empty() && rng.chance(50);
        let case = if from_corpus {
            Some(*rng.pick(cases))
        } else {
            None
        };
        let path = match (case, group) {
            (Some(c), _) => c.path.clone(),
            (None, Group::Login) => "login/top".to_owned(),
            (None, Group::Friend) => "friend/top".to_owned(),
            (None, Group::Tree) => (*rng.pick(&tree_paths)).to_owned(),
        };
        let read_size = *rng.pick(&READ_SIZES);
        if let Some(c) = case
            && rng.chance(25)
        {
            let mut payload = c.body.clone();
            let kind = if rng.chance(60) {
                mutate_bytes(rng, &mut payload)
            } else {
                "corpus"
            };
            return Input {
                path,
                payload,
                encoding: c.encoding.clone(),
                read_size,
                kind,
                layers: c.encoding.as_deref().map_or(0, |e| e.split(',').count()),
                wraps: false,
            };
        }
        let mut json = match case.and_then(|c| decoded(&c.body, c.encoding.as_deref())) {
            Some(json) => json,
            None => {
                let spaced = rng.chance(30);
                let long = rng.chance(20);
                let big = rng.chance(5);
                if group != Group::Tree && rng.chance(15) {
                    edge_body(rng, group)
                } else {
                    let deep = rng.chance(10);
                    let risky = if rng.chance(20) { 2 } else { 0 };
                    let mut writer = Json {
                        out: Vec::new(),
                        rng,
                        spaced,
                        long,
                        big,
                        deep,
                        risky,
                    };
                    writer.body(group);
                    writer.out
                }
            }
        };
        let mut kind = "valid";
        if rng.chance(5) {
            let opens: Vec<usize> = json
                .iter()
                .enumerate()
                .filter(|(_, b)| matches!(b, b'{' | b'['))
                .map(|(i, _)| i)
                .collect();
            if !opens.is_empty() {
                let at = opens[rng.below(opens.len())] + 1;
                json.insert(at, b',');
                kind = "open-comma";
            }
        } else if rng.chance(30) {
            kind = mutate_bytes(rng, &mut json);
        }
        let stacks: [&[&str]; 9] = [
            &[],
            &["identity"],
            &["gzip"],
            &["deflate"],
            &["deflate-zlib"],
            &["gzip", "deflate"],
            &["deflate", "gzip"],
            &["gzip", "gzip"],
            &["deflate-zlib", "deflate"],
        ];
        let stack = *rng.pick(&stacks);
        let long_json = json.len() > 32 * 1024;
        let mut wraps = false;
        let mut payload = json;
        for (layer, token) in stack.iter().enumerate() {
            let level = *rng.pick(&[0u32, 1, 6, 9]);
            if layer == 0 && *token != "identity" && level > 0 {
                wraps = long_json;
            }
            payload = compress(&payload, token, level);
        }
        if stack.first() == Some(&"gzip") && stack.len() == 1 && rng.chance(10) {
            let second = compress(b"{}", "gzip", 6);
            payload.extend_from_slice(&second);
            kind = "two-members";
        }
        if !stack.is_empty() && stack != ["identity"] && rng.chance(30) {
            kind = mutate_bytes(rng, &mut payload);
        }
        let names: Vec<&str> = stack
            .iter()
            .map(|t| if *t == "deflate-zlib" { "deflate" } else { t })
            .collect();
        let encoding = if names.is_empty() {
            None
        } else {
            Some(names.join(", "))
        };
        Input {
            path,
            payload,
            encoding,
            read_size,
            kind,
            layers: names.len(),
            wraps,
        }
    }

    fn edge_body(rng: &mut Rng, group: Group) -> Vec<u8> {
        let (head, middle, tail) = if group == Group::Login {
            (r#"{"response":[[""#, r#"]],"cache":"#, "null}")
        } else if rng.chance(50) {
            (
                r#"{"cache":{"replaced":{"tblFriend":[[""#,
                r#"]]},"deleted":"#,
                "null}}",
            )
        } else {
            (
                r#"{"cache":{"updated":{"otherUserGame":[[""#,
                r#"]]},"serverTime":"#,
                "null}}",
            )
        };
        let risky = *rng.pick(&RISKY);
        let at = 16_180 + rng.below(220);
        let pad = at.saturating_sub(head.len() + 2);
        let mut body = String::with_capacity(33_000);
        body.push_str(head);
        body.extend(std::iter::repeat_n('a', pad));
        body.push_str("\",");
        body.push_str(risky);
        body.push_str(middle);
        let null_at = 32_560 + rng.below(220);
        let spaces = null_at.saturating_sub(body.len());
        body.extend(std::iter::repeat_n(' ', spaces));
        body.push_str(tail);
        body.into_bytes()
    }

    fn outcome(parsed: &Parsed) -> String {
        match &parsed.result {
            Ok(_) => "ok".to_owned(),
            Err(refusal) => format!("refused {}", refusal.code()),
        }
    }

    #[test]
    fn the_fast_path_gives_the_exact_result_for_generated_inputs() {
        let cases = corpus::load(&corpus::corpus_dir());
        let usable: Vec<&corpus::Case> = cases
            .iter()
            .filter(|c| c.body.len() < 64 * 1024 && !c.name.starts_with("limit-"))
            .collect();
        let mut tally: BTreeMap<(Group, String), usize> = BTreeMap::new();
        for seed in SEEDS {
            let mut rng = Rng(seed);
            for group in [Group::Tree, Group::Login, Group::Friend] {
                let pool: Vec<&corpus::Case> = usable
                    .iter()
                    .copied()
                    .filter(|c| group_of(&c.path) == group)
                    .collect();
                for index in 0..PER_GROUP {
                    let input = generate(&mut rng, group, &pool);
                    let options = |exact| Options {
                        read_size: input.read_size,
                        exact,
                        ..Options::default()
                    };
                    let encoding = input.encoding.as_deref();
                    let fast = parse_with(&input.path, &input.payload, encoding, options(false));
                    let exact = parse_with(&input.path, &input.payload, encoding, options(true));
                    let context = format!(
                        "seed {seed:#x} {group:?} #{index} path {} encoding {encoding:?} read size {} kind {}",
                        input.path, input.read_size, input.kind
                    );
                    assert_eq!(fast.result, exact.result, "{context}");
                    assert_eq!(fast.decoded_bytes, exact.decoded_bytes, "{context}");
                    assert!(fast.held_peak <= exact.held_peak, "{context}");
                    if index % 10 == 0 && exact.held_peak > 0 {
                        let peak = exact.held_peak;
                        let limited = |exact, held_limit| Options {
                            read_size: input.read_size,
                            exact,
                            held_limit,
                        };
                        let run = |exact, held_limit| {
                            parse_with(
                                &input.path,
                                &input.payload,
                                encoding,
                                limited(exact, held_limit),
                            )
                        };
                        assert_eq!(
                            run(false, peak).result,
                            exact.result,
                            "{context} at held_peak"
                        );
                        assert_eq!(
                            run(true, peak).result,
                            exact.result,
                            "{context} at held_peak"
                        );
                        let below = peak.saturating_sub(1);
                        let under_exact = run(true, below);
                        let under_fast = run(false, below);
                        assert_eq!(
                            under_exact.result,
                            Err(Refusal::OutOfMemory),
                            "{context} below held_peak"
                        );
                        if fast.held_peak < peak {
                            assert_eq!(under_fast.result, fast.result, "{context} below held_peak");
                        } else {
                            assert_eq!(
                                under_fast.result, under_exact.result,
                                "{context} below held_peak"
                            );
                        }
                        *tally
                            .entry((group, "held limit runs".to_owned()))
                            .or_default() += 1;
                    }
                    *tally.entry((group, outcome(&fast))).or_default() += 1;
                    *tally
                        .entry((group, format!("kind {}", input.kind)))
                        .or_default() += 1;
                    *tally
                        .entry((group, format!("layers {}", input.layers.min(2))))
                        .or_default() += 1;
                    if input.wraps {
                        *tally
                            .entry((group, "deflated past the window".to_owned()))
                            .or_default() += 1;
                    }
                }
            }
        }
        for ((group, what), count) in &tally {
            println!("differential {group:?} {what}: {count}");
        }
        let count =
            |group: Group, what: &str| tally.get(&(group, what.to_owned())).copied().unwrap_or(0);
        for group in [Group::Tree, Group::Login, Group::Friend] {
            assert!(count(group, "ok") >= 1_000, "{group:?} ok");
            let malformed = format!("refused {}", Refusal::MalformedJson.code());
            let inflate = format!("refused {}", Refusal::DecompressionFailed.code());
            assert!(count(group, &malformed) >= 100, "{group:?} malformed");
            assert!(count(group, &inflate) >= 100, "{group:?} decompression");
            assert!(count(group, "layers 2") >= 500, "{group:?} two layers");
            assert!(count(group, "kind truncated") >= 100, "{group:?} truncated");
            assert!(count(group, "kind corrupted") >= 100, "{group:?} corrupted");
            assert!(
                count(group, "kind open-comma") >= 100,
                "{group:?} open comma"
            );
            assert!(
                count(group, "held limit runs") >= 900,
                "{group:?} held limit"
            );
            assert!(
                count(group, "deflated past the window") >= 100,
                "{group:?} deflated past the window"
            );
        }
    }

    #[test]
    fn a_null_at_the_lexer_window_edge_reads_the_same_after_fast_rows() {
        let mut outputs = std::collections::BTreeSet::new();
        for (shift, spaces) in (0..40).flat_map(|shift| (12_600..12_800).map(move |s| (shift, s))) {
            let mut rows = format!(r#"{{"userId":"{}","p":"{}"}}"#, 79_999, "x".repeat(shift));
            for i in 0..620 {
                rows.push(',');
                rows.push_str(&format!(
                    r#"{{"userId":"{}","a":[1],"b":{{"c":22}}}}"#,
                    80_000 + i
                ));
            }
            let spaces = spaces - shift - 620 * 8;
            let body = format!(
                r#"{{"response":[{{"nid":"friend","resCode":"00"}}],"cache":{{"updated":{{"otherUserGame":[{rows}]}},"deleted":{}null,"serverTime":1}}}}"#,
                " ".repeat(spaces)
            );
            let options = |exact| Options {
                exact,
                ..Options::default()
            };
            let fast = parse_with("friend/top", body.as_bytes(), None, options(false));
            let exact = parse_with("friend/top", body.as_bytes(), None, options(true));
            assert_eq!(fast.result, exact.result, "spaces {spaces}");
            outputs.insert(match &exact.result {
                Ok(out) => {
                    let text = String::from_utf8_lossy(out).into_owned();
                    text.rfind("\"serverTime\"")
                        .map(|at| text[at..].to_owned())
                        .unwrap_or_default()
                }
                Err(refusal) => format!("{refusal:?}"),
            });
        }
        assert!(
            outputs.len() >= 2,
            "the sweep did not reach the window edge: {outputs:?}"
        );
    }
}
