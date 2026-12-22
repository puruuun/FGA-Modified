# Rust engine and Kotlin bindings

Use for `native/`, bindings, engine builds and checks. Use [development](development.md) for language choice, [design 0025](../design/0025-rust-engine-migration.md) and [design 0026](../design/0026-rust-score-reader-release.md) for migration and release criteria, and [verification](verification.md) for risk.

## Boundaries and failure handling

- `fga-sensing` owns readers, `fga-capture` owns capture and `fga-ffi` owns JNI. Use `native/Cargo.toml` for active members. Do not assume planned crates exist.
- Restrict `unsafe` to `fga-ffi`. Justify each block immediately above it with `// SAFETY:` and flag changes in the PR. Keep `#![forbid(unsafe_code)]` elsewhere.
- Never use `unwrap`, `expect`, `panic!`, `todo!` and potentially panicking indexing in production. Return typed errors.
- Every Kotlin-callable entry catches panics with `catch_unwind` and returns an error. Preserve `panic = "unwind"`. Check bounds, lengths, ownership and Kotlin decoding together.
- Separate unknown readings from unavailable engines and failures. Never guess. Preserve engine-disabled behavior.
- Stream capture with bounded buffers, queues and caches. Stop the single runtime and its tasks with the service. Never log bodies, tokens or account data.

Keep JNI and Android dependencies at the boundary. Send engine logs through the app logger. Declare bounds on every buffer and queue and clean up on cancellation. Use typed errors and check native-disabled behaviour before delivery.

## Build and test

- Run focused Cargo or Kotlin tests for affected readers, bindings and failure paths. Check native-disabled behaviour where relevant. Use the [full CI plan](reference/android-build.md#main-ci-plans) for native impact.
- Verify Native CI covers formatting, Clippy, workspace and backend tests, dependency policy, notices and both API 24 ARM builds. Repeat locally only for diagnosis or gaps. Check APK contents independently of the Rust test suite.
- Record a reason and planner approval for new crates. Respect permissive-license and C/C++ build restrictions. Align `Cargo.lock` and `native/THIRD_PARTY_NOTICES.txt`. Use a separate PR for toolchain changes.
- Keep models, traffic and measurement originals local by default. Any named exception needs an explicit decision and compliance with repository checks. Record model source, hash, train/evaluation separation and before/after results on the same set.
- Compare accuracy, false positives and unknowns for readers, peak and retained memory for capture, end-to-end timing including conversion and copies for optimization, and size per ABI for engine changes.
- Explain every Kotlin difference during migration. Compare tap order, locations and stop conditions on identical replay inputs. Follow the existing approval and QA process for each unit switch.

## Which builds carry the engine (design 0026, issue #650)

- `beta` and `rust` include the engine by default. Stable uses `ci` with `-Pfga.native=true`. Standard `ci`, `debug`, `deviceTest` and `release` omit it. See `releases-and-versioning.md` for artifact checks.
- `rust` requires the engine. Limit score scans to engine-enabled `beta` and `rust`.

## Task-specific references

Use the matching local reference before touching its path.

- [Build, dependencies, backends and NDK commands](reference/native-build.md) and [Android variants, feature switches and device probes](reference/native-android.md)
- [Reader thresholds, OCR measurements and experiments](reference/native-readers.md)
- [Test data, JNI reply layouts, decoder and bounds](reference/native-contracts.md)

## What a Rust PR must show

- Name any `unsafe` or dependency changes and the reason. Report size by ABI, accuracy, false accepts, latency and memory as relevant, including the comparison baseline.
- Record divergent cases, stop conditions, tap order and positions for the same replay inputs. Keep the previous implementation until the lifecycle permits removal.
- Use the common [risk table](verification.md). Classify the actual boundary and behaviour changed. Engine stage changes and promotion into `main` need explicit owner approval and the required device evidence.
- Report user-visible effects, measurements and open questions in Korean.

## Crash reports

- A panic is caught and reported as an error. A native crash (for example a segmentation fault) cannot be caught and kills the app.
- For every beta and stable build, keep the unstripped `.so` files outside the APK, named by version code, so a crash trace from a user's device can be read.
- "Native crashes: 0" is a condition for every lifecycle move in 0025.
