"""Run the on-device reader fixtures on a BlueStacks (or other) instance.

Development aid. The authoritative check is `tools/device-qa/run.py`.

Usage:
    py -3 tools/device-qa/run.py [--build] [--native] [--native-ort] [--native-threads] [--native-crypto] [--ocr-model PATH] [--ocr-model-kr PATH] [--serial 127.0.0.1:5555] [--suite support] [--cases FILE]

Python only moves files and calls adb/gradle. Reader logic stays in the app's androidTest code.
"""

import argparse
import datetime
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
DEVICE_ROOT = "/sdcard/Download/fga-device-qa"
RUNNER_CLASS = "io.github.fate_grand_automata.qa.SupportDeviceTestRunner"
SAFE_DEVICE_PATH = re.compile(r"^[A-Za-z0-9._/-]+$")
MAX_REPORT_BYTES = 256 * 1024
DEFAULT_SERIAL = "127.0.0.1:5555"
# Legacy device-side case file used until docs/reference-images/cases/<suite>.json exists (0002 stage 2).
LEGACY_DEVICE_CASES = {"support": f"{DEVICE_ROOT}/cases-final.json"}
KNOWN_SUITES = {"support", "bond", "questItems", "noblePhantasm", "fpSell", "skillLevel", "weeklyRoute", "rankUp", "supportLayout", "skillLevelPanel", "ceEnhance", "hakunoShuffle", "cardSwap", "npType", "npSqueeze", "giftBox", "nativeProbe", "ocrProbe"}
APK_GLOBS = {
    "app": "app/build/outputs/apk/deviceTest/*.apk",
    "test": "app/build/outputs/apk/androidTest/deviceTest/*.apk",
}


def find_adb() -> str:
    """Use exactly one adb for the whole run. Mixing versions makes them kill each other's server."""
    candidates = []
    sdk = os.environ.get("ANDROID_HOME") or os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")
    candidates.append(os.path.join(sdk, "platform-tools", "adb.exe"))
    found = shutil.which("adb")
    if found:
        candidates.append(found)
    candidates.append(r"C:\Program Files\BlueStacks_nxt\HD-Adb.exe")
    for path in candidates:
        if os.path.isfile(path):
            return path
    sys.exit("adb not found. Install Android platform-tools or set ANDROID_HOME.")


def run(cmd, **kwargs) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", **kwargs)


# Issue #703: while the PC is busy an adb client sometimes times out before it reaches the adb server,
# although the server process is alive. These messages mean the call never reached the server.
SERVER_UNREACHABLE = (
    "cannot connect to daemon",
    "daemon not running",
    "daemon still not running",
    "failed to start daemon",
    "could not read ok from ADB Server",
)
# Pauses between the attempts: 4 attempts in all.
RETRY_PAUSES = (5, 15, 30)
# Tests replace it, so they do not sleep.
sleep = time.sleep


def server_unreachable(output: str) -> bool:
    return any(message in output for message in SERVER_UNREACHABLE)


def adb(adb_path: str, serial: str, *args: str, retry: bool = False) -> str:
    """Run one adb call; exit with its output when it fails.

    retry=True repeats a call whose output says the adb server could not be reached. Only calls that
    are harmless to run twice may ask for it (push, shell mkdir, version, install -r): a call that
    may have started something on the device, such as `am instrument`, must not be repeated, because
    the client losing the server does not tell whether the device already ran it. No other failure is
    retried, and no adb server command (start-server, kill-server, reconnect, connect) is ever issued:
    the agents share one server.
    """
    pauses = RETRY_PAUSES if retry else ()
    attempt = 0
    while True:
        result = run([adb_path, "-s", serial, *args])
        if result.returncode == 0:
            return result.stdout
        output = f"{result.stdout}{result.stderr}"
        if attempt >= len(pauses) or not server_unreachable(output):
            sys.exit(f"adb {' '.join(args)} failed: {output}")
        pause = pauses[attempt]
        attempt += 1
        print(f"adb {args[0]}: adb server not reachable, retry {attempt}/{len(pauses)} in {pause}s", file=sys.stderr)
        sleep(pause)


def missing_summaries(out_dir: Path, suites: list[str]) -> list[str]:
    """Suites without a summary file: they did not run, which must never look like a pass."""
    return [s for s in suites if not (out_dir / f"summary-{s}.md").is_file()]


def exit_code(overall: bool, not_run: list[str]) -> int:
    if not_run:
        return 2
    return 0 if overall else 1


def gradle_command(native: bool, native_ort: bool = False, native_threads: bool = False, ocr_model: Path | None = None, native_crypto: bool = False,
                   ocr_model_kr: Path | None = None) -> list[str]:
    gradlew = REPO / ("gradlew.bat" if os.name == "nt" else "gradlew")
    cmd = [str(gradlew), "-PfgaDeviceTests=true", ":app:assembleDeviceTest", ":app:assembleDeviceTestAndroidTest", "--console=plain"]
    if native:
        # Without it the APK has no libfga_ffi.so and every nativeProbe case reports itself skipped.
        cmd.insert(1, "-Pfga.native=true")
    if native_ort:
        # Issue #535: without it the ONNX Runtime cases of ocrProbe report themselves skipped.
        cmd.insert(2, "-Pfga.native.ort=true")
    if native_threads:
        # Issue #549: without it the tract-threads cases of ocrProbe report themselves skipped.
        cmd.insert(2, "-Pfga.native.threads=true")
    if native_crypto:
        # Design 0026 PR D: without it the ringProbe and rustlsProbe cases of nativeProbe report themselves skipped.
        cmd.insert(2, "-Pfga.native.crypto=true")
    if ocr_model is not None:
        if not native:
            sys.exit("--ocr-model needs --native: only a native build packages the model")
        # Issue #568: a native build packages the pinned OCR model; without a local copy Gradle
        # downloads it. Gradle checks either against the pinned size and SHA-256.
        cmd.insert(2, f"-Pfga.ocr.model={Path(ocr_model).resolve()}")
    if ocr_model_kr is not None:
        if not native:
            sys.exit("--ocr-model-kr needs --native: only a native build packages the model")
        # Issue #795: the Korean recogniser of the KR weekly route, packaged beside the first model and
        # checked the same way against native/ocr-model/korean-model.properties.
        cmd.insert(2, f"-Pfga.ocr.model.kr={Path(ocr_model_kr).resolve()}")
    return cmd


def gradle_build(native: bool, native_ort: bool = False, native_threads: bool = False, ocr_model: Path | None = None, native_crypto: bool = False,
                 ocr_model_kr: Path | None = None) -> None:
    if subprocess.run(gradle_command(native, native_ort, native_threads, ocr_model, native_crypto, ocr_model_kr), cwd=REPO).returncode != 0:
        sys.exit("gradle build failed")


def find_apk(kind: str) -> Path:
    matches = sorted(REPO.glob(APK_GLOBS[kind]))
    if len(matches) != 1:
        sys.exit(f"expected one {kind} APK, found {len(matches)}: run with --build first")
    return matches[0]


def test_package(apk: Path) -> str:
    """The instrumentation package comes from the built APK, never from a hardcoded string."""
    build_tools = Path(os.environ.get("ANDROID_HOME", os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk"))) / "build-tools"
    aapt = sorted(build_tools.glob("*/aapt.exe"))
    if not aapt:
        sys.exit("aapt not found under the Android SDK build-tools")
    badging = run([str(aapt[-1]), "dump", "badging", str(apk)]).stdout
    match = re.search(r"package: name='([^']+)'", badging)
    if not match:
        sys.exit(f"could not read package name from {apk.name}")
    return match.group(1)


def load_cases(path: Path) -> dict:
    data = json.loads(path.read_text(encoding="utf-8"))
    if data.get("schema", 1) != 1 and "schema" in data:
        sys.exit(f"unsupported case schema {data['schema']}")
    return data


def device_path_for(repo_relative: str) -> str:
    if not SAFE_DEVICE_PATH.match(repo_relative) or ".." in repo_relative:
        sys.exit(f"fixture path not allowed on device: {repo_relative}")
    return f"{DEVICE_ROOT}/{repo_relative}"


def push_local_fixtures(adb_path: str, serial: str, original: dict, local_dir: Path) -> None:
    """Push device-only fixture files (paths already absolute on the device in the original case file) from a local folder, never committed."""
    prefix = f"{DEVICE_ROOT}/"
    paths = []
    for case in original.get("cases", []):
        if "skip" in case:
            continue
        paths.append(case.get("file", ""))
        paths.extend(piece.get("file", "") for piece in case.get("pieces", []))
    for files in original.get("imports", {}).values():
        paths.extend(files)
    pushed = missing = 0
    for device_path in dict.fromkeys(p for p in paths if p.startswith(prefix)):
        relative = device_path[len(prefix):]
        if not SAFE_DEVICE_PATH.match(device_path) or ".." in relative:
            sys.exit(f"fixture path not allowed on device: {device_path}")
        source = local_dir / relative
        if not source.is_file():
            missing += 1
            continue
        adb(adb_path, serial, "shell", "mkdir", "-p", os.path.dirname(device_path), retry=True)
        adb(adb_path, serial, "push", str(source), device_path, retry=True)
        pushed += 1
    print(f"local fixtures: pushed {pushed}, missing {missing}")


def stage_repo_cases(adb_path: str, serial: str, case_file: Path, local_fixtures: Path | None = None) -> tuple[str, list[str]]:
    """Push a repo-side case file and the images it references; return the rewritten device path and skipped case names.

    Cases marked "skip" in the case file are left out of the run and reported as skipped.
    """
    data = load_cases(case_file)
    skipped = [c["name"] for c in data.get("cases", []) if "skip" in c]
    staged = json.loads(json.dumps(data))
    staged["cases"] = [c for c in staged.get("cases", []) if "skip" not in c]
    pushed = set()

    def push(repo_relative: str) -> str:
        target = device_path_for(repo_relative)
        if repo_relative not in pushed:
            adb(adb_path, serial, "shell", "mkdir", "-p", f"{DEVICE_ROOT}/{os.path.dirname(repo_relative)}", retry=True)
            adb(adb_path, serial, "push", str(REPO / repo_relative), target, retry=True)
            pushed.add(repo_relative)
        return target

    for case in staged.get("cases", []):
        if "file" in case and not case["file"].startswith("/"):
            case["file"] = push(case["file"])
        for piece in case.get("pieces", []):
            if not piece["file"].startswith("/"):
                piece["file"] = push(piece["file"])
    for key, files in staged.get("imports", {}).items():
        staged["imports"][key] = [push(f) if not f.startswith("/") else f for f in files]
    if local_fixtures is not None:
        push_local_fixtures(adb_path, serial, data, local_fixtures)
    local = Path(f"build/device-qa-staged-{case_file.stem}.json")
    local = REPO / local
    local.parent.mkdir(parents=True, exist_ok=True)
    local.write_text(json.dumps(staged, ensure_ascii=False, indent=2), encoding="utf-8")
    device_case = f"{DEVICE_ROOT}/run/{case_file.stem}.json"
    adb(adb_path, serial, "shell", "mkdir", "-p", f"{DEVICE_ROOT}/run", retry=True)
    adb(adb_path, serial, "push", str(local), device_case, retry=True)
    return device_case, skipped


def instrument(adb_path: str, serial: str, package: str, device_case: str) -> dict:
    cmd = ["shell", "am", "instrument", "-w", "-r", "-e", "cases", device_case, f"{package}/{RUNNER_CLASS}"]
    output = adb(adb_path, serial, *cmd)
    line = next((l for l in output.splitlines() if l.startswith("INSTRUMENTATION_RESULT: report=")), None)
    if line is None:
        sys.exit(f"no report from instrumentation:\n{output[-2000:]}")
    raw = line[len("INSTRUMENTATION_RESULT: report="):]
    if len(raw.encode("utf-8")) > MAX_REPORT_BYTES:
        sys.exit("instrumentation report exceeds 256KB")
    return json.loads(raw)


def required_skip(result: dict, require_native: bool, require_ort: bool, require_threads: bool = False, require_crypto: bool = False) -> bool:
    """A skipped native case that the flags asked to run. An ONNX Runtime case says so with
    "requires": "ort"; it may be skipped under --native alone, never under --native-ort. A tract
    thread case says "requires": "tract-threads" and may not be skipped under --native-threads,
    a crypto probe "requires": "crypto-probes" and may not be skipped under --native-crypto."""
    actual = result.get("actual") or {}
    if "skipped" not in actual:
        return False
    if actual.get("requires") == "ort":
        return require_ort
    if actual.get("requires") == "tract-threads":
        return require_threads
    if actual.get("requires") == "crypto-probes":
        return require_crypto
    return require_native


def write_summary(report: dict, out_dir: Path, suite: str, serial: str, adb_version: str, skipped: list[str], require_native: bool = False, require_ort: bool = False, require_threads: bool = False, require_crypto: bool = False) -> bool:
    results = report.get("results", [])
    failed = [r for r in results if not r.get("passed")]
    native_skipped = [r for r in results if r.get("passed") and "skipped" in (r.get("actual") or {})]
    # With --native a skipped probe means the library was not packaged, so the run proved nothing;
    # with --native-ort the same holds for the ONNX Runtime cases, with --native-threads for the
    # tract thread cases, with --native-crypto for the crypto probes.
    native_missing = any(required_skip(r, require_native, require_ort, require_threads, require_crypto) for r in native_skipped)
    lines = [
        f"# 기기 판독 검증 결과 ({suite})",
        "",
        f"- 기기: {serial}",
        f"- adb: {adb_version}",
        f"- 케이스: {len(results)}개, 통과 {len(results) - len(failed) - len(native_skipped)}개, 실패 {len(failed)}개, skip {len(skipped) + len(native_skipped)}개",
        f"- 전체 결과: {'통과' if report.get('passed') and not failed and not native_missing else '실패'}",
        "",
    ]
    if report.get("error"):
        lines += ["## 실행 오류", "", "```", report["error"], "```", ""]
    if native_missing:
        lines += ["## 실행 오류", "", "--native, --native-ort, --native-threads 또는 --native-crypto로 실행했지만 필요한 네이티브 라이브러리나 기능이 APK에 없어 네이티브 프로브가 skip됐습니다.", ""]
    if failed:
        lines += ["## 실패 케이스", ""]
        for r in failed:
            lines += [f"### {r['name']}", "", "```", (r.get("error") or "")[:2000], "```", ""]
    if skipped:
        lines += ["## Skip 케이스 (원본 범위 불일치 등)", ""] + [f"- {name}" for name in skipped] + [""]
    ce_rows = [
        (result["name"], row["y"], check)
        for result in results if result.get("actual", {}).get("view") == "CESelection"
        for row in result["actual"]["rows"] for check in row["checks"]
    ]
    if ce_rows:
        lines += ["## Grand CE 인연 효과 점수", "", "| 케이스 / 행 y720 | 설정 | NP | Default | 선택 |",
                  "|---|---|---:|---:|---|"]
        for name, y, check in ce_rows:
            np_score = (check.get("bondNP") or {}).get("score")
            default_score = (check.get("bondDefault") or {}).get("score")
            lines.append(f"| {name} / {y} | {check['effect']} | {np_score} | {default_score} | {check['matched']} |")
        lines.append("")
    memory_rows = [
        (result["name"], stage)
        for result in results
        for stage in ((result.get("actual") or {}).get("engineCase") or {}).get("memory") or []
    ]
    if memory_rows:
        # Issue #795: the Korean recogniser's load policy on the device; reported only, never a failure.
        lines += ["## 엔진 메모리 (주간 KR, 한국어 인식기 불러오기 정책)", "",
                  "| 케이스 | 단계 | PSS 전체 KB | 네이티브 PSS KB | 네이티브 힙 사용 KB |", "|---|---|---:|---:|---:|"]
        for name, stage in memory_rows:
            lines.append(f"| {name} | {stage.get('stage')} | {stage.get('totalPssKb')} | {stage.get('nativePssKb')} | {stage.get('nativeHeapAllocatedKb')} |")
        lines.append("")
    if native_skipped:
        lines += ["## Skip 케이스 (네이티브 라이브러리를 못 불러왔거나 ONNX Runtime, tract 스레드 또는 암호 프로브 기능이 없음, 항목마다 이유)", ""] + [f"- {r['name']}: {r['actual']['skipped']}" for r in native_skipped] + [""]
    top = sorted(results, key=lambda r: r.get("ocrMs", 0), reverse=True)[:10]
    lines += ["## OCR 비용 상위 10개", "", "| 케이스 | OCR 호출 | OCR ms | 전체 ms |", "|---|---|---|---|"]
    for r in top:
        lines.append(f"| {r['name']} | {r.get('ocrCalls', '-')} | {r.get('ocrMs', '-')} | {r.get('elapsedMs', '-')} |")
    (out_dir / f"summary-{suite}.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return not report.get("error") and not failed and not native_missing and bool(report.get("passed"))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--serial", default=DEFAULT_SERIAL)
    parser.add_argument("--build", action="store_true", help="build the deviceTest APKs first")
    parser.add_argument("--native", action="store_true", help="build and package the Rust library with --build (needs cargo-ndk); a skipped native probe then fails the run")
    parser.add_argument("--native-ort", action="store_true", help="as --native, with the ONNX Runtime probes (-Pfga.native.ort=true); a skipped ONNX Runtime case then fails the run too")
    parser.add_argument("--native-threads", action="store_true", help="as --native, with tract's multi-threaded kernels (-Pfga.native.threads=true); a skipped tract-threads case then fails the run too")
    parser.add_argument("--native-crypto", action="store_true", help="as --native, with the crypto and TLS probes (-Pfga.native.crypto=true); a skipped crypto probe then fails the run too")
    parser.add_argument("--ocr-model", type=Path, help="with --build and --native: a local copy of the pinned OCR model, so Gradle does not download it (-Pfga.ocr.model)")
    parser.add_argument("--ocr-model-kr", type=Path, help="with --build and --native: a local copy of the pinned Korean OCR model (-Pfga.ocr.model.kr)")
    parser.add_argument("--suite", default="support,bond,questItems,noblePhantasm,fpSell,skillLevel,weeklyRoute,rankUp,supportLayout", help="comma-separated suites (default: all)")
    parser.add_argument("--cases", help="repo-relative case JSON to use instead of the suite default")
    parser.add_argument("--local-fixtures", type=Path, help="local folder with device-only fixture images; files for paths under the device QA root are pushed before each suite")
    args = parser.parse_args()
    if args.native_ort or args.native_threads or args.native_crypto:
        args.native = True

    if args.build:
        gradle_build(args.native, args.native_ort, args.native_threads, args.ocr_model, args.native_crypto, args.ocr_model_kr)
    adb_path = find_adb()
    adb_version = adb(adb_path, args.serial, "version", retry=True).splitlines()[0]
    print(f"adb: {adb_path} ({adb_version})")
    app_apk, test_apk = find_apk("app"), find_apk("test")
    package = test_package(test_apk)
    out_dir = REPO / "build" / "device-qa" / datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir.mkdir(parents=True, exist_ok=True)

    for apk in (app_apk, test_apk):
        # File-backed install avoids a stalled streamed-install pipe on BlueStacks TCP transports.
        adb(adb_path, args.serial, "install", "--no-streaming", "-r", "-t", str(apk), retry=True)

    suites = [s.strip() for s in args.suite.split(",") if s.strip()]
    for suite in suites:
        if suite not in KNOWN_SUITES:
            sys.exit(f"unknown suite: {suite}")

    def run_suite(suite: str) -> bool:
        case_file = REPO / (args.cases or f"docs/reference-images/cases/{suite}.json")
        if case_file.exists():
            device_case, skipped = stage_repo_cases(adb_path, args.serial, case_file, args.local_fixtures)
        elif suite in LEGACY_DEVICE_CASES:
            print(f"warning: {case_file.relative_to(REPO)} not found; using legacy device file (0002 stage 1 only)")
            device_case, skipped = LEGACY_DEVICE_CASES[suite], []
        else:
            sys.exit(f"no case file for suite {suite}: {case_file.relative_to(REPO)}")
        report = instrument(adb_path, args.serial, package, device_case)
        (out_dir / f"report-{suite}.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        ok = write_summary(report, out_dir, suite, args.serial, adb_version, skipped, require_native=args.native, require_ort=args.native_ort, require_threads=args.native_threads, require_crypto=args.native_crypto)
        if any(required_skip(r, args.native, args.native_ort, args.native_threads, args.native_crypto) for r in report.get("results", [])):
            print(f"{suite}: --native, --native-ort, --native-threads or --native-crypto was given but the APK lacks what it asked for; the native probes were skipped")
        print(f"{suite}: {'PASS' if ok else 'FAIL'} -> {out_dir / f'summary-{suite}.md'}")
        return ok

    overall, not_run = run_suites(suites, run_suite, out_dir)
    # summary.md joins every suite summary that exists so one file shows the whole run.
    ran = [s for s in suites if s not in not_run]
    (out_dir / "summary.md").write_text("".join((out_dir / f"summary-{s}.md").read_text(encoding="utf-8") for s in ran), encoding="utf-8")
    if not_run:
        print(f"NOT RUN (no summary): {', '.join(not_run)}", file=sys.stderr)
    return exit_code(overall, not_run)


def run_suites(suites: list[str], run_suite, out_dir: Path) -> tuple[bool, list[str]]:
    """Run every requested suite; a suite that stops with an error does not hide the ones after it,
    and a suite without a summary is reported as not run."""
    overall = True
    for suite in suites:
        try:
            overall = run_suite(suite) and overall
        except SystemExit as stop:
            print(f"{suite}: stopped: {stop}", file=sys.stderr)
    return overall, missing_summaries(out_dir, suites)


if __name__ == "__main__":
    sys.exit(main())
