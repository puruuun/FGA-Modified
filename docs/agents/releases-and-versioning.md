# Releases, Versioning, and Beta-First QA

All version numbers live exclusively in [`version.properties`](../../version.properties) at the
repository root. Gradle validates the version fields when configuring the app.

## Semantic Versioning (`X.Y.Z`)

Choose the next target version (`X.Y.Z`) according to the scope of the change:

- **Patch bump (`X.Y.(Z+1)`, e.g. `1.6.4` → `1.6.5`)**:
  - Refinements or improvements to existing features
  - Bug fixes
  - Built-in asset curation or translation updates
  - Upstream FGA syncs (`sync/upstream-v<code>`)
- **Minor bump (`X.(Y+1).0`, e.g. `1.6.x` → `1.7.0`)**:
  - New user-facing features or automation modes
- **Major bump (`(X+1).0.0`)**:
  - Reserved for incompatible architectural rewrites or explicit owner direction.

## Version codes

- Increment `stable.versionCode` by **1** when publishing a stable release.
- Increment `beta.versionCode` by **1** from the latest `main` each time the beta name advances.
  Keep it unchanged for rebuilds of the same beta and for stable promotion. The two channels
  have separate package IDs and independent counters.
- For example, after `1.8.7-beta.3` (`1008703`), the next beta gets `1008704` whether it is
  `1.8.8-beta.1` or `1.9.0-beta.1`. Never derive the code from the version name.
- Gradle checks the name format and positive beta code. Main CI compares the proposed result
  with the base of a PR to `main`. To run that comparison locally from the repository root,
  use `git show origin/main:version.properties | python tools/ci/beta_version.py`.

## Beta-First Development & Device Testing Workflow

Every feature or code change follows a **beta-first** workflow before a stable GitHub Release is
published (unless the owner explicitly requests an immediate stable release):

1. **Bump `beta.*` only during development**:
   - Determine the target version `X.Y.Z` using the Semantic Versioning rules above.
   - In `version.properties`, set `beta.versionName=X.Y.Z-beta.1` (or increment `-beta.N` if a
     beta for `X.Y.Z` already exists) and increment `beta.versionCode` once.
   - Leave `stable.versionName` and `stable.versionCode` untouched at the last published stable
     release until beta verification is complete.
2. **Merge to `main` via PR and verify `Main CI`**:
   - Run `./gradlew :app:testCiUnitTest :prefs:testCiUnitTest :scripts:test :libautomata:test`
     locally, open the PR, and fast-forward merge to `main` once `Main CI` passes.
3. **Build and install the Beta APK for device testing**:
   - The beta and stable APKs carry the Rust support-score reader (design 0026: `libfga_ffi.so`
     for both ABIs, the OCR model, the third-party notices), so the build PC needs, besides the
     Android SDK and JDK 21: the Rust toolchain that `native/rust-toolchain.toml` pins (rustup
     installs it on first use, with both Android targets), `cargo-ndk` (CI uses 4.1.2), and the
     Android NDK that `native/ndk-version.txt` names (set `ANDROID_NDK_HOME` to it, or keep it
     under the SDK's `ndk/`), plus the model: `-Pfga.ocr.model=<path to PP-OCRv6_rec_small.onnx>`,
     or network access once (Gradle downloads the pinned URL, checks size and SHA-256 and keeps a
     copy under `~/.gradle/caches/fga-ocr-model/`). The shell setup is in
     [`rust-native.md`](rust-native.md) ("On the owner's PC"). A missing tool stops the build at
     `checkRustTools` with its name; it never builds an APK without the engine.
   - From `main`, build the beta APK (the beta build type carries the engine by default):
     ```bash
     ./gradlew :app:assembleBeta -Pfga.ocr.model=build/orchestration/rust/ocr/models/PP-OCRv6_rec_small.onnx -Pfga.ocr.model.kr=build/orchestration/rust/ocr/models/korean_PP-OCRv5_rec_mobile.onnx
     ```
     The build checks its own APK before the signing step re-signs it (`checkEngineApkBeta`,
     `checkRustKeepRulesBeta`).
   - Stage `app/build/outputs/apk/beta/app-beta.apk` (package
     `io.github.fate_grand_automata.beta`, app name `FGA Beta`) as
     `build/release-assets/FGA-beta-<beta.versionName>-arm.apk`. No `.sha256` file is made (owner, 2026-10-30).
     Staging is manual: no script in the repository copies or names the release APKs.
   - **Mandatory: check the staged file** before it is installed, handed to the owner or uploaded:
     ```bash
     py -3 -I tools/ci/apk_check.py beta build/release-assets/FGA-beta-<beta.versionName>-arm.apk
     ```
     Mode `beta` needs the engine and the support score scan, which the beta offers in its
     launcher (design 0026 PR C; [`rust-native.md`](rust-native.md), "Support score scan").
     If it fails, **stop**: delete the staged file, do not install or hand it out, and report the
     output. The signing happens inside the Gradle build (the `signBetaRotated` finalizer), so the
     check runs on the signed file, the exact one that is shipped.
   - **Keep the engine libraries** before the build folder is removed (see "Kept engine libraries" below).
   - **Emergency build without the engine** (the risk table of design 0026; only on the planner's
     decision): build with `-Pfga.native=false`, check the staged file with `apk_check.py absent`
     instead, and say in the release note or the hand-over that this build has no Rust reader. It
     has no support score scan either: the scan needs the engine, so that build leaves it out.
   - Install onto an app player that `adb devices -l` lists (`adb -s <serial> install -r ...`; see
     `devices-and-safety.md`) and/or provide the APK path to the owner for tablet testing.
   - Do **not** publish beta APKs to GitHub Releases unless the owner explicitly asks.
4. **Wait for owner verification before promoting to Stable**:
   - Only after the owner confirms the beta build (or explicitly asks to cut the stable release)
     should you promote `stable.versionName` and `stable.versionCode`.

**The Rust test APK is not a release.** The `rust` build type (package
`io.github.fate_grand_automata.rust`, app name `FGA Rust`, version name
`<beta.versionName>-rust.<N>` with the beta's version code) is an owner-only test build of the
Rust engine (issue #568). It is built with the command in
[`rust-native.md`](rust-native.md) ("Rust test APK"); it is never published, never attached to a
GitHub Release, and never changes `version.properties`.

## Promoting to a Stable Release

When promoting to stable `X.Y.Z`:

1. Update `version.properties`: set `stable.versionName=X.Y.Z` and increment `stable.versionCode`
   by 1 (keeping `beta.versionName=X.Y.Z-beta.N` and `beta.versionCode` aligned with `X.Y.Z`).
2. Add `wiki/releases/<version>-KR.md`. Then bring all three READMEs up to this stable release; this is the only time they change.
   - **Feature tables** in `README.md` (Korean), `README.en.md` (English), and `README.ja.md` (Japanese), kept 1:1. Take the rows from the release notes and from `git diff v<last-stable>..HEAD -- wiki/scripts`.
   - **Korean latest-release line:** `**정규판 <version>** — ... [변경 사항](wiki/releases/<version>-KR.md).`
   - **English release-notes link:** `- [Release notes (Korean)](wiki/releases/<version>-KR.md)`.
   - **Japanese latest-release line:** `**正式版 <version>** — ... [変更内容（韓国語）](wiki/releases/<version>-KR.md).`
   - **Upstream base line** ("수정 기준: 공식 FGA v<code>" and its English and Japanese forms, with the commit link): set it to the newest upstream version in the sync log of [`upstream-sync.md`](upstream-sync.md) that this stable tag contains.

   Publishing the non-prerelease GitHub Release in step 6 rebuilds the user manual from that tag automatically. Check that the `Publish manual site` run succeeded.
3. Deliver via PR (`release/<version>`), wait for `Main CI` to pass, and fast-forward merge into
   `main`.
4. Build the stable APK. It is the `ci` build type, which carries the Rust engine only with
   `-Pfga.native=true` (without it, `ci` is what Main CI builds and has no engine; design 0026,
   D-6). The build PC needs what the beta needs (step 3 of the beta workflow above):
   ```bash
   ./gradlew :app:assembleCi -Pfga.native=true -Pfga.ocr.model=build/orchestration/rust/ocr/models/PP-OCRv6_rec_small.onnx -Pfga.ocr.model.kr=build/orchestration/rust/ocr/models/korean_PP-OCRv5_rec_mobile.onnx
   ```
   The build checks its own APK before `signCiRotated` re-signs it (`checkEngineApkCi`,
   `checkRustKeepRulesCi`). Forgetting `-Pfga.native=true` builds a stable APK without the
   engine and nothing in the build stops it, so the next step is the guard.
5. Stage `app/build/outputs/apk/ci/app-ci.apk` as `build/release-assets/FGA-mod-<version>-arm.apk`
   (by hand: no script in the repository stages or names it; no `.sha256` file, GitHub shows each
   asset's SHA-256), then, **mandatory, before anything else is done with it**:
   ```bash
   py -3 -I tools/ci/apk_check.py stable build/release-assets/FGA-mod-<version>-arm.apk
   ```
   Mode `stable` needs the engine and fails when the APK contains the support score scan (its
   string resources or its code; design 0026 PR C): the scan is in the beta only, never in a
   stable release. If it fails, **stop**: delete the staged file, do not install, attach or
   publish it, rebuild (with `-Pfga.native=true` for a missing engine; from the `ci` build type
   for a scan) and report. The check runs on the signed file, the exact one that is
   uploaded. CI's `engine-apk` job builds this form too (debug-signed) and runs the same
   `apk_check.py stable` for every code change ([`rust-native.md`](rust-native.md), "CI"), so a
   build change that puts the scan into it shows before the release; a missing
   `-Pfga.native=true` on the release PC and the re-signed file are still caught only here.
   - **Emergency stable without the engine** (only on the planner's decision): build
     `./gradlew :app:assembleCi` without the property, check the staged file with
     `apk_check.py absent`, and say in the release note (`wiki/releases/<version>-KR.md` and the
     GitHub Release text) that this release has no Rust reader.
6. Keep the engine libraries (see "Kept engine libraries" below). Verify with `apksigner` / `aapt2`, install onto BlueStacks, record
   `docs/releases/<version>-validation.md` (with the `apk_check.py` output), and publish the
   GitHub Release `v<version>`.

## Kept engine libraries

Every beta and stable build keeps the engine library as it was before the build stripped it ([`rust-native.md`](rust-native.md), "Crash reports"). Without it, a native crash trace from a user's device cannot be read.

1. Before the build folder is removed, copy `app/build/generated/rustJniLibs/<abi>/libfga_ffi.so` for `arm64-v8a` and `armeabi-v7a` to `build/release-assets/native-symbols/<versionCode>/<abi>/`. This is the default path, with `fga.native.ort` off.
2. Check that the kept file belongs to the APK, using the NDK's `toolchains/llvm/prebuilt/<host>/bin`:
   - `llvm-strip --strip-unneeded` of the kept file has the same SHA-256 as `lib/<abi>/libfga_ffi.so` in the APK. The library carries no GNU build-id, so this byte match is the check.
   - `llvm-nm` lists symbols in the kept file, not zero.
3. Record both results, per ABI, in the validation record.

The files stay local, like the APKs, and are not attached to a GitHub Release.

## Release signing

Stable (`assembleCi`) and beta (`assembleBeta`) APKs are signed locally with the owner's private key
through APK Signature Scheme v3 key rotation (issue #128). There are no release workflows; GitHub
Actions never sees the key.

- **Key and config (paths only):** the keystore and `signing.properties` live outside the repo, in
  `%USERPROFILE%\.fga-signing\`. Agents never read that folder. `FGA_SIGNING_PROPERTIES` points at
  another properties file if needed. Keys: `storeFile`, `storePassword`, `keyAlias`, `keyPassword`.
  `*.jks` and `signing.properties` are ignored by the repo and must never be committed.
- **Lineage:** `app/signing/fga-lineage.bin` (public certificates only, committed) links the public
  debug key `fgadebug` to the owner key; see `app/signing/README.md`. The APK is signed with
  `--rotation-min-sdk-version 28`, so v3 carries the rotated key from Android 9 on.
- **Build:** `./gradlew :app:assembleBeta` / `:app:assembleCi -Pfga.native=true` build the APK (debug-signed by AGP),
  then the finalizer task `signBetaRotated` / `signCiRotated` re-signs it in place at
  `app/build/outputs/apk/<type>/app-<type>.apk`. A missing properties file, keystore or lineage
  fails the build with the missing path; it never falls back to the debug key silently.
- **Debug-only signing:** `CI=true` (GitHub Actions) or `-PfgaDebugSigning=true` leaves the APK
  signed with `fgadebug` only and logs a note. `debug` and `deviceTest` (device QA) always use
  `fgadebug`. Unit tests and other tasks need no key.
- **Verify:**
  ```bash
  apksigner verify -v --print-certs --print-certs-pem app/build/outputs/apk/beta/app-beta.apk
  apksigner verify -v --max-sdk-version 27 --print-certs app/build/outputs/apk/beta/app-beta.apk
  apksigner lineage --in app/build/outputs/apk/beta/app-beta.apk --print-certs
  ```
  Expected: v2 and v3 verified, v1 not (minSdk 24); the v3 signer is the new key; the v2 signer
  (shown with `--max-sdk-version 27`) is `fgadebug`; the lineage lists two certificates. Also run
  `zipalign -c -P 16 -v 4`.
- **Debug-signed artifacts:** PR Build and `Main CI` APKs are debug-signed, so they do not install
  over a rotated app. Install them separately or uninstall first.
- **Protection:** Android 7-8 do not read v3 and keep accepting the old (public) key, so they get no
  protection. Android 9+ trust the rotated key after the update and reject the debug key.
- **Key loss:** no further updates are possible; users must uninstall and reinstall a newly keyed
  app (settings are lost).
- **Key leak:** rotate again at once to a new key, extending the lineage, and publish an update.
