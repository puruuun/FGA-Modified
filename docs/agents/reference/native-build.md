# Native toolchains, commands and backend checks

## Dependencies

- A new crate needs a reason in the PR description and the planner's approval. Prefer the standard library and crates already in the workspace.
- Licences: MIT, Apache-2.0, BSD and similar permissive licences only. No GPL or AGPL. `cargo-deny` checks licences and known advisories in CI.
- `Cargo.lock` is committed. `rust-toolchain.toml` pins the compiler version; bump it in its own PR.
- No crate that needs a C or C++ build step unless the design names it. Such crates complicate the Android build and the 16 KB page alignment.

## Build and test

For assigned device QA, set `$serial` to the current approved device from [devices and safety](../devices-and-safety.md).

Run these from `native/`. `rust-toolchain.toml` there pins the compiler, so rustup switches to it on its own.

```bash
cargo fmt --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace
cargo deny check
cargo ndk -t armeabi-v7a -t arm64-v8a --platform 24 -o ../build/rustJniLibs build --release -p fga-ffi
cargo ndk -t armeabi-v7a -t arm64-v8a --platform 24 clippy --workspace --all-targets -- -D warnings
```

The ABIs are the ones the app ships (`shippedAbis` in `app/build.gradle.kts`). `--platform 24` is the app's `minSdk`, so the library never needs a newer libc than the app supports, and the Android lint run uses it too so it checks the same build. The last line checks the code that only builds for Android and ARM, which the PC runs leave out.

The inference backends of `fga-sensing` are Cargo features that are off by default in that crate. Since issue #530, `fga-ffi` turns on `tract` for its device probes, so every `--workspace` command above, the Android lint run and the Android build compile `tract`; `ort` stays off in all of them unless `fga-ffi`'s `ort-probe` feature is asked for (issue #535, "ONNX Runtime on Android" below). Lint and test each backend on `fga-sensing` alone with (for `tract` this now repeats what the workspace commands do):

```bash
cargo clippy -p fga-sensing --all-targets --features tract -- -D warnings
cargo test -p fga-sensing --features tract
cargo clippy -p fga-sensing --all-targets --features ort -- -D warnings
cargo test -p fga-sensing --features ort
```

**What the product library links (design 0026 PR D).** `cargoNdkBuild` builds `fga-ffi` with its default features, which are none, and that build is the product library: the support-score engine (`score_engine`), the tract recogniser and the device probes that need nothing beyond them (`ping`, `panicProbe`, `tractProbe`, `cpuProbe`, the `ocr*` and `supportScoreRead` probes). The stage 1-0 crypto and TLS probes (`ringProbe`, `rustlsProbe`, `probes/crypto.rs`, `probes/tls.rs`, `probes/hex.rs`) and the crates only they need (`ring`, `rustls`, `rcgen` and what they pull in) are behind `fga-ffi`'s feature `crypto-probes`, off by default, so neither the beta, stable and rust APKs nor `THIRD_PARTY_NOTICES.txt` hold them. `fga-sensing` takes `tract-onnx` with `default-features = false`: its only default, `transformers`, registers the ONNX contrib operators `Attention`, `MultiHeadAttention` and `GroupQueryAttention` through `tract-transformers`, which the recogniser does not use (its attention blocks are plain `MatMul` and `Softmax`; tract applies a `tract-transformers` model transform only when one is asked for by name, and the backend asks for none). What is off, exactly: the ONNX operators `Attention`, `MultiHeadAttention` and `GroupQueryAttention` (`tract-onnx`'s `ops/nn`, behind `transformers`), the `tract-transformers` operator set itself (scaled dot-product attention, rotary embedding, KV caches, MoE and similar, for NNEF and for tract's own transforms) and its named model transforms (`detect_sdpa`, `transformers_detect_all` and the like). Everything else `tract-onnx` registers, standard ONNX `MatMul`, `Softmax`, `LayerNormalization`, `Gelu` and the rest, is unchanged. **A later model may need one of them back**: an ONNX export of a transformer that uses the contrib `Attention` or `MultiHeadAttention` node (a sentence-level Korean or Japanese recogniser could), or a model that is to be run through a `tract-transformers` transform. Then turn `transformers` back on (`features = ["transformers"]` on `tract-onnx` in `fga-sensing/Cargo.toml`), regenerate the notices and record the size again. A model that needs a missing operator does not read wrongly: it fails to load, with `Translating node #<n> "<name>" Unimplemented(Attention) ToTypedTranslator: Operator can not be made a TypedOp` (measured at PR D by adding `Attention` and `MultiHeadAttention` to the operator loop of `tests/score_engine_invalid_model.rs` for one run; the committed loop has `NoSuchOp`, which fails the same way). So **every new model gets a load-and-read test in its own unit**, on the real file, before anything is built on it; for the present model that guard is the env-gated `fga-sensing` test `tests/model.rs` (`fixed_samples_match_python` and the other cases load the model with `TractBackend::load_file` and `unwrap`, so a missing operator fails them at the load with the message above) and, through the product path, `fga-ffi`'s `tests/score_engine_model.rs`. Neither runs on CI, which has no model; run them locally with `FGA_OCR_MODEL` and `FGA_OCR_SAMPLES` after any change to tract's features. Lint and test the crypto probes with:

```bash
cargo clippy --workspace --all-targets --features fga-ffi/crypto-probes -- -D warnings
cargo test -p fga-ffi --features crypto-probes
cargo ndk -t armeabi-v7a -t arm64-v8a --platform 24 clippy --workspace --all-targets --features fga-ffi/crypto-probes -- -D warnings
```

On a device they run in a device-test build with `-Pfga.native=true -Pfga.native.crypto=true` (`run.py --native-crypto`, which implies `--native` and fails the run when a crypto probe was skipped); `-Pfga.native.crypto` alone stops the build. Because one `cargoNdkBuild` serves every variant, the switch is refused for every build type except `deviceTest` (the only one `run.py` builds): the `pre<Variant>Build` of any other variant depends on `refuseCryptoProbes`, which fails with a message, so a beta, stable or rust APK cannot be built with the probes. `apk_check.py beta` and `stable` also read the dynamic symbol table of each ABI's `libfga_ffi.so` and fail when it defines `NativeProbe_ringProbe` or `NativeProbe_rustlsProbe`: those libraries would ship `ring` without its notices. Without the feature the two `JNI` symbols do not exist, `NativeProbeTest` catches the `UnsatisfiedLinkError`, and the `nativeProbe` cases `ringProbe` and `rustlsProbe` (`"requires": "crypto-probes"` in the case file) are left out of a run that does not set `--native-crypto`: `run.py` removes a case whose `requires` names a flag the run did not set before it stages the case file, so the case is neither pushed nor run, and the suite summary and the console say `flag-gated cases left out: 2 (crypto-probes 2)` with the names. They are not counted as skips, passes or failures. With the flag a skipped probe still fails the run, and a case file without `requires` whose result reports one fails the run too; a `requires` value `run.py` does not know stops it before anything is pushed:

```bash
python tools/device-qa/run.py --serial "$serial" --build --native-crypto --suite nativeProbe
```

**The release profile (design 0026 PR D).** `[profile.release]` in `native/Cargo.toml` sets `lto = "fat"` and `codegen-units = 1` beside `panic = "unwind"`; `opt-level` stays at its default 3. It applies to every `--release` build: the cargo-ndk and Gradle builds of the library, the PC evaluation tools (`ocr_eval`, `support_score_eval`, `width_decode_eval`) and `cargo test --release` (the model tests above), whose first build therefore takes as long as a clean LTO build. Plain `cargo test` and `cargo clippy` use the dev profile and are not affected. The cost is build time, measured on the owner's PC (both ABIs, `cargo ndk ... build --release -p fga-ffi`): from a clean target 4 min 28 s without and 12 min 53 s with it; after a change to `fga-ffi` only 18.6 s and 49.8 s, to `fga-sensing` 20.3 s and 24.9 s; the PC evaluation tools from a clean target about 18 min. `panic` must stay `"unwind"` ([failure handling](../rust-native.md#boundaries-and-failure-handling)) and `opt-level` is not lowered for size; a change to either needs the accuracy and time measurement of [QA 4.18](../../qa/0025-stage-0-baseline.md) again.

`tract` is pure Rust. On the PC, `ort` has its build script download a prebuilt ONNX Runtime from `cdn.pyke.io` (checked against a hash in the crate) and link it statically, so it needs network access on the first build and compiles no C++ of ours; the download is cached under the user's cache folder (`%LOCALAPPDATA%\ort.pyke.io` on Windows, `~/.cache/ort.pyke.io` on Linux). On Windows the prebuilt runtime is the DirectML build, and the build also places `DirectML.dll` next to the binaries it produces (a link into that cache folder), which they load at start.

The model and the labelled samples are local only (see "Test data"), so the tests that run the real model need two environment variables and skip themselves, with one printed line, without them. They are how a change to preprocessing or decoding is checked against the Python result the model was chosen on:

```bash
export FGA_OCR_MODEL=/path/to/PP-OCRv6_rec_small.onnx   # example local model path
export FGA_OCR_SAMPLES=/path/to/samples                  # NNNN.png and index.json, under build/orchestration/rust/ocr/samples/
cargo test -p fga-sensing --features tract --test model -- --nocapture
```

The evaluation tool runs every sample and prints the agreement with Python, the +62 and +16 misses and false accepts, and the timings; it takes the backend, the model, the samples folder and an output file, plus an optional allowed character set. Use `--release`, since a debug build of tract is many times slower. In Git Bash, set `MSYS_NO_PATHCONV=1` for the allowed set, or the shell rewrites `+/...` into a Windows path:

```bash
cargo run --release -p fga-sensing --features tract --example ocr_eval -- \
    tract "$FGA_OCR_MODEL" "$FGA_OCR_SAMPLES" ../build/ocr-eval-tract.tsv --allowed "+/0123456789"
```

In the app, Gradle builds the library for the build types that carry the engine ([engine packaging](native-android.md#which-builds-carry-the-engine-design-0026-issue-650)) and, with `-Pfga.native=true`, for every variant, which the device-test builds use:

```bash
./gradlew -Pfga.native=true -PfgaDeviceTests=true :app:assembleDeviceTest :app:assembleDeviceTestAndroidTest
python tools/device-qa/run.py --serial "$serial" --build --native --suite nativeProbe
```

`cargoNdkBuild` runs the `cargo ndk` build above into `app/build/generated/rustJniLibs`, and only the variants that carry the engine get that folder as native libraries, with both pinned OCR models and the third-party notices as assets. For offline use, supply `-Pfga.ocr.model=<path>` and `-Pfga.ocr.model.kr=<kr-path>`, or `--ocr-model <path> --ocr-model-kr <kr-path>` with `run.py --build --native`. Otherwise Gradle uses a verified cache or downloads the missing models. A variant that does not carry the engine has no Rust task in its task graph and no Rust library in its APK, so `debug`, `ci` and `deviceTest` without the property build without the Rust tools. The `nativeProbe` device suite runs the probe tests in `app/src/androidTest`; on an APK built without the library they report themselves skipped and their results are logged under the logcat tag `FgaNativeProbe`. The skipped reason carries the loader's message and says "not packaged" only when the class loader could not find `libfga_ffi.so` itself; a library that is packaged but does not load (for example a missing or broken `libonnxruntime.so`) is reported as such.

The `ocrProbe` device suite (issue #530) runs the PP-OCRv6 recogniser through `libfga_ffi.so` with the `tract` backend on the labelled samples from "Test data". It reports agreement with the Python text, time per crop and process memory (`/proc/self/status` and Android PSS). The model and the samples are not committed, so they are pushed to these device paths first:

- `/sdcard/Download/fga-device-qa/ocr/PP-OCRv6_rec_small.onnx`
- `/sdcard/Download/fga-device-qa/ocr/samples/index.json` and `0000.png` to `0369.png`

`--local-fixtures` pushes every device path listed in the case file `docs/reference-images/cases/ocrProbe.json` (under `imports`) from the same relative path inside a local folder, so that folder must hold `ocr/PP-OCRv6_rec_small.onnx` and `ocr/samples/`. Keep it under `build/`:

```bash
mkdir -p build/ocr-device-fixtures/ocr
cp build/orchestration/rust/ocr/models/PP-OCRv6_rec_small.onnx build/ocr-device-fixtures/ocr/
cp -r build/orchestration/rust/ocr/samples build/ocr-device-fixtures/ocr/
python tools/device-qa/run.py --serial "$serial" --build --native --suite ocrProbe --local-fixtures build/ocr-device-fixtures
```

Without the library the suite reports itself skipped; with it, a missing model or sample fails the case and names the path. The model copy the suite makes in the app's cache folder is removed when the run ends; the pushed files under `/sdcard/Download/fga-device-qa/` stay.

`tract-recognise` and `ort-recognise` pass with all 370 texts equal to Python, `tract-recognise-allowed` and `ort-recognise-allowed` with at least 366, and `ort-recognise-1thread` with 370. These floors are the values measured on the three devices of #530 (tablet, MuMu, BlueStacks), which equal the PC's: a lower count is a regression to investigate, not a number to lower. The report and the `FgaOcrProbe` log line give the exact count. The tract cases load through `ocrLoadTract` at 320, the width the Python results were read at; `ocrLoad` plans the reader's width (see [reader width](native-readers.md#the-readers-width-and-row-trim)). The cases share one process, so the case file puts each engine's memory case before its other cases, and the tract cases before the ONNX Runtime ones. Results are logged under the logcat tag `FgaOcrProbe`.

### ONNX Runtime on Android (issue #535)

The `ocrProbe` suite also measures the recogniser with ONNX Runtime (`ort-memory`, `ort-recognise`, `ort-recognise-allowed` at ONNX Runtime's default thread count, and `ort-recognise-1thread` with one intra-op thread, the like-for-like comparison with tract, which runs on one thread). It needs a second Gradle property, off by default:

```bash
./gradlew -Pfga.native=true -Pfga.native.ort=true -PfgaDeviceTests=true :app:assembleDeviceTest :app:assembleDeviceTestAndroidTest
python tools/device-qa/run.py --serial "$serial" --build --native-ort --suite ocrProbe --local-fixtures build/ocr-device-fixtures
```

- `-Pfga.native.ort=true` is meaningful only with `-Pfga.native=true` (alone it stops the build). It turns on `fga-ffi`'s `ort-probe` feature, which adds `ocrLoadOrt`, `ocrReadOrt` and `ocrUnloadOrt` next to the tract functions. Without the property nothing changes: the same tasks, no extra dependency resolved, and the same `libfga_ffi.so`. With both properties, every variant that Gradle builds packages `libonnxruntime.so` and the ONNX Runtime build of `libfga_ffi.so` (`assembleCi` and `assembleBeta` too, as `-Pfga.native=true` alone does for `libfga_ffi.so`), so the properties are for device-test builds: the release builds set `-Pfga.native=true` (the stable APK) or nothing (the beta), and never `-Pfga.native.ort`. Without the feature those three functions do not exist; the suite catches `UnsatisfiedLinkError` and reports an ONNX Runtime case skipped (`"requires": "ort"`); the four ONNX Runtime cases of `ocrProbe` carry `"requires": "ort"` in the case file, so a run without `--native-ort` leaves them out and the tract cases still run.
- `--native-ort` implies `--native` and fails the run when an ONNX Runtime case was skipped; without it the four `"requires": "ort"` cases are left out of the run, not skipped.
- The runtime is Microsoft's `com.microsoft.onnxruntime:onnxruntime-android` AAR from Maven Central, version 1.31.0 (the minor that `ort` 2.0.0-rc.15 binds and the one the PC tests use): `https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.31.0/onnxruntime-android-1.31.0.aar`, SHA-256 `72683787a80d0608a3121b967d8e1239aef48286826661c953211626690540a7` (its SHA-1 equals Maven Central's published `.sha1`). Gradle resolves it into its own configuration only when the property is on, checks the SHA-256, and extracts only `jni/<abi>/libonnxruntime.so` into `app/build/onnxruntime/jniLibs/<abi>/`, so the AAR's Java classes, JNI library and manifest (an `INTERNET` permission and a telemetry provider) never reach the APK. It is never committed.
- Version and SHA-256 are pinned in three places that change together: `gradle/libs.versions.toml` (the version), `app/build.gradle.kts` (`extractOnnxRuntime`, the SHA-256) and `.github/workflows/native-ci.yml` (both, for the CI build that fetches the AAR itself). Each place carries a source marker to this section (`docs/agents/rust-native.md`).
- Linking: `ort-sys`'s documented way to use a supplied runtime is `ORT_LIB_PATH` (the folder that holds it) with `ORT_PREFER_DYNAMIC_LINK=1`; `libfga_ffi.so` then lists `libonnxruntime.so` as `NEEDED`, and Android loads it from the APK with `System.loadLibrary("fga_ffi")`. `ORT_LIB_PATH` is one folder per build, so Gradle runs one cargo-ndk build per ABI (`cargoNdkBuildOrtArm64V8a`, `cargoNdkBuildOrtArmeabiV7a`) in place of `cargoNdkBuild`. No `load-dynamic`, which would add the `libloading` crate.
- What the AAR's `libonnxruntime.so` is: ONNX Runtime 1.31.0, MIT licence (the POM), `minSdkVersion` 24 (its manifest; the ELF note says API 24, NDK r28), C++ runtime linked in (it needs only `libc`, `libm`, `libdl`, `liblog`, `libandroid`), all `LOAD` segments 16 KB aligned on arm64 and armeabi-v7a. ABIs in the AAR: arm64-v8a, armeabi-v7a, x86, x86_64; the app packages the first two. Size as packaged: 34,208,672 B (arm64-v8a), 24,181,976 B (armeabi-v7a).
- Execution providers: the probes register none, so ONNX Runtime uses its CPU provider. ONNX Runtime's mobile documentation says the Android package also supports NNAPI and XNNPACK; the binary exports `OrtSessionOptionsAppendExecutionProvider_Nnapi`. Neither is enabled here.
- The prebuilt runtime that `ort` itself downloads (`cdn.pyke.io`, listed in `ort-sys`'s `build/download/dist.tsv`) exists for `aarch64-linux-android` only (a static NNAPI build, which would also need `libc++_shared.so` linked), not for `armv7-linux-androideabi`, so the Android build does not use it.
- `ort` allows one ONNX Runtime environment per process, ever, so `OrtBackend` builds it on the first load and keeps it for the life of the process; a memory reading after `ocrUnloadOrt` still includes it.

Lint and build the feature for Android without Gradle: lint needs no runtime (`ORT_SKIP_DOWNLOAD=1` defers ort-sys's missing-library error to the link step), the build needs the extracted `libonnxruntime.so` of each ABI (`.github/workflows/native-ci.yml` does the same with the AAR from Maven Central):

```bash
ORT_SKIP_DOWNLOAD=1 cargo ndk -t armeabi-v7a -t arm64-v8a --platform 24 clippy --workspace --all-targets --features fga-ffi/ort-probe -- -D warnings
ORT_PREFER_DYNAMIC_LINK=1 ORT_LIB_PATH=../app/build/onnxruntime/jniLibs/arm64-v8a \
    cargo ndk -t arm64-v8a --platform 24 -o ../build/rustJniLibsOrt build --release -p fga-ffi --features ort-probe
```

On the PC, `cargo test --workspace --features fga-ffi/ort-probe` runs the ONNX Runtime probe tests with the prebuilt runtime that `ort` downloads, and with `FGA_OCR_MODEL` and `FGA_OCR_SAMPLES` set, `tests/ocr_ort_model.rs` reads the same 25 samples as Python at the default thread count and at one thread.

## Android build prerequisites

Set the tool paths for the current shell. Use the NDK version pinned in `native/ndk-version.txt`. Example for a Windows Bash shell with the default SDK location follows.

```bash
export PATH="$USERPROFILE/.cargo/bin:$PATH"
export ANDROID_NDK_HOME="$LOCALAPPDATA/Android/Sdk/ndk/28.2.13676358"   # the version in native/ndk-version.txt
export ANDROID_HOME="$LOCALAPPDATA/Android/Sdk"   # Gradle only, when there is no local.properties
```

On a Windows MSVC host, use the C++ build tools and the pinned Rust host toolchain. Confirm both Android targets, `cargo-ndk` and `cargo-deny` are present.

Rules:

- A PR that touches `native/` runs all of the above before its first push, plus the [full Kotlin unit test command](../development.md#build-and-test).
- A Kotlin-only change needs no Rust tools: `debug`, `ci` and `deviceTest` and the unit tests build without them, and `-Pfga.native=false` must always build every remaining build type except `rust` without them. The beta and stable APKs need them (design 0026, D-7).
- BlueStacks runs the ARM libraries through binary translation, and OpenCV once crashed on BlueStacks Air (macOS) with SIGILL (see the OpenCV entry in [`dependencies.md`](../dependencies.md)). A new crate that uses SIMD or assembly (crypto, inference) is run on BlueStacks and on a real phone before anything is built on top of it.
- `native/target/` is never committed.
- If a prerequisite is missing, report the exact failure instead of installing tools.
