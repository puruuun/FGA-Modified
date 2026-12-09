use crate::DEFAULT_READ_SIZE;
use crate::budget::Budget;
use crate::canon::{self, Kind};
use crate::decode::SliceSource;
use crate::delta::{AccountDelta, LongMap, copy_map, get, union_sum};
use crate::gains::FRUIT_IDS;
use crate::json;
use crate::meter::{Meter, Metered, vec_heap};
use crate::rows::object;
use crate::store::Store;
use crate::text;
use crate::view::Selection;
use crate::write::{self, Sink, Writer, emit};
use crate::wtf8::Wtf8;
use std::borrow::Cow;
use std::collections::HashMap;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Group {
    GiftBox,
    Shop,
    Summon,
    Lottery,
    Enhancement,
    ApRecovery,
    ManualQuest,
    Missions,
    Login,
    Other,
}

const GROUPS: [Group; 10] = [
    Group::GiftBox,
    Group::Shop,
    Group::Summon,
    Group::Lottery,
    Group::Enhancement,
    Group::ApRecovery,
    Group::ManualQuest,
    Group::Missions,
    Group::Login,
    Group::Other,
];

impl Group {
    pub fn name(self) -> &'static str {
        match self {
            Group::GiftBox => "GiftBox",
            Group::Shop => "Shop",
            Group::Summon => "Summon",
            Group::Lottery => "Lottery",
            Group::Enhancement => "Enhancement",
            Group::ApRecovery => "ApRecovery",
            Group::ManualQuest => "ManualQuest",
            Group::Missions => "Missions",
            Group::Login => "Login",
            Group::Other => "Other",
        }
    }

    pub fn from_name(name: &[u8]) -> Group {
        GROUPS
            .iter()
            .copied()
            .find(|g| g.name().as_bytes() == name)
            .unwrap_or(Group::Other)
    }
}

#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct ChangeSource {
    pub group: Group,
    pub path: Option<Wtf8>,
    pub script: bool,
}

impl ChangeSource {
    pub fn new(group: Group) -> ChangeSource {
        ChangeSource {
            group,
            path: None,
            script: false,
        }
    }

    pub fn of(path: &str) -> ChangeSource {
        let group = ChangeSource::group_of(path);
        ChangeSource {
            group,
            path: (group == Group::Other).then(|| Wtf8::from(path)),
            script: false,
        }
    }

    pub(crate) fn of_metered(m: &mut Meter, path: &str) -> Metered<ChangeSource> {
        let group = ChangeSource::group_of(path);
        let path = if group == Group::Other {
            Some(Wtf8::copy_str(m, path)?)
        } else {
            None
        };
        Ok(ChangeSource {
            group,
            path,
            script: false,
        })
    }

    fn group_of(path: &str) -> Group {
        if path.starts_with("present/") {
            Group::GiftBox
        } else if path.starts_with("shop/") && path != "shop/Verify" {
            Group::Shop
        } else if path.starts_with("gacha/") {
            Group::Summon
        } else if path.starts_with("boxGacha/") {
            Group::Lottery
        } else if path.starts_with("card/") || path.starts_with("svt") {
            Group::Enhancement
        } else if path == "item/recover" {
            Group::ApRecovery
        } else if path.starts_with("battle/") {
            Group::ManualQuest
        } else if path.starts_with("eventMission/") || path.starts_with("mission/") {
            Group::Missions
        } else {
            Group::Other
        }
    }

    fn held_bytes(&self) -> usize {
        self.path.as_ref().map_or(0, Wtf8::capacity)
    }

    pub(crate) fn try_clone(&self, m: &mut Meter) -> Metered<ChangeSource> {
        Ok(ChangeSource {
            group: self.group,
            path: match &self.path {
                Some(path) => Some(path.copy(m)?),
                None => None,
            },
            script: self.script,
        })
    }
}

pub(crate) fn text_copy(m: &mut Meter, text: &str) -> Metered<String> {
    let mut bytes = m.exact::<u8>(text.len())?;
    bytes.extend_from_slice(text.as_bytes());
    Ok(String::from_utf8(bytes).unwrap_or_default())
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SourceDelta {
    pub source: ChangeSource,
    pub delta: AccountDelta,
    pub fruit_used: LongMap,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct LoginTopServant {
    pub svt_id: i64,
    pub friend_point: i64,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct LoginBreakdown {
    pub at: i64,
    pub friend: i64,
    pub follow: i64,
    pub recommend: i64,
    pub normal: Option<LoginTopServant>,
    pub event: Option<LoginTopServant>,
    pub grand: Option<LoginTopServant>,
}

impl LoginBreakdown {
    pub fn total(&self) -> i64 {
        self.friend
            .wrapping_add(self.follow)
            .wrapping_add(self.recommend)
    }
}

fn canonical(bytes: &[u8]) -> Option<Cow<'_, [u8]>> {
    if canon::canonical(bytes, &Budget::new(crate::MAX_OUTPUT)) {
        return Some(Cow::Borrowed(bytes));
    }
    let budget = Budget::new(crate::MAX_OUTPUT);
    let source = Box::new(SliceSource::new(bytes));
    let mut reader = text::Text::new(source, DEFAULT_READ_SIZE, true, &budget).ok()?;
    let mut store = Store::new(&budget);
    let read = json::read(&mut reader, &mut store, &Selection::whole());
    reader.release(&budget);
    read.ok()?;
    let tape = store.tape.as_slice();
    emit(&budget, &At(tape)).ok().map(Cow::Owned)
}

struct At<'t>(&'t [u8]);

impl Writer for At<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        write::value(self.0, 0, sink);
    }
}

fn plain(value: Option<&[u8]>) -> Option<i64> {
    let value = value?;
    (canon::kind(value) == Kind::Literal)
        .then(|| canon::long_or_null(value))
        .flatten()
}

fn top(value: Option<&[u8]>) -> Option<LoginTopServant> {
    let row = value.and_then(object)?;
    let svt_id = plain(canon::member(row, b"svtId").ok()?)?;
    let points = plain(canon::member(row, b"friendPoint").ok()?)?;
    (svt_id > 0 && points > 0).then_some(LoginTopServant {
        svt_id,
        friend_point: points,
    })
}

fn plain_content(value: &[u8]) -> Option<&[u8]> {
    match canon::kind(value) {
        Kind::Str => value.get(1..value.len().saturating_sub(1)),
        Kind::Literal => Some(value),
        Kind::Object | Kind::Array | Kind::Null => None,
    }
}

fn successful(text: &[u8]) -> Option<&[u8]> {
    if canon::kind(text) != Kind::Array {
        return None;
    }
    for item in canon::items(text).ok()? {
        let Some(row) = object(item.ok()?) else {
            continue;
        };
        let text_is = |key: &[u8], want: &[u8]| {
            canon::member(row, key)
                .ok()
                .flatten()
                .is_some_and(|value| plain_content(value) == Some(want))
        };
        if text_is(b"nid", b"login")
            && text_is(b"resCode", b"00")
            && let Some(success) = canon::member(row, b"success")
                .ok()
                .flatten()
                .and_then(object)
        {
            return Some(success);
        }
    }
    None
}

pub fn login_breakdown(response_text: &[u8], at: i64) -> Option<LoginBreakdown> {
    let text = canonical(response_text)?;
    let success = successful(&text)?;
    let member = |key: &[u8]| canon::member(success, key).ok().flatten();
    let amount = |key: &[u8]| plain(member(key)).map_or(0, |v| v.max(0));
    Some(LoginBreakdown {
        at,
        friend: amount(b"addFriendPoint"),
        follow: amount(b"addFollowFriendPoint"),
        recommend: amount(b"addRecommendSupportFriendPoint"),
        normal: top(member(b"topAddFriendPointSvt")),
        event: top(member(b"topAddFriendPointSvtEQ")),
        grand: top(member(b"topAddFriendPointSvtGrand")),
    })
}

pub fn login_friend_points(response_text: &[u8]) -> i64 {
    login_breakdown(response_text, 0).map_or(0, |b| b.total())
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OutsidePeriod {
    pub account_id: Wtf8,
    pub started_at: i64,
    pub ended_at: i64,
    pub sources: Vec<SourceDelta>,
    pub total: AccountDelta,
    pub fruit_used: LongMap,
    pub logins: Vec<LoginBreakdown>,
}

fn fruit_union(m: &mut Meter, a: &[(i64, i64)], b: &[(i64, i64)]) -> Metered<LongMap> {
    union_sum(m, a, b, true)
}

fn fruit_usage(m: &mut Meter, prior: &[(i64, i64)], delta: &AccountDelta) -> Metered<LongMap> {
    let mut out = m.exact(FRUIT_IDS.len())?;
    for id in FRUIT_IDS {
        let used = get(&delta.items, id).unwrap_or(0).wrapping_neg().max(0);
        out.push((id, get(prior, id).unwrap_or(0).wrapping_add(used)));
    }
    Ok(out)
}

impl OutsidePeriod {
    pub fn new(account_id: &str, started_at: i64) -> OutsidePeriod {
        OutsidePeriod {
            account_id: Wtf8::from(account_id),
            started_at,
            ended_at: started_at,
            sources: Vec::new(),
            total: AccountDelta::default(),
            fruit_used: Vec::new(),
            logins: Vec::new(),
        }
    }

    pub fn is_empty(&self) -> bool {
        self.sources.iter().all(|s| s.delta.is_empty())
            && self.fruit_used.iter().all(|(_, v)| *v == 0)
    }

    pub fn held_bytes(&self) -> usize {
        let mut held = self
            .account_id
            .capacity()
            .saturating_add(vec_heap(&self.sources))
            .saturating_add(self.total.held_bytes())
            .saturating_add(vec_heap(&self.fruit_used))
            .saturating_add(vec_heap(&self.logins));
        for source in &self.sources {
            held = held
                .saturating_add(source.source.held_bytes())
                .saturating_add(source.delta.held_bytes())
                .saturating_add(vec_heap(&source.fruit_used));
        }
        held
    }

    pub(crate) fn try_clone(&self, m: &mut Meter) -> Metered<OutsidePeriod> {
        let mut sources = m.exact(self.sources.len())?;
        for s in &self.sources {
            sources.push(SourceDelta {
                source: s.source.try_clone(m)?,
                delta: s.delta.try_clone(m)?,
                fruit_used: copy_map(m, &s.fruit_used)?,
            });
        }
        let mut logins = m.exact(self.logins.len())?;
        logins.extend_from_slice(&self.logins);
        Ok(OutsidePeriod {
            account_id: self.account_id.copy(m)?,
            started_at: self.started_at,
            ended_at: self.ended_at,
            sources,
            total: self.total.try_clone(m)?,
            fruit_used: copy_map(m, &self.fruit_used)?,
            logins,
        })
    }

    pub fn merge_duplicate_sources(self) -> Metered<OutsidePeriod> {
        self.merge_duplicate_sources_metered(&mut Meter::new(crate::state::STATE_CAP))
    }

    pub(crate) fn merge_duplicate_sources_metered(self, m: &mut Meter) -> Metered<OutsidePeriod> {
        let mut groups: Vec<(usize, Vec<usize>)> = m.exact(self.sources.len())?;
        {
            let mut index: HashMap<&ChangeSource, usize> = HashMap::new();
            for (i, s) in self.sources.iter().enumerate() {
                match index.get(&s.source).and_then(|&g| groups.get_mut(g)) {
                    Some((_, members)) => m.push(members, i)?,
                    None => {
                        m.map_room(&mut index)?;
                        index.insert(&s.source, groups.len());
                        let mut members = m.exact(1)?;
                        members.push(i);
                        groups.push((i, members));
                    }
                }
            }
        }
        if groups.len() == self.sources.len() {
            return Ok(self);
        }
        let mut sources = m.exact(groups.len())?;
        for (first, members) in &groups {
            let Some(head) = self.sources.get(*first) else {
                continue;
            };
            if let [single] = members.as_slice() {
                if let Some(only) = self.sources.get(*single) {
                    sources.push(SourceDelta {
                        source: only.source.try_clone(m)?,
                        delta: only.delta.try_clone(m)?,
                        fruit_used: copy_map(m, &only.fruit_used)?,
                    });
                }
                continue;
            }
            let mut delta = AccountDelta::default();
            let mut fruit: LongMap = Vec::new();
            for &i in members {
                let Some(s) = self.sources.get(i) else {
                    continue;
                };
                delta = delta.plus_metered(m, &s.delta)?;
                fruit = fruit_union(m, &fruit, &s.fruit_used)?;
            }
            sources.push(SourceDelta {
                source: head.source.try_clone(m)?,
                delta,
                fruit_used: fruit,
            });
        }
        Ok(OutsidePeriod { sources, ..self })
    }

    pub fn with_login(self, login: Option<LoginBreakdown>) -> Metered<OutsidePeriod> {
        self.with_login_metered(&mut Meter::new(crate::state::STATE_CAP), login)
    }

    pub(crate) fn with_login_metered(
        mut self,
        m: &mut Meter,
        login: Option<LoginBreakdown>,
    ) -> Metered<OutsidePeriod> {
        if let Some(login) = login {
            m.push(&mut self.logins, login)?;
        }
        Ok(self)
    }

    pub fn add(
        &self,
        source: &ChangeSource,
        delta: &AccountDelta,
        now: i64,
    ) -> Metered<OutsidePeriod> {
        self.add_metered(&mut Meter::new(crate::state::STATE_CAP), source, delta, now)
    }

    pub(crate) fn add_metered(
        &self,
        m: &mut Meter,
        source: &ChangeSource,
        delta: &AccountDelta,
        now: i64,
    ) -> Metered<OutsidePeriod> {
        if delta.is_empty() {
            return self.try_clone(m);
        }
        let mut previous_delta = AccountDelta::default();
        let mut previous_fruit: LongMap = Vec::new();
        for same in self.sources.iter().filter(|s| s.source == *source) {
            previous_delta = previous_delta.plus_metered(m, &same.delta)?;
            previous_fruit = fruit_union(m, &previous_fruit, &same.fruit_used)?;
        }
        let kept = self.sources.iter().filter(|s| s.source != *source).count();
        let mut sources = m.exact(kept.saturating_add(1))?;
        for s in self.sources.iter().filter(|s| s.source != *source) {
            sources.push(SourceDelta {
                source: s.source.try_clone(m)?,
                delta: s.delta.try_clone(m)?,
                fruit_used: copy_map(m, &s.fruit_used)?,
            });
        }
        sources.push(SourceDelta {
            source: source.try_clone(m)?,
            delta: previous_delta.plus_metered(m, delta)?,
            fruit_used: fruit_usage(m, &previous_fruit, delta)?,
        });
        let mut logins = m.exact(self.logins.len())?;
        logins.extend_from_slice(&self.logins);
        Ok(OutsidePeriod {
            account_id: self.account_id.copy(m)?,
            started_at: self.started_at,
            ended_at: self.ended_at.max(now),
            sources,
            total: self.total.plus_metered(m, delta)?,
            fruit_used: fruit_usage(m, &self.fruit_used, delta)?,
            logins,
        })
    }

    pub fn to_json(&self) -> Result<Vec<u8>, crate::meter::Over> {
        bounded(&PeriodJson(self))
    }
}

pub(crate) fn bounded<W: Writer>(writer: &W) -> Result<Vec<u8>, crate::meter::Over> {
    let mut count = write::Count(0);
    writer.write(&mut count);
    let size = usize::try_from(count.0).map_err(|_| crate::meter::Over::TooLarge)?;
    if size > crate::MAX_OUTPUT {
        return Err(crate::meter::Over::TooLarge);
    }
    let mut out = Meter::new(crate::MAX_OUTPUT).exact::<u8>(size)?;
    writer.write(&mut out);
    Ok(out)
}

pub(crate) fn long<S: Sink>(sink: &mut S, value: i64) {
    let mut buf = [0u8; 20];
    let mut at = buf.len();
    let mut rest = value.unsigned_abs();
    loop {
        at -= 1;
        if let Some(slot) = buf.get_mut(at) {
            *slot = b'0' + (rest % 10) as u8;
        }
        rest /= 10;
        if rest == 0 {
            break;
        }
    }
    if value < 0 {
        sink.put(b"-");
    }
    sink.put(buf.get(at..).unwrap_or_default());
}

pub(crate) fn string<S: Sink>(sink: &mut S, value: &str) {
    sink.put(b"\"");
    write::text(value.as_bytes(), sink);
    sink.put(b"\"");
}

pub(crate) struct Fields<'s, S: Sink> {
    sink: &'s mut S,
    first: bool,
}

impl<'s, S: Sink> Fields<'s, S> {
    pub(crate) fn open(sink: &'s mut S) -> Fields<'s, S> {
        sink.put(b"{");
        Fields { sink, first: true }
    }

    pub(crate) fn key(&mut self, name: &str) -> &mut S {
        if !self.first {
            self.sink.put(b",");
        }
        self.first = false;
        string(self.sink, name);
        self.sink.put(b":");
        self.sink
    }

    pub(crate) fn long(&mut self, name: &str, value: i64) {
        long(self.key(name), value);
    }

    pub(crate) fn long_unless_zero(&mut self, name: &str, value: i64) {
        if value != 0 {
            self.long(name, value);
        }
    }

    pub(crate) fn close(self) {
        self.sink.put(b"}");
    }
}

pub(crate) fn long_map<S: Sink>(sink: &mut S, map: &[(i64, i64)]) {
    sink.put(b"{");
    for (i, (key, value)) in map.iter().enumerate() {
        if i > 0 {
            sink.put(b",");
        }
        sink.put(b"\"");
        long(sink, *key);
        sink.put(b"\":");
        long(sink, *value);
    }
    sink.put(b"}");
}

pub(crate) fn delta_json<S: Sink>(sink: &mut S, delta: &AccountDelta) {
    let mut f = Fields::open(sink);
    if !delta.items.is_empty() {
        long_map(f.key("items"), &delta.items);
    }
    f.long_unless_zero("qp", delta.qp);
    f.long_unless_zero("mana", delta.mana);
    f.long_unless_zero("rarePri", delta.rare_pri);
    f.long_unless_zero("freeStone", delta.free_stone);
    f.long_unless_zero("chargeStone", delta.charge_stone);
    if !delta.svts.is_empty() {
        long_map(f.key("svts"), &delta.svts);
    }
    if !delta.command_codes.is_empty() {
        long_map(f.key("commandCodes"), &delta.command_codes);
    }
    f.long_unless_zero("friendPoint", delta.friend_point);
    f.close();
}

pub(crate) fn source_json<S: Sink>(sink: &mut S, source: &ChangeSource) {
    let mut f = Fields::open(sink);
    string(f.key("group"), source.group.name());
    if let Some(path) = &source.path {
        path.write_json(f.key("path"));
    }
    if source.script {
        f.key("script").put(b"true");
    }
    f.close();
}

fn top_json<S: Sink>(sink: &mut S, top: &LoginTopServant) {
    let mut f = Fields::open(sink);
    f.long("svtId", top.svt_id);
    f.long("friendPoint", top.friend_point);
    f.close();
}

pub(crate) fn login_json<S: Sink>(sink: &mut S, login: &LoginBreakdown) {
    let mut f = Fields::open(sink);
    f.long_unless_zero("at", login.at);
    f.long_unless_zero("friend", login.friend);
    f.long_unless_zero("follow", login.follow);
    f.long_unless_zero("recommend", login.recommend);
    for (name, top) in [
        ("normal", &login.normal),
        ("event", &login.event),
        ("grand", &login.grand),
    ] {
        if let Some(top) = top {
            top_json(f.key(name), top);
        }
    }
    f.close();
}

pub(crate) fn period_json<S: Sink>(sink: &mut S, period: &OutsidePeriod) {
    let mut f = Fields::open(sink);
    period.account_id.write_json(f.key("accountId"));
    f.long("startedAt", period.started_at);
    if period.ended_at != period.started_at {
        f.long("endedAt", period.ended_at);
    }
    if !period.sources.is_empty() {
        let out = f.key("sources");
        out.put(b"[");
        for (i, s) in period.sources.iter().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            let mut g = Fields::open(out);
            source_json(g.key("source"), &s.source);
            delta_json(g.key("delta"), &s.delta);
            if !s.fruit_used.is_empty() {
                long_map(g.key("fruitUsed"), &s.fruit_used);
            }
            g.close();
        }
        out.put(b"]");
    }
    if !period.total.is_default() {
        delta_json(f.key("total"), &period.total);
    }
    if !period.fruit_used.is_empty() {
        long_map(f.key("fruitUsed"), &period.fruit_used);
    }
    if !period.logins.is_empty() {
        let out = f.key("logins");
        out.put(b"[");
        for (i, login) in period.logins.iter().enumerate() {
            if i > 0 {
                out.put(b",");
            }
            login_json(out, login);
        }
        out.put(b"]");
    }
    f.close();
}

struct PeriodJson<'p>(&'p OutsidePeriod);

impl Writer for PeriodJson<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        period_json(sink, self.0);
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct GameDay {
    pub year: i64,
    pub month: i64,
    pub day: i64,
}

const DAY_MS: i64 = 86_400_000;
const EPOCH_OFFSET: i64 = 719_163;
const GREGORIAN_CUTOVER: i64 = 577_736;
const JULIAN_EPOCH: i64 = -1;
const ACCUMULATED: [i64; 13] = [-30, 0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334];

fn gregorian_leap(year: i64) -> bool {
    year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
}

fn gregorian_fixed(year: i64, month: i64, day: i64) -> i64 {
    let prev = year - 1;
    let mut days = day + 365 * prev + prev.div_euclid(4) - prev.div_euclid(100)
        + prev.div_euclid(400)
        + (367 * month - 362).div_euclid(12);
    if month > 2 {
        days -= if gregorian_leap(year) { 1 } else { 2 };
    }
    days
}

fn gregorian_year(fixed: i64) -> i64 {
    let d0 = fixed - 1;
    let n400 = d0.div_euclid(146_097);
    let d1 = d0.rem_euclid(146_097);
    let n100 = d1 / 36_524;
    let d2 = d1 % 36_524;
    let n4 = d2 / 1461;
    let d3 = d2 % 1461;
    let n1 = d3 / 365;
    let year = 400 * n400 + 100 * n100 + 4 * n4 + n1;
    if n100 == 4 || n1 == 4 { year } else { year + 1 }
}

fn month_of(prior: i64) -> i64 {
    (12 * prior + 373).div_euclid(367)
}

fn gregorian(fixed: i64) -> (i64, i64, i64) {
    let year = gregorian_year(fixed);
    let jan1 = gregorian_fixed(year, 1, 1);
    let leap = gregorian_leap(year);
    let mut prior = fixed - jan1;
    let mar1 = jan1 + 31 + 28 + i64::from(leap);
    if fixed >= mar1 {
        prior += if leap { 1 } else { 2 };
    }
    let month = month_of(prior);
    let mut month1 = jan1
        + usize::try_from(month)
            .ok()
            .and_then(|m| ACCUMULATED.get(m))
            .copied()
            .unwrap_or(0);
    if leap && month >= 3 {
        month1 += 1;
    }
    (year, month, fixed - month1 + 1)
}

fn julian_leap(year: i64) -> bool {
    year.rem_euclid(4) == 0
}

fn julian_fixed(year: i64, month: i64, day: i64) -> i64 {
    let mut days = JULIAN_EPOCH - 1 + 365 * (year - 1) + day + (year - 1).div_euclid(4);
    days += (367 * month - 362).div_euclid(12);
    if month > 2 {
        days -= if julian_leap(year) { 1 } else { 2 };
    }
    days
}

fn julian(fixed: i64) -> (i64, i64, i64) {
    let year = (4 * (fixed - JULIAN_EPOCH) + 1464).div_euclid(1461);
    let leap = julian_leap(year);
    let mut prior = fixed - julian_fixed(year, 1, 1);
    if fixed >= julian_fixed(year, 3, 1) {
        prior += if leap { 1 } else { 2 };
    }
    let month = month_of(prior);
    (year, month, fixed - julian_fixed(year, month, 1) + 1)
}

pub fn game_day(epoch_ms: i64) -> GameDay {
    let time = epoch_ms.wrapping_sub(4 * 60 * 60 * 1000);
    let offset = 9 * 60 * 60 * 1000;
    let mut fixed = time / DAY_MS;
    let mut time_of_day = offset + time % DAY_MS;
    if time_of_day >= DAY_MS {
        fixed += 1;
    } else if time_of_day < 0 {
        while time_of_day < 0 {
            time_of_day += DAY_MS;
            fixed -= 1;
        }
    }
    fixed += EPOCH_OFFSET;
    let (year, month, day) = if fixed >= GREGORIAN_CUTOVER {
        gregorian(fixed)
    } else {
        julian(fixed)
    };
    GameDay {
        year: if year <= 0 { 1 - year } else { year },
        month,
        day,
    }
}

struct DeltaJson<'d>(&'d AccountDelta);

impl Writer for DeltaJson<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        delta_json(sink, self.0);
    }
}

struct SourceJson<'s>(&'s ChangeSource);

impl Writer for SourceJson<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        source_json(sink, self.0);
    }
}

struct LoginJson<'l>(&'l LoginBreakdown);

impl Writer for LoginJson<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        login_json(sink, self.0);
    }
}

impl AccountDelta {
    pub fn to_json(&self) -> Result<Vec<u8>, crate::meter::Over> {
        bounded(&DeltaJson(self))
    }
}

impl ChangeSource {
    pub fn to_json(&self) -> Result<Vec<u8>, crate::meter::Over> {
        bounded(&SourceJson(self))
    }
}

impl LoginBreakdown {
    pub fn to_json(&self) -> Result<Vec<u8>, crate::meter::Over> {
        bounded(&LoginJson(self))
    }
}
