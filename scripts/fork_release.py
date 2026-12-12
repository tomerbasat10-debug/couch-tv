"""Releases of the native home from Tomer's fork (docs/superpowers/plans/2026-12-12-foundation.md).

Upstream's scripts/release.sh builds six files, the Samsung app and Setup signatures; the fork ships one
file, couch-tv-home.apk, which the home's Updater installs. Every release is signed with the same key that
signed what the TV already has (a different key and Android refuses the update).
"""
import re
import subprocess
import sys
from pathlib import Path

KEY_SHA256 = "3B:6B:B5:60:9D:63:D3:98:D1:59:3B:53:1C:C1:CC:A3:E9:F1:AF:12:5B:0D:AC:E6:0F:B2:64:44:D2:6B:BD:20"


def fingerprint(keystore: Path, alias: str = "androiddebugkey", password: str = "android") -> str:
    """The key's SHA-256 certificate fingerprint, as keytool prints it (upper case, colons)."""
    out = subprocess.run(["keytool", "-list", "-v", "-keystore", str(keystore), "-alias", alias, "-storepass", password],
                         capture_output=True, text=True)
    if out.returncode != 0:
        raise SystemExit(f"keytool could not read {keystore}: {out.stderr.strip() or out.stdout.strip()}")
    m = re.search(r"SHA256:\s*([0-9A-Fa-f:]{95})", out.stdout)
    if not m:
        raise SystemExit(f"no SHA256 fingerprint in keytool's output for {keystore}")
    return m.group(1).upper()


def check_key(keystore: Path | None) -> None:
    """Stops unless the keystore is there and holds the key the TV's app was signed with."""
    if keystore is None or not Path(keystore).is_file():
        raise SystemExit(f"The signing key is missing ({keystore}). Set COUCHTV_KEYSTORE to the backed-up debug.keystore.")
    fp = fingerprint(Path(keystore))
    if fp != KEY_SHA256:
        raise SystemExit(f"The signing key's fingerprint is {fp}, not the TV's {KEY_SHA256}: the TV would refuse this update.")


CODE_RE = re.compile(r'(versionCode\s*=\s*)(\d+)')
NAME_RE = re.compile(r'(versionName\s*=\s*")([^"]*)(")')


def bump(gradle_text: str) -> tuple[str, str, int]:
    """The next release in build.gradle.kts: versionCode + 1, versionName 0.13.33-native.1 -> 0.13.33.2 and
    0.13.33.N -> 0.13.33.N+1 (four numbers, no dash: the stable channel skips dashed tags, issue #10)."""
    code_m, name_m = CODE_RE.search(gradle_text), NAME_RE.search(gradle_text)
    if not code_m or not name_m:
        raise SystemExit("no versionCode or versionName in build.gradle.kts")
    old = name_m.group(2)
    if m := re.fullmatch(r"(\d+\.\d+\.\d+)-native\.(\d+)", old):
        name = f"{m.group(1)}.{int(m.group(2)) + 1}"
    elif m := re.fullmatch(r"(\d+\.\d+\.\d+)\.(\d+)", old):
        name = f"{m.group(1)}.{int(m.group(2)) + 1}"
    else:
        raise SystemExit(f"versionName {old!r} is not 0.13.33-native.N or 0.13.33.N")
    code = int(code_m.group(2)) + 1
    text = CODE_RE.sub(lambda x: f"{x.group(1)}{code}", gradle_text, count=1)
    text = NAME_RE.sub(lambda x: f"{x.group(1)}{name}{x.group(3)}", text, count=1)
    return text, name, code


if __name__ == "__main__":
    sys.exit("usage: fork_release.py build | publish --version 0.13.33.N")
