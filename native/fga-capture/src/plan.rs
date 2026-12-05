#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Step {
    Gzip,
    Zlib,
    Deflate,
}

pub struct Plan {
    pub steps: Vec<Step>,
    pub unsupported: bool,
    pub too_many: bool,
    pub identity_first: bool,
}

impl Plan {
    pub fn new(content_encoding: Option<&str>) -> Plan {
        let mut steps = Vec::new();
        let mut unsupported = false;
        let mut too_many = false;
        let mut identity_first = false;
        for token in content_encoding.unwrap_or("").split(',').rev() {
            let token = kotlin_trim(token);
            let step = if token.is_empty() || token.eq_ignore_ascii_case("identity") {
                if steps.is_empty() {
                    identity_first = true;
                }
                continue;
            } else if token.eq_ignore_ascii_case("gzip") || token.eq_ignore_ascii_case("x-gzip") {
                Step::Gzip
            } else if token.eq_ignore_ascii_case("zlib") {
                Step::Zlib
            } else if token.eq_ignore_ascii_case("deflate") {
                Step::Deflate
            } else {
                unsupported = true;
                break;
            };
            if steps.len() == crate::MAX_STEPS {
                too_many = true;
                break;
            }
            steps.push(step);
        }
        Plan {
            steps,
            unsupported,
            too_many,
            identity_first,
        }
    }
}

fn kotlin_trim(token: &str) -> &str {
    token.trim_matches(is_kotlin_whitespace)
}

pub fn is_kotlin_whitespace(c: char) -> bool {
    matches!(
        c,
        '\u{0009}'..='\u{000D}'
            | '\u{001C}'..='\u{0020}'
            | '\u{00A0}'
            | '\u{1680}'
            | '\u{2000}'..='\u{200A}'
            | '\u{2028}'
            | '\u{2029}'
            | '\u{202F}'
            | '\u{205F}'
            | '\u{3000}'
    )
}
