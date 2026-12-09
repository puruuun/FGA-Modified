#![allow(dead_code)]

use fga_capture::captured::CapturedBattle;
use fga_capture::merge::Merge;
use fga_capture::outside::OpenEntry;
use fga_capture::summary::AccountSummary;
use fga_capture::wtf8::Wtf8;
use fga_capture::{ParsedResponse, Sections};
use serde_json::{Value, json};
use std::path::{Path, PathBuf};

pub fn c2_dir() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests")
        .join("c2")
}

pub fn read_json(path: &Path) -> Value {
    let bytes = std::fs::read(path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_slice(&bytes).unwrap_or_else(|e| panic!("{}: {e}", path.display()))
}

pub fn entry_utf16(e: &OpenEntry) -> Option<Value> {
    let empty = Wtf8::default();
    let mut texts = vec![&e.id, &e.account_id, &e.period.account_id];
    texts.extend(
        e.period
            .sources
            .iter()
            .map(|s| s.source.path.as_ref().unwrap_or(&empty)),
    );
    texts.iter().any(|t| t.has_lone_surrogate()).then(|| {
        Value::Array(
            texts
                .iter()
                .map(|t| json!(t.utf16().collect::<Vec<u16>>()))
                .collect(),
        )
    })
}

pub fn text_with_units(call: &Value, key: &str) -> Wtf8 {
    match call.get(format!("{key}Utf16")) {
        Some(units) => Wtf8::from_utf16(
            &units
                .as_array()
                .unwrap()
                .iter()
                .map(|u| u16::try_from(u.as_u64().unwrap()).unwrap())
                .collect::<Vec<_>>(),
        ),
        None => Wtf8::from(call[key].as_str().unwrap()),
    }
}

pub fn path_of(target: &str) -> String {
    let cut = target.find(['?', '#']).unwrap_or(target.len());
    let target = &target[..cut];
    let after_scheme = match target.find("://") {
        Some(at) => &target[at + 3..],
        None => target,
    };
    match after_scheme.find('/') {
        Some(at) => after_scheme[at..].trim_start_matches('/').to_owned(),
        None => String::new(),
    }
}

pub fn summary_value(s: &AccountSummary) -> Value {
    json!({
        "masterName": s.master_name,
        "level": s.level,
        "ap": s.ap,
        "apMax": s.ap_max,
        "carryOverActPoint": s.carry_over_act_point,
        "stone": s.stone,
        "freeStone": s.free_stone,
        "chargeStone": s.charge_stone,
        "fragments": s.fragments,
        "goldenApples": s.golden_apples,
        "silverApples": s.silver_apples,
        "bronzeApples": s.bronze_apples,
        "copperApples": s.copper_apples,
        "bronzeSaplings": s.bronze_saplings,
        "tickets": s.tickets,
        "manaPrisms": s.mana_prisms,
        "rarePrisms": s.rare_prisms,
        "qp": s.qp,
        "snapshotTime": s.snapshot_time,
        "lastUpdateTime": s.last_update_time,
        "actRecoverAt": s.act_recover_at,
    })
}

pub fn result_name(merge: &Merge) -> &'static str {
    match merge {
        Merge::Failure(_) => "mergeFailure",
        Merge::NoState => "noState",
        Merge::Unchanged => "unchanged",
        Merge::Changed(_) => "changed",
    }
}

fn quoted(text: &[u8], out: &mut Vec<u8>) {
    out.push(b'"');
    for &b in text {
        if b == b'"' || b == b'\\' {
            out.push(b'\\');
        }
        out.push(b);
    }
    out.push(b'"');
}

fn section(
    list: &[(fga_capture::response::Text, fga_capture::response::Text)],
    quote: bool,
    out: &mut Vec<u8>,
) {
    out.push(b'{');
    for (i, (name, rows)) in list.iter().enumerate() {
        if i > 0 {
            out.push(b',');
        }
        out.push(b'"');
        out.extend_from_slice(name);
        out.extend_from_slice(b"\":");
        if quote {
            quoted(rows, out);
        } else {
            out.extend_from_slice(rows);
        }
    }
    out.push(b'}');
}

fn sections(s: &Sections, out: &mut Vec<u8>) {
    out.extend_from_slice(b"{\"replaced\":");
    section(&s.replaced, true, out);
    out.extend_from_slice(b",\"updated\":");
    section(&s.updated, false, out);
    out.extend_from_slice(b",\"deleted\":");
    section(&s.deleted, false, out);
    out.extend_from_slice(b",\"serverTime\":");
    match &s.server_time {
        Some(t) => out.extend_from_slice(t),
        None => out.extend_from_slice(b"null"),
    }
    out.push(b'}');
}

pub fn golden_tail(p: &ParsedResponse) -> Vec<u8> {
    let mut out = b",\"responseText\":".to_vec();
    match &p.response_text {
        Some(t) => quoted(t, &mut out),
        None => out.extend_from_slice(b"null"),
    }
    out.extend_from_slice(b",\"sections\":");
    match &p.sections {
        Some(s) => sections(s, &mut out),
        None => out.extend_from_slice(b"null"),
    }
    out.extend_from_slice(b",\"replacesAccount\":");
    out.extend_from_slice(if p.replaces_account {
        b"true"
    } else {
        b"false"
    });
    out.push(b'}');
    out
}

pub fn base64(text: &str) -> Vec<u8> {
    let mut out = Vec::new();
    let mut acc = 0u32;
    let mut bits = 0;
    for c in text.bytes() {
        let v = match c {
            b'A'..=b'Z' => c - b'A',
            b'a'..=b'z' => c - b'a' + 26,
            b'0'..=b'9' => c - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            b'=' => break,
            _ => panic!("bad base64 byte {c}"),
        };
        acc = (acc << 6) | u32::from(v);
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((acc >> bits) as u8);
            acc &= (1 << bits) - 1;
        }
    }
    out
}

pub fn sha256_hex(data: &[u8]) -> String {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4,
        0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe,
        0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f,
        0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
        0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc,
        0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
        0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116,
        0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
        0xc67178f2,
    ];
    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab,
        0x5be0cd19,
    ];
    let mut message = data.to_vec();
    let bit_len = (data.len() as u64).wrapping_mul(8);
    message.push(0x80);
    while message.len() % 64 != 56 {
        message.push(0);
    }
    message.extend_from_slice(&bit_len.to_be_bytes());
    for block in message.chunks(64) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                block[4 * i],
                block[4 * i + 1],
                block[4 * i + 2],
                block[4 * i + 3],
            ]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16]
                .wrapping_add(s0)
                .wrapping_add(w[i - 7])
                .wrapping_add(s1);
        }
        let mut v = h;
        for i in 0..64 {
            let s1 = v[4].rotate_right(6) ^ v[4].rotate_right(11) ^ v[4].rotate_right(25);
            let ch = (v[4] & v[5]) ^ (!v[4] & v[6]);
            let t1 = v[7]
                .wrapping_add(s1)
                .wrapping_add(ch)
                .wrapping_add(K[i])
                .wrapping_add(w[i]);
            let s0 = v[0].rotate_right(2) ^ v[0].rotate_right(13) ^ v[0].rotate_right(22);
            let maj = (v[0] & v[1]) ^ (v[0] & v[2]) ^ (v[1] & v[2]);
            let t2 = s0.wrapping_add(maj);
            v = [
                t1.wrapping_add(t2),
                v[0],
                v[1],
                v[2],
                v[3].wrapping_add(t1),
                v[4],
                v[5],
                v[6],
            ];
        }
        for i in 0..8 {
            h[i] = h[i].wrapping_add(v[i]);
        }
    }
    h.iter().map(|x| format!("{x:08x}")).collect()
}

pub fn temp_dir(label: &str) -> PathBuf {
    let dir = std::env::temp_dir().join(format!(
        "fga-c2-{label}-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .unwrap()
            .as_nanos()
    ));
    std::fs::create_dir_all(&dir).unwrap();
    dir
}

pub fn copy_tree(from: &Path, to: &Path) {
    if !from.exists() {
        return;
    }
    for entry in std::fs::read_dir(from).unwrap() {
        let entry = entry.unwrap();
        let target = to.join(entry.file_name());
        if entry.file_type().unwrap().is_dir() {
            std::fs::create_dir_all(&target).unwrap();
            copy_tree(&entry.path(), &target);
        } else {
            std::fs::copy(entry.path(), &target).unwrap();
        }
    }
}

fn int_or_null(value: Option<impl ToString>, out: &mut Vec<u8>) {
    match value {
        Some(v) => out.extend_from_slice(v.to_string().as_bytes()),
        None => out.extend_from_slice(b"null"),
    }
}

pub fn battle_text(battle: Option<&CapturedBattle>, out: &mut Vec<u8>) {
    let Some(battle) = battle else {
        out.extend_from_slice(b"null");
        return;
    };
    out.extend_from_slice(b"{\"drops\":");
    match &battle.drops {
        None => out.extend_from_slice(b"null"),
        Some(drops) => {
            out.push(b'{');
            for (i, (id, num)) in drops.iter().enumerate() {
                if i > 0 {
                    out.push(b',');
                }
                out.extend_from_slice(format!("\"{id}\":{num}").as_bytes());
            }
            out.push(b'}');
        }
    }
    out.extend_from_slice(b",\"bond\":");
    match &battle.bond {
        None => out.extend_from_slice(b"null"),
        Some(rows) => {
            out.push(b'[');
            for (i, row) in rows.iter().enumerate() {
                if i > 0 {
                    out.push(b',');
                }
                out.extend_from_slice(format!("{{\"slot\":{},\"svtId\":", row.slot).as_bytes());
                int_or_null(row.svt_id, out);
                out.extend_from_slice(b",\"oldRank\":");
                int_or_null(row.old_rank, out);
                out.extend_from_slice(b",\"newRank\":");
                int_or_null(row.new_rank, out);
                out.extend_from_slice(b",\"cap\":");
                int_or_null(row.cap, out);
                out.extend_from_slice(b",\"gained\":");
                int_or_null(row.gained, out);
                out.extend_from_slice(b",\"initPos\":");
                int_or_null(row.init_pos, out);
                out.push(b'}');
            }
            out.push(b']');
        }
    }
    out.push(b'}');
}
