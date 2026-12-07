// #924, docs/agents/rust-native.md

use std::collections::BTreeMap;
use std::path::Path;

use fga_sensing::image::GrayImage;
use fga_sensing::preprocess::{MAX_CROP_HEIGHT, MAX_CROP_WIDTH};

use super::ocr::json_string;

pub const MAX_CROPS: usize = 4096;
pub const MAX_PIXELS: usize = 64 * 1024 * 1024;
pub const MAX_WORKERS: usize = 4;
pub const MAX_LISTED_CPUS: u32 = 4096;

const SYS_CPU: &str = "/sys/devices/system/cpu";
const CORE_FILES: [&str; 5] = [
    "cpu_capacity",
    "cpufreq/cpuinfo_max_freq",
    "cpufreq/related_cpus",
    "topology/cluster_id",
    "topology/package_id",
];

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Core {
    pub cpu: u32,
    pub capacity: Option<u64>,
    pub max_freq_khz: Option<u64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Basis {
    Capacity,
    MaxFreq,
}

impl Basis {
    pub fn name(self) -> &'static str {
        match self {
            Basis::Capacity => "cpu_capacity",
            Basis::MaxFreq => "cpuinfo_max_freq",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FastSet {
    pub cores: Vec<u32>,
    pub basis: Basis,
    pub reason: String,
}

enum Ranking {
    Top(Vec<u32>, u64, Vec<u64>),
    Missing(Vec<u32>),
    Equal(u64),
}

fn rank(candidates: &[&Core], value: fn(&Core) -> Option<u64>) -> Ranking {
    let missing: Vec<u32> = candidates
        .iter()
        .filter(|core| value(core).is_none())
        .map(|core| core.cpu)
        .collect();
    if !missing.is_empty() {
        return Ranking::Missing(missing);
    }
    let values: Vec<u64> = candidates.iter().filter_map(|core| value(core)).collect();
    let (Some(&top), Some(&bottom)) = (values.iter().max(), values.iter().min()) else {
        return Ranking::Missing(Vec::new());
    };
    if top == bottom {
        return Ranking::Equal(top);
    }
    let fast = candidates
        .iter()
        .filter(|core| value(core) == Some(top))
        .map(|core| core.cpu)
        .collect();
    let mut others: Vec<u64> = values.into_iter().filter(|&v| v != top).collect();
    others.sort_unstable();
    others.dedup();
    Ranking::Top(fast, top, others)
}

fn cpu_names(cpus: &[u32]) -> String {
    cpus.iter()
        .map(|cpu| format!("cpu{cpu}"))
        .collect::<Vec<_>>()
        .join(",")
}

fn ranking_note(basis: Basis, ranking: &Ranking) -> String {
    match ranking {
        Ranking::Top(fast, top, others) => format!(
            "{} {top} on {} against {:?} on the other allowed cores",
            basis.name(),
            cpu_names(fast),
            others
        ),
        Ranking::Missing(cpus) => format!("{} missing on {}", basis.name(), cpu_names(cpus)),
        Ranking::Equal(value) => format!("{} {value} on every allowed core", basis.name()),
    }
}

pub fn choose_fast(cores: &[Core], allowed: Option<&[u32]>) -> Result<FastSet, String> {
    let Some(allowed) = allowed else {
        return Err("no fast set: the allowed core list could not be read".to_owned());
    };
    let candidates: Vec<&Core> = cores
        .iter()
        .filter(|core| allowed.contains(&core.cpu))
        .collect();
    if candidates.is_empty() {
        return Err(format!(
            "no fast set: none of the allowed cores {allowed:?} is listed under {SYS_CPU}"
        ));
    }
    let left_out: Vec<u32> = cores
        .iter()
        .filter(|core| !allowed.contains(&core.cpu))
        .map(|core| core.cpu)
        .collect();
    let outside = if left_out.is_empty() {
        String::new()
    } else {
        format!("; {} not allowed and not considered", cpu_names(&left_out))
    };
    let by_capacity = rank(&candidates, |core| core.capacity);
    if let Ranking::Top(fast, _, _) = &by_capacity {
        return Ok(FastSet {
            cores: fast.clone(),
            basis: Basis::Capacity,
            reason: format!("{}{outside}", ranking_note(Basis::Capacity, &by_capacity)),
        });
    }
    let by_freq = rank(&candidates, |core| core.max_freq_khz);
    let notes = format!(
        "{}; {}{outside}",
        ranking_note(Basis::Capacity, &by_capacity),
        ranking_note(Basis::MaxFreq, &by_freq)
    );
    match by_freq {
        Ranking::Top(fast, _, _) => Ok(FastSet {
            cores: fast,
            basis: Basis::MaxFreq,
            reason: notes,
        }),
        _ => Err(format!("no fast set: {notes}")),
    }
}

pub fn parse_cpu_list(text: &str) -> Option<Vec<u32>> {
    let text = text.trim();
    if text.is_empty() {
        return Some(Vec::new());
    }
    let mut cpus = Vec::new();
    for part in text.split(',') {
        let part = part.trim();
        let (first, last) = match part.split_once('-') {
            Some((a, b)) => (a.trim().parse::<u32>().ok()?, b.trim().parse::<u32>().ok()?),
            None => {
                let cpu = part.parse::<u32>().ok()?;
                (cpu, cpu)
            }
        };
        if first > last || last >= MAX_LISTED_CPUS {
            return None;
        }
        cpus.extend(first..=last);
    }
    cpus.sort_unstable();
    cpus.dedup();
    Some(cpus)
}

pub fn status_value<'a>(status: &'a str, key: &str) -> Option<&'a str> {
    status
        .lines()
        .find_map(|line| line.strip_prefix(key)?.strip_prefix(':'))
        .map(str::trim)
}

pub fn cpu_number(name: &str) -> Option<u32> {
    let digits = name.strip_prefix("cpu")?;
    if digits.is_empty() || !digits.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    digits.parse().ok()
}

fn read_text(path: &Path) -> Result<String, String> {
    std::fs::read_to_string(path)
        .map(|text| text.trim().to_owned())
        .map_err(|e| e.to_string())
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CoreFiles {
    pub cpu: u32,
    pub files: Vec<(&'static str, Result<String, String>)>,
}

impl CoreFiles {
    fn value(&self, name: &str) -> Option<u64> {
        self.files
            .iter()
            .find(|(file, _)| *file == name)
            .and_then(|(_, value)| value.as_ref().ok())
            .and_then(|text| text.parse().ok())
    }

    pub fn core(&self) -> Core {
        Core {
            cpu: self.cpu,
            capacity: self.value("cpu_capacity"),
            max_freq_khz: self.value("cpufreq/cpuinfo_max_freq"),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Survey {
    pub listing: Result<(), String>,
    pub cores: Vec<CoreFiles>,
    pub allowed_list: Result<String, String>,
    pub cpuset: Result<String, String>,
}

impl Survey {
    pub fn read() -> Survey {
        let base = Path::new(SYS_CPU);
        let (listing, mut cpus) = match std::fs::read_dir(base) {
            Ok(entries) => (
                Ok(()),
                entries
                    .filter_map(Result::ok)
                    .filter_map(|entry| cpu_number(entry.file_name().to_str()?))
                    .collect::<Vec<u32>>(),
            ),
            Err(e) => (Err(e.to_string()), Vec::new()),
        };
        cpus.sort_unstable();
        let cores = cpus
            .into_iter()
            .map(|cpu| CoreFiles {
                cpu,
                files: CORE_FILES
                    .iter()
                    .map(|&file| (file, read_text(&base.join(format!("cpu{cpu}")).join(file))))
                    .collect(),
            })
            .collect();
        let allowed_list = read_text(Path::new("/proc/self/status")).and_then(|status| {
            status_value(&status, "Cpus_allowed_list")
                .map(str::to_owned)
                .ok_or_else(|| "/proc/self/status has no Cpus_allowed_list".to_owned())
        });
        Survey {
            listing,
            cores,
            allowed_list,
            cpuset: read_text(Path::new("/proc/self/cpuset")),
        }
    }

    pub fn cores(&self) -> Vec<Core> {
        self.cores.iter().map(CoreFiles::core).collect()
    }

    pub fn cpus(&self) -> Vec<u32> {
        self.cores.iter().map(|core| core.cpu).collect()
    }

    pub fn allowed(&self) -> Option<Vec<u32>> {
        self.allowed_list
            .as_ref()
            .ok()
            .and_then(|text| parse_cpu_list(text))
    }

    pub fn fast(&self) -> Result<FastSet, String> {
        choose_fast(&self.cores(), self.allowed().as_deref())
    }

    pub fn json(&self) -> String {
        let cores: Vec<String> = self
            .cores
            .iter()
            .map(|core| {
                let files: Vec<String> = core
                    .files
                    .iter()
                    .map(|(file, value)| format!("{}:{}", json_string(file), read_json(value)))
                    .collect();
                format!("{{\"cpu\":{},\"files\":{{{}}}}}", core.cpu, files.join(","))
            })
            .collect();
        format!(
            "{{\"listing\":{},\"cores\":[{}],\"allowedList\":{},\"allowed\":{},\"cpuset\":{},{}}}",
            match &self.listing {
                Ok(()) => "\"ok\"".to_owned(),
                Err(e) => error_json(e),
            },
            cores.join(","),
            read_json(&self.allowed_list),
            optional_list(self.allowed().as_deref()),
            read_json(&self.cpuset),
            fast_json(&self.fast()),
        )
    }
}

pub fn error_json(message: &str) -> String {
    format!("{{\"error\":{}}}", json_string(message))
}

fn read_json(value: &Result<String, String>) -> String {
    match value {
        Ok(text) => json_string(text),
        Err(e) => error_json(e),
    }
}

pub fn list_json<T: std::fmt::Display>(values: &[T]) -> String {
    let items: Vec<String> = values.iter().map(ToString::to_string).collect();
    format!("[{}]", items.join(","))
}

pub fn optional_list(values: Option<&[u32]>) -> String {
    values.map_or("null".to_owned(), list_json)
}

pub fn fast_json(fast: &Result<FastSet, String>) -> String {
    match fast {
        Ok(set) => format!(
            "\"fast\":{{\"cores\":{},\"basis\":{},\"reason\":{}}}",
            list_json(&set.cores),
            json_string(set.basis.name()),
            json_string(&set.reason)
        ),
        Err(reason) => format!("\"fast\":null,\"noFast\":{}", json_string(reason)),
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Pin {
    None,
    Shared,
    Own,
}

impl Pin {
    pub fn from_code(code: i32) -> Result<Pin, String> {
        match code {
            0 => Ok(Pin::None),
            1 => Ok(Pin::Shared),
            2 => Ok(Pin::Own),
            _ => Err(format!("unknown pin mode {code}: 0 none, 1 shared, 2 own")),
        }
    }

    pub fn name(self) -> &'static str {
        match self {
            Pin::None => "none",
            Pin::Shared => "shared",
            Pin::Own => "own",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Plan {
    pub threads: usize,
    pub workers: usize,
    pub pin: Pin,
    pub targets: Vec<Vec<u32>>,
}

pub fn plan(
    threads: usize,
    workers: i32,
    pin: Pin,
    allowed: Option<&[u32]>,
    fast: &Result<FastSet, String>,
) -> Result<Result<Plan, String>, String> {
    if pin == Pin::Own && threads > 1 {
        return Err("pin mode own runs one-thread recognisers only".to_owned());
    }
    let workers = match usize::try_from(workers) {
        Ok(0) => {
            let Some(allowed) = allowed else {
                return Ok(Err(
                    "not applicable: the allowed core list could not be read".to_owned(),
                ));
            };
            let auto = allowed.len().saturating_sub(1).min(MAX_WORKERS);
            if auto < 2 {
                return Ok(Err(format!(
                    "not applicable: {} allowed cores give {auto} workers, fewer than two",
                    allowed.len()
                )));
            }
            auto
        }
        Ok(n) if n <= MAX_WORKERS => n,
        _ => return Err(format!("invalid worker count {workers}: 0..={MAX_WORKERS}")),
    };
    if pin == Pin::Shared && workers != 1 {
        return Err("pin mode shared runs one worker only".to_owned());
    }
    let targets = match pin {
        Pin::None => vec![Vec::new(); workers],
        Pin::Shared | Pin::Own => {
            let set = match fast {
                Ok(set) => set,
                Err(reason) => return Ok(Err(format!("not applicable: {reason}"))),
            };
            if pin == Pin::Shared {
                if threads > 1 && set.cores.len() < 2 {
                    return Ok(Err(format!(
                        "not applicable: the fast set {} has one core for {threads} threads",
                        cpu_names(&set.cores)
                    )));
                }
                vec![set.cores.clone()]
            } else {
                if set.cores.len() < workers || workers < 2 {
                    return Ok(Err(format!(
                        "not applicable: the fast set {} has {} cores for {workers} workers",
                        cpu_names(&set.cores),
                        set.cores.len()
                    )));
                }
                set.cores
                    .iter()
                    .take(workers)
                    .map(|&cpu| vec![cpu])
                    .collect()
            }
        }
    };
    Ok(Ok(Plan {
        threads,
        workers,
        pin,
        targets,
    }))
}

pub fn check_array_lengths(pixels: i32, widths: i32, heights: i32) -> Result<(), String> {
    if widths != heights {
        return Err(format!("widths has {widths} entries and heights {heights}"));
    }
    let count = usize::try_from(widths).unwrap_or(0);
    if count == 0 || count > MAX_CROPS {
        return Err(format!("{widths} crops: 1..={MAX_CROPS}"));
    }
    match usize::try_from(pixels) {
        Ok(n) if n <= MAX_PIXELS => Ok(()),
        _ => Err(format!("pixels: {pixels} bytes, at most {MAX_PIXELS}")),
    }
}

pub fn split_crops(
    pixels: &[u8],
    widths: &[i32],
    heights: &[i32],
) -> Result<Vec<GrayImage>, String> {
    if widths.len() != heights.len() {
        return Err(format!(
            "widths has {} entries and heights {}",
            widths.len(),
            heights.len()
        ));
    }
    let fits = |value: i32, max: usize| usize::try_from(value).ok().filter(|&v| v > 0 && v <= max);
    let mut offset = 0usize;
    let mut crops = Vec::with_capacity(widths.len());
    for (index, (&w, &h)) in widths.iter().zip(heights).enumerate() {
        let (Some(width), Some(height)) = (fits(w, MAX_CROP_WIDTH), fits(h, MAX_CROP_HEIGHT))
        else {
            return Err(format!(
                "crop {index}: invalid size {w}x{h}: 1..={MAX_CROP_WIDTH} x 1..={MAX_CROP_HEIGHT}"
            ));
        };
        let end = offset
            .checked_add(width * height)
            .ok_or_else(|| format!("crop {index}: size overflow"))?;
        let part = pixels.get(offset..end).ok_or_else(|| {
            format!(
                "crop {index}: pixels end at {end}, the array has {}",
                pixels.len()
            )
        })?;
        crops.push(GrayImage::new(width, height, part.to_vec()).map_err(|e| e.to_string())?);
        offset = end;
    }
    if offset != pixels.len() {
        return Err(format!(
            "the crops cover {offset} bytes, the array has {}",
            pixels.len()
        ));
    }
    Ok(crops)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Spread {
    pub median: u64,
    pub p90: u64,
    pub max: u64,
}

fn at_rank(sorted: &[u64], p: f64) -> Option<u64> {
    let n = sorted.len();
    let wanted = (p * n as f64).ceil() as usize;
    sorted.get(wanted.clamp(1, n.max(1)) - 1).copied()
}

pub fn spread(values: &[u64]) -> Option<Spread> {
    let mut sorted = values.to_vec();
    sorted.sort_unstable();
    Some(Spread {
        median: at_rank(&sorted, 0.5)?,
        p90: at_rank(&sorted, 0.9)?,
        max: *sorted.last()?,
    })
}

pub fn spread_json(values: &[u64]) -> String {
    match spread(values) {
        Some(s) => format!(
            "{{\"calls\":{},\"medianUs\":{},\"p90Us\":{},\"maxUs\":{}}}",
            values.len(),
            s.median,
            s.p90,
            s.max
        ),
        None => "{\"calls\":0}".to_owned(),
    }
}

pub fn histogram_json(values: impl IntoIterator<Item = u32>) -> String {
    let mut counts: BTreeMap<u32, usize> = BTreeMap::new();
    for value in values {
        *counts.entry(value).or_default() += 1;
    }
    let items: Vec<String> = counts
        .iter()
        .map(|(cpu, count)| format!("\"{cpu}\":{count}"))
        .collect();
    format!("{{{}}}", items.join(","))
}

pub fn delta(before: Option<u64>, after: Option<u64>) -> Option<u64> {
    after?.checked_sub(before?)
}

pub fn delta_sum(pairs: &[(Option<u64>, Option<u64>)]) -> Option<u64> {
    if pairs.is_empty() {
        return None;
    }
    pairs.iter().try_fold(0u64, |sum, &(before, after)| {
        sum.checked_add(delta(before, after)?)
    })
}

pub fn tid_of(dir: &str) -> Option<i32> {
    dir.rsplit('/').next()?.parse().ok()
}

pub struct FreqSampler {
    cores: Vec<u32>,
    errors: BTreeMap<u32, String>,
}

impl FreqSampler {
    pub fn new(cores: Vec<u32>) -> Self {
        FreqSampler {
            cores,
            errors: BTreeMap::new(),
        }
    }

    pub fn sample(&mut self) -> Vec<Option<u64>> {
        let mut values = Vec::with_capacity(self.cores.len());
        for &cpu in &self.cores {
            let path = format!("{SYS_CPU}/cpu{cpu}/cpufreq/scaling_cur_freq");
            match read_text(Path::new(&path)) {
                Ok(text) => match text.parse::<u64>() {
                    Ok(khz) => values.push(Some(khz)),
                    Err(e) => {
                        self.errors
                            .entry(cpu)
                            .or_insert_with(|| format!("{path}: {text:?}: {e}"));
                        values.push(None);
                    }
                },
                Err(e) => {
                    self.errors
                        .entry(cpu)
                        .or_insert_with(|| format!("{path}: {e}"));
                    values.push(None);
                }
            }
        }
        values
    }

    pub fn errors(&self) -> &BTreeMap<u32, String> {
        &self.errors
    }
}

pub fn freq_of(cores: &[u32], sample: &[Option<u64>], cpu: Option<u32>) -> Option<u64> {
    let cpu = cpu?;
    let index = cores.iter().position(|&c| c == cpu)?;
    sample.get(index).copied().flatten()
}

pub fn median(values: &mut [u64]) -> Option<u64> {
    values.sort_unstable();
    at_rank(values, 0.5)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn core(cpu: u32, capacity: Option<u64>, max_freq_khz: Option<u64>) -> Core {
        Core {
            cpu,
            capacity,
            max_freq_khz,
        }
    }

    fn all(n: u32) -> Vec<u32> {
        (0..n).collect()
    }

    fn tablet() -> Vec<Core> {
        (0..8)
            .map(|cpu| {
                if cpu >= 6 {
                    core(cpu, Some(1024), Some(4_320_000))
                } else {
                    core(cpu, Some(792), Some(3_532_800))
                }
            })
            .collect()
    }

    #[test]
    fn the_tablet_picks_its_two_fast_cores_by_capacity() {
        let set = choose_fast(&tablet(), Some(&all(8))).unwrap();
        assert_eq!(set.cores, vec![6, 7]);
        assert_eq!(set.basis, Basis::Capacity);
        assert!(set.reason.contains("1024 on cpu6,cpu7"), "{}", set.reason);
    }

    #[test]
    fn fast_cores_at_the_low_numbers_are_found() {
        let cores: Vec<Core> = (0..8)
            .map(|cpu| {
                if cpu < 2 {
                    core(cpu, Some(1024), None)
                } else {
                    core(cpu, Some(400), None)
                }
            })
            .collect();
        assert_eq!(
            choose_fast(&cores, Some(&all(8))).unwrap().cores,
            vec![0, 1]
        );
    }

    #[test]
    fn one_prime_core_is_a_fast_set_of_one() {
        let mut cores: Vec<Core> = (0..8).map(|cpu| core(cpu, Some(512), None)).collect();
        cores[3].capacity = Some(1024);
        assert_eq!(choose_fast(&cores, Some(&all(8))).unwrap().cores, vec![3]);
    }

    #[test]
    fn three_tiers_give_only_the_top_tier() {
        let cores: Vec<Core> = (0..8)
            .map(|cpu| match cpu {
                0..=3 => core(cpu, Some(325), None),
                4..=6 => core(cpu, Some(870), None),
                _ => core(cpu, Some(1024), None),
            })
            .collect();
        let set = choose_fast(&cores, Some(&all(8))).unwrap();
        assert_eq!(set.cores, vec![7]);
        assert!(set.reason.contains("[325, 870]"), "{}", set.reason);
    }

    #[test]
    fn a_missing_capacity_falls_back_to_the_maximum_frequency() {
        let mut cores = tablet();
        cores[2].capacity = None;
        let set = choose_fast(&cores, Some(&all(8))).unwrap();
        assert_eq!(set.cores, vec![6, 7]);
        assert_eq!(set.basis, Basis::MaxFreq);
        assert!(
            set.reason.contains("cpu_capacity missing on cpu2"),
            "{}",
            set.reason
        );
        let cores: Vec<Core> = tablet()
            .into_iter()
            .map(|c| core(c.cpu, None, c.max_freq_khz))
            .collect();
        assert_eq!(
            choose_fast(&cores, Some(&all(8))).unwrap().basis,
            Basis::MaxFreq
        );
    }

    #[test]
    fn equal_capacities_fall_back_to_the_maximum_frequency() {
        let cores: Vec<Core> = tablet()
            .into_iter()
            .map(|c| core(c.cpu, Some(1024), c.max_freq_khz))
            .collect();
        let set = choose_fast(&cores, Some(&all(8))).unwrap();
        assert_eq!(set.cores, vec![6, 7]);
        assert_eq!(set.basis, Basis::MaxFreq);
    }

    #[test]
    fn all_equal_or_unreadable_is_no_fast_set() {
        let cores: Vec<Core> = (0..4)
            .map(|cpu| core(cpu, Some(1024), Some(2_000_000)))
            .collect();
        let reason = choose_fast(&cores, Some(&all(4))).unwrap_err();
        assert!(reason.starts_with("no fast set: "), "{reason}");
        assert!(
            reason.contains("cpu_capacity 1024 on every allowed core"),
            "{reason}"
        );
        let cores: Vec<Core> = (0..4).map(|cpu| core(cpu, None, None)).collect();
        let reason = choose_fast(&cores, Some(&all(4))).unwrap_err();
        assert!(reason.contains("cpuinfo_max_freq missing"), "{reason}");
        assert!(choose_fast(&[], Some(&all(4))).is_err());
        assert!(choose_fast(&tablet(), None).is_err());
    }

    #[test]
    fn cores_outside_the_allowed_list_are_never_chosen() {
        let allowed = [0, 1, 2, 3, 4, 5];
        let reason = choose_fast(&tablet(), Some(&allowed)).unwrap_err();
        assert!(reason.contains("792 on every allowed core"), "{reason}");
        assert!(reason.contains("cpu6,cpu7 not allowed"), "{reason}");
        let allowed = [0, 1, 6];
        let set = choose_fast(&tablet(), Some(&allowed)).unwrap();
        assert_eq!(set.cores, vec![6]);
        let allowed = [6, 7];
        assert!(choose_fast(&tablet(), Some(&allowed)).is_err());
    }

    #[test]
    fn cpu_lists_parse_ranges_and_singles() {
        assert_eq!(parse_cpu_list("0-3,6\n"), Some(vec![0, 1, 2, 3, 6]));
        assert_eq!(parse_cpu_list("7"), Some(vec![7]));
        assert_eq!(parse_cpu_list(" 4-5 , 0 "), Some(vec![0, 4, 5]));
        assert_eq!(parse_cpu_list(""), Some(vec![]));
        assert_eq!(parse_cpu_list("3-1"), None);
        assert_eq!(parse_cpu_list("a"), None);
        assert_eq!(parse_cpu_list("0-99999"), None);
        assert_eq!(parse_cpu_list("1,,2"), None);
    }

    #[test]
    fn the_allowed_list_comes_from_its_status_line() {
        let status = "Name:\tx\nCpus_allowed:\tff\nCpus_allowed_list:\t0-7\nMems_allowed:\t1\n";
        assert_eq!(status_value(status, "Cpus_allowed_list"), Some("0-7"));
        assert_eq!(status_value(status, "Cpus_allowed"), Some("ff"));
        assert_eq!(status_value(status, "VmHWM"), None);
    }

    #[test]
    fn only_numbered_cpu_folders_are_cores() {
        assert_eq!(cpu_number("cpu0"), Some(0));
        assert_eq!(cpu_number("cpu12"), Some(12));
        assert_eq!(cpu_number("cpufreq"), None);
        assert_eq!(cpu_number("cpuidle"), None);
        assert_eq!(cpu_number("cpu"), None);
        assert_eq!(cpu_number("cpu+1"), None);
    }

    #[test]
    fn core_values_are_read_from_their_files() {
        let files = CoreFiles {
            cpu: 6,
            files: vec![
                ("cpu_capacity", Ok("1024".to_owned())),
                (
                    "cpufreq/cpuinfo_max_freq",
                    Err("Permission denied".to_owned()),
                ),
            ],
        };
        assert_eq!(files.core(), core(6, Some(1024), None));
    }

    fn fast(cores: Vec<u32>) -> Result<FastSet, String> {
        Ok(FastSet {
            cores,
            basis: Basis::Capacity,
            reason: String::new(),
        })
    }

    #[test]
    fn the_plans_follow_the_planner_configurations() {
        let allowed = all(8);
        let a = plan(1, 1, Pin::None, Some(&allowed), &fast(vec![6, 7]))
            .unwrap()
            .unwrap();
        assert_eq!(a.targets, vec![Vec::<u32>::new()]);
        let d = plan(2, 1, Pin::Shared, Some(&allowed), &fast(vec![6, 7]))
            .unwrap()
            .unwrap();
        assert_eq!(d.targets, vec![vec![6, 7]]);
        let f = plan(1, 2, Pin::Own, Some(&allowed), &fast(vec![6, 7]))
            .unwrap()
            .unwrap();
        assert_eq!(f.targets, vec![vec![6], vec![7]]);
        let g = plan(1, 0, Pin::None, Some(&allowed), &fast(vec![6, 7]))
            .unwrap()
            .unwrap();
        assert_eq!(g.workers, 4);
        let g = plan(1, 0, Pin::None, Some(&[0, 1, 2]), &fast(vec![2]))
            .unwrap()
            .unwrap();
        assert_eq!(g.workers, 2);
    }

    #[test]
    fn pinned_plans_without_enough_fast_cores_are_not_applicable() {
        let allowed = all(8);
        let none: Result<FastSet, String> = Err("no fast set: x".to_owned());
        for (threads, workers, pin) in [(1, 1, Pin::Shared), (2, 1, Pin::Shared), (1, 2, Pin::Own)]
        {
            let reason = plan(threads, workers, pin, Some(&allowed), &none)
                .unwrap()
                .unwrap_err();
            assert_eq!(reason, "not applicable: no fast set: x");
        }
        let b = plan(1, 1, Pin::Shared, Some(&allowed), &fast(vec![7]));
        assert!(b.unwrap().is_ok());
        let d = plan(2, 1, Pin::Shared, Some(&allowed), &fast(vec![7])).unwrap();
        assert!(d.unwrap_err().contains("has one core"));
        let f = plan(1, 2, Pin::Own, Some(&allowed), &fast(vec![7])).unwrap();
        assert!(f.unwrap_err().contains("has 1 cores for 2 workers"));
        let one = plan(1, 1, Pin::Own, Some(&allowed), &fast(vec![6, 7])).unwrap();
        assert!(one.unwrap_err().contains("has 2 cores for 1 workers"));
        let g = plan(1, 0, Pin::None, Some(&[0, 1]), &fast(vec![1])).unwrap();
        assert!(g.unwrap_err().contains("fewer than two"));
        let g = plan(1, 0, Pin::None, None, &fast(vec![1])).unwrap();
        assert!(g.unwrap_err().contains("could not be read"));
    }

    #[test]
    fn invalid_plans_are_errors() {
        let allowed = all(8);
        assert!(plan(1, 5, Pin::None, Some(&allowed), &fast(vec![6])).is_err());
        assert!(plan(1, -1, Pin::None, Some(&allowed), &fast(vec![6])).is_err());
        assert!(plan(1, 2, Pin::Shared, Some(&allowed), &fast(vec![6, 7])).is_err());
        assert!(plan(2, 2, Pin::Own, Some(&allowed), &fast(vec![6, 7])).is_err());
        assert_eq!(Pin::from_code(2), Ok(Pin::Own));
        assert!(Pin::from_code(3).is_err());
    }

    #[test]
    fn crops_are_cut_from_one_array_in_order() {
        let pixels: Vec<u8> = (0..14).collect();
        let crops = split_crops(&pixels, &[3, 2], &[2, 4]).unwrap();
        assert_eq!(crops.len(), 2);
        assert_eq!((crops[1].width(), crops[1].height()), (2, 4));
        assert!(split_crops(&pixels, &[3, 2], &[2, 3]).is_err());
        assert!(split_crops(&pixels, &[3, 2], &[2, 5]).is_err());
        assert!(split_crops(&pixels, &[3], &[2, 4]).is_err());
        assert!(split_crops(&pixels, &[0, 14], &[1, 1]).is_err());
        assert!(split_crops(&pixels, &[-3, 2], &[2, 4]).is_err());
    }

    #[test]
    fn the_arrays_are_bounded_before_the_copy() {
        assert_eq!(check_array_lengths(1800, 1, 1), Ok(()));
        assert!(check_array_lengths(1800, 2, 1).is_err());
        assert!(check_array_lengths(1800, 0, 0).is_err());
        assert!(check_array_lengths(1800, 4097, 4097).is_err());
        assert!(check_array_lengths(-1, 1, 1).is_err());
        assert!(check_array_lengths(i32::MAX, 1, 1).is_err());
    }

    #[test]
    fn spreads_use_the_kotlin_rank() {
        let values: Vec<u64> = (1..=10).collect();
        assert_eq!(
            spread(&values),
            Some(Spread {
                median: 5,
                p90: 9,
                max: 10
            })
        );
        assert_eq!(spread(&[]), None);
        assert_eq!(spread_json(&[]), "{\"calls\":0}");
        assert_eq!(median(&mut [7, 3, 5]), Some(5));
    }

    #[test]
    fn histograms_count_per_cpu() {
        assert_eq!(histogram_json([7, 6, 7]), "{\"6\":1,\"7\":2}");
        assert_eq!(histogram_json([]), "{}");
    }

    #[test]
    fn deltas_need_every_pair() {
        assert_eq!(
            delta_sum(&[(Some(1), Some(4)), (Some(2), Some(3))]),
            Some(4)
        );
        assert_eq!(delta_sum(&[(Some(1), Some(4)), (None, Some(3))]), None);
        assert_eq!(delta_sum(&[(Some(5), Some(4))]), None);
        assert_eq!(delta_sum(&[]), None);
    }

    #[test]
    fn the_start_frequency_is_the_start_core_s() {
        let cores = [0, 6, 7];
        let sample = [Some(1), None, Some(3)];
        assert_eq!(freq_of(&cores, &sample, Some(7)), Some(3));
        assert_eq!(freq_of(&cores, &sample, Some(6)), None);
        assert_eq!(freq_of(&cores, &sample, Some(5)), None);
        assert_eq!(freq_of(&cores, &sample, None), None);
    }

    #[test]
    fn pool_thread_ids_come_from_their_folders() {
        assert_eq!(tid_of("/proc/self/task/4321"), Some(4321));
        assert_eq!(tid_of("/proc/self/task/x"), None);
    }

    #[test]
    fn the_survey_is_json_on_any_platform() {
        let survey = Survey::read();
        let value: serde_json::Value = serde_json::from_str(&survey.json()).unwrap();
        assert!(value["cores"].is_array());
        assert!(value.get("fast").is_some());
    }

    #[test]
    fn frequency_errors_are_kept_once_per_core() {
        let mut sampler = FreqSampler::new(vec![u32::MAX - 1]);
        assert_eq!(sampler.sample(), vec![None]);
        assert_eq!(sampler.sample(), vec![None]);
        assert_eq!(sampler.errors().len(), 1);
    }
}
