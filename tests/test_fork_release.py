"""scripts/fork_release.py: the fork's home releases (Tomer's fork, docs/superpowers/plans/2026-12-12-foundation.md).

Throwaway keystores made with keytool prove the key check refuses a missing or different key. With
COUCHTV_KEYSTORE naming the real key, it is checked too.

Run: python tests/test_fork_release.py"""
import importlib.util
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).parents[1]
spec = importlib.util.spec_from_file_location("fork_release", ROOT / "scripts/fork_release.py")
fr = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fr)


def make_keystore(folder: Path) -> Path:
    ks = folder / "t.keystore"
    subprocess.run(["keytool", "-genkeypair", "-alias", "androiddebugkey", "-storepass", "android", "-keypass", "android",
                    "-dname", "CN=t", "-keyalg", "RSA", "-validity", "1", "-keystore", str(ks)],
                   check=True, capture_output=True)
    return ks


class KeyCheck(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.ks = make_keystore(Path(self.tmp.name))

    def tearDown(self):
        self.tmp.cleanup()

    def test_fingerprint_reads_keytool(self):
        fp = fr.fingerprint(self.ks)
        parts = fp.split(":")
        self.assertEqual(len(parts), 32)
        self.assertTrue(all(len(p) == 2 and p == p.upper() and int(p, 16) >= 0 for p in parts))

    def test_refuses_wrong_fingerprint(self):
        with self.assertRaises(SystemExit) as e:
            fr.check_key(self.ks)
        self.assertIn("fingerprint", str(e.exception.code))

    def test_refuses_missing_key(self):
        for k in (None, Path(self.tmp.name) / "nope.keystore"):
            with self.assertRaises(SystemExit):
                fr.check_key(k)

    @unittest.skipUnless(os.environ.get("COUCHTV_KEYSTORE"), "COUCHTV_KEYSTORE not set")
    def test_accepts_the_real_key(self):
        fr.check_key(Path(os.environ["COUCHTV_KEYSTORE"]))


GRADLE = """android {
    defaultConfig {
        versionCode = %d
        versionName = "%s"
    }
}
"""


class Bump(unittest.TestCase):
    def test_bump_from_native(self):
        text, name, code = fr.bump(GRADLE % (49, "0.13.33-native.1"))
        self.assertEqual((name, code), ("0.13.33.2", 50))
        self.assertEqual(text, GRADLE % (50, "0.13.33.2"))

    def test_bump_four_part(self):
        text, name, code = fr.bump(GRADLE % (50, "0.13.33.2"))
        self.assertEqual((name, code), ("0.13.33.3", 51))
        self.assertEqual(text, GRADLE % (51, "0.13.33.3"))

    def test_rewrite_version_keeps_line_endings(self):
        """Windows' text mode turned every LF into CRLF: a 2-line bump became a whole-file diff."""
        with tempfile.TemporaryDirectory() as d:
            f = Path(d) / "build.gradle.kts"
            f.write_bytes((GRADLE % (49, "0.13.33-native.1")).encode("utf-8"))
            self.assertEqual(fr.rewrite_version(f), ("0.13.33.2", 50))
            self.assertEqual(f.read_bytes(), (GRADLE % (50, "0.13.33.2")).encode("utf-8"))

    def test_bump_refuses_unknown(self):
        with self.assertRaises(SystemExit):
            fr.bump(GRADLE % (7, "1.0"))


class ApkAndTag(unittest.TestCase):
    def write_apk(self, d, config: dict) -> Path:
        import json, zipfile
        apk = Path(d) / "a.apk"
        with zipfile.ZipFile(apk, "w") as z:
            z.writestr("assets/www/tv/config.js", "window.COUCH_CONFIG = " + json.dumps(config) + ";")
        return apk

    def test_public_config_matches_the_build(self):
        """publicConfig in build.gradle.kts, as the APK built from config.example.json carries it."""
        import json
        pc = fr.public_config(json.loads((ROOT / "config.example.json").read_text(encoding="utf-8")), from_example=True)
        self.assertEqual(sorted(pc), ["ask", "default_tv", "home", "people", "phone_remote", "tvs", "weather"])
        self.assertIsNone(pc["weather"])
        self.assertEqual(pc["people"][2], {"id": "kids", "name": "Kids"})
        self.assertEqual(pc["tvs"], [{"id": "living-room", "name": "Living room", "quick": ["sleep"], "picture_modes": []}])
        self.assertEqual((pc["ask"], pc["phone_remote"]), ({"enabled": False}, False))

    def test_apk_config_must_be_example(self):
        import json
        example = ROOT / "config.example.json"
        pc = fr.public_config(json.loads(example.read_text(encoding="utf-8")), from_example=True)
        with tempfile.TemporaryDirectory() as d:
            fr.check_apk_config(self.write_apk(d, pc), example)
            own = json.loads(json.dumps(pc)); own["people"][0]["name"] = "Tomer"
            with self.assertRaises(SystemExit):
                fr.check_apk_config(self.write_apk(d, own), example)
            own = json.loads(json.dumps(pc)); own["weather"] = {"place": "Tel Aviv"}
            with self.assertRaises(SystemExit):
                fr.check_apk_config(self.write_apk(d, own), example)

    def test_refuses_existing_tag(self):
        with self.assertRaises(SystemExit):
            fr.check_tag_free("v0.13.33.2", ["v0.13.33.2"], [])
        with self.assertRaises(SystemExit):
            fr.check_tag_free("v0.13.33.2", [], ["v0.13.33.2"])
        fr.check_tag_free("v0.13.33.2", [], [])


class PrivateScan(unittest.TestCase):
    """What publish pushes (v0.13.33..HEAD) must hold nothing private; other local branches and ignored files are not pushed."""
    def test_finds_private_addresses_paths_and_emails(self):
        text = "+SERIAL=10.1.2.3:5555\n+ip 192.168.1.4\n+C:\\Users\\someone\\x\n+mail someone@isp.net\n"
        rules = {r for r, _ in fr.scan_private(text, [])}
        self.assertEqual(rules, {"private-ip", "user-path", "email"})

    def test_allows_noreply_and_placeholders(self):
        text = ("Author: 246757361+tomerbasat10-debug@users.noreply.github.com\n"
                "+Co-Authored-By: Claude <noreply@anthropic.com>\n+SERIAL=<tv-ip> sh x\n+version 10.0.3\n"
                "+if (web === this@MainActivity.web) js()\n")
        self.assertEqual(fr.scan_private(text, []), [])

    def test_denylist_words_match_case_insensitively(self):
        self.assertEqual([r for r, _ in fr.scan_private("+place: tel aviv\n", ["Tel Aviv"])], ["denylist"])

    def test_pushed_log_skips_only_the_scanners_own_samples(self):
        args = fr.pushed_log_args()
        self.assertIn("v0.13.33..HEAD", args)
        self.assertEqual(args[-2:], ["--", ":(exclude)tests/test_fork_release.py"])

    def test_pushed_log_includes_author_and_committer_names(self):
        """Review 13 Dec: names were not in the scanned text, so a real name as author was never checked."""
        fmt = next(a for a in fr.pushed_log_args() if a.startswith("--format="))
        for field in ("%an", "%ae", "%cn", "%ce"):
            self.assertIn(field, fmt)

    def test_run_reads_utf8_output(self):
        """git log prints UTF-8 (Hebrew docs); Windows' default code page garbled or crashed on it."""
        out = fr.run([sys.executable, "-c", "import sys; sys.stdout.buffer.write('שבת'.encode('utf-8'))"], capture=True)
        self.assertEqual(out, "שבת")


if __name__ == "__main__":
    unittest.main()
