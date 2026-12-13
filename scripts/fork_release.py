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


FORK = "tomerbasat10-debug/couch-tv"
ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "tv-home/android"
GRADLE_FILE = ANDROID / "app/build.gradle.kts"
EXAMPLE = ROOT / "config.example.json"
OUT = ROOT / "dist/fork"
APK_NAME = "couch-tv-home.apk"
CONFIG_IN_APK = "assets/www/tv/config.js"


def apk_config(apk: Path) -> str:
    """The built-in config.js inside the APK."""
    import zipfile
    with zipfile.ZipFile(apk) as z:
        try:
            return z.read(CONFIG_IN_APK).decode("utf-8")
        except KeyError:
            raise SystemExit(f"{apk} has no {CONFIG_IN_APK}")


def check_apk_config(apk: Path, example: Path) -> None:
    """Stops unless the APK carries config.example.json: a public release must never carry someone's own
    config.json (their people, their place). The JSON is read as HomeConfig.fromJs does: first { to last }."""
    import json
    js = apk_config(apk)
    start, end = js.find("{"), js.rfind("}")
    if start < 0 or end < start:
        raise SystemExit(f"{CONFIG_IN_APK} in {apk} holds no settings object")
    want = public_config(json.loads(example.read_text(encoding="utf-8")), from_example=True)
    if json.loads(js[start:end + 1]) != want:
        raise SystemExit(f"{apk} does not carry config.example.json: it may hold your own settings. Not publishing.")


def slug(name: str, fallback: str) -> str:
    s = re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")[:32]
    return s or fallback


def public_config(c: dict, from_example: bool) -> dict:
    """publicConfig in tv-home/android/app/build.gradle.kts, line for line: what the build puts in the APK's
    config.js. If upstream changes that function, check_apk_config stops every release until this follows."""
    people = []
    for p in c.get("people") or []:
        m = {"name": p} if isinstance(p, str) else p if isinstance(p, dict) else None
        if m is None:
            continue
        name = str(m.get("name") or "").strip()
        if not name or len(people) >= 12:
            continue
        item = {"id": m["id"] if isinstance(m.get("id"), str) else slug(name, "person"), "name": name}
        if isinstance(m.get("colour"), str):
            item["colour"] = m["colour"]
        people.append(item)
    tvs = [{"id": t.get("id"), "name": t.get("name"), "quick": t["quick"] if isinstance(t.get("quick"), list) else ["sleep"],
            "picture_modes": []} for t in c.get("tvs") or []]
    return {
        "people": people,
        "weather": None if from_example else c.get("weather"),
        "home": c.get("home") or {},
        "tvs": tvs,
        "default_tv": c.get("default_tv") or (tvs[0]["id"] if tvs else None),
        "ask": {"enabled": False},
        "phone_remote": False,
    }


def check_tag_free(tag: str, local_tags: list[str], remote_tags: list[str]) -> None:
    """Stops when the tag is already here or on GitHub."""
    if tag in local_tags or tag in remote_tags:
        raise SystemExit(f"The tag {tag} already exists {'here' if tag in local_tags else 'on GitHub'}.")


def run(cmd: list[str], cwd: Path = ROOT, capture: bool = False) -> str:
    print("+", " ".join(cmd), flush=True)
    # UTF-8, not the Windows code page: git log carries Hebrew docs (cp1255 garbled or crashed on them)
    r = subprocess.run(cmd, cwd=cwd, text=True, encoding="utf-8", errors="replace", capture_output=capture)
    if r.returncode != 0:
        raise SystemExit(f"failed ({r.returncode}): {' '.join(cmd)}\n{(r.stderr or '')[-2000:] if capture else ''}")
    return r.stdout if capture else ""


def gradlew() -> str:
    return str(ANDROID / ("gradlew.bat" if sys.platform == "win32" else "gradlew"))


def apksigner() -> str:
    import os
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or "")
    tools = sorted((sdk / "build-tools").glob("*"), key=lambda p: [int(x) for x in re.findall(r"\d+", p.name)])
    for t in reversed(tools):
        for name in ("apksigner.bat", "apksigner"):
            if (t / name).is_file():
                return str(t / name)
    raise SystemExit("apksigner not found: set ANDROID_HOME to the Android SDK")


def clean_tree() -> None:
    if run(["git", "status", "--porcelain"], capture=True).strip():
        raise SystemExit("The tree has uncommitted or untracked files: commit or remove them first.")


def head() -> str:
    return run(["git", "rev-parse", "HEAD"], capture=True).strip()


def rewrite_version(gradle_file: Path) -> tuple[str, int]:
    """bump() on the file itself, keeping its line endings: text mode on Windows wrote CRLF, so a two-line
    bump became a whole-file diff (and a conflict with every upstream change to the file)."""
    with open(gradle_file, encoding="utf-8", newline="") as f:
        text, name, code = bump(f.read())
    with open(gradle_file, "w", encoding="utf-8", newline="") as f:
        f.write(text)
    return name, code


def build() -> None:
    import os
    import shutil
    clean_tree()
    key = os.environ.get("COUCHTV_KEYSTORE")
    check_key(Path(key) if key else None)
    name, code = rewrite_version(GRADLE_FILE)
    run(["git", "add", "--", str(GRADLE_FILE)])
    who = run(["git", "log", "-1", "--format=%an%n%ae"], capture=True).splitlines()
    run(["git", "-c", f"user.name={who[0]}", "-c", f"user.email={who[1]}", "commit", "-q", "-m",
         f"release {name}", "--", str(GRADLE_FILE)])
    run([gradlew(), "--no-daemon", "-q", "testDebugUnitTest"], cwd=ANDROID)
    run([gradlew(), "--no-daemon", "-q", "clean", "assembleRelease", f"-PconfigJson={EXAMPLE}", f"-PupdateRepo={FORK}"], cwd=ANDROID)
    apk = ANDROID / "app/build/outputs/apk/release/app-release.apk"
    certs = run([apksigner(), "verify", "--print-certs", str(apk)], capture=True)
    if KEY_SHA256.replace(":", "").lower() not in certs.lower():
        raise SystemExit(f"{apk} is not signed with the TV's key")
    check_apk_config(apk, EXAMPLE)
    OUT.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(apk, OUT / APK_NAME)
    (OUT / "BUILT-FROM").write_text(f"{head()} {name} {code}\n", encoding="utf-8")
    print(f"built {OUT / APK_NAME}: {name} (versionCode {code})")


def publish(version: str) -> None:
    if not re.fullmatch(r"\d+\.\d+\.\d+\.\d+", version):
        raise SystemExit(f"version {version!r} is not 0.13.33.N")
    clean_tree()
    built = (OUT / "BUILT-FROM").read_text(encoding="utf-8").split() if (OUT / "BUILT-FROM").is_file() else []
    if len(built) < 2 or built[0] != head() or built[1] != version:
        raise SystemExit(f"dist/fork was not built from this commit as {version}: run build first")
    check_apk_config(OUT / APK_NAME, EXAMPLE)
    tag = f"v{version}"
    local = run(["git", "tag", "--list"], capture=True).split()
    remote = [l.split("refs/tags/")[-1] for l in run(["git", "ls-remote", "--tags", "fork"], capture=True).splitlines()]
    check_tag_free(tag, local, remote)
    check_pushed_history()
    run(["git", "tag", tag])
    run(["git", "push", "--atomic", "fork", "native-home", tag])
    run(["gh", "release", "create", tag, str(OUT / APK_NAME), "--repo", FORK, "--title", f"couch-tv {version}",
         "--notes", f"couch-tv native home {version}", "--verify-tag"])
    print(f"published {tag} to {FORK}")


UPSTREAM_BASE = "v0.13.33"
DENYLIST = Path.home() / ".couch-tv-denylist.txt"
PRIVATE_RULES = [
    ("private-ip", re.compile(r"\b(?:10\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b")),
    ("user-path", re.compile(r"[A-Za-z]:[\\/]+Users[\\/]+[^\\/\s<]+|/(?:Users|home)/[a-z][a-z0-9_-]+/", re.I)),
    ("email", re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")),
]
ALLOWED_EMAIL = re.compile(r"@users\.noreply\.github\.com$|^noreply@anthropic\.com$|@example\.(?:com|org)$"
                           r"|^(?:this|super)@[A-Z]\w*\.\w+$")  # Kotlin's this@Outer.member is not an email


def scan_private(text: str, deny: list[str]) -> list[tuple[str, str]]:
    """(rule, line) for every private-looking line: home network addresses, user folders, personal emails, and
    the owner's own words (DENYLIST, kept outside the repo). privacy-scan.sh reads every local branch and every
    file in the folder, so it can never pass in a working checkout; this reads only what publish pushes."""
    hits = []
    words = [w.strip().lower() for w in deny if w.strip()]
    for line in text.splitlines():
        for rule, rx in PRIVATE_RULES:
            found = rx.findall(line)
            if rule == "email":
                found = [e for e in found if not ALLOWED_EMAIL.search(e)]
            if found:
                hits.append((rule, line[:120]))
        low = line.lower()
        if any(w in low for w in words):
            hits.append(("denylist", line[:120]))
    return hits


SCANNER_SAMPLES = "tests/test_fork_release.py"


def pushed_log_args() -> list[str]:
    """git log over our commits (diffs, messages, authors), minus this scanner's own test file, which holds
    made-up private-looking samples on purpose."""
    return ["git", "log", "-p", "--format=Author: %an <%ae>%nCommitter: %cn <%ce>%n%B", f"{UPSTREAM_BASE}..HEAD",
            "--", f":(exclude){SCANNER_SAMPLES}"]


def check_pushed_history() -> None:
    """Stops when anything private is in our commits (UPSTREAM_BASE..HEAD: diffs, messages, authors)."""
    text = run(pushed_log_args(), capture=True)
    deny = DENYLIST.read_text(encoding="utf-8").splitlines() if DENYLIST.is_file() else []
    hits = scan_private(text, deny)
    if hits:
        rules = sorted({r for r, _ in hits})
        raise SystemExit(f"{len(hits)} private-looking lines in the commits to push ({', '.join(rules)}). Not publishing.")


def main(argv: list[str]) -> None:
    if argv[:1] == ["build"]:
        build()
    elif argv[:1] == ["publish"] and len(argv) == 3 and argv[1] == "--version":
        publish(argv[2])
    else:
        raise SystemExit("usage: fork_release.py build | publish --version 0.13.33.N")


if __name__ == "__main__":
    main(sys.argv[1:])
