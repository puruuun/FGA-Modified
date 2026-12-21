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

## Beta checks

- Update only `beta.*` during development. Include a planned beta in the feature PR when the version is known. For a later version-only PR verify the `version` [CI plan](reference/android-build.md#main-ci-plans). Keep stable promotion separate. Check the final artifact metadata including overrides.
- After PR and CI, build `:app:assembleBeta` from checked `main`. Follow the [full procedure](reference/release-procedure.md) for engine prerequisites, signs of incorrect packaging, signing, notes and delivery. Never use the private `rust` test APK as a release.
- Verify the exact signed beta before an assigned install. Follow [device safety and coverage](devices-and-safety.md). Record replay, the owner's live results and gaps separately. Publish a beta only on explicit request.

## Stable promotion

- Confirm explicit owner approval and full device QA before stable promotion. Set `stable.versionName` and increment `stable.versionCode` by one from the last stable.
- Require a passing `full` [Main CI run](reference/android-build.md#main-ci-plans) for the exact release commit. Record its link. A newer commit requires fresh verification.
- Follow the [manual guide](docs-site.md) for release notes and the three READMEs. Build `:app:assembleCi -Pfga.native=true` from `main` after promotion PR and CI.
- Record the artifact and install result in `docs/releases/<version>-validation.md`. Match the tag to the tested commit and verify `v<version>` publication and Pages.

## Final checks before installation, handoff or publication

- Follow the [staged APK checks](reference/release-procedure.md) on the exact signed file to be handed out. `beta` requires engine and score scan. `stable` requires engine and forbids the scan.
- For an emergency build without the engine require the planner's explicit decision, verify `absent` and disclose missing features. Remove failed files from distribution and record why.
- Verify signing and lineage with `apksigner`, package and version with `aapt2`, alignment with `zipalign`. Never distribute debug-signed CI copies. See the [signing procedure](reference/release-procedure.md#release-signing).
- Before cleanup keep unstripped `libfga_ffi.so` locally by version code for both ARM ABIs if shipping the engine. Compare a stripped copy's SHA-256 with the packaged file and check original symbols with `llvm-nm`. See [symbol retention](reference/release-procedure.md#kept-engine-libraries).
- Link SHA-256, version, commit, target device and evidence. Repeat checks on any replacement build. Keep signing material and unstripped symbols private.
