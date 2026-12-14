#![forbid(unsafe_code)]
#![deny(clippy::indexing_slicing)]

pub mod battle;
mod budget;
mod canon;
pub mod captured;
mod decode;
pub mod delta;
mod element;
pub mod engine;
mod fallible;
pub mod friend_fields;
pub mod gains;
mod guard;
mod inflate;
mod json;
mod jstream;
pub mod legacy;
mod lexer;
pub mod merge;
pub mod meter;
pub mod outside;
pub mod period;
pub mod period_file;
mod plan;
pub mod reply;
pub mod response;
pub mod roster;
pub mod routing;
mod rows;
pub mod run;
pub mod state;
mod store;
mod stream;
pub mod summary;
mod text;
#[cfg(test)]
mod timing;
mod view;
mod write;
pub mod wtf8;
mod zlib;

pub use response::{ParsedResponse, Sections};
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
    pub extract_limit: usize,
}

impl Default for Options {
    fn default() -> Options {
        Options {
            read_size: DEFAULT_READ_SIZE,
            held_limit: usize::MAX,
            exact: false,
            extract_limit: meter::EXTRACT_LIMIT,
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
    let result = run::<Golden>(path, payload, content_encoding, options, &mut stats);
    Parsed {
        result,
        decoded_bytes: stats.decoded,
        held_peak: stats.held_peak,
    }
}

pub fn parse_response(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
) -> Result<ParsedResponse, Refusal> {
    parse_response_with(path, payload, content_encoding, Options::default())
}

pub fn parse_response_with(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
    options: Options,
) -> Result<ParsedResponse, Refusal> {
    let mut stats = Stats::default();
    let options = Options {
        read_size: options.read_size.max(1),
        ..options
    };
    run::<response::Built>(path, payload, content_encoding, options, &mut stats)
}

pub fn parse_response_viewed(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
) -> Result<(ParsedResponse, Option<Vec<u8>>), Refusal> {
    let mut stats = Stats::default();
    let options = Options::default();
    if path == routing::FOLLOWER_LIST_PATH {
        run::<Viewed>(path, payload, content_encoding, options, &mut stats)
    } else {
        run::<response::Built>(path, payload, content_encoding, options, &mut stats)
            .map(|parsed| (parsed, None))
    }
}

struct Viewed;

impl Finish for Viewed {
    type Out = (ParsedResponse, Option<Vec<u8>>);

    fn whole(
        store: &store::Store<'_>,
        selection: &view::Selection,
        path: &str,
    ) -> Result<Self::Out, Refusal> {
        let parsed = response::Built::whole(store, selection, path)?;
        let view = write::view_output(store, selection)?;
        Ok((parsed, Some(view)))
    }

    fn login(store: &store::Store<'_>) -> Result<Self::Out, Refusal> {
        response::Built::login(store).map(|parsed| (parsed, None))
    }

    fn friend(store: &store::Store<'_>) -> Result<Self::Out, Refusal> {
        response::Built::friend(store).map(|parsed| (parsed, None))
    }
}

pub(crate) trait Finish {
    type Out;
    fn whole(
        store: &store::Store<'_>,
        selection: &view::Selection,
        path: &str,
    ) -> Result<Self::Out, Refusal>;
    fn login(store: &store::Store<'_>) -> Result<Self::Out, Refusal>;
    fn friend(store: &store::Store<'_>) -> Result<Self::Out, Refusal>;
}

struct Golden;

impl Finish for Golden {
    type Out = Vec<u8>;

    fn whole(
        store: &store::Store<'_>,
        selection: &view::Selection,
        _path: &str,
    ) -> Result<Vec<u8>, Refusal> {
        write::output(store, selection)
    }

    fn login(store: &store::Store<'_>) -> Result<Vec<u8>, Refusal> {
        stream::login_output(store)
    }

    fn friend(store: &store::Store<'_>) -> Result<Vec<u8>, Refusal> {
        stream::friend_output(store)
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

fn run<F: Finish>(
    path: &str,
    payload: &[u8],
    content_encoding: Option<&str>,
    options: Options,
    stats: &mut Stats,
) -> Result<F::Out, Refusal> {
    let plan = plan::Plan::new(content_encoding);
    if plan.too_many {
        return Err(Refusal::TooManyEncodings);
    }
    if path == "login/top" || path == "friend/top" {
        return streaming::<F>(path == "login/top", &plan, payload, options, stats);
    }
    if plan.identity_first && payload.len() > MAX_DECODED {
        return Err(Refusal::DecodedTooLarge);
    }
    let selection = view::Selection::for_path(path);
    let mut raw = [false; MAX_STEPS];
    loop {
        let budget = budget::Budget::new(options.held_limit);
        let result = attempt::<F>(
            path, &plan, &raw, payload, &selection, options, &budget, stats,
        );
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

#[allow(clippy::too_many_arguments)]
fn attempt<'a, F: Finish>(
    path: &str,
    plan: &plan::Plan,
    raw: &[bool],
    payload: &'a [u8],
    selection: &view::Selection,
    options: Options,
    budget: &'a budget::Budget,
    stats: &mut Stats,
) -> Result<F::Out, Failure> {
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
    store.extract_limit = options.extract_limit;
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
    F::whole(&store, selection, path).map_err(Failure::Refused)
}

fn streaming<F: Finish>(
    login: bool,
    plan: &plan::Plan,
    payload: &[u8],
    options: Options,
    stats: &mut Stats,
) -> Result<F::Out, Refusal> {
    let budget = budget::Budget::new(options.held_limit);
    let total = std::rc::Rc::new(std::cell::Cell::new(0u64));
    let result = stream_with::<F>(login, plan, payload, options, &budget, &total);
    stats.decoded = total.get();
    stats.held_peak = stats.held_peak.max(budget.peak());
    result
}

fn stream_with<F: Finish>(
    login: bool,
    plan: &plan::Plan,
    payload: &[u8],
    options: Options,
    budget: &budget::Budget,
    total: &std::rc::Rc<std::cell::Cell<u64>>,
) -> Result<F::Out, Refusal> {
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
    store.extract_limit = options.extract_limit;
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
        F::login(&store)
    } else {
        F::friend(&store)
    }
}
