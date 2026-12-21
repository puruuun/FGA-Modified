# tools/

Helper scripts for development. The device check is authoritative; the Python validators are development aids.

## Device reader QA (authoritative)

```bash
py -3 tools/device-qa/run.py --serial <serial> --build --native --suite support,bond,questItems
```

- Builds the isolated `deviceTest` APKs (`-PfgaDeviceTests=true`), installs them, runs the instrumentation on the device, and writes `build/device-qa/<timestamp>/summary-<suite>.md`, a combined `summary.md`, and `report-<suite>.json`.
- Pick an authorized device from the current listing as described in [devices and safety](../docs/agents/devices-and-safety.md). Replace `<serial>` with its serial. The runner requires Python 3, Android SDK platform-tools and the device-test APKs or the tools to build them.
- Without `--suite` the runner selects the original ten suites shown in `--help`. Use `--suite all` for every registered suite. Check the selected and missing suites in `summary.md` and inspect per-suite skips and cases excluded by optional flags.
- Use `--native` for engine coverage. A suite can include additional cases gated by an optional backend or probe flag.
- For an alternate case file pass a single matching suite, for example `--suite nativeProbe --cases docs/reference-images/cases/captureProbe.json`.
- `--local-fixtures DIR` (optional) pushes device-only images before each suite: every case, piece or import path under the device QA root that exists as `DIR/<path relative to that root>` is pushed to the device, and `local fixtures: pushed N, missing M` is printed per suite. The folder stays local (for example under the gitignored `build/`) and is never committed.
- The script uses one adb binary for the whole run and prints its path. Do not mix the SDK adb and `HD-Adb.exe` in one session: they kill each other's server.

## Python validators (development aids)

The following scripts read Python-side labels and run on the PC with OpenCV. The labels they use now live in `docs/reference-images/cases/` and are checked on the device.

- `verify_support_append_images.py`
- `verify_quest_item_images.py`, `verify_imported_ce_images.py`

`verify_support_score_images.py`, `verify_support_grand_score_images.py`, `validate_support_scores.py`, `verify_support_np_images.py` and `validate_support_np.py` were removed when the support score and the NP level became engine-only (issue #811 step 4): they read the Tesseract profiles out of `SupportScoreReader.kt` and `SupportNpLevelReader.kt`, and their labels live on in `docs/reference-images/cases/`.

`verify_bond_images.py` and its labels `bond-image-cases.json` were removed when the bond screen became engine-only (issue #811 step 3b): the script read the Tesseract profiles out of `BondReader.kt`, and its labels live on in `docs/reference-images/cases/bond.json` (design 0004, D-7).

## Template tools

Use the [screenshot cropper](templates/extract-template-asset/README.md) first. The [APK fallback](templates/apk-template-asset/README.md) keeps its type-specific acceptance rules. Both tools work from a plain checkout without an AI plugin. Keep working images and measurement outputs under `build/`.

[FP template recipes](device-qa/extract_fp_templates.py) use Pillow and 1280×720 KR game images. The original captures were 1988×1140 with a 48-pixel title bar, 52-pixel toolbar and 3-pixel bottom strip. The source crop was (0,48)–(1936,1137), resized with Lanczos. The recipe doubles matching coordinates to obtain the script search region. Inspect `build/fp-template-review/*/*verify.png` before accepting any output. This tool writes app templates and the regression manifest.
