"""tv-home/tools/make-aerials.py turns Apple's aerial entries.json into the small catalogue the native
home ships (id, label, category, url). It never carries a video: only addresses."""
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOL = Path(__file__).parents[1] / "tv-home" / "tools" / "make-aerials.py"

ENTRIES = {
    "assets": [
        {   # a city shot, 1080p H.264 present
            "id": "B-CITY", "accessibilityLabel": "Hong Kong",
            "pointsOfInterest": {"0": "HK_B005_C011_0"},
            "url-1080-H264": "https://sylvan.apple.com/Videos/hk.mov",
            "url-4K-SDR": "https://sylvan.apple.com/Videos/hk4k.mov",
        },
        {   # no 1080p H.264: left out
            "id": "A-SKIP", "accessibilityLabel": "Dubai",
            "pointsOfInterest": {"0": "DB_D011_C010_330"},
            "url-1080-HDR": "https://sylvan.apple.com/Videos/db.mov",
        },
        {   # a space shot (orbit footage), label from the strings file via localizedNameKey
            "id": "A-SPACE", "accessibilityLabel": "Aurora",
            "localizedNameKey": "AerialVideo_Aurora",
            "pointsOfInterest": {"0": "GMT314_139M_170NC_200"},
            "url-1080-H264": "https://sylvan.apple.com/Videos/aurora.mov",
        },
    ]
}


def run(entries, *extra):
    with tempfile.TemporaryDirectory() as d:
        src, out = Path(d, "entries.json"), Path(d, "aerials.json")
        src.write_text(json.dumps(entries), encoding="utf-8")
        r = subprocess.run([sys.executable, "-I", str(TOOL), "--from", str(src), "--out", str(out), *extra],
                           capture_output=True, text=True)
        return r, (json.loads(out.read_text(encoding="utf-8")) if out.exists() else None)


class MakeAerials(unittest.TestCase):
    def test_only_1080_h264_entries_with_exact_keys_sorted_by_id(self):
        r, data = run(ENTRIES)
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual([e["id"] for e in data], ["A-SPACE", "B-CITY"])
        for e in data:
            self.assertEqual(list(e), ["id", "label", "category", "url"])

    def test_skips_the_asset_without_the_h264_url(self):
        _, data = run(ENTRIES)
        self.assertNotIn("A-SKIP", [e["id"] for e in data])

    def test_category_and_label(self):
        _, data = run(ENTRIES)
        by = {e["id"]: e for e in data}
        self.assertEqual(by["B-CITY"]["category"], "city")
        self.assertEqual(by["B-CITY"]["label"], "Hong Kong")
        self.assertEqual(by["A-SPACE"]["category"], "space")
        self.assertEqual(by["B-CITY"]["url"], "https://sylvan.apple.com/Videos/hk.mov")

    def test_category_from_localized_name_key(self):
        entries = {"assets": [{
            "id": "X1", "accessibilityLabel": "Reef", "localizedNameKey": "AerialVideo_UnderwaterReef",
            "url-1080-H264": "https://sylvan.apple.com/Videos/reef.mov"}]}
        _, data = run(entries)
        self.assertEqual(data[0]["category"], "sea")

    def test_default_ssl_context_loads_the_committed_apple_root(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location("make_aerials", TOOL)
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        self.assertTrue(mod.CAFILE.is_file())
        ctx = mod.ssl_context()
        self.assertTrue(ctx.verify_mode.name == "CERT_REQUIRED" and ctx.check_hostname)
        names = [dict(x[0] for x in c["subject"]).get("commonName") for c in ctx.get_ca_certs()]
        self.assertIn("Apple Root CA", names)


if __name__ == "__main__":
    unittest.main()
