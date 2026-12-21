import hashlib
import os
import re
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, os.path.dirname(__file__))
from test_ci_workflows import NATIVE_CI, job_steps, read, step_named, step_script, top_level_block


class OrtAarTest(unittest.TestCase):
    def setUp(self):
        self.workflow = read(NATIVE_CI)
        self.steps = job_steps(self.workflow, 'rust')
        self.verify = step_named(self.steps, 'Verify the ONNX Runtime AAR')
        folder = tempfile.TemporaryDirectory(prefix='ort aar ')
        self.addCleanup(folder.cleanup)
        self.temp = Path(folder.name)
        self.aar = self.temp / 'onnxruntime-android.aar'
        self.source = self.temp / 'source.aar'
        self.expected = b'expected bytes'

    def run_step(self, hit, prefix=''):
        env = dict(os.environ, RUNNER_TEMP=self.temp.as_posix(), CACHE_HIT=hit,
                   ORT_AAR_URL=self.source.as_uri(),
                   ORT_AAR_SHA256=hashlib.sha256(self.expected).hexdigest())
        return subprocess.run(['sh', '-e', '-c', prefix + step_script(self.verify)], cwd=self.temp,
                              env=env, capture_output=True, text=True)

    def test_exact_cache_hit_needs_no_download(self):
        self.aar.write_bytes(self.expected)
        result = self.run_step('true', 'curl() { exit 22; }\n')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.aar.read_bytes(), self.expected)

    def test_missing_or_corrupt_hit_fails_without_downloading(self):
        self.source.write_bytes(self.expected)
        self.assertNotEqual(self.run_step('true').returncode, 0)
        self.aar.write_bytes(b'bad cache')
        self.assertNotEqual(self.run_step('true').returncode, 0)

    def test_miss_downloads_and_verifies_the_exact_file(self):
        for hit in ('', 'false'):
            self.source.write_bytes(self.expected)
            self.aar.write_bytes(b'old')
            result = self.run_step(hit)
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(self.aar.read_bytes(), self.expected)
            self.source.write_bytes(b'corrupt download')
            self.assertNotEqual(self.run_step(hit).returncode, 0)

    def test_download_error_cannot_reuse_a_leftover_file(self):
        self.aar.write_bytes(self.expected)
        self.assertNotEqual(self.run_step('', 'curl() { return 22; }\n').returncode, 0)

    def test_build_rechecks_the_verified_archive_before_extraction(self):
        member = 'jni/armeabi-v7a/libonnxruntime.so'
        with zipfile.ZipFile(self.aar, 'w') as archive:
            archive.writestr(member, b'original')
        self.expected = self.aar.read_bytes()
        self.assertEqual(self.run_step('true').returncode, 0)
        build = step_named(self.steps, 'Android build, ort-probe')
        script = 'cargo() { return 101; }\n' + step_script(build)
        env = dict(os.environ, RUNNER_TEMP=self.temp.as_posix(), ANDROID_NDK_LATEST_HOME=self.temp.as_posix(),
                   ORT_AAR_SHA256=hashlib.sha256(self.expected).hexdigest())
        extracted = self.temp / 'onnxruntime' / member
        with zipfile.ZipFile(self.aar, 'w') as archive:
            archive.writestr(member, b'changed')
        result = subprocess.run(['sh', '-e', '-c', script], cwd=self.temp, env=env, capture_output=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(extracted.exists())
        self.aar.write_bytes(self.expected)
        result = subprocess.run(['sh', '-e', '-c', script], cwd=self.temp, env=env, capture_output=True)
        self.assertEqual(result.returncode, 101, result.stderr)
        self.assertEqual(extracted.read_bytes(), b'original')

    def test_only_verified_main_pushes_save_the_exact_key_before_building(self):
        restore = step_named(self.steps, 'Restore the ONNX Runtime AAR')
        save = step_named(self.steps, 'Save the verified ONNX Runtime AAR')
        toolchain = step_named(self.steps, 'Install the pinned toolchain')
        build = step_named(self.steps, 'Android build, ort-probe')
        order = [self.steps.index(s) for s in (restore, self.verify, save, toolchain, build)]
        self.assertEqual(order, sorted(order))
        self.assertRegex('\n'.join(top_level_block(self.workflow, 'env')), r'(?m)^ORT_AAR_SHA256: "[0-9a-f]{64}"$')
        self.assertIn('        id: ort-aar', restore)
        self.assertIn('          CACHE_HIT: ${{ steps.ort-aar.outputs.cache-hit }}', self.verify)
        self.assertNotIn('restore-keys:', '\n'.join(restore))
        self.assertIn("        if: github.event_name == 'push' && github.ref == 'refs/heads/main' && steps.ort-aar.outputs.cache-hit != 'true'", save)
        for action, step in (('restore', restore), ('save', save)):
            self.assertTrue(any(re.fullmatch(r'        uses: actions/cache/' + action + r'@[0-9a-f]{40}', s) for s in step))
            self.assertIn('          path: ${{ runner.temp }}/onnxruntime-android.aar', step)
            self.assertIn('          key: ort-android-${{ env.ORT_AAR_SHA256 }}', step)
        for step in (restore, self.verify):
            self.assertFalse(any(s.strip().startswith('if:') for s in step))
        self.assertNotIn('continue-on-error', '\n'.join(self.verify))
        self.assertIn('--retry 3 --retry-all-errors', step_script(self.verify))
        self.assertNotIn('curl ', step_script(build))
        self.assertIn('aar="$RUNNER_TEMP/onnxruntime-android.aar"', step_script(build))
        self.assertIn('unzip -o -q "$aar"', step_script(build))
