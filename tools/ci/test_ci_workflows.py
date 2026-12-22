import os
import re
import shutil
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(__file__))
import ci_gate as g

HERE = os.path.dirname(os.path.abspath(__file__))
WORKFLOWS = os.path.join(HERE, '..', '..', '.github', 'workflows')
MAIN_CI = os.path.join(WORKFLOWS, 'main-ci.yml')
NATIVE_CI = os.path.join(WORKFLOWS, 'native-ci.yml')
ENGINE_CI = os.path.join(WORKFLOWS, 'engine-apk.yml')
REPO = os.path.join(HERE, '..', '..')
GATE_SCRIPT = os.path.join(HERE, 'ci_gate.py')


def read(path):
    with open(path, encoding='utf-8', newline='') as f:
        return f.read().replace('\r\n', '\n')


def strip_comments(text):
    out = []
    for line in text.split('\n'):
        if line.strip().startswith('#'):
            continue
        out.append(re.sub(r'\s+#.*$', '', line))
    return '\n'.join(out)


def job_block(text, name):
    lines = strip_comments(text).split('\n')
    try:
        start = lines.index('  %s:' % name)
    except ValueError:
        raise AssertionError('job %r not found' % name)
    end = len(lines)
    for i in range(start + 1, len(lines)):
        if re.match(r'^  \S', lines[i]) or re.match(r'^\S', lines[i]):
            end = i
            break
    return '\n'.join(lines[start:end]).rstrip('\n')


def top_level_block(text, key):
    lines = strip_comments(text).split('\n')
    try:
        start = lines.index('%s:' % key)
    except ValueError:
        raise AssertionError('top-level key %r not found' % key)
    block = []
    for line in lines[start + 1:]:
        if line.strip() == '':
            if block:
                break
            continue
        if not line.startswith(' '):
            break
        block.append(line.strip())
    return block


def classify_run_block(main_ci_text):
    lines = main_ci_text.split('\n')
    steps = []
    current = None
    for line in lines:
        if line.startswith('      - '):
            current = [line]
            steps.append(current)
        elif current is not None:
            current.append(line)
    found = [s for s in steps if any(l.strip() == 'id: classify' for l in s)]
    if len(found) != 1:
        raise AssertionError('expected one step with id: classify, found %d' % len(found))
    step = found[0]
    idx = [i for i, l in enumerate(step) if l == '        run: |']
    if len(idx) != 1:
        raise AssertionError('the classify step has no "run: |" block')
    body = []
    for line in step[idx[0] + 1:]:
        if line.strip() == '':
            body.append('')
        elif line.startswith('          '):
            body.append(line[10:])
        else:
            break
    script = '\n'.join(body).strip('\n')
    if 'GITHUB_OUTPUT' not in script:
        raise AssertionError('the classify run block does not write GITHUB_OUTPUT')
    return script + '\n'


def job_steps(main_ci_text, job):
    lines = job_block(main_ci_text, job).split('\n')
    steps = []
    for line in lines:
        if line.startswith('      - '):
            steps.append([line])
        elif steps:
            steps[-1].append(line)
    return steps


def step_named(steps, name):
    found = [s for s in steps if s[0].strip() in ('- name: ' + name, '- name: "%s"' % name)]
    if len(found) != 1:
        raise AssertionError('expected one step named %r, found %d' % (name, len(found)))
    return found[0]


def step_script(step):
    idx = [i for i, l in enumerate(step) if l == '        run: |']
    if len(idx) != 1:
        raise AssertionError('the step has no "run: |" block')
    body = []
    for line in step[idx[0] + 1:]:
        if line.strip() == '':
            body.append('')
        elif line.startswith('          '):
            body.append(line[10:])
        else:
            break
    return '\n'.join(body).strip('\n') + '\n'


def parse_paths_filters(text):
    lines = text.split('\n')
    result = []
    i = 0
    while i < len(lines):
        m = re.match(r'^(\s*)paths(-ignore)?:(.*)$', lines[i])
        if not m:
            i += 1
            continue
        indent = len(m.group(1))
        if m.group(2):
            raise AssertionError('paths-ignore is not supported: %r' % lines[i])
        if re.sub(r'\s*#.*$', '', m.group(3)).strip() != '':
            raise AssertionError('paths must be a block list: %r' % lines[i])
        items = []
        i += 1
        while i < len(lines):
            line = lines[i]
            stripped = line.strip()
            if stripped == '' or stripped.startswith('#'):
                i += 1
                continue
            if len(line) - len(line.lstrip(' ')) <= indent:
                break
            item = re.match(
                r'''^\s*-\s+(?:'([^']*)'|"([^"]*)"|([^\s'"#][^\s#]*))\s*(?:#.*)?$''', line)
            if not item:
                raise AssertionError('cannot parse a paths entry: %r' % line)
            items.append(next(v for v in item.groups() if v is not None))
            i += 1
        result.append(items)
    return result


def need_tool(case, name):
    if shutil.which(name) is None:
        case.fail('%s is not on PATH; this test needs it and must not be skipped' % name)


class PathsParserTest(unittest.TestCase):
    def test_quoting_styles_and_comments(self):
        text = ("on:\n  push:\n    paths:\n      - 'a/**'  # why\n      - \"b/**\"\n"
                "      # a comment line\n      - c/**\n  other:\n    x: 1\n")
        self.assertEqual(parse_paths_filters(text), [['a/**', 'b/**', 'c/**']])

    def test_unreadable_entries_fail(self):
        for bad in ("      - 'a' 'b'\n", "      - \n", "      - {a: b}\n", "      key: v\n"):
            with self.assertRaises(AssertionError, msg=bad):
                parse_paths_filters('on:\n  push:\n    paths:\n' + bad)
        with self.assertRaises(AssertionError):
            parse_paths_filters("on:\n  push:\n    paths: ['a']\n")
        with self.assertRaises(AssertionError):
            parse_paths_filters("on:\n  push:\n    paths-ignore:\n      - 'a'\n")


class NativePathsTest(unittest.TestCase):
    def test_every_paths_filter_equals_native_patterns(self):
        filters = parse_paths_filters(read(NATIVE_CI))
        self.assertTrue(filters, 'no paths: filter found in native-ci.yml')
        for items in filters:
            self.assertEqual(sorted(items), sorted(g.NATIVE_PATTERNS))

    def test_the_only_paths_filter_belongs_to_push(self):
        text = strip_comments(read(NATIVE_CI))
        on_block = text[text.index('\non:\n'):text.index('\npermissions:\n')]
        self.assertEqual(on_block.count('paths:'), 1)
        self.assertRegex(on_block, r'(?s)\n  push:\n    branches: \[main\]\n    paths:\n')
        self.assertRegex(on_block, r'\n  workflow_call:\n')
        self.assertRegex(on_block, r'\n  workflow_dispatch:\n')
        self.assertNotRegex(on_block, r'\n  pull_request')


def github_paths_match(patterns, path):
    matched = False
    for pattern in patterns:
        negated = pattern.startswith('!')
        if g._glob_to_regex(pattern[1:] if negated else pattern).match(path):
            matched = not negated
    return matched


class EnginePathsTest(unittest.TestCase):

    def filters(self):
        filters = parse_paths_filters(read(ENGINE_CI))
        self.assertEqual(len(filters), 1, 'expected one paths: filter in engine-apk.yml')
        return filters[0]

    def test_filter_is_code_classification(self):
        self.assertEqual(self.filters(),
                         ['**'] + ['!' + p for p in g.DOC_PATTERNS] + list(g.CODE_PATTERNS) + list(g.NATIVE_PATTERNS))

    def test_filter_agrees_with_classify_on_every_tracked_file_and_samples(self):
        r = subprocess.run(['git', 'ls-files', '-z'], cwd=REPO, capture_output=True)
        self.assertEqual(r.returncode, 0, r.stderr)
        paths = [p for p in r.stdout.decode('utf-8', 'surrogateescape').split('\0') if p]
        self.assertGreater(len(paths), 100)
        paths += ['README.md', 'docs/a.md', 'native/AGENTS.md', 'native/README.md', 'sub/AGENTS.md',
                  'app/src/A.kt', '.github/workflows/engine-apk.yml', '.gitattributes', 'wiki/x/y.png',
                  'app/README.md', 'LICENSE', 'LICENSE.txt', 'docs/reference-images/Jp/x.png',
                  'docs/reference-images/cases/a.json', 'docs/qa/x.md']
        patterns = self.filters()
        for path in paths:
            self.assertEqual(github_paths_match(patterns, path), g.needs_build([path]), path)

    def test_the_only_paths_filter_belongs_to_push(self):
        text = strip_comments(read(ENGINE_CI))
        on_block = text[text.index('\non:\n'):text.index('\npermissions:\n')]
        self.assertEqual(on_block.count('paths:'), 1)
        self.assertRegex(on_block, r'(?s)\n  push:\n    branches: \[main\]\n    paths:\n')
        self.assertRegex(on_block, r'\n  workflow_call:\n')
        self.assertNotRegex(on_block, r'\n  pull_request')

    def test_github_paths_match(self):
        self.assertTrue(github_paths_match(['**', '!docs/**', 'docs/x/**'], 'docs/x/a'))
        self.assertFalse(github_paths_match(['**', '!docs/**'], 'docs/a'))
        self.assertTrue(github_paths_match(['**', '!docs/**'], 'app/a'))


class EngineApkJobTest(unittest.TestCase):
    def setUp(self):
        self.job = job_block(read(ENGINE_CI), 'engine-apk')

    def test_uses_the_pinned_ndk_only(self):
        self.assertNotIn('ANDROID_NDK_LATEST_HOME', self.job)
        self.assertIn('native/ndk-version.txt', self.job)
        self.assertIn('test "$revision" = "$NDK_VERSION"', self.job)
        self.assertIn('echo "ANDROID_NDK_HOME=$NDK_DIR" >> "$GITHUB_ENV"', self.job)

    def test_builds_and_checks_the_beta(self):
        self.assertIn('./gradlew :app:assembleBeta -PfgaDebugSigning=true', self.job)
        self.assertIn('python3 tools/ci/apk_check.py beta "$@"', self.job)

    def steps(self):
        out = []
        for line in self.job.split('\n'):
            if line.startswith('      - '):
                out.append([line])
            elif out:
                out[-1].append(line)
        return ['\n'.join(s) for s in out]

    def one_step(self, steps, needle):
        found = [i for i, s in enumerate(steps) if needle in s]
        self.assertEqual(len(found), 1, 'expected one step with %r, found %d' % (needle, len(found)))
        return found[0]

    def test_builds_and_checks_both_forms_in_order(self):
        steps = self.steps()
        beta_build = self.one_step(steps, ':app:assembleBeta')
        beta_check = self.one_step(steps, 'apk_check.py beta')
        stable_build = self.one_step(steps, ':app:assembleCi')
        stable_check = self.one_step(steps, 'apk_check.py stable')
        self.assertLess(beta_build, beta_check)
        self.assertLess(beta_check, stable_build)
        self.assertLess(stable_build, stable_check)
        modes = re.findall(r'apk_check\.py (\S+)', self.job)
        self.assertEqual(sorted(modes), ['beta', 'stable'])

        model = '"-Pfga.ocr.model=$HOME/fga-ocr-model/$MODEL_FILE"'
        for i, task in ((beta_build, ':app:assembleBeta'), (stable_build, ':app:assembleCi')):
            runs = re.findall(r'run: (\./gradlew .*)', steps[i])
            self.assertEqual(len(runs), 1, steps[i])
            args = runs[0].split()
            self.assertEqual(args[:2], ['./gradlew', task])
            self.assertIn('-PfgaDebugSigning=true', args)
            self.assertIn(model, runs[0])
            self.assertIn('MODEL_FILE: ${{ steps.model.outputs.file }}', steps[i])
            # #795
            self.assertIn('"-Pfga.ocr.model.kr=$HOME/fga-ocr-model/$KR_MODEL_FILE"', runs[0])
            self.assertIn('KR_MODEL_FILE: ${{ steps.model.outputs.kr_file }}', steps[i])
        self.assertIn('-Pfga.native=true', re.findall(r'run: (\./gradlew .*)', steps[stable_build])[0].split())
        self.assertNotIn('fga.native', steps[beta_build])

        self.assertIn('app/build/outputs/apk/beta/', steps[beta_check])
        self.assertNotIn('outputs/apk/ci', steps[beta_check])
        self.assertIn('dir=app/build/outputs/apk/ci\n', steps[stable_check])
        self.assertIn('apk="$dir/app-ci.apk"', steps[stable_check])
        self.assertIn('[ "$found" = "$apk" ]', steps[stable_check])
        self.assertIn('python3 tools/ci/apk_check.py stable "$apk"', steps[stable_check])
        self.assertNotIn('apk/beta', steps[stable_check])

    def test_only_stable_build_and_check_can_be_switched_off(self):
        steps = self.steps()
        builds = [self.one_step(steps, ':app:assembleBeta'), self.one_step(steps, ':app:assembleCi')]
        checks = [self.one_step(steps, 'apk_check.py beta'), self.one_step(steps, 'apk_check.py stable')]
        for i in builds + checks:
            self.assertNotRegex(steps[i], r'(?m)^\s*(?:-\s+)?continue-on-error\s*:', steps[i])
            condition = re.findall(r'(?m)^        if: (.*)$', steps[i])
            stable = "inputs.beta_only != true && needs.push-plan.outputs.plan != 'beta'"
            self.assertEqual(condition, [stable] if i in (builds[1], checks[1]) else [])
        self.assertIn('      beta_only:\n        type: boolean\n        default: false', read(ENGINE_CI))
        for key in ('zipalign', 'llvm-readelf', 'seeds.txt'):
            self.assertNotIn('        if:', steps[self.one_step(steps, key)])
        for i in checks:
            lines = steps[i].split('\n')
            self.assertEqual(lines.count('        run: |'), 1, steps[i])
            script = [l.strip() for l in lines[lines.index('        run: |') + 1:] if l.strip()]
            self.assertEqual(script[:1], ['set -eu'], steps[i])
        self.assertEqual(self.job.count('\n    steps:\n'), 1)
        header = self.job.split('\n    steps:\n')[0]
        self.assertNotRegex(header, r'(?m)^\s*continue-on-error\s*:', header)


class MainCiSpotlessTest(unittest.TestCase):
    def test_spotless_check_runs_before_the_unit_tests_in_the_build_job(self):
        job = job_block(read(MAIN_CI), 'test-and-build')
        self.assertRegex(job, r'run: \./gradlew spotlessCheck\s*\n')
        self.assertLess(job.index('./gradlew spotlessCheck'), job.index(':app:testCiUnitTest'))
        self.assertLess(job.index('./gradlew spotlessCheck'), job.index(':app:assembleCi'))

    def test_the_step_cannot_be_switched_off_and_follows_setup_gradle(self):
        job = job_block(read(MAIN_CI), 'test-and-build')
        steps = re.split(r'(?m)^      - (?=\S)', job.split('\n    steps:\n')[1])
        (step,) = [x for x in steps if './gradlew spotlessCheck' in x]
        self.assertNotRegex(step, r'(?m)^\s*(?:-\s+)?continue-on-error\s*:')
        self.assertNotRegex(step, r'(?m)^\s*(?:-\s+)?if\s*:')
        self.assertNotIn('|| true', step)
        setup = [i for i, x in enumerate(steps) if x.startswith('uses: gradle/actions/setup-gradle@')]
        self.assertEqual(len(setup), 1)
        self.assertLess(setup[0], steps.index(step))


class MainCiApkCheckTest(unittest.TestCase):
    def test_checks_the_ci_apk_without_engine_and_scan(self):
        job = job_block(read(MAIN_CI), 'test-and-build')
        self.assertRegex(job, r'run: \./gradlew :app:assembleCi\s*\n')
        self.assertIn('python3 tools/ci/apk_check.py absent "$@"', job)

    def test_every_apk_check_call_names_a_mode_the_script_has(self):
        sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
        import apk_check
        for path in (MAIN_CI, ENGINE_CI):
            modes = re.findall(r'apk_check\.py (\S+) ', strip_comments(read(path)))
            self.assertTrue(modes, path)
            for mode in modes:
                self.assertIn(mode, apk_check.MODES, path)

    def test_ndk_pin_file_names_one_version(self):
        with open(os.path.join(REPO, 'native', 'ndk-version.txt'), encoding='utf-8') as f:
            lines = [l.strip() for l in f if l.strip() and not l.startswith('#')]
        self.assertEqual(len(lines), 1, lines)
        self.assertRegex(lines[0], r'^[0-9]+\.[0-9]+\.[0-9]+$')

    def test_cargo_ndk_version_equal_in_both_workflows(self):
        def version(path):
            found = re.findall(r'(?m)^  CARGO_NDK_VERSION: (\S+)$', strip_comments(read(path)))
            self.assertEqual(len(found), 1, path)
            return found[0]
        self.assertEqual(version(NATIVE_CI), version(ENGINE_CI))


class NativeCiSettingsTest(unittest.TestCase):
    def test_concurrency_group_and_cancel(self):
        for path, prefix in ((NATIVE_CI, 'native-ci-'), (ENGINE_CI, 'engine-apk-')):
            block = top_level_block(read(path), 'concurrency')
            groups = [l for l in block if l.startswith('group:')]
            self.assertEqual(len(groups), 1, block)
            value = groups[0][len('group:'):].strip()
            self.assertTrue(value.startswith(prefix), value)
            for part in ('github.workflow', 'github.event_name', 'github.ref'):
                self.assertIn(part, value)
            self.assertIn('cancel-in-progress: true', block)

    def test_permissions_equal_in_all_three_workflows(self):
        main = top_level_block(read(MAIN_CI), 'permissions')
        self.assertEqual(main, ['contents: read'])
        for path in (NATIVE_CI, ENGINE_CI):
            self.assertEqual(top_level_block(read(path), 'permissions'), main, path)
        jobs = {MAIN_CI: ('native', 'engine-apk', 'gate', 'changes', 'test-and-build'),
                NATIVE_CI: ('rust',), ENGINE_CI: ('engine-apk', 'push-plan')}
        for path, names in jobs.items():
            for name in names:
                self.assertNotIn('permissions:', job_block(read(path), name), (path, name))

    def test_native_ci_holds_only_the_rust_job(self):
        text = strip_comments(read(NATIVE_CI))
        jobs = re.findall(r'(?m)^  ([A-Za-z0-9_-]+):$', text[text.index('\njobs:\n'):])
        self.assertEqual(jobs, ['rust'])


ROBOLECTRIC_CACHE = os.path.join(WORKFLOWS, 'robolectric-cache.yml')
ROBOLECTRIC_KEY = "key: robolectric-android-all-${{ hashFiles('tools/ci/robolectric_android_all.json') }}"


class RobolectricCacheTest(unittest.TestCase):
    # #658

    @classmethod
    def setUpClass(cls):
        cls.job = job_block(read(MAIN_CI), 'test-and-build')
        cls.save_text = strip_comments(read(ROBOLECTRIC_CACHE))

    def position(self, needle):
        i = self.job.find(needle)
        self.assertNotEqual(i, -1, '%r missing from test-and-build' % needle)
        return i

    def test_the_pull_request_job_restores_and_never_saves(self):
        self.assertRegex(
            self.job,
            r'uses: actions/cache/restore@[0-9a-f]{40}\n\s+with:\n\s+path: \$\{\{ env\.ROBOLECTRIC_OFFLINE_DIR \}\}')
        self.assertIn(ROBOLECTRIC_KEY, self.job)
        self.assertNotRegex(self.job, r'actions/cache@')
        self.assertNotRegex(self.job, r'actions/cache/save@')

    def test_jars_are_filled_after_the_restore_and_before_the_tests(self):
        restore = self.position('actions/cache/restore@')
        fill = self.position('tools/ci/robolectric_offline.py prefetch "$ROBOLECTRIC_OFFLINE_DIR"')
        tests = self.position('./gradlew -I tools/ci/robolectric-offline.init.gradle :app:testCiUnitTest')
        self.assertLess(restore, fill)
        self.assertLess(fill, tests)

    def test_the_unit_tests_run_offline(self):
        self.assertRegex(self.job, r'ROBOLECTRIC_OFFLINE_DIR: /home/runner/\S+')
        init = read(os.path.join(HERE, 'robolectric-offline.init.gradle'))
        self.assertIn("'robolectric.offline', 'true'", init)
        self.assertIn("'robolectric.dependency.dir'", init)
        self.assertIn("System.getenv('ROBOLECTRIC_OFFLINE_DIR')", init)

    def test_main_saves_with_the_same_key_and_the_same_directory(self):
        text = self.save_text
        self.assertRegex(text, r'uses: actions/cache@[0-9a-f]{40}\n\s+with:\n\s+path: \$\{\{ env\.ROBOLECTRIC_OFFLINE_DIR \}\}')
        self.assertIn(ROBOLECTRIC_KEY, text)
        main_dir = re.search(r'ROBOLECTRIC_OFFLINE_DIR: (\S+)', text).group(1)
        pr_dir = re.search(r'ROBOLECTRIC_OFFLINE_DIR: (\S+)', self.job).group(1)
        self.assertEqual(main_dir, pr_dir)
        self.assertLess(text.index('actions/cache@'), text.index('robolectric_offline.py prefetch'))

    def test_the_main_workflow_runs_on_main_only_with_read_permission(self):
        text = self.save_text
        self.assertRegex(text, r"push:\n\s+branches: \[main\]\n\s+paths:\n\s+- 'tools/ci/robolectric_android_all\.json'")
        self.assertIn('workflow_dispatch:', text)
        self.assertNotIn('pull_request', text)
        self.assertEqual(top_level_block(read(ROBOLECTRIC_CACHE), 'permissions'), ['contents: read'])

    def test_the_main_workflow_is_not_part_of_the_gate(self):
        gate = job_block(read(MAIN_CI), 'gate')
        self.assertNotIn('robolectric', gate.lower())
        self.assertNotIn('robolectric-cache', strip_comments(read(MAIN_CI)))


ANDROID_LINT = os.path.join(WORKFLOWS, 'android-lint.yml')
ALL_WORKFLOWS = sorted(
    os.path.join(WORKFLOWS, n) for n in os.listdir(WORKFLOWS) if n.endswith('.yml'))


class LintCacheTest(unittest.TestCase):
    # #698

    @classmethod
    def setUpClass(cls):
        cls.raw = read(ANDROID_LINT)
        cls.text = strip_comments(cls.raw)
        cls.job = job_block(cls.raw, 'lint')

    def test_the_gradle_cache_is_read_only_everywhere_but_on_main(self):
        self.assertRegex(
            self.job,
            r"uses: gradle/actions/setup-gradle@[0-9a-f]{40}\n\s+with:\n\s+cache-read-only: \$\{\{ github\.ref != 'refs/heads/main' \}\}")
        self.assertNotRegex(self.job, r'actions/cache(/save)?@')

    def test_a_push_to_main_runs_lint_when_dependencies_change(self):
        self.assertRegex(self.text, r'(?m)^  push:\n    branches: \[main\]\n    paths:\n')
        pull_request, push = parse_paths_filters(self.raw)
        for needed in ('gradle/**', '**/build.gradle.kts', 'settings.gradle.kts', 'gradle.properties',
                       '.github/workflows/android-lint.yml'):
            self.assertIn(needed, push)
        self.assertNotIn('app/**', push)
        self.assertIn('app/**', pull_request)
        self.assertIn('workflow_dispatch:', self.text)

    def test_the_lint_entry_leaves_out_the_build_cache(self):
        self.assertRegex(self.job, r'gradle-home-cache-excludes: \|\n\s+caches/build-cache-1\n')

    def test_a_pull_request_never_shares_a_concurrency_group_with_a_push(self):
        group = [l for l in top_level_block(self.raw, 'concurrency') if l.startswith('group:')]
        self.assertEqual(len(group), 1)
        self.assertNotIn('head.ref', group[0])
        self.assertIn('github.event.pull_request.number', group[0])
        self.assertIn('github.ref', group[0])

    def test_the_main_run_is_never_cancelled(self):
        block = top_level_block(self.raw, 'concurrency')
        self.assertIn("cancel-in-progress: ${{ github.event_name == 'pull_request' }}", block)

    def test_lint_keeps_its_command_and_adds_no_permission(self):
        self.assertIn('./gradlew :app:lintCi :prefs:lintCi', self.job)
        self.assertEqual(top_level_block(self.raw, 'permissions'), ['contents: read'])
        self.assertNotIn('permissions:', self.job)

    def test_every_action_is_pinned_to_a_commit(self):
        for path in ALL_WORKFLOWS:
            for line in strip_comments(read(path)).split('\n'):
                m = re.match(r'^\s*(?:-\s+)?uses:\s*(\S+)', line)
                if m and not m.group(1).startswith('./'):
                    self.assertRegex(m.group(1), r'@[0-9a-f]{40}$', (path, line))

    def test_lint_is_not_part_of_the_gate(self):
        self.assertNotIn('android-lint', strip_comments(read(MAIN_CI)))


GRADLE_CACHE = os.path.join(WORKFLOWS, 'main-ci-gradle-cache.yml')


def top_level_name(text):
    m = re.search(r'(?m)^name: (.+?)\s*$', text)
    if not m:
        raise AssertionError('no top-level name')
    return m.group(1)


class MainCiGradleCacheTest(unittest.TestCase):
    # #701

    @classmethod
    def setUpClass(cls):
        cls.main_raw = read(MAIN_CI)
        cls.raw = read(GRADLE_CACHE)
        cls.text = strip_comments(cls.raw)
        cls.pr_job = job_block(cls.main_raw, 'test-and-build')
        cls.job = job_block(cls.raw, 'test-and-build')

    def test_the_key_parts_equal_the_pull_request_job(self):
        self.assertEqual(top_level_name(self.raw), top_level_name(self.main_raw))
        self.assertNotRegex(self.pr_job, r'matrix|workflow-job-context')
        self.assertNotRegex(self.job, r'matrix|workflow-job-context')

    def test_the_pull_request_job_never_saves(self):
        setup = re.search(r'uses: gradle/actions/setup-gradle@[0-9a-f]{40}[^\n]*(?:\n\s+with:(?:\n\s{10,}[^\n]*)*)?', self.pr_job)
        self.assertIsNotNone(setup)
        self.assertNotRegex(setup.group(0), r'cache-read-only|cache-write-only|cache-overwrite')
        self.assertNotRegex(self.pr_job, r'actions/cache@|actions/cache/save@')

    def test_setup_gradle_is_the_same_commit_in_both(self):
        pin = r'gradle/actions/setup-gradle@([0-9a-f]{40})'
        self.assertEqual(re.search(pin, self.pr_job).group(1), re.search(pin, self.job).group(1))

    def test_main_saves_only_on_main_and_leaves_out_the_build_cache(self):
        self.assertRegex(
            self.job,
            r"uses: gradle/actions/setup-gradle@[0-9a-f]{40}\n\s+with:\n\s+cache-read-only: \$\{\{ github\.ref != 'refs/heads/main' \}\}\n\s+gradle-home-cache-excludes: \|\n\s+caches/build-cache-1\n")

    def test_it_runs_on_a_push_to_main_for_dependency_paths_and_on_demand_only(self):
        self.assertRegex(self.text, r'(?m)^  push:\n    branches: \[main\]\n    paths:\n')
        self.assertNotIn('pull_request', self.text)
        self.assertIn('workflow_dispatch:', self.text)
        (push,) = parse_paths_filters(self.raw)
        (_, lint_push) = parse_paths_filters(read(ANDROID_LINT))
        self.assertEqual(sorted(p for p in push if not p.startswith('.github/')),
                         sorted(p for p in lint_push if not p.startswith('.github/')))
        self.assertIn('.github/workflows/main-ci-gradle-cache.yml', push)
        self.assertNotIn('app/**', push)

    def test_the_run_is_never_cancelled_and_needs_only_read_permission(self):
        self.assertIn('cancel-in-progress: false', top_level_block(self.raw, 'concurrency'))
        self.assertEqual(top_level_block(self.raw, 'permissions'), ['contents: read'])
        self.assertNotIn('permissions:', self.job)

    def test_it_resolves_every_test_task_but_does_not_run_the_suite(self):
        run = re.search(r'run: >-\n((?:\s{10,}\S[^\n]*\n?)+)', self.job)
        self.assertIsNotNone(run)
        words = run.group(1).split()
        self.assertEqual(words[0], './gradlew')
        tasks = [w for w in words[1:] if w.startswith(':')]
        pr_tasks = re.search(r'\./gradlew -I \S+ ((?::\S+ ?)+)', self.pr_job).group(1).split()
        self.assertEqual(tasks, pr_tasks)
        modules = {':app:testCiUnitTest': 'app', ':prefs:testCiUnitTest': 'prefs', ':scripts:test': 'scripts'}
        for task, module in modules.items():
            i = words.index(task)
            self.assertEqual(words[i + 1], '--tests', task)
            cls = words[i + 2].strip("'").lstrip('*')
            found = [f for _, _, fs in os.walk(os.path.join(REPO, module, 'src', 'test'))
                     for f in fs if f == cls + '.kt']
            self.assertTrue(found, 'test class %s of %s does not exist' % (cls, module))
        self.assertNotIn('assembleCi', self.job)

    def test_it_also_resolves_what_build_ci_apk_needs(self):
        # #769
        runs = [r for r in re.findall(r'(?m)^\s+run: (\./gradlew [^\n]+)$', self.job) if 'spotless' not in r]
        self.assertEqual(len(runs), 1)
        words = runs[0].split()
        self.assertEqual(words[0], './gradlew')
        self.assertEqual(words[1:], [':app:produceCiComposeMapping', ':app:lintVitalAnalyzeCi'])
        self.assertLess(self.job.index('Resolve what the unit tests need'), self.job.index('Resolve what Build CI APK needs'))
        self.assertNotRegex(self.job, r'(?i)retry|continue-on-error|\|\||until ')

    def test_it_also_resolves_what_spotless_check_needs(self):
        self.assertRegex(self.job, r'- name: Resolve what spotlessCheck needs\n\s+run: \./gradlew spotlessCheck(?:\n|$)')
        self.assertLess(self.job.index('Resolve what Build CI APK needs'), self.job.index('Resolve what spotlessCheck needs'))
        step = self.job[self.job.index('- name: Resolve what spotlessCheck needs'):]
        self.assertNotRegex(step, r'(?i)continue-on-error|\bif\s*:|\|\||--offline')

    def test_it_is_not_part_of_the_gate_and_main_ci_still_has_no_push_to_main(self):
        main = strip_comments(self.main_raw)
        self.assertNotIn('gradle-cache', main)
        self.assertRegex(main, r'(?m)^  push:\n    branches: \[rust\]\n')
        lines = [l.strip() for l in self.pr_job.split('\n')]
        self.assertIn('needs: changes', lines)
        self.assertIn("if: needs.changes.outputs.plan == 'beta' || needs.changes.outputs.plan == 'app' || needs.changes.outputs.plan == 'full'", lines)


class WorkflowWiringTest(unittest.TestCase):
    def setUp(self):
        self.text = read(MAIN_CI)

    def test_native_job(self):
        block = job_block(self.text, 'native').split('\n')
        self.assertEqual(block, [
            '  native:',
            '    needs: changes',
            "    if: needs.changes.outputs.plan == 'full'",
            '    uses: ./.github/workflows/native-ci.yml',
        ])

    def test_engine_apk_only_shortens_an_explicit_beta_plan(self):
        block = job_block(self.text, 'engine-apk').split('\n')
        self.assertEqual(block, [
            '  engine-apk:',
            '    needs: changes',
            "    if: needs.changes.outputs.plan == 'beta' || needs.changes.outputs.plan == 'app' || needs.changes.outputs.plan == 'full'",
            '    uses: ./.github/workflows/engine-apk.yml',
            '    with:',
            "      beta_only: ${{ needs.changes.outputs.plan == 'beta' }}",
        ])

    def test_comment_check_holds_main_only_for_rust_targets(self):
        step = strip_comments(self.text).split('Refuse comments outside the allow-list')[1].split('\n  test-and-build:')[0]
        self.assertEqual(step.count('--held origin/main'), 2)
        self.assertIn('[ "$EVENT_NAME" = pull_request ] && [ "$BASE_REF" = rust ]', step)
        self.assertIn('[ "$EVENT_NAME" = push ] && [ "$PUSH_REF" = refs/heads/rust ]', step)
        self.assertIn('BASE_REF: ${{ github.base_ref }}', step)
        self.assertIn('PUSH_REF: ${{ github.ref }}', step)
        self.assertEqual(step.count('comment_check.py check "$range" $held'), 1)

    def test_gate_job(self):
        lines = [l.strip() for l in job_block(self.text, 'gate').split('\n')]
        for want in ('name: Main CI gate',
                     'needs: [changes, test-and-build, native, engine-apk]',
                     'if: always()',
                     'CHANGES_RESULT: ${{ needs.changes.result }}',
                     'PLAN: ${{ needs.changes.outputs.plan }}',
                     'BUILD_SCOPE: ${{ needs.test-and-build.outputs.scope }}',
                     'APK_SCOPE: ${{ needs.engine-apk.outputs.scope }}',
                     'BUILD_RESULT: ${{ needs.test-and-build.result }}',
                     'NATIVE_RESULT: ${{ needs.native.result }}',
                     'ENGINE_RESULT: ${{ needs.engine-apk.result }}',
                     'run: python3 tools/ci/ci_gate.py gate "$CHANGES_RESULT" "$PLAN" '
                     '"$BUILD_RESULT" "$NATIVE_RESULT" "$ENGINE_RESULT" "$BUILD_SCOPE" "$APK_SCOPE"'):
            self.assertEqual(lines.count(want), 1, want)

    def test_changes_job_outputs(self):
        lines = [l.strip() for l in job_block(self.text, 'changes').split('\n')]
        self.assertIn('plan: ${{ steps.classify.outputs.plan }}', lines)
        self.assertIn('app_tests: ${{ steps.classify.outputs.app_tests }}', lines)
        self.assertIn('PR_HEAD_REF: ${{ github.head_ref }}', lines)
        self.assertIn('BETA_ONLY: ${{ steps.version.outputs.beta_only }}', lines)
        self.assertIn('id: version', lines)

    def test_required_build_steps_and_scope(self):
        build = job_block(self.text, 'test-and-build')
        steps = re.split(r'(?m)^      - (?=\S)', build)
        app = "needs.changes.outputs.plan == 'app' || needs.changes.outputs.plan == 'full'"
        beta = "needs.changes.outputs.plan == 'beta'"
        self.assertIn(f"    if: {beta} || {app}", build)
        for command, condition in ((':app:assembleCi', app), ('apk_check.py absent', app),
                                   (':app:testCiUnitTest :prefs:testCiUnitTest :scripts:test :libautomata:test', app),
                                   ('tools/ci/ci_gate.py beta-tests', beta)):
            step, = [s for s in steps if command in s]
            self.assertIn(f'if: {condition}', step)
            self.assertNotIn('continue-on-error:', step)
        self.assertIn('APP_TESTS: ${{ needs.changes.outputs.app_tests }}', build)
        self.assertIn("scope: ${{ steps.absent.outcome == 'success' && steps.units.outcome == 'success' "
                      "&& 'full' || steps.focused.outcome == 'success' && 'beta' || '' }}", build)
        engine = strip_comments(read(ENGINE_CI))
        self.assertIn('value: ${{ jobs.engine-apk.outputs.scope }}', engine)
        self.assertIn("scope: ${{ steps.beta.outcome == 'success' && (steps.stable.outcome == 'success' "
                      "&& 'full' || 'beta') || '' }}", engine)

    def test_native_ci_is_defined_once(self):
        self.assertNotIn('cargo ', strip_comments(self.text))
        self.assertNotIn('assembleBeta', strip_comments(self.text))

    def test_job_block_ignores_comments(self):
        text = "jobs:\n  a:\n    # if: x == 'true'\n    needs: b  # if: y\n  c:\n    d: 1\n"
        self.assertEqual(job_block(text, 'a'), '  a:\n    needs: b')


class OfflineQaTest(unittest.TestCase):
    def test_runner_tests_are_required_without_a_device_or_site_packages(self):
        step = step_named(job_steps(read(MAIN_CI), 'changes'), 'Test the offline QA runner')
        self.assertEqual([line.strip() for line in step[1:] if line.strip()],
                         ['run: python3 -S -m unittest tools/device-qa/test_run.py'])

    def test_image_tests_and_setup_skip_only_on_an_explicit_false(self):
        steps = job_steps(read(MAIN_CI), 'changes')
        setup = step_named(steps, 'Set up Python for image tests')
        test = step_named(steps, 'Test template crops')
        self.assertLess(steps.index(setup), steps.index(test))
        self.assertGreater(steps.index(setup), steps.index(step_named(steps, 'Refuse comments outside the allow-list')))
        for step in (setup, test):
            self.assertIn("        if: steps.classify.outputs.images != 'false'", step)
            self.assertNotIn('continue-on-error', '\n'.join(step))
        self.assertIn("          python-version: '3.13'", setup)
        self.assertTrue(any(re.fullmatch(r'        uses: actions/setup-python@[0-9a-f]{40}', s) for s in setup))
        self.assertEqual(step_script(test).splitlines(), [
            'python -m pip install --only-binary=:all: -r tools/device-qa/requirements.txt',
            'python -m unittest tools/device-qa/test_crop_template.py',
        ])


class ClassifyStepTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        cls.script = classify_run_block(read(MAIN_CI))

    def setUp(self):
        need_tool(self, 'sh')
        need_tool(self, 'git')
        self.tmp = tempfile.mkdtemp(prefix='classify-')
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.repo = os.path.join(self.tmp, 'repo')
        self.runner_temp = os.path.join(self.tmp, 'runner')
        self.shim = os.path.join(self.tmp, 'shim')
        for d in (self.repo, self.runner_temp, self.shim):
            os.makedirs(d)
        with open(os.path.join(self.shim, 'python3'), 'w', newline='\n') as f:
            f.write('#!/bin/sh\nexec "%s" "$@"\n' % sys.executable.replace('\\', '/'))
        os.chmod(os.path.join(self.shim, 'python3'), 0o755)
        self.git('init', '-q', '.')
        self.git('config', 'user.email', 't@example.com')
        self.git('config', 'user.name', 't')
        self.git('config', 'core.autocrlf', 'false')
        self.git('config', 'commit.gpgsign', 'false')
        os.makedirs(os.path.join(self.repo, 'tools', 'ci'))
        shutil.copy(GATE_SCRIPT, os.path.join(self.repo, 'tools', 'ci', 'ci_gate.py'))
        self.write('docs/x.md', 'docs\n')
        self.write('app/src/main/A.kt', 'kotlin\n')
        shutil.copy(os.path.join(HERE, 'beta_version.py'), os.path.join(self.repo, 'tools', 'ci'))
        self.version = ('stable.versionName=1.8.7\nstable.versionCode=3108\n'
                        'beta.versionName=1.8.7-beta.3\nbeta.versionCode=1008703\n')
        self.write('version.properties', self.version)
        self.write('native/fga-ffi/src/lib.rs', 'rust\n')
        self.write('native/old.rs', 'a file that is long enough to be detected as a rename\n' * 5)
        self.write('.github/workflows/native-ci.yml', 'name: x\n')
        self.git('add', '-A')
        self.git('commit', '-q', '-m', 'base')
        self.base = self.git('rev-parse', 'HEAD').strip()
        self.git('update-ref', 'refs/remotes/origin/main', self.base)

    def git(self, *args):
        r = subprocess.run(['git', *args], cwd=self.repo, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, (args, r.stderr))
        return r.stdout

    def write(self, rel, text):
        path = os.path.join(self.repo, *rel.split('/'))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, 'w', newline='\n') as f:
            f.write(text)

    def commit_change(self, change):
        self.git('checkout', '-q', '-f', '-B', 'work', self.base)
        change()
        self.git('add', '-A')
        self.git('commit', '-q', '-m', 'change')
        return self.git('rev-parse', 'HEAD').strip()

    def run_step(self, event='pull_request', base='', head='', before='', after='', base_ref='main', ref='', head_ref='codex/work', beta_only='false'):
        out = os.path.join(self.tmp, 'github-output')
        open(out, 'w').close()
        env = dict(os.environ)
        env.update({
            'RUNNER_TEMP': self.runner_temp, 'GITHUB_OUTPUT': out, 'EVENT_NAME': event,
            'PR_HEAD_REF': head_ref, 'BETA_ONLY': beta_only,
            'PR_BASE': base, 'PR_HEAD': head, 'PR_BASE_REF': base_ref, 'PUSH_REF': ref, 'PUSH_BEFORE': before, 'PUSH_AFTER': after,
            'PATH': self.shim + os.pathsep + env.get('PATH', ''),
        })
        r = subprocess.run(['sh', '-e', '-c', self.script], cwd=self.repo, env=env, capture_output=True)
        self.assertEqual(r.returncode, 0, r.stderr.decode(errors='replace'))
        values = {}
        with open(out, encoding='utf-8') as f:
            for line in f.read().splitlines():
                k, _, v = line.partition('=')
                values[k] = v
        return values

    def check_pr(self, change, plan):
        head = self.commit_change(change)
        v = self.run_step(base=self.base, head=head)
        self.assertEqual(v.get('plan'), plan, v)
        self.assertEqual(v.get('range'), '%s...%s' % (self.base, head))
        return v

    def test_docs_only(self):
        result = self.check_pr(lambda: self.write('docs/x.md', 'changed\n'), 'docs')
        self.assertEqual(result.get('images'), 'false')

    def test_image_changes_and_empty_diffs_need_image_tests(self):
        result = self.check_pr(lambda: self.write('tools/templates/crop.py', 'x\n'), 'beta')
        self.assertEqual(result.get('images'), 'true')
        self.assertEqual(self.run_step(base=self.base, head=self.base).get('images'), 'true')

    def test_kotlin_only(self):
        ui = 'app/src/main/java/io/github/fate_grand_automata/ui/Screen.kt'
        test = ui.replace('/main/', '/test/').replace('.kt', 'Test.kt')
        package = 'io.github.fate_grand_automata.ui'
        v = self.check_pr(lambda: (self.write(ui, 'changed\n'),
                                   self.write(test, f'package {package}\nclass ScreenTest\n')), 'beta')
        self.assertEqual(v.get('app_tests'), package)
        head = self.git('rev-parse', 'HEAD').strip()
        for branch in ('codex/full-ci-review', 'release/1.8.8', 'codex/release-1.8.8', 'rust',
                       'release/1.8.8-beta.1-final', 'codex/release-1.8.8-beta.other'):
            self.assertEqual(self.run_step(base=self.base, head=head, head_ref=branch).get('plan'), 'full', branch)
        for branch in ('codex/upstream-sync-1.8', 'sync/upstream-v42'):
            self.assertEqual(self.run_step(base=self.base, head=head, head_ref=branch).get('plan'), 'app', branch)
        self.assertEqual(self.run_step(base=self.base, head=head, base_ref='rust').get('plan'), 'app')
        self.assertEqual(self.run_step(base=self.base, head=head, head_ref='release/1.8.8-beta.1').get('plan'), 'beta')

    def test_native_impact_in_shared_files_and_upstream_syncs(self):
        for path, text, plan in (
                ('gradle/libs.versions.toml', 'agp_version = "9.5.3"\n', 'app'),
                ('build.gradle.kts', 'configurations.configureEach { resolutionStrategy.force(libs.kotlin.metadata.jvm) }\n', 'app'),
                ('gradle/wrapper/gradle-wrapper.properties', 'distributionUrl=gradle-9.9.4-bin.zip\n', 'app'),
                ('gradle/libs.versions.toml', 'onnxruntime_android_version = "1.31.0"\n', 'full'),
                ('gradle.properties', 'fga.native=true\n', 'full'),
                ('gradle/libs.versions.toml', 'kotlinx_serialization_version = "1.13.0"\n', 'full'),
                ('gradle/libs.versions.toml', 'opencv_version = "5.1.0"\n', 'full'),
                (g.APP + 'runner/OwnerTestScript.kt', 'val enabled = BuildConfig.SCORE_SCAN\n', 'full'),
                (g.APP + 'ui/Reader.kt', 'val enabled = BuildConfig.NATIVE_READER\n', 'full'),
                ('build.gradle.kts', 'tasks.register("cargoNdkBuild")\n', 'full'),
                (g.APP + 'ui/Reader.kt', 'external fun probe(data: ByteArray): Int\n', 'full'),
                (g.APP + 'ui/Loader.kt', 'fun init() = System.loadLibrary("fga_ffi")\n', 'full'),
                (g.APP + 'ui/Screen.kt', 'import io.github.fate_grand_automata.sensing.RustSensing\n', 'full'),
                (g.SCRIPTS + 'modules/NewReader.kt', 'val result = engine.read(crop, kind)\n', 'full'),
                ('native/old.rs', 'fn new() {}\n', 'full')):
            with self.subTest(path=path):
                head = self.commit_change(lambda: self.write(path, text))
                self.assertEqual(self.run_step(base=self.base, head=head).get('plan'), plan)
                self.assertEqual(self.run_step(base=self.base, head=head, head_ref='sync/upstream-v3101').get('plan'), plan)

    def test_kotlin_only_engines_and_engine_status_ui_do_not_request_rust(self):
        chaldea = g.SCRIPTS + 'capture/chaldea/ChaldeaSyncEngine.kt'
        for path, text, plan in (
                (chaldea, 'class ChaldeaSyncEngine(val lock: ReentrantLock = ReentrantLock(true))\n', 'app'),
                (g.APP + 'capture/chaldea/ChaldeaSyncService.kt',
                 'val files = listOf(ChaldeaSyncEngine.BAK, ChaldeaSyncEngine.JSON)\n', 'app'),
                (g.APP + 'ui/CaptureEngineReason.kt',
                 'is CaptureEngineUnavailable.LoadFailed -> show(engine.message)\n', 'app'),
                (g.APP + 'ui/account/AccountDashboardScreen.kt', 'engine?.let { show(it) }\n', 'beta'),
                (g.APP + 'ui/TrustStore.kt', 'val trusted = true\n', 'app'),
                (chaldea, 'external fun load(data: ByteArray): Int\n', 'full'),
                (g.SCRIPTS + 'modules/BondReader.kt', 'val bond = engine.readBond(crop)\n', 'full'),
                (g.APP + 'ui/Detail.kt', 'val result = RustSensing.load(path)\n', 'full')):
            with self.subTest(path=path, text=text):
                self.check_pr(lambda: self.write(path, text), plan)

    def test_capture_schema_change_without_a_jni_keyword(self):
        path = g.SCRIPTS + 'capture/ParsedResponseJson.kt'
        before = self.commit_change(lambda: self.write(path, 'object ParsedResponseJson { const val SCHEMA = 2 }\n'))
        self.write(path, 'object ParsedResponseJson { const val SCHEMA = 3 }\n')
        self.git('commit', '-q', '-am', 'change capture schema')
        head = self.git('rev-parse', 'HEAD').strip()
        self.assertEqual(self.run_step(base=before, head=head).get('plan'), 'full')

    def test_removing_the_last_jni_call_still_runs_rust(self):
        path = g.APP + 'ui/Loader.kt'
        before = self.commit_change(lambda: self.write(path, 'external fun probe(): Int\n'))
        self.write(path, 'fun probe() = 0\n')
        self.git('commit', '-q', '-am', 'drop the binding')
        head = self.git('rev-parse', 'HEAD').strip()
        self.assertEqual(self.run_step(base=before, head=head).get('plan'), 'full')

    def test_only_the_checked_beta_version_can_take_the_shortest_path(self):
        head = self.commit_change(lambda: self.write('version.properties', 'changed\n'))
        for checked, plan in (('true', 'version'), ('false', 'full'), ('', 'full'), ('other', 'full')):
            v = self.run_step(base=self.base, head=head, beta_only=checked, head_ref='release/1.8.7-beta.4')
            self.assertEqual(v.get('plan'), plan)

    def test_main_push_shortens_only_verified_beta_and_ordinary_builds(self):
        text = read(ENGINE_CI)
        step = step_named(job_steps(text, 'push-plan'), 'Select the main push package checks')
        push = job_block(text, 'push-plan')
        self.assertIn("    if: github.event_name == 'push' && github.ref == 'refs/heads/main'", push)
        self.assertIn('plan: ${{ steps.push.outputs.plan }}', push)
        engine = job_block(text, 'engine-apk')
        self.assertIn('    needs: push-plan', engine)
        self.assertIn("    if: ${{ !cancelled() && !failure() && needs.push-plan.outputs.plan != 'version' }}", engine)
        self.assertIn('          PUSH_BEFORE: ${{ github.event.before }}', step)
        self.assertIn('          PUSH_AFTER: ${{ github.sha }}', step)
        ui = 'app/src/main/java/io/github/fate_grand_automata/ui/Screen.kt'
        bump = self.version.replace('beta.3', 'beta.4').replace('1008703', '1008704')

        def select(before, head):
            out = os.path.join(self.tmp, 'push-out')
            open(out, 'w').close()
            env = dict(os.environ, RUNNER_TEMP=self.runner_temp, GITHUB_OUTPUT=out,
                       PUSH_BEFORE=before, PUSH_AFTER=head, PATH=self.shim + os.pathsep + os.environ.get('PATH', ''))
            result = subprocess.run(['sh', '-e', '-c', step_script(step)], cwd=self.repo, env=env, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            return read(out).strip()

        for change, plan in ((lambda: self.write(ui, 'ui\n'), 'beta'),
                             (lambda: self.write('version.properties', bump), 'version'),
                             (lambda: (self.write(ui, 'ui\n'), self.write('version.properties', bump)), 'beta'),
                             (lambda: self.write('version.properties', bump.replace('3108', '3109')), 'full'),
                             (lambda: self.write('version.properties', bump.replace('1008704', '1008705')), 'full'),
                             (lambda: (self.write(ui, 'ui\n'), self.write('native/old.rs', 'rust\n')), 'full'),
                             (lambda: self.write(g.APP + 'ui/Store.kt', 'storage\n'), 'full')):
            head = self.commit_change(change)
            self.assertEqual(select(self.base, head), 'plan=' + plan)
        self.assertEqual(select('1' * 40, head), 'plan=full')
        self.assertEqual(select(head, head), 'plan=full')

    def test_main_version_step_to_plan(self):
        step = step_named(job_steps(read(MAIN_CI), 'changes'), 'Check the beta version against the PR base')
        self.assertIn("        if: github.event_name == 'pull_request' && github.base_ref == 'main'", step)
        self.assertIn('        shell: bash', step)
        out = os.path.join(self.tmp, 'version-output')
        env = dict(os.environ, GITHUB_OUTPUT=out, PR_BASE=self.base,
                   PATH=self.shim + os.pathsep + os.environ.get('PATH', ''))
        bump = self.version.replace('beta.3', 'beta.4').replace('1008703', '1008704')
        for proposed, plan in ((bump, 'version'), (bump.replace('3108', '3109'), 'full'),
                               (bump.replace('1008704', '1008705'), None)):
            head = self.commit_change(lambda: self.write('version.properties', proposed))
            open(out, 'w').close()
            result = subprocess.run(['sh', '-e', '-c', step_script(step)], cwd=self.repo, env=env, capture_output=True)
            if not plan:
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(b'must be 1008704', result.stderr)
                self.assertEqual(read(out), '')
                continue
            self.assertEqual(result.returncode, 0, result.stderr)
            key, value = read(out).strip().split('=')
            self.assertEqual(key, 'beta_only')
            actual = self.run_step(base=self.base, head=head, beta_only=value, head_ref='release/1.8.7-beta.4')
            self.assertEqual(actual.get('plan'), plan)
            legacy = self.run_step(base=self.base, head=head, beta_only=value, head_ref='release/v1.8.6-beta.3')
            self.assertEqual(legacy.get('plan'), plan)

    def test_native_only(self):
        self.check_pr(lambda: self.write('native/fga-ffi/src/lib.rs', 'changed\n'), 'full')

    def test_native_workflow_only(self):
        self.check_pr(lambda: self.write('.github/workflows/native-ci.yml', 'name: y\n'), 'full')

    def test_deleted_native_file(self):
        self.check_pr(lambda: self.git('rm', '-q', 'native/old.rs'), 'full')

    def test_file_moved_out_of_native(self):
        def move():
            os.makedirs(os.path.join(self.repo, 'docs'), exist_ok=True)
            self.git('mv', 'native/old.rs', 'docs/old.rs')
        self.check_pr(move, 'full')

    def test_no_usable_range(self):
        for kwargs in ({'event': 'workflow_dispatch'},
                       {'event': 'push', 'before': '0' * 40, 'after': self.base},
                       {'event': 'push', 'before': '', 'after': self.base},
                       {'event': 'pull_request'}):
            v = self.run_step(**kwargs)
            self.assertEqual(v.get('images'), 'true', kwargs)
            self.assertEqual((v.get('plan'), v.get('range')), ('full', ''), kwargs)

    def test_failing_git_diff(self):
        v = self.run_step(base='1' * 40, head='2' * 40)
        self.assertEqual(v.get('images'), 'true')
        self.assertEqual(v.get('plan'), 'full', v)
        self.assertEqual(v.get('range'), '%s...%s' % ('1' * 40, '2' * 40))

    def rust_head(self, code_ahead, docs_head):
        self.git('checkout', '-q', '-f', '-B', 'rust', self.base)
        if code_ahead:
            self.write('app/src/main/A.kt', 'rust only\n')
            self.git('add', '-A')
            self.git('commit', '-q', '-m', 'rust code')
        rust_base = self.git('rev-parse', 'HEAD').strip()
        if docs_head:
            self.write('docs/x.md', 'rust docs\n')
            self.git('add', '-A')
            self.git('commit', '-q', '-m', 'rust docs')
        return rust_base, self.git('rev-parse', 'HEAD').strip()

    def test_rust_pr_documentation_on_top_of_app_code_builds(self):
        # #831
        rust_base, head = self.rust_head(True, True)
        v = self.run_step(base=rust_base, head=head, base_ref='rust')
        self.assertEqual(v.get('plan'), 'app', v)
        self.assertEqual(v.get('range'), '%s...%s' % (self.base, head))

    def test_rust_push_documentation_on_top_of_app_code_builds(self):
        rust_base, head = self.rust_head(True, True)
        v = self.run_step(event='push', before=rust_base, after=head, ref='refs/heads/rust')
        self.assertEqual(v.get('plan'), 'app', v)
        self.assertEqual(v.get('range'), '%s...%s' % (self.base, head))

    def test_rust_checks_include_the_direct_change_and_the_migration_delta(self):
        rust = self.commit_change(lambda: self.write('native/old.rs', 'fn changed() {}\n'))
        self.write('docs/x.md', 'new\n')
        self.git('commit', '-q', '-am', 'docs over rust')
        docs = self.git('rev-parse', 'HEAD').strip()
        self.git('restore', '--source', self.base, 'native/old.rs')
        self.git('commit', '-q', '-am', 'revert rust')
        revert = self.git('rev-parse', 'HEAD').strip()
        for base, head in ((rust, docs), (rust, revert)):
            for kwargs in ({'base': base, 'head': head, 'base_ref': 'rust'},
                           {'event': 'push', 'before': base, 'after': head, 'ref': 'refs/heads/rust'}):
                self.assertEqual(self.run_step(**kwargs).get('plan'), 'full', kwargs)

    def test_rust_equal_to_main_plus_documentation_keeps_the_fast_path(self):
        rust_base, head = self.rust_head(False, True)
        v = self.run_step(base=rust_base, head=head, base_ref='rust')
        self.assertEqual(v.get('plan'), 'docs', v)
        v = self.run_step(event='push', before=rust_base, after=head, ref='refs/heads/rust')
        self.assertEqual(v.get('plan'), 'docs', v)

    def test_pr_into_main_keeps_its_own_base_even_when_origin_main_differs(self):
        rust_base, head = self.rust_head(True, True)
        v = self.run_step(base=rust_base, head=head, base_ref='main')
        self.assertEqual(v.get('plan'), 'docs', v)
        self.assertEqual(v.get('range'), '%s...%s' % (rust_base, head))

    def test_push_to_another_branch_keeps_its_own_before(self):
        rust_base, head = self.rust_head(True, True)
        v = self.run_step(event='push', before=rust_base, after=head, ref='refs/heads/other')
        self.assertEqual(v.get('range'), '%s..%s' % (rust_base, head))

    def test_rust_run_without_origin_main_builds(self):
        rust_base, head = self.rust_head(False, True)
        self.git('update-ref', '-d', 'refs/remotes/origin/main')
        for kwargs in ({'base': rust_base, 'head': head, 'base_ref': 'rust'},
                       {'event': 'push', 'before': rust_base, 'after': head, 'ref': 'refs/heads/rust'}):
            v = self.run_step(**kwargs)
            self.assertEqual((v.get('plan'), v.get('range')), ('full', ''), kwargs)

    def test_rust_run_without_a_merge_base_builds(self):
        rust_base, head = self.rust_head(False, True)
        self.git('checkout', '-q', '--orphan', 'unrelated')
        self.git('commit', '-q', '--allow-empty', '-m', 'unrelated')
        self.git('update-ref', 'refs/remotes/origin/main', self.git('rev-parse', 'HEAD').strip())
        v = self.run_step(base=rust_base, head=head, base_ref='rust')
        self.assertEqual((v.get('plan'), v.get('range')), ('full', ''), v)

    def broken_script(self, body):
        with open(os.path.join(self.repo, 'tools', 'ci', 'ci_gate.py'), 'w', newline='\n') as f:
            f.write(body)

    def check_broken(self, body):
        head = self.commit_change(lambda: self.write('docs/x.md', 'changed\n'))
        self.broken_script(body)
        v = self.run_step(base=self.base, head=head)
        self.assertEqual(v.get('images'), 'true', v)
        self.assertEqual(v.get('plan'), 'full', v)

    def test_script_missing(self):
        head = self.commit_change(lambda: self.write('docs/x.md', 'changed\n'))
        os.remove(os.path.join(self.repo, 'tools', 'ci', 'ci_gate.py'))
        v = self.run_step(base=self.base, head=head)
        self.assertEqual(v.get('plan'), 'full', v)

    def test_script_exits_non_zero_after_printing_false(self):
        self.check_broken('import sys\nprint("false")\nsys.exit(1)\n')

    def test_script_prints_garbage(self):
        self.check_broken('print("banana")\n')

    def test_script_prints_nothing(self):
        self.check_broken('')


COMMENT_CHECK_STEP = 'Refuse comments outside the allow-list'
COMMENT_CHECK_SCRIPT = os.path.join(HERE, 'comment_check.py')


class CommentCheckStepStructureTest(unittest.TestCase):
    def setUp(self):
        self.text = read(MAIN_CI)
        self.steps = job_steps(self.text, 'changes')

    def test_the_step_follows_the_repo_guard_in_the_changes_job(self):
        names = [s[0].strip() for s in self.steps]
        guard = names.index('- name: Refuse model files, large files and build output')
        self.assertEqual(names.index('- name: ' + COMMENT_CHECK_STEP), guard + 1)

    def test_the_step_forms_its_own_range_and_reads_the_head_ref(self):
        step = '\n'.join(step_named(self.steps, COMMENT_CHECK_STEP))
        self.assertNotIn('steps.classify', step)
        for want in ('EVENT_NAME: ${{ github.event_name }}',
                     'PR_BASE: ${{ github.event.pull_request.base.sha }}',
                     'PR_HEAD: ${{ github.event.pull_request.head.sha }}',
                     'PUSH_BEFORE: ${{ github.event.before }}',
                     'PUSH_AFTER: ${{ github.sha }}',
                     'HEAD_REF: ${{ github.head_ref }}'):
            self.assertIn(want, step)
        self.assertIn('python3 tools/ci/comment_check.py check "$range"', step)
        self.assertIn('git merge-base origin/main HEAD', step)

    def test_the_step_cannot_be_switched_off(self):
        step = '\n'.join(step_named(self.steps, COMMENT_CHECK_STEP))
        self.assertNotRegex(step, r'(?m)^\s*(?:-\s+)?continue-on-error\s*:')
        self.assertNotRegex(step, r'(?m)^\s*(?:-\s+)?if\s*:')
        self.assertNotIn('|| true', step)
        self.assertEqual(step_script(step_named(self.steps, COMMENT_CHECK_STEP)).split('\n')[0], 'set -eu')

    def test_the_ci_script_tests_run_before_the_step(self):
        names = [s[0].strip() for s in self.steps]
        self.assertLess(names.index('- name: Test the CI scripts'), names.index('- name: ' + COMMENT_CHECK_STEP))

    def test_the_tests_of_the_check_are_found_by_the_test_step(self):
        step = '\n'.join(step_named(self.steps, 'Test the CI scripts'))
        self.assertIn("python3 -m unittest discover -s tools/ci -p 'test_*.py'", step)
        self.assertTrue(os.path.exists(os.path.join(HERE, 'test_comment_check.py')))


class CommentCheckStepRunTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.script = step_script(step_named(job_steps(read(MAIN_CI), 'changes'), COMMENT_CHECK_STEP))

    def setUp(self):
        need_tool(self, 'sh')
        need_tool(self, 'git')
        self.tmp = tempfile.mkdtemp(prefix='comment-step-')
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.repo = os.path.join(self.tmp, 'repo')
        self.shim = os.path.join(self.tmp, 'shim')
        os.makedirs(os.path.join(self.repo, 'tools', 'ci'))
        os.makedirs(self.shim)
        with open(os.path.join(self.shim, 'python3'), 'w', newline='\n') as f:
            f.write('#!/bin/sh\nexec "%s" "$@"\n' % sys.executable.replace('\\', '/'))
        os.chmod(os.path.join(self.shim, 'python3'), 0o755)
        self.git('init', '-q', '.')
        self.git('config', 'user.email', 't@example.com')
        self.git('config', 'user.name', 't')
        self.git('config', 'core.autocrlf', 'false')
        self.git('config', 'commit.gpgsign', 'false')
        shutil.copy(COMMENT_CHECK_SCRIPT, os.path.join(self.repo, 'tools', 'ci', 'comment_check.py'))
        self.write('A.kt', 'val a = 1\n')
        self.base = self.commit('base')
        self.git('update-ref', 'refs/remotes/origin/main', self.base)

    def git(self, *args):
        r = subprocess.run(['git', *args], cwd=self.repo, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, (args, r.stderr))
        return r.stdout

    def write(self, rel, text):
        path = os.path.join(self.repo, *rel.split('/'))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, 'w', newline='\n') as f:
            f.write(text)

    def commit(self, message):
        self.git('add', '-A')
        self.git('commit', '-q', '-m', message)
        return self.git('rev-parse', 'HEAD').strip()

    def run_step(self, event='pull_request', base='', head='', before='', after='', head_ref='', base_ref='', push_ref=''):
        env = dict(os.environ)
        env.pop('HEAD_REF', None)
        env.update({'EVENT_NAME': event, 'PR_BASE': base, 'PR_HEAD': head, 'PUSH_BEFORE': before,
                    'PUSH_AFTER': after, 'HEAD_REF': head_ref, 'BASE_REF': base_ref, 'PUSH_REF': push_ref,
                    'PATH': self.shim + os.pathsep + env.get('PATH', '')})
        r = subprocess.run(['sh', '-e', '-c', self.script], cwd=self.repo, env=env, capture_output=True)
        return r.returncode, r.stdout.decode('utf-8', 'replace'), r.stderr.decode('utf-8', 'replace')

    def pr(self, base, head, **kwargs):
        return self.run_step('pull_request', base=base, head=head, **kwargs)

    def test_a_clean_change_passes(self):
        self.write('A.kt', 'val a = 2 // owner 2026-12-04, #849\n')
        head = self.commit('change')
        code, out, err = self.pr(self.base, head)
        self.assertEqual(code, 0, err)
        self.assertIn('passed', out)

    def test_a_new_comment_fails_the_step(self):
        self.write('A.kt', 'val a = 2 // explain\n')
        head = self.commit('change')
        code, out, err = self.pr(self.base, head)
        self.assertEqual(code, 1)
        self.assertIn('A.kt:1: // explain', out)

    def test_a_pull_request_is_judged_by_its_own_range(self):
        self.write('A.kt', 'val a = 2 // explain\n')
        older = self.commit('older, already on the base branch')
        self.write('A.kt', 'val a = 3 // explain\nval b = 1\n')
        head = self.commit('change')
        code, out, err = self.pr(older, head)
        self.assertEqual(code, 1)
        self.assertIn('A.kt:1: // explain', out)
        self.write('A.kt', 'val a = 3 // explain\nval b = 2\n')
        clean = self.commit('only the code')
        code, out, err = self.pr(head, clean)
        self.assertEqual(code, 0, err)

    def test_a_pull_request_onto_rust_ignores_comments_that_only_rust_holds(self):
        self.git('checkout', '-q', '-b', 'rust')
        self.write('R.kt', 'val r = 1 // merged before the rule\n')
        rust_tip = self.commit('rust only')
        self.git('checkout', '-q', '-b', 'work')
        self.write('A.kt', 'val a = 2\n')
        head = self.commit('work')
        code, out, err = self.pr(rust_tip, head)
        self.assertEqual(code, 0, err)
        self.assertIn('passed', out)
        code, out, err = self.run_step('workflow_dispatch')
        self.assertEqual(code, 1)
        self.assertIn('R.kt:1:', out)

    def merged_main_comment(self):
        self.git('checkout', '-q', '-b', 'rustb')
        self.write('R.kt', 'val r = 1\n')
        before = self.commit('rust work')
        self.git('checkout', '-q', self.base)
        self.git('checkout', '-q', '-b', 'mainb')
        self.write('M.kt', 'val m = 1 // held by main\n')
        main_tip = self.commit('main comment')
        self.git('update-ref', 'refs/remotes/origin/main', main_tip)
        self.git('checkout', '-q', 'rustb')
        self.git('merge', '--no-ff', '-q', '-m', 'merge main', main_tip)
        return before, self.git('rev-parse', 'HEAD').strip()

    def test_a_pull_request_into_rust_holds_what_main_holds(self):
        before, after = self.merged_main_comment()
        self.assertEqual(self.run_step('pull_request', base=before, head=after, base_ref='rust')[0], 0)
        code, out, err = self.run_step('pull_request', base=before, head=after, base_ref='main')
        self.assertEqual(code, 1)
        self.assertIn('M.kt:1:', out)

    def test_a_push_to_rust_holds_what_main_holds(self):
        before, after = self.merged_main_comment()
        self.assertEqual(self.run_step('push', before=before, after=after, push_ref='refs/heads/rust')[0], 0)
        code, out, err = self.run_step('push', before=before, after=after, push_ref='refs/heads/other')
        self.assertEqual(code, 1)
        self.assertIn('M.kt:1:', out)

    def test_a_push_is_judged_by_the_pushed_range(self):
        self.write('A.kt', 'val a = 2 // explain\n')
        older = self.commit('older')
        self.write('A.kt', 'val a = 2 // explain\nval b = 1\n')
        head = self.commit('push')
        code, out, err = self.run_step('push', before=older, after=head)
        self.assertEqual(code, 0, err)
        self.assertIn('passed', out)
        code, out, err = self.run_step('push', before=self.base, after=head)
        self.assertEqual(code, 1)
        self.assertIn('A.kt:1: // explain', out)

    def test_a_push_without_a_usable_before_falls_back_to_the_merge_base(self):
        self.write('A.kt', 'val a = 2 // explain\n')
        head = self.commit('change')
        for before in ('0' * 40, '0', '', 'not-a-sha', 'ABCDEF', head[:-1] + 'g'):
            code, out, err = self.run_step('push', before=before, after=head)
            self.assertEqual(code, 1, before)
            self.assertIn('A.kt:1: // explain', out, before)

    def test_an_empty_range_falls_back_to_the_merge_base_with_origin_main(self):
        self.write('A.kt', 'val a = 2 // explain\n')
        self.commit('change')
        code, out, err = self.run_step('workflow_dispatch')
        self.assertEqual(code, 1)
        self.assertIn('A.kt:1: // explain', out)
        self.git('checkout', '-q', '-B', 'clean', self.base)
        self.write('A.kt', 'val a = 3\n')
        self.commit('clean change')
        code, out, err = self.run_step('workflow_dispatch')
        self.assertEqual(code, 0, err)
        self.assertIn('passed', out)

    def test_an_empty_range_without_origin_main_fails_the_step(self):
        self.git('update-ref', '-d', 'refs/remotes/origin/main')
        code, out, err = self.run_step('workflow_dispatch')
        self.assertNotEqual(code, 0)
        self.assertNotIn('passed', out)

    def test_an_empty_range_without_a_merge_base_fails_the_step(self):
        self.git('checkout', '-q', '--orphan', 'unrelated')
        self.git('commit', '-q', '--allow-empty', '-m', 'unrelated')
        code, out, err = self.run_step('workflow_dispatch')
        self.assertNotEqual(code, 0)
        self.assertNotIn('passed', out)

    def test_an_upstream_sync_branch_is_skipped(self):
        self.write('A.kt', 'val a = 2 // explain\n')
        head = self.commit('change')
        code, out, err = self.pr(self.base, head, head_ref='sync/upstream-2026-12-05')
        self.assertEqual(code, 0, err)
        self.assertIn('skipped', out)

    def test_a_missing_script_fails_the_step(self):
        self.write('A.kt', 'val a = 2\n')
        head = self.commit('change')
        os.remove(os.path.join(self.repo, 'tools', 'ci', 'comment_check.py'))
        code, out, err = self.pr(self.base, head)
        self.assertNotEqual(code, 0)

    def test_an_unusable_range_fails_the_step(self):
        code, out, err = self.pr('1' * 40, '2' * 40)
        self.assertEqual(code, 1)
        self.assertNotIn('passed', out)


class NeedToolTest(unittest.TestCase):
    def test_missing_tool_fails_with_a_clear_message(self):
        with self.assertRaises(AssertionError) as cm:
            need_tool(self, 'no-such-tool-for-ci-gate-tests')
        self.assertIn('is not on PATH', str(cm.exception))


if __name__ == '__main__':
    unittest.main()
