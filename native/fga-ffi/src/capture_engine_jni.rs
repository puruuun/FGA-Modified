// #952, docs/design/0027-capture-rust.md, docs/qa/capture-c2.md

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jbyteArray, jchar, jint, jlong, jsize};
use std::path::PathBuf;
use std::sync::OnceLock;

use crate::capture_jni::{
    ArgumentError, CODE_PANIC, JavaOut, MAX_TEXT_BYTES, clear_pending, copy_payload, deliver,
    deliver_on,
};
use crate::guard::catch_panic;
use fga_capture::engine::{Engine, EventQuery, IndexView, Reply};
use fga_capture::outside::Servers;
use fga_capture::reply::FinishPart;
use fga_capture::wtf8::Wtf8;

pub const MAX_TEXT_UNITS: usize = MAX_TEXT_BYTES;
pub const MAX_LIST: usize = 4096;
pub const MAX_LIST_UNITS: usize = 1 << 18;

static ENGINE: OnceLock<Engine> = OnceLock::new();

pub fn engine() -> &'static Engine {
    ENGINE.get_or_init(Engine::new)
}

pub fn with_engine<'e, G, C>(get: G, call: C) -> Vec<u8>
where
    G: FnOnce() -> &'e Engine,
    C: FnOnce(&'e Engine) -> Vec<u8>,
{
    match catch_panic(|| Ok::<_, String>(get())) {
        Ok(e) => call(e),
        Err(_) => vec![CODE_PANIC],
    }
}

pub(crate) fn deliver_parse<O: JavaOut, R: FnOnce(u64)>(
    out: &mut O,
    reply: Vec<u8>,
    release: R,
) -> O::Array {
    let handle = fga_capture::reply::parse_handle(&reply);
    let (array, reached) = deliver_on(out, reply);
    if !reached && let Some(handle) = handle {
        let _ = catch_panic(|| {
            release(handle);
            Ok::<_, String>(())
        });
    }
    array
}

pub fn list_budget_take(remaining: &mut usize, length: usize) -> Result<(), ArgumentError> {
    if length > MAX_TEXT_UNITS || length > *remaining {
        return Err(ArgumentError::Bad);
    }
    *remaining -= length;
    Ok(())
}

pub fn entry_with<A, F, C>(fetch: F, call: C) -> Vec<u8>
where
    F: FnOnce() -> Result<A, ArgumentError>,
    C: FnOnce(A) -> Reply,
{
    let answered = catch_panic(|| {
        Ok::<_, String>(match fetch() {
            Err(error) => vec![error.code()],
            Ok(arguments) => match call(arguments) {
                Ok(reply) => reply,
                Err(error) => vec![error.code()],
            },
        })
    });
    answered.unwrap_or_else(|_| vec![CODE_PANIC])
}

pub fn handle_of(value: jlong) -> Result<u64, ArgumentError> {
    u64::try_from(value).map_err(|_| ArgumentError::Bad)
}

pub fn index_of(value: jint) -> Result<usize, ArgumentError> {
    usize::try_from(value).map_err(|_| ArgumentError::Bad)
}

pub fn text_of(units: &[u16]) -> Result<String, ArgumentError> {
    let mut out = String::new();
    out.try_reserve_exact(units.len().saturating_mul(3))
        .map_err(|_| ArgumentError::OutOfMemory)?;
    for unit in char::decode_utf16(units.iter().copied()) {
        out.push(unit.map_err(|_| ArgumentError::Bad)?);
    }
    Ok(out)
}

pub fn wtf8_of(units: &[u16]) -> Result<Wtf8, ArgumentError> {
    Wtf8::from_utf16_within(units, MAX_TEXT_UNITS.saturating_mul(3)).map_err(|over| match over {
        fga_capture::meter::Over::TooLarge => ArgumentError::Bad,
        fga_capture::meter::Over::OutOfMemory => ArgumentError::OutOfMemory,
    })
}

pub fn pairs_of(list: Vec<String>) -> Result<Vec<(String, String)>, ArgumentError> {
    if !list.len().is_multiple_of(2) {
        return Err(ArgumentError::Bad);
    }
    let mut out: Vec<(String, String)> = Vec::new();
    out.try_reserve_exact(list.len() / 2)
        .map_err(|_| ArgumentError::OutOfMemory)?;
    let mut items = list.into_iter();
    while let (Some(key), Some(value)) = (items.next(), items.next()) {
        out.push((key, value));
    }
    Ok(out)
}

pub fn servers_of(list: Vec<String>) -> Result<Servers, ArgumentError> {
    let pairs = pairs_of(list)?;
    let mut out = Servers::new();
    out.try_reserve(pairs.len())
        .map_err(|_| ArgumentError::OutOfMemory)?;
    for (account, server) in pairs {
        out.insert(account, server);
    }
    Ok(out)
}

pub fn view_of(
    ids: Vec<String>,
    current: Vec<String>,
    server_current: Vec<String>,
) -> Result<IndexView, ArgumentError> {
    Ok(IndexView {
        ids,
        current,
        server_current: pairs_of(server_current)?,
    })
}

pub type HandleArgs = u64;
pub type ParseArgs = (String, Vec<u8>, Option<String>);
pub type DiagnoseArgs = (u64, String, i64);
pub type RosterArgs = (u64, String, bool, bool, i64);
pub type MergeArgs = (u64, String, bool, bool, bool, i64, bool);
pub type RunArgs = (u64, Option<String>, i64);
pub type OutsideArgs = (u64, Option<String>, Servers, i64, String);
pub type RestoreArgs = (usize, i64, bool);
pub type ScriptStartArgs = (bool, String, Servers, i64);
pub type RunStartArgs = (bool, String, IndexView);
pub type RunFinishArgs = (IndexView, Option<i32>);
pub type RunFinishPartArgs = (IndexView, Option<i32>, FinishPart);
pub type ReadStateArgs = (String, Option<u64>, bool);

pub fn open_entry_with<F: FnOnce() -> Result<String, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |root| e.open(&PathBuf::from(root)))
}

pub fn parse_entry_with<F: FnOnce() -> Result<ParseArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(path, payload, encoding)| {
        e.parse(&path, &payload, encoding.as_deref())
    })
}

pub fn release_entry_with<F: FnOnce() -> Result<HandleArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |handle| e.release(handle))
}

pub fn diagnose_entry_with<F: FnOnce() -> Result<DiagnoseArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(handle, server, now)| {
        e.diagnose(handle, &server, now)
    })
}

pub fn roster_entry_with<F: FnOnce() -> Result<RosterArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(handle, id, has_roster, allow_new, now)| {
        e.roster(handle, &id, has_roster, allow_new, now)
    })
}

pub fn write_roster_entry_with<F: FnOnce() -> Result<HandleArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |handle| e.write_roster(handle))
}

pub fn merge_entry_with<F: FnOnce() -> Result<MergeArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(
        fetch,
        |(handle, id, load_previous, in_index, current, now, exact)| {
            e.merge_with(handle, &id, load_previous, in_index, current, now, exact)
        },
    )
}

pub fn run_entry_with<F: FnOnce() -> Result<RunArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(handle, server, now)| {
        e.run(handle, server.as_deref(), now)
    })
}

pub fn outside_entry_with<F: FnOnce() -> Result<OutsideArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(handle, server, servers, now, period_id)| {
        e.outside(handle, server.as_deref(), &servers, now, &period_id)
    })
}

pub fn effect_entry_with<F: FnOnce() -> Result<usize, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |index| e.effect(index))
}

pub fn stopped_at_entry_with<F: FnOnce() -> Result<usize, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |index| e.stopped_at(index))
}

pub fn outside_load_entry_with<F: FnOnce() -> Result<Vec<String>, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |ids| e.outside_load(&ids))
}

pub fn restore_entry_with<F: FnOnce() -> Result<RestoreArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(index, summary_time, current)| {
        e.restore(index, summary_time, current)
    })
}

pub fn outside_set_running_entry_with<F: FnOnce() -> Result<(bool, i64), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(value, now)| e.outside_set_running(value, now))
}

pub fn outside_script_start_entry_with<F: FnOnce() -> Result<ScriptStartArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(battle, server, servers, now)| {
        e.outside_script_start(battle, &server, &servers, now)
    })
}

pub fn outside_script_end_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |()| e.outside_script_end())
}

pub fn outside_service_stop_entry_with<F: FnOnce() -> Result<i64, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |now| e.outside_service_stop(now))
}

pub fn outside_delete_entry_with<F: FnOnce() -> Result<String, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |id| e.outside_delete(&id))
}

pub fn outside_clear_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |()| e.outside_clear())
}

pub fn outside_delete_entry_entry_with<F: FnOnce() -> Result<Wtf8, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |entry_id| e.outside_delete_entry(&entry_id))
}

pub fn outside_publish_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |()| e.outside_publish())
}

pub fn outside_accounts_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |()| e.outside_accounts())
}

pub fn run_set_running_entry_with<F: FnOnce() -> Result<(bool, IndexView), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(value, view)| e.run_set_running(value, &view))
}

pub fn run_start_entry_with<F: FnOnce() -> Result<RunStartArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(vpn_running, server, view)| {
        e.run_start(vpn_running, &server, &view)
    })
}

pub fn run_stop_collection_entry_with<F: FnOnce() -> Result<IndexView, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |view| e.run_stop_collection(&view))
}

pub fn run_finish_entry_with<F: FnOnce() -> Result<RunFinishArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(view, times_ran)| e.run_finish(&view, times_ran))
}

pub fn finish_part_of(value: jint) -> Result<FinishPart, ArgumentError> {
    match value {
        0 => Ok(FinishPart::Finished),
        1 => Ok(FinishPart::Gains),
        _ => Err(ArgumentError::Bad),
    }
}

pub fn run_finish_part_entry_with<F: FnOnce() -> Result<RunFinishPartArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(view, times_ran, part)| {
        e.run_finish_part(&view, times_ran, part)
    })
}

pub fn run_discard_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |()| e.run_discard())
}

pub fn adopt_folder_entry_with<F: FnOnce() -> Result<(String, i64), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(name, now)| e.adopt_folder(&name, now))
}

pub fn load_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(e: &Engine, fetch: F) -> Vec<u8> {
    entry_with(fetch, |()| e.load())
}

pub fn load_folder_entry_with<F: FnOnce() -> Result<String, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |name| e.load_folder(&name))
}

pub fn write_diagnostic_entry_with<F: FnOnce() -> Result<HandleArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |handle| e.write_diagnostic(handle))
}

pub fn prefetch_entry_with<F: FnOnce() -> Result<String, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |id| e.prefetch(&id))
}

pub fn save_state_entry_with<F: FnOnce() -> Result<String, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |id| e.save_state(&id))
}

pub fn retain_entry_with<F: FnOnce() -> Result<Vec<String>, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |keep| e.retain(&keep))
}

pub fn drop_account_entry_with<F: FnOnce() -> Result<String, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |id| e.drop_account(&id))
}

pub fn clear_accounts_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |()| e.clear_accounts())
}

pub fn read_state_entry_with<F: FnOnce() -> Result<ReadStateArgs, ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |(id, known, disk)| e.read_state(&id, known, disk))
}

pub fn read_event_state_entry_with<F: FnOnce() -> Result<ReadStateArgs, ArgumentError>>(
    e: &Engine,
    code: jint,
    fetch: F,
) -> Vec<u8> {
    entry_with(
        || {
            let query = match code {
                1 => EventQuery::Info,
                2 => EventQuery::Missions,
                3 => EventQuery::Names,
                4 => EventQuery::MissionProgress,
                5 => EventQuery::NamesKr,
                6 => EventQuery::NamesJp,
                7 => EventQuery::Running,
                8 => EventQuery::RunningMissions,
                _ => return Err(ArgumentError::Bad),
            };
            Ok((fetch()?, query))
        },
        |((id, known, disk), query)| e.read_event_state(&id, known, disk, query),
    )
}

pub fn status_entry_with<F: FnOnce() -> Result<(), ArgumentError>>(
    e: &Engine,
    fetch: F,
) -> Vec<u8> {
    entry_with(fetch, |()| e.status())
}

fn after_call(env: &mut JNIEnv) -> Result<(), ArgumentError> {
    match clear_pending(env) {
        Ok(false) => Ok(()),
        Ok(true) | Err(()) => Err(ArgumentError::Bad),
    }
}

fn fetch_units(env: &mut JNIEnv, text: &JString) -> Result<Vec<u16>, ArgumentError> {
    fetch_units_admitted(env, text, |length| {
        if length > MAX_TEXT_UNITS {
            Err(ArgumentError::Bad)
        } else {
            Ok(())
        }
    })
}

fn fetch_units_admitted(
    env: &mut JNIEnv,
    text: &JString,
    admit: impl FnOnce(usize) -> Result<(), ArgumentError>,
) -> Result<Vec<u16>, ArgumentError> {
    if text.is_null() {
        return Err(ArgumentError::Bad);
    }
    let raw = env.get_native_interface();
    let string = text.as_raw();
    // SAFETY: `raw` is the JNIEnv of the thread running this native method, valid for the whole call, and the JVM fills its function table before any native method runs.
    let length_fn = unsafe { (**raw).GetStringLength }.ok_or(ArgumentError::Bad)?;
    // SAFETY: `string` is a live, non-null local reference to a java.lang.String passed into this native method.
    let length = unsafe { length_fn(raw, string) };
    after_call(env)?;
    let length = usize::try_from(length).map_err(|_| ArgumentError::Bad)?;
    admit(length)?;
    let mut units: Vec<jchar> = Vec::new();
    units
        .try_reserve_exact(length)
        .map_err(|_| ArgumentError::OutOfMemory)?;
    units.resize(length, 0);
    let count = jsize::try_from(length).map_err(|_| ArgumentError::Bad)?;
    // SAFETY: as above, the function table of the current thread's JNIEnv.
    let region_fn = unsafe { (**raw).GetStringRegion }.ok_or(ArgumentError::Bad)?;
    // SAFETY: `units` holds `length` initialised jchar slots and `length` is the string's own length, so the region [0, length) is in bounds and the write stays inside the buffer.
    unsafe { region_fn(raw, string, 0, count, units.as_mut_ptr()) };
    after_call(env)?;
    Ok(units)
}

fn fetch_text(env: &mut JNIEnv, text: &JString) -> Result<String, ArgumentError> {
    text_of(&fetch_units(env, text)?)
}

fn fetch_optional(env: &mut JNIEnv, text: &JString) -> Result<Option<String>, ArgumentError> {
    if text.is_null() {
        return Ok(None);
    }
    fetch_text(env, text).map(Some)
}

fn fetch_list(env: &mut JNIEnv, array: &JObjectArray) -> Result<Vec<String>, ArgumentError> {
    if array.is_null() {
        return Err(ArgumentError::Bad);
    }
    let length = env
        .get_array_length(array)
        .map_err(|_| ArgumentError::Bad)?;
    let length = usize::try_from(length).map_err(|_| ArgumentError::Bad)?;
    if length > MAX_LIST {
        return Err(ArgumentError::Bad);
    }
    let mut out: Vec<String> = Vec::new();
    out.try_reserve_exact(length)
        .map_err(|_| ArgumentError::OutOfMemory)?;
    let mut remaining = MAX_LIST_UNITS;
    for at in 0..length {
        let index = jsize::try_from(at).map_err(|_| ArgumentError::Bad)?;
        let item = env
            .get_object_array_element(array, index)
            .map_err(|_| ArgumentError::Bad)?;
        let text = JString::from(item);
        let fetched =
            fetch_units_admitted(env, &text, |units| list_budget_take(&mut remaining, units))
                .and_then(|units| text_of(&units));
        env.delete_local_ref(text).map_err(|_| ArgumentError::Bad)?;
        out.push(fetched?);
    }
    Ok(out)
}

fn fetch_payload(env: &mut JNIEnv, payload: &JByteArray) -> Result<Vec<u8>, ArgumentError> {
    if payload.is_null() {
        return Err(ArgumentError::Bad);
    }
    let length = env
        .get_array_length(payload)
        .map_err(|_| ArgumentError::Bad)?;
    let length = usize::try_from(length).map_err(|_| ArgumentError::Bad)?;
    copy_payload(length, |start, window| {
        let start = i32::try_from(start).map_err(|_| ArgumentError::Bad)?;
        env.get_byte_array_region(payload, start, window)
            .map_err(|_| ArgumentError::Bad)
    })
}

fn flag(value: jboolean) -> bool {
    value != 0
}

fn fetch_state_args(
    env: &mut JNIEnv,
    id: &JString,
    known: jlong,
    disk: jboolean,
) -> Result<ReadStateArgs, ArgumentError> {
    Ok((
        fetch_text(env, id)?,
        u64::try_from(known).ok().filter(|&g| g > 0),
        flag(disk),
    ))
}

fn fetch_view(
    env: &mut JNIEnv,
    ids: &JObjectArray,
    current: &JObjectArray,
    server_current: &JObjectArray,
) -> Result<IndexView, ArgumentError> {
    let ids = fetch_list(env, ids)?;
    let current = fetch_list(env, current)?;
    let server_current = fetch_list(env, server_current)?;
    view_of(ids, current, server_current)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_open<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    root: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        open_entry_with(e, || fetch_text(&mut env, &root))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_parse<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    path: JString<'l>,
    payload: JByteArray<'l>,
    content_encoding: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        parse_entry_with(e, || {
            Ok((
                fetch_text(&mut env, &path)?,
                fetch_payload(&mut env, &payload)?,
                fetch_optional(&mut env, &content_encoding)?,
            ))
        })
    });
    deliver_parse(&mut env, reply, |handle| {
        let _ = with_engine(engine, |e| release_entry_with(e, || Ok(handle)));
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_release<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| release_entry_with(e, || handle_of(handle)));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_diagnose<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
    server: JString<'l>,
    now: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        diagnose_entry_with(e, || {
            Ok((handle_of(handle)?, fetch_text(&mut env, &server)?, now))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_roster<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
    id: JString<'l>,
    has_roster: jboolean,
    allow_new: jboolean,
    now: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        roster_entry_with(e, || {
            Ok((
                handle_of(handle)?,
                fetch_text(&mut env, &id)?,
                flag(has_roster),
                flag(allow_new),
                now,
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_writeRoster<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| write_roster_entry_with(e, || handle_of(handle)));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_merge<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
    id: JString<'l>,
    load_previous: jboolean,
    in_index: jboolean,
    current: jboolean,
    now: jlong,
    exact: jboolean,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        merge_entry_with(e, || {
            Ok((
                handle_of(handle)?,
                fetch_text(&mut env, &id)?,
                flag(load_previous),
                flag(in_index),
                flag(current),
                now,
                flag(exact),
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_run<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
    server: JString<'l>,
    now: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        run_entry_with(e, || {
            Ok((handle_of(handle)?, fetch_optional(&mut env, &server)?, now))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outside<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
    server: JString<'l>,
    servers: JObjectArray<'l>,
    now: jlong,
    period_id: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        outside_entry_with(e, || {
            Ok((
                handle_of(handle)?,
                fetch_optional(&mut env, &server)?,
                servers_of(fetch_list(&mut env, &servers)?)?,
                now,
                fetch_text(&mut env, &period_id)?,
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_effect<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    index: jint,
) -> jbyteArray {
    let reply = with_engine(engine, |e| effect_entry_with(e, || index_of(index)));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_stoppedAt<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    index: jint,
) -> jbyteArray {
    let reply = with_engine(engine, |e| stopped_at_entry_with(e, || index_of(index)));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideLoad<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    ids: JObjectArray<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        outside_load_entry_with(e, || fetch_list(&mut env, &ids))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_restore<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    index: jint,
    summary_time: jlong,
    current: jboolean,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        restore_entry_with(e, || Ok((index_of(index)?, summary_time, flag(current))))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideSetRunning<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    value: jboolean,
    now: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        outside_set_running_entry_with(e, || Ok((flag(value), now)))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideScriptStart<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    battle: jboolean,
    server: JString<'l>,
    servers: JObjectArray<'l>,
    now: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        outside_script_start_entry_with(e, || {
            Ok((
                flag(battle),
                fetch_text(&mut env, &server)?,
                servers_of(fetch_list(&mut env, &servers)?)?,
                now,
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideScriptEnd<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| outside_script_end_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideServiceStop<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    now: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| outside_service_stop_entry_with(e, || Ok(now)));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideDelete<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    id: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        outside_delete_entry_with(e, || fetch_text(&mut env, &id))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideClear<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| outside_clear_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideDeleteEntry<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    entry_id: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        outside_delete_entry_entry_with(e, || wtf8_of(&fetch_units(&mut env, &entry_id)?))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsidePublish<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| outside_publish_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_outsideAccounts<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| outside_accounts_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_runSetRunning<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    value: jboolean,
    ids: JObjectArray<'l>,
    current: JObjectArray<'l>,
    server_current: JObjectArray<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        run_set_running_entry_with(e, || {
            Ok((
                flag(value),
                fetch_view(&mut env, &ids, &current, &server_current)?,
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_runStart<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    vpn_running: jboolean,
    server: JString<'l>,
    ids: JObjectArray<'l>,
    current: JObjectArray<'l>,
    server_current: JObjectArray<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        run_start_entry_with(e, || {
            Ok((
                flag(vpn_running),
                fetch_text(&mut env, &server)?,
                fetch_view(&mut env, &ids, &current, &server_current)?,
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_runStopCollection<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    ids: JObjectArray<'l>,
    current: JObjectArray<'l>,
    server_current: JObjectArray<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        run_stop_collection_entry_with(e, || fetch_view(&mut env, &ids, &current, &server_current))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_runFinish<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    ids: JObjectArray<'l>,
    current: JObjectArray<'l>,
    server_current: JObjectArray<'l>,
    has_times: jboolean,
    times_ran: jint,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        run_finish_entry_with(e, || {
            Ok((
                fetch_view(&mut env, &ids, &current, &server_current)?,
                flag(has_times).then_some(times_ran),
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_runFinishPart<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    ids: JObjectArray<'l>,
    current: JObjectArray<'l>,
    server_current: JObjectArray<'l>,
    has_times: jboolean,
    times_ran: jint,
    part: jint,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        run_finish_part_entry_with(e, || {
            Ok((
                fetch_view(&mut env, &ids, &current, &server_current)?,
                flag(has_times).then_some(times_ran),
                finish_part_of(part)?,
            ))
        })
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_runDiscard<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| run_discard_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_adoptFolder<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    name: JString<'l>,
    now: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        adopt_folder_entry_with(e, || Ok((fetch_text(&mut env, &name)?, now)))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_load<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| load_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_loadFolder<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    name: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        load_folder_entry_with(e, || fetch_text(&mut env, &name))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_writeDiagnostic<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    handle: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        write_diagnostic_entry_with(e, || handle_of(handle))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_prefetch<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    id: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        prefetch_entry_with(e, || fetch_text(&mut env, &id))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_saveState<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    id: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        save_state_entry_with(e, || fetch_text(&mut env, &id))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_retain<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    keep: JObjectArray<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        retain_entry_with(e, || fetch_list(&mut env, &keep))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_dropAccount<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    id: JString<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        drop_account_entry_with(e, || fetch_text(&mut env, &id))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_clearAccounts<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| clear_accounts_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_readSummary<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    id: JString<'l>,
    generation: jlong,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        entry_with(
            || Ok((fetch_text(&mut env, &id)?, handle_of(generation)?)),
            |(id, generation)| e.read_summary(&id, generation),
        )
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_readState<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    id: JString<'l>,
    known: jlong,
    disk: jboolean,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        read_state_entry_with(e, || fetch_state_args(&mut env, &id, known, disk))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_readEventState<
    'l,
>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
    id: JString<'l>,
    known: jlong,
    disk: jboolean,
    query: jint,
) -> jbyteArray {
    let reply = with_engine(engine, |e| {
        read_event_state_entry_with(e, query, || fetch_state_args(&mut env, &id, known, disk))
    });
    deliver(&mut env, reply)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustCaptureEngine_status<'l>(
    mut env: JNIEnv<'l>,
    _this: JObject<'l>,
) -> jbyteArray {
    let reply = with_engine(engine, |e| status_entry_with(e, || Ok(())));
    deliver(&mut env, reply)
}

#[cfg(test)]
#[path = "capture_engine_jni/tests.rs"]
mod tests;
