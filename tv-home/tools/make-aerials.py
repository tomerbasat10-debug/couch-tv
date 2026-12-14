#!/usr/bin/env python3
"""Builds tv-home/android/app/src/main/assets/aerials.json, the catalogue of Apple TV aerial videos
the native home plays behind its clock.

The catalogue is addresses only: [{"id", "label", "category", "url", "url4k"}], sorted by id, entries with
a 1080p H.264 SDR file (url-1080-H264) only; "url4k" is the same shot in 4K HEVC SDR (url-4K-SDR), when
Apple has one, for TVs whose owner picks 4K in Home settings. No video or image is ever stored in this
repository; the TV streams each file from Apple when it plays.

  make-aerials.py --from entries.json     read a local entries.json (Apple's format)
  make-aerials.py                         download Apple's latest resources-*.tar (17, 16, then 15)
                                          and read entries.json and the English label strings from it

Never turns off certificate checks: if Apple's server cannot be verified it stops and says so.
"""
import argparse
import codecs
import io
import json
import plistlib
import re
import ssl
import sys
import tarfile
import urllib.error
import urllib.request
from pathlib import Path

DEFAULT_OUT = Path(__file__).resolve().parents[1] / "android/app/src/main/assets/aerials.json"
TAR_URLS = ["https://sylvan.apple.com/Aerials/resources-%d.tar" % v for v in (17, 16, 15)]
CAFILE = Path(__file__).resolve().parents[1] / "android/app/src/main/res/raw/apple_root_ca.cer"
STRINGS = "TVIdleScreenStrings.bundle/en.lproj/Localizable.nocache.strings"
CATEGORIES = ("nature", "city", "sea", "space")

# Words in a category or name key (the tar's AerialCategory... / AerialVideo... keys), first match wins.
KEY_RULES = [
    ("space", ("space", "orbit", "earth", "aurora")),
    ("sea", ("underwater", "seascape", "ocean", "reef", "kelp", "whale", "jellyfish", "dolphin", "beach", "coast")),
    ("city", ("city", "cityscape", "urban", "skyline")),
    ("nature", ("landscape", "nature", "desert", "mountain", "forest", "scenery")),
]
# Place names in an accessibilityLabel, used when no key says what the shot is.
CITY_LABELS = ("dubai", "los angeles", "san francisco", "new york", "hong kong", "london", "china", "tokyo",
               "paris", "shanghai", "chicago", "boston", "las vegas", "abu dhabi")
# Orbit footage (a GMT... clip, or a bare A###_C###_<hex> camera name) is space.
SPACE_POI = re.compile(r"^(GMT\d|A\d{3}_C\d{3}_[0-9A-Z]{6,})")


def by_key(text):
    t = (text or "").lower()
    for cat, words in KEY_RULES:
        if any(w in t for w in words):
            return cat
    return None


def category_of(asset, cat_names):
    # 1. the tar's own category ids, resolved to the category's name key
    for cid in list(asset.get("categories") or []) + list(asset.get("subcategories") or []):
        c = by_key(cat_names.get(cid))
        if c:
            return c
    # 2. the asset's own name key
    c = by_key(asset.get("localizedNameKey"))
    if c:
        return c
    # 3. the footage's own name (pointsOfInterest values are the shot ids)
    for poi in (asset.get("pointsOfInterest") or {}).values():
        if SPACE_POI.match(str(poi)):
            return "space"
    label = (asset.get("accessibilityLabel") or "").lower()
    c = by_key(label)
    if c:
        return c
    if any(label.startswith(p) for p in CITY_LABELS):
        return "city"
    return "nature"


def build(entries, strings=None):
    strings = strings or {}
    cat_names = {}
    for c in entries.get("categories") or []:
        cat_names[c.get("id")] = str(c.get("localizedNameKey") or "")
    seen, out = set(), []
    for a in entries.get("assets") or []:
        url = a.get("url-1080-H264")
        aid = a.get("id")
        if not url or not aid or aid in seen:
            continue
        seen.add(aid)
        label = strings.get(a.get("localizedNameKey")) or a.get("accessibilityLabel") or aid
        e = {"id": aid, "label": label.strip(), "category": category_of(a, cat_names), "url": url}
        if a.get("url-4K-SDR"):
            e["url4k"] = a["url-4K-SDR"]
        out.append(e)
    out.sort(key=lambda e: e["id"])
    return out


def parse_strings(raw):
    """Apple's .strings file: a binary plist, or text ("key" = "value";) in UTF-16 or UTF-8."""
    if raw.startswith(b"bplist"):
        return {str(k): str(v) for k, v in plistlib.loads(raw).items()}
    bom = raw[:2] in (codecs.BOM_UTF16_LE, codecs.BOM_UTF16_BE)
    for enc in ("utf-16", "utf-8") if bom else ("utf-8", "utf-16"):
        try:
            text = raw.decode(enc)
            break
        except UnicodeError:
            continue
    else:
        return {}
    return {m.group(1): m.group(2).replace('\\"', '"') for m in
            re.finditer(r'"((?:[^"\\]|\\.)*)"\s*=\s*"((?:[^"\\]|\\.)*)"\s*;', text)}


def read_tar(data):
    entries, strings = None, {}
    with tarfile.open(fileobj=io.BytesIO(data)) as tf:
        for m in tf:
            n = m.name.lstrip("./")
            if n.endswith("entries.json") and entries is None:
                entries = json.load(tf.extractfile(m))
            elif n.endswith(STRINGS):
                strings = parse_strings(tf.extractfile(m).read())
    if entries is None:
        raise SystemExit("no entries.json in the resources tar")
    return entries, strings


def ssl_context(cafile=CAFILE):
    """sylvan.apple.com chains to Apple Root CA, which Windows, Python and Android do not trust by
    themselves: verify against that root (the .cer the app also ships), never with checks off."""
    ctx = ssl.create_default_context()
    ctx.load_verify_locations(cadata=Path(cafile).read_bytes())   # DER is accepted as is
    return ctx


def download(cafile=CAFILE):
    ctx = ssl_context(cafile)
    last = None
    for url in TAR_URLS:
        try:
            print("downloading", url, file=sys.stderr)
            with urllib.request.urlopen(url, timeout=120, context=ctx) as r:   # certificate checked, never switched off
                return read_tar(r.read())
        except urllib.error.HTTPError as e:
            last = "%s: HTTP %s" % (url, e.code)
        except (urllib.error.URLError, OSError) as e:
            raise SystemExit("could not fetch %s (%s). Not retrying with certificate checks off; "
                             "use --from <entries.json> instead." % (url, e))
    raise SystemExit("no resources tar found (%s)" % last)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--from", dest="src", help="a local entries.json (skips the download)")
    ap.add_argument("--cafile", default=str(CAFILE), help="root certificate to verify Apple's server with")
    ap.add_argument("--out", default=str(DEFAULT_OUT), help="where to write aerials.json")
    args = ap.parse_args(argv)
    if args.src:
        entries, strings = json.loads(Path(args.src).read_text(encoding="utf-8")), {}
    else:
        entries, strings = download(args.cafile)
    catalogue = build(entries, strings)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(catalogue, indent=1, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    print("wrote %d entries to %s" % (len(catalogue), out), file=sys.stderr)


if __name__ == "__main__":
    main()
