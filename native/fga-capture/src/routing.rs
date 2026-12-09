use crate::element::{array, content, field, is_blank, long, object, objects_in, owned};
use crate::write::{entries, items};

pub const LOGIN_PATH: &str = "login/top";
pub const FRIEND_TOP_PATH: &str = "friend/top";
pub const FOLLOWER_LIST_PATH: &str = "follower/list";
pub const BATTLE_RESULT_PATH: &str = "battle/result";

const OWN_TABLES: [&[u8]; 8] = [
    b"userGame",
    b"userItem",
    b"userSvt",
    b"userSvtCollection",
    b"userQuest",
    b"userEquip",
    b"userEvent",
    b"userCommandCode",
];
const SECTIONS: [&[u8]; 3] = [b"replaced", b"updated", b"deleted"];

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub enum OwnUserId {
    #[default]
    None,
    One(Vec<u8>),
    Conflict,
}

impl OwnUserId {
    pub fn id(&self) -> Option<&[u8]> {
        match self {
            OwnUserId::One(id) => Some(id),
            _ => None,
        }
    }

    pub fn is_present(&self) -> bool {
        !matches!(self, OwnUserId::None)
    }
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct RoutingFacts {
    pub user_id: OwnUserId,
    pub friend_owner: Option<Vec<u8>>,
    pub has_follower_info: bool,
}

#[derive(Clone, Copy, PartialEq, Eq)]
pub(crate) enum Shape {
    Login,
    FriendTop,
    Tables,
}

pub(crate) fn facts(tape: &[u8], path: &str, shape: Shape) -> RoutingFacts {
    let cache = object(tape, field(tape, 0, b"cache"));
    RoutingFacts {
        user_id: cache.map_or(OwnUserId::None, |c| user_id(tape, c, shape)),
        friend_owner: if path == FRIEND_TOP_PATH || path == FOLLOWER_LIST_PATH {
            cache.and_then(|c| friend_owner(tape, c))
        } else {
            None
        },
        has_follower_info: (path == FOLLOWER_LIST_PATH || path == BATTLE_RESULT_PATH)
            && cache.is_some_and(|c| has_follower_info(tape, c)),
    }
}

struct Ids {
    first: Option<Vec<u8>>,
    conflict: bool,
}

impl Ids {
    fn add(&mut self, id: &[u8]) {
        if self.conflict || is_blank(id) {
            return;
        }
        let id = owned(id);
        match &self.first {
            None => self.first = Some(id),
            Some(first) if *first != id => self.conflict = true,
            Some(_) => {}
        }
    }
}

fn user_id(tape: &[u8], cache: usize, shape: Shape) -> OwnUserId {
    let mut ids = Ids {
        first: None,
        conflict: false,
    };
    let (sections, tables): (&[&[u8]], &[&[u8]]) = match shape {
        Shape::Login => (&SECTIONS[..1], &OWN_TABLES[..1]),
        _ => (&SECTIONS, &OWN_TABLES),
    };
    for &section in sections {
        let Some(section) = object(tape, field(tape, cache, section)) else {
            continue;
        };
        for &table in tables {
            if shape == Shape::FriendTop {
                if let Some(rows) = object(tape, field(tape, section, table)) {
                    for entry in entries(tape, rows) {
                        ids.add(entry.key);
                    }
                }
                continue;
            }
            let Some(rows) = array(tape, field(tape, section, table)) else {
                continue;
            };
            for row in objects_in(tape, rows) {
                if let Some(id) = content(tape, field(tape, row, b"userId")) {
                    ids.add(id);
                }
            }
        }
    }
    match (ids.first, ids.conflict) {
        (_, true) => OwnUserId::Conflict,
        (Some(id), false) => OwnUserId::One(id),
        (None, false) => OwnUserId::None,
    }
}

fn friend_owner(tape: &[u8], cache: usize) -> Option<Vec<u8>> {
    let mut rows = Vec::new();
    for section in [b"replaced".as_slice(), b"updated"] {
        let Some(section) = object(tape, field(tape, cache, section)) else {
            continue;
        };
        if let Some(list) = array(tape, field(tape, section, b"tblFriend")) {
            rows.extend(items(tape, list));
        }
    }
    if rows.len() < 2 {
        return None;
    }
    let mut common: Option<Vec<Vec<u8>>> = None;
    for row in rows {
        object(tape, Some(row))?;
        let mut sides: Vec<Vec<u8>> = Vec::with_capacity(2);
        for key in [b"userId".as_slice(), b"friendId"] {
            let id = content(tape, field(tape, row, key)).filter(|c| !is_blank(c))?;
            let id = owned(id);
            if !sides.contains(&id) {
                sides.push(id);
            }
        }
        common = Some(match common {
            None => sides,
            Some(kept) => kept.into_iter().filter(|id| sides.contains(id)).collect(),
        });
    }
    match common {
        Some(mut ids) if ids.len() == 1 => ids.pop(),
        _ => None,
    }
}

fn has_follower_info(tape: &[u8], cache: usize) -> bool {
    let Some(updated) = object(tape, field(tape, cache, b"updated")) else {
        return false;
    };
    let Some(followers) = array(tape, field(tape, updated, b"userFollower")) else {
        return false;
    };
    objects_in(tape, followers).any(|f| {
        array(tape, field(tape, f, b"followerInfo")).is_some_and(|infos| {
            objects_in(tape, infos).any(|i| long(tape, field(tape, i, b"type")) == Some(1))
        })
    })
}
