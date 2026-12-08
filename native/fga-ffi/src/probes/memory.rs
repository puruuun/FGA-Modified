// #924, docs/agents/rust-native.md

use std::cell::RefCell;
use std::collections::BTreeMap;
use std::time::{Duration, Instant};

use fga_sensing::stages::{Point, Stages};

use super::ocr::json_string;

pub const STATUS: &str = "/proc/self/status";
pub const SMAPS_ROLLUP: &str = "/proc/self/smaps_rollup";
pub const MEMINFO: &str = "/proc/meminfo";
pub const CLEAR_REFS: &str = "/proc/self/clear_refs";

const POINT_FIELDS: [(&str, &str, &str); 8] = [
    (STATUS, "VmRSS", "vmRssKb"),
    (STATUS, "VmHWM", "vmHwmKb"),
    (STATUS, "RssAnon", "rssAnonKb"),
    (STATUS, "RssFile", "rssFileKb"),
    (SMAPS_ROLLUP, "Pss", "pssKb"),
    (SMAPS_ROLLUP, "Pss_Anon", "pssAnonKb"),
    (MEMINFO, "MemTotal", "memTotalKb"),
    (MEMINFO, "MemAvailable", "memAvailableKb"),
];

const MARK_FIELDS: [(&str, &str, &str); 2] =
    [(STATUS, "VmRSS", "vmRssKb"), (SMAPS_ROLLUP, "Pss", "pssKb")];

pub fn kb_field(text: &str, key: &str) -> Option<u64> {
    text.lines().find_map(|line| {
        line.strip_prefix(key)?
            .strip_prefix(':')?
            .trim()
            .strip_suffix("kB")?
            .trim()
            .parse()
            .ok()
    })
}

fn read_file(path: &str) -> Result<String, String> {
    std::fs::read_to_string(path).map_err(|e| e.to_string())
}

pub struct MemoryReader<F = fn(&str) -> Result<String, String>> {
    read: F,
    errors: BTreeMap<String, String>,
}

impl Default for MemoryReader {
    fn default() -> Self {
        Self::with_reader(read_file)
    }
}

impl<F: Fn(&str) -> Result<String, String>> MemoryReader<F> {
    pub fn with_reader(read: F) -> Self {
        MemoryReader {
            read,
            errors: BTreeMap::new(),
        }
    }

    fn fields(&mut self, wanted: &[(&'static str, &'static str, &'static str)]) -> String {
        let mut files: BTreeMap<&str, Option<String>> = BTreeMap::new();
        let mut items = Vec::with_capacity(wanted.len());
        for &(file, key, name) in wanted {
            let text = files
                .entry(file)
                .or_insert_with(|| match (self.read)(file) {
                    Ok(text) => Some(text),
                    Err(e) => {
                        self.errors
                            .entry(file.to_owned())
                            .or_insert_with(|| format!("{file}: {e}"));
                        None
                    }
                });
            let value = match text.as_deref() {
                Some(text) => match kb_field(text, key) {
                    Some(kb) => kb.to_string(),
                    None => {
                        self.errors
                            .entry(format!("{file} {key}"))
                            .or_insert_with(|| format!("{file} has no kB value for {key}"));
                        "null".to_owned()
                    }
                },
                None => "null".to_owned(),
            };
            items.push(format!("\"{name}\":{value}"));
        }
        format!("{{{}}}", items.join(","))
    }

    pub fn point(&mut self) -> String {
        self.fields(&POINT_FIELDS)
    }

    pub fn mark(&mut self) -> String {
        self.fields(&MARK_FIELDS)
    }

    pub fn errors_json(&self) -> String {
        let items: Vec<String> = self.errors.values().map(|e| json_string(e)).collect();
        format!("[{}]", items.join(","))
    }

    pub fn error_count(&self) -> usize {
        self.errors.len()
    }
}

pub fn reset_peak() -> Result<(), String> {
    std::fs::write(CLEAR_REFS, "5").map_err(|e| format!("{CLEAR_REFS}: {e}"))
}

pub const PEAK_OF_CONFIGURATION: &str = "reads and warm-ups of this configuration";
pub const PEAK_OF_PROCESS: &str = "process";

pub fn peak_json(reset: &Result<(), String>) -> String {
    match reset {
        Ok(()) => format!(
            "\"peakReset\":\"ok\",\"peakScope\":{}",
            json_string(PEAK_OF_CONFIGURATION)
        ),
        Err(e) => format!(
            "\"peakReset\":{{\"error\":{}}},\"peakScope\":{}",
            json_string(e),
            json_string(PEAK_OF_PROCESS)
        ),
    }
}

pub fn point_name(point: Point) -> &'static str {
    match point {
        Point::LoadStart => "LoadStart",
        Point::Parsed => "Parsed",
        Point::Analysed => "Analysed",
        Point::Planned => "Planned",
        Point::Loaded => "Loaded",
        _ => "other",
    }
}

struct Mark {
    name: String,
    at: Instant,
    sample: Duration,
    in_load: bool,
    memory: String,
}

pub struct MemoryStages<'a, F> {
    reader: &'a RefCell<MemoryReader<F>>,
    marks: RefCell<Vec<Mark>>,
}

impl<'a, F: Fn(&str) -> Result<String, String>> MemoryStages<'a, F> {
    pub fn new(reader: &'a RefCell<MemoryReader<F>>) -> Self {
        MemoryStages {
            reader,
            marks: RefCell::new(Vec::new()),
        }
    }

    fn record(&self, name: &str, in_load: bool) {
        let at = Instant::now();
        let memory = self.reader.borrow_mut().mark();
        let sample = at.elapsed();
        self.marks.borrow_mut().push(Mark {
            name: name.to_owned(),
            at,
            sample,
            in_load,
            memory,
        });
    }

    pub fn add(&self, name: &str) {
        self.record(name, false);
    }

    pub fn load_sampling(&self) -> Duration {
        self.marks
            .borrow()
            .iter()
            .filter(|m| m.in_load)
            .fold(Duration::ZERO, |sum, m| sum.saturating_add(m.sample))
    }

    pub fn sampling(&self) -> Duration {
        self.marks
            .borrow()
            .iter()
            .fold(Duration::ZERO, |sum, m| sum.saturating_add(m.sample))
    }

    pub fn json(&self) -> String {
        let marks = self.marks.borrow();
        let Some(first) = marks.first().map(|m| m.at) else {
            return "{\"marks\":[],\"sampleUs\":0,\"loadSampleUs\":0}".to_owned();
        };
        let items: Vec<String> = marks
            .iter()
            .map(|m| {
                format!(
                    "{{\"point\":{},\"us\":{},\"sampleUs\":{},\"inLoad\":{},\"memory\":{}}}",
                    json_string(&m.name),
                    m.at.saturating_duration_since(first).as_micros(),
                    m.sample.as_micros(),
                    m.in_load,
                    m.memory
                )
            })
            .collect();
        format!(
            "{{\"marks\":[{}],\"sampleUs\":{},\"loadSampleUs\":{}}}",
            items.join(","),
            self.sampling().as_micros(),
            self.load_sampling().as_micros()
        )
    }
}

impl<F: Fn(&str) -> Result<String, String>> Stages for MemoryStages<'_, F> {
    fn mark(&self, point: Point) {
        self.record(point_name(point), true);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn fake(path: &str) -> Result<String, String> {
        match path {
            STATUS => Ok(
                "Name:\tx\nVmHWM:\t  900 kB\nVmRSSx:\t  1 kB\nVmRSS:\t  800 kB\nRssAnon:\t 500 kB\n\
                          RssFile:\t 300 kB\nRssShmem:\t 0 kB\n"
                    .to_owned(),
            ),
            SMAPS_ROLLUP => Ok(
                "Rss:  800 kB\nPss_Dirty: 10 kB\nPss_Anon:  450 kB\nPss:  700 kB\n\
                                Pss_File: 250 kB\n"
                    .to_owned(),
            ),
            _ => Err("Permission denied (os error 13)".to_owned()),
        }
    }

    #[test]
    fn a_point_reads_every_field_by_its_exact_key() {
        let mut reader = MemoryReader::with_reader(fake);
        let value: serde_json::Value = serde_json::from_str(&reader.point()).unwrap();
        assert_eq!(value["vmRssKb"], 800);
        assert_eq!(value["vmHwmKb"], 900);
        assert_eq!(value["rssAnonKb"], 500);
        assert_eq!(value["rssFileKb"], 300);
        assert_eq!(value["pssKb"], 700);
        assert_eq!(value["pssAnonKb"], 450);
        assert!(value["memTotalKb"].is_null());
        assert!(value["memAvailableKb"].is_null());
    }

    #[test]
    fn an_unreadable_file_is_reported_once() {
        let mut reader = MemoryReader::with_reader(fake);
        for _ in 0..3 {
            reader.point();
        }
        assert_eq!(reader.error_count(), 1);
        assert_eq!(
            reader.errors_json(),
            "[\"/proc/meminfo: Permission denied (os error 13)\"]"
        );
    }

    #[test]
    fn a_missing_key_is_reported_once_and_left_null() {
        let mut reader = MemoryReader::with_reader(|path: &str| match path {
            STATUS => Ok("VmRSS: 5 kB\n".to_owned()),
            _ => Ok(String::new()),
        });
        let value: serde_json::Value = serde_json::from_str(&reader.mark()).unwrap();
        assert_eq!(value["vmRssKb"], 5);
        assert!(value["pssKb"].is_null());
        reader.mark();
        assert_eq!(
            reader.errors_json(),
            "[\"/proc/self/smaps_rollup has no kB value for Pss\"]"
        );
    }

    #[test]
    fn the_peak_scope_follows_the_reset() {
        let ok: serde_json::Value =
            serde_json::from_str(&format!("{{{}}}", peak_json(&Ok(())))).unwrap();
        assert_eq!(ok["peakReset"], "ok");
        assert_eq!(ok["peakScope"], PEAK_OF_CONFIGURATION);
        let refused: serde_json::Value = serde_json::from_str(&format!(
            "{{{}}}",
            peak_json(&Err(
                "/proc/self/clear_refs: Permission denied (os error 13)".to_owned()
            ))
        ))
        .unwrap();
        assert_eq!(
            refused["peakReset"]["error"],
            "/proc/self/clear_refs: Permission denied (os error 13)"
        );
        assert_eq!(refused["peakScope"], PEAK_OF_PROCESS);
    }

    #[test]
    fn the_load_marks_keep_their_order_and_memory() {
        let reader = RefCell::new(MemoryReader::with_reader(fake));
        let stages = MemoryStages::new(&reader);
        for point in [
            Point::LoadStart,
            Point::Parsed,
            Point::Analysed,
            Point::Planned,
            Point::Loaded,
        ] {
            stages.mark(point);
        }
        stages.add("afterDrop");
        let value: serde_json::Value = serde_json::from_str(&stages.json()).unwrap();
        let names: Vec<&str> = value["marks"]
            .as_array()
            .unwrap()
            .iter()
            .map(|m| m["point"].as_str().unwrap())
            .collect();
        assert_eq!(
            names,
            [
                "LoadStart",
                "Parsed",
                "Analysed",
                "Planned",
                "Loaded",
                "afterDrop"
            ]
        );
        assert_eq!(value["marks"][0]["us"], 0);
        let marks = value["marks"].as_array().unwrap();
        let in_load: Vec<bool> = marks
            .iter()
            .map(|m| m["inLoad"].as_bool().unwrap())
            .collect();
        assert_eq!(in_load, [true, true, true, true, true, false]);
        assert_eq!(
            value["loadSampleUs"].as_u64(),
            Some(stages.load_sampling().as_micros() as u64)
        );
        assert_eq!(
            value["sampleUs"].as_u64(),
            Some(stages.sampling().as_micros() as u64)
        );
        assert!(stages.load_sampling() <= stages.sampling());
        assert_eq!(
            stages.sampling(),
            stages.load_sampling() + stages.marks.borrow()[5].sample
        );
        assert_eq!(value["marks"][5]["memory"]["pssKb"], 700);
        assert_eq!(value["marks"][5]["memory"]["vmRssKb"], 800);
    }
}
