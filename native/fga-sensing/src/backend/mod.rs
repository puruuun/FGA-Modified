// #524, docs/agents/rust-native.md

use std::path::Path;

use crate::Error;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::{InputTensor, MIN_MODEL_WIDTH};
use crate::stages::{Point, Stages};

#[cfg(feature = "ort")]
mod ort;
#[cfg(test)]
#[cfg(feature = "tract")]
mod test_model;
#[cfg(feature = "tract")]
mod tract;

#[cfg(feature = "ort")]
pub use self::ort::OrtBackend;
#[cfg(feature = "tract")]
pub use self::tract::{MAX_TRACT_THREADS, READER_MIN_WIDTH, TractBackend, TractSettings};

pub trait Backend: Sized {
    fn load_file(path: &Path) -> Result<Self, Error>;

    fn load_bytes(bytes: &[u8]) -> Result<Self, Error>;

    fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error>;

    fn characters(&self) -> &CharacterList;

    // docs/agents/rust-native.md
    fn min_width(&self) -> usize {
        MIN_MODEL_WIDTH
    }

    // #924, docs/agents/rust-native.md
    fn mark(&self, _point: Point) {}

    fn run_staged<S: Stages>(
        &mut self,
        input: &InputTensor,
        stages: &S,
    ) -> Result<Probabilities, Error> {
        stages.mark(Point::InputBuilt);
        let probabilities = self.run(input);
        for point in [
            Point::Inferred,
            Point::OutputCopied,
            Point::OutputChecked,
            Point::OutputReleased,
        ] {
            stages.mark(point);
        }
        probabilities
    }
}

#[cfg(any(feature = "tract", feature = "ort"))]
fn probabilities_from(shape: &[usize], data: Vec<f32>) -> Result<Probabilities, Error> {
    match shape {
        [1, steps, classes] => Probabilities::new(*steps, *classes, data),
        _ => Err(Error::Backend(format!(
            "expected an output of shape [1, steps, classes], got {shape:?}"
        ))),
    }
}

// docs/agents/rust-native.md
#[cfg_attr(not(feature = "ort"), allow(dead_code))]
fn dimensions(shape: &[i64]) -> Result<Vec<usize>, Error> {
    shape
        .iter()
        .map(|&d| {
            usize::try_from(d)
                .map_err(|_| Error::Backend(format!("invalid output dimension {d} in {shape:?}")))
        })
        .collect()
}

#[cfg(any(feature = "tract", feature = "ort"))]
fn backend_error(error: impl std::fmt::Display) -> Error {
    Error::Backend(format!("{error:#}"))
}

// #924, docs/agents/rust-native.md
#[cfg(all(feature = "tract", any(test, feature = "tract-threads")))]
mod shared_tract;
#[cfg(all(feature = "tract", any(test, feature = "tract-threads")))]
pub use self::shared_tract::{PlanTiming, SharedTract, SharedTractHandle};

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dimensions_convert_when_valid() {
        assert_eq!(dimensions(&[1, 40, 18710]), Ok(vec![1, 40, 18710]));
        assert_eq!(dimensions(&[]), Ok(vec![]));
    }

    #[test]
    fn negative_dimensions_are_an_error() {
        assert!(matches!(
            dimensions(&[1, -1, 18710]),
            Err(Error::Backend(_))
        ));
        assert!(matches!(dimensions(&[i64::MIN]), Err(Error::Backend(_))));
    }

    #[cfg(target_pointer_width = "32")]
    #[test]
    fn dimensions_past_usize_are_an_error() {
        assert!(matches!(dimensions(&[i64::MAX]), Err(Error::Backend(_))));
    }
}
