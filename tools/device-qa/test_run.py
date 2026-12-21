# tools/device-qa/test_run.py

import os
import sys
import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, os.path.dirname(__file__))
import run


def result(name, actual):
    return {"name": name, "passed": True, "actual": actual}


TRACT = result("tract-recognise", {"equalToPyText": 370})
TRACT_SKIPPED = result("tract-recognise", {"skipped": "libfga_ffi.so is not packaged; build with -Pfga.native=true"})
ORT = result("ort-recognise", {"equalToPyText": 370, "threads": 0})
ORT_SKIPPED = result("ort-recognise", {"requires": "ort", "skipped": "libfga_ffi.so was built without the ort-probe feature"})
THREADS = result("tract-threads-2", {"equalToPyText": 370, "threads": 2})
THREADS_SKIPPED = result("tract-threads-2", {"requires": "tract-threads", "skipped": "libfga_ffi.so was built without the tract-threads feature"})
PING = result("ping", {"test": "ping"})
CRYPTO = result("ringProbe", {"test": "ringProbe"})
CRYPTO_SKIPPED = result("ringProbe", {"test": "ringProbe", "requires": "crypto-probes", "skipped": "libfga_ffi.so was built without the crypto-probes feature"})


class SummaryTest(unittest.TestCase):
    def passes(self, results, **flags):
        with tempfile.TemporaryDirectory() as out:
            return run.write_summary({"passed": True, "results": results}, Path(out), "ocrProbe", "serial", "adb", [], **flags)

    def test_without_flags_skips_pass(self):
        self.assertTrue(self.passes([TRACT_SKIPPED, ORT_SKIPPED]))

    def test_native_fails_on_a_skipped_tract_case(self):
        self.assertFalse(self.passes([TRACT_SKIPPED], require_native=True))

    def test_native_alone_allows_skipped_ort_cases(self):
        self.assertTrue(self.passes([TRACT, ORT_SKIPPED], require_native=True))

    def test_native_ort_fails_on_a_skipped_ort_case(self):
        self.assertFalse(self.passes([TRACT, ORT_SKIPPED], require_native=True, require_ort=True))

    def test_native_ort_fails_on_a_skipped_tract_case(self):
        self.assertFalse(self.passes([TRACT_SKIPPED, ORT], require_native=True, require_ort=True))

    def test_native_ort_passes_when_everything_ran(self):
        self.assertTrue(self.passes([TRACT, ORT], require_native=True, require_ort=True))

    def test_native_alone_allows_skipped_thread_cases(self):
        self.assertTrue(self.passes([TRACT, THREADS_SKIPPED], require_native=True))

    def test_native_ort_allows_skipped_thread_cases(self):
        self.assertTrue(self.passes([TRACT, ORT, THREADS_SKIPPED], require_native=True, require_ort=True))

    def test_native_threads_fails_on_a_skipped_thread_case(self):
        self.assertFalse(self.passes([TRACT, THREADS_SKIPPED], require_native=True, require_threads=True))

    def test_native_threads_allows_skipped_ort_cases(self):
        self.assertTrue(self.passes([TRACT, ORT_SKIPPED, THREADS], require_native=True, require_threads=True))

    def test_native_threads_fails_on_a_skipped_tract_case(self):
        self.assertFalse(self.passes([TRACT_SKIPPED, THREADS], require_native=True, require_threads=True))

    def test_native_threads_passes_when_everything_ran(self):
        self.assertTrue(self.passes([TRACT, THREADS], require_native=True, require_threads=True))

    def test_native_alone_allows_skipped_crypto_probes(self):
        self.assertTrue(self.passes([PING, CRYPTO_SKIPPED], require_native=True))

    def test_native_crypto_fails_on_a_skipped_crypto_probe(self):
        self.assertFalse(self.passes([PING, CRYPTO_SKIPPED], require_native=True, require_crypto=True))

    def test_native_fails_when_only_crypto_probes_ran_without_the_library(self):
        missing = result("ringProbe", {"test": "ringProbe", "skipped": "libfga_ffi.so is not packaged; build with -Pfga.native=true"})
        self.assertFalse(self.passes([missing], require_native=True))

    def test_engine_memory_stages_are_listed_and_never_fail(self):
        stages = [{"stage": "beforeEngine", "totalPssKb": 100, "nativePssKb": 10, "nativeHeapAllocatedKb": 5},
                  {"stage": "koreanReadName", "totalPssKb": 190, "nativePssKb": 90, "nativeHeapAllocatedKb": 80}]
        results = [{"name": "KR-30-anchored", "passed": True, "actual": {"engineCase": {"memory": stages}}}]
        with tempfile.TemporaryDirectory() as out:
            self.assertTrue(run.write_summary({"passed": True, "results": results}, Path(out), "weeklyRoute", "serial", "adb", []))
            text = (Path(out) / "summary-weeklyRoute.md").read_text(encoding="utf-8")
        self.assertIn("엔진 메모리", text)
        self.assertIn("| KR-30-anchored | koreanReadName | 190 | 90 | 80 |", text)

    def test_native_crypto_passes_when_everything_ran(self):
        self.assertTrue(self.passes([PING, CRYPTO], require_native=True, require_crypto=True))


def gated_cases():
    return {"cases": [
        {"name": "plain", "suite": "ocrProbe", "test": "plain"},
        {"name": "o1", "suite": "ocrProbe", "test": "o1", "requires": "ort"},
        {"name": "o2", "suite": "ocrProbe", "test": "o2", "requires": "ort"},
        {"name": "t1", "suite": "ocrProbe", "test": "t1", "requires": "tract-threads"},
        {"name": "c1", "suite": "ocrProbe", "test": "c1", "requires": "crypto-probes"},
    ]}


class FlagGatedStagingTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.saved = (run.REPO, run.adb)
        run.REPO = Path(self.tmp.name)
        run.adb = lambda *args, **kwargs: ""

    def tearDown(self):
        run.REPO, run.adb = self.saved
        self.tmp.cleanup()

    def stage(self, data, enabled=frozenset()):
        case_file = Path(self.tmp.name) / "ocrProbe.json"
        case_file.write_text(json.dumps(data), encoding="utf-8")
        _, skipped, left_out, declared = run.stage_repo_cases("adb", "serial", case_file, run.load_cases(case_file), None, enabled)
        staged = json.loads((Path(self.tmp.name) / "build" / "device-qa-staged-ocrProbe.json").read_text(encoding="utf-8"))
        return [c["name"] for c in staged["cases"]], skipped, left_out, declared

    def test_every_gated_kind_is_left_out_when_its_flag_is_off(self):
        names, skipped, left_out, _ = self.stage(gated_cases())
        self.assertEqual(names, ["plain"])
        self.assertEqual(skipped, [])
        self.assertEqual(left_out, [("o1", "ort"), ("o2", "ort"), ("t1", "tract-threads"), ("c1", "crypto-probes")])

    def test_each_gated_kind_is_kept_only_with_its_own_flag(self):
        for kind, kept in (("ort", ["o1", "o2"]), ("tract-threads", ["t1"]), ("crypto-probes", ["c1"])):
            names, _, left_out, _ = self.stage(gated_cases(), frozenset({kind}))
            self.assertEqual(names, ["plain"] + kept, kind)
            self.assertEqual([n for n, k in left_out if k == kind], [], kind)
            self.assertEqual(len(left_out), 4 - len(kept), kind)

    def test_every_flag_on_keeps_every_case(self):
        names, _, left_out, declared = self.stage(gated_cases(), frozenset(run.FLAG_GATED))
        self.assertEqual(names, ["plain", "o1", "o2", "t1", "c1"])
        self.assertEqual(left_out, [])
        self.assertEqual(declared["t1"], "tract-threads")

    def test_a_left_out_case_is_not_counted_as_a_skip(self):
        names, skipped, left_out, _ = self.stage(gated_cases())
        self.assertEqual(skipped, [])
        self.assertEqual(len(left_out), 4)

    def test_an_unknown_requires_stops_before_anything_is_pushed(self):
        calls = []
        run.adb = lambda *args, **kwargs: calls.append(args) or ""
        data = gated_cases()
        data["cases"].append({"name": "x", "suite": "ocrProbe", "test": "x", "requires": "gpu"})
        with self.assertRaises(SystemExit) as stop:
            self.stage(data, frozenset(run.FLAG_GATED))
        self.assertIn("gpu", str(stop.exception))
        self.assertEqual(calls, [])

    def test_the_real_case_files_use_only_known_requires(self):
        for case_file in sorted((Path(__file__).resolve().parents[2] / "docs" / "reference-images" / "cases").glob("*.json")):
            run.check_requires(run.load_cases(case_file), case_file)

    def test_the_ocr_probe_file_gates_four_ort_and_four_thread_cases(self):
        data = run.load_cases(Path(__file__).resolve().parents[2] / "docs" / "reference-images" / "cases" / "ocrProbe.json")
        _, left_out = run.split_flag_gated(data["cases"], frozenset())
        self.assertEqual(sum(1 for _, k in left_out if k == "ort"), 4)
        self.assertEqual(sum(1 for _, k in left_out if k == "tract-threads"), 4)
        self.assertNotIn("tract-width-160", [n for n, _ in left_out])
        data = run.load_cases(Path(__file__).resolve().parents[2] / "docs" / "reference-images" / "cases" / "nativeProbe.json")
        _, left_out = run.split_flag_gated(data["cases"], frozenset())
        self.assertEqual(left_out, [("ringProbe", "crypto-probes"), ("rustlsProbe", "crypto-probes")])


class FlagGatedSummaryTest(unittest.TestCase):
    LEFT_OUT = [("a", "ort")] * 4 + [("b", "tract-threads")] * 4 + [("c", "crypto-probes")] * 2

    def summary(self, results, **kwargs):
        with tempfile.TemporaryDirectory() as out:
            ok = run.write_summary({"passed": True, "results": results}, Path(out), "ocrProbe", "serial", "adb", [], **kwargs)
            return ok, (Path(out) / "summary-ocrProbe.md").read_text(encoding="utf-8")

    def test_the_line_gives_the_total_and_the_count_per_kind(self):
        self.assertEqual(run.left_out_line(self.LEFT_OUT), "flag-gated cases left out: 10 (ort 4, tract-threads 4, crypto-probes 2)")

    def test_the_line_names_only_kinds_that_were_left_out(self):
        self.assertEqual(run.left_out_line([("a", "ort")]), "flag-gated cases left out: 1 (ort 1)")

    def test_the_summary_has_the_line_and_the_names_and_counts_no_skip(self):
        ok, text = self.summary([TRACT], left_out=[("ort-memory", "ort"), ("ringProbe", "crypto-probes")])
        self.assertTrue(ok)
        self.assertIn("flag-gated cases left out: 2 (ort 1, crypto-probes 1)", text)
        self.assertIn("- ort-memory (ort, --native-ort)", text)
        self.assertIn("- ringProbe (crypto-probes, --native-crypto)", text)
        self.assertIn("케이스: 1개, 통과 1개, 실패 0개, skip 0개", text)

    def test_the_summary_has_no_line_when_nothing_was_left_out(self):
        _, text = self.summary([TRACT], left_out=[])
        self.assertNotIn("flag-gated", text)

    def test_a_runtime_requires_without_a_static_one_fails(self):
        self.assertFalse(self.summary([ORT_SKIPPED], declared={})[0])
        self.assertFalse(self.summary([ORT_SKIPPED], declared={"ort-recognise": "tract-threads"})[0])
        self.assertTrue(self.summary([ORT_SKIPPED], declared={"ort-recognise": "ort"})[0])

    def test_a_runtime_requires_without_a_static_one_fails_even_when_the_case_ran(self):
        ran = result("odd", {"requires": "ort", "equalToPyText": 370})
        ok, text = self.summary([ran], declared={}, require_native=True, require_ort=True)
        self.assertFalse(ok)
        self.assertIn("odd", text)

    def test_a_runtime_skip_with_the_flag_on_still_fails(self):
        declared = {"ort-recognise": "ort", "tract-threads-2": "tract-threads", "ringProbe": "crypto-probes"}
        self.assertFalse(self.summary([ORT_SKIPPED], declared=declared, left_out=[], require_native=True, require_ort=True)[0])
        self.assertFalse(self.summary([THREADS_SKIPPED], declared=declared, left_out=[], require_native=True, require_threads=True)[0])
        self.assertFalse(self.summary([CRYPTO_SKIPPED], declared=declared, left_out=[], require_native=True, require_crypto=True)[0])

    def test_a_native_skip_without_the_library_still_fails_with_other_cases_left_out(self):
        missing = result("tract-recognise", {"skipped": "libfga_ffi.so is not packaged; build with -Pfga.native=true"})
        self.assertFalse(self.summary([missing], declared={}, left_out=[("ort-memory", "ort")], require_native=True)[0])


class GradleCommandTest(unittest.TestCase):
    def command(self, **flags):
        seen = []

        class Done:
            returncode = 0

        def fake_run(cmd, cwd):
            seen.append(cmd)
            return Done()

        original = run.subprocess.run
        run.subprocess.run = fake_run
        try:
            run.gradle_build(**flags)
        finally:
            run.subprocess.run = original
        return seen[0]

    def test_threads_property_only_with_the_flag(self):
        self.assertNotIn("-Pfga.native.threads=true", self.command(native=True))
        self.assertIn("-Pfga.native.threads=true", self.command(native=True, native_threads=True))
        self.assertNotIn("-Pfga.native.ort=true", self.command(native=True, native_threads=True))

    def test_crypto_property_only_with_the_flag(self):
        self.assertNotIn("-Pfga.native.crypto=true", self.command(native=True))
        self.assertIn("-Pfga.native.crypto=true", self.command(native=True, native_crypto=True))

    def test_without_a_model_no_model_property(self):
        cmd = self.command(native=True)
        self.assertIn("-Pfga.native=true", cmd)
        self.assertFalse(any(a.startswith("-Pfga.ocr.model") for a in cmd))

    def test_model_path_is_passed_absolute(self):
        cmd = self.command(native=True, ocr_model=Path("build/m.onnx"))
        model = [a for a in cmd if a.startswith("-Pfga.ocr.model=")]
        self.assertEqual(len(model), 1)
        self.assertTrue(Path(model[0].split("=", 1)[1]).is_absolute())

    def test_model_without_native_stops(self):
        with self.assertRaises(SystemExit):
            self.command(native=False, ocr_model=Path("m.onnx"))

    def test_korean_model_path_is_passed_absolute_and_needs_native(self):
        self.assertFalse(any(a.startswith("-Pfga.ocr.model.kr") for a in self.command(native=True)))
        cmd = self.command(native=True, ocr_model=Path("build/m.onnx"), ocr_model_kr=Path("build/k.onnx"))
        korean = [a for a in cmd if a.startswith("-Pfga.ocr.model.kr=")]
        self.assertEqual(len(korean), 1)
        self.assertTrue(Path(korean[0].split("=", 1)[1]).is_absolute())
        self.assertTrue(korean[0].endswith("k.onnx"))
        self.assertEqual(len([a for a in cmd if a.startswith("-Pfga.ocr.model=")]), 1)
        with self.assertRaises(SystemExit):
            self.command(native=False, ocr_model_kr=Path("k.onnx"))


class Completed:
    def __init__(self, returncode=0, stdout="", stderr=""):
        self.returncode, self.stdout, self.stderr = returncode, stdout, stderr


UNREACHABLE = "adb: error: failed to get feature set: cannot connect to daemon at tcp:5037: timed out (10060)\n"


class AdbRetryTest(unittest.TestCase):
    def setUp(self):
        self.calls, self.pauses, self.script = [], [], []
        self.saved = (run.run, run.sleep, sys.stderr)
        run.run = self.fake_run
        run.sleep = self.pauses.append
        sys.stderr = self.err = io.StringIO()

    def tearDown(self):
        run.run, run.sleep, sys.stderr = self.saved

    def fake_run(self, cmd, **kwargs):
        self.calls.append(cmd)
        return self.script.pop(0) if len(self.script) > 1 else self.script[0]

    def test_unreachable_once_then_ok_is_retried(self):
        self.script = [Completed(1, "", UNREACHABLE), Completed(0, "done")]
        self.assertEqual(run.adb("adb", "s", "push", "a", "b", retry=True), "done")
        self.assertEqual(len(self.calls), 2)
        self.assertEqual(self.pauses, [5])
        self.assertIn("adb push", self.err.getvalue())
        self.assertNotIn("a b", self.err.getvalue())

    def test_unreachable_always_fails_after_four_attempts_with_the_original_message(self):
        self.script = [Completed(1, "", UNREACHABLE)]
        with self.assertRaises(SystemExit) as stop:
            run.adb("adb", "s", "push", "a", "b", retry=True)
        self.assertEqual(len(self.calls), 4)
        self.assertEqual(self.pauses, [5, 15, 30])
        self.assertIn("cannot connect to daemon", str(stop.exception))

    def test_every_unreachable_message_counts(self):
        for message in run.SERVER_UNREACHABLE:
            self.assertTrue(run.server_unreachable(f"* {message} *"), message)

    def test_unrelated_failure_is_not_retried(self):
        self.script = [Completed(1, "", "adb: error: device offline\n")]
        with self.assertRaises(SystemExit):
            run.adb("adb", "s", "push", "a", "b", retry=True)
        self.assertEqual(len(self.calls), 1)
        self.assertEqual(self.pauses, [])

    def test_call_not_marked_safe_is_not_retried(self):
        self.script = [Completed(1, "", UNREACHABLE)]
        with self.assertRaises(SystemExit):
            run.adb("adb", "s", "shell", "am", "instrument", "-w")
        self.assertEqual(len(self.calls), 1)
        self.assertEqual(self.pauses, [])

    def test_instrument_is_never_retried(self):
        self.script = [Completed(1, "", UNREACHABLE)]
        with self.assertRaises(SystemExit):
            run.instrument("adb", "s", "pkg", "/sdcard/x.json")
        self.assertEqual(len(self.calls), 1)

    def test_no_server_command_is_issued(self):
        self.script = [Completed(1, "", UNREACHABLE)]
        with self.assertRaises(SystemExit):
            run.adb("adb", "s", "version", retry=True)
        for cmd in self.calls:
            self.assertFalse({"start-server", "kill-server", "reconnect", "connect"} & set(cmd))


class SuiteSelectionTest(unittest.TestCase):
    def parse(self, *args):
        return run.parse_options(["--serial", "test-device", *args]).suite

    def test_default_keeps_the_original_ten_in_order(self):
        self.assertEqual(self.parse(), [
            "support", "bond", "questItems", "noblePhantasm", "fpSell", "skillLevel",
            "weeklyRoute", "rankUp", "commandCode", "supportLayout",
        ])

    def test_all_selects_every_registered_suite_once(self):
        suites = self.parse("--suite", "all")
        self.assertCountEqual(suites, set(run.KNOWN_SUITES))
        self.assertTrue({"skillLevelPanel", "cardSwap", "nativeProbe", "ocrProbe"} <= set(suites))
        self.assertEqual(suites[:len(self.parse())], self.parse())

    def test_named_suites_keep_the_requested_order(self):
        self.assertEqual(self.parse("--suite", "skillLevelPanel, skillLevel"), ["skillLevelPanel", "skillLevel"])

    def test_one_alternate_case_file_is_allowed(self):
        self.assertEqual(self.parse("--suite", "nativeProbe", "--cases", "docs/reference-images/cases/captureProbe.json"), ["nativeProbe"])

    def test_bad_options_stop_before_build_or_device_access(self):
        for reason, args in [
            ("required", []),
            ("cannot be blank", ["--serial", " "]),
            ("only once", ["--serial", "first", "--serial", "second"]),
            ("only once", ["--serial", "device", "--suite", "typo", "--suite", "bond"]),
            ("only once", ["--serial", "device", "--suite", "all", "--suite", "bond"]),
            ("only once", ["--serial", "device", "--suite", "bond", "--suite", "bond"]),
            ("only once", ["--serial", "device", "--suite", "bond", "--cases", "bad.json",
                           "--cases", "docs/reference-images/cases/bond.json"]),
            ("unknown suite", ["--serial", "test-device", "--suite", " "]),
            ("unknown suite", ["--serial", "test-device", "--suite", "support,,bond"]),
            ("unknown suite", ["--serial", "test-device", "--suite", "support,typo"]),
            ("unknown suite", ["--serial", "test-device", "--suite", "all,bond"]),
            ("duplicate suite", ["--serial", "test-device", "--suite", "bond,bond"]),
            ("exactly one", ["--serial", "test-device", "--suite", "all", "--cases", "docs/reference-images/cases/bond.json"]),
            ("no case file", ["--serial", "test-device", "--suite", "support", "--cases", "missing.json"]),
            ("cases for suite", ["--serial", "test-device", "--suite", "support", "--cases", "docs/reference-images/cases/bond.json"]),
        ]:
            with self.subTest(args=args), mock.patch.object(sys, "argv", ["run.py", "--build", *args]), \
                    mock.patch.object(run, "gradle_build", side_effect=AssertionError("unexpected build")), \
                    mock.patch.object(run, "find_adb", side_effect=AssertionError("unexpected device access")), \
                    mock.patch.object(sys, "stderr", io.StringIO()) as errors:
                with self.assertRaises(SystemExit) as stop:
                    run.main()
                self.assertEqual(stop.exception.code, 2)
                self.assertIn(reason, errors.getvalue())

    def test_case_suite_must_match_instrumentation_for_default_and_alternate_files(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(run, "REPO", Path(tmp)):
            root = Path(tmp) / "docs/reference-images/cases"
            root.mkdir(parents=True)
            for data in ({"cases": [{"suite": "support"}]}, {"cases": [{"name": "no-label"}]},
                         {"suite": "bond", "cases": [{"name": "no-label"}]},
                         {"suite": "support", "cases": [{"suite": "bond"}]}, {"cases": []},
                         {"cases": 1}, {"cases": ["bad"]}):
                (root / "bond.json").write_text(json.dumps(data), encoding="utf-8")
                for extra in ([], ["--cases", "docs/reference-images/cases/bond.json"]):
                    with self.subTest(data=data, extra=extra), mock.patch.object(sys, "stderr", io.StringIO()) as errors:
                        with self.assertRaises(SystemExit):
                            self.parse("--suite", "bond", *extra)
                        self.assertIn("cases for suite bond", errors.getvalue())
            (root / "support.json").write_text('{"cases":[{"name":"legacy"}]}', encoding="utf-8")
            self.assertEqual(self.parse("--suite", "support"), ["support"])

    def test_staging_uses_the_cases_checked_before_the_build(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(run, "REPO", Path(tmp)):
            path = Path(tmp) / "alternate.json"
            path.write_text('{"cases":[{"name":"checked","suite":"bond"}]}', encoding="utf-8")
            argv = ["run.py", "--build", "--serial", "device", "--suite", "bond", "--cases", path.name]

            def replace_file(*args):
                path.write_text('{"cases":[{"name":"other","suite":"support"}]}', encoding="utf-8")

            def check_staged(*args):
                staged = json.loads((Path(tmp) / "build/device-qa-staged-alternate.json").read_text(encoding="utf-8"))
                self.assertEqual(staged["cases"], [{"name": "checked", "suite": "bond"}])
                return {"passed": True, "results": [result("checked", {})]}

            with mock.patch.object(sys, "argv", argv), mock.patch.object(sys, "stdout", io.StringIO()), \
                    mock.patch.object(run, "gradle_build", side_effect=replace_file), \
                    mock.patch.object(run, "find_adb", return_value="adb"), mock.patch.object(run, "adb", return_value="version"), \
                    mock.patch.object(run, "find_apk", return_value=Path(tmp) / "test.apk"), \
                    mock.patch.object(run, "test_package", return_value="test"), \
                    mock.patch.object(run, "instrument", side_effect=check_staged):
                self.assertEqual(run.main(), 0)

    def test_case_file_requires_a_suite_object(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "invalid.json"
            path.write_text("[]", encoding="utf-8")
            with self.assertRaisesRegex(SystemExit, "expected a suite object"):
                run.load_cases(path)

    def test_text_paste_cannot_run_as_a_suite(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(run, "REPO", Path(tmp)):
            path = Path(tmp) / "alternate.json"
            path.write_text('{"inputText":"","cases":[{"suite":"bond","name":"test"}]}', encoding="utf-8")
            with mock.patch.object(sys, "stderr", io.StringIO()), self.assertRaisesRegex(SystemExit, "inputText"):
                self.parse("--suite", "bond", "--cases", "alternate.json")

    def test_text_paste_cannot_pass_as_a_report(self):
        with tempfile.TemporaryDirectory() as tmp:
            report = {"passed": True, "textPasted": True}
            self.assertFalse(run.write_summary(report, Path(tmp), "bond", "device", "adb", []))
            self.assertIn("전체 결과: 실패", (Path(tmp) / "summary-bond.md").read_text(encoding="utf-8"))

    def test_missing_support_cases_stop_before_device_access(self):
        with tempfile.TemporaryDirectory() as tmp, mock.patch.object(run, "REPO", Path(tmp)), \
                mock.patch.object(sys, "stderr", io.StringIO()) as errors:
            with self.assertRaises(SystemExit):
                self.parse("--suite", "support")
            self.assertIn("no case file", errors.getvalue())

    def test_unknown_required_flag_stops_before_build_and_device_access(self):
        argv = ["run.py", "--serial", "device", "--build", "--suite", "bond"]
        data = {"cases": [{"suite": "bond", "requires": "unknown"}]}
        with mock.patch.object(sys, "argv", argv), mock.patch.object(run, "load_cases", return_value=data), \
                mock.patch.object(run, "gradle_build", side_effect=AssertionError("unexpected build")), \
                mock.patch.object(run, "find_adb", side_effect=AssertionError("unexpected device access")):
            with self.assertRaisesRegex(SystemExit, "requires unknown flag"):
                run.main()

    def test_combined_summary_names_missing_and_unselected_suites(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)
            (out / "summary-bond.md").write_text("bond results", encoding="utf-8")
            run.write_combined_summary(out, ["support", "bond"], ["support"])
            summary = (out / "summary.md").read_text(encoding="utf-8")
            self.assertIn("요청 (2) — support, bond", summary)
            self.assertIn("결과 있음 (1) — bond", summary)
            self.assertIn("미실행 (1) — support", summary)
            self.assertIn("미선택 (18)", summary)
            self.assertIn("bond results", summary)


class RunSuitesTest(unittest.TestCase):
    def run_suites(self, outcomes):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp)

            def run_suite(suite):
                if outcomes[suite] is None:
                    sys.exit("adb push failed")
                (out / f"summary-{suite}.md").write_text("x", encoding="utf-8")
                return outcomes[suite]

            saved = sys.stderr
            sys.stderr = io.StringIO()
            try:
                return run.run_suites(list(outcomes), run_suite, out)
            finally:
                sys.stderr = saved

    def test_all_suites_ran_and_passed(self):
        overall, not_run = self.run_suites({"support": True, "bond": True})
        self.assertEqual((overall, not_run), (True, []))
        self.assertEqual(run.exit_code(overall, not_run), 0)

    def test_failed_suite_keeps_exit_code_one(self):
        overall, not_run = self.run_suites({"support": False, "bond": True})
        self.assertEqual(not_run, [])
        self.assertEqual(run.exit_code(overall, not_run), 1)

    def test_suite_that_stopped_is_named_and_later_suites_still_run(self):
        overall, not_run = self.run_suites({"support": True, "bond": None, "fpSell": True})
        self.assertEqual(not_run, ["bond"])
        self.assertNotEqual(run.exit_code(overall, not_run), 0)

    def test_not_run_beats_a_pass(self):
        self.assertEqual(run.exit_code(True, ["bond"]), 2)


if __name__ == "__main__":
    unittest.main()
