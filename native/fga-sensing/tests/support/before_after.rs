//! The evaluation tools' comparison of a reader with its floors alone (the among-digits rule off)
//! and with its defaults (the rule on), on the same observation: right / unknown / WRONG per set
//! for both, and every crop whose result changed.

use std::collections::BTreeMap;

#[derive(Default)]
pub struct BeforeAfter {
    /// Per set: [floors alone, defaults] x [right, unknown, WRONG].
    counts: BTreeMap<String, [[usize; 3]; 2]>,
    changed: Vec<String>,
}

fn slot(result: &str) -> usize {
    match result {
        "right" => 0,
        "WRONG" => 2,
        _ => 1,
    }
}

impl BeforeAfter {
    /// `before` and `after` are "right", "unknown" or "WRONG"; `line` describes the crop.
    pub fn add(&mut self, set: &str, before: &str, after: &str, line: impl FnOnce() -> String) {
        let entry = self.counts.entry(set.to_owned()).or_default();
        entry[0][slot(before)] += 1;
        entry[1][slot(after)] += 1;
        if before != after {
            self.changed
                .push(format!("  {before} -> {after} [{set}] {}", line()));
        }
    }

    pub fn print(&self) {
        println!("floors alone -> defaults (right / unknown / WRONG) per set:");
        let mut totals = [[0usize; 3]; 2];
        for (set, [before, after]) in &self.counts {
            println!(
                "  {set:16} {:5} {:5} {:4}  ->  {:5} {:5} {:4}",
                before[0], before[1], before[2], after[0], after[1], after[2]
            );
            for i in 0..3 {
                totals[0][i] += before[i];
                totals[1][i] += after[i];
            }
        }
        println!(
            "  {:16} {:5} {:5} {:4}  ->  {:5} {:5} {:4}",
            "total",
            totals[0][0],
            totals[0][1],
            totals[0][2],
            totals[1][0],
            totals[1][1],
            totals[1][2]
        );
        println!("changed crops: {}", self.changed.len());
        for line in &self.changed {
            println!("{line}");
        }
    }
}
