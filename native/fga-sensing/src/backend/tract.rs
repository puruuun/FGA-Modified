use std::path::{Path, PathBuf};
use std::sync::Arc;

#[cfg(feature = "tract-threads")]
use tract_linalg::multithread::{Executor, multithread_tract_scope};
use tract_onnx::pb::ModelProto;
use tract_onnx::prelude::*;

use super::{Backend, backend_error, probabilities_from};
use crate::Error;
use crate::charset::{CharacterList, METADATA_KEY};
use crate::ctc::Probabilities;
use crate::preprocess::{InputTensor, MODEL_HEIGHT, check_min_width};
use crate::stages::{NoStages, Point, Stages};

type Plan = Arc<TypedRunnableModel>;

const MAX_PLANS: usize = 3;

// docs/agents/rust-native.md
pub const MAX_TRACT_THREADS: usize = 16;

// #639, docs/agents/rust-native.md
pub const READER_MIN_WIDTH: usize = 320;

// #549
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TractSettings {
    pub min_width: usize,
    // docs/agents/rust-native.md
    pub threads: usize,
}

impl Default for TractSettings {
    fn default() -> Self {
        Self {
            min_width: READER_MIN_WIDTH,
            threads: 1,
        }
    }
}

impl TractSettings {
    pub fn check(&self) -> Result<(), Error> {
        check_min_width(self.min_width)?;
        if self.threads == 0 || self.threads > MAX_TRACT_THREADS {
            return Err(Error::InvalidThreadCount {
                threads: self.threads,
                max: MAX_TRACT_THREADS,
            });
        }
        if self.threads > 1 && !cfg!(feature = "tract-threads") {
            return Err(Error::ThreadsNotBuilt {
                threads: self.threads,
            });
        }
        Ok(())
    }
}

enum Source {
    Parsed(InferenceModel),
    File(PathBuf),
}

// #524, #924, docs/agents/rust-native.md
pub struct TractBackend {
    source: Source,
    plans: PlanCache<Plan>,
    characters: CharacterList,
    min_width: usize,
    threads: usize,
    #[cfg(feature = "tract-threads")]
    executor: Executor,
}

impl TractBackend {
    pub fn load_file_with(path: &Path, settings: TractSettings) -> Result<Self, Error> {
        Self::load_file_staged(path, settings, &NoStages)
    }

    // #924
    pub fn load_file_staged<S: Stages>(
        path: &Path,
        settings: TractSettings,
        stages: &S,
    ) -> Result<Self, Error> {
        settings.check()?;
        stages.mark(Point::LoadStart);
        let proto = parse(path)?;
        stages.mark(Point::Parsed);
        Self::from_proto(Some(path.to_path_buf()), &proto, settings, stages)
    }

    pub fn load_bytes_with(bytes: &[u8], settings: TractSettings) -> Result<Self, Error> {
        settings.check()?;
        let mut reader = bytes;
        let proto = tract_onnx::onnx()
            .proto_model_for_read(&mut reader)
            .map_err(backend_error)?;
        Self::from_proto(None, &proto, settings, &NoStages)
    }

    pub fn threads(&self) -> usize {
        self.threads
    }

    pub fn planned_widths(&self) -> Vec<usize> {
        self.plans.widths()
    }

    pub fn holds_parsed(&self) -> bool {
        matches!(self.source, Source::Parsed(_))
    }

    fn from_proto<S: Stages>(
        file: Option<PathBuf>,
        proto: &ModelProto,
        settings: TractSettings,
        stages: &S,
    ) -> Result<Self, Error> {
        let characters = characters_of(proto)?;
        let model = analyse(proto)?;
        stages.mark(Point::Analysed);
        let plan = plan_for(&model, settings.min_width)?;
        stages.mark(Point::Planned);
        let source = match file {
            Some(path) => {
                drop(model);
                Source::File(path)
            }
            None => Source::Parsed(model),
        };
        let backend = Self {
            source,
            plans: PlanCache::new(settings.min_width, plan),
            characters,
            min_width: settings.min_width,
            threads: settings.threads,
            #[cfg(feature = "tract-threads")]
            executor: executor(settings.threads)?,
        };
        stages.mark(Point::Loaded);
        Ok(backend)
    }

    fn plan(&mut self, width: usize) -> Result<Plan, Error> {
        let source = &self.source;
        self.plans.get_or_insert_with(width, || match source {
            Source::Parsed(model) => plan_for(model, width),
            Source::File(path) => plan_from_file(path, width),
        })
    }
}

pub(super) fn parse(path: &Path) -> Result<ModelProto, Error> {
    tract_onnx::onnx()
        .proto_model_for_path(path)
        .map_err(backend_error)
}

// docs/agents/rust-native.md
pub(super) fn analyse(proto: &ModelProto) -> Result<InferenceModel, Error> {
    tract_onnx::onnx()
        .with_ignore_value_info(true)
        .model_for_proto_model(proto)
        .map_err(backend_error)
}

pub(super) fn characters_of(proto: &ModelProto) -> Result<CharacterList, Error> {
    let text = proto
        .metadata_props
        .iter()
        .find(|entry| entry.key == METADATA_KEY)
        .map(|entry| entry.value.as_str())
        .ok_or(Error::MissingCharacterList)?;
    CharacterList::from_metadata(text)
}

// #924, docs/agents/rust-native.md
fn plan_from_file(path: &Path, width: usize) -> Result<Plan, Error> {
    let proto = parse(path)?;
    let model = analyse(&proto)?;
    drop(proto);
    let plan = plan_for(&model, width)?;
    drop(model);
    Ok(plan)
}

// docs/agents/rust-native.md
pub(super) struct PlanCache<P> {
    entries: Vec<(usize, P)>,
}

impl<P: Clone> PlanCache<P> {
    pub(super) fn new(width: usize, plan: P) -> Self {
        Self {
            entries: vec![(width, plan)],
        }
    }

    pub(super) fn get_or_insert_with(
        &mut self,
        width: usize,
        make: impl FnOnce() -> Result<P, Error>,
    ) -> Result<P, Error> {
        if let Some((_, plan)) = self.entries.iter().find(|(w, _)| *w == width) {
            return Ok(plan.clone());
        }
        let plan = make()?;
        if self.entries.len() >= MAX_PLANS {
            self.entries.remove(1);
        }
        self.entries.push((width, plan.clone()));
        Ok(plan)
    }

    pub(super) fn widths(&self) -> Vec<usize> {
        self.entries.iter().map(|(width, _)| *width).collect()
    }
}

// docs/agents/rust-native.md
#[cfg(feature = "tract-threads")]
pub(super) fn in_scope<T>(
    executor: &Executor,
    run: impl FnOnce() -> TractResult<T>,
) -> Result<T, Error> {
    use std::panic::{AssertUnwindSafe, catch_unwind, resume_unwind};
    match multithread_tract_scope(executor.clone(), || catch_unwind(AssertUnwindSafe(run))) {
        Ok(result) => result.map_err(backend_error),
        // docs/agents/rust-native.md
        Err(payload) => resume_unwind(payload),
    }
}

// docs/agents/rust-native.md
#[cfg(feature = "tract-threads")]
fn executor(threads: usize) -> Result<Executor, Error> {
    if threads <= 1 {
        return Ok(Executor::SingleThread);
    }
    rayon::ThreadPoolBuilder::new()
        .num_threads(threads)
        .thread_name(|index| format!("fga-tract-{index}"))
        .build()
        .map(|pool| Executor::MultiThread(Arc::new(pool)))
        .map_err(backend_error)
}

pub(super) fn plan_for(model: &InferenceModel, width: usize) -> Result<Plan, Error> {
    let fact = InferenceFact::dt_shape(f32::datum_type(), tvec!(1, 3, MODEL_HEIGHT, width));
    model
        .clone()
        .with_input_fact(0, fact)
        .and_then(|model| model.into_optimized())
        .and_then(|model| model.into_runnable())
        .map_err(backend_error)
}

// docs/agents/rust-native.md
pub(super) fn output_data(view: &tract_ndarray::ArrayViewD<'_, f32>) -> Vec<f32> {
    match view.as_slice() {
        Some(slice) => slice.to_vec(),
        None => view.iter().copied().collect(),
    }
}

impl Backend for TractBackend {
    fn load_file(path: &Path) -> Result<Self, Error> {
        Self::load_file_with(path, TractSettings::default())
    }

    fn load_bytes(bytes: &[u8]) -> Result<Self, Error> {
        Self::load_bytes_with(bytes, TractSettings::default())
    }

    fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
        self.run_staged(input, &NoStages)
    }

    // #924, docs/agents/rust-native.md
    fn run_staged<S: Stages>(
        &mut self,
        input: &InputTensor,
        stages: &S,
    ) -> Result<Probabilities, Error> {
        let plan = self.plan(input.width())?;
        let tensor = Tensor::from_shape(&input.shape(), input.data()).map_err(backend_error)?;
        let inputs = tvec!(tensor.into_tvalue());
        stages.mark(Point::InputBuilt);
        // docs/agents/rust-native.md
        #[cfg(feature = "tract-threads")]
        let outputs = in_scope(&self.executor, || plan.run(inputs))?;
        #[cfg(not(feature = "tract-threads"))]
        let outputs = plan.run(inputs).map_err(backend_error)?;
        stages.mark(Point::Inferred);
        let output = outputs
            .first()
            .ok_or_else(|| Error::Backend("the model returned no output".into()))?;
        let view = output.to_plain_array_view::<f32>().map_err(backend_error)?;
        let shape = view.shape().to_vec();
        let data = output_data(&view);
        stages.mark(Point::OutputCopied);
        let probabilities = probabilities_from(&shape, data);
        stages.mark(Point::OutputChecked);
        drop(shape);
        drop(outputs);
        drop(plan);
        stages.mark(Point::OutputReleased);
        probabilities
    }

    fn characters(&self) -> &CharacterList {
        &self.characters
    }

    fn min_width(&self) -> usize {
        self.min_width
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Recognizer;
    use crate::backend::test_model::{ModelFile, crops, model, texts};
    use crate::image::GrayImage;
    use crate::preprocess::{DEFAULT_UPSCALE, prepare_crop_with};

    fn settings(min_width: usize, threads: usize) -> TractSettings {
        TractSettings { min_width, threads }
    }

    #[test]
    fn output_data_is_the_same_for_a_contiguous_and_a_strided_view() {
        let array =
            tract_ndarray::ArrayD::from_shape_fn(vec![1, 3, 4], |i| (i[1] * 10 + i[2]) as f32);
        let view = array.view();
        assert!(view.as_slice().is_some());
        let expected: Vec<f32> = view.iter().copied().collect();
        assert_eq!(output_data(&view), expected);

        let transposed = array.view().permuted_axes(vec![0, 2, 1]);
        assert!(transposed.as_slice().is_none());
        let expected: Vec<f32> = transposed.iter().copied().collect();
        assert_eq!(output_data(&transposed), expected);
        assert_eq!(expected.len(), 12);
    }

    #[test]
    fn the_default_is_320_on_one_thread() {
        assert_eq!(READER_MIN_WIDTH, 320);
        assert_eq!(TractSettings::default(), settings(320, 1));
        assert_eq!(TractSettings::default().check(), Ok(()));
    }

    #[test]
    fn the_settings_are_bounded() {
        assert_eq!(settings(8, 1).check(), Ok(()));
        assert_eq!(settings(4096, 1).check(), Ok(()));
        assert!(matches!(
            settings(7, 1).check(),
            Err(Error::InvalidMinWidth { width: 7, .. })
        ));
        assert!(matches!(
            settings(4097, 1).check(),
            Err(Error::InvalidMinWidth { width: 4097, .. })
        ));
        for threads in [0, MAX_TRACT_THREADS + 1, usize::MAX] {
            assert_eq!(
                settings(320, threads).check(),
                Err(Error::InvalidThreadCount {
                    threads,
                    max: MAX_TRACT_THREADS
                })
            );
        }
    }

    #[cfg(not(feature = "tract-threads"))]
    #[test]
    fn more_than_one_thread_needs_the_feature() {
        for threads in [2, MAX_TRACT_THREADS] {
            assert_eq!(
                settings(320, threads).check(),
                Err(Error::ThreadsNotBuilt { threads })
            );
        }
        assert!(matches!(
            TractBackend::load_file_with(Path::new("no/such/model.onnx"), settings(320, 2)),
            Err(Error::ThreadsNotBuilt { threads: 2 })
        ));
    }

    #[cfg(feature = "tract-threads")]
    #[test]
    fn the_feature_takes_more_than_one_thread() {
        assert_eq!(settings(320, 2).check(), Ok(()));
        assert_eq!(settings(320, MAX_TRACT_THREADS).check(), Ok(()));
        assert!(matches!(executor(1), Ok(Executor::SingleThread)));
        match executor(3) {
            Ok(Executor::MultiThread(pool)) => assert_eq!(pool.current_num_threads(), 3),
            other => panic!("{other:?}"),
        }
    }

    #[test]
    fn the_load_time_plan_stays_and_the_oldest_other_goes() {
        let mut cache = PlanCache::new(320, "load");
        let mut made = Vec::new();
        for width in [400, 480, 400, 560, 640, 320] {
            let plan = cache
                .get_or_insert_with(width, || {
                    made.push(width);
                    Ok("planned")
                })
                .unwrap();
            assert_eq!(plan, if width == 320 { "load" } else { "planned" });
        }
        assert_eq!(made, vec![400, 480, 560, 640]);
        assert_eq!(cache.widths(), vec![320, 560, 640]);
    }

    #[test]
    fn a_failed_plan_is_not_kept() {
        let mut cache = PlanCache::new(320, 1);
        assert_eq!(
            cache.get_or_insert_with(400, || Err(Error::Backend("no".into()))),
            Err(Error::Backend("no".into()))
        );
        assert_eq!(cache.widths(), vec![320]);
    }

    #[test]
    fn a_failed_plan_evicts_nothing_from_a_full_cache() {
        let mut cache = PlanCache::new(320, 1);
        for width in [400, 480] {
            cache.get_or_insert_with(width, || Ok(2)).unwrap();
        }
        assert_eq!(cache.widths(), vec![320, 400, 480]);
        assert_eq!(
            cache.get_or_insert_with(560, || Err(Error::Backend("no".into()))),
            Err(Error::Backend("no".into()))
        );
        assert_eq!(cache.widths(), vec![320, 400, 480]);
    }

    #[cfg(feature = "tract-threads")]
    fn panic_inside_scope() -> std::thread::Result<Result<(), Error>> {
        let Ok(pool) = executor(2) else {
            panic!("no pool")
        };
        std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
            in_scope(&pool, || panic!("inside tract"))
        }))
    }

    #[cfg(feature = "tract-threads")]
    #[test]
    fn a_panic_inside_the_scope_reaches_the_caller() {
        let Err(payload) = panic_inside_scope() else {
            panic!("the panic was swallowed")
        };
        assert_eq!(payload.downcast_ref::<&str>(), Some(&"inside tract"));
    }

    #[cfg(feature = "tract-threads")]
    #[test]
    fn a_panic_inside_the_scope_restores_the_executor() {
        use tract_linalg::multithread::current_tract_executor;
        let _ = panic_inside_scope();
        assert!(matches!(current_tract_executor(), Executor::SingleThread));
        let Ok(pool) = executor(2) else {
            panic!("no pool")
        };
        assert_eq!(in_scope(&pool, || Ok(7)), Ok(7));
        assert!(matches!(current_tract_executor(), Executor::SingleThread));
    }

    #[test]
    fn bad_settings_are_refused_before_the_file_is_read() {
        assert!(matches!(
            TractBackend::load_file_with(Path::new("no/such/model.onnx"), settings(7, 1)),
            Err(Error::InvalidMinWidth { .. })
        ));
        assert!(matches!(
            TractBackend::load_bytes_with(&[], settings(320, 0)),
            Err(Error::InvalidThreadCount { .. })
        ));
    }

    #[test]
    fn a_file_load_drops_the_parsed_model_and_a_bytes_load_keeps_it() {
        let file = ModelFile::new("drop-on-load");
        let from_file = TractBackend::load_file(&file.0).unwrap();
        assert!(!from_file.holds_parsed());
        assert_eq!(from_file.planned_widths(), vec![READER_MIN_WIDTH]);
        let from_bytes = TractBackend::load_bytes(&model()).unwrap();
        assert!(from_bytes.holds_parsed());
        assert_eq!(from_bytes.planned_widths(), vec![READER_MIN_WIDTH]);
    }

    #[test]
    fn a_new_width_reloads_from_the_file_and_drops_the_model_again() {
        let file = ModelFile::new("reload");
        let mut recognizer = Recognizer::new(TractBackend::load_file(&file.0).unwrap()).unwrap();
        let wide = &crops()[12];
        recognizer.recognize(wide, None).unwrap();
        assert_eq!(recognizer.backend().planned_widths(), vec![320, 720]);
        assert!(!recognizer.backend().holds_parsed());
        std::fs::write(&file.0, b"not a model").unwrap();
        let wider = GrayImage::new(400, 20, vec![200; 400 * 20]).unwrap();
        assert!(matches!(
            recognizer.recognize(&wider, None),
            Err(Error::Backend(_))
        ));
        assert_eq!(recognizer.backend().planned_widths(), vec![320, 720]);
        std::fs::write(&file.0, model()).unwrap();
        recognizer.recognize(&wider, None).unwrap();
        assert_eq!(recognizer.backend().planned_widths(), vec![320, 720, 960]);
        assert!(!recognizer.backend().holds_parsed());
    }

    #[test]
    fn without_the_file_a_new_width_fails_and_the_planned_width_still_reads() {
        let file = ModelFile::new("file-gone");
        let crops = crops();
        let mut kept = Recognizer::new(TractBackend::load_bytes(&model()).unwrap()).unwrap();
        let expected = texts(&mut kept, &crops[..12]);
        let mut recognizer = Recognizer::new(TractBackend::load_file(&file.0).unwrap()).unwrap();
        std::fs::remove_file(&file.0).unwrap();
        assert!(matches!(
            recognizer.recognize(&crops[12], None),
            Err(Error::Backend(_))
        ));
        assert_eq!(recognizer.backend().planned_widths(), vec![320]);
        assert_eq!(texts(&mut recognizer, &crops[..12]), expected);
    }

    #[test]
    fn reads_after_the_drop_equal_reads_with_the_model_kept() {
        let file = ModelFile::new("same-reads");
        let mut dropped = TractBackend::load_file(&file.0).unwrap();
        let mut kept = TractBackend::load_bytes(&model()).unwrap();
        let mut widths = std::collections::BTreeSet::new();
        let mut outputs = std::collections::BTreeSet::new();
        for min_width in [320, 400, 560] {
            for crop in &crops() {
                let input = prepare_crop_with(crop, DEFAULT_UPSCALE, min_width).unwrap();
                let read = dropped.run(&input).unwrap();
                assert_eq!(read, kept.run(&input).unwrap(), "width {}", input.width());
                widths.insert(input.width());
                outputs.insert(format!("{read:?}"));
            }
        }
        assert_eq!(
            widths.into_iter().collect::<Vec<_>>(),
            vec![320, 400, 560, 720]
        );
        assert!(outputs.len() > 3, "{}", outputs.len());
        assert!(!dropped.holds_parsed());
        assert!(kept.holds_parsed());
    }
}
