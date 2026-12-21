import unittest

from beta_version import check_beta_version, is_beta_only


def version(name='1.8.7-beta.3', code=1008703, stable='1.8.7', stable_code=3108):
    return (f'stable.versionName={stable}\nstable.versionCode={stable_code}\n'
            f'beta.versionName={name}\nbeta.versionCode={code}\n')


class BetaVersionTest(unittest.TestCase):
    def test_rebuild_and_stable_promotion_keep_the_beta_code(self):
        check_beta_version(version(), version())
        check_beta_version(version(stable='1.8.6', stable_code=3107), version())

    def test_new_beta_advances_once_regardless_of_display_name(self):
        for name in ('1.8.7-beta.4', '1.8.8-beta.1', '1.9.0-beta.1', '2.0.0-beta.1'):
            with self.subTest(name=name):
                check_beta_version(version(), version(name, 1008704))

    def test_double_digit_patch_then_minor_bump(self):
        ninth = version('1.8.9-beta.1', 1008705)
        tenth = version('1.8.10-beta.1', 1008706)
        check_beta_version(ninth, tenth)
        check_beta_version(tenth, version('1.9.0-beta.1', 1008707))

    def test_rejects_changing_the_code_of_the_same_beta(self):
        with self.assertRaisesRegex(ValueError, 'must be 1008703'):
            check_beta_version(version(), version(code=1008704))

    def test_rejects_reused_decreasing_and_skipped_codes(self):
        for code in (1008703, 1008702, 1008705, 1008801):
            with self.subTest(code=code), self.assertRaisesRegex(ValueError, 'must be 1008704'):
                check_beta_version(version(), version('1.8.8-beta.1', code))

    def test_rejects_older_names_even_when_the_code_increases(self):
        with self.assertRaisesRegex(ValueError, 'backwards'):
            check_beta_version(version(), version('1.8.7-beta.2', 1008704))

    def test_rejects_invalid_beta_names(self):
        for name in ('1.8.8', '1.8.8-beta.0', '1.8.8-beta.01'):
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, 'invalid beta.versionName'):
                check_beta_version(version(), version(name, 1008704))

    def test_rejects_nonpositive_codes(self):
        with self.assertRaisesRegex(ValueError, 'positive'):
            check_beta_version(version(), version('1.8.8-beta.1', 0))

    def test_only_exact_beta_fields_qualify_for_version_checks_alone(self):
        old = version()
        updated = version('1.8.8-beta.1', 1008704)
        self.assertTrue(is_beta_only(old, updated))
        for other in (old, version('1.8.8-beta.1', 1008704, '1.8.8'),
                      version('1.8.8-beta.1', 1008704, stable_code=3110),
                      updated + 'extra.setting=1\n', updated.replace('1008704', '01008704'),
                      updated.replace('beta.versionName=', 'beta.versionName =')):
            self.assertFalse(is_beta_only(old, other), other)

    def test_bad_increment_is_rejected_even_for_beta_only(self):
        with self.assertRaisesRegex(ValueError, 'must be 1008704'):
            is_beta_only(version(), version('1.8.8-beta.1', 1008705))
