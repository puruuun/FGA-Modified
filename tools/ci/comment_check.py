import ast
import bisect
import collections
import difflib
import fnmatch
import os
import re
import subprocess
import sys
import tokenize

USAGE = """usage: comment_check.py MODE ARGS

  check RANGE [--held REF]       exit 1 when a comment outside the allow-list covers a line that RANGE adds;
                                 with --held, a comment that REF's version of the same path also holds is not
                                 reported (a merge of main into rust brings main's comments), and an unknown REF exits 1
  diff RANGE                     git diff of RANGE with comments removed from both sides of .kt .kts .rs .py files
  show PATH [REF]                the file with its own line numbers and comments blanked
  touched RANGE [--upstream REF] every comment outside the allow-list in the files RANGE changes,
                                 except those the upstream version of the same file holds (default upstream/master)

RANGE is A...B or A..B. check reads the files from B, never from the working tree.
Environment: HEAD_REF matching sync/upstream-* makes check skip and exit 0.
Exit codes: 0 clean, 1 finding or error, 2 usage error.

Allowed comments (AGENTS.md, issue 885); everything else is refused:
  source marker   one line holding only references joined by ", ":
                  owner YYYY-MM-DD, #N, FGA #N, a path (a/b.md or dir/), an https:// URL
  rust SAFETY     "// SAFETY:" before a line with unsafe, continued on the // lines directly below
  tool directive  //noinspection, // language=, // ktlint-disable|enable, // @formatter:off|on;
                  python: # noqa, # type:, # pragma:, a shebang on line 1, a coding line on line 1 or 2
Doc comments, block comments and python docstrings are never allowed.

diff hunk headers count the lines shown and start at the line numbers of the original old and new files.
"""

CHECKED_SUFFIXES = {'.kt': 'kotlin', '.kts': 'kotlin', '.rs': 'rust', '.py': 'python'}

Comment = collections.namedtuple('Comment', 'start end line end_line text standalone kind')
Analysis = collections.namedtuple('Analysis', 'path lang src comments lines blank_lines')


class LexError(Exception):
    def __init__(self, message, offset=0):
        Exception.__init__(self, message)
        self.offset = offset


class GitError(Exception):
    pass


class UsageError(Exception):
    pass


def language_of(path):
    return CHECKED_SUFFIXES.get(os.path.splitext(path)[1])


def skip_block(src, i, spans):
    start = i
    depth = 0
    n = len(src)
    while i < n:
        if src.startswith('/*', i):
            depth += 1
            i += 2
        elif src.startswith('*/', i):
            depth -= 1
            i += 2
            if depth == 0:
                spans.append((start, i, 'block'))
                return i
        else:
            i += 1
    raise LexError('unterminated block comment', start)


def skip_line(src, i, spans):
    j = src.find('\n', i)
    if j < 0:
        j = len(src)
    spans.append((i, j, 'line'))
    return j


def char_literal(src, i, lifetime_ok):
    n = len(src)
    if i + 1 < n and src[i + 1] == '\\':
        j = src.find("'", i + 3)
        if j < 0 or '\n' in src[i:j]:
            raise LexError('unterminated character literal', i)
        return j + 1
    if i + 2 < n and src[i + 2] == "'" and src[i + 1] != '\n':
        return i + 3
    if lifetime_ok:
        return i + 1
    raise LexError('malformed character literal', i)


def kotlin_code(src, i, spans, template):
    n = len(src)
    depth = 0
    while i < n:
        c = src[i]
        if c == '/' and src.startswith('//', i):
            i = skip_line(src, i, spans)
        elif c == '/' and src.startswith('/*', i):
            i = skip_block(src, i, spans)
        elif src.startswith('"""', i):
            i = kotlin_raw_string(src, i + 3, spans)
        elif c == '"':
            i = kotlin_string(src, i + 1, spans)
        elif c == "'":
            i = char_literal(src, i, False)
        elif c == '`':
            j = src.find('`', i + 1)
            if j < 0 or '\n' in src[i:j]:
                raise LexError('unterminated backtick name', i)
            i = j + 1
        elif c == '{':
            depth += 1
            i += 1
        elif c == '}':
            if depth == 0 and template:
                return i + 1
            depth = max(depth - 1, 0)
            i += 1
        else:
            i += 1
    if template:
        raise LexError('unterminated string template', n)
    return i


def kotlin_string(src, i, spans):
    n = len(src)
    start = i - 1
    while i < n:
        c = src[i]
        if c == '\\':
            i += 2
        elif c == '"':
            return i + 1
        elif c == '\n':
            raise LexError('unterminated string', start)
        elif c == '$' and src.startswith('{', i + 1):
            i = kotlin_code(src, i + 2, spans, True)
        else:
            i += 1
    raise LexError('unterminated string', start)


def kotlin_raw_string(src, i, spans):
    n = len(src)
    start = i - 3
    while i < n:
        if src.startswith('"""', i):
            j = i + 3
            while j < n and src[j] == '"':
                j += 1
            return j
        if src[i] == '$' and src.startswith('{', i + 1):
            i = kotlin_code(src, i + 2, spans, True)
        else:
            i += 1
    raise LexError('unterminated raw string', start)


def rust_string(src, i):
    n = len(src)
    start = i - 1
    while i < n:
        c = src[i]
        if c == '\\':
            i += 2
        elif c == '"':
            return i + 1
        else:
            i += 1
    raise LexError('unterminated string', start)


def rust_code(src, i, spans):
    n = len(src)
    while i < n:
        c = src[i]
        if c == '/' and src.startswith('//', i):
            i = skip_line(src, i, spans)
        elif c == '/' and src.startswith('/*', i):
            i = skip_block(src, i, spans)
        elif c == '"':
            i = rust_string(src, i + 1)
        elif c == "'":
            i = char_literal(src, i, True)
        elif c == '_' or c.isalpha():
            j = i + 1
            while j < n and (src[j] == '_' or src[j].isalnum()):
                j += 1
            word = src[i:j]
            following = src[j] if j < n else ''
            if word in ('r', 'br', 'cr') and following in ('"', '#'):
                h = j
                while h < n and src[h] == '#':
                    h += 1
                if h < n and src[h] == '"':
                    closing = '"' + '#' * (h - j)
                    k = src.find(closing, h + 1)
                    if k < 0:
                        raise LexError('unterminated raw string', i)
                    i = k + len(closing)
                else:
                    i = j
            elif word in ('b', 'c') and following == '"':
                i = rust_string(src, j + 1)
            elif word == 'b' and following == "'":
                i = char_literal(src, j, False)
            else:
                i = j
        else:
            i += 1


def char_column(line, byte_column):
    return len(line.encode('utf-8')[:byte_column].decode('utf-8', 'ignore'))


def python_spans(src, starts, lines):
    pending = iter([line + '\n' for line in lines[:-1]] + ([lines[-1]] if lines[-1] else []))
    spans = []
    try:
        for token in tokenize.generate_tokens(lambda: next(pending, '')):
            if token.type == tokenize.COMMENT:
                (r1, c1), (r2, c2) = token.start, token.end
                spans.append((starts[r1 - 1] + c1, starts[r2 - 1] + c2, 'line'))
        tree = ast.parse(src)
    except (tokenize.TokenError, SyntaxError, ValueError) as e:
        raise LexError('python source does not parse: %s' % e, 0)
    for node in ast.walk(tree):
        if not isinstance(node, (ast.Module, ast.ClassDef, ast.FunctionDef, ast.AsyncFunctionDef)):
            continue
        if not node.body:
            continue
        first = node.body[0]
        if isinstance(first, ast.Expr) and isinstance(first.value, ast.Constant) and isinstance(first.value.value, str):
            start = starts[first.lineno - 1] + char_column(lines[first.lineno - 1], first.col_offset)
            end = starts[first.end_lineno - 1] + char_column(lines[first.end_lineno - 1], first.end_col_offset)
            spans.append((start, end, 'docstring'))
    return spans


def split_lines(text):
    lines = text.split('\n')
    if lines and lines[-1] == '':
        lines.pop()
    return lines


def line_starts(src):
    starts = [0]
    for i, c in enumerate(src):
        if c == '\n':
            starts.append(i + 1)
    return starts


def blank_out(src, comments):
    pieces = []
    pos = 0
    for c in comments:
        pieces.append(src[pos:c.start])
        pieces.append(re.sub(r'[^\n]', ' ', src[c.start:c.end]))
        pos = c.end
    pieces.append(src[pos:])
    return ''.join(pieces)


def analyze(path, data):
    lang = language_of(path)
    try:
        src = data.decode('utf-8-sig')
    except UnicodeDecodeError as e:
        raise LexError('not valid UTF-8: %s' % e, 0)
    src = src.replace('\r\n', '\n')
    starts = line_starts(src)
    lines = split_lines(src)
    comments = []
    if lang is not None:
        try:
            if lang == 'python':
                spans = python_spans(src, starts, src.split('\n'))
            else:
                spans = []
                if lang == 'kotlin':
                    kotlin_code(src, 0, spans, False)
                else:
                    rust_code(src, 0, spans)
        except LexError as e:
            raise LexError('line %d: %s' % (bisect.bisect_right(starts, e.offset), e), e.offset)
        for start, end, kind in sorted(set(spans)):
            line = bisect.bisect_right(starts, start)
            end_line = bisect.bisect_right(starts, max(end - 1, start))
            text = src[start:end].rstrip()
            standalone = src[starts[line - 1]:start].strip() == ''
            comments.append(Comment(start, end, line, end_line, text, standalone, kind))
    blank_lines = split_lines(blank_out(src, comments))
    return Analysis(path, lang, src, comments, lines, blank_lines)


PATH_SEGMENT = r'[A-Za-z0-9_.-]+'
PATH_REFERENCE = (r'(?:%(s)s/)+|(?:%(s)s/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*\.(?=[A-Za-z0-9]*[A-Za-z])[A-Za-z0-9]{1,8}'
                  % {'s': PATH_SEGMENT})
REFERENCE = r'(?:owner \d{4}-\d{2}-\d{2}|FGA #\d+|#\d+|https://\S+|%s)' % PATH_REFERENCE
MARKER_BODY = r'%s(?:, %s)*' % (REFERENCE, REFERENCE)
SLASH_MARKER = re.compile(r'^// (' + MARKER_BODY + r')$')
HASH_MARKER = re.compile(r'^# (' + MARKER_BODY + r')$')
NON_PATH_REFERENCE = re.compile(r'owner \d{4}-\d{2}-\d{2}|FGA #\d+|#\d+|https://\S+')
SLASH_DIRECTIVES = [re.compile(p) for p in (
    r'^//noinspection [\w, ]+$',
    r'^// ?language=\S+(?: (?:prefix|suffix)=\S+)*$',
    r'^// ktlint-(?:disable|enable)(?: [\w:.-]+)*$',
    r'^// @formatter:(?:off|on)$',
)]
HASH_DIRECTIVES = [re.compile(p) for p in (
    r'^# noqa(?::[ ]?[A-Z]+[0-9]+(?:[, ]+[A-Z]+[0-9]+)*)?$',
    r'^# type:[ ]?\S.*$',
    r'^# pragma:[ ]?\S.*$',
)]
CODING_LINE = re.compile(r'^# ?(?:-\*- )?coding[:=][ \t]*[-\w.]+(?: -\*-)?$')
SAFETY_HEAD = re.compile(r'^// SAFETY:(?: |$)')
SAFETY_CONTINUATION = re.compile(r'^//(?![/!])')


def rust_safety_allowed(a):
    allowed = set()
    cs = a.comments
    i = 0
    while i < len(cs):
        c = cs[i]
        if not (c.kind == 'line' and c.standalone and SAFETY_HEAD.match(c.text)):
            i += 1
            continue
        j = i
        while (j + 1 < len(cs) and cs[j + 1].kind == 'line' and cs[j + 1].standalone
               and cs[j + 1].line == cs[j].end_line + 1 and SAFETY_CONTINUATION.match(cs[j + 1].text)):
            j += 1
        ln = cs[j].end_line
        while ln < len(a.blank_lines):
            code = a.blank_lines[ln].strip()
            if code == '' or code.startswith('#['):
                ln += 1
                continue
            if re.search(r'\bunsafe\b', code):
                allowed.update(range(i, j + 1))
            break
        i = j + 1
    return allowed


def marker_allowed(pattern, text, exists):
    m = pattern.match(text)
    if not m:
        return False
    return all(NON_PATH_REFERENCE.fullmatch(ref) or exists(ref.rstrip('/')) for ref in m.group(1).split(', '))


def allowed_indexes(a, exists):
    allowed = set()
    for i, c in enumerate(a.comments):
        if c.kind != 'line':
            continue
        if a.lang == 'python':
            if marker_allowed(HASH_MARKER, c.text, exists) or any(p.match(c.text) for p in HASH_DIRECTIVES):
                allowed.add(i)
            elif c.start == 0 and c.text.startswith('#!'):
                allowed.add(i)
            elif c.line <= 2 and c.standalone and CODING_LINE.match(c.text):
                allowed.add(i)
        elif marker_allowed(SLASH_MARKER, c.text, exists) or any(p.match(c.text) for p in SLASH_DIRECTIVES):
            allowed.add(i)
    if a.lang == 'rust':
        allowed |= rust_safety_allowed(a)
    return allowed


def working_tree_exists(cwd):
    return lambda path: os.path.exists(os.path.join(cwd or '.', path))


def tree_exists(rev, cwd):
    known = []

    def exists(path):
        if not known:
            names = git(['ls-tree', '-r', '--name-only', '-z', rev], cwd).decode('utf-8').split('\0')
            paths = set()
            for name in names:
                while name:
                    paths.add(name)
                    name = name.rpartition('/')[0]
            known.append(paths)
        return path in known[0]

    return exists


def refused(a, exists=None):
    ok = allowed_indexes(a, working_tree_exists(None) if exists is None else exists)
    return [c for i, c in enumerate(a.comments) if i not in ok]


def first_line(c):
    return c.text.split('\n')[0].strip()


def git(args, cwd=None):
    try:
        r = subprocess.run(['git'] + list(args), cwd=cwd, capture_output=True)
    except OSError as e:
        raise GitError('cannot run git: %s' % e)
    if r.returncode != 0:
        raise GitError('git %s failed: %s' % (' '.join(args), r.stderr.decode('utf-8', 'replace').strip()))
    return r.stdout


def parse_range(text):
    for separator, triple in (('...', True), ('..', False)):
        if separator in text:
            left, _, right = text.partition(separator)
            if not left or not right or separator in right:
                raise UsageError('RANGE must be A...B or A..B: %r' % text)
            return left, right, triple
    raise UsageError('RANGE must be A...B or A..B: %r' % text)


def changed_files(rng, cwd):
    left, right, triple = rng
    spec = left + ('...' if triple else '..') + right
    raw = git(['diff', '--no-renames', '--name-status', '-z', spec, '--'], cwd)
    parts = raw.decode('utf-8').split('\0')
    if parts and parts[-1] == '':
        parts.pop()
    if len(parts) % 2:
        raise GitError('unreadable git diff --name-status output')
    return [(parts[i][:1], parts[i + 1]) for i in range(0, len(parts), 2)]


def added_lines(rng, path, cwd):
    left, right, triple = rng
    spec = left + ('...' if triple else '..') + right
    raw = git(['diff', '-U0', '--no-color', '--no-renames', spec, '--', path], cwd).decode('utf-8', 'replace')
    added = set()
    for m in re.finditer(r'(?m)^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@', raw):
        start = int(m.group(1))
        count = 1 if m.group(2) is None else int(m.group(2))
        added.update(range(start, start + count))
    return added


def blob(rev, path, cwd):
    return git(['cat-file', 'blob', '%s:%s' % (rev, path)], cwd)


def merge_base(left, right, cwd):
    out = git(['merge-base', left, right], cwd).decode('utf-8').split()
    if not out:
        raise GitError('no merge base of %s and %s' % (left, right))
    return out[0]


def check_command(args, environ, out, err, cwd):
    held_ref = None
    positional = []
    i = 0
    while i < len(args):
        if args[i] == '--held':
            if i + 1 >= len(args):
                raise UsageError('--held needs a REF')
            held_ref = args[i + 1]
            i += 2
        elif args[i].startswith('--held='):
            held_ref = args[i][len('--held='):]
            i += 1
        else:
            positional.append(args[i])
            i += 1
    if len(positional) != 1:
        raise UsageError('check takes one RANGE')
    rng = parse_range(positional[0])
    head_ref = environ.get('HEAD_REF', '')
    if fnmatch.fnmatchcase(head_ref, 'sync/upstream-*'):
        out.write('comment check skipped: HEAD_REF %s is an upstream sync\n' % head_ref)
        return 0
    try:
        files = changed_files(rng, cwd)
    except (GitError, UnicodeDecodeError) as e:
        err.write('comment check failed: %s\n' % e)
        return 1
    if held_ref is not None:
        try:
            git(['rev-parse', '--verify', '--quiet', held_ref + '^{commit}'], cwd)
            held_exists = tree_exists(held_ref, cwd)
            held_exists('')
        except GitError as e:
            err.write('comment check failed: --held ref %s is missing or unreadable: %s\n' % (held_ref, e))
            return 1
    exists = tree_exists(rng[1], cwd)
    findings = 0
    errors = 0
    checked = 0
    for status, path in files:
        if status == 'D' or language_of(path) is None:
            continue
        checked += 1
        try:
            added = added_lines(rng, path, cwd)
            a = analyze(path, blob(rng[1], path, cwd))
            bad = refused(a, exists)
        except (GitError, LexError, UnicodeDecodeError) as e:
            err.write('%s: error: %s\n' % (path, e))
            errors += 1
            continue
        held = set()
        if held_ref is not None and bad and held_exists(path):
            try:
                held = {normalised(c) for c in analyze(path, blob(held_ref, path, cwd)).comments}
            except (GitError, LexError, UnicodeDecodeError) as e:
                err.write('%s: error: unreadable in %s: %s\n' % (path, held_ref, e))
                errors += 1
                continue
        for c in bad:
            if normalised(c) in held:
                continue
            if any(ln in added for ln in range(c.line, c.end_line + 1)):
                out.write('%s:%d: %s\n' % (path, c.line, first_line(c)))
                findings += 1
    if findings or errors:
        err.write('comment check failed: %d comment(s) outside the allow-list, %d error(s); '
                  'see the comment rule in AGENTS.md\n' % (findings, errors))
        return 1
    out.write('comment check passed: %d file(s) checked\n' % checked)
    return 0


def kept_lines(a):
    kept = []
    for i, (line, blank) in enumerate(zip(a.lines, a.blank_lines)):
        if line.strip() and not blank.strip():
            continue
        kept.append((i + 1, blank.rstrip()))
    return kept


def diff_checked(path, old, new, out):
    old_lines = kept_lines(old)
    new_lines = kept_lines(new)
    matcher = difflib.SequenceMatcher(None, [t for _, t in old_lines], [t for _, t in new_lines], autojunk=False)
    groups = list(matcher.get_grouped_opcodes(3))
    if all(tag == 'equal' for group in groups for tag, *_ in group):
        return
    out.write('diff --git a/%s b/%s\n--- a/%s\n+++ b/%s\n' % (path, path, path, path))
    for group in groups:
        o1, o2 = group[0][1], group[-1][2]
        n1, n2 = group[0][3], group[-1][4]
        old_start = old_lines[o1][0] if o2 > o1 else (old_lines[o1 - 1][0] if o1 > 0 else 0)
        new_start = new_lines[n1][0] if n2 > n1 else (new_lines[n1 - 1][0] if n1 > 0 else 0)
        out.write('@@ -%d,%d +%d,%d @@\n' % (old_start, o2 - o1, new_start, n2 - n1))
        for tag, i1, i2, j1, j2 in group:
            if tag == 'equal':
                for _, text in old_lines[i1:i2]:
                    out.write(' %s\n' % text)
                continue
            for _, text in old_lines[i1:i2]:
                out.write('-%s\n' % text)
            for _, text in new_lines[j1:j2]:
                out.write('+%s\n' % text)


def diff_command(args, environ, out, err, cwd):
    if len(args) != 1:
        raise UsageError('diff takes one RANGE')
    rng = parse_range(args[0])
    left, right, triple = rng
    spec = left + ('...' if triple else '..') + right
    try:
        files = changed_files(rng, cwd)
        old_rev = merge_base(left, right, cwd) if triple else left
    except (GitError, UnicodeDecodeError) as e:
        err.write('comment check diff failed: %s\n' % e)
        return 1
    errors = 0
    for status, path in files:
        try:
            if language_of(path) is None:
                out.write(git(['diff', '--no-color', '--no-renames', spec, '--', path], cwd).decode('utf-8', 'replace'))
                continue
            old = analyze(path, b'' if status == 'A' else blob(old_rev, path, cwd))
            new = analyze(path, b'' if status == 'D' else blob(right, path, cwd))
            diff_checked(path, old, new, out)
        except (GitError, LexError, UnicodeDecodeError) as e:
            err.write('%s: error: %s\n' % (path, e))
            errors += 1
    return 1 if errors else 0


def show_command(args, environ, out, err, cwd):
    if len(args) not in (1, 2):
        raise UsageError('show takes PATH [REF]')
    path = args[0]
    try:
        if len(args) == 2:
            data = blob(args[1], path, cwd)
        else:
            with open(os.path.join(cwd or '.', path), 'rb') as f:
                data = f.read()
        a = analyze(path, data)
    except (GitError, LexError, OSError, UnicodeDecodeError) as e:
        err.write('%s: error: %s\n' % (path, e))
        return 1
    lines = a.blank_lines if a.lang is not None else a.lines
    for i, line in enumerate(lines):
        out.write('%6d\t%s\n' % (i + 1, line.rstrip()))
    return 0


def normalised(c):
    return ' '.join(c.text.split())


def touched_command(args, environ, out, err, cwd):
    upstream = 'upstream/master'
    positional = []
    i = 0
    while i < len(args):
        if args[i] == '--upstream':
            if i + 1 >= len(args):
                raise UsageError('--upstream needs a REF')
            upstream = args[i + 1]
            i += 2
        elif args[i].startswith('--upstream='):
            upstream = args[i][len('--upstream='):]
            i += 1
        else:
            positional.append(args[i])
            i += 1
    if len(positional) != 1:
        raise UsageError('touched takes one RANGE')
    rng = parse_range(positional[0])
    try:
        files = changed_files(rng, cwd)
    except (GitError, UnicodeDecodeError) as e:
        err.write('comment check touched failed: %s\n' % e)
        return 1
    try:
        git(['rev-parse', '--verify', '--quiet', upstream + '^{commit}'], cwd)
        have_upstream = True
    except GitError:
        have_upstream = False
        err.write('note: upstream ref %s not found; listing every comment\n' % upstream)
    exists = tree_exists(rng[1], cwd)
    errors = 0
    for status, path in files:
        if status == 'D' or language_of(path) is None:
            continue
        try:
            a = analyze(path, blob(rng[1], path, cwd))
            bad = refused(a, exists)
        except (GitError, LexError, UnicodeDecodeError) as e:
            err.write('%s: error: %s\n' % (path, e))
            errors += 1
            continue
        held = set()
        if have_upstream:
            try:
                held = {normalised(c) for c in analyze(path, blob(upstream, path, cwd)).comments}
            except (GitError, LexError, UnicodeDecodeError):
                err.write('note: %s is missing or unreadable in %s; listing every comment of it\n' % (path, upstream))
        for c in bad:
            if normalised(c) not in held:
                out.write('%s:%d: %s\n' % (path, c.line, first_line(c)))
    return 1 if errors else 0


COMMANDS = {
    'check': check_command,
    'diff': diff_command,
    'show': show_command,
    'touched': touched_command,
}


def run(argv, environ=None, out=None, err=None, cwd=None):
    environ = os.environ if environ is None else environ
    out = sys.stdout if out is None else out
    err = sys.stderr if err is None else err
    if argv and argv[0] in ('-h', '--help'):
        out.write(USAGE)
        return 0
    try:
        if not argv or argv[0] not in COMMANDS:
            raise UsageError('MODE must be one of: %s' % ', '.join(sorted(COMMANDS)))
        return COMMANDS[argv[0]](argv[1:], environ, out, err, cwd)
    except UsageError as e:
        err.write('error: %s\n%s' % (e, USAGE))
        return 2
    except Exception as e:
        err.write('comment check failed: unexpected %s: %s\n' % (type(e).__name__, e))
        return 1


if __name__ == '__main__':
    sys.stdout.reconfigure(encoding='utf-8', errors='replace')
    sys.stderr.reconfigure(encoding='utf-8', errors='replace')
    sys.exit(run(sys.argv[1:]))
