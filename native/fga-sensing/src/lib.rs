// #524, docs/agents/rust-native.md

#![forbid(unsafe_code)]

pub mod backend;
pub mod charset;
pub mod ctc;
mod error;
pub mod image;
pub mod preprocess;
pub mod readers;
mod recognizer;
pub mod stages;

pub use error::Error;
pub use recognizer::Recognizer;
