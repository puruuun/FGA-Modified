use crate::guard::catch_panic;
use fga_route::{MAX_INPUT_WORDS, SearchError};
use jni::JNIEnv;
use jni::objects::{JIntArray, JObject};
use jni::sys::jintArray;

const MAGIC: i32 = 0x4652_4731;

fn reply(input: &[i32]) -> Option<Vec<i32>> {
    let [MAGIC, quests, goals, budget, body @ ..] = input else {
        return None;
    };
    let n = usize::try_from(*quests).ok()?;
    let m = usize::try_from(*goals).ok()?;
    let (targets, rest) = body.split_at_checked(m)?;
    let (costs, gains) = rest.split_at_checked(n)?;
    let mut output = Vec::new();
    match fga_route::solve(targets, costs, gains, *budget) {
        Ok(counts) => {
            output.try_reserve_exact(n + 2).ok()?;
            output.extend_from_slice(&[MAGIC, 0]);
            output.extend_from_slice(&counts);
        }
        Err(error) => {
            let code = match error {
                SearchError::NodeLimit => 1,
                SearchError::Infeasible => 2,
                SearchError::NoConvergence => 3,
                SearchError::Unsupported => return None,
            };
            output.try_reserve_exact(2).ok()?;
            output.extend_from_slice(&[MAGIC, code]);
        }
    }
    Some(output)
}

fn solve(env: &JNIEnv<'_>, input: &JIntArray<'_>) -> Option<jintArray> {
    if input.is_null() {
        return None;
    }
    let len = usize::try_from(env.get_array_length(input).ok()?).ok()?;
    if !(7..=MAX_INPUT_WORDS).contains(&len) {
        return None;
    }
    let mut words = Vec::new();
    words.try_reserve_exact(len).ok()?;
    words.resize(len, 0);
    env.get_int_array_region(input, 0, &mut words).ok()?;
    let output = reply(&words)?;
    let array = env.new_int_array(i32::try_from(output.len()).ok()?).ok()?;
    env.set_int_array_region(&array, 0, &output).ok()?;
    Some(array.into_raw())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_fate_1grand_1automata_capture_RustEventRoute_solve(
    env: JNIEnv<'_>,
    _this: JObject<'_>,
    input: JIntArray<'_>,
) -> jintArray {
    catch_panic(|| Ok(solve(&env, &input)))
        .ok()
        .flatten()
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::{MAGIC, reply};

    #[test]
    fn event_counts_and_failures_are_distinct() {
        assert_eq!(
            reply(&[MAGIC, 2, 1, 100, 3, 2, 5, 1, 3]),
            Some(vec![MAGIC, 0, 0, 1])
        );
        assert_eq!(reply(&[MAGIC, 1, 1, 0, 1, 2, 1]), Some(vec![MAGIC, 1]));
        assert_eq!(reply(&[MAGIC, 1, 1, 3, 1, 2, 0]), Some(vec![MAGIC, 2]));
    }

    #[test]
    fn malformed_headers_or_partial_rows_never_yield_a_plan() {
        for input in [
            &[][..],
            &[0, 1, 1, 5, 1, 2, 1],
            &[MAGIC, -1, 1, 5, 1, 2, 1],
            &[MAGIC, i32::MAX, i32::MAX, 5],
            &[MAGIC, 0, 1, 5, 1],
            &[MAGIC, 1, 0, 5, 1],
            &[MAGIC, 1, 1, 5, 1, 2],
            &[MAGIC, 1, 1, 5, 1, 2, 1, 1],
            &[MAGIC, 1, 1, 5, 1, -1, 1],
        ] {
            assert_eq!(reply(input), None);
        }
    }
}
