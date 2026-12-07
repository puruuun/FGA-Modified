#[cfg(test)]
#[path = "support/corpus.rs"]
mod corpus;

#[cfg(test)]
mod checks {
    use super::corpus;
    use std::path::{Path, PathBuf};
    use std::time::{Duration, Instant};

    fn local_dirs() -> Option<(PathBuf, PathBuf)> {
        match (
            std::env::var_os("FGA_CAPTURE_SAMPLES"),
            std::env::var_os("FGA_CAPTURE_GOLDENS"),
        ) {
            (Some(samples), Some(goldens)) => Some((samples.into(), goldens.into())),
            (None, None) => None,
            _ => panic!("set both FGA_CAPTURE_SAMPLES and FGA_CAPTURE_GOLDENS, or neither"),
        }
    }

    fn metas(dir: &Path, out: &mut Vec<PathBuf>) {
        let mut entries: Vec<PathBuf> = std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().path())
            .collect();
        entries.sort();
        for path in entries {
            if path.is_dir() {
                metas(&path, out);
            } else if path
                .file_name()
                .is_some_and(|n| n.to_string_lossy().ends_with(".meta.json"))
            {
                out.push(path);
            }
        }
    }

    #[test]
    fn local_samples_match_their_goldens() {
        let Some((samples, goldens)) = local_dirs() else {
            println!(
                "local samples: skipped, FGA_CAPTURE_SAMPLES and FGA_CAPTURE_GOLDENS are not set"
            );
            return;
        };
        let rust_out = std::env::var_os("FGA_CAPTURE_RUST_OUT").map(PathBuf::from);
        let mut written = 0usize;
        let mut files = Vec::new();
        metas(&samples, &mut files);
        let mut compared = 0usize;
        let mut streamed = std::collections::BTreeMap::new();
        let mut refused = 0usize;
        let mut mismatches: Vec<String> = Vec::new();
        let mut largest_decoded = 0u64;
        let mut largest_output = 0usize;
        let mut largest_held = 0usize;
        let mut slowest = Duration::ZERO;
        let mut total = Duration::ZERO;
        for meta in &files {
            let name = meta.file_name().unwrap().to_string_lossy().into_owned();
            let stem = name.strip_suffix(".meta.json").unwrap();
            let folder = meta.parent().unwrap();
            let server = folder.parent().unwrap().file_name().unwrap();
            let golden_path = goldens
                .join(server)
                .join(folder.file_name().unwrap())
                .join(format!("{stem}.golden.json"));
            let relative = golden_path
                .strip_prefix(&goldens)
                .unwrap()
                .display()
                .to_string();
            let (path, encoding) = corpus::meta_fields(&std::fs::read(meta).unwrap());
            let body = std::fs::read(folder.join(format!("{stem}.body"))).unwrap();
            let golden = std::fs::read(&golden_path).unwrap();
            let started = Instant::now();
            let parsed = fga_capture::parse_detailed(
                &path,
                &body,
                encoding.as_deref(),
                fga_capture::DEFAULT_READ_SIZE,
            );
            let took = started.elapsed();
            compared += 1;
            if path == "login/top" || path == "friend/top" {
                let slot = streamed.entry(path.clone()).or_insert((
                    0usize,
                    0u64,
                    0usize,
                    0usize,
                    Duration::ZERO,
                ));
                slot.0 += 1;
                if parsed.decoded_bytes > slot.1 {
                    slot.1 = parsed.decoded_bytes;
                    slot.2 = parsed.result.as_ref().map_or(0, Vec::len);
                }
                slot.3 = slot.3.max(parsed.held_peak);
                slot.4 = slot.4.max(took);
            }
            total += took;
            slowest = slowest.max(took);
            largest_decoded = largest_decoded.max(parsed.decoded_bytes);
            largest_held = largest_held.max(parsed.held_peak);
            match &parsed.result {
                Ok(bytes) => largest_output = largest_output.max(bytes.len()),
                Err(_) => refused += 1,
            }
            if let (Some(out), Ok(bytes)) = (&rust_out, &parsed.result) {
                let dest = out.join(golden_path.strip_prefix(&goldens).unwrap());
                std::fs::create_dir_all(dest.parent().unwrap()).unwrap();
                std::fs::write(&dest, bytes).unwrap();
                written += 1;
            }
            if corpus::expected(&parsed.result) != golden {
                mismatches.push(relative);
            }
        }
        println!(
            "local samples: files={} compared={compared} skipped=0 refused={refused} mismatches={}",
            files.len(),
            mismatches.len()
        );
        println!(
            "local samples: largest decoded={largest_decoded} largest output={largest_output} largest held={largest_held}"
        );
        if compared > 0 {
            println!(
                "local samples: total={:?} mean={:?} slowest={:?}",
                total,
                total / compared as u32,
                slowest
            );
        }
        for (path, (count, decoded, output, held, slowest)) in &streamed {
            println!(
                "local samples: {path} files={count} largest decoded={decoded} its output={output} largest held={held} slowest={slowest:?}"
            );
        }
        if let Some(out) = &rust_out {
            println!(
                "local samples: wrote {written} outputs to {}",
                out.display()
            );
        }
        for name in &mismatches {
            println!("mismatch: {name}");
        }
        assert_eq!(compared, files.len());
        assert!(mismatches.is_empty(), "{} mismatches", mismatches.len());
    }
}
