#!/usr/bin/env python3
import re
import sys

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


def gate_ok(changes, code, native, build, rust, engine):
    if changes != 'success':
        return False
    if code not in ('true', 'false') or native not in ('true', 'false'):
        return False
    if native == 'true' and code != 'true':
        return False

    def needed(flag, result):
        return result == 'success' if flag == 'true' else result in ('success', 'skipped')

    return needed(code, build) and needed(code, engine) and needed(native, rust)


def main(argv):
    checks = {'classify': needs_build, 'classify-native': needs_native, 'classify-images': needs_images}
    if len(argv) == 2 and argv[1] in checks:
        check = checks[argv[1]]
        try:
            data = sys.stdin.buffer.read()
            if argv[1] == 'classify-images':
                paths = data.decode('utf-8').split('\0')
                result = paths.pop() != '' or '' in paths or check(paths)
            else:
                result = check(data.decode('utf-8', errors='surrogateescape').split('\0'))
        except Exception:
            result = True
        print('true' if result else 'false')
        return 0
    if len(argv) == 8 and argv[1] == 'gate':
        _, _, changes, code, native, build, rust, engine = argv
        print('changes=%s code=%s native=%s test-and-build=%s native-checks=%s engine-apk=%s'
              % (changes, code, native, build, rust, engine))
        ok = gate_ok(changes, code, native, build, rust, engine)
        print('Main CI gate: ' + ('pass' if ok else 'FAIL'))
        return 0 if ok else 1
    print('usage: ci_gate.py classify | classify-native | classify-images | gate CHANGES CODE NATIVE BUILD RUST ENGINE',
          file=sys.stderr)
    return 2


if __name__ == '__main__':
    sys.exit(main(sys.argv))
