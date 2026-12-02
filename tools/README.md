# tools/

Helper scripts for development. The device check is authoritative; the Python validators are development aids.

## Device reader QA (authoritative)

```bash
py -3 tools/device-qa/run.py --build --suite support,bond,questItems
```

- Builds the isolated `deviceTest` APKs (`-PfgaDeviceTests=true`), installs them, runs the instrumentation on the device, and writes `build/device-qa/<timestamp>/summary-<suite>.md`, a combined `summary.md`, and `report-<suite>.json`.
- Suites: `support` (screens and crops of score, NP and skill), `bond` (result and level-up frames), `questItems` (Teapot and Storm Pod buttons and dialogs). Each case reads `docs/reference-images/cases/<suite>.json`.
- Run one suite with `--suite bond` or one case file with `--cases <repo-relative path>`.
- Needs Python 3 (use `py -3`; `python` may resolve to the Windows Store stub), the Android SDK platform-tools, and BlueStacks with ADB enabled.
- `--local-fixtures DIR` (optional) pushes device-only images before each suite: every case, piece or import path under the device QA root that exists as `DIR/<path relative to that root>` is pushed to the device, and `local fixtures: pushed N, missing M` is printed per suite. The folder stays local (for example under the gitignored `build/`) and is never committed.
- `--serial` defaults to `127.0.0.1:5555`. Pass `--serial` if your instance uses another port.
- The script uses one adb binary for the whole run and prints its path. Do not mix the SDK adb and `HD-Adb.exe` in one session: they kill each other's server.

## Python validators (development aids)

The following scripts read Python-side labels and run on the PC with OpenCV/Tesseract. The labels they use now live in `docs/reference-images/cases/` and are checked on the device.

- `verify_support_append_images.py`
- `verify_quest_item_images.py`, `verify_imported_ce_images.py`

`verify_support_score_images.py`, `verify_support_grand_score_images.py`, `validate_support_scores.py`, `verify_support_np_images.py` and `validate_support_np.py` were removed when the support score and the NP level became engine-only and the scan tool was deleted (issue #811 step 4): they read the Tesseract profiles out of `SupportScoreReader.kt` and `SupportNpLevelReader.kt`, and their labels live on in `docs/reference-images/cases/`.

`verify_bond_images.py` and its labels `bond-image-cases.json` were removed when the bond screen became engine-only (issue #811 step 3b): the script read the Tesseract profiles out of `BondReader.kt`, and its labels live on in `docs/reference-images/cases/bond.json` (design 0004, D-7).
