use crate::Error;
use crate::backend::Backend;
use crate::charset::CharacterList;
use crate::ctc::{AllowedSet, Decoded, decode};
use crate::image::GrayImage;
use crate::preprocess::{DEFAULT_UPSCALE, check_min_width, prepare_crop_fit, prepare_crop_with};

/// A loaded model plus the steps around it: crop in, text out.
pub struct Recognizer<B> {
    backend: B,
    upscale: usize,
    min_width: usize,
}

impl<B: Backend> Recognizer<B> {
    /// Uses the 4x upscale of the measured Python path.
    pub fn new(backend: B) -> Result<Self, Error> {
        Self::with_upscale(backend, DEFAULT_UPSCALE)
    }

    /// Pads short crops to the backend's [`Backend::min_width`], checked here as
    /// [`Self::with_min_width`] checks its argument, so a backend that reports a width out of
    /// range fails at construction and not at its first crop.
    pub fn with_upscale(backend: B, upscale: usize) -> Result<Self, Error> {
        let min_width = backend.min_width();
        check_min_width(min_width)?;
        Ok(Self {
            backend,
            upscale,
            min_width,
        })
    }

    /// Pads crops to at least `min_width` columns instead of the backend's width (issue #549, a
    /// measurement: the Python result the model was chosen on used 320).
    pub fn with_min_width(mut self, min_width: usize) -> Result<Self, Error> {
        check_min_width(min_width)?;
        self.min_width = min_width;
        Ok(self)
    }

    pub fn min_width(&self) -> usize {
        self.min_width
    }

    pub fn backend(&self) -> &B {
        &self.backend
    }

    pub fn characters(&self) -> &CharacterList {
        self.backend.characters()
    }

    pub fn allowed_set(&self, allowed: &str) -> Result<AllowedSet, Error> {
        AllowedSet::new(self.backend.characters(), allowed)
    }

    pub fn recognize(
        &mut self,
        crop: &GrayImage,
        allowed: Option<&AllowedSet>,
    ) -> Result<Decoded, Error> {
        let input = prepare_crop_with(crop, self.upscale, self.min_width)?;
        let probabilities = self.backend.run(&input)?;
        decode(&probabilities, self.backend.characters(), allowed)
    }

    /// [`Self::recognize`] with the model input exactly [`Self::min_width`] wide: a line wider
    /// than that is squeezed to fit, so a backend that plans by width (tract) never plans another
    /// width for it.
    pub fn recognize_fitted(
        &mut self,
        crop: &GrayImage,
        allowed: Option<&AllowedSet>,
    ) -> Result<Decoded, Error> {
        let input = prepare_crop_fit(crop, self.upscale, self.min_width)?;
        let probabilities = self.backend.run(&input)?;
        decode(&probabilities, self.backend.characters(), allowed)
    }
}

#[cfg(test)]
mod tests {
    use std::path::Path;

    use super::*;
    use crate::ctc::Probabilities;
    use crate::preprocess::{InputTensor, MIN_MODEL_WIDTH, MODEL_HEIGHT};

    /// Records the width of every tensor it is given, as a real backend would see it.
    /// `planned` stands for a backend that plans its width at load, as tract does.
    struct WidthRecorder {
        characters: CharacterList,
        widths: Vec<usize>,
        planned: Option<usize>,
    }

    impl WidthRecorder {
        fn new() -> Self {
            Self {
                characters: CharacterList::from_metadata("0\n1\n").unwrap(),
                widths: Vec::new(),
                planned: None,
            }
        }

        fn planned(width: usize) -> Self {
            Self {
                planned: Some(width),
                ..Self::new()
            }
        }
    }

    impl Backend for WidthRecorder {
        fn load_file(_: &Path) -> Result<Self, Error> {
            Ok(Self::new())
        }

        fn load_bytes(_: &[u8]) -> Result<Self, Error> {
            Ok(Self::new())
        }

        fn run(&mut self, input: &InputTensor) -> Result<crate::ctc::Probabilities, Error> {
            assert_eq!(input.shape()[2], MODEL_HEIGHT);
            self.widths.push(input.width());
            let steps = input.width() / 8;
            let classes = self.characters.class_count();
            // Every step on the blank: decodes to an empty text.
            let mut data = vec![0.0f32; steps * classes];
            for step in 0..steps {
                data[step * classes] = 1.0;
            }
            Probabilities::new(steps, classes, data)
        }

        fn characters(&self) -> &CharacterList {
            &self.characters
        }

        fn min_width(&self) -> usize {
            self.planned.unwrap_or(MIN_MODEL_WIDTH)
        }
    }

    /// A backend that leaves [`Backend::min_width`] to the trait's default.
    struct Unplanned(WidthRecorder);

    impl Backend for Unplanned {
        fn load_file(_: &Path) -> Result<Self, Error> {
            Ok(Self(WidthRecorder::new()))
        }

        fn load_bytes(_: &[u8]) -> Result<Self, Error> {
            Ok(Self(WidthRecorder::new()))
        }

        fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
            self.0.run(input)
        }

        fn characters(&self) -> &CharacterList {
            self.0.characters()
        }
    }

    fn crop() -> GrayImage {
        GrayImage::new(60, 30, vec![200; 60 * 30]).unwrap()
    }

    #[test]
    fn the_backend_gets_the_default_width() {
        let backend = Unplanned(WidthRecorder::new());
        assert_eq!(backend.min_width(), 320);
        let mut recognizer = Recognizer::new(backend).unwrap();
        assert_eq!(recognizer.min_width(), 320);
        recognizer.recognize(&crop(), None).unwrap();
        assert_eq!(recognizer.backend().0.widths, vec![320]);
    }

    #[test]
    fn a_backend_width_out_of_range_is_refused_at_construction() {
        for width in [0, 5000] {
            assert!(
                matches!(
                    Recognizer::new(WidthRecorder::planned(width)),
                    Err(Error::InvalidMinWidth { width: w, .. }) if w == width
                ),
                "{width}"
            );
        }
    }

    #[test]
    fn the_backend_gets_the_width_it_planned() {
        for planned in [256, 160, 320] {
            let mut recognizer = Recognizer::new(WidthRecorder::planned(planned)).unwrap();
            assert_eq!(recognizer.min_width(), planned);
            recognizer.recognize(&crop(), None).unwrap();
            assert_eq!(recognizer.backend().widths, vec![planned], "{planned}");
        }
    }

    #[test]
    fn the_backend_gets_the_chosen_width() {
        for (min, width) in [(160, 160), (96, 96), (8, 96)] {
            let mut recognizer = Recognizer::new(WidthRecorder::new())
                .unwrap()
                .with_min_width(min)
                .unwrap();
            assert_eq!(recognizer.min_width(), min);
            recognizer.recognize(&crop(), None).unwrap();
            assert_eq!(recognizer.backend().widths, vec![width], "min {min}");
        }
    }

    #[test]
    fn a_fitted_read_never_widens_the_input() {
        let wide = GrayImage::new(300, 20, vec![200; 300 * 20]).unwrap();
        let mut recognizer = Recognizer::new(WidthRecorder::planned(320)).unwrap();
        recognizer.recognize_fitted(&wide, None).unwrap();
        recognizer.recognize_fitted(&crop(), None).unwrap();
        recognizer.recognize(&wide, None).unwrap();
        assert_eq!(recognizer.backend().widths, vec![320, 320, 720]);
    }

    #[test]
    fn a_bad_width_is_refused() {
        assert!(matches!(
            Recognizer::new(WidthRecorder::new())
                .unwrap()
                .with_min_width(7),
            Err(Error::InvalidMinWidth { width: 7, .. })
        ));
    }
}
