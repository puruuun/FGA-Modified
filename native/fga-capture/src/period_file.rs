use crate::MAX_NESTING;
use crate::battle::Ordered;
use crate::budget::Budget;
use crate::delta::{AccountDelta, LongMap};
use crate::element::is_primitive;
use crate::meter::{Meter, Over, arc_heap, inserted, pushed};
use crate::period::{
    ChangeSource, Fields, Group, LoginBreakdown, LoginTopServant, OutsidePeriod, SourceDelta,
    bounded, long, period_json,
};
use crate::response::Text;
use crate::state::{
    Fault, READ_LIMIT, READ_MEMORY, STATE_CAP, decode_need, digits, file_bytes, file_tape, scan,
    temp_path, text_charge,
};
use crate::store::{ARR, LIT, OBJ, STR, index_need, key_end};
use crate::write::{self, Count, Sink, Writer, items, occurrences, tag};
use crate::wtf8::Wtf8;
use std::collections::HashMap;
use std::io::{self, Read, Write};
use std::mem::size_of;
use std::path::Path;
use std::sync::Arc;

pub const PERIOD_FILE: &str = "outside-period.json";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Pending {
    pub id: Wtf8,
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

    pub(crate) fn read_back(&self, limits: PeriodLimits) -> Option<PeriodBack> {
        let mut count = Count(0);
        PendingJson(self).write(&mut count);
        let file = usize::try_from(count.0).ok()?;
        let fixed = self.fixed_charge();
        let plain = self
            .baseline
            .iter()
            .map(|(name, rows)| name.len().saturating_add(rows.len()))
            .fold(0usize, usize::saturating_add);
        let rough = PeriodBack {
            file,
            tape: file.saturating_mul(3),
            charge: fixed.saturating_add(plain.saturating_mul(3)),
            need: decode_need(file.saturating_mul(3), file.saturating_mul(4), MAX_NESTING),
        };
        if rough.charge <= limits.cap && rough.need <= limits.memory {
            return Some(rough);
        }
        let charge = self
            .baseline
            .iter()
            .map(|(name, rows)| text_charge(name).saturating_add(text_charge(rows)))
            .fold(fixed, usize::saturating_add);
        let mut tape = 0usize;
        let mut inner = 0usize;
        let mut depth = PERIOD_DEPTH;
        let mut exact = 0usize;
        for (name, rows) in &self.baseline {
            let rows_scan = scan(rows)?;
            tape = tape
                .saturating_add(5)
                .saturating_add(name.len())
                .saturating_add(rows_scan.tape);
            inner = inner.max(rows_scan.index);
            depth = depth.max(BASELINE_DEPTH.saturating_add(rows_scan.depth));
            exact = exact.saturating_add(name.len()).saturating_add(rows.len());
        }
        let rest = file.saturating_sub(exact);
        let tape = tape.saturating_add(rest.saturating_mul(3));
        let index = rest
            .saturating_mul(4)
            .max(index_need(self.baseline.len()).saturating_add(inner));
        Some(PeriodBack {
            file,
            tape,
            charge,
            need: decode_need(tape, index, depth),
        })
    }

    pub(crate) fn fits_read(&self, limits: PeriodLimits) -> bool {
        let Some(back) = self.read_back(limits) else {
            return false;
        };
        back.file as u64 <= limits.read_limit
            && back.charge <= limits.cap
            && back.need <= limits.memory
    }

    fn fixed_charge(&self) -> usize {
        let period = &self.period;
        let mut charge = self
            .id
            .written_len()
            .saturating_add(arc_heap::<OutsidePeriod>())
            .saturating_add(period.account_id.written_len())
            .saturating_add(pushed::<SourceDelta>(period.sources.len()))
            .saturating_add(delta_charge(&period.total))
            .saturating_add(map_charge(&period.fruit_used))
            .saturating_add(pushed::<LoginBreakdown>(period.logins.len()));
        for s in &period.sources {
            charge = charge
                .saturating_add(s.source.path.as_ref().map_or(0, Wtf8::written_len))
                .saturating_add(delta_charge(&s.delta))
                .saturating_add(map_charge(&s.fruit_used));
        }
        let tables = self.baseline.len();
        charge = charge
            .saturating_add(pushed::<(Text, Text)>(tables))
            .saturating_add(inserted::<&[u8], usize>(tables));
        charge.saturating_add(
            arc_heap::<Vec<u8>>()
                .saturating_mul(2)
                .saturating_mul(tables),
        )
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

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct PeriodBack {
    pub(crate) file: usize,
    pub(crate) tape: usize,
    pub(crate) charge: usize,
    pub(crate) need: usize,
}

const PERIOD_DEPTH: usize = 6;
const BASELINE_DEPTH: usize = 2;

fn map_charge(map: &[(i64, i64)]) -> usize {
    if map.is_empty() {
        return 0;
    }
    let n = map.len();
    map.iter()
        .map(|&(key, _)| digits(key).saturating_add(2))
        .fold(0usize, usize::saturating_add)
        .saturating_add(inserted::<i64, usize>(n))
        .saturating_add(pushed::<(i64, i64)>(n))
        .saturating_add(n.saturating_mul(size_of::<(i64, i64)>()))
}

fn delta_charge(delta: &AccountDelta) -> usize {
    map_charge(&delta.items)
        .saturating_add(map_charge(&delta.svts))
        .saturating_add(map_charge(&delta.command_codes))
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
        pending.id.write_json(f.key("id"));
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
}

impl From<Over> for PeriodFailure {
    fn from(_: Over) -> PeriodFailure {
        PeriodFailure::TooLarge
    }
}

impl From<Fault> for PeriodFailure {
    fn from(fault: Fault) -> PeriodFailure {
        match fault {
            Fault::Unreadable => PeriodFailure::Unreadable,
            Fault::Over => PeriodFailure::TooLarge,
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
    pub memory: usize,
}

impl Default for PeriodLimits {
    fn default() -> PeriodLimits {
        PeriodLimits {
            read_limit: READ_LIMIT,
            cap: STATE_CAP,
            memory: READ_MEMORY,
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
    let Ok(file) = std::fs::File::open(path) else {
        return ReadPeriod::Failed(PeriodFailure::Unreadable);
    };
    let Ok(meta) = file.metadata() else {
        return ReadPeriod::Failed(PeriodFailure::Unreadable);
    };
    read_period_from(file, meta.len(), limits)
}

fn read_period_from<R: Read>(source: R, len: u64, limits: PeriodLimits) -> ReadPeriod {
    let read = file_bytes(source, len, limits.read_limit)
        .map_err(PeriodFailure::from)
        .and_then(|bytes| read_period_with(&bytes, limits));
    match read {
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
    let tape = file_tape(bytes, &Budget::new(limits.memory))?;
    decoded(&mut Meter::new(limits.cap), &tape, pending)
}

fn decoded<T>(
    m: &mut Meter,
    tape: &[u8],
    part: impl Fn(&mut Meter, &[u8]) -> Decoded<T>,
) -> Result<T, PeriodFailure> {
    match part(m, tape) {
        Ok(value) => Ok(value),
        Err(Bad::Over) => Err(PeriodFailure::TooLarge),
        Err(Bad::Shape) => Err(PeriodFailure::Unreadable),
    }
}

enum Bad {
    Shape,
    Over,
}

impl From<Over> for Bad {
    fn from(_: Over) -> Bad {
        Bad::Over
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

fn quoted_long(m: &mut Meter, inner: &[u8]) -> Decoded<i64> {
    let mut quoted = m.exact::<u8>(inner.len().saturating_add(2))?;
    quoted.push(b'"');
    quoted.extend_from_slice(inner);
    quoted.push(b'"');
    crate::canon::element_long(&quoted).ok_or(Bad::Shape)
}

fn d_long(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<i64> {
    match tag(tape, at) {
        LIT => crate::canon::element_long(scalar_text(tape, at)).ok_or(Bad::Shape),
        STR => quoted_long(m, scalar_text(tape, at)),
        _ => Err(Bad::Shape),
    }
}

fn d_text(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<Wtf8> {
    if tag(tape, at) != STR {
        return Err(Bad::Shape);
    }
    Ok(Wtf8::from_tape(m, scalar_text(tape, at))?)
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
        let key = quoted_long(m, e.key)?;
        let value = d_long(m, tape, e.value)?;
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
            b"qp" => delta.qp = d_long(m, tape, v)?,
            b"mana" => delta.mana = d_long(m, tape, v)?,
            b"rarePri" => delta.rare_pri = d_long(m, tape, v)?,
            b"freeStone" => delta.free_stone = d_long(m, tape, v)?,
            b"chargeStone" => delta.charge_stone = d_long(m, tape, v)?,
            b"svts" => delta.svts = d_long_map(m, tape, v)?,
            b"commandCodes" => delta.command_codes = d_long_map(m, tape, v)?,
            b"friendPoint" => delta.friend_point = d_long(m, tape, v)?,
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
                group = Some(Group::from_name(scalar_text(tape, v)));
            }
            b"path" => {
                source.path = if is_null(tape, v) {
                    None
                } else {
                    Some(d_text(m, tape, v)?)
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

fn d_top(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<Option<LoginTopServant>> {
    if is_null(tape, at) {
        return Ok(None);
    }
    let mut svt_id = None;
    let mut friend_point = None;
    for e in occurrences(tape, d_object(tape, at)?) {
        match e.key {
            b"svtId" => svt_id = Some(d_long(m, tape, e.value)?),
            b"friendPoint" => friend_point = Some(d_long(m, tape, e.value)?),
            _ => return Err(Bad::Shape),
        }
    }
    Ok(Some(LoginTopServant {
        svt_id: svt_id.ok_or(Bad::Shape)?,
        friend_point: friend_point.ok_or(Bad::Shape)?,
    }))
}

fn d_login(m: &mut Meter, tape: &[u8], at: usize) -> Decoded<LoginBreakdown> {
    let mut login = LoginBreakdown::default();
    for e in occurrences(tape, d_object(tape, at)?) {
        let v = e.value;
        match e.key {
            b"at" => login.at = d_long(m, tape, v)?,
            b"friend" => login.friend = d_long(m, tape, v)?,
            b"follow" => login.follow = d_long(m, tape, v)?,
            b"recommend" => login.recommend = d_long(m, tape, v)?,
            b"normal" => login.normal = d_top(m, tape, v)?,
            b"event" => login.event = d_top(m, tape, v)?,
            b"grand" => login.grand = d_top(m, tape, v)?,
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
            b"accountId" => account_id = Some(d_text(m, tape, v)?),
            b"startedAt" => started_at = Some(d_long(m, tape, v)?),
            b"endedAt" => ended_at = Some(d_long(m, tape, v)?),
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
                    let login = d_login(m, tape, item)?;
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
    let mut index: HashMap<&[u8], usize> = HashMap::new();
    for e in occurrences(tape, d_object(tape, at)?) {
        let mut count = Count(0);
        let writer = ValueAt { tape, at: e.value };
        writer.write(&mut count);
        let size = usize::try_from(count.0).map_err(|_| Over::TooLarge)?;
        let mut rows = m.exact::<u8>(size)?;
        writer.write(&mut rows);
        let rows = m.arc(rows)?;
        if let Some(slot) = index.get(e.key).and_then(|&i| list.get_mut(i)) {
            slot.1 = rows;
            continue;
        }
        let mut count = Count(0);
        write::text(e.key, &mut count);
        let mut key = m.exact::<u8>(usize::try_from(count.0).map_err(|_| Over::TooLarge)?)?;
        write::text(e.key, &mut key);
        let name = m.arc(key)?;
        m.map_room(&mut index)?;
        index.insert(e.key, list.len());
        m.push(&mut list, (name, rows))?;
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
            b"id" => id = Some(d_text(m, tape, v)?),
            b"period" => period = Some(d_period(m, tape, v)?),
            b"resourceBaseline" => baseline = d_baseline(m, tape, v)?,
            b"baselineTime" => baseline_time = d_long(m, tape, v)?,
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
    let limits = PeriodLimits::default();
    if bytes.len() as u64 > limits.read_limit {
        return Err(PeriodFailure::TooLarge);
    }
    let tape = file_tape(bytes, &Budget::new(limits.memory))?;
    decoded(&mut Meter::new(limits.cap), &tape, |m, tape| {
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
    read_part(bytes, d_login)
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

    struct Untouched;

    impl Read for Untouched {
        fn read(&mut self, _: &mut [u8]) -> io::Result<usize> {
            panic!("the file was read")
        }
    }

    struct Failing(io::ErrorKind);

    impl Read for Failing {
        fn read(&mut self, _: &mut [u8]) -> io::Result<usize> {
            Err(io::Error::from(self.0))
        }
    }

    fn limits(read_limit: u64, cap: usize, memory: usize) -> PeriodLimits {
        PeriodLimits {
            read_limit,
            cap,
            memory,
        }
    }

    #[test]
    fn a_period_file_over_the_read_limit_is_refused_before_it_is_read() {
        let refused = read_period_from(Untouched, 64, limits(63, STATE_CAP, READ_MEMORY));
        assert_eq!(refused, ReadPeriod::Failed(PeriodFailure::TooLarge));
        let read = read_period_from(
            SMALL.as_bytes(),
            SMALL.len() as u64,
            PeriodLimits::default(),
        );
        assert!(matches!(read, ReadPeriod::Loaded(_)));
    }

    #[test]
    fn a_failed_allocation_in_a_period_read_is_too_large_and_not_unreadable() {
        let unreserved = read_period_from(
            Untouched,
            u64::MAX >> 2,
            limits(u64::MAX, STATE_CAP, READ_MEMORY),
        );
        assert_eq!(unreserved, ReadPeriod::Failed(PeriodFailure::TooLarge));
        let out_of_memory = read_period_from(
            Failing(io::ErrorKind::OutOfMemory),
            8,
            PeriodLimits::default(),
        );
        assert_eq!(out_of_memory, ReadPeriod::Failed(PeriodFailure::TooLarge));
        let broken = read_period_from(
            Failing(io::ErrorKind::InvalidData),
            8,
            PeriodLimits::default(),
        );
        assert_eq!(broken, ReadPeriod::Failed(PeriodFailure::Unreadable));
        let failed = decoded(&mut Meter::new(usize::MAX), &[], |m, _| {
            m.exact::<u64>(usize::MAX / 8)?;
            Ok(())
        });
        assert_eq!(failed, Err(PeriodFailure::TooLarge));
        assert_eq!(
            PeriodFailure::from(Over::OutOfMemory),
            PeriodFailure::TooLarge
        );
        assert_eq!(PeriodFailure::from(Fault::Over), PeriodFailure::TooLarge);
        assert_eq!(
            PeriodFailure::from(Fault::Unreadable),
            PeriodFailure::Unreadable
        );
    }

    #[test]
    fn a_period_file_over_the_read_limit_is_refused_before_it_is_parsed() {
        let dir = temp("limit");
        let path = dir.join(PERIOD_FILE);
        std::fs::write(&path, "x".repeat(64)).unwrap();
        let small = limits(63, STATE_CAP, READ_MEMORY);
        assert_eq!(
            read_period_file_with(&path, small),
            ReadPeriod::Failed(PeriodFailure::TooLarge)
        );
        assert_eq!(
            read_period_with(&[b' '; 64], small),
            Err(PeriodFailure::TooLarge)
        );
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn a_baseline_over_the_account_cap_is_refused() {
        assert_eq!(
            read_period_with(SMALL.as_bytes(), limits(READ_LIMIT, 40, READ_MEMORY)),
            Err(PeriodFailure::TooLarge)
        );
        assert!(read_period(SMALL.as_bytes()).is_ok());
    }

    #[test]
    fn a_period_decode_over_its_memory_is_too_large() {
        let budget = Budget::new(usize::MAX);
        file_tape(SMALL.as_bytes(), &budget).unwrap();
        let small = limits(READ_LIMIT, STATE_CAP, budget.peak() - 1);
        assert_eq!(
            read_period_with(SMALL.as_bytes(), small),
            Err(PeriodFailure::TooLarge)
        );
        let enough = limits(READ_LIMIT, STATE_CAP, budget.peak());
        assert!(read_period_with(SMALL.as_bytes(), enough).is_ok());
    }

    #[derive(Clone, Copy, Debug)]
    enum Shape {
        Baseline,
        Sources,
        Tables,
        Wide,
        Deep,
        Strings,
        Invalid,
    }

    const SHAPES: [Shape; 7] = [
        Shape::Baseline,
        Shape::Sources,
        Shape::Tables,
        Shape::Wide,
        Shape::Deep,
        Shape::Strings,
        Shape::Invalid,
    ];

    fn text(bytes: String) -> Text {
        Arc::new(bytes.into_bytes())
    }

    fn item_rows(n: usize) -> Text {
        let rows: Vec<String> = (0..n)
            .map(|i| format!(r#"{{"itemId":{i},"num":{}}}"#, i * 7))
            .collect();
        text(format!("[{}]", rows.join(",")))
    }

    fn wide_row(n: usize) -> Text {
        let keys: Vec<String> = (0..n).map(|i| format!(r#""k{i}":{i}"#)).collect();
        text(format!("[{{{}}}]", keys.join(",")))
    }

    fn deep_rows(n: usize) -> Text {
        let one = format!("{}0{}", "[".repeat(30), "]".repeat(30));
        text(format!("[{}]", vec![one; n].join(",")))
    }

    fn map(n: usize, base: i64) -> LongMap {
        (0..n as i64)
            .map(|i| (base - i * 1009, i * 3 - 7))
            .collect()
    }

    fn source(i: usize, path: String) -> SourceDelta {
        SourceDelta {
            source: ChangeSource {
                group: if i.is_multiple_of(2) {
                    Group::Shop
                } else {
                    Group::Other
                },
                path: Some(Wtf8::from(path.as_str())),
                script: i.is_multiple_of(3),
            },
            delta: AccountDelta {
                items: map(3, i as i64 * 100_000),
                qp: i as i64,
                svts: map(1, -(i as i64)),
                command_codes: map(i % 2, 5),
                ..AccountDelta::default()
            },
            fruit_used: map(i % 3, 2),
        }
    }

    fn login(i: usize) -> LoginBreakdown {
        let top = LoginTopServant {
            svt_id: i as i64,
            friend_point: 200,
        };
        LoginBreakdown {
            at: 1_700_000_000_000 + i as i64,
            friend: 50,
            follow: 25,
            recommend: 0,
            normal: Some(top),
            event: i.is_multiple_of(2).then_some(top),
            grand: None,
        }
    }

    fn lone(text: &str, tail: &[u16]) -> Wtf8 {
        let units: Vec<u16> = text.encode_utf16().chain(tail.iter().copied()).collect();
        Wtf8::from_utf16(&units)
    }

    fn pending_of(shape: Shape, n: usize) -> Pending {
        let mut period = OutsidePeriod::new("7001", 1_700_000_000);
        let mut id = "period-1".to_owned();
        let mut baseline = vec![(
            Arc::new(b"userGame".to_vec()),
            text(r#"[{"userId":7001,"name":"x"}]"#.to_owned()),
        )];
        match shape {
            Shape::Baseline => {
                baseline.push((Arc::new(b"userItem".to_vec()), item_rows(n)));
                baseline.push((Arc::new(b"userSvt".to_vec()), item_rows(n / 2)));
            }
            Shape::Sources => {
                period.ended_at = 1_700_000_100;
                period.sources = (0..n).map(|i| source(i, format!("item/use{i}"))).collect();
                period.total = AccountDelta {
                    items: map(n, 77),
                    friend_point: 9,
                    ..AccountDelta::default()
                };
                period.fruit_used = map(n % 5, -3);
                period.logins = (0..n / 2).map(login).collect();
            }
            Shape::Tables => {
                for i in 0..n {
                    baseline.push((
                        Arc::new(format!("t{i}").into_bytes()),
                        text("[]".to_owned()),
                    ));
                }
            }
            Shape::Wide => baseline.push((Arc::new(b"userItem".to_vec()), wide_row(n))),
            Shape::Deep => baseline.push((Arc::new(b"userItem".to_vec()), deep_rows(n))),
            Shape::Invalid => {
                let mut rows = b"[".to_vec();
                for i in 0..n {
                    if i > 0 {
                        rows.push(b',');
                    }
                    rows.extend_from_slice(b"{\"name\":\"a\xff\xfe\xc3\"}");
                }
                rows.push(b']');
                baseline.push((Arc::new(b"userItem".to_vec()), Arc::new(rows)));
            }
            Shape::Strings => {
                id = format!("period-\"\\\u{1}-{}", "기간".repeat(n % 7));
                period.account_id = lone("7001", &[0xDFFF]);
                period.sources = (0..n)
                    .map(|i| source(i, format!("경로/\"{i}\"/\u{7f}\u{2028}")))
                    .map(|mut s| {
                        s.source.path = s.source.path.map(|p| lone(&p.written(), &[0xDBFF, 0x61]));
                        s
                    })
                    .collect();
            }
        }
        Pending {
            id: match shape {
                Shape::Strings => lone(&id, &[0xD800, 0x61, 0xDC00]),
                _ => Wtf8::from(id.as_str()),
            },
            period: Arc::new(period),
            baseline,
            baseline_time: 1_700_000_050,
        }
    }

    fn real_read(bytes: &[u8]) -> (usize, usize, usize) {
        let budget = Budget::new(usize::MAX);
        let tape = file_tape(bytes, &budget).unwrap();
        let mut meter = Meter::new(usize::MAX);
        assert!(pending(&mut meter, &tape).is_ok());
        (tape.len(), budget.peak(), meter.used())
    }

    #[test]
    fn the_read_of_a_written_period_charges_what_it_counted() {
        for shape in SHAPES {
            for n in [0, 1, 2, 15, 16, 17, 100, 1_000, 20_000] {
                let pending = pending_of(shape, n);
                let bytes = pending.to_bytes().unwrap();
                let (tape, peak, used) = real_read(&bytes);
                let exact = pending.read_back(limits(0, 0, 0)).unwrap();
                let rough = pending
                    .read_back(limits(u64::MAX, usize::MAX, usize::MAX))
                    .unwrap();
                let at = format!(
                    "{shape:?} {n}: {exact:?} {rough:?} tape {tape} peak {peak} used {used}"
                );
                assert_eq!(exact.file, bytes.len(), "{at}");
                if matches!(shape, Shape::Invalid) {
                    assert!(exact.charge >= used, "{at}");
                } else {
                    assert_eq!(exact.charge, used, "{at}");
                }
                assert!(exact.tape >= tape, "{at}");
                assert!(exact.need >= peak, "{at}");
                assert_eq!(rough.file, exact.file, "{at}");
                assert!(rough.charge >= exact.charge, "{at}");
                assert!(rough.tape >= tape && rough.need >= peak, "{at}");
            }
        }
    }

    fn largest_fitting(shape: Shape, limits: PeriodLimits) -> usize {
        let (mut low, mut high) = (0usize, 1usize << 15);
        assert!(
            pending_of(shape, low).fits_read(limits),
            "{shape:?} {limits:?}"
        );
        assert!(
            !pending_of(shape, high).fits_read(limits),
            "{shape:?} {limits:?}"
        );
        while high - low > 1 {
            let middle = low + (high - low) / 2;
            if pending_of(shape, middle).fits_read(limits) {
                low = middle;
            } else {
                high = middle;
            }
        }
        low
    }

    #[test]
    fn every_period_that_fits_its_read_reads_back_and_a_larger_one_does_not_fit() {
        let combos = [
            limits(40_000, STATE_CAP, READ_MEMORY),
            limits(READ_LIMIT, 60_000, READ_MEMORY),
            limits(READ_LIMIT, STATE_CAP, 400_000),
        ];
        for shape in SHAPES {
            for limits in combos {
                let n = largest_fitting(shape, limits);
                assert!(n > 0, "{shape:?} {limits:?}");
                assert!(!pending_of(shape, n + 1).fits_read(limits), "{shape:?} {n}");
                let bytes = pending_of(shape, n).to_bytes().unwrap();
                let back = read_period_with(&bytes, limits)
                    .unwrap_or_else(|f| panic!("{shape:?} {limits:?} {n}: {f:?}"));
                if !matches!(shape, Shape::Invalid) {
                    assert_eq!(back.to_bytes().unwrap(), bytes, "{shape:?} {n}");
                }
            }
        }
    }

    #[test]
    fn a_duplicated_baseline_table_keeps_its_first_place_and_its_last_rows() {
        let pending = read_period(
            br#"{"id":"p","period":{"accountId":"7001","startedAt":1},"resourceBaseline":{"userItem":[1],"userSvt":[],"userItem":[2]}}"#,
        )
        .unwrap();
        let tables: Vec<(&[u8], &[u8])> = pending
            .baseline
            .iter()
            .map(|(n, t)| (n.as_slice(), t.as_slice()))
            .collect();
        assert_eq!(
            tables,
            [
                (b"userItem".as_slice(), b"[2]".as_slice()),
                (b"userSvt", b"[]")
            ]
        );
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
