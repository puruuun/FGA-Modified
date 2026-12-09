// #879, docs/design/0027-capture-rust.md

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jbyte, jbyteArray};

use crate::guard::catch_panic;

pub const CODE_PANIC: u8 = 100;
pub const CODE_BAD_ARGUMENT: u8 = 101;
pub const CODE_OUT_OF_MEMORY: u8 = fga_capture::Refusal::OutOfMemory.code();
pub const MAX_TEXT_BYTES: usize = 64 * 1024;
pub const COPY_CHUNK: usize = 16 * 1024;

pub struct Request {
    pub path: String,
    pub payload: Vec<u8>,
    pub content_encoding: Option<String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ArgumentError {
    Bad,
    OutOfMemory,
}

impl ArgumentError {
    pub const fn code(self) -> u8 {
        match self {
            ArgumentError::Bad => CODE_BAD_ARGUMENT,
            ArgumentError::OutOfMemory => CODE_OUT_OF_MEMORY,
        }
    }
}

pub fn parse_entry<F>(fetch: F) -> Vec<u8>
where
    F: FnOnce() -> Result<Request, ArgumentError>,
{
    parse_entry_with(fetch, fga_capture::parse)
}

pub fn parse_entry_with<F, P>(fetch: F, parse: P) -> Vec<u8>
where
    F: FnOnce() -> Result<Request, ArgumentError>,
    P: FnOnce(&str, &[u8], Option<&str>) -> Result<Vec<u8>, fga_capture::Refusal>,
{
    catch_panic(|| Ok::<_, String>(reply(fetch, parse))).unwrap_or_else(|_| vec![CODE_PANIC])
}

fn reply<F, P>(fetch: F, parse: P) -> Vec<u8>
where
    F: FnOnce() -> Result<Request, ArgumentError>,
    P: FnOnce(&str, &[u8], Option<&str>) -> Result<Vec<u8>, fga_capture::Refusal>,
{
    let request = match fetch() {
        Ok(request) => request,
        Err(error) => return vec![error.code()],
    };
    let result = parse(
        &request.path,
        &request.payload,
        request.content_encoding.as_deref(),
    );
    drop(request);
    match result {
        Ok(json) => json,
        Err(refusal) => vec![refusal.code()],
    }
}

pub fn copy_payload<R>(length: usize, mut read: R) -> Result<Vec<u8>, ArgumentError>
where
    R: FnMut(usize, &mut [jbyte]) -> Result<(), ArgumentError>,
{
    let mut payload: Vec<u8> = Vec::new();
    payload
        .try_reserve_exact(length)
        .map_err(|_| ArgumentError::OutOfMemory)?;
    let mut chunk = [0 as jbyte; COPY_CHUNK];
    while payload.len() < length {
        let start = payload.len();
        let window = chunk
            .get_mut(..(length - start).min(COPY_CHUNK))
            .ok_or(ArgumentError::Bad)?;
        read(start, window)?;
        payload.extend(window.iter().map(|&b| b as u8));
    }
    Ok(payload)
}

fn fetch_text(env: &mut JNIEnv, text: &JString) -> Result<String, ArgumentError> {
    if text.is_null() {
        return Err(ArgumentError::Bad);
    }
    let java = env.get_string(text).map_err(|_| ArgumentError::Bad)?;
    if java.to_bytes().len() > MAX_TEXT_BYTES {
        return Err(ArgumentError::Bad);
    }
    Ok(String::from(java))
}

fn fetch(
    env: &mut JNIEnv,
    path: &JString,
    payload: &JByteArray,
    content_encoding: &JString,
) -> Result<Request, ArgumentError> {
    let path = fetch_text(env, path)?;
    let content_encoding = if content_encoding.is_null() {
        None
    } else {
        Some(fetch_text(env, content_encoding)?)
    };
    if payload.is_null() {
        return Err(ArgumentError::Bad);
    }
    let length = env
        .get_array_length(payload)
        .map_err(|_| ArgumentError::Bad)?;
    let length = usize::try_from(length).map_err(|_| ArgumentError::Bad)?;
    let payload = copy_payload(length, |start, window| {
        let start = i32::try_from(start).map_err(|_| ArgumentError::Bad)?;
        env.get_byte_array_region(payload, start, window)
            .map_err(|_| ArgumentError::Bad)
    })?;
    Ok(Request {
        path,
        payload,
        content_encoding,
    })
}

pub(crate) fn clear_pending(env: &mut JNIEnv) -> Result<bool, ()> {
    match env.exception_check() {
        Ok(false) => Ok(false),
        Ok(true) | Err(_) => env.exception_clear().map(|()| true).map_err(|_| ()),
    }
}

fn one_byte(env: &mut JNIEnv, code: u8) -> jbyteArray {
    if clear_pending(env).is_err() {
        return std::ptr::null_mut();
    }
    match env.byte_array_from_slice(&[code]) {
        Ok(array) => array.into_raw(),
        Err(_) => {
            let _ = clear_pending(env);
            std::ptr::null_mut()
        }
    }
}

fn to_java_bytes(env: &mut JNIEnv, reply: Vec<u8>) -> (jbyteArray, bool) {
    match clear_pending(env) {
        Ok(false) => {}
        Ok(true) => {
            drop(reply);
            return (one_byte(env, CODE_BAD_ARGUMENT), false);
        }
        Err(()) => return (std::ptr::null_mut(), false),
    }
    let single = reply.len() == 1;
    let built = env.byte_array_from_slice(&reply);
    drop(reply);
    match built {
        Ok(array) => (array.into_raw(), true),
        Err(_) if single => {
            let _ = clear_pending(env);
            (std::ptr::null_mut(), false)
        }
        Err(_) => (one_byte(env, CODE_OUT_OF_MEMORY), false),
    }
}

pub(crate) trait JavaOut {
    type Array: Copy;
    fn bytes(&mut self, reply: Vec<u8>) -> (Self::Array, bool);
    fn code(&mut self, code: u8) -> Self::Array;
    fn clear(&mut self);
    fn nothing(&mut self) -> Self::Array;
}

impl JavaOut for JNIEnv<'_> {
    type Array = jbyteArray;

    fn bytes(&mut self, reply: Vec<u8>) -> (jbyteArray, bool) {
        to_java_bytes(self, reply)
    }

    fn code(&mut self, code: u8) -> jbyteArray {
        one_byte(self, code)
    }

    fn clear(&mut self) {
        let _ = clear_pending(self);
    }

    fn nothing(&mut self) -> jbyteArray {
        std::ptr::null_mut()
    }
}

pub(crate) fn deliver_on<O: JavaOut>(out: &mut O, reply: Vec<u8>) -> (O::Array, bool) {
    if let Ok(made) = catch_panic(|| Ok::<_, String>(out.bytes(reply))) {
        return made;
    }
    if let Ok(array) = catch_panic(|| Ok::<_, String>(out.code(CODE_PANIC))) {
        return (array, false);
    }
    let _ = catch_panic(|| {
        out.clear();
        Ok::<_, String>(())
    });
    (out.nothing(), false)
}

pub(crate) fn deliver(env: &mut JNIEnv, reply: Vec<u8>) -> jbyteArray {
    deliver_on(env, reply).0
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCapture_parse<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    path: JString<'local>,
    payload: JByteArray<'local>,
    content_encoding: JString<'local>,
) -> jbyteArray {
    let reply = parse_entry(|| fetch(&mut env, &path, &payload, &content_encoding));
    deliver(&mut env, reply)
}

#[cfg(test)]
mod tests {
    use super::{
        ArgumentError, CODE_BAD_ARGUMENT, CODE_OUT_OF_MEMORY, CODE_PANIC, COPY_CHUNK, Request,
        copy_payload, parse_entry, parse_entry_with,
    };
    use fga_capture::Refusal;
    use std::io::Write;

    fn request(path: &str, payload: &[u8], encoding: Option<&str>) -> Request {
        Request {
            path: path.to_owned(),
            payload: payload.to_vec(),
            content_encoding: encoding.map(str::to_owned),
        }
    }

    const ALL_REFUSALS: [Refusal; 10] = [
        Refusal::UnsupportedEncoding,
        Refusal::DecompressionFailed,
        Refusal::DecodedTooLarge,
        Refusal::OutputTooLarge,
        Refusal::NestingTooDeep,
        Refusal::MalformedJson,
        Refusal::NotAnObject,
        Refusal::Internal,
        Refusal::TooManyEncodings,
        Refusal::OutOfMemory,
    ];

    #[test]
    fn success_is_the_parser_output_unchanged() {
        let body = br#"{"cache":{"updated":{"userItem":[{"itemId":1,"num":2}]}}}"#;
        let expected = fga_capture::parse("home/top", body, None).unwrap();
        let reply = parse_entry(|| Ok(request("home/top", body, None)));
        assert_eq!(reply, expected);
        assert_eq!(reply.first(), Some(&b'{'));
        assert!(reply.len() > 1);
    }

    #[test]
    fn success_passes_the_encoding() {
        let mut encoder =
            flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
        encoder.write_all(br#"{"response":[]}"#).unwrap();
        let body = encoder.finish().unwrap();
        let expected = fga_capture::parse("home/top", &body, Some("deflate")).unwrap();
        assert_eq!(
            parse_entry(|| Ok(request("home/top", &body, Some("deflate")))),
            expected
        );
        assert_eq!(
            parse_entry(|| Ok(request("home/top", &body, None))),
            vec![Refusal::MalformedJson.code()]
        );
    }

    #[test]
    fn real_refusals_are_one_byte_codes() {
        let cases: [(&[u8], Option<&str>, Refusal); 4] = [
            (b"{}", Some("br"), Refusal::UnsupportedEncoding),
            (b"\x78\x9c\x00", Some("gzip"), Refusal::DecompressionFailed),
            (b"[1]", None, Refusal::NotAnObject),
            (b"{\"a\":", None, Refusal::MalformedJson),
        ];
        for (body, encoding, refusal) in cases {
            assert_eq!(
                parse_entry(|| Ok(request("home/top", body, encoding))),
                vec![refusal.code()],
                "{refusal:?}"
            );
        }
    }

    #[test]
    fn every_refusal_code_is_its_own_byte() {
        let mut seen = Vec::new();
        for refusal in ALL_REFUSALS {
            let reply = parse_entry_with(
                || Ok(request("home/top", b"{}", None)),
                |_, _, _| Err(refusal),
            );
            assert_eq!(reply, vec![refusal.code()]);
            seen.push(refusal.code());
        }
        assert_eq!(seen, (2..=11).collect::<Vec<u8>>());
    }

    #[test]
    fn a_panic_in_the_parse_is_code_100() {
        let reply = parse_entry_with(
            || Ok(request("home/top", b"{}", None)),
            |_, _, _| panic!("parse"),
        );
        assert_eq!(reply, vec![CODE_PANIC]);
    }

    #[test]
    fn a_panic_in_the_fetch_is_code_100() {
        let reply = parse_entry(|| panic!("fetch"));
        assert_eq!(reply, vec![CODE_PANIC]);
    }

    #[test]
    fn a_bad_argument_is_code_101_and_does_not_parse() {
        let reply = parse_entry_with(
            || Err(ArgumentError::Bad),
            |_, _, _| -> Result<Vec<u8>, Refusal> { panic!("must not parse") },
        );
        assert_eq!(reply, vec![CODE_BAD_ARGUMENT]);
    }

    #[test]
    fn a_failed_payload_allocation_is_code_11_and_does_not_parse() {
        let reply = parse_entry_with(
            || {
                Ok(request(
                    "login/top",
                    &copy_payload(isize::MAX as usize, |_, _| Ok(()))?,
                    None,
                ))
            },
            |_, _, _| -> Result<Vec<u8>, Refusal> { panic!("must not parse") },
        );
        assert_eq!(reply, vec![CODE_OUT_OF_MEMORY]);
        assert_eq!(CODE_OUT_OF_MEMORY, 11);
    }

    #[test]
    fn copy_payload_reads_in_chunks_and_keeps_every_byte() {
        let length = COPY_CHUNK * 2 + 5;
        let source: Vec<i8> = (0..length).map(|i| (i % 251) as u8 as i8).collect();
        let mut starts = Vec::new();
        let copied = copy_payload(length, |start, window| {
            starts.push((start, window.len()));
            window.copy_from_slice(&source[start..start + window.len()]);
            Ok(())
        })
        .unwrap();
        assert_eq!(
            starts,
            vec![
                (0, COPY_CHUNK),
                (COPY_CHUNK, COPY_CHUNK),
                (COPY_CHUNK * 2, 5)
            ]
        );
        assert_eq!(copied.len(), length);
        assert!(copied.iter().zip(&source).all(|(&a, &b)| a == b as u8));
        assert_eq!(copied.capacity(), length);
    }

    #[test]
    fn copy_payload_stops_at_a_failed_read() {
        let mut calls = 0;
        let result = copy_payload(COPY_CHUNK * 3, |_, _| {
            calls += 1;
            if calls == 2 {
                Err(ArgumentError::Bad)
            } else {
                Ok(())
            }
        });
        assert_eq!(result, Err(ArgumentError::Bad));
        assert_eq!(calls, 2);
    }

    #[test]
    fn an_empty_payload_reads_nothing() {
        let copied = copy_payload(0, |_, _| panic!("no read")).unwrap();
        assert!(copied.is_empty());
        assert_eq!(
            parse_entry(|| Ok(request("home/top", &copied, None))),
            vec![Refusal::MalformedJson.code()]
        );
    }
}
