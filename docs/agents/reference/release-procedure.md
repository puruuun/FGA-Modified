# Beta, stable, signing and symbol procedures

Use Bash from the repository root with `python` pointing to the installed Python 3 interpreter.
The checks derive the expected name from the checked-out `version.properties`. Stage the signed
artifact for that same commit at the exact path shown. Keep `apk` set to that file for subsequent
checks. If you open a new shell, repeat the path assignment first.

## Beta-First Development & Device Testing Workflow

Merge verified development PRs into `main`. Prepare a private beta on request.
The owner performs live testing and decides when to promote to stable.

1. **Review changes since the previous beta and bump only `beta.*`**
   - Determine the target version `X.Y.Z` using the [versioning rules](../releases-and-versioning.md).
   - In `version.properties`, set `beta.versionName=X.Y.Z-beta.1` (or increment `-beta.N` if a
     beta for `X.Y.Z` already exists) and increment `beta.versionCode` once.
   - Leave `stable.versionName` and `stable.versionCode` untouched at the last published stable
     release until beta verification is complete.
2. **Verify the PR and merge to `main`**
   - Check the [selected plan](android-build.md#main-ci-plans) and applicable PR results. Reuse
     existing evidence for unchanged features. A verified beta bump alone needs no local unit
     suite and produces no CI APK.
3. **Build the private beta and verify the staged APK**
   - The beta and stable APKs carry the Rust support-score reader (design 0026: `libfga_ffi.so`
     for both ABIs, both OCR models and third-party notices). Check the Android SDK, JDK 21,
     the Rust toolchain pinned in `native/rust-toolchain.toml` with both Android targets,
     `cargo-ndk` (CI uses 4.1.2) and the
     Android NDK that `native/ndk-version.txt` names (set `ANDROID_NDK_HOME` to it, or keep it
     under the SDK's `ndk/`). For a fully local build supply both `-Pfga.ocr.model=<path to PP-OCRv6_rec_small.onnx>`
     and `-Pfga.ocr.model.kr=<path to korean_PP-OCRv5_rec_mobile.onnx>`. Otherwise Gradle uses
     verified files in `~/.gradle/caches/fga-ocr-model/` or downloads missing models from the pinned
     URLs and checks each file's size and SHA-256. The shell setup is in
     [`rust-native.md`](../rust-native.md) and the [build requirements](native-build.md). A missing tool stops the build at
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
     version=$(sed -n 's/^beta\.versionName=//p' version.properties | tr -d '\r')
     test -n "$version" || exit 1
     apk="build/release-assets/FGA-beta-$version-arm.apk"
     python -I tools/ci/apk_check.py beta "$apk" || exit 1
     ```
     Mode `beta` needs the engine and the support score scan, which the beta offers in its
     launcher (design 0026 PR C; [score scan](native-android.md)).
     If it fails, **stop**: delete the staged file, do not install or hand it out, and report the
     output. The signing happens inside the Gradle build (the `signBetaRotated` finalizer), so the
     check runs on the signed file, the exact one that is shipped.
   - **Keep the engine libraries** before the build folder is removed (see "Kept engine libraries" below).
   - **Emergency build without the engine** (the risk table of design 0026; only on the planner's
     decision) requires a separate command, `./gradlew :app:assembleBeta '-Pfga.native=false'`.
     Omit both `-Pfga.ocr.model` and `-Pfga.ocr.model.kr` overrides. Set `apk` as above and replace the beta check with
     `python -I tools/ci/apk_check.py absent "$apk" || exit 1`. State in the release
     note or handover that this build omits the Rust reader and support score scan.
   - Provide the signed APK and test scenarios to the owner. Install only for assigned work under
     [device safety](../devices-and-safety.md). Skip routine replay, including after upstream syncs.
   - Publish a beta on GitHub only on a separate explicit request.
4. **Wait for explicit owner approval before stable promotion**

**The Rust test APK is not a release.** The `rust` build type (package
`io.github.fate_grand_automata.rust`, app name `FGA Rust`, version name
`<beta.versionName>-rust.<N>` with the beta's version code) is an owner-only test build of the
Rust engine (issue #568). It is built with the command in
[Rust test APK](native-android.md); it is never published, never attached to a
GitHub Release, and never changes `version.properties`.

## Promoting to a Stable Release

After explicit owner approval and full recorded-frame QA, when promoting to stable `X.Y.Z`:

1. Update `version.properties`: set `stable.versionName=X.Y.Z` and increment `stable.versionCode`
   by 1. Leave the tested `beta.versionName` and `beta.versionCode` unchanged.
2. Add `wiki/releases/<version>-KR.md`. Then bring all three READMEs up to this stable release; this is the only time they change.
   - Update the three localized feature tables linked from the READMEs as described in the [manual guide](../docs-site.md).
   - **Korean latest-release line:** `**정규판 <version>** — ... [변경 사항](wiki/releases/<version>-KR.md).`
   - **English release-notes link:** `- [Release notes (Korean)](wiki/releases/<version>-KR.md)`.
   - **Japanese latest-release line:** `**正式版 <version>** — ... [変更内容（韓国語）](wiki/releases/<version>-KR.md).`
   - Below the stable release summary or release notes link in each README, link `FGA v<code>` to the latest upstream commit listed in the [sync log](../upstream-sync.md) for that stable tag.

   Publishing the non-prerelease GitHub Release in step 6 rebuilds the user manual from that tag automatically. Check that the `Publish manual site` run succeeded.
3. Deliver via PR (`release/<version>`). Require the [full Main CI plan](android-build.md#main-ci-plans)
   on the exact release commit and all applicable PR checks before fast-forwarding `main`.
   Record the run. Recheck before building if the commit changes.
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
   version=$(sed -n 's/^stable\.versionName=//p' version.properties | tr -d '\r')
   test -n "$version" || exit 1
   apk="build/release-assets/FGA-mod-$version-arm.apk"
   python -I tools/ci/apk_check.py stable "$apk" || exit 1
   ```
   Mode `stable` needs the engine and fails when the APK contains the support score scan (its
   string resources or its code; design 0026 PR C): the scan is in the beta only, never in a
   stable release. If it fails, **stop**: delete the staged file, do not install, attach or
   publish it, rebuild (with `-Pfga.native=true` for a missing engine; from the `ci` build type
   for a scan) and report. The check runs on the signed file, the exact one that is
   uploaded. CI's `engine-apk` job builds this form too (debug-signed) and runs the same
   `apk_check.py stable` on `app` and `full` runs ([native CI](native-android.md#native-ci)), so a
   build change that puts the scan into it shows before the release; a missing
   `-Pfga.native=true` on the release PC and the re-signed file are still caught only here.
   - **Emergency stable without the engine** (only on the planner's decision): build
     `./gradlew :app:assembleCi` without native or model overrides. Set `apk` as above and replace the stable check with
     `python -I tools/ci/apk_check.py absent "$apk" || exit 1`. State in the release note (`wiki/releases/<version>-KR.md` and the
     GitHub Release text) that this release has no Rust reader.
6. Keep the engine libraries (see "Kept engine libraries" below). Verify with `apksigner` / `aapt2`, install onto BlueStacks, record
   `docs/releases/<version>-validation.md` (with the `apk_check.py` output), and publish the
   GitHub Release `v<version>` with [generated notes](#github-release-notes).

## GitHub release notes

Check the [PR labels](../development.md#delivery) before release. [GitHub's configuration](../../../.github/release.yml) excludes `skip-changelog` and groups the remaining PRs under Changes. Use the previous **stable** tag as the start, even if a beta tag is newer.

For a new stable release, set `previous` to that tag and `sha` to the verified commit. With `version` and `apk` from step 5, create the draft in the fork.

```bash
gh release create "v$version" --repo puruuun/FGA-Modified --target "$sha" --draft \
  --title "FGA(mod) $version" --generate-notes --notes-start-tag "$previous" "$apk"
```

Review the generated list, contributor credits, comparison range and signed asset before publishing. If labels need correction, regenerate with GitHub's Generate release notes action. Preserve any mandatory warning from step 5. The KR, EN and JA manual pages and the validation record remain separate.

## Kept engine libraries

Every beta and stable build keeps the engine library as it was before the build stripped it ([`rust-native.md`](../rust-native.md), "Crash reports"). Without it, a native crash trace from a user's device cannot be read.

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
- **Verify the staged file** using the same `apk` value as the beta or stable check.
  ```bash
  apksigner verify -v --print-certs --print-certs-pem "$apk"
  apksigner verify -v --max-sdk-version 27 --print-certs "$apk"
  apksigner lineage --in "$apk" --print-certs
  ```
  Expected: v2 and v3 verified, v1 not (minSdk 24); the v3 signer is the new key; the v2 signer
  (shown with `--max-sdk-version 27`) is `fgadebug`; the lineage lists two certificates. Also run
  `zipalign -c -P 16 -v 4 "$apk"` on the final signed file.
- **Debug-signed artifacts:** PR Build and `Main CI` APKs are debug-signed, so they do not install
  over a rotated app. Install them separately or uninstall first.
- **Protection:** Android 7-8 do not read v3 and keep accepting the old (public) key, so they get no
  protection. Android 9+ trust the rotated key after the update and reject the debug key.
- **Key loss:** no further updates are possible; users must uninstall and reinstall a newly keyed
  app (settings are lost).
- **Key leak:** rotate again at once to a new key, extending the lineage, and publish an update.
