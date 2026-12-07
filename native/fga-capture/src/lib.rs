#![forbid(unsafe_code)]
#![deny(clippy::indexing_slicing)]

mod budget;
mod decode;
mod guard;
mod inflate;
mod json;
mod jstream;
mod lexer;
mod plan;
mod store;
mod stream;
mod text;
#[cfg(test)]
mod timing;
mod view;
mod write;
mod zlib;

pub use view::VIEW_TABLE;

pub const MAX_DECODED: usize = 32 * 1024 * 1024;
pub const MAX_OUTPUT: usize = 64 * 1024 * 1024;
pub const MAX_NESTING: usize = 400;
pub const MAX_STEPS: usize = 16;
pub const SCHEMA: u32 = 2;
pub const DEFAULT_READ_SIZE: usize = 8192;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Refusal {
    UnsupportedEncoding,
    DecompressionFailed,
    DecodedTooLarge,
    OutputTooLarge,
    NestingTooDeep,
    MalformedJson,
    NotAnObject,
    Internal,
    TooManyEncodings,
    OutOfMemory,
}

impl Refusal {
    pub const fn code(self) -> u8 {
        match self {
            Refusal::UnsupportedEncoding => 2,
            Refusal::DecompressionFailed => 3,
            Refusal::DecodedTooLarge => 4,
            Refusal::OutputTooLarge => 5,
            Refusal::NestingTooDeep => 6,
            Refusal::MalformedJson => 7,
            Refusal::NotAnObject => 8,
            Refusal::Internal => 9,
            Refusal::TooManyEncodings => 10,
            Refusal::OutOfMemory => 11,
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

#[derive(Clone, Copy, Debug)]
pub struct Options {
    pub read_size: usize,
    pub held_limit: usize,
    pub exact: bool,
}

impl Default for Options {
    fn default() -> Options {
        Options {
            read_size: DEFAULT_READ_SIZE,
            held_limit: usize::MAX,
            exact: false,
        }
    }
}

pub fn parse_detailed(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
    read_size: usize,
) -> Parsed {
    let options = Options {
        read_size,
        ..Options::default()
    };
    parse_with(path, payload, content_encoding, options)
}

pub fn parse_with(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
    options: Options,
) -> Parsed {
    let mut stats = Stats::default();
    let options = Options {
        read_size: options.read_size.max(1),
        ..options
    };
    let result = run(path, payload, content_encoding, options, &mut stats);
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
    options: Options,
    stats: &mut Stats,
) -> Result<Vec<u8>, Refusal> {
    let plan = plan::Plan::new(content_encoding);
    if plan.too_many {
        return Err(Refusal::TooManyEncodings);
    }
    if path == "login/top" || path == "friend/top" {
        return streaming(path == "login/top", &plan, payload, options, stats);
    }
    if plan.identity_first && payload.len() > MAX_DECODED {
        return Err(Refusal::DecodedTooLarge);
    }
    let selection = view::Selection::for_path(path);
    let mut raw = [false; MAX_STEPS];
    loop {
        let budget = budget::Budget::new(options.held_limit);
        let result = attempt(&plan, &raw, payload, &selection, options, &budget, stats);
        stats.held_peak = stats.held_peak.max(budget.peak());
        match result {
            Ok(out) => return Ok(out),
            Err(Failure::Refused(refusal)) => return Err(refusal),
            Err(Failure::Decode(error)) if error.kind == decode::ErrorKind::OutOfMemory => {
                return Err(Refusal::OutOfMemory);
            }
            Err(Failure::Decode(error)) => {
                let retry = plan.steps().get(error.step) == Some(&plan::Step::Deflate);
                match raw.get_mut(error.step) {
                    Some(flag) if retry && !*flag => *flag = true,
                    _ => return Err(error.refusal()),
                }
            }
        }
    }
}

fn attempt<'a>(
    plan: &plan::Plan,
    raw: &[bool],
    payload: &'a [u8],
    selection: &view::Selection,
    options: Options,
    budget: &'a budget::Budget,
    stats: &mut Stats,
) -> Result<Vec<u8>, Failure> {
    let mut chain: Box<dyn decode::Source + 'a> = Box::new(decode::SliceSource::new(payload));
    for (index, step) in plan.steps().iter().enumerate() {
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
        chain = Box::new(decode::Layer::new(chain, index, wrap, budget).with_fast(!options.exact));
    }
    if plan.unsupported {
        decode::drain(chain.as_mut(), budget, plan.steps().len()).map_err(Failure::Decode)?;
        return Err(Failure::Refused(Refusal::UnsupportedEncoding));
    }
    let mut text = text::Text::new(chain, options.read_size, !options.exact, budget)
        .map_err(|_| Failure::Refused(Refusal::OutOfMemory))?;
    let mut store = store::Store::new(budget);
    store.templates = !options.exact;
    let read = json::read(&mut text, &mut store, selection);
    stats.decoded = text.consumed();
    match read {
        Ok(()) => {}
        Err(json::Fail::Decode(error)) => return Err(Failure::Decode(error)),
        Err(json::Fail::OutOfMemory) => return Err(Failure::Refused(Refusal::OutOfMemory)),
        Err(other) => {
            text.drain().map_err(Failure::Decode)?;
            return Err(Failure::Refused(other.refusal()));
        }
    }
    write::output(&store, selection).map_err(Failure::Refused)
}

fn streaming(
    login: bool,
    plan: &plan::Plan,
    payload: &[u8],
    options: Options,
    stats: &mut Stats,
) -> Result<Vec<u8>, Refusal> {
    let budget = budget::Budget::new(options.held_limit);
    let total = std::rc::Rc::new(std::cell::Cell::new(0u64));
    let result = stream_with(login, plan, payload, options, &budget, &total);
    stats.decoded = total.get();
    stats.held_peak = stats.held_peak.max(budget.peak());
    result
}

fn stream_with(
    login: bool,
    plan: &plan::Plan,
    payload: &[u8],
    options: Options,
    budget: &budget::Budget,
    total: &std::rc::Rc<std::cell::Cell<u64>>,
) -> Result<Vec<u8>, Refusal> {
    let stream = match jstream::open(plan, payload, budget) {
        jstream::Opened::Stream(stream) => stream,
        jstream::Opened::Failed(jstream::JErr::Io) => return Err(Refusal::DecompressionFailed),
        jstream::Opened::Failed(jstream::JErr::OutOfMemory) => return Err(Refusal::OutOfMemory),
        jstream::Opened::Unsupported => return Err(Refusal::UnsupportedEncoding),
    };
    let limited = jstream::Limited::new(stream, budget, MAX_DECODED as u64, total.clone());
    let source: Box<dyn decode::Source + '_> = if login {
        Box::new(guard::Guard::new(Box::new(limited), budget).map_err(|_| Refusal::OutOfMemory)?)
    } else {
        Box::new(limited)
    };
    let mut text = text::Text::new(source, options.read_size, !options.exact, budget)
        .map_err(|_| Refusal::OutOfMemory)?;
    let mut store = store::Store::new(budget);
    store.templates = !options.exact;
    let read = {
        let mut lexer = lexer::Lexer::new(&mut text, budget);
        let read = if login {
            stream::login(&mut lexer, &mut store)
        } else {
            stream::friend(&mut lexer, &mut store)
        };
        lexer.release();
        read
    };
    text.release(budget);
    read.map_err(|fail| fail.refusal())?;
    if login {
        stream::login_output(&store)
    } else {
        stream::friend_output(&store)
    }
}
