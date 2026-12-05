#![forbid(unsafe_code)]
#![deny(clippy::indexing_slicing)]

mod decode;
mod inflate;
mod json;
mod plan;
mod store;
mod text;
mod view;
mod write;

pub use view::VIEW_TABLE;

pub const MAX_DECODED: usize = 32 * 1024 * 1024;
pub const MAX_OUTPUT: usize = 64 * 1024 * 1024;
pub const MAX_NESTING: usize = 400;
pub const SCHEMA: u32 = 2;
pub const DEFAULT_READ_SIZE: usize = 8192;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Refusal {
    NotYet,
    UnsupportedEncoding,
    DecompressionFailed,
    DecodedTooLarge,
    OutputTooLarge,
    NestingTooDeep,
    MalformedJson,
    NotAnObject,
    Internal,
}

impl Refusal {
    pub const fn code(self) -> u8 {
        match self {
            Refusal::NotYet => 1,
            Refusal::UnsupportedEncoding => 2,
            Refusal::DecompressionFailed => 3,
            Refusal::DecodedTooLarge => 4,
            Refusal::OutputTooLarge => 5,
            Refusal::NestingTooDeep => 6,
            Refusal::MalformedJson => 7,
            Refusal::NotAnObject => 8,
            Refusal::Internal => 9,
        }
    }
}

#[derive(Debug)]
pub struct Parsed {
    pub result: Result<Vec<u8>, Refusal>,
    pub decoded_bytes: u64,
    pub held_peak: usize,
}

pub fn parse(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
) -> Result<Vec<u8>, Refusal> {
    parse_detailed(path, payload, content_encoding, DEFAULT_READ_SIZE).result
}

pub fn parse_detailed(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
    read_size: usize,
) -> Parsed {
    let mut stats = Stats::default();
    let result = run(
        path,
        payload,
        content_encoding,
        read_size.max(1),
        &mut stats,
    );
    Parsed {
        result,
        decoded_bytes: stats.decoded,
        held_peak: stats.held_peak,
    }
}

#[derive(Default)]
struct Stats {
    decoded: u64,
    held_peak: usize,
}

enum Failure {
    Decode(decode::DecodeError),
    Refused(Refusal),
}

fn run(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
    read_size: usize,
    stats: &mut Stats,
) -> Result<Vec<u8>, Refusal> {
    if path == "login/top" || path == "friend/top" {
        return Err(Refusal::NotYet);
    }
    let plan = plan::Plan::new(content_encoding);
    if plan.identity_first && payload.len() > MAX_DECODED {
        return Err(Refusal::DecodedTooLarge);
    }
    let selection = view::Selection::for_path(path);
    let mut raw = vec![false; plan.steps.len()];
    loop {
        match attempt(&plan, &raw, payload, &selection, read_size, stats) {
            Ok(out) => return Ok(out),
            Err(Failure::Refused(refusal)) => return Err(refusal),
            Err(Failure::Decode(error)) => {
                let retry = plan.steps.get(error.step) == Some(&plan::Step::Deflate);
                match raw.get_mut(error.step) {
                    Some(flag) if retry && !*flag => *flag = true,
                    _ => return Err(error.refusal()),
                }
            }
        }
    }
}

fn attempt(
    plan: &plan::Plan,
    raw: &[bool],
    payload: &[u8],
    selection: &view::Selection,
    read_size: usize,
    stats: &mut Stats,
) -> Result<Vec<u8>, Failure> {
    let mut chain: Box<dyn decode::Source + '_> = Box::new(decode::SliceSource::new(payload));
    for (index, step) in plan.steps.iter().enumerate() {
        let wrap = match step {
            plan::Step::Gzip => decode::Wrap::Gzip,
            plan::Step::Zlib => decode::Wrap::Zlib,
            plan::Step::Deflate => {
                if raw.get(index).copied().unwrap_or(false) {
                    decode::Wrap::Raw
                } else {
                    decode::Wrap::Zlib
                }
            }
        };
        chain = Box::new(decode::Layer::new(chain, index, wrap));
    }
    if plan.unsupported {
        decode::drain(chain.as_mut()).map_err(Failure::Decode)?;
        return Err(Failure::Refused(Refusal::UnsupportedEncoding));
    }
    let mut text = text::Text::new(chain, read_size);
    let mut store = store::Store::new();
    let read = json::read(&mut text, &mut store, selection);
    stats.decoded = text.consumed();
    stats.held_peak = store.held();
    match read {
        Ok(()) => {}
        Err(json::Fail::Decode(error)) => return Err(Failure::Decode(error)),
        Err(other) => {
            text.drain().map_err(Failure::Decode)?;
            return Err(Failure::Refused(other.refusal()));
        }
    }
    let out = write::output(&store, selection).map_err(Failure::Refused)?;
    stats.held_peak = store.held().saturating_add(out.capacity());
    Ok(out)
}
