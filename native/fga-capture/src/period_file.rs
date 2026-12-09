use crate::DEFAULT_READ_SIZE;
use crate::battle::Ordered;
use crate::budget::Budget;
use crate::decode::SliceSource;
use crate::delta::{AccountDelta, LongMap};
use crate::element::{is_primitive, owned};
use crate::json;
use crate::meter::{Meter, Over};
use crate::period::{
    ChangeSource, Fields, Group, LoginBreakdown, LoginTopServant, OutsidePeriod, SourceDelta,
    bounded, long, period_json, string,
};
use crate::response::Text;
use crate::state::{READ_LIMIT, STATE_CAP, temp_path};
use crate::store::{ARR, LIT, OBJ, STR, Store, key_end};
use crate::text;
use crate::view::Selection;
use crate::write::{self, Count, Sink, Writer, items, occurrences, tag};
use std::io::{self, Read, Write};
use std::path::Path;
use std::sync::Arc;

pub const PERIOD_FILE: &str = "outside-period.json";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Pending {
    pub id: String,
    pub period: Arc<OutsidePeriod>,
    pub baseline: Vec<(Text, Text)>,
    pub baseline_time: i64,
}

impl Pending {
    pub fn held_bytes(&self) -> usize {
        self.baseline
            .iter()
            .map(|(n, t)| n.len().saturating_add(t.len()))
            .fold(self.period.held_bytes(), usize::saturating_add)
            .saturating_add(self.id.capacity())
    }

    pub fn writable(&self) -> bool {
        !self
            .baseline
            .iter()
            .any(|(_, rows)| rows.as_slice() == b"null")
    }

    pub fn to_bytes(&self) -> Result<Vec<u8>, PeriodFailure> {
        if !self.writable() {
            return Err(PeriodFailure::Unwritable);
        }
        Ok(bounded(&PendingJson(self))?)
    }

    pub fn write_to<W: Write>(&self, out: &mut W) -> io::Result<()> {
        if !self.writable() {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "null baseline table",
            ));
        }
        let mut sink = IoSink { out, error: None };
        PendingJson(self).write(&mut sink);
        match sink.error {
            Some(error) => Err(error),
            None => Ok(()),
        }
    }
}

struct IoSink<'w, W: Write> {
    out: &'w mut W,
    error: Option<io::Error>,
}

impl<W: Write> Sink for IoSink<'_, W> {
    fn put(&mut self, bytes: &[u8]) {
        if self.error.is_none()
            && let Err(error) = self.out.write_all(bytes)
        {
            self.error = Some(error);
        }
    }
}

struct PendingJson<'p>(&'p Pending);

impl Writer for PendingJson<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        let pending = self.0;
        let mut f = Fields::open(sink);
        string(f.key("id"), &pending.id);
        period_json(f.key("period"), &pending.period);
        if !pending.baseline.is_empty() {
            let out = f.key("resourceBaseline");
            out.put(b"{");
            for (i, (name, rows)) in pending.baseline.iter().enumerate() {
                if i > 0 {
                    out.put(b",");
                }
                out.put(b"\"");
                out.put(name);
                out.put(b"\":");
                out.put(rows);
            }
            out.put(b"}");
        }
        if pending.baseline_time != 0 {
            long(f.key("baselineTime"), pending.baseline_time);
        }
        f.close();
    }
}

pub fn write_period_file(target: &Path, pending: &Pending) -> io::Result<()> {
    if let Some(parent) = target.parent()
        && !parent.is_dir()
    {
        std::fs::create_dir_all(parent)?;
    }
    if !pending.writable() {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "null baseline table",
        ));
    }
    let temp = temp_path(target);
    {
        let mut out = io::BufWriter::new(std::fs::File::create(&temp)?);
        pending.write_to(&mut out)?;
        out.flush()?;
    }
    std::fs::rename(&temp, target)
}

pub fn delete_period_file(target: &Path) -> io::Result<()> {
    match std::fs::symlink_metadata(target) {
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
        Err(error) => Err(error),
        Ok(meta) if meta.is_dir() => std::fs::remove_dir(target),
        Ok(_) => std::fs::remove_file(target),
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PeriodFailure {
    Unreadable,
    Unwritable,
    TooLarge,
    OutOfMemory,
}

impl From<Over> for PeriodFailure {
    fn from(over: Over) -> PeriodFailure {
        match over {
            Over::TooLarge => PeriodFailure::TooLarge,
            Over::OutOfMemory => PeriodFailure::OutOfMemory,
        }
    }
}

#[derive(Debug, PartialEq, Eq)]
pub enum ReadPeriod {
    Missing,
    Loaded(Pending),
    Failed(PeriodFailure),
}

#[derive(Clone, Copy, Debug)]
pub struct PeriodLimits {
    pub read_limit: u64,
    pub cap: usize,
}

impl Default for PeriodLimits {
    fn default() -> PeriodLimits {
        PeriodLimits {
            read_limit: READ_LIMIT,
            cap: STATE_CAP,
        }
    }
}

pub fn read_period_file(path: &Path) -> ReadPeriod {
    read_period_file_with(path, PeriodLimits::default())
}

pub fn read_period_file_with(path: &Path, limits: PeriodLimits) -> ReadPeriod {
    let Ok(meta) = std::fs::metadata(path) else {
        return ReadPeriod::Missing;
    };
    if !meta.is_file() {
        return ReadPeriod::Missing;
    }
    read_sized(meta.len(), limits, |bytes| {
        std::fs::File::open(path)?
            .take(limits.read_limit.saturating_add(1))
            .read_to_end(bytes)
    })
}

fn read_sized(
    len: u64,
    limits: PeriodLimits,
    read: impl FnOnce(&mut Vec<u8>) -> std::io::Result<usize>,
) -> ReadPeriod {
    if len > limits.read_limit {
        return ReadPeriod::Failed(PeriodFailure::TooLarge);
    }
    let Ok(wanted) = usize::try_from(len) else {
        return ReadPeriod::Failed(PeriodFailure::TooLarge);
    };
    let mut bytes = Vec::new();
    if bytes.try_reserve_exact(wanted).is_err() {
        return ReadPeriod::Failed(PeriodFailure::OutOfMemory);
    }
    if read(&mut bytes).is_err() {
        return ReadPeriod::Failed(PeriodFailure::Unreadable);
    }
    match read_period_with(&bytes, limits) {
        Ok(pending) => ReadPeriod::Loaded(pending),
        Err(failure) => ReadPeriod::Failed(failure),
    }
}

pub fn read_period(bytes: &[u8]) -> Result<Pending, PeriodFailure> {
    read_period_with(bytes, PeriodLimits::default())
}

pub fn read_period_with(bytes: &[u8], limits: PeriodLimits) -> Result<Pending, PeriodFailure> {
    if bytes.len() as u64 > limits.read_limit {
        return Err(PeriodFailure::TooLarge);
    }
    let budget = Budget::new(
        usize::try_from(limits.read_limit)
            .unwrap_or(usize::MAX)
            .saturating_mul(4),
    );
    let source = Box::new(SliceSource::new(bytes));
    let mut reader = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget)
        .map_err(|_| PeriodFailure::OutOfMemory)?;
    let mut store = Store::new(&budget);
    let read = json::read(&mut reader, &mut store, &Selection::whole());
    reader.release(&budget);
    match read {
        Ok(()) => {}
        Err(json::Fail::OutOfMemory) => return Err(PeriodFailure::OutOfMemory),
        Err(_) => return Err(PeriodFailure::Unreadable),
    }
    decoded(&mut Meter::new(limits.cap), &store.tape, pending)
}

fn decoded<T>(
    m: &mut Meter,
    tape: &[u8],
    part: impl Fn(&mut Meter, &[u8]) -> Decoded<T>,
) -> Result<T, PeriodFailure> {
    match part(m, tape) {
        Ok(value) => Ok(value),
        Err(Bad::Over(over)) => Err(over.into()),
        Err(Bad::Shape) => Err(PeriodFailure::Unreadable),
    }
}

enum Bad {
    Shape,
    Over(Over),
}

impl From<Over> for Bad {
    fn from(over: Over) -> Bad {
        Bad::Over(over)
    }
}

type Decoded<T> = Result<T, Bad>;

fn scalar_text(tape: &[u8], at: usize) -> &[u8] {
    let stop = key_end(tape, at + 1);
    tape.get(at + 1..stop).unwrap_or_default()
}

fn is_null(tape: &[u8], at: usize) -> bool {
    tag(tape, at) == LIT && scalar_text(tape, at) == b"null"
}

fn quoted_long(inner: &[u8]) -> Option<i64> {
    let mut quoted = Vec::new();
    quoted
        .try_reserve_exact(inner.len().saturating_add(2))
        .ok()?;
    quoted.push(b'"');
    quoted.extend_from_slice(inner);
    quoted.push(b'"');
    crate::canon::element_long(&quoted)
}

fn d_long(tape: &[u8], at: usize) -> Decoded<i64> {
    match tag(tape, at) {
        LIT => crate::canon::element_long(scalar_text(tape, at)).ok_or(Bad::Shape),
        STR => quoted_long(scalar_text(tape, at)).ok_or(Bad::Shape),
        _ => Err(Bad::Shape),
    }
}

fn d_string(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<String> {
    if tag(tape, at) != STR {
        return Err(Bad::Shape);
    }
    let raw = scalar_text(tape, at);
    m.exact::<u8>(raw.len().saturating_add(8))?;
    Ok(String::from_utf8_lossy(&owned(raw)).into_owned())
}

fn d_bool(tape: &[u8], at: usize) -> Decoded<bool> {
    if !is_primitive(tape, at) {
        return Err(Bad::Shape);
    }
    let text = scalar_text(tape, at);
    if text.eq_ignore_ascii_case(b"true") {
        Ok(true)
    } else if text.eq_ignore_ascii_case(b"false") {
        Ok(false)
    } else {
        Err(Bad::Shape)
    }
}

fn d_object(tape: &[u8], at: usize) -> Decoded<usize> {
    if tag(tape, at) != OBJ {
        return Err(Bad::Shape);
    }
    Ok(at)
}

fn d_array(tape: &[u8], at: usize) -> Decoded<usize> {
    if tag(tape, at) != ARR {
        return Err(Bad::Shape);
    }
    Ok(at)
}

fn d_long_map(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<LongMap> {
    let mut map: Ordered<i64, i64> = Ordered::new();
    for e in occurrences(tape, d_object(tape, at)?) {
        let key = quoted_long(e.key).ok_or(Bad::Shape)?;
        let value = d_long(tape, e.value)?;
        *map.entry(m, key, value)? = value;
    }
    let mut out = m.exact(map.list.len())?;
    out.extend(map.list);
    Ok(out)
}

fn d_delta(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<AccountDelta> {
    let mut delta = AccountDelta::default();
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"items" => delta.items = d_long_map(m, tape, v)?,
            b"qp" => delta.qp = d_long(tape, v)?,
            b"mana" => delta.mana = d_long(tape, v)?,
            b"rarePri" => delta.rare_pri = d_long(tape, v)?,
            b"freeStone" => delta.free_stone = d_long(tape, v)?,
            b"chargeStone" => delta.charge_stone = d_long(tape, v)?,
            b"svts" => delta.svts = d_long_map(m, tape, v)?,
            b"commandCodes" => delta.command_codes = d_long_map(m, tape, v)?,
            b"friendPoint" => delta.friend_point = d_long(tape, v)?,
            _ => return Err(Bad::Shape),
        }
    }
    Ok(delta)
}

fn d_source(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<ChangeSource> {
    let mut group = None;
    let mut source = ChangeSource::new(Group::Other);
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"group" => {
                if tag(tape, v) != STR {
                    return Err(Bad::Shape);
                }
                group = Some(Group::from_name(&owned(scalar_text(tape, v))));
            }
            b"path" => {
                source.path = if is_null(tape, v) {
                    None
                } else {
                    Some(d_string(m, tape, v)?)
                };
            }
            b"script" => source.script = d_bool(tape, v)?,
            _ => return Err(Bad::Shape),
        }
    }
    source.group = group.ok_or(Bad::Shape)?;
    Ok(source)
}

fn d_source_delta(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<SourceDelta> {
    let mut source = None;
    let mut delta = None;
    let mut fruit_used = Vec::new();
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"source" => source = Some(d_source(m, tape, v)?),
            b"delta" => delta = Some(d_delta(m, tape, v)?),
            b"fruitUsed" => fruit_used = d_long_map(m, tape, v)?,
            _ => return Err(Bad::Shape),
        }
    }
    Ok(SourceDelta {
        source: source.ok_or(Bad::Shape)?,
        delta: delta.ok_or(Bad::Shape)?,
        fruit_used,
    })
}

fn d_top(tape: &[u8], at: usize) -> Decoded<Option<LoginTopServant>> {
    if is_null(tape, at) {
        return Ok(None);
    }
    let mut svt_id = None;
    let mut friend_point = None;
    for e in occurrences(tape, d_object(tape, at)?) {
        match e.key {
            b"svtId" => svt_id = Some(d_long(tape, e.value)?),
            b"friendPoint" => friend_point = Some(d_long(tape, e.value)?),
            _ => return Err(Bad::Shape),
        }
    }
    Ok(Some(LoginTopServant {
        svt_id: svt_id.ok_or(Bad::Shape)?,
        friend_point: friend_point.ok_or(Bad::Shape)?,
    }))
}

fn d_login(tape: &[u8], at: usize) -> Decoded<LoginBreakdown> {
    let mut login = LoginBreakdown::default();
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"at" => login.at = d_long(tape, v)?,
            b"friend" => login.friend = d_long(tape, v)?,
            b"follow" => login.follow = d_long(tape, v)?,
            b"recommend" => login.recommend = d_long(tape, v)?,
            b"normal" => login.normal = d_top(tape, v)?,
            b"event" => login.event = d_top(tape, v)?,
            b"grand" => login.grand = d_top(tape, v)?,
            _ => return Err(Bad::Shape),
        }
    }
    Ok(login)
}

fn d_period(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<OutsidePeriod> {
    let mut account_id = None;
    let mut started_at = None;
    let mut ended_at = None;
    let mut period = OutsidePeriod::new("", 0);
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"accountId" => account_id = Some(d_string(m, tape, v)?),
            b"startedAt" => started_at = Some(d_long(tape, v)?),
            b"endedAt" => ended_at = Some(d_long(tape, v)?),
            b"sources" => {
                let mut list = Vec::new();
                for item in items(tape, d_array(tape, v)?) {
                    let source = d_source_delta(m, tape, item)?;
                    m.push(&mut list, source)?;
                }
                period.sources = list;
            }
            b"total" => period.total = d_delta(m, tape, v)?,
            b"fruitUsed" => period.fruit_used = d_long_map(m, tape, v)?,
            b"logins" => {
                let mut list = Vec::new();
                for item in items(tape, d_array(tape, v)?) {
                    let login = d_login(tape, item)?;
                    m.push(&mut list, login)?;
                }
                period.logins = list;
            }
            _ => return Err(Bad::Shape),
        }
    }
    period.account_id = account_id.ok_or(Bad::Shape)?;
    period.started_at = started_at.ok_or(Bad::Shape)?;
    period.ended_at = ended_at.unwrap_or(period.started_at);
    Ok(period)
}

struct ValueAt<'t> {
    tape: &'t [u8],
    at: usize,
}

impl Writer for ValueAt<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        write::value(self.tape, self.at, sink);
    }
}

fn d_baseline(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<Vec<(Text, Text)>> {
    let mut list: Vec<(Text, Text)> = Vec::new();
    for e in occurrences(tape, d_object(tape, at)?) {
        let mut count = Count(0);
        let writer = ValueAt { tape, at: e.value };
        writer.write(&mut count);
        let size = usize::try_from(count.0).map_err(|_| Over::TooLarge)?;
        let mut rows = m.exact::<u8>(size)?;
        writer.write(&mut rows);
        let rows = m.arc(rows)?;
        let mut count = Count(0);
        write::text(e.key, &mut count);
        let mut key = m.exact::<u8>(usize::try_from(count.0).map_err(|_| Over::TooLarge)?)?;
        write::text(e.key, &mut key);
        match list
            .iter_mut()
            .find(|(n, _)| n.as_slice() == key.as_slice())
        {
            Some(slot) => slot.1 = rows,
            None => {
                let name = m.arc(key)?;
                m.push(&mut list, (name, rows))?;
            }
        }
    }
    Ok(list)
}

fn pending(m: &mut Meter, tape: &[u8]) -> Decoded<Pending> {
    let mut id = None;
    let mut period = None;
    let mut baseline = Vec::new();
    let mut baseline_time = 0;
    for e in occurrences(tape, d_object(tape, 0)?) {
        let v = e.value;
        match e.key {
            b"id" => id = Some(d_string(m, tape, v)?),
            b"period" => period = Some(d_period(m, tape, v)?),
            b"resourceBaseline" => baseline = d_baseline(m, tape, v)?,
            b"baselineTime" => baseline_time = d_long(tape, v)?,
            _ => return Err(Bad::Shape),
        }
    }
    Ok(Pending {
        id: id.ok_or(Bad::Shape)?,
        period: m.arc(period.ok_or(Bad::Shape)?)?,
        baseline,
        baseline_time,
    })
}

fn read_part<T>(
    bytes: &[u8],
    part: fn(&mut Meter, &[u8], usize) -> Decoded<T>,
) -> Result<T, PeriodFailure> {
    let budget = Budget::new(usize::try_from(READ_LIMIT).unwrap_or(usize::MAX));
    let source = Box::new(SliceSource::new(bytes));
    let mut reader = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget)
        .map_err(|_| PeriodFailure::OutOfMemory)?;
    let mut store = Store::new(&budget);
    let read = json::read(&mut reader, &mut store, &Selection::whole());
    reader.release(&budget);
    match read {
        Ok(()) => {}
        Err(json::Fail::OutOfMemory) => return Err(PeriodFailure::OutOfMemory),
        Err(_) => return Err(PeriodFailure::Unreadable),
    }
    decoded(&mut Meter::new(STATE_CAP), &store.tape, |m, tape| {
        part(m, tape, 0)
    })
}

pub fn read_outside_period(bytes: &[u8]) -> Result<OutsidePeriod, PeriodFailure> {
    read_part(bytes, d_period)
}

pub fn read_account_delta(bytes: &[u8]) -> Result<AccountDelta, PeriodFailure> {
    read_part(bytes, d_delta)
}

pub fn read_change_source(bytes: &[u8]) -> Result<ChangeSource, PeriodFailure> {
    read_part(bytes, d_source)
}

pub fn read_login_breakdown(bytes: &[u8]) -> Result<LoginBreakdown, PeriodFailure> {
    read_part(bytes, |_, tape, at| d_login(tape, at))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp(label: &str) -> std::path::PathBuf {
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir =
            std::env::temp_dir().join(format!("fga-period-{label}-{}-{nanos}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    const SMALL: &str = r#"{"id":"p","period":{"accountId":"7001","startedAt":1},"resourceBaseline":{"userItem":[{"itemId":100,"num":3}]}}"#;

    #[test]
    fn a_period_file_over_the_read_limit_is_refused_before_it_is_opened() {
        let limits = PeriodLimits {
            read_limit: 63,
            cap: STATE_CAP,
        };
        let refused = read_sized(64, limits, |_| panic!("the file was opened"));
        assert_eq!(refused, ReadPeriod::Failed(PeriodFailure::TooLarge));
        let mut opened = false;
        let read = read_sized(SMALL.len() as u64, PeriodLimits::default(), |bytes| {
            opened = true;
            bytes.extend_from_slice(SMALL.as_bytes());
            Ok(SMALL.len())
        });
        assert!(opened && matches!(read, ReadPeriod::Loaded(_)));
    }

    #[test]
    fn a_period_file_whose_buffer_cannot_be_reserved_is_out_of_memory() {
        let limits = PeriodLimits {
            read_limit: u64::MAX,
            cap: STATE_CAP,
        };
        let failed = read_sized(u64::MAX >> 2, limits, |_| panic!("the file was opened"));
        assert_eq!(failed, ReadPeriod::Failed(PeriodFailure::OutOfMemory));
    }

    #[test]
    fn a_period_file_over_the_read_limit_is_refused_before_it_is_parsed() {
        let dir = temp("limit");
        let path = dir.join(PERIOD_FILE);
        std::fs::write(&path, "x".repeat(64)).unwrap();
        let limits = PeriodLimits {
            read_limit: 63,
            cap: STATE_CAP,
        };
        assert_eq!(
            read_period_file_with(&path, limits),
            ReadPeriod::Failed(PeriodFailure::TooLarge)
        );
        assert_eq!(
            read_period_with(&[b' '; 64], limits),
            Err(PeriodFailure::TooLarge)
        );
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_baseline_over_the_account_cap_is_refused() {
        let limits = PeriodLimits {
            read_limit: READ_LIMIT,
            cap: 40,
        };
        assert_eq!(
            read_period_with(SMALL.as_bytes(), limits),
            Err(PeriodFailure::TooLarge)
        );
        assert!(read_period(SMALL.as_bytes()).is_ok());
    }

    #[test]
    fn a_failed_allocation_while_decoding_a_period_is_out_of_memory() {
        let failed = decoded(&mut Meter::new(usize::MAX), &[], |m, _| {
            m.exact::<u64>(usize::MAX / 8)?;
            Ok(())
        });
        assert_eq!(failed, Err(PeriodFailure::OutOfMemory));
        assert_eq!(PeriodFailure::from(Over::TooLarge), PeriodFailure::TooLarge);
    }

    #[test]
    fn a_missing_file_or_a_folder_reads_as_missing() {
        let dir = temp("missing");
        assert_eq!(
            read_period_file(&dir.join(PERIOD_FILE)),
            ReadPeriod::Missing
        );
        std::fs::create_dir_all(dir.join(PERIOD_FILE)).unwrap();
        assert_eq!(
            read_period_file(&dir.join(PERIOD_FILE)),
            ReadPeriod::Missing
        );
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_null_baseline_table_is_not_written() {
        let dir = temp("null");
        let pending = read_period(
            br#"{"id":"p","period":{"accountId":"7001","startedAt":1},"resourceBaseline":{"userItem":null}}"#,
        )
        .unwrap();
        assert_eq!(pending.to_bytes(), Err(PeriodFailure::Unwritable));
        let path = dir.join(PERIOD_FILE);
        assert!(write_period_file(&path, &pending).is_err());
        assert!(!path.exists() && !temp_path(&path).exists());
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_written_period_reads_back_to_the_same_bytes() {
        let dir = temp("round");
        let pending = read_period(SMALL.as_bytes()).unwrap();
        let path = dir.join("a").join(PERIOD_FILE);
        write_period_file(&path, &pending).unwrap();
        assert_eq!(std::fs::read(&path).unwrap(), SMALL.as_bytes());
        assert!(!temp_path(&path).exists());
        delete_period_file(&path).unwrap();
        delete_period_file(&path).unwrap();
        assert!(!path.exists());
        std::fs::remove_dir_all(dir).unwrap();
    }
}
