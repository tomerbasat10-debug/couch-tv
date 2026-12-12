"""scripts/fork_release.py: the fork's home releases (Tomer's fork, docs/superpowers/plans/2026-12-12-foundation.md).

Throwaway keystores made with keytool prove the key check refuses a missing or different key. With
COUCHTV_KEYSTORE naming the real key, it is checked too.

Run: python tests/test_fork_release.py"""
import importlib.util
import os
import subprocess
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


if __name__ == "__main__":
    unittest.main()
