#![forbid(unsafe_code)]
#![deny(clippy::indexing_slicing)]

use SearchError::Unsupported;
use std::cmp::Ordering;
use std::collections::BinaryHeap;

mod simplex;
#[cfg(test)]
mod tests;

const EPS: f64 = 1e-7;
pub const MAX_INPUT_WORDS: usize = 1 << 18;
const MAX_TABLE_CELLS: usize = 1 << 20;
const MAX_QUEUE_BYTES: usize = 32 << 20;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SearchError {
    Unsupported,
    NodeLimit,
    Infeasible,
    NoConvergence,
}

type Result<T> = std::result::Result<T, SearchError>;

fn reserved<T>(n: usize) -> Result<Vec<T>> {
    let mut values = Vec::new();
    values.try_reserve_exact(n).map_err(|_| Unsupported)?;
    Ok(values)
}

fn filled<T: Clone>(n: usize, value: T) -> Result<Vec<T>> {
    let mut values = reserved(n)?;
    values.resize(n, value);
    Ok(values)
}

fn copied<T: Copy>(source: &[T]) -> Result<Vec<T>> {
    let mut values = reserved(source.len())?;
    values.extend_from_slice(source);
    Ok(values)
}

struct Problem<'a> {
    targets: &'a [i32],
    costs: &'a [i32],
    gains: &'a [i32],
}

impl Problem<'_> {
    fn check(&self) -> Result<usize> {
        let (n, m) = (self.costs.len(), self.targets.len());
        if n == 0
            || m == 0
            || n > MAX_INPUT_WORDS
            || m > MAX_INPUT_WORDS
            || n.checked_mul(m) != Some(self.gains.len())
            || self.gains.len() > MAX_INPUT_WORDS
            || self.gains.len() + n + m + 4 > MAX_INPUT_WORDS
        {
            return Err(Unsupported);
        }
        let cells = (n + 1).checked_mul(m + 2 * n + 1).ok_or(Unsupported)?;
        if cells > MAX_TABLE_CELLS
            || self.targets.iter().any(|v| !(1..=1000).contains(v))
            || self.costs.iter().any(|&c| c <= 0)
            || self.gains.iter().any(|v| !(0..=1000).contains(v))
        {
            return Err(Unsupported);
        }
        Ok(cells)
    }

    fn residual(&self, counts: &[i32], need: &mut [i64]) -> i64 {
        for (remaining, &target) in need.iter_mut().zip(self.targets) {
            *remaining = i64::from(target);
        }
        let mut price = 0;
        for ((&count, &cost), row) in counts
            .iter()
            .zip(self.costs)
            .zip(self.gains.chunks_exact(self.targets.len()))
        {
            if count == 0 {
                continue;
            }
            price += i64::from(count) * i64::from(cost);
            for (remaining, &gain) in need.iter_mut().zip(row) {
                *remaining -= i64::from(count) * i64::from(gain);
            }
        }
        price
    }
}

struct Node {
    bound: i64,
    order: i32,
    lower: Vec<i32>,
    upper: Vec<i32>,
    branch: usize,
    down: i32,
}

impl PartialEq for Node {
    fn eq(&self, other: &Self) -> bool {
        (self.bound, self.order) == (other.bound, other.order)
    }
}

impl Eq for Node {}

impl Ord for Node {
    fn cmp(&self, other: &Self) -> Ordering {
        (other.bound, other.order).cmp(&(self.bound, self.order))
    }
}

impl PartialOrd for Node {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

struct Search {
    lp: simplex::Workspace,
    queue: BinaryHeap<Node>,
    queue_limit: usize,
    remaining: i32,
    best_cost: i64,
    best: Vec<i32>,
    rounded: Vec<i32>,
}

impl Search {
    fn push(&mut self, problem: &Problem<'_>, lower: Vec<i32>, upper: Vec<i32>) -> Result<()> {
        if self.remaining <= 0 {
            return Err(SearchError::NodeLimit);
        }
        self.remaining -= 1;
        let Some(value) = self.lp.relax(problem, &lower, &upper)? else {
            return Ok(());
        };

        let mut choice = None;
        let mut score = -1.0;
        for (i, (&x, rounded)) in self.lp.solution.iter().zip(&mut self.rounded).enumerate() {
            if !(-EPS..=1000.0 + EPS).contains(&x) {
                return Err(Unsupported);
            }
            *rounded = (x - EPS).ceil() as i32;
            let distance = 0.5 - (x - x.floor() - 0.5).abs();
            if (x - x.round_ties_even()).abs() > EPS && distance > score {
                choice = Some((i, x.floor() as i32));
                score = distance;
            }
        }
        let cost = problem.residual(&self.rounded, &mut self.lp.need);
        if cost < self.best_cost && self.lp.need.iter().all(|&v| v <= 0) {
            self.best_cost = cost;
            self.best.copy_from_slice(&self.rounded);
        }
        let bound = (value - EPS).ceil() as i64;
        if let Some((branch, down)) = choice.filter(|_| bound < self.best_cost) {
            if self.queue.len() >= self.queue_limit {
                return Err(Unsupported);
            }
            if self.queue.len() == self.queue.capacity() {
                let grow = self
                    .queue
                    .len()
                    .clamp(8, 1024)
                    .min(self.queue_limit - self.queue.len());
                self.queue
                    .try_reserve_exact(grow)
                    .map_err(|_| Unsupported)?;
            }
            self.queue.push(Node {
                bound,
                order: -self.remaining,
                lower,
                upper,
                branch,
                down,
            });
        }
        Ok(())
    }
}

pub fn solve(
    targets: &[i32],
    costs: &[i32],
    contributions: &[i32],
    max_nodes: i32,
) -> Result<Vec<i32>> {
    let problem = Problem {
        targets,
        costs,
        gains: contributions,
    };
    let cells = problem.check()?;
    let n = costs.len();
    let mut search = Search {
        lp: simplex::Workspace::new(n, targets.len(), cells)?,
        queue: BinaryHeap::new(),
        queue_limit: MAX_QUEUE_BYTES / (size_of::<Node>() + 2 * size_of_val(costs)),
        remaining: max_nodes,
        best_cost: i64::MAX,
        best: filled(n, 0)?,
        rounded: filled(n, 0)?,
    };
    search.push(&problem, filled(n, 0)?, filled(n, i32::MAX)?)?;
    while let Some(node) = search.queue.pop() {
        if node.bound >= search.best_cost {
            break;
        }
        let mut upper = copied(&node.upper)?;
        let mut lower = copied(&node.lower)?;
        *upper.get_mut(node.branch).ok_or(Unsupported)? = node.down;
        *lower.get_mut(node.branch).ok_or(Unsupported)? = node.down + 1;
        search.push(&problem, node.lower, upper)?;
        search.push(&problem, lower, node.upper)?;
    }
    if search.best_cost == i64::MAX {
        Err(SearchError::Infeasible)
    } else {
        Ok(search.best)
    }
}
