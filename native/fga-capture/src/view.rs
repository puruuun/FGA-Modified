const ROUTING: [&str; 24] = [
    "cache.replaced.userGame",
    "cache.replaced.userItem",
    "cache.replaced.userSvt",
    "cache.replaced.userSvtCollection",
    "cache.replaced.userQuest",
    "cache.replaced.userEquip",
    "cache.replaced.userEvent",
    "cache.replaced.userCommandCode",
    "cache.updated.userGame",
    "cache.updated.userItem",
    "cache.updated.userSvt",
    "cache.updated.userSvtCollection",
    "cache.updated.userQuest",
    "cache.updated.userEquip",
    "cache.updated.userEvent",
    "cache.updated.userCommandCode",
    "cache.deleted.userGame",
    "cache.deleted.userItem",
    "cache.deleted.userSvt",
    "cache.deleted.userSvtCollection",
    "cache.deleted.userQuest",
    "cache.deleted.userEquip",
    "cache.deleted.userEvent",
    "cache.deleted.userCommandCode",
];

const SETUP: [&str; 26] = [
    "cache.replaced.userGame",
    "cache.replaced.userItem",
    "cache.replaced.userSvt",
    "cache.replaced.userSvtCollection",
    "cache.replaced.userQuest",
    "cache.replaced.userEquip",
    "cache.replaced.userEvent",
    "cache.replaced.userCommandCode",
    "cache.updated.userGame",
    "cache.updated.userItem",
    "cache.updated.userSvt",
    "cache.updated.userSvtCollection",
    "cache.updated.userQuest",
    "cache.updated.userEquip",
    "cache.updated.userEvent",
    "cache.updated.userCommandCode",
    "cache.deleted.userGame",
    "cache.deleted.userItem",
    "cache.deleted.userSvt",
    "cache.deleted.userSvtCollection",
    "cache.deleted.userQuest",
    "cache.deleted.userEquip",
    "cache.deleted.userEvent",
    "cache.deleted.userCommandCode",
    "cache.updated.battle",
    "cache.updated.userBattle",
];

const RESULT: [&str; 35] = [
    "cache.replaced.userGame",
    "cache.replaced.userItem",
    "cache.replaced.userSvt",
    "cache.replaced.userSvtCollection",
    "cache.replaced.userQuest",
    "cache.replaced.userEquip",
    "cache.replaced.userEvent",
    "cache.replaced.userCommandCode",
    "cache.updated.userGame",
    "cache.updated.userItem",
    "cache.updated.userSvt",
    "cache.updated.userSvtCollection",
    "cache.updated.userQuest",
    "cache.updated.userEquip",
    "cache.updated.userEvent",
    "cache.updated.userCommandCode",
    "cache.deleted.userGame",
    "cache.deleted.userItem",
    "cache.deleted.userSvt",
    "cache.deleted.userSvtCollection",
    "cache.deleted.userQuest",
    "cache.deleted.userEquip",
    "cache.deleted.userEvent",
    "cache.deleted.userCommandCode",
    "cache.updated.userFollower",
    "cache.updated.tblUserGame",
    "cache.updated.battle",
    "cache.updated.userBattle",
    "response[0].success.resultDropInfos",
    "response[0].success.phaseClearQp",
    "response[0].success.firstClearRewardQp",
    "response[0].success.oldUserGame",
    "response[0].success.oldUserSvtCollection",
    "response[0].success.oldUserSvt",
    "response[0].success.myDeck.svts",
];

pub const WHOLE: &str = "$";
pub const DEFAULT: &str = "*";

pub const VIEW_TABLE: &[(&str, &[&str])] = &[
    (DEFAULT, &ROUTING),
    ("follower/list", &[WHOLE]),
    ("battle/setup", &SETUP),
    ("battle/result", &RESULT),
];

pub const OTHER_PLAYER_TABLES: [&[u8]; 3] =
    [b"otherUserGame", b"userFollower", b"userRecommendFollower"];

pub struct ViewNode {
    pub whole: bool,
    pub first: Option<usize>,
    pub children: Vec<(&'static [u8], usize)>,
}

pub struct SelNode {
    pub keep: bool,
    pub all_arrays: bool,
    pub first: Option<usize>,
    pub children: Vec<(&'static [u8], usize)>,
}

pub struct Selection {
    pub view_whole: bool,
    pub view: Vec<ViewNode>,
    pub nodes: Vec<SelNode>,
}

struct SpecNode {
    keep: bool,
    all_arrays: bool,
    children: Vec<(&'static [u8], usize)>,
}

fn table_for(path: &str) -> &'static [&'static str] {
    VIEW_TABLE
        .iter()
        .find(|(key, _)| *key == path)
        .or_else(|| VIEW_TABLE.iter().find(|(key, _)| *key == DEFAULT))
        .map_or(&[], |(_, paths)| *paths)
}

fn child(nodes: &mut Vec<ViewNode>, parent: usize, key: &'static [u8]) -> usize {
    let found = nodes
        .get(parent)
        .and_then(|n| n.children.iter().find(|(k, _)| *k == key).map(|(_, i)| *i));
    if let Some(index) = found {
        return index;
    }
    let index = nodes.len();
    nodes.push(ViewNode {
        whole: false,
        first: None,
        children: Vec::new(),
    });
    if let Some(n) = nodes.get_mut(parent) {
        n.children.push((key, index));
    }
    index
}

fn first_of(nodes: &mut Vec<ViewNode>, parent: usize) -> usize {
    if let Some(index) = nodes.get(parent).and_then(|n| n.first) {
        return index;
    }
    let index = nodes.len();
    nodes.push(ViewNode {
        whole: false,
        first: None,
        children: Vec::new(),
    });
    if let Some(n) = nodes.get_mut(parent) {
        n.first = Some(index);
    }
    index
}

fn spec() -> Vec<SpecNode> {
    let node = |keep, all_arrays, children| SpecNode {
        keep,
        all_arrays,
        children,
    };
    vec![
        node(false, false, vec![(b"cache".as_slice(), 1)]),
        node(
            false,
            false,
            vec![
                (b"replaced".as_slice(), 2),
                (b"updated".as_slice(), 3),
                (b"deleted".as_slice(), 4),
                (b"serverTime".as_slice(), 5),
            ],
        ),
        node(false, true, Vec::new()),
        node(false, true, Vec::new()),
        node(false, true, Vec::new()),
        node(true, false, Vec::new()),
    ]
}

impl Selection {
    pub fn for_path(path: &str) -> Selection {
        Selection::from_paths(table_for(path))
    }

    pub fn whole() -> Selection {
        Selection::from_paths(&[WHOLE])
    }

    fn from_paths(paths: &[&'static str]) -> Selection {
        let view_whole = paths.contains(&WHOLE);
        let mut view = vec![ViewNode {
            whole: false,
            first: None,
            children: Vec::new(),
        }];
        if !view_whole {
            for path in paths {
                let mut node = 0;
                for segment in path.split('.') {
                    let (name, first) = match segment.strip_suffix("[0]") {
                        Some(name) => (name, true),
                        None => (segment, false),
                    };
                    node = child(&mut view, node, name.as_bytes());
                    if first {
                        node = first_of(&mut view, node);
                    }
                }
                if let Some(n) = view.get_mut(node) {
                    n.whole = true;
                }
            }
        } else if let Some(n) = view.get_mut(0) {
            n.whole = true;
        }
        let spec = spec();
        let mut nodes = Vec::new();
        union(&view, &spec, Some(0), Some(0), &mut nodes);
        Selection {
            view_whole,
            view,
            nodes,
        }
    }
}

fn union(
    view: &[ViewNode],
    spec: &[SpecNode],
    v: Option<usize>,
    s: Option<usize>,
    nodes: &mut Vec<SelNode>,
) -> usize {
    let vn = v.and_then(|i| view.get(i));
    let sn = s.and_then(|i| spec.get(i));
    let index = nodes.len();
    let keep = vn.is_some_and(|n| n.whole)
        || sn.is_some_and(|n| n.keep)
        || (vn.is_some_and(|n| n.first.is_some()) && sn.is_some());
    nodes.push(SelNode {
        keep,
        all_arrays: sn.is_some_and(|n| n.all_arrays),
        first: None,
        children: Vec::new(),
    });
    if keep {
        return index;
    }
    let first = vn
        .and_then(|n| n.first)
        .map(|f| union(view, spec, Some(f), None, nodes));
    let mut keys: Vec<&'static [u8]> = Vec::new();
    for (key, _) in vn.map(|n| n.children.as_slice()).unwrap_or_default() {
        keys.push(key);
    }
    for (key, _) in sn.map(|n| n.children.as_slice()).unwrap_or_default() {
        if !keys.contains(key) {
            keys.push(key);
        }
    }
    let mut children = Vec::new();
    for key in keys {
        let vc = vn.and_then(|n| n.children.iter().find(|(k, _)| *k == key).map(|(_, i)| *i));
        let sc = sn.and_then(|n| n.children.iter().find(|(k, _)| *k == key).map(|(_, i)| *i));
        children.push((key, union(view, spec, vc, sc, nodes)));
    }
    if let Some(node) = nodes.get_mut(index) {
        node.first = first;
        node.children = children;
    }
    index
}
