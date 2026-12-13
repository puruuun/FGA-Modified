import ast
import io
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import comment_check as cc

SCRIPT = os.path.join(HERE, 'comment_check.py')
TEST_FILE = os.path.abspath(__file__)


def analyzed(path, text):
    return cc.analyze(path, text.encode('utf-8'))


def comment_texts(path, text):
    return [c.text for c in analyzed(path, text).comments]


KNOWN_PATHS = {'docs', 'docs/qa', 'docs/agents', 'native', 'AGENTS.md', 'docs/agents/rust-native.md',
               'docs/qa/0025-stage-0-baseline.md'}


def known(path):
    return path in KNOWN_PATHS


def refused_texts(path, text, exists=known):
    return [c.text for c in cc.refused(analyzed(path, text), exists)]


def run(args, env=None, cwd=None):
    out, err = io.StringIO(), io.StringIO()
    code = cc.run(list(args), {} if env is None else env, out, err, cwd)
    return code, out.getvalue(), err.getvalue()


class KotlinLexerTest(unittest.TestCase):
    def kt(self, text):
        return comment_texts('A.kt', text)

    def test_slashes_and_urls_in_strings_are_not_comments(self):
        self.assertEqual(self.kt('val u = "http://example.com//x"\n'), [])
        self.assertEqual(self.kt('val u = "/* not */"\n'), [])

    def test_comment_after_a_string_is_found(self):
        self.assertEqual(self.kt('val a = "x" // real\n'), ['// real'])

    def test_escaped_quote_does_not_end_the_string(self):
        self.assertEqual(self.kt('val a = "\\"// not"\nval b = 1 // yes\n'), ['// yes'])
        self.assertEqual(self.kt('val a = "\\\\" // yes\n'), ['// yes'])

    def test_template_holding_quotes(self):
        self.assertEqual(self.kt('val a = "${b("//q")} // not"\nval c = 1 // yes\n'), ['// yes'])

    def test_comment_inside_a_template_expression(self):
        self.assertEqual(self.kt('val a = "${ /* c */ b }"\n'), ['/* c */'])

    def test_braces_inside_a_template_expression(self):
        self.assertEqual(self.kt('val a = "${ mapOf(1 to { 2 }) } // not"\n// real\n'), ['// real'])

    def test_plain_dollar_is_not_a_template(self):
        self.assertEqual(self.kt('val a = "$a // x"\n// real\n'), ['// real'])

    def test_raw_string(self):
        src = 'val a = """\n// not\n/* not */ "quoted" ""x""\n"""\n// real\n'
        self.assertEqual(self.kt(src), ['// real'])

    def test_raw_string_closed_by_four_quotes(self):
        self.assertEqual(self.kt('val a = """x""""\n// real\n'), ['// real'])

    def test_raw_string_with_template_holding_a_raw_string(self):
        src = 'val a = """${b("""//n""")} // n"""\n// real\n'
        self.assertEqual(self.kt(src), ['// real'])

    def test_nested_block_comments(self):
        self.assertEqual(self.kt('/* a /* b */ c */ val x = 1 // t\n'), ['/* a /* b */ c */', '// t'])

    def test_multi_line_block_comment_lines(self):
        c = analyzed('A.kt', 'a\n/**\n * x\n */\nb\n').comments[0]
        self.assertEqual((c.line, c.end_line, c.kind), (2, 4, 'block'))

    def test_character_literals(self):
        src = "val a = '/'\nval b = '\"'\nval c = '\\''\nval d = '\\\\'\nval e = '\\u0041'\n// real\n"
        self.assertEqual(self.kt(src), ['// real'])

    def test_backtick_name(self):
        self.assertEqual(self.kt('fun `a // b`() {}\n// real\n'), ['// real'])

    def test_crlf_and_bom(self):
        a = cc.analyze('A.kt', b'\xef\xbb\xbfval a = 1 // x\r\nval b = 2 // y\r\n')
        self.assertEqual([(c.line, c.text) for c in a.comments], [(1, '// x'), (2, '// y')])

    def test_kts_uses_the_kotlin_lexer(self):
        self.assertEqual(comment_texts('build.gradle.kts', 'val a = "//x" // y\n'), ['// y'])

    def test_trailing_comment_is_not_standalone(self):
        a = analyzed('A.kt', 'val a = 1 // x\n// y\n')
        self.assertEqual([c.standalone for c in a.comments], [False, True])

    def test_unterminated_input_is_an_error(self):
        for src in ('/* open\n', 'val a = "abc\n', 'val a = "${ b\n', 'val a = """abc\n', "val a = 'ab'\n", 'fun `a\n'):
            with self.assertRaises(cc.LexError, msg=src):
                analyzed('A.kt', src)

    def test_error_names_the_line(self):
        with self.assertRaises(cc.LexError) as cm:
            analyzed('A.kt', 'val a = 1\n\n/* open\n')
        self.assertIn('line 3', str(cm.exception))


class RustLexerTest(unittest.TestCase):
    def rs(self, text):
        return comment_texts('a.rs', text)

    def test_strings_and_urls(self):
        self.assertEqual(self.rs('let u = "http://x//y"; // real\n'), ['// real'])
        self.assertEqual(self.rs('let u = "a\\"// not";\n// real\n'), ['// real'])

    def test_multi_line_string_with_escaped_newline(self):
        self.assertEqual(self.rs('let u = "a\\\n// not";\n// real\n'), ['// real'])

    def test_raw_strings(self):
        self.assertEqual(self.rs('let u = r"// not";\n// real\n'), ['// real'])
        self.assertEqual(self.rs('let u = r#"a " // not"#;\n// real\n'), ['// real'])
        self.assertEqual(self.rs('let u = r##"a "# // not"##;\n// real\n'), ['// real'])

    def test_byte_and_c_strings(self):
        self.assertEqual(self.rs('let u = b"// not";\n// real\n'), ['// real'])
        self.assertEqual(self.rs('let u = br#"// not"#;\n// real\n'), ['// real'])
        self.assertEqual(self.rs('let u = c"// not";\n// real\n'), ['// real'])

    def test_raw_identifier_is_not_a_raw_string(self):
        self.assertEqual(self.rs('let r#type = 1; // real\n'), ['// real'])

    def test_nested_block_comments(self):
        self.assertEqual(self.rs('/* a /* b */ c */ let x = 1;\n'), ['/* a /* b */ c */'])

    def test_doc_comments_are_comments(self):
        self.assertEqual(self.rs('/// doc\n//! inner\n/** d */\nfn f() {}\n'), ['/// doc', '//! inner', '/** d */'])

    def test_character_literals(self):
        src = "let a = '/';\nlet b = '\"';\nlet c = '\\'';\nlet d = b'\"';\nlet e = b'\\'';\nlet f = '\\u{1F600}';\n// real\n"
        self.assertEqual(self.rs(src), ['// real'])

    def test_lifetimes_and_labels(self):
        src = "fn f<'a>(x: &'a str) -> &'a str { x } // one\n'outer: loop { break 'outer; } // two\nstruct S<'static>; // three\n"
        self.assertEqual(self.rs(src), ['// one', '// two', '// three'])

    def test_lifetime_followed_by_a_string_with_slashes(self):
        self.assertEqual(self.rs("fn f<'a>(x: &'a str) { let u = \"//\"; } // real\n"), ['// real'])

    def test_unterminated_input_is_an_error(self):
        for src in ('/* open\n', 'let a = "abc\n', 'let a = r#"abc"\n', "let a = b'ab';\n"):
            with self.assertRaises(cc.LexError, msg=src):
                analyzed('a.rs', src)


class PythonLexerTest(unittest.TestCase):
    def py(self, text):
        return comment_texts('a.py', text)

    def test_hash_in_strings_is_not_a_comment(self):
        self.assertEqual(self.py('x = "# no"\ny = f"{x}# no"  # yes\n'), ['# yes'])

    def test_docstrings_are_found_with_their_lines(self):
        src = '"""module"""\nclass A:\n    """cls\n    more"""\n    def f(self):\n        """fn"""\n\nasync def g():\n    """async"""\n'
        a = analyzed('a.py', src)
        self.assertEqual([(c.kind, c.line, c.end_line) for c in a.comments],
                         [('docstring', 1, 1), ('docstring', 3, 4), ('docstring', 6, 6), ('docstring', 9, 9)])

    def test_other_string_statements_are_not_docstrings(self):
        self.assertEqual(self.py('x = 1\n"not a docstring"\n'), [])

    def test_docstring_after_non_ascii_name_is_blanked_in_place(self):
        a = analyzed('a.py', 'class \u00c9: "doc"\n')
        self.assertEqual([l.rstrip() for l in a.blank_lines], ['class \u00c9:'])

    def test_syntax_error_is_an_error(self):
        for src in ('def f(:\n', 'x = (\n', 'if x:\npass\n'):
            with self.assertRaises(cc.LexError, msg=src):
                analyzed('a.py', src)


class AllowListTest(unittest.TestCase):
    def assert_allowed(self, path, lines):
        for line in lines:
            with self.subTest(line=line):
                self.assertEqual(refused_texts(path, line + '\n'), [])

    def assert_refused(self, path, lines):
        for line in lines:
            with self.subTest(line=line):
                self.assertNotEqual(refused_texts(path, line + '\n'), [])

    def test_source_markers_are_allowed(self):
        self.assert_allowed('A.kt', [
            '// owner 2026-12-04, #849',
            '// #849',
            '// FGA #12',
            '// owner 2026-12-04',
            '// docs/qa/0025-stage-0-baseline.md',
            '// native/',
            '// AGENTS.md',
            '// https://example.com/a?b=1,2',
            '// owner 2026-12-04, #849, FGA #3, docs/agents/rust-native.md, https://x.y/z',
            'val a = 1 // owner 2026-12-04, #849',
            '    val b = 2 // #849 ',
        ])
        self.assert_allowed('a.rs', ['// owner 2026-12-04, #849', 'let a = 1; // #12'])
        self.assert_allowed('a.py', ['# owner 2026-12-04, #849', 'a = 1  # #12'])

    def test_near_misses_of_the_marker_are_refused(self):
        lines = [
            '// see #849',
            '// owner 2026-12-04: lowered to 0.80',
            '// TODO(#12)',
            '// owner 2026-12-04 #849',
            '// #849,#850',
            '// #849, ',
            '// #849 fixed',
            '// #849.',
            '//#849',
            '//  #849',
            '// owner 2026-12-4',
            '// owner  2026-12-04',
            '// Owner 2026-12-04',
            '// FGA#12',
            '// FGA 12',
            '// #',
            '// #12a',
            '// and/or',
            '// 1.8.3',
            '// 0.80',
            '// http://example.com',
            '// explain',
            '//',
            '// ',
            '// owner 2026-12-04, explain',
            '// docs/qa/x.md explains it',
            'val a = 1 // why',
        ]
        self.assert_refused('A.kt', lines)
        self.assert_refused('a.rs', lines)
        self.assert_refused('a.py', ['# ' + l[3:] if l.startswith('// ') else '#' + l[2:] for l in lines])

    def test_a_path_reference_must_exist(self):
        self.assert_allowed('A.kt', ['// docs/agents/', '// docs/agents/rust-native.md', '// AGENTS.md',
                                     '// #849, docs/agents/', '// owner 2026-12-04, AGENTS.md'])
        self.assert_refused('A.kt', [
            '// docs/agents/missing.md',
            '// docs/missing/',
            '// Missing.md',
            '// #849, docs/agents/missing.md',
            '// docs/agents/rust-native.md, tolerance.high',
        ])
        self.assertEqual(refused_texts('a.py', '# AGENTS.md\n'), [])
        self.assertEqual(refused_texts('a.py', '# Missing.md\n'), ['# Missing.md'])

    def test_words_with_dots_or_slashes_are_not_references(self):
        self.assert_refused('A.kt', [
            '// tolerance.high',
            '// value.ok, threshold.safe',
            '// and/or/',
            '// never/throws/',
            '// e.g',
        ])
        self.assert_refused('a.rs', ['// tolerance.high', '// and/or/', '// e.g'])
        self.assert_refused('a.py', ['# tolerance.high', '# and/or/', '# e.g'])

    def test_references_other_than_paths_need_no_file(self):
        nothing = lambda path: False
        for src in ('// owner 2026-12-04, #849\n', '// FGA #3\n', '// https://example.com/a/b.md\n'):
            self.assertEqual(refused_texts('A.kt', src, nothing), [], src)

    def test_doc_and_block_comments_are_always_refused(self):
        self.assert_refused('A.kt', ['/** doc */', '/* #849 */', '/* x */ val a = 1', '/// #849', '//! #849'])
        self.assert_refused('a.rs', ['/// #849', '//! #849', '/** #849 */', '/* #849 */'])
        self.assertEqual(len(refused_texts('A.kt', '/**\n * a\n */\nclass A\n')), 1)

    def test_tool_directives_are_allowed(self):
        self.assert_allowed('A.kt', [
            '//noinspection UnusedImport',
            '//noinspection unchecked, UNCHECKED_CAST',
            '// language=regex',
            '// language=JSON prefix=x',
            '// ktlint-disable',
            '// ktlint-enable',
            '// ktlint-disable no-wildcard-imports',
            '// @formatter:off',
            '// @formatter:on',
            'val a = 1 // ktlint-disable',
        ])
        self.assert_allowed('a.rs', ['// @formatter:off', '//noinspection RsUnresolvedPath', '// language=sql'])

    def test_near_misses_of_directives_are_refused(self):
        self.assert_refused('A.kt', [
            '// noinspection UnusedImport',
            '//noinspection',
            '//noinspection explained!',
            '// language',
            '// language=regex because',
            '// ktlint-disable-next-line',
            '// ktlint-disable, #12',
            '// @formatter:ofx',
            '// @formatter:off here',
            '// @Suppress',
        ])

    def test_python_directives_are_allowed(self):
        self.assert_allowed('a.py', [
            'import os  # noqa',
            'import os  # noqa: F401',
            'import os  # noqa: E501, F401',
            'x = 1  # type: int',
            '# type: ignore',
            'if x:  # pragma: no cover\n    pass',
        ])

    def test_python_near_misses_are_refused(self):
        self.assert_refused('a.py', [
            'import os  # noqa because it is used',
            'import os  # NOQA',
            'x = 1  # types: int',
            '# type:',
            '# pragma no cover',
            '# fmt: off',
            '# pylint: disable=x',
        ])

    def test_python_shebang_and_coding_line(self):
        self.assertEqual(refused_texts('a.py', '#!/usr/bin/env python3\nx = 1\n'), [])
        self.assertEqual(refused_texts('a.py', '# -*- coding: utf-8 -*-\nx = 1\n'), [])
        self.assertEqual(refused_texts('a.py', 'x = 1\n# coding=utf-8\n'), [])
        self.assertEqual(refused_texts('a.py', 'x = 1\ny = 2\n#!/usr/bin/env python3\n'), ['#!/usr/bin/env python3'])
        self.assertEqual(refused_texts('a.py', 'x = 1\ny = 2\n# coding: utf-8\n'), ['# coding: utf-8'])
        self.assertEqual(refused_texts('a.py', ' #!/usr/bin/env python3\nx = 1\n'), ['#!/usr/bin/env python3'])

    def test_python_docstrings_are_refused(self):
        self.assertEqual(len(refused_texts('a.py', '"""usage"""\nx = 1\n')), 1)
        self.assertEqual(len(refused_texts('a.py', 'def f():\n    """usage"""\n')), 1)
        self.assertEqual(refused_texts('a.py', 'USAGE = """usage"""\n'), [])

    def test_rust_safety_comment_before_unsafe(self):
        ok = [
            '// SAFETY: the pointer is valid\nunsafe { f() }\n',
            '// SAFETY: a\n// continues here\n//   and here\nunsafe { f() }\n',
            '    // SAFETY: a\n    let x = unsafe { f() };\n',
            '// SAFETY: a\n\nunsafe impl Send for A {}\n',
            '// SAFETY: a\n#[allow(dead_code)]\nunsafe impl Send for A {}\n',
            '// SAFETY:\n// the reason is below\nunsafe { f() }\n',
        ]
        for src in ok:
            with self.subTest(src=src):
                self.assertEqual(refused_texts('a.rs', src), [])

    def test_rust_safety_near_misses_are_refused(self):
        bad = [
            '// SAFETY: a\nlet x = 1;\nunsafe { f() }\n',
            '// SAFETY: a\n',
            'f(); // SAFETY: a\nunsafe { f() }\n',
            '/// SAFETY: a\nunsafe { f() }\n',
            '// safety: a\nunsafe { f() }\n',
            '// SAFETY:a\nunsafe { f() }\n',
            '// Safety: a\nunsafe { f() }\n',
            '// plain\n// more\nunsafe { f() }\n',
            '/* SAFETY: a */\nunsafe { f() }\n',
        ]
        for src in bad:
            with self.subTest(src=src):
                self.assertNotEqual(refused_texts('a.rs', src), [])

    def test_rust_safety_continuation_must_be_directly_below(self):
        self.assertEqual(refused_texts('a.rs', '// SAFETY: a\n\n// detached\nunsafe { f() }\n'), ['// detached'])
        self.assertEqual(refused_texts('a.rs', '// SAFETY: a\n/// doc\nunsafe { f() }\n'), ['/// doc'])
        self.assertEqual(refused_texts('a.rs', '// SAFETY: a\n// b\n//! c\nunsafe { f() }\n'), ['//! c'])

    def test_safety_comment_is_not_a_kotlin_directive(self):
        self.assertEqual(refused_texts('A.kt', '// SAFETY: a\nunsafe { f() }\n'), ['// SAFETY: a'])


class RepoCase(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp(prefix='comment-check-')
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.repo = os.path.join(self.tmp, 'repo')
        os.makedirs(self.repo)
        self.git('init', '-q', '-b', 'main', '.')
        self.git('config', 'user.email', 't@example.com')
        self.git('config', 'user.name', 't')
        self.git('config', 'core.autocrlf', 'false')
        self.git('config', 'commit.gpgsign', 'false')

    def git(self, *args):
        r = subprocess.run(['git', *args], cwd=self.repo, capture_output=True)
        self.assertEqual(r.returncode, 0, (args, r.stderr))
        return r.stdout.decode('utf-8')

    def write(self, rel, text):
        path = os.path.join(self.repo, *rel.split('/'))
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, 'wb') as f:
            f.write(text if isinstance(text, bytes) else text.encode('utf-8'))

    def commit(self, message='c'):
        self.git('add', '-A')
        self.git('commit', '-q', '--allow-empty', '-m', message)
        return self.git('rev-parse', 'HEAD').strip()

    def run_cc(self, *args, env=None):
        return run(args, env, self.repo)


BASE_KT = (
    '/**\n'
    ' * old doc\n'
    ' */\n'
    'class Foo {\n'
    '    // old comment\n'
    '    val a = 1\n'
    '    val b = 2\n'
    '}\n'
)


class CheckTest(RepoCase):
    def setUp(self):
        RepoCase.setUp(self)
        self.write('Foo.kt', BASE_KT)
        self.base = self.commit('base')

    def change(self, path, text):
        self.write(path, text)
        return self.commit('change')

    def check(self, env=None, rng=None):
        return self.run_cc('check', rng or self.base + '...HEAD', env=env)

    def test_added_comment_outside_the_list_is_reported(self):
        self.change('Foo.kt', BASE_KT.replace('    val a = 1\n', '    // explain\n    val a = 1\n'))
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('Foo.kt:6: // explain', out)

    def test_added_marker_passes(self):
        self.change('Foo.kt', BASE_KT.replace('    val a = 1\n', '    // owner 2026-12-04, #849\n    val a = 1\n'))
        code, out, err = self.check()
        self.assertEqual((code, err), (0, ''))
        self.assertIn('passed', out)

    def test_a_path_reference_must_exist_in_the_head_commit(self):
        self.write('docs/agents/a.md', 'a\n')
        self.commit('docs')
        self.change('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // docs/agents/a.md, docs/agents/'))
        self.assertEqual(self.check()[0], 0)
        self.change('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // docs/agents/missing.md'))
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('// docs/agents/missing.md', out)

    def test_a_path_that_exists_only_in_the_working_tree_is_refused(self):
        self.change('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // later.md'))
        self.write('later.md', 'x\n')
        self.assertEqual(self.check()[0], 1)
        self.write('later.md', 'x\n')
        self.commit('add it')
        self.assertEqual(self.check()[0], 0)

    def test_a_path_deleted_in_the_head_commit_is_refused(self):
        self.write('gone.md', 'x\n')
        self.commit('add')
        self.write('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // gone.md'))
        self.git('rm', '-q', 'gone.md')
        self.commit('use then delete')
        self.assertEqual(self.check()[0], 1)

    def test_added_trailing_comment_is_reported(self):
        self.change('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // why'))
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('Foo.kt:6: // why', out)

    def test_old_comments_on_untouched_lines_pass(self):
        self.change('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 3'))
        self.assertEqual(self.check()[0], 0)

    def test_added_line_inside_an_old_kdoc_is_reported_at_the_kdoc_start(self):
        self.change('Foo.kt', BASE_KT.replace(' * old doc\n', ' * old doc\n * and a new line\n'))
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('Foo.kt:1: /**', out)

    def test_removing_a_line_of_an_old_kdoc_passes(self):
        self.change('Foo.kt', BASE_KT.replace(' * old doc\n', ''))
        self.assertEqual(self.check()[0], 0)

    def test_deleted_file_is_skipped(self):
        self.git('rm', '-q', 'Foo.kt')
        self.commit('delete')
        code, out, err = self.check()
        self.assertEqual((code, err), (0, ''))

    def test_renamed_file_counts_as_added(self):
        self.git('mv', 'Foo.kt', 'Bar.kt')
        self.commit('rename')
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('Bar.kt:1: /**', out)
        self.assertIn('Bar.kt:5: // old comment', out)

    def test_contents_come_from_the_head_commit_not_the_working_tree(self):
        self.change('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 3'))
        self.write('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 3 // dirty'))
        self.assertEqual(self.check()[0], 0)
        self.git('checkout', '-q', '--', 'Foo.kt')
        self.change('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 4 // committed'))
        self.write('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 4'))
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('// committed', out)

    def test_two_dot_and_three_dot_ranges(self):
        head = self.change('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // why'))
        for rng in (self.base + '...' + head, self.base + '..' + head):
            code, out, err = self.check(rng=rng)
            self.assertEqual(code, 1, rng)
            self.assertIn('// why', out)

    def test_three_dot_ignores_changes_that_only_the_base_side_made(self):
        self.git('checkout', '-q', '-b', 'topic')
        self.change('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 3'))
        self.git('checkout', '-q', 'main')
        self.write('Foo.kt', BASE_KT.replace('    // old comment\n', ''))
        self.commit('base side')
        self.assertEqual(self.run_cc('check', 'main...topic')[0], 0)
        self.assertEqual(self.run_cc('check', 'main..topic')[0], 1)

    def test_other_file_types_are_not_checked(self):
        self.write('README.md', '<!-- c -->\n')
        self.write('ci.yml', '# c\na: 1  # c\n')
        self.write('run.sh', '# c\n')
        self.write('Cargo.toml', '# c\n')
        self.commit('others')
        code, out, err = self.check()
        self.assertEqual((code, err), (0, ''))

    def test_every_checked_type_is_read(self):
        self.write('a.rs', 'fn f() {} // c\n')
        self.write('b.py', 'x = 1  # c\n')
        self.write('c.kts', 'val x = 1 // c\n')
        self.commit('types')
        code, out, err = self.check()
        self.assertEqual(code, 1)
        for name in ('a.rs:1', 'b.py:1', 'c.kts:1'):
            self.assertIn(name, out)

    def test_a_multi_line_safety_comment_passes(self):
        self.write('a.rs', 'fn f() {\n    // SAFETY: first\n    // second\n    unsafe { g() }\n}\n')
        self.commit('rust')
        code, out, err = self.check()
        self.assertEqual((code, err), (0, ''))

    def test_paths_with_spaces_and_non_ascii_letters(self):
        self.write('My File.kt', 'val a = 1 // x\n')
        self.write('\ud55c\uae00.kt', 'val a = 1 // y\n')
        self.commit('names')
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('My File.kt:1: // x', out)
        self.assertIn('\ud55c\uae00.kt:1: // y', out)

    def test_upstream_sync_branch_is_skipped(self):
        self.change('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // why'))
        code, out, err = self.check(env={'HEAD_REF': 'sync/upstream-2026-12-05'})
        self.assertEqual(code, 0)
        self.assertIn('skipped', out)
        for ref in ('', 'sync/other', 'feat/sync/upstream-x', 'sync/upstream'):
            self.assertEqual(self.check(env={'HEAD_REF': ref})[0], 1, ref)

    def test_usage_errors_exit_2(self):
        for args in ([], ['nope'], ['check'], ['check', 'abc'], ['check', 'a...'], ['check', '..b'],
                     ['check', 'a', 'b'], ['diff'], ['show'], ['touched'], ['touched', 'a..b', '--upstream']):
            code, out, err = self.run_cc(*args)
            self.assertEqual(code, 2, args)
            self.assertIn('usage:', err)

    def test_help_prints_the_usage(self):
        code, out, err = self.run_cc('-h')
        self.assertEqual(code, 0)
        self.assertIn('usage:', out)

    def test_unknown_revision_exits_1(self):
        code, out, err = self.check(rng='nosuchrev...HEAD')
        self.assertEqual(code, 1)
        self.assertIn('git', err)

    def test_outside_a_repository_exits_1(self):
        plain = os.path.join(self.tmp, 'plain')
        os.makedirs(plain)
        code, out, err = run(['check', 'a...b'], {}, plain)
        self.assertEqual(code, 1)
        self.assertNotIn('passed', out)

    def test_lexer_failure_exits_1_with_the_reason(self):
        self.change('Foo.kt', BASE_KT + '/* open\n')
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('Foo.kt: error: line 9: unterminated block comment', err)

    def test_python_syntax_error_exits_1(self):
        self.change('a.py', 'def f(:\n')
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('a.py: error:', err)

    def test_unreadable_file_exits_1(self):
        self.change('Bad.kt', b'val a = "\xff\xfe"\n')
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('Bad.kt: error:', err)

    def test_an_error_in_one_file_does_not_hide_a_finding_in_another(self):
        self.write('Bad.kt', '/* open\n')
        self.write('Foo.kt', BASE_KT.replace('val a = 1', 'val a = 1 // why'))
        self.commit('both')
        code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('Foo.kt:6: // why', out)
        self.assertIn('Bad.kt: error:', err)

    def test_an_unexpected_exception_exits_1(self):
        with mock.patch.object(cc, 'changed_files', side_effect=RuntimeError('boom')):
            code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('boom', err)
        self.assertNotIn('passed', out)

    def test_a_failing_added_line_query_exits_1(self):
        self.change('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 3'))
        with mock.patch.object(cc, 'added_lines', side_effect=cc.GitError('git diff failed')):
            code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('git diff failed', err)

    def test_a_failing_blob_read_exits_1(self):
        self.change('Foo.kt', BASE_KT.replace('val b = 2', 'val b = 3'))
        with mock.patch.object(cc, 'blob', side_effect=cc.GitError('git cat-file failed')):
            code, out, err = self.check()
        self.assertEqual(code, 1)
        self.assertIn('git cat-file failed', err)


class HeldTest(RepoCase):
    def setUp(self):
        RepoCase.setUp(self)
        self.write('Foo.kt', BASE_KT)
        self.commit('base')
        self.git('branch', 'rust')
        self.write('Bar.kt', 'class Bar {\n    // fork note\n    val a = 1\n}\n')
        self.commit('main adds a comment')
        self.git('checkout', '-q', 'rust')
        self.write('Own.kt', 'class Own\n')
        self.before = self.commit('rust work')

    def merge_main(self):
        self.git('merge', '--no-ff', '-q', '-m', 'merge main', 'main')
        return self.git('rev-parse', 'HEAD').strip()

    def test_a_comment_main_holds_fails_without_held_and_passes_with_it(self):
        after = self.merge_main()
        rng = self.before + '..' + after
        code, out, err = self.run_cc('check', rng)
        self.assertEqual(code, 1)
        self.assertIn('Bar.kt:2: // fork note', out)
        code, out, err = self.run_cc('check', rng, '--held', 'main')
        self.assertEqual((code, err), (0, ''))

    def test_a_new_comment_on_the_branch_is_still_refused_with_held(self):
        self.merge_main()
        self.write('Own.kt', 'class Own {\n    // new here\n}\n')
        after = self.commit('own comment')
        code, out, err = self.run_cc('check', self.before + '..' + after, '--held', 'main')
        self.assertEqual(code, 1)
        self.assertIn('Own.kt:2: // new here', out)
        self.assertNotIn('Bar.kt', out)

    def test_a_new_comment_in_a_file_main_holds_is_still_refused_with_held(self):
        self.merge_main()
        self.write('Bar.kt', 'class Bar {\n    // fork note\n    val a = 1\n    // fresh note\n}\n')
        after = self.commit('new comment next to a held one')
        code, out, err = self.run_cc('check', self.before + '..' + after, '--held', 'main')
        self.assertEqual(code, 1)
        self.assertIn('Bar.kt:4: // fresh note', out)
        self.assertNotIn('Bar.kt:2', out)

    def test_the_same_text_in_another_file_is_still_refused_with_held(self):
        self.merge_main()
        self.write('Own.kt', 'class Own {\n    // fork note\n}\n')
        after = self.commit('same text elsewhere')
        code, out, err = self.run_cc('check', self.before + '..' + after, '--held', 'main')
        self.assertEqual(code, 1)
        self.assertIn('Own.kt:2: // fork note', out)

    def test_a_held_ref_that_does_not_exist_fails(self):
        after = self.merge_main()
        code, out, err = self.run_cc('check', self.before + '..' + after, '--held', 'no-such-ref')
        self.assertEqual(code, 1)
        self.assertIn('no-such-ref', err)

    def test_held_without_a_ref_is_a_usage_error(self):
        self.assertEqual(self.run_cc('check', 'HEAD~1..HEAD', '--held')[0], 2)


class DiffTest(RepoCase):
    FILLER = ''.join('val v%d = %d\n' % (i, i) for i in range(1, 13))

    def setUp(self):
        RepoCase.setUp(self)
        self.write('Foo.kt', 'package a\n// old\n' + self.FILLER + '// tail\n')
        self.base = self.commit('base')

    def diff(self, *extra):
        return self.run_cc('diff', self.base + '...HEAD', *extra)

    def test_a_comment_only_change_gives_no_output(self):
        self.write('Foo.kt', '// top\npackage a\n/** doc\n * more\n */\n// old edited\n' + self.FILLER + 'val v13 = 13\n'.replace('val v13 = 13\n', '') + '/* tail */\n')
        self.commit('comments')
        self.assertEqual(self.diff(), (0, '', ''))

    def test_a_trailing_comment_change_gives_no_output(self):
        self.write('Foo.kt', 'package a\n// old\n' + self.FILLER.replace('val v3 = 3', 'val v3 = 3 // why') + '// tail\n')
        self.commit('trailing')
        self.assertEqual(self.diff(), (0, '', ''))

    def test_a_code_change_next_to_comments_shows_code_only(self):
        self.write('Foo.kt', '// top\n// top2\npackage a\n// old\n' + self.FILLER.replace('val v12 = 12', 'val v12 = 99 // why') + '// tail\n')
        self.commit('code')
        code, out, err = self.diff()
        self.assertEqual(code, 0)
        self.assertIn('diff --git a/Foo.kt b/Foo.kt\n--- a/Foo.kt\n+++ b/Foo.kt\n', out)
        self.assertIn('-val v12 = 12\n+val v12 = 99\n', out)
        self.assertNotIn('//', out)

    def test_hunk_headers_carry_the_original_line_numbers(self):
        self.write('Foo.kt', '// a\n// b\n// c\npackage a\n// old\n' + self.FILLER.replace('val v12 = 12', 'val v12 = 99') + '// tail\n')
        head = self.commit('code')
        code, out, err = self.diff()
        lines = out.split('\n')
        header = next(l for l in lines if l.startswith('@@'))
        parts = header.split()
        old_start = int(parts[1][1:].split(',')[0])
        new_start = int(parts[2][1:].split(',')[0])
        first_context = lines[lines.index(header) + 1][1:]
        old_shown = self.run_cc('show', 'Foo.kt', self.base)[1].split('\n')
        new_shown = self.run_cc('show', 'Foo.kt', head)[1].split('\n')
        self.assertEqual(old_shown[old_start - 1], '%6d\t%s' % (old_start, first_context))
        self.assertEqual(new_shown[new_start - 1], '%6d\t%s' % (new_start, first_context))
        self.assertNotEqual(old_start, new_start)

    def test_other_files_appear_as_git_prints_them(self):
        self.write('ci.yml', '# comment\na: 1\n')
        self.commit('yaml')
        code, out, err = self.diff()
        self.assertIn('diff --git a/ci.yml b/ci.yml', out)
        self.assertIn('+# comment', out)

    def test_added_and_deleted_checked_files(self):
        self.write('New.kt', 'val a = 1\n// c\nval b = 2\n')
        self.write('OnlyComments.kt', '// c\n/* d */\n')
        self.git('rm', '-q', 'Foo.kt')
        self.commit('files')
        code, out, err = self.diff()
        self.assertIn('@@ -0,0 +1,2 @@\n+val a = 1\n+val b = 2\n', out)
        self.assertNotIn('OnlyComments', out)
        self.assertIn('+++ b/Foo.kt', out)
        self.assertIn('-package a\n', out)
        self.assertNotIn('// tail', out)

    def test_three_dot_compares_against_the_merge_base(self):
        self.git('checkout', '-q', '-b', 'topic')
        self.write('Foo.kt', 'package a\n// old\n' + self.FILLER.replace('val v1 = 1', 'val v1 = 5') + '// tail\n')
        self.commit('topic')
        self.git('checkout', '-q', 'main')
        self.write('Foo.kt', 'package b\n// old\n' + self.FILLER + '// tail\n')
        self.commit('main side')
        code, out, err = self.run_cc('diff', 'main...topic')
        self.assertIn('-val v1 = 1\n+val v1 = 5\n', out)
        self.assertNotIn('package b', out)

    def test_python_docstring_change_gives_no_output(self):
        self.write('a.py', 'x = 1\n')
        base = self.commit('py')
        self.write('a.py', '"""usage"""\nx = 1  # note\n')
        self.commit('doc')
        self.assertEqual(self.run_cc('diff', base + '...HEAD'), (0, '', ''))

    def test_a_lexer_failure_exits_1(self):
        self.write('Foo.kt', '/* open\n')
        self.commit('broken')
        code, out, err = self.diff()
        self.assertEqual(code, 1)
        self.assertIn('Foo.kt: error:', err)


class ShowTest(RepoCase):
    def test_line_numbers_are_kept_and_comments_blanked(self):
        self.write('A.kt', 'a // c\n// only\n\n/**\n * kdoc\n */\nb\n')
        code, out, err = self.run_cc('show', 'A.kt')
        self.assertEqual(code, 0)
        self.assertEqual(out, '     1\ta\n     2\t\n     3\t\n     4\t\n     5\t\n     6\t\n     7\tb\n')

    def test_strings_keep_their_slashes(self):
        self.write('A.kt', 'val u = "http://x" // c\n')
        self.assertEqual(self.run_cc('show', 'A.kt')[1], '     1\tval u = "http://x"\n')

    def test_ref_version_is_shown_instead_of_the_working_tree(self):
        self.write('A.kt', 'a // c\n')
        head = self.commit('one')
        self.write('A.kt', 'changed\n')
        self.assertEqual(self.run_cc('show', 'A.kt', head)[1], '     1\ta\n')
        self.assertEqual(self.run_cc('show', 'A.kt')[1], '     1\tchanged\n')

    def test_python_docstring_is_blanked(self):
        self.write('a.py', '"""usage"""\nx = 1  # c\n')
        self.assertEqual(self.run_cc('show', 'a.py')[1], '     1\t\n     2\tx = 1\n')

    def test_other_file_types_are_shown_as_they_are(self):
        self.write('a.yml', '# c\nb: 1\n')
        self.assertEqual(self.run_cc('show', 'a.yml')[1], '     1\t# c\n     2\tb: 1\n')

    def test_missing_file_and_lexer_failure_exit_1(self):
        code, out, err = self.run_cc('show', 'Missing.kt')
        self.assertEqual(code, 1)
        self.assertIn('Missing.kt: error:', err)
        self.write('A.kt', '/* open\n')
        code, out, err = self.run_cc('show', 'A.kt')
        self.assertEqual(code, 1)
        self.assertEqual(out, '')
        head = self.commit('broken')
        self.assertEqual(self.run_cc('show', 'A.kt', head)[0], 1)
        self.assertEqual(self.run_cc('show', 'A.kt', 'nosuchref')[0], 1)


class TouchedTest(RepoCase):
    UPSTREAM = 'package a\n// upstream comment\nclass A\n'

    def setUp(self):
        RepoCase.setUp(self)
        self.write('A.kt', self.UPSTREAM)
        self.upstream = self.commit('upstream')
        self.git('update-ref', 'refs/remotes/upstream/master', self.upstream)
        self.write('B.kt', 'val old = 1 // fork comment before the range\n')
        self.base = self.commit('fork base')

    def touched(self, *extra):
        return self.run_cc('touched', self.base + '...HEAD', *extra)

    def test_comments_the_upstream_file_holds_are_left_out(self):
        self.write('A.kt', 'package a\n//   upstream   comment\nclass A // fork comment\n// owner 2026-12-04, #849\n')
        self.commit('edit')
        code, out, err = self.touched()
        self.assertEqual((code, err), (0, ''))
        self.assertEqual(out, 'A.kt:3: // fork comment\n')

    def test_a_path_reference_is_judged_by_the_right_hand_commit(self):
        self.write('B.kt', 'val a = 1 // later.md\nval b = 2 // there.md\n')
        self.write('there.md', 'x\n')
        self.commit('edit')
        self.write('later.md', 'x\n')
        code, out, err = self.touched()
        self.assertEqual(out, 'B.kt:1: // later.md\n')

    def test_the_whole_file_is_listed_not_only_added_lines(self):
        self.write('B.kt', 'val old = 1 // fork comment before the range\nval new = 2\n')
        self.commit('edit')
        code, out, err = self.touched()
        self.assertEqual(out, 'B.kt:1: // fork comment before the range\n')

    def test_an_upstream_comment_in_another_file_does_not_count(self):
        self.write('B.kt', '// upstream comment\n')
        self.commit('edit')
        self.assertEqual(self.touched()[1], 'B.kt:1: // upstream comment\n')

    def test_missing_upstream_ref_lists_all_and_says_so(self):
        self.write('A.kt', self.UPSTREAM + 'val x = 1\n')
        self.commit('edit')
        code, out, err = self.touched('--upstream', 'refs/remotes/nosuch')
        self.assertEqual(code, 0)
        self.assertIn('not found', err)
        self.assertIn('A.kt:2: // upstream comment', out)

    def test_default_ref_missing_lists_all(self):
        self.git('update-ref', '-d', 'refs/remotes/upstream/master')
        self.write('A.kt', self.UPSTREAM + 'val x = 1\n')
        self.commit('edit')
        code, out, err = self.touched()
        self.assertEqual(code, 0)
        self.assertIn('upstream/master not found', err)
        self.assertIn('A.kt:2: // upstream comment', out)

    def test_file_missing_upstream_lists_all_and_says_so(self):
        code, out, err = self.touched()
        self.assertEqual(out, '')
        self.write('B.kt', 'val old = 1 // fork comment before the range\nval x = 2\n')
        self.commit('edit')
        code, out, err = self.touched()
        self.assertEqual(code, 0)
        self.assertIn('B.kt is missing or unreadable in upstream/master', err)
        self.assertIn('B.kt:1: // fork comment before the range', out)

    def test_custom_upstream_ref_and_equals_form(self):
        self.write('B.kt', 'val old = 1 // fork comment before the range\nval x = 2\n')
        tip = self.commit('edit')
        for args in (('--upstream', tip), ('--upstream=' + tip)):
            args = args if isinstance(args, tuple) else (args,)
            self.assertEqual(self.touched(*args)[1], '', args)

    def test_deleted_and_unchecked_files_are_not_listed(self):
        self.git('rm', '-q', 'B.kt')
        self.write('x.yml', '# c\n')
        self.commit('edit')
        self.assertEqual(self.touched(), (0, '', ''))

    def test_a_lexer_failure_exits_1(self):
        self.write('B.kt', '/* open\n')
        self.commit('broken')
        code, out, err = self.touched()
        self.assertEqual(code, 1)
        self.assertIn('B.kt: error:', err)


class CommandLineTest(RepoCase):
    def call(self, *args, env=None):
        full = dict(os.environ)
        full.pop('HEAD_REF', None)
        full.update(env or {})
        return subprocess.run([sys.executable, SCRIPT, *args], cwd=self.repo, capture_output=True, text=True,
                              encoding='utf-8', env=full)

    def test_exit_codes_and_output_reach_the_process(self):
        self.write('A.kt', 'val a = 1\n')
        base = self.commit('base')
        self.write('A.kt', 'val a = 1 // why\n')
        self.commit('change')
        r = self.call('check', base + '...HEAD')
        self.assertEqual((r.returncode, r.stdout), (1, 'A.kt:1: // why\n'))
        r = self.call('check', base + '...HEAD', env={'HEAD_REF': 'sync/upstream-x'})
        self.assertEqual(r.returncode, 0)
        self.assertEqual(self.call().returncode, 2)
        self.assertEqual(self.call('-h').returncode, 0)


class SelfTest(unittest.TestCase):
    def test_the_tool_and_its_tests_carry_no_comments(self):
        for path in (SCRIPT, TEST_FILE):
            with open(path, 'rb') as f:
                a = cc.analyze(path, f.read())
            exists = cc.working_tree_exists(os.path.join(HERE, '..', '..'))
            self.assertEqual([(c.line, c.text) for c in cc.refused(a, exists)], [], path)

    def test_the_usage_text_is_a_constant_not_a_docstring(self):
        with open(SCRIPT, encoding='utf-8') as f:
            tree = ast.parse(f.read())
        self.assertIsNone(ast.get_docstring(tree))
        self.assertIn('check RANGE', cc.USAGE)


if __name__ == '__main__':
    unittest.main()
