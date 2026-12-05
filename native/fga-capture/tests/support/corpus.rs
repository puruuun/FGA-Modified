#![allow(dead_code)]

use std::path::{Path, PathBuf};

pub struct Case {
    pub name: String,
    pub path: String,
    pub encoding: Option<String>,
    pub body: Vec<u8>,
    pub golden: Vec<u8>,
}

pub fn corpus_dir() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests")
        .join("corpus")
}

pub fn load(dir: &Path) -> Vec<Case> {
    let mut names: Vec<String> = std::fs::read_dir(dir)
        .unwrap()
        .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
        .filter_map(|n| n.strip_suffix(".body").map(str::to_owned))
        .collect();
    names.sort();
    names
        .into_iter()
        .map(|name| {
            let meta = std::fs::read(dir.join(format!("{name}.meta.json"))).unwrap();
            let (path, encoding) = meta_fields(&meta);
            Case {
                body: std::fs::read(dir.join(format!("{name}.body"))).unwrap(),
                golden: std::fs::read(dir.join(format!("{name}.golden.json"))).unwrap(),
                name,
                path,
                encoding,
            }
        })
        .collect()
}

pub fn meta_fields(meta: &[u8]) -> (String, Option<String>) {
    let text = std::str::from_utf8(meta).unwrap();
    let path = field(text, "path").unwrap();
    let encoding = field(text, "contentEncoding");
    (path, encoding)
}

fn field(text: &str, name: &str) -> Option<String> {
    let marker = format!("\"{name}\":");
    let start = text.find(&marker)? + marker.len();
    let rest = text[start..].trim_start();
    if rest.starts_with("null") {
        return None;
    }
    let mut chars = rest.chars();
    assert_eq!(chars.next(), Some('"'));
    let mut units: Vec<u16> = Vec::new();
    loop {
        let c = chars.next().unwrap();
        match c {
            '"' => break,
            '\\' => {
                let e = chars.next().unwrap();
                let unit = match e {
                    'u' => {
                        let hex: String = (0..4).map(|_| chars.next().unwrap()).collect();
                        u16::from_str_radix(&hex, 16).unwrap()
                    }
                    'b' => 8,
                    't' => 9,
                    'n' => 10,
                    'f' => 12,
                    'r' => 13,
                    other => other as u16,
                };
                units.push(unit);
            }
            other => {
                let mut buf = [0u16; 2];
                units.extend_from_slice(other.encode_utf16(&mut buf));
            }
        }
    }
    Some(String::from_utf16(&units).unwrap())
}

pub fn view_table_json() -> Vec<u8> {
    let mut out = String::from("{");
    for (i, (path, paths)) in fga_capture::VIEW_TABLE.iter().enumerate() {
        if i > 0 {
            out.push(',');
        }
        out.push_str(&format!("\"{path}\":["));
        for (j, p) in paths.iter().enumerate() {
            if j > 0 {
                out.push(',');
            }
            out.push_str(&format!("\"{p}\""));
        }
        out.push(']');
    }
    out.push('}');
    out.into_bytes()
}

pub fn is_not_yet(path: &str) -> bool {
    path == "login/top" || path == "friend/top"
}

pub fn expected(result: &Result<Vec<u8>, fga_capture::Refusal>) -> Vec<u8> {
    match result {
        Ok(bytes) => bytes.clone(),
        Err(_) => b"null".to_vec(),
    }
}

pub struct Tally {
    pub compared: usize,
    pub skipped: usize,
    pub mismatches: Vec<String>,
}

pub fn run(cases: &[Case], read_size: usize) -> Tally {
    let mut tally = Tally {
        compared: 0,
        skipped: 0,
        mismatches: Vec::new(),
    };
    for case in cases {
        let parsed = fga_capture::parse_detailed(
            &case.path,
            &case.body,
            case.encoding.as_deref(),
            read_size,
        );
        if is_not_yet(&case.path) {
            assert_eq!(
                parsed.result,
                Err(fga_capture::Refusal::NotYet),
                "{}",
                case.name
            );
            tally.skipped += 1;
            continue;
        }
        tally.compared += 1;
        if expected(&parsed.result) != case.golden {
            tally.mismatches.push(case.name.clone());
        }
    }
    tally
}
