// #924, docs/agents/rust-native.md

use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

#[cfg(feature = "tract-threads")]
use tract_linalg::multithread::Executor;
use tract_onnx::pb::ModelProto;
use tract_onnx::prelude::*;

#[cfg(feature = "tract-threads")]
use super::tract::in_scope;
use super::tract::{PlanCache, output_data, plan_for};
use super::{Backend, READER_MIN_WIDTH, backend_error, probabilities_from};
use crate::Error;
use crate::charset::{CharacterList, METADATA_KEY};
use crate::ctc::Probabilities;
use crate::preprocess::{InputTensor, check_min_width};
use crate::stages::{NoStages, Point, Stages};

type Plan = Arc<TypedRunnableModel>;

struct State {
    model: Option<InferenceModel>,
    plans: PlanCache<Plan>,
}

pub struct SharedTract {
    source: Option<PathBuf>,
    characters: CharacterList,
    min_width: usize,
    state: Mutex<State>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct PlanTiming {
    pub cached: bool,
    pub reloaded: bool,
    pub parse: Option<Duration>,
    pub analyse: Option<Duration>,
    pub plan: Option<Duration>,
}

fn parse(path: &Path) -> Result<ModelProto, Error> {
    tract_onnx::onnx()
        .proto_model_for_path(path)
        .map_err(backend_error)
}

fn analyse(proto: &ModelProto) -> Result<InferenceModel, Error> {
    tract_onnx::onnx()
        .with_ignore_value_info(true)
        .model_for_proto_model(proto)
        .map_err(backend_error)
}

fn characters_of(proto: &ModelProto) -> Result<CharacterList, Error> {
    let text = proto
        .metadata_props
        .iter()
        .find(|entry| entry.key == METADATA_KEY)
        .map(|entry| entry.value.as_str())
        .ok_or(Error::MissingCharacterList)?;
    CharacterList::from_metadata(text)
}

impl SharedTract {
    pub fn load_file(path: &Path, min_width: usize) -> Result<Arc<Self>, Error> {
        Self::load_file_staged(path, min_width, &NoStages)
    }

    pub fn load_file_staged<S: Stages>(
        path: &Path,
        min_width: usize,
        stages: &S,
    ) -> Result<Arc<Self>, Error> {
        check_min_width(min_width)?;
        stages.mark(Point::LoadStart);
        let proto = parse(path)?;
        stages.mark(Point::Parsed);
        Self::from_proto(Some(path.to_path_buf()), &proto, min_width, stages)
    }

    pub fn load_bytes(bytes: &[u8], min_width: usize) -> Result<Arc<Self>, Error> {
        check_min_width(min_width)?;
        let mut reader = bytes;
        let proto = tract_onnx::onnx()
            .proto_model_for_read(&mut reader)
            .map_err(backend_error)?;
        Self::from_proto(None, &proto, min_width, &NoStages)
    }

    fn from_proto<S: Stages>(
        source: Option<PathBuf>,
        proto: &ModelProto,
        min_width: usize,
        stages: &S,
    ) -> Result<Arc<Self>, Error> {
        let characters = characters_of(proto)?;
        let model = analyse(proto)?;
        stages.mark(Point::Analysed);
        let plan = plan_for(&model, min_width)?;
        stages.mark(Point::Planned);
        let shared = Arc::new(Self {
            source,
            characters,
            min_width,
            state: Mutex::new(State {
                model: Some(model),
                plans: PlanCache::new(min_width, plan),
            }),
        });
        stages.mark(Point::Loaded);
        Ok(shared)
    }

    pub fn handle(self: &Arc<Self>) -> SharedTractHandle {
        SharedTractHandle {
            shared: Arc::clone(self),
            last_lookup: None,
        }
    }

    pub fn characters(&self) -> &CharacterList {
        &self.characters
    }

    pub fn min_width(&self) -> usize {
        self.min_width
    }

    fn lock(&self) -> Result<MutexGuard<'_, State>, Error> {
        self.state
            .lock()
            .map_err(|_| Error::Backend("the shared tract model lock is poisoned".into()))
    }

    pub fn drop_parsed(&self) -> Result<bool, Error> {
        if self.source.is_none() {
            return Err(Error::Backend(
                "the parsed model can be dropped only when it was loaded from a file".into(),
            ));
        }
        Ok(self.lock()?.model.take().is_some())
    }

    pub fn holds_parsed(&self) -> Result<bool, Error> {
        Ok(self.lock()?.model.is_some())
    }

    pub fn planned_widths(&self) -> Result<Vec<usize>, Error> {
        Ok(self.lock()?.plans.widths())
    }

    pub fn plan_width(&self, width: usize) -> Result<PlanTiming, Error> {
        check_min_width(width)?;
        self.plan_timed(width).map(|(_, timing)| timing)
    }

    fn plan_timed(&self, width: usize) -> Result<(Plan, PlanTiming), Error> {
        let mut timing = PlanTiming {
            cached: true,
            ..PlanTiming::default()
        };
        let mut state = self.lock()?;
        let State { model, plans } = &mut *state;
        let plan = plans.get_or_insert_with(width, || {
            timing.cached = false;
            match model.as_ref() {
                Some(model) => {
                    let started = Instant::now();
                    let plan = plan_for(model, width)?;
                    timing.plan = Some(started.elapsed());
                    Ok(plan)
                }
                None => self.plan_from_file(width, &mut timing),
            }
        })?;
        drop(state);
        Ok((plan, timing))
    }

    fn plan_from_file(&self, width: usize, timing: &mut PlanTiming) -> Result<Plan, Error> {
        let path = self
            .source
            .as_deref()
            .ok_or_else(|| Error::Backend("no model file to plan a new width from".into()))?;
        timing.reloaded = true;
        let started = Instant::now();
        let proto = parse(path)?;
        timing.parse = Some(started.elapsed());
        let started = Instant::now();
        let model = analyse(&proto)?;
        drop(proto);
        timing.analyse = Some(started.elapsed());
        let started = Instant::now();
        let plan = plan_for(&model, width)?;
        timing.plan = Some(started.elapsed());
        drop(model);
        Ok(plan)
    }
}

pub struct SharedTractHandle {
    shared: Arc<SharedTract>,
    last_lookup: Option<Duration>,
}

impl SharedTractHandle {
    pub fn shared(&self) -> &Arc<SharedTract> {
        &self.shared
    }

    pub fn last_plan_lookup(&self) -> Option<Duration> {
        self.last_lookup
    }
}

impl Backend for SharedTractHandle {
    fn load_file(path: &Path) -> Result<Self, Error> {
        SharedTract::load_file(path, READER_MIN_WIDTH).map(|shared| shared.handle())
    }

    fn load_bytes(bytes: &[u8]) -> Result<Self, Error> {
        SharedTract::load_bytes(bytes, READER_MIN_WIDTH).map(|shared| shared.handle())
    }

    fn run(&mut self, input: &InputTensor) -> Result<Probabilities, Error> {
        self.last_lookup = None;
        let started = Instant::now();
        let (plan, _) = self.shared.plan_timed(input.width())?;
        self.last_lookup = Some(started.elapsed());
        let tensor = Tensor::from_shape(&input.shape(), input.data()).map_err(backend_error)?;
        let inputs = tvec!(tensor.into_tvalue());
        #[cfg(feature = "tract-threads")]
        let outputs = in_scope(&Executor::SingleThread, || plan.run(inputs))?;
        #[cfg(not(feature = "tract-threads"))]
        let outputs = plan.run(inputs).map_err(backend_error)?;
        let output = outputs
            .first()
            .ok_or_else(|| Error::Backend("the model returned no output".into()))?;
        let view = output.to_plain_array_view::<f32>().map_err(backend_error)?;
        let shape = view.shape().to_vec();
        let data = output_data(&view);
        probabilities_from(&shape, data)
    }

    fn characters(&self) -> &CharacterList {
        &self.shared.characters
    }

    fn min_width(&self) -> usize {
        self.shared.min_width
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::Recognizer;
    use crate::backend::TractBackend;
    use crate::image::GrayImage;

    fn varint(out: &mut Vec<u8>, mut value: u64) {
        loop {
            let byte = (value & 0x7f) as u8;
            value >>= 7;
            if value == 0 {
                out.push(byte);
                return;
            }
            out.push(byte | 0x80);
        }
    }

    fn int_field(out: &mut Vec<u8>, field: u64, value: u64) {
        varint(out, field << 3);
        varint(out, value);
    }

    fn bytes_field(out: &mut Vec<u8>, field: u64, bytes: &[u8]) {
        varint(out, (field << 3) | 2);
        varint(out, bytes.len() as u64);
        out.extend_from_slice(bytes);
    }

    fn attribute(name: &str, kind: u64, body: impl FnOnce(&mut Vec<u8>)) -> Vec<u8> {
        let mut out = Vec::new();
        bytes_field(&mut out, 1, name.as_bytes());
        body(&mut out);
        int_field(&mut out, 20, kind);
        out
    }

    fn node(inputs: &[&str], output: &str, op: &str, attributes: &[Vec<u8>]) -> Vec<u8> {
        let mut out = Vec::new();
        for input in inputs {
            bytes_field(&mut out, 1, input.as_bytes());
        }
        bytes_field(&mut out, 2, output.as_bytes());
        bytes_field(&mut out, 3, op.as_bytes());
        bytes_field(&mut out, 4, op.as_bytes());
        for a in attributes {
            bytes_field(&mut out, 5, a);
        }
        out
    }

    fn value_info(name: &str) -> Vec<u8> {
        let mut tensor = Vec::new();
        int_field(&mut tensor, 1, 1);
        let mut type_proto = Vec::new();
        bytes_field(&mut type_proto, 1, &tensor);
        let mut info = Vec::new();
        bytes_field(&mut info, 1, name.as_bytes());
        bytes_field(&mut info, 2, &type_proto);
        info
    }

    fn scale() -> Vec<u8> {
        let mut out = Vec::new();
        for dim in [1u64, 3, 1] {
            int_field(&mut out, 1, dim);
        }
        int_field(&mut out, 2, 1);
        let floats: Vec<u8> = [0.0f32, 4.0, -4.0]
            .iter()
            .flat_map(|v| v.to_le_bytes())
            .collect();
        bytes_field(&mut out, 4, &floats);
        bytes_field(&mut out, 8, b"c");
        out
    }

    fn model() -> Vec<u8> {
        let mut graph = Vec::new();
        let mean = node(
            &["x"],
            "m",
            "ReduceMean",
            &[
                attribute("axes", 7, |a| int_field(a, 8, 2)),
                attribute("keepdims", 2, |a| int_field(a, 3, 0)),
            ],
        );
        let scaled = node(&["m", "c"], "s", "Mul", &[]);
        let transposed = node(
            &["s"],
            "t",
            "Transpose",
            &[attribute("perm", 7, |a| {
                for p in [0, 2, 1] {
                    int_field(a, 8, p);
                }
            })],
        );
        let softmax = node(
            &["t"],
            "y",
            "Softmax",
            &[attribute("axis", 2, |a| int_field(a, 3, 2))],
        );
        for n in [mean, scaled, transposed, softmax] {
            bytes_field(&mut graph, 1, &n);
        }
        bytes_field(&mut graph, 2, b"g");
        bytes_field(&mut graph, 5, &scale());
        bytes_field(&mut graph, 11, &value_info("x"));
        bytes_field(&mut graph, 12, &value_info("y"));
        let mut opset = Vec::new();
        bytes_field(&mut opset, 1, b"");
        int_field(&mut opset, 2, 13);
        let mut entry = Vec::new();
        bytes_field(&mut entry, 1, METADATA_KEY.as_bytes());
        bytes_field(&mut entry, 2, b"1\n");
        let mut model = Vec::new();
        int_field(&mut model, 1, 8);
        bytes_field(&mut model, 8, &opset);
        bytes_field(&mut model, 7, &graph);
        bytes_field(&mut model, 14, &entry);
        model
    }

    struct ModelFile(PathBuf);

    impl ModelFile {
        fn new(test: &str) -> Self {
            let path = std::env::temp_dir().join(format!(
                "fga-shared-tract-{}-{test}.onnx",
                std::process::id()
            ));
            std::fs::write(&path, model()).unwrap();
            Self(path)
        }
    }

    impl Drop for ModelFile {
        fn drop(&mut self) {
            let _ = std::fs::remove_file(&self.0);
        }
    }

    fn crops() -> Vec<GrayImage> {
        let mut crops: Vec<GrayImage> = (0..12)
            .map(|k| {
                GrayImage::new(
                    60,
                    30,
                    (0..60 * 30)
                        .map(|i| if (i % 60 / (3 + k)) % 2 == 0 { 230 } else { 20 })
                        .collect(),
                )
                .unwrap()
            })
            .collect();
        crops.push(
            GrayImage::new(
                300,
                20,
                (0..300 * 20)
                    .map(|i| if (i % 300 / 7) % 3 == 0 { 240 } else { 10 })
                    .collect(),
            )
            .unwrap(),
        );
        crops
    }

    fn texts<B: Backend>(recognizer: &mut Recognizer<B>, crops: &[GrayImage]) -> Vec<String> {
        crops
            .iter()
            .map(|crop| recognizer.recognize(crop, None).unwrap().text)
            .collect()
    }

    fn assert_send_sync<T: Send + Sync>() {}
    fn assert_send<T: Send>() {}

    #[test]
    fn the_engine_is_shareable_and_its_handle_moves_to_a_worker() {
        assert_send_sync::<SharedTract>();
        assert_send::<SharedTractHandle>();
    }

    #[test]
    fn two_threads_read_through_one_model_what_one_recogniser_reads() {
        let file = ModelFile::new("two-threads");
        let crops = crops();
        let mut single = Recognizer::new(TractBackend::load_file(&file.0).unwrap()).unwrap();
        let expected = texts(&mut single, &crops);
        assert!(expected.iter().any(|t| t.contains('1')), "{expected:?}");
        assert!(
            expected
                .iter()
                .collect::<std::collections::BTreeSet<_>>()
                .len()
                > 2
        );
        let shared = SharedTract::load_file(&file.0, READER_MIN_WIDTH).unwrap();
        let read = std::thread::scope(|scope| {
            let workers: Vec<_> = (0..2)
                .map(|worker| {
                    let handle = shared.handle();
                    let crops = &crops;
                    scope.spawn(move || {
                        let mut recognizer = Recognizer::new(handle).unwrap();
                        let mut order: Vec<usize> = (0..crops.len()).collect();
                        if worker == 1 {
                            order.reverse();
                        }
                        let mut out = vec![String::new(); crops.len()];
                        for _ in 0..3 {
                            for &i in &order {
                                out[i] = recognizer.recognize(&crops[i], None).unwrap().text;
                            }
                        }
                        out
                    })
                })
                .collect();
            workers
                .into_iter()
                .map(|w| w.join().unwrap())
                .collect::<Vec<_>>()
        });
        for texts in read {
            assert_eq!(texts, expected);
        }
        assert_eq!(shared.planned_widths().unwrap(), vec![320, 720]);
        assert!(shared.holds_parsed().unwrap());
    }

    #[test]
    fn a_dropped_model_plans_a_new_width_from_the_file_and_drops_it_again() {
        let file = ModelFile::new("dropped");
        let crops = crops();
        let mut single = Recognizer::new(TractBackend::load_file(&file.0).unwrap()).unwrap();
        let expected = texts(&mut single, &crops);
        let shared = SharedTract::load_file(&file.0, READER_MIN_WIDTH).unwrap();
        assert_eq!(shared.drop_parsed(), Ok(true));
        assert_eq!(shared.holds_parsed(), Ok(false));
        let cached = shared.plan_width(320).unwrap();
        assert!(cached.cached && !cached.reloaded, "{cached:?}");
        let timing = shared.plan_width(640).unwrap();
        assert!(!timing.cached && timing.reloaded, "{timing:?}");
        assert!(timing.parse.is_some() && timing.analyse.is_some() && timing.plan.is_some());
        assert_eq!(shared.holds_parsed(), Ok(false));
        assert_eq!(shared.planned_widths().unwrap(), vec![320, 640]);
        let mut recognizer = Recognizer::new(shared.handle()).unwrap();
        assert_eq!(texts(&mut recognizer, &crops), expected);
        assert_eq!(shared.holds_parsed(), Ok(false));
        std::fs::remove_file(&file.0).unwrap();
        assert!(matches!(shared.plan_width(480), Err(Error::Backend(_))));
        assert_eq!(texts(&mut recognizer, &crops), expected);
    }

    #[test]
    fn a_kept_model_plans_a_new_width_without_the_file() {
        let file = ModelFile::new("kept");
        let shared = SharedTract::load_file(&file.0, READER_MIN_WIDTH).unwrap();
        std::fs::remove_file(&file.0).unwrap();
        let timing = shared.plan_width(640).unwrap();
        assert!(!timing.cached && !timing.reloaded, "{timing:?}");
        assert!(timing.parse.is_none() && timing.plan.is_some());
        assert_eq!(shared.holds_parsed(), Ok(true));
    }

    #[test]
    fn a_model_from_bytes_cannot_drop_its_parsed_model() {
        let shared = SharedTract::load_bytes(&model(), READER_MIN_WIDTH).unwrap();
        assert!(matches!(shared.drop_parsed(), Err(Error::Backend(_))));
        assert_eq!(shared.holds_parsed(), Ok(true));
    }

    #[test]
    fn a_read_records_its_plan_lookup_and_leaves_the_lock_free() {
        let file = ModelFile::new("lookup");
        let shared = SharedTract::load_file(&file.0, READER_MIN_WIDTH).unwrap();
        let mut recognizer = Recognizer::new(shared.handle()).unwrap();
        assert_eq!(recognizer.backend().last_plan_lookup(), None);
        recognizer.recognize(&crops()[0], None).unwrap();
        assert!(recognizer.backend().last_plan_lookup().is_some());
        assert!(shared.state.try_lock().is_ok());
        assert_eq!(recognizer.min_width(), READER_MIN_WIDTH);
        assert_eq!(recognizer.characters().class_count(), 3);
    }

    #[test]
    fn a_failed_read_keeps_no_earlier_lookup() {
        let file = ModelFile::new("failed-lookup");
        let shared = SharedTract::load_file(&file.0, READER_MIN_WIDTH).unwrap();
        let mut recognizer = Recognizer::new(shared.handle()).unwrap();
        recognizer.recognize(&crops()[0], None).unwrap();
        assert!(recognizer.backend().last_plan_lookup().is_some());
        assert_eq!(shared.drop_parsed(), Ok(true));
        std::fs::remove_file(&file.0).unwrap();
        let wide = &crops()[12];
        assert!(matches!(
            recognizer.recognize(wide, None),
            Err(Error::Backend(_))
        ));
        assert_eq!(recognizer.backend().last_plan_lookup(), None);
    }

    #[test]
    fn a_bad_width_is_refused() {
        let file = ModelFile::new("width");
        assert!(matches!(
            SharedTract::load_file(&file.0, 7),
            Err(Error::InvalidMinWidth { .. })
        ));
        let shared = SharedTract::load_file(&file.0, READER_MIN_WIDTH).unwrap();
        assert!(matches!(
            shared.plan_width(5000),
            Err(Error::InvalidMinWidth { .. })
        ));
    }
}
