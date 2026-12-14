use crate::battle::{self, BattleRead};
use crate::budget::Budget;
use crate::fallible;
use crate::friend_fields::{self, FriendFields, Source};
use crate::roster::{self, FriendInput};
use crate::routing::{self, RoutingFacts, Shape};
use crate::store::{ABSENT, ARR, LIT, OBJ, STR, Store};
use crate::stream::{self, Field, NAMES};
use crate::view::{OTHER_PLAYER_TABLES, Selection};
use crate::write::{self, Sink, Writer, emit, entries, lookup, tag};
use crate::{Finish, MAX_OUTPUT, Refusal};
use std::sync::Arc;

pub type Text = Arc<Vec<u8>>;

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Sections {
    pub replaced: Vec<(Text, Text)>,
    pub updated: Vec<(Text, Text)>,
    pub deleted: Vec<(Text, Text)>,
    pub server_time: Option<Text>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ParsedResponse {
    pub response_text: Option<Text>,
    pub sections: Option<Sections>,
    pub replaces_account: bool,
    pub facts: RoutingFacts,
    pub friends: Option<Arc<FriendInput>>,
    pub friend_fields: Option<Arc<FriendFields>>,
    pub battle: Option<Arc<BattleRead>>,
}

impl ParsedResponse {
    pub fn held_bytes(&self) -> usize {
        let pieces = |list: &Vec<(Text, Text)>| -> usize {
            list.iter()
                .map(|(name, text)| name.len().saturating_add(text.len()))
                .fold(0usize, usize::saturating_add)
        };
        let sections = self.sections.as_ref().map_or(0, |s| {
            pieces(&s.replaced)
                .saturating_add(pieces(&s.updated))
                .saturating_add(pieces(&s.deleted))
                .saturating_add(s.server_time.as_ref().map_or(0, |t| t.len()))
        });
        sections
            .saturating_add(self.response_text.as_ref().map_or(0, |t| t.len()))
            .saturating_add(self.friends.as_ref().map_or(0, |f| f.held_bytes()))
            .saturating_add(self.friend_fields.as_ref().map_or(0, |f| f.held_bytes()))
            .saturating_add(self.battle.as_ref().map_or(0, |b| b.held_bytes()))
    }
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

struct Name<'t>(&'t [u8]);

impl Writer for Name<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        write::text(self.0, sink);
    }
}

struct FieldAt<'t> {
    tape: &'t [u8],
    field: Field,
}

impl Writer for FieldAt<'_> {
    fn write<S: Sink>(&self, sink: &mut S) {
        stream::field::<S, false>(self.tape, self.field, sink);
    }
}

struct Builder<'b> {
    budget: &'b Budget,
    total: usize,
}

impl Builder<'_> {
    fn piece<W: Writer>(&mut self, writer: &W) -> Result<Text, Refusal> {
        let bytes = emit(self.budget, writer)?;
        self.total = self.total.saturating_add(bytes.len());
        if self.total > MAX_OUTPUT {
            return Err(Refusal::OutputTooLarge);
        }
        Ok(Arc::new(bytes))
    }

    fn server_time(&mut self, tape: &[u8], at: usize) -> Result<Option<Text>, Refusal> {
        let text = self.piece(&ValueAt { tape, at })?;
        Ok(if text.as_slice() == b"null" {
            None
        } else {
            Some(text)
        })
    }

    fn sections(&mut self, tape: &[u8]) -> Result<Option<Sections>, Refusal> {
        let cache = match lookup(tape, 0, b"cache") {
            Some(at) if tag(tape, at) == OBJ => at,
            _ => return Ok(None),
        };
        let mut out = Sections::default();
        for (i, name) in NAMES.iter().enumerate() {
            let Some(section) = lookup(tape, cache, name).filter(|&at| tag(tape, at) == OBJ) else {
                continue;
            };
            let mut list = Vec::new();
            for entry in entries(tape, section) {
                if tag(tape, entry.value) != ARR || OTHER_PLAYER_TABLES.contains(&entry.key) {
                    continue;
                }
                let table = self.piece(&Name(entry.key))?;
                let rows = self.piece(&ValueAt {
                    tape,
                    at: entry.value,
                })?;
                fallible::push(&mut list, (table, rows)).map_err(|_| Refusal::OutOfMemory)?;
            }
            match i {
                0 => out.replaced = list,
                1 => out.updated = list,
                _ => out.deleted = list,
            }
        }
        out.server_time = match lookup(tape, cache, b"serverTime") {
            Some(at) if tag(tape, at) != ABSENT => self.server_time(tape, at)?,
            _ => None,
        };
        Ok(Some(out))
    }
}

pub(crate) struct Built;

impl Finish for Built {
    type Out = ParsedResponse;

    fn whole(
        store: &Store<'_>,
        _selection: &Selection,
        path: &str,
    ) -> Result<ParsedResponse, Refusal> {
        let tape = store.tape.as_slice();
        if tape.first() != Some(&OBJ) {
            return Err(Refusal::NotAnObject);
        }
        let mut builder = Builder {
            budget: store.budget(),
            total: 0,
        };
        let cache = stream::of(tape, lookup(tape, 0, b"cache"), OBJ);
        let followers = path == routing::FOLLOWER_LIST_PATH || path == routing::BATTLE_RESULT_PATH;
        Ok(ParsedResponse {
            response_text: None,
            sections: builder.sections(tape)?,
            replaces_account: false,
            facts: routing::facts(tape, path, Shape::Tables),
            friends: followers.then(|| {
                Arc::new(FriendInput::extract(store.extract_limit, true, |m| {
                    roster::followers(m, tape, cache).map(FriendInput::Followers)
                }))
            }),
            friend_fields: if followers {
                friend_fields::extract(tape, cache, Source::Followers, store.extract_limit)
                    .map(Arc::new)
            } else {
                None
            },
            battle: if path == routing::BATTLE_RESULT_PATH {
                battle::extract(tape, store.extract_limit).map(Arc::new)
            } else {
                None
            },
        })
    }

    fn login(store: &Store<'_>) -> Result<ParsedResponse, Refusal> {
        let tape = store.tape.as_slice();
        let cache = stream::of(tape, lookup(tape, 0, b"cache"), OBJ);
        let replaced = cache.and_then(|c| stream::of(tape, lookup(tape, c, b"replaced"), OBJ));
        let user_game = replaced.and_then(|r| stream::of(tape, lookup(tape, r, b"userGame"), ARR));
        let response = stream::of(tape, lookup(tape, 0, b"response"), ARR);
        let replaces = match cache {
            None => false,
            Some(_) => {
                stream::login_success(tape, response).map_err(|e| e.refusal())?
                    && user_game
                        .is_some_and(|ug| write::items(tape, ug).any(|i| tag(tape, i) == OBJ))
            }
        };
        let mut builder = Builder {
            budget: store.budget(),
            total: 0,
        };
        let response_text = match response {
            Some(at) => Some(builder.piece(&ValueAt { tape, at })?),
            None => None,
        };
        Ok(ParsedResponse {
            response_text,
            sections: builder.sections(tape)?,
            replaces_account: replaces,
            facts: routing::facts(tape, routing::LOGIN_PATH, Shape::Login),
            friends: None,
            friend_fields: None,
            battle: None,
        })
    }

    fn friend(store: &Store<'_>) -> Result<ParsedResponse, Refusal> {
        let tape = store.tape.as_slice();
        let cache = stream::of(tape, lookup(tape, 0, b"cache"), OBJ);
        let mut builder = Builder {
            budget: store.budget(),
            total: 0,
        };
        let Some(cache) = cache else {
            return Ok(ParsedResponse {
                response_text: None,
                sections: None,
                replaces_account: false,
                facts: RoutingFacts::default(),
                friends: Some(Arc::new(FriendInput::extract(
                    store.extract_limit,
                    false,
                    |m| roster::friend_top(m, tape, None).map(FriendInput::Top),
                ))),
                friend_fields: None,
                battle: None,
            });
        };
        let mut out = Sections::default();
        for (which, name) in NAMES.iter().enumerate() {
            let Some(section) = stream::of(tape, lookup(tape, cache, name), OBJ) else {
                continue;
            };
            let mut list = Vec::new();
            for (table, field) in stream::section_fields(tape, section, which, false)
                .into_iter()
                .flatten()
            {
                let table = builder.piece(&Name(table))?;
                let rows = builder.piece(&FieldAt { tape, field })?;
                fallible::push(&mut list, (table, rows)).map_err(|_| Refusal::OutOfMemory)?;
            }
            match which {
                0 => out.replaced = list,
                1 => out.updated = list,
                _ => out.deleted = list,
            }
        }
        out.server_time = match lookup(tape, cache, b"serverTime")
            .filter(|&a| matches!(tag(tape, a), STR | LIT))
        {
            Some(at) => builder.server_time(tape, at)?,
            None => None,
        };
        Ok(ParsedResponse {
            response_text: None,
            sections: Some(out),
            replaces_account: false,
            facts: routing::facts(tape, routing::FRIEND_TOP_PATH, Shape::FriendTop),
            friends: Some(Arc::new(FriendInput::extract(
                store.extract_limit,
                false,
                |m| roster::friend_top(m, tape, Some(cache)).map(FriendInput::Top),
            ))),
            friend_fields: friend_fields::extract(
                tape,
                Some(cache),
                Source::FriendTop,
                store.extract_limit,
            )
            .map(Arc::new),
            battle: None,
        })
    }
}

#[cfg(test)]
mod tests {
    use crate::fallible::inject::counted;
    use crate::{Refusal, parse_response};

    fn refused_one_by_one(path: &str, body: &str) -> usize {
        let (parsed, count) = counted(None, || parse_response(path, body.as_bytes(), None));
        assert!(parsed.unwrap().sections.is_some());
        for k in 0..count {
            let (refused, _) = counted(Some(k), || parse_response(path, body.as_bytes(), None));
            assert_eq!(refused, Err(Refusal::OutOfMemory), "{path} allocation {k}");
        }
        count
    }

    #[test]
    fn every_section_list_growth_is_counted_and_a_refused_one_is_out_of_memory() {
        let tables = r#""userItem":[{"userId":1,"itemId":100,"num":1}],"userSvt":[{"userId":1,"id":5}],"userQuest":[{"userId":1,"questId":9}],"userEvent":[{"userId":1,"eventId":3}],"userGame":[{"userId":1,"exp":1}]"#;
        let game = format!(
            r#"{{"cache":{{"replaced":{{{tables}}},"updated":{{{tables}}},"deleted":{{"userSvt":[{{"userId":1,"id":5}}]}},"serverTime":1800000000}}}}"#
        );
        let login = format!(
            r#"{{"response":[{{"nid":"login","resCode":"00"}}],"cache":{{"replaced":{{{tables}}},"serverTime":1800000000}}}}"#
        );
        let friend = r#"{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[{"userId":"70001","friendId":"90001","status":3}],"userItem":[{"userId":"70001","itemId":100,"num":1}]},"updated":{"userGame":[{"userId":"70001","name":"Probe"}],"userItem":[{"userId":"70001","itemId":101,"num":1}]},"serverTime":1800000000}}"#;
        let counts = [
            refused_one_by_one("home/top", &game),
            refused_one_by_one("login/top", &login),
            refused_one_by_one("friend/top", friend),
        ];
        assert_eq!(counts, [5, 2, 2]);
    }
}
