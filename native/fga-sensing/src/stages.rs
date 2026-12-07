// #924, docs/agents/rust-native.md

use std::cell::Cell;
use std::path::Path;
use std::time::{Duration, Instant};

use crate::Error;
use crate::backend::Backend;
use crate::charset::CharacterList;
use crate::ctc::Probabilities;
use crate::preprocess::InputTensor;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Point {
    AllowedStart,
    AllowedEnd,
    ReadStart,
    Prepared,
    InputBuilt,
    Inferred,
    OutputCopied,
    OutputChecked,
    OutputReleased,
    Decoded,
    Released,
    LoadStart,
    Parsed,
    Analysed,
    Planned,
    Loaded,
}

const POINTS: usize = 16;

impl Point {
    pub const ALL: [Point; POINTS] = [
        Point::AllowedStart,
        Point::AllowedEnd,
        Point::ReadStart,
        Point::Prepared,
        Point::InputBuilt,
        Point::Inferred,
        Point::OutputCopied,
        Point::OutputChecked,
        Point::OutputReleased,
        Point::Decoded,
        Point::Released,
        Point::LoadStart,
        Point::Parsed,
        Point::Analysed,
        Point::Planned,
        Point::Loaded,
    ];
}

pub trait Stages {
    fn mark(&self, point: Point);
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct NoStages;

impl Stages for NoStages {
    #[inline(always)]
    fn mark(&self, _point: Point) {}
}

#[derive(Debug, Default)]
pub struct StageClock {
    marks: [Cell<Option<Instant>>; POINTS],
    recognitions: Cell<u32>,
    allowed_sets: Cell<u32>,
}

impl Stages for StageClock {
    fn mark(&self, point: Point) {
        let now = Instant::now();
        if let Some(cell) = self.marks.get(point as usize) {
            cell.set(Some(now));
        }
        let counter = match point {
            Point::ReadStart => &self.recognitions,
            Point::AllowedStart => &self.allowed_sets,
            _ => return,
        };
        counter.set(counter.get().saturating_add(1));
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ReadStages {
    pub prepare: Duration,
    pub input: Duration,
    pub inference: Duration,
    pub output: Duration,
    pub check: Duration,
    pub output_free: Duration,
    pub decode: Duration,
    pub free: Duration,
}

impl ReadStages {
    pub fn sum(&self) -> Duration {
        self.prepare
            + self.input
            + self.inference
            + self.output
            + self.check
            + self.output_free
            + self.decode
            + self.free
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct LoadStages {
    pub parse: Duration,
    pub analyse: Duration,
    pub plan: Duration,
    pub finish: Duration,
}

impl LoadStages {
    pub fn sum(&self) -> Duration {
        self.parse + self.analyse + self.plan + self.finish
    }
}

impl StageClock {
    pub fn clear(&self) {
        for cell in &self.marks {
            cell.set(None);
        }
        self.recognitions.set(0);
        self.allowed_sets.set(0);
    }

    pub fn recognitions(&self) -> u32 {
        self.recognitions.get()
    }

    pub fn allowed_sets(&self) -> u32 {
        self.allowed_sets.get()
    }

    pub fn at(&self, point: Point) -> Option<Instant> {
        self.marks.get(point as usize).and_then(Cell::get)
    }

    pub fn between(&self, from: Point, to: Point) -> Option<Duration> {
        self.at(to)?.checked_duration_since(self.at(from)?)
    }

    pub fn allowed(&self) -> Option<Duration> {
        if self.allowed_sets() != 1 {
            return None;
        }
        self.between(Point::AllowedStart, Point::AllowedEnd)
    }

    pub fn read(&self) -> Option<ReadStages> {
        if self.recognitions() != 1 {
            return None;
        }
        Some(ReadStages {
            prepare: self.between(Point::ReadStart, Point::Prepared)?,
            input: self.between(Point::Prepared, Point::InputBuilt)?,
            inference: self.between(Point::InputBuilt, Point::Inferred)?,
            output: self.between(Point::Inferred, Point::OutputCopied)?,
            check: self.between(Point::OutputCopied, Point::OutputChecked)?,
            output_free: self.between(Point::OutputChecked, Point::OutputReleased)?,
            decode: self.between(Point::OutputReleased, Point::Decoded)?,
            free: self.between(Point::Decoded, Point::Released)?,
        })
    }

    pub fn load(&self) -> Option<LoadStages> {
        Some(LoadStages {
            parse: self.between(Point::LoadStart, Point::Parsed)?,
            analyse: self.between(Point::Parsed, Point::Analysed)?,
            plan: self.between(Point::Analysed, Point::Planned)?,
            finish: self.between(Point::Planned, Point::Loaded)?,
        })
    }
}

pub struct Staged<B> {
    inner: B,
    clock: StageClock,
}

impl<B> Staged<B> {
    pub fn new(inner: B) -> Self {
        Self {
            inner,
            clock: StageClock::default(),
        }
    }

    pub fn inner(&self) -> &B {
        &self.inner
    }

    pub fn clock(&self) -> &StageClock {
        &self.clock
    }
}

#[cfg(feature = "tract")]
impl Staged<crate::backend::TractBackend> {
    pub fn load_tract(path: &Path, settings: crate::backend::TractSettings) -> Result<Self, Error> {
        let clock = StageClock::default();
        let inner = crate::backend::TractBackend::load_file_staged(path, settings, &clock)?;
        Ok(Self { inner, clock })
    }
}

impl<B: Backend> Backend for Staged<B> {
    fn load_file(path: &Path) -> Result<Self, Error> {
        B::load_file(path).map(Self::new)
    }

    fn load_bytes(bytes: &[u8]) -> Result<Self, Error> {
        B::load_bytes(bytes).map(Self::new)
    }

    fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
        self.inner.run_staged(input, &self.clock)
    }

    fn characters(&self) -> &CharacterList {
        self.inner.characters()
    }

    fn min_width(&self) -> usize {
        self.inner.min_width()
    }

    fn mark(&self, point: Point) {
        self.clock.mark(point);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Recognizer;
    use crate::ctc::Decoded;
    use crate::image::GrayImage;
    use crate::preprocess::MIN_MODEL_WIDTH;

    struct Scripted {
        characters: CharacterList,
        runs: usize,
    }

    impl Scripted {
        fn new() -> Self {
            Self {
                characters: CharacterList::from_metadata("+\n6\n2\n/\n1\n").unwrap(),
                runs: 0,
            }
        }
    }

    impl Backend for Scripted {
        fn load_file(_: &Path) -> Result<Self, Error> {
            Ok(Self::new())
        }

        fn load_bytes(_: &[u8]) -> Result<Self, Error> {
            Ok(Self::new())
        }

        fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
            self.runs += 1;
            let steps = input.width() / 8;
            let classes = self.characters.class_count();
            let mut data = vec![0.0f32; steps * classes];
            for (step, row) in data.chunks_exact_mut(classes).enumerate() {
                let class = match step % 4 {
                    1 => 1,
                    3 => 2 + (step / 4 + self.runs) % 3,
                    _ => 0,
                };
                let p = 0.6 + 0.01 * (step % 7) as f32;
                for (c, value) in row.iter_mut().enumerate() {
                    *value = if c == class {
                        p
                    } else {
                        (1.0 - p) / (classes - 1) as f32
                    };
                }
            }
            Probabilities::new(steps, classes, data)
        }

        fn characters(&self) -> &CharacterList {
            &self.characters
        }
    }

    fn crop(width: usize, height: usize) -> GrayImage {
        GrayImage::new(
            width,
            height,
            (0..width * height).map(|i| (i * 37 % 251) as u8).collect(),
        )
        .unwrap()
    }

    fn reads<B: Backend>(recognizer: &mut Recognizer<B>) -> Vec<Decoded> {
        let allowed = recognizer.allowed_set("+62").unwrap();
        let wide = crop(400, 20);
        vec![
            recognizer.recognize(&crop(60, 30), None).unwrap(),
            recognizer.recognize(&crop(60, 23), Some(&allowed)).unwrap(),
            recognizer.recognize_fitted(&wide, None).unwrap(),
            recognizer
                .recognize_fitted(&crop(30, 17), Some(&allowed))
                .unwrap(),
        ]
    }

    #[test]
    fn no_stages_is_zero_sized() {
        assert_eq!(std::mem::size_of::<NoStages>(), 0);
    }

    #[test]
    fn a_staged_backend_reads_what_the_backend_reads() {
        let plain = reads(&mut Recognizer::new(Scripted::new()).unwrap());
        let staged = reads(&mut Recognizer::new(Staged::new(Scripted::new())).unwrap());
        assert_eq!(format!("{plain:?}"), format!("{staged:?}"));
        assert!(plain.iter().any(|d| !d.text.is_empty()));
    }

    #[test]
    fn a_read_marks_every_point_in_order() {
        let mut recognizer = Recognizer::new(Staged::new(Scripted::new())).unwrap();
        assert_eq!(recognizer.backend().clock().read(), None);
        let allowed = recognizer.allowed_set("+62").unwrap();
        recognizer.recognize(&crop(60, 30), Some(&allowed)).unwrap();
        let clock = recognizer.backend().clock();
        let order = [
            Point::AllowedStart,
            Point::AllowedEnd,
            Point::ReadStart,
            Point::Prepared,
            Point::InputBuilt,
            Point::Inferred,
            Point::OutputCopied,
            Point::OutputChecked,
            Point::OutputReleased,
            Point::Decoded,
            Point::Released,
        ];
        for pair in order.windows(2) {
            let (Some(a), Some(b)) = (clock.at(pair[0]), clock.at(pair[1])) else {
                panic!("{pair:?} not marked")
            };
            assert!(a <= b, "{pair:?}");
        }
        assert_eq!(clock.recognitions(), 1);
        assert_eq!(clock.allowed_sets(), 1);
        assert!(clock.allowed().is_some());
        assert!(clock.read().is_some());
        assert_eq!(clock.load(), None);
    }

    #[test]
    fn a_fitted_read_marks_the_same_points() {
        let mut recognizer = Recognizer::new(Staged::new(Scripted::new())).unwrap();
        recognizer.recognize_fitted(&crop(400, 20), None).unwrap();
        let clock = recognizer.backend().clock();
        assert!(clock.read().is_some());
        assert_eq!(clock.recognitions(), 1);
        assert_eq!(clock.allowed_sets(), 0);
        assert_eq!(clock.allowed(), None);
    }

    #[test]
    fn clear_forgets_every_mark() {
        let mut recognizer = Recognizer::new(Staged::new(Scripted::new())).unwrap();
        let allowed = recognizer.allowed_set("+").unwrap();
        recognizer.recognize(&crop(60, 30), Some(&allowed)).unwrap();
        recognizer.recognize(&crop(60, 30), None).unwrap();
        let clock = recognizer.backend().clock();
        assert_eq!(clock.recognitions(), 2);
        assert_eq!(clock.read(), None);
        assert!(clock.allowed().is_some());
        clock.clear();
        assert_eq!(clock.recognitions(), 0);
        assert_eq!(clock.allowed_sets(), 0);
        assert!(Point::ALL.iter().all(|&p| clock.at(p).is_none()));
        assert_eq!(clock.read(), None);
    }

    #[test]
    fn two_reads_or_two_allowed_sets_give_no_split() {
        let mut recognizer = Recognizer::new(Staged::new(Scripted::new())).unwrap();
        let allowed = recognizer.allowed_set("+").unwrap();
        recognizer.allowed_set("6").unwrap();
        recognizer.recognize(&crop(60, 30), Some(&allowed)).unwrap();
        let clock = recognizer.backend().clock();
        assert_eq!(clock.allowed_sets(), 2);
        assert_eq!(clock.allowed(), None);
        assert!(clock.read().is_some());
        recognizer.recognize(&crop(60, 30), None).unwrap();
        assert_eq!(recognizer.backend().clock().read(), None);
    }

    #[test]
    fn a_backend_without_a_split_still_gives_every_stage() {
        let mut recognizer = Recognizer::new(Staged::new(Scripted::new())).unwrap();
        recognizer.recognize(&crop(60, 30), None).unwrap();
        let clock = recognizer.backend().clock();
        let read = clock.read().unwrap();
        assert_eq!(
            read.inference,
            clock.between(Point::InputBuilt, Point::Inferred).unwrap()
        );
        assert_eq!(
            read.output + read.check + read.output_free,
            clock
                .between(Point::Inferred, Point::OutputReleased)
                .unwrap()
        );
        assert_eq!(recognizer.backend().inner().runs, 1);
        assert_eq!(recognizer.min_width(), MIN_MODEL_WIDTH);
    }

    #[test]
    fn the_load_stages_need_every_load_point() {
        let clock = StageClock::default();
        for point in [
            Point::LoadStart,
            Point::Parsed,
            Point::Analysed,
            Point::Planned,
        ] {
            clock.mark(point);
            assert_eq!(clock.load(), None, "{point:?}");
        }
        clock.mark(Point::Loaded);
        let load = clock.load().unwrap();
        assert_eq!(
            load.sum(),
            clock.between(Point::LoadStart, Point::Loaded).unwrap()
        );
    }

    #[test]
    fn the_read_stages_add_up_to_the_span_they_cover() {
        let mut recognizer = Recognizer::new(Staged::new(Scripted::new())).unwrap();
        recognizer.recognize(&crop(60, 30), None).unwrap();
        let clock = recognizer.backend().clock();
        assert_eq!(
            clock.read().unwrap().sum(),
            clock.between(Point::ReadStart, Point::Released).unwrap()
        );
    }
}
