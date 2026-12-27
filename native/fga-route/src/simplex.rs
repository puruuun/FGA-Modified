use super::{EPS, Problem, Result, SearchError, Unsupported, filled, reserved};

pub(super) struct Workspace {
    pub(super) need: Vec<i64>,
    pub(super) solution: Vec<f64>,
    rows: Vec<usize>,
    goals: Vec<usize>,
    basis: Vec<usize>,
    table: Vec<f64>,
}

impl Workspace {
    pub(super) fn new(n: usize, m: usize, cells: usize) -> Result<Self> {
        Ok(Self {
            need: filled(m, 0)?,
            solution: filled(n, 0.0)?,
            rows: reserved(n)?,
            goals: reserved(m)?,
            basis: reserved(n)?,
            table: filled(cells, 0.0)?,
        })
    }

    pub(super) fn relax(
        &mut self,
        problem: &Problem<'_>,
        lower: &[i32],
        upper: &[i32],
    ) -> Result<Option<f64>> {
        let offset = problem.residual(lower, &mut self.need) as f64;
        self.rows.clear();
        let mut bounded = 0;
        for (j, ((x, &lo), &hi)) in self.solution.iter_mut().zip(lower).zip(upper).enumerate() {
            *x = f64::from(lo);
            if hi > lo {
                self.rows.push(j);
                bounded += usize::from(hi != i32::MAX);
            }
        }
        self.goals.clear();
        self.goals.extend(
            self.need
                .iter()
                .enumerate()
                .filter_map(|(k, &v)| (v > 0).then_some(k)),
        );
        if self.goals.is_empty() {
            return Ok(Some(offset));
        }

        let slack = self.goals.len() + bounded;
        let width = slack + self.rows.len() + 1;
        let active = self
            .table
            .get_mut(..(self.rows.len() + 1) * width)
            .ok_or(Unsupported)?;
        active.fill(0.0);
        let (matrix, objective) = active
            .split_at_mut_checked(self.rows.len() * width)
            .ok_or(Unsupported)?;
        for (z, &k) in objective.iter_mut().zip(&self.goals) {
            *z = -(*self.need.get(k).ok_or(Unsupported)? as f64);
        }
        let mut limit = self.goals.len();
        let m = problem.targets.len();
        self.basis.clear();
        for (r, (row, &j)) in matrix.chunks_exact_mut(width).zip(&self.rows).enumerate() {
            let gains = problem.gains.get(j * m..(j + 1) * m).ok_or(Unsupported)?;
            for (cell, &k) in row.iter_mut().zip(&self.goals) {
                *cell = f64::from(*gains.get(k).ok_or(Unsupported)?);
            }
            let hi = *upper.get(j).ok_or(Unsupported)?;
            if hi != i32::MAX {
                *row.get_mut(limit).ok_or(Unsupported)? = -1.0;
                *objective.get_mut(limit).ok_or(Unsupported)? =
                    f64::from(hi - lower.get(j).ok_or(Unsupported)?);
                limit += 1;
            }
            *row.get_mut(slack + r).ok_or(Unsupported)? = 1.0;
            *row.last_mut().ok_or(Unsupported)? =
                f64::from(*problem.costs.get(j).ok_or(Unsupported)?);
            self.basis.push(slack + r);
        }

        if !simplex(matrix, objective, &mut self.basis)? {
            return Ok(None);
        }
        let values = objective.get(slack..).ok_or(Unsupported)?;
        for (&j, &value) in self.rows.iter().zip(values) {
            *self.solution.get_mut(j).ok_or(Unsupported)? += value.max(0.0);
        }
        let value = offset + objective.last().ok_or(Unsupported)?;
        if !value.is_finite() {
            return Err(Unsupported);
        }
        Ok(Some(value))
    }
}

fn simplex(matrix: &mut [f64], objective: &mut [f64], basis: &mut [usize]) -> Result<bool> {
    let width = objective.len();
    for _ in 1..100_000 {
        let Some(enter) = objective.iter().take(width - 1).position(|&v| v < -EPS) else {
            return Ok(true);
        };
        let mut best = f64::MAX;
        let mut best_basis = usize::MAX;
        let mut leave = None;
        for (r, (row, &key)) in matrix.chunks_exact(width).zip(basis.iter()).enumerate() {
            let coefficient = *row.get(enter).ok_or(Unsupported)?;
            if coefficient > EPS {
                let ratio = row.last().ok_or(Unsupported)? / coefficient;
                if ratio < best - EPS || (ratio < best + EPS && key < best_basis) {
                    best = ratio;
                    best_basis = key;
                    leave = Some(r);
                }
            }
        }
        let Some(index) = leave else {
            return Ok(false);
        };
        let (before, rest) = matrix
            .split_at_mut_checked(index * width)
            .ok_or(Unsupported)?;
        let (pivot, after) = rest.split_at_mut_checked(width).ok_or(Unsupported)?;
        let divisor = *pivot.get(enter).ok_or(Unsupported)?;
        for v in pivot.iter_mut() {
            *v /= divisor;
        }
        for row in before
            .chunks_exact_mut(width)
            .chain(after.chunks_exact_mut(width))
            .chain(std::iter::once(&mut *objective))
        {
            let factor = *row.get(enter).ok_or(Unsupported)?;
            if factor != 0.0 {
                for (v, &p) in row.iter_mut().zip(pivot.iter()) {
                    *v -= factor * p;
                }
            }
        }
        *basis.get_mut(index).ok_or(Unsupported)? = enter;
    }
    Err(SearchError::NoConvergence)
}
