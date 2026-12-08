// #924

use std::path::PathBuf;

use crate::Recognizer;
use crate::backend::Backend;
use crate::charset::METADATA_KEY;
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

pub(crate) fn model() -> Vec<u8> {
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

pub(crate) struct ModelFile(pub(crate) PathBuf);

impl ModelFile {
    pub(crate) fn new(test: &str) -> Self {
        let path =
            std::env::temp_dir().join(format!("fga-tract-test-{}-{test}.onnx", std::process::id()));
        std::fs::write(&path, model()).unwrap();
        Self(path)
    }
}

impl Drop for ModelFile {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

pub(crate) fn crops() -> Vec<GrayImage> {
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

pub(crate) fn texts<B: Backend>(
    recognizer: &mut Recognizer<B>,
    crops: &[GrayImage],
) -> Vec<String> {
    crops
        .iter()
        .map(|crop| recognizer.recognize(crop, None).unwrap().text)
        .collect()
}
