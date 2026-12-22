import itertools
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, os.path.dirname(__file__))
import ci_gate as g

SCRIPT = os.path.join(os.path.dirname(__file__), 'ci_gate.py')


class ClassifyTest(unittest.TestCase):
    def doc(self, *p):
        self.assertFalse(g.needs_build(list(p)), p)

    def code(self, *p):
        self.assertTrue(g.needs_build(list(p)), p)

    def test_doc_patterns(self):
        self.doc('.idea/x/y.xml')
        self.doc('.github/instructions/a.md')
        self.doc('.github/copilot-instructions.md')
        self.doc('.gitignore')
        self.doc('README.md')
        self.doc('custom-game-area/a.json')
        self.doc('wiki/a/b.png')
        self.doc('docs/x.kt')
        self.doc('.claude/rules/x.md')
        self.doc('AGENTS.md')
        self.doc('sub/dir/AGENTS.md')

    def test_files_that_tests_read_are_code(self):
        self.code('docs/reference-images/Jp/x.png')
        self.code('docs/reference-images/cases/skillLevelPanel.json')
        self.code('docs/reference-images/x.md')

    def test_license_is_code(self):
        self.code('LICENSE')

    def test_other_docs_folders_stay_documentation(self):
        self.doc('docs/qa/x.md')
        self.doc('docs/design/x.md')
        self.doc('docs/agents/x.md')
        self.doc('docs/releases/x.md')
        self.doc('wiki/x.md')
        self.doc('docs/reference-images-notes.md')

    def test_reference_images_mixed(self):
        self.code('docs/reference-images/Jp/x.png', 'docs/qa/x.md')
        self.code('LICENSE', 'wiki/x.md')

    def test_near_misses(self):
        self.code('app/README.md')
        self.code('.github/workflows/main-ci.yml')
        self.code('.github/instructions')
        self.code('tools/docs-site/x.py')
        self.code('mkdocs.yml')
        self.code('LICENSE.txt')
        self.code('sub/LICENSE')
        self.code('subdocs/x.md')
        self.code('docs')
        self.code('sub/MYAGENTS.md')
        self.code('sub/gitignore')
        self.code('.gitignore/x')
        self.code('.idea')
        self.code('.gitattributes')

    def test_mixed_and_empty(self):
        self.code('README.md', 'app/src/A.kt')
        self.doc('README.md', 'docs/a.md')
        self.code()
        self.code('')

    def test_odd_names(self):
        self.doc('docs/a b/ü 한글.md')
        self.doc('wiki/-rf')
        self.code('-rf')
        self.code('app/한 글 .kt')
        self.code('app/new\nline/docs/x')

    def test_cli_classify(self):
        def run(data):
            r = subprocess.run([sys.executable, SCRIPT, 'classify'], input=data, capture_output=True)
            return r.stdout.decode().strip()
        self.assertEqual(run(b'docs/a.md\0README.md\0'), 'false')
        self.assertEqual(run(b'docs/a.md\0app/a.kt\0'), 'true')
        self.assertEqual(run(b''), 'true')
        self.assertEqual(run(b'docs/\xff\xfe.md\0'), 'false')
        self.assertEqual(run(b'\xff\0'), 'true')


class ImageClassifyTest(unittest.TestCase):
    def test_cli_requires_images_on_incomplete_or_undecodable_lists(self):
        for data in (b'docs/x.md', b'docs/x.md\x00\xff\x00', b'docs/x.md\x00\x00'):
            with self.subTest(data=data):
                output = subprocess.check_output([sys.executable, SCRIPT, 'classify-images'], input=data)
                self.assertEqual(output.strip(), b'true')

    def test_image_qa_follows_the_tools_inputs_dependencies_and_geometry(self):
        for path in ('tools/templates/extract-template-asset/crop_template.py',
                     'tools/device-qa/test_crop_template.py', 'tools/device-qa/requirements.txt',
                     'tools/append-skill-vision-requirements.txt', 'tools/ci/ci_gate.py',
                     '.github/workflows/main-ci.yml', 'docs/reference-images/Kr/frame.png',
                     'app/src/main/assets/Jp/button.png', 'app/src/main/java/x/imaging/Capture.kt',
                     'libautomata/src/main/java/x/Transformer.kt', 'scripts/src/main/x/locations/A.kt',
                     'scripts/src/main/x/FgoGameAreaManager.kt', 'scripts/src/main/x/FgoCaptureGeometry.kt',
                     'scripts/src/test/x/FgoCaptureGeometryTest.kt', 'scripts/src/main/x/GameAreaCalibrator.kt',
                     'app/src/main/x/runner/ScreenshotServiceHolder.kt', 'app/src/main/x/shizuku/ShizukuScreenshotService.kt',
                     'tools/verify_imported_ce_images.py', 'tools/verify_support_append_images.py',
                     'tools/verify_quest_item_images.py', 'tools/chaldea/make_support_portrait.py'):
            with self.subTest(path=path):
                self.assertTrue(g.needs_images(['docs/x.md', path]))

    def test_image_qa_skips_unrelated_files_and_runs_on_unknown_input(self):
        self.assertFalse(g.needs_images(['docs/guide.md', 'app/src/main/res/values/strings.xml',
                                         'native/fga-capture/src/json.rs', 'tools/templates-old/x.py']))
        for paths in ([], [''], None, [None]):
            self.assertTrue(g.needs_images(paths))


class NativeClassifyTest(unittest.TestCase):
    def test_native_paths(self):
        for p in ('native/Cargo.toml', 'native/fga-ffi/src/lib.rs', 'native/THIRD_PARTY_NOTICES.txt',
                  'native/ndk-version.txt', 'native/ocr-model/NOTICE.txt',
                  '.github/workflows/native-ci.yml', '.github/workflows/main-ci.yml',
                  'tools/ci/native_notices.py'):
            self.assertTrue(g.needs_native([p]), p)
        self.assertTrue(g.needs_native(['docs/a.md', 'native/x']))
        self.assertTrue(g.needs_native(['app/src/A.kt', 'native/Cargo.lock']))

    def test_native_inputs_beyond_the_rust_workspace(self):
        for p in ('.github/workflows/engine-apk.yml', 'app/engine-apk-entries.txt',
                  'app/build.gradle.kts', 'app/proguard-rust.pro', 'app/proguard-rules.pro',
                  g.APP + 'sensing/RustSensing.kt', g.APP + 'sensing/ScoreWire.kt',
                  g.APP + 'di/script/ScriptsModule.kt', g.APP + 'di/script/ScriptEntryPoint.kt',
                  g.APP + 'capture/CaptureAccounts.kt', g.APP + 'capture/CaptureTracker.kt',
                  g.APP + 'runner/RunEngines.kt', g.APP + 'runner/ScriptManager.kt',
                  g.APP + 'capture/CaptureEngineBytes.kt', g.SCRIPTS + 'modules/BondEngine.kt',
                  g.SCRIPTS + 'modules/WeeklyEngine.kt', g.SCRIPTS + 'supportSelection/SupportScoreEngine.kt',
                  g.SCRIPTS + 'supportSelection/EngineSupportScoreReader.kt',
                  g.SCRIPTS + 'supportSelection/SupportScoreScanner.kt',
                  g.SCRIPTS + 'modules/JniReader.kt', g.SCRIPTS + 'modules/FfiBridge.kt',
                  'app/src/rust/res/values/strings.xml', 'app/src/scoreScan/Reader.kt',
                  'app/src/main/jniLibs/arm64-v8a/libfga_ffi.so', 'app/src/main/cpp/reader.cpp',
                  'app/src/main/cpp/CMakeLists.txt', g.APP + 'ui/native_reader.kt',
                  'app/src/test/java/io/github/fate_grand_automata/sensing/SupportScoreEngineBindingTest.kt',
                  'tools/ci/apk_check.py', 'tools/ci/ci_gate.py'):
            with self.subTest(path=p):
                self.assertTrue(g.needs_native([p]))
                self.assertEqual(g.plan([p]), 'full')

    def test_kotlin_contracts_shared_with_rust(self):
        for name in ('ParsedResponseJson', 'ICaptureParser', 'AccountState', 'AccountSummary',
                     'RunGains', 'BattleGains', 'OutsidePeriod', 'AccountDelta', 'LoginGrant',
                     'CapturedBattle', 'FriendRoster', 'ChangeSource', 'AccountRouting', 'CaptureNames'):
            with self.subTest(name=name):
                self.assertEqual(g.plan([g.SCRIPTS + f'capture/{name}.kt']), 'full')
        self.assertEqual(g.plan([g.SCRIPTS + 'modules/QuestPanelReader.kt']), 'full')
        for name in ('HttpReader', 'DnsPackets', 'Socks5', 'SingleUseCa'):
            self.assertEqual(g.plan([g.SCRIPTS + f'capture/{name}.kt']), 'app', name)

    def test_non_native_paths(self):
        for p in ('app/src/A.kt', 'docs/a.md', 'native', 'nativex/a.rs', 'sub/native/a.rs',
                  '.github/workflows/native-advisories.yml', '.github/workflows/pr-build.yml',
                  '.github/workflows/native-ci.yml.bak', 'app/src/main/assets/Kr/quest_item_modal_native.png',
                  g.APP + 'ui/more/LicenseScreen.kt', g.APP + 'sensingx/A.kt',
                  g.APP + 'di/script/OtherModule.kt', g.SCRIPTS + 'modules/QuestEfficiency.kt',
                  'app/proguard.txt', 'scripts/build.gradle.kts', 'prefs/build.gradle.kts',
                  'tools/ci/test_apk_check.py', 'gradlew', 'version.properties'):
            self.assertFalse(g.needs_native([p]), p)

    def test_empty_or_unreadable_means_native(self):
        self.assertTrue(g.needs_native([]))
        self.assertTrue(g.needs_native(['']))
        self.assertTrue(g.needs_native(None))

    def test_native_implies_build(self):
        samples = ['native/a.md', 'native/docs/x.md', 'native/README.md', 'native/AGENTS.md',
                   '.github/workflows/native-ci.yml', 'native/fga-ffi/src/lib.rs']
        for p in samples:
            self.assertTrue(g.needs_native([p]), p)
            self.assertTrue(g.needs_build([p]), p)
            self.assertTrue(g.needs_build([p, 'docs/a.md']), p)

    def test_cli_classify_native(self):
        def run(data):
            r = subprocess.run([sys.executable, SCRIPT, 'classify-native'], input=data, capture_output=True)
            return r.stdout.decode().strip()
        self.assertEqual(run(b'docs/a.md\0app/a.kt\0'), 'false')
        self.assertEqual(run(b'app/a.kt\0native/fga-ffi/src/lib.rs\0'), 'true')
        for data in (b'docs/x.md', b'docs/x.md\0\xff\0', b'docs/x.md\0\0'):
            self.assertEqual(run(data), 'true')
        self.assertEqual(run(b''), 'true')

    def test_classify_commands_reject_extra_arguments(self):
        for cmd in ('classify', 'classify-native', 'classify-images'):
            r = subprocess.run([sys.executable, SCRIPT, cmd, 'extra'], input=b'docs/a.md\0', capture_output=True)
            self.assertEqual(r.returncode, 2, cmd)
            self.assertEqual(r.stdout, b'', cmd)


class PlanTest(unittest.TestCase):
    app = 'app/src/main/java/io/github/fate_grand_automata/'
    scripts = 'scripts/src/main/java/io/github/fate_grand_automata/scripts/'
    ui = app + 'ui/home/Home.kt'
    script = scripts + 'modules/Battle.kt'

    def test_ordinary_changes_and_beta_can_share_a_build(self):
        for path in (self.ui, self.script, self.app + 'widget/ApWidget.kt',
                     self.app + 'ui/prefs/Preference.kt', self.app + 'util/ScriptMessages.kt',
                     self.app + 'capture/EventMissionProgressReader.kt', self.app + 'capture/RouletteLine.kt',
                     'app/src/main/res/values-ko/strings.xml',
                     'app/src/main/assets/JP/Support.png', 'scripts/src/test/resources/game.png',
                     'docs/reference-images/kr.png', 'tools/templates/crop.py'):
            with self.subTest(path=path):
                self.assertEqual(g.plan([path, 'docs/help.md']), 'beta')
                self.assertEqual(g.plan([path, 'version.properties'], beta_only=True), 'beta')

    def test_app_checks_do_not_require_the_rust_suite(self):
        for path in (self.app + 'capture/Network.kt', self.app + 'update/Install.kt',
                     self.app + 'ui/home/BackupMigration.kt', self.app + 'ui/Store.kt',
                     self.scripts + 'capture/Parser.kt', self.scripts + 'prefs/Wire.kt',
                     self.app + 'imaging/MediaProjectionMirror.kt', self.app + 'runner/ScreenshotServiceHolder.kt',
                     self.scripts + 'models/SpamConfig.kt', self.app + 'runner/ScriptRunnerService.kt',
                     self.app + 'runner/ScriptRunnerServiceController.kt', self.app + 'runner/ProjectionRestart.kt',
                     self.app + 'ui/ProjectionConsentActivity.kt', self.app + 'ui/main/MainScreenViewModel.kt',
                     'libautomata/src/main/java/io/github/lib_automata/ScreenshotManager.kt',
                     'app/src/main/AndroidManifest.xml', 'app/src/main/res/xml/file_paths.xml',
                     'prefs/src/main/java/Persist.kt'):
            with self.subTest(path=path):
                self.assertEqual(g.plan([self.ui, 'version.properties', path], beta_only=True), 'app')

    def test_rust_or_unknown_inputs_win_in_a_mixed_beta_in_either_order(self):
        for path in ('native/fga-ffi/src/lib.rs', self.app + 'sensing/Reader.kt',
                     self.scripts + 'modules/NativeBridge.kt', self.scripts + 'modules/JniReader.kt',
                     self.scripts + 'modules/FfiBridge.kt', self.app + 'runner/ScriptManager.kt',
                     'app/build.gradle.kts', 'app/proguard-rust.pro', 'tools/ci/ci_gate.py',
                     '.github/workflows/engine-apk.yml', 'unknown.kt', 'native/AGENTS.md'):
            paths = [self.ui, 'version.properties', 'app/src/main/AndroidManifest.xml', path]
            with self.subTest(path=path):
                self.assertEqual(g.plan(paths, beta_only=True), 'full')
                self.assertEqual(g.plan(paths[::-1], beta_only=True), 'full')

    def test_only_a_verified_beta_bump_can_skip_all_builds(self):
        version = 'version.properties'
        self.assertEqual(g.plan([version], beta_only=True), 'version')
        self.assertEqual(g.plan([version, 'docs/x.md'], beta_only=True), 'beta')
        self.assertEqual(g.plan([version]), 'full')
        self.assertEqual(g.plan([version, self.script]), 'full')
        self.assertEqual(g.plan(['docs/x.md']), 'docs')
        self.assertEqual(g.plan([]), 'full')

    def test_a_missing_shared_build_diff_requires_full_ci(self):
        for path in ('build.gradle.kts', 'gradle/libs.versions.toml', 'gradle/wrapper/gradle-wrapper.jar'):
            self.assertEqual(g.plan([path]), 'full', path)
        self.assertEqual(g.plan([self.ui], revisions=['invalid']), 'full')

    def test_cli_untrusted_lists_cannot_skip_builds(self):
        for data in (b'', b'docs/file.md', b'app/src/test/x\xff.kt\0', b'docs/\xff.md\0', b'docs/a.md\0\0'):
            result = subprocess.check_output([sys.executable, SCRIPT, 'plan'], input=data)
            self.assertEqual(result.strip(), b'full', data)

    def test_app_packages_cover_other_class_names_and_screen_only_edits(self):
        src = self.app + 'ui/home/'
        tests = src.replace('/main/', '/test/')
        package = 'io.github.fate_grand_automata.ui.home'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            folder = root / tests
            folder.mkdir(parents=True)
            for name in ('HomeBlocksLogicTest', 'WidgetScreenshotTest', 'Fixture'):
                (folder / (name + '.kt')).write_text(f'package {package}\nclass {name}\n', encoding='utf8')
            with (folder / 'HomeBlocksLogicTest.kt').open('a', encoding='utf8') as f:
                f.write('class EventProgressLineTest\nclass EventRouletteLineTest\n')
            self.assertEqual(g.app_tests([tests + 'HomeBlocksLogicTest.kt'], root), package)
            self.assertEqual(g.app_tests([tests + 'WidgetScreenshotTest.kt'], root), package)
            self.assertEqual(g.app_tests([src + 'Home.kt', tests + 'HomeBlocksLogicTest.kt'], root), package)
            self.assertEqual(g.app_tests([src + 'Unrelated.kt'], root), package)
            self.assertEqual(g.app_tests([self.script, self.app + 'ui/empty/Screen.kt'], root), 'none')
            for path in (tests + 'DeletedTest.kt', tests + 'Fixture.kt', 'app/src/test/resources/test.json'):
                self.assertEqual(g.app_tests([path], root), 'all', path)
            (folder / 'MisplacedTest.kt').write_text('package another.folder\nclass MisplacedTest\n', encoding='utf8')
            self.assertEqual(g.app_tests([tests + 'MisplacedTest.kt'], root), 'all')

    def test_new_screenshot_only_package_does_not_pass_an_empty_gradle_filter(self):
        tests = self.app.replace('/main/', '/test/') + 'ui/screen/'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            path = tests + 'OnlyScreenshotTest.kt'
            (root / tests).mkdir(parents=True)
            (root / path).write_text('package io.github.fate_grand_automata.ui.screen\n'
                                     'class OnlyScreenshotTest\n', encoding='utf8')
            self.assertEqual(g.app_tests([path], root), 'all')

    def test_focused_gradle_arguments(self):
        base = ['./gradlew', '-I', 'tools/ci/robolectric-offline.init.gradle',
                ':prefs:testCiUnitTest', ':scripts:test', ':libautomata:test']
        self.assertEqual(g.beta_command('none'), base)
        self.assertEqual(g.beta_command('all'), base + [':app:testCiUnitTest'])
        home = 'io.github.fate_grand_automata.ui.home'
        widget = 'io.github.fate_grand_automata.widget'
        self.assertEqual(g.beta_command(home + ' ' + widget), base + [
            ':app:testCiUnitTest', '--tests', home + '.*', '--tests', widget + '.*'])
        for value in ('', 'Test;echo hello', 'bad', '--dry-run', '*', home + '.*', 'io.github..ui'):
            with self.assertRaises(ValueError):
                g.beta_command(value)


class GateTest(unittest.TestCase):
    def test_all_conclusions_and_attestations(self):
        results = ('success', 'failure', 'cancelled', 'skipped', '')
        levels = ('beta', 'app', 'full', '', 'invalid')
        passing = {t for t in itertools.product(results, ('docs', 'version', 'beta', 'app', 'full', '', 'invalid'),
                                                results, results, results, levels, levels) if g.gate_ok(*t)}
        self.assertEqual(passing, {
            ('success', 'docs', 'skipped', 'skipped', 'skipped', '', ''),
            ('success', 'version', 'skipped', 'skipped', 'skipped', '', ''),
            ('success', 'beta', 'success', 'skipped', 'success', 'beta', 'beta'),
            ('success', 'app', 'success', 'skipped', 'success', 'full', 'full'),
            ('success', 'full', 'success', 'success', 'success', 'full', 'full'),
        })

    def test_cli_exit_codes(self):
        def rc(*a):
            return subprocess.run([sys.executable, SCRIPT, 'gate', *a], capture_output=True).returncode
        self.assertEqual(rc('success', 'docs', 'skipped', 'skipped', 'skipped', '', ''), 0)
        self.assertEqual(rc('success', 'version', 'skipped', 'skipped', 'skipped', '', ''), 0)
        self.assertEqual(rc('success', 'beta', 'success', 'skipped', 'success', 'beta', 'beta'), 0)
        self.assertEqual(rc('success', 'app', 'success', 'skipped', 'success', 'full', 'full'), 0)
        self.assertEqual(rc('success', 'app', 'success', 'skipped', 'success', 'full', 'beta'), 1)
        self.assertEqual(rc('success', 'full', 'success', 'skipped', 'success', 'full', 'full'), 1)
        full = ('success', 'full', 'success', 'success', 'success', 'full', 'full')
        self.assertEqual(rc(*full), 0)
        self.assertEqual(rc(*full[:-1], 'beta'), 1)
        self.assertEqual(rc(*full[:-1]), 2)
        self.assertEqual(rc(*full, 'extra'), 2)
        self.assertEqual(rc(), 2)


if __name__ == '__main__':
    unittest.main()
