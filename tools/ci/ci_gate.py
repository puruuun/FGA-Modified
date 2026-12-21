#!/usr/bin/env python3
import os
import re
import subprocess
import sys
from pathlib import Path

DOC_PATTERNS = [
    '.idea/**',
    '.github/instructions/**',
    '.github/copilot-instructions.md',
    '.gitignore',
    '*.md',
    'custom-game-area/**',
    'wiki/**',
    'docs/**',
    '.claude/**',
    '**/AGENTS.md',
]


def _glob_to_regex(pattern):
    out = []
    i = 0
    while i < len(pattern):
        if pattern.startswith('**/', i):
            out.append('(?:.*/)?')
            i += 3
        elif pattern.startswith('**', i):
            out.append('.*')
            i += 2
        elif pattern[i] == '*':
            out.append('[^/]*')
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    return re.compile('(?s)' + ''.join(out) + r'\Z')


CODE_PATTERNS = [
    'docs/reference-images/**',
]

# docs/design/0025-rust-engine-migration.md, docs/design/0026-rust-score-reader-release.md
NATIVE_PATTERNS = [
    'native/**',
    '.github/workflows/native-ci.yml',
    '.github/workflows/main-ci.yml',
    'tools/ci/native_notices.py',
]

IMAGE_PATTERNS = [
    '.github/workflows/main-ci.yml',
    'tools/ci/**',
    'tools/device-qa/**',
    'tools/templates/**',
    'tools/verify_*_images.py',
    'tools/chaldea/make_support_portrait.py',
    'tools/append-skill-vision-requirements.txt',
    'docs/reference-images/**',
    'app/src/main/assets/**',
    'app/**/imaging/**',
    'app/**/ScreenshotServiceHolder*.kt',
    'app/**/ShizukuScreenshotService*.kt',
    'libautomata/**',
    'scripts/**/locations/**',
    'scripts/**/FgoGameAreaManager*.kt',
    'scripts/**/FgoCaptureGeometry*.kt',
    'scripts/**/GameArea*.kt',
]

_DOC_REGEXES = [_glob_to_regex(p) for p in DOC_PATTERNS]
_CODE_REGEXES = [_glob_to_regex(p) for p in CODE_PATTERNS]
_NATIVE_REGEXES = [_glob_to_regex(p) for p in NATIVE_PATTERNS]
_IMAGE_REGEXES = [_glob_to_regex(p) for p in IMAGE_PATTERNS]


def is_doc_path(path):
    if any(r.match(path) for r in _CODE_REGEXES):
        return False
    return any(r.match(path) for r in _DOC_REGEXES)


def is_native_path(path):
    return any(r.match(path) for r in _NATIVE_REGEXES)


def needs_build(paths):
    try:
        paths = [p for p in paths if p != '']
        if not paths:
            return True
        return not all(is_doc_path(p) and not is_native_path(p) for p in paths)
    except Exception:
        return True


def needs_native(paths):
    try:
        paths = [p for p in paths if p != '']
        if not paths:
            return True
        return any(is_native_path(p) for p in paths)
    except Exception:
        return True


def needs_images(paths):
    try:
        paths = [p for p in paths if p != '']
        return not paths or any(r.match(p) for p in paths for r in _IMAGE_REGEXES)
    except Exception:
        return True


APP = 'app/src/main/java/io/github/fate_grand_automata/'
SCRIPTS = 'scripts/src/main/java/io/github/fate_grand_automata/scripts/'
BETA_PATTERNS = [
    APP + 'ui/**/*.kt',
    APP + 'widget/**/*.kt',
    APP + 'imaging/DroidCvPattern.kt',
    APP + 'imaging/ImageExtensions.kt',
    APP + 'imaging/PatternFileLoader.kt',
    APP + 'util/ScriptMessages.kt',
    APP + 'capture/EventMissionProgressReader.kt',
    APP + 'capture/RouletteLine.kt',
    SCRIPTS + '**/*.kt',
    'libautomata/src/main/java/io/github/lib_automata/**/*.kt',
    'app/src/main/assets/**',
    'app/src/main/res/values*/*.xml',
    'app/src/main/res/drawable*/*',
    'app/src/main/res/layout*/*.xml',
    'app/src/main/res/mipmap*/*',
    'app/src/test/**',
    'app/src/androidTest/**',
    'scripts/src/test/**',
    'prefs/src/test/**',
    'libautomata/src/test/**',
    'docs/reference-images/**',
    'tools/templates/**',
    'tools/device-qa/**',
    'tools/README.md',
]
_BETA_REGEXES = [_glob_to_regex(p) for p in BETA_PATTERNS]
_CORE = re.compile(
    r'scripts/(capture|prefs)/|sensing/|native|engine|rust|jni|ffi|binding|wireformat|'
    r'spamconfig|screenshot|projection|ui/main/mainscreen(?:viewmodel)?\.kt$|'
    r'stor(?:e|age)|migrat|database|serializ|import|export|backup|schema|'
    r'proxy|vpn|network|certific|keystore|signing|install|update|security',
    re.IGNORECASE)
_TEST_PACKAGE = re.compile(r'io\.github\.fate_grand_automata(?:\.[A-Za-z_][A-Za-z0-9_]*)+')


def plan(paths, beta_only=False):
    if not needs_build(paths):
        return 'docs'
    if not paths:
        return 'full'
    if beta_only and paths == ['version.properties']:
        return 'version'
    for path in paths:
        if is_native_path(path):
            return 'full'
        if is_doc_path(path) or (beta_only and path == 'version.properties'):
            continue
        if not any(r.match(path) for r in _BETA_REGEXES):
            return 'full'
        if path.endswith('.kt') and '/src/main/' in path and _CORE.search(path):
            return 'full'
    return 'beta'


def app_tests(paths, root=Path('.')):
    packages = set()
    for path in paths:
        source = path.startswith(APP) and path.endswith('.kt')
        if source:
            path = path.replace('/main/', '/test/', 1)
        elif not path.startswith('app/src/test/'):
            continue
        if not path.startswith('app/src/test/java/'):
            return 'all'
        test = root / path
        folder = test.parent
        if source and not folder.is_dir():
            continue
        package = '.'.join(Path(path).parent.parts[4:])
        if not _TEST_PACKAGE.fullmatch(package):
            return 'all'
        if not source:
            if not test.name.endswith('Test.kt') or not test.is_file() or test.is_symlink():
                return 'all'
            with test.open(encoding='utf-8-sig') as stream:
                if stream.readline().strip() != 'package ' + package:
                    return 'all'
        if package not in packages:
            if not any(not p.name.endswith('ScreenshotTest.kt') for p in folder.glob('*Test.kt')):
                return 'all'
            packages.add(package)
    return ' '.join(sorted(packages)) or 'none'


def beta_command(tests):
    args = ['./gradlew', '-I', 'tools/ci/robolectric-offline.init.gradle',
            ':prefs:testCiUnitTest', ':scripts:test', ':libautomata:test']
    if tests == 'none':
        return args
    args.append(':app:testCiUnitTest')
    if tests != 'all':
        for package in tests.split(' '):
            if not _TEST_PACKAGE.fullmatch(package):
                raise ValueError('Invalid app test package')
            args.extend(['--tests', package + '.*'])
    return args


def gate_ok(changes, selected, build, rust, engine, build_scope, apk_scope):
    if changes != 'success':
        return False
    if selected in ('docs', 'version'):
        return (build, rust, engine, build_scope, apk_scope) == ('skipped', 'skipped', 'skipped', '', '')
    if selected not in ('beta', 'full') or build_scope != selected or apk_scope != selected:
        return False
    return build == engine == 'success' and rust == ('success' if selected == 'full' else 'skipped')


def changed_paths(data):
    paths = data.decode('utf-8').split('\0')
    if paths.pop() or '' in paths:
        return []
    return paths


def main(argv):
    if len(argv) == 2 and argv[1] == 'beta-tests':
        return subprocess.call(beta_command(os.environ['APP_TESTS']))
    if len(argv) == 2 and argv[1] in ('plan', 'app-tests', 'classify-images'):
        try:
            paths = changed_paths(sys.stdin.buffer.read())
        except (OSError, UnicodeError):
            paths = []
        if argv[1] == 'plan':
            print(plan(paths, os.environ.get('BETA_ONLY') == 'true'))
        elif argv[1] == 'app-tests':
            print(app_tests(paths) if paths else 'all')
        else:
            print('true' if needs_images(paths) else 'false')
        return 0
    checks = {'classify': needs_build, 'classify-native': needs_native}
    if len(argv) == 2 and argv[1] in checks:
        try:
            result = checks[argv[1]](sys.stdin.buffer.read().decode('utf-8', errors='surrogateescape').split('\0'))
        except Exception:
            result = True
        print('true' if result else 'false')
        return 0
    if len(argv) == 9 and argv[1] == 'gate':
        print('changes=%s plan=%s test-and-build=%s native-checks=%s engine-apk=%s build-scope=%s apk-scope=%s'
              % tuple(argv[2:]))
        ok = gate_ok(*argv[2:])
        print('Main CI gate: ' + ('pass' if ok else 'FAIL'))
        return 0 if ok else 1
    print('usage: ci_gate.py plan | app-tests | beta-tests | classify | classify-native | classify-images | '
          'gate CHANGES PLAN BUILD RUST ENGINE BUILD_SCOPE APK_SCOPE', file=sys.stderr)
    return 2


if __name__ == '__main__':
    sys.exit(main(sys.argv))
