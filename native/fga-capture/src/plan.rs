#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Step {
    Gzip,
    Zlib,
    Deflate,
}

pub struct Plan {
    steps: [Step; crate::MAX_STEPS],
    len: usize,
    pub unsupported: bool,
    pub too_many: bool,
    pub identity_first: bool,
}

impl Plan {
    pub fn new(content_encoding: Option<&str>) -> Plan {
        let header = content_encoding.unwrap_or("");
        let mut plan = Plan {
            steps: [Step::Gzip; crate::MAX_STEPS],
            len: 0,
            unsupported: false,
            too_many: false,
            identity_first: false,
        };
        let counted = header
            .split(',')
            .map(kotlin_trim)
            .filter(|token| !is_identity(token))
            .count();
        if counted > crate::MAX_STEPS {
            plan.too_many = true;
            return plan;
        }
        for token in header.split(',').rev() {
            let token = kotlin_trim(token);
            let step = if is_identity(token) {
                if plan.len == 0 {
                    plan.identity_first = true;
                }
                continue;
            } else if token.eq_ignore_ascii_case("gzip") || token.eq_ignore_ascii_case("x-gzip") {
                Step::Gzip
            } else if token.eq_ignore_ascii_case("zlib") {
                Step::Zlib
            } else if token.eq_ignore_ascii_case("deflate") {
                Step::Deflate
            } else {
                plan.unsupported = true;
                break;
            };
            match plan.steps.get_mut(plan.len) {
                Some(slot) => *slot = step,
                None => {
                    plan.too_many = true;
                    break;
                }
            }
            plan.len += 1;
        }
        plan
    }

    pub fn steps(&self) -> &[Step] {
        self.steps.get(..self.len).unwrap_or_default()
    }
}

fn is_identity(token: &str) -> bool {
    token.is_empty() || token.eq_ignore_ascii_case("identity")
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
