use super::{SearchError, solve};

#[test]
fn shared_drops_beat_individual_quests() {
    assert_eq!(
        solve(&[3, 2], &[5, 8, 6], &[3, 0, 0, 2, 2, 2], 500),
        Ok(vec![1, 0, 1])
    );
    assert_eq!(solve(&[1000], &[i32::MAX], &[1], 1), Ok(vec![1000]));
}

#[test]
fn down_branch_wins_a_tie_only_after_both_children_fit_the_budget() {
    let run = |budget| solve(&[1; 3], &[1; 3], &[1, 1, 0, 1, 0, 1, 0, 1, 1], budget);
    assert_eq!(run(0), Err(SearchError::NodeLimit));
    assert_eq!(run(2), Err(SearchError::NodeLimit));
    assert_eq!(run(3), Ok(vec![0, 1, 1]));
}

#[test]
fn uncovered_target_is_infeasible() {
    assert_eq!(
        solve(&[1, 1], &[1], &[0, 1], 10),
        Err(SearchError::Infeasible)
    );
}

#[test]
fn both_dimensions_can_exceed_the_prototype_cutoffs() {
    let mut gains = vec![0; 400 * 513];
    gains.extend([1; 513]);
    let mut expected = vec![0; 400];
    expected.push(1);
    assert_eq!(solve(&[1; 513], &[10; 401], &gains, 1), Ok(expected));
}

#[test]
fn reject_invalid_shapes_and_out_of_range_values() {
    for (targets, prices, gains) in [
        (&[][..], &[1][..], &[][..]),
        (&[1], &[], &[]),
        (&[1], &[1], &[1, 2]),
        (&[1, 2], &[2, 3], &[1, 2, 3]),
        (&[0], &[1], &[0]),
        (&[1001], &[1], &[1]),
        (&[1], &[0], &[1]),
        (&[1], &[1], &[-1]),
        (&[1], &[1], &[1001]),
    ] {
        assert_eq!(
            solve(targets, prices, gains, 1),
            Err(SearchError::Unsupported)
        );
    }
}

#[test]
fn reject_oversized_workspace_before_running_simplex() {
    assert_eq!(
        solve(&[1], &[1; 1000], &[1; 1000], 1),
        Err(SearchError::Unsupported)
    );
}

#[test]
fn minimum_cost_matches_exhaustive_enumeration() {
    let mut seed = 1493u32;
    let mut sample = |modulus| {
        seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
        ((seed >> 8) % modulus) as i32
    };
    for _ in 0..240 {
        let needs = [1 + sample(4), 1 + sample(4)];
        let prices = [1 + sample(9), 1 + sample(9), 1 + sample(9)];
        let gains = [
            sample(4),
            sample(4),
            sample(4),
            sample(4),
            sample(4),
            sample(4),
        ];
        let [a, b, c, d, e, f] = gains;
        let [g, h] = needs;
        let [p, q, r] = prices;
        let price = |x, y, z| {
            (x >= 0 && y >= 0 && z >= 0 && a * x + c * y + e * z >= g && b * x + d * y + f * z >= h)
                .then_some(p * x + q * y + r * z)
        };
        let optimum = (0..=4)
            .flat_map(|x| (0..=4).flat_map(move |y| (0..=4).filter_map(move |z| price(x, y, z))))
            .min();
        match (optimum, solve(&needs, &prices, &gains, 200_000)) {
            (None, result) => assert_eq!(result, Err(SearchError::Infeasible)),
            (Some(want), result) => {
                let counts = result.ok().and_then(|out| <[i32; 3]>::try_from(out).ok());
                assert_eq!(counts.and_then(|[x, y, z]| price(x, y, z)), Some(want));
            }
        }
    }
}
