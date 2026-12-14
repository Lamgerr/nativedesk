import unittest

from verify_apk_version import is_debuggable, parse_badging, version_code_from_name


class VerifyApkVersionTest(unittest.TestCase):
    def test_version_code_matches_gradle_scheme(self):
        self.assertEqual(version_code_from_name("0.10.0"), 1000)
        self.assertEqual(version_code_from_name("0.9.6"), 906)

    def test_parse_badging_reads_package_and_version(self):
        badging = (
            "package: name='com.termux' versionCode='1000' "
            "versionName='0.10.0' platformBuildVersionName='16'\n"
        )
        self.assertEqual(parse_badging(badging), ("com.termux", 1000, "0.10.0"))

    def test_parse_badging_rejects_missing_version(self):
        with self.assertRaises(ValueError):
            parse_badging("package: name='com.termux'\n")

    def test_debuggable_release_is_rejected(self):
        self.assertTrue(is_debuggable("application-debuggable\n"))
        self.assertFalse(is_debuggable("application-label:'NativeDesk'\n"))


if __name__ == "__main__":
    unittest.main()
