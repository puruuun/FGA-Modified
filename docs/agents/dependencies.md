# Android builds and dependencies

Read for version catalog, Gradle, SDK, runtime dependency, build CI or notice changes.

## Settings and upgrade order

- Read versions from `gradle/libs.versions.toml`, wrapper, module settings and CI. Declare dependencies through the catalog. Keep fork-specific entries.
- Current toolchain is JDK 21, production bytecode targets Java 11 and `scripts` JUnit 6 tests target 17. Align Java and Kotlin test targets. Avoid an extra daemon JVM pin.
- AGP 9 compiles Kotlin in Android modules. Avoid duplicate plugins. Preserve `compileSdk` 37.1, `targetSdk` 36 and `minSdk` 24 until their respective changes are approved. Assess `targetSdk` and `minSdk` changes separately.
- Resolve AGP and compile SDK requirements first and align the wrapper. Check Kotlin, KSP, Compose compiler and Hilt compatibility, then AndroidX and Compose BOM. Limit updates to the affected chain.
- Inspect `checkAarMetadata` and `dependencyInsight` for direct and transitive requirements. Do not relax lint baselines or checks to get a pass.

## Additional checks by impact

- Reconcile runtime dependencies, transitive and bundled components, and original notices with the shipped artifacts. Align `tools/ci/android_notices_manifest.json` and `app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt`. Run `tools/ci/android_notices.py check`.
- Android and JVM test OpenCV differ in version and environment. On upgrades check bundled libraries and notices, both ARM ABIs, ARM64 16 KB alignment, device compatibility and recognition results.
- For `kotlinx-serialization-json` check `CaptureCorpusTest` and the corresponding Rust corpus. Follow `rust-native.md` for native build and notice changes.
- Verify CI covers the full unit suite, affected builds, Android lint and formatting. Run missing checks locally. Both Android modules enable `abortOnError`.
- Use `tools/ci/ci_gate.py` and the relevant workflows for scope. `docs/reference-images/` and `LICENSE` count as code. For `rust` targets include both the direct change and the net migration diff from `origin/main`.

## Before a version change

Check the [catalog](../../gradle/libs.versions.toml), [wrapper](../../gradle/wrapper/gradle-wrapper.properties), module build files and CI together. Follow the [detailed compatibility notes and upgrade order](reference/android-build.md). That reference includes OpenCV measurements, notice sources, lint baselines and dependency-specific regression checks. Apply the [native guide](rust-native.md) for Rust or binding changes.
