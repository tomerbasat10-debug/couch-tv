# Changes to upstream files (Seagey/couch-tv) in this fork

Every edit to a file that upstream owns is a possible conflict when upstream is merged in. They are listed here so a
merge knows where to look. Our own code lives in new files (mostly `tv-home/android/.../home/`, `scripts/fork_release.py`,
`.maestro/`, `docs/superpowers/`).

| File | Change | Why |
|---|---|---|
| `samsung/build.py` (`couch_version`) | Accepts a four-part versionName and takes its first three parts | The fork numbers releases `0.13.33.N`; a Tizen widget version is x.y.z |
| `README.md` | Rewritten for this fork; the permissions, Studio and credits sections are kept word for word, and anchors the docs link to point at the original README | The fork's own front page; on an upstream merge keep ours and copy any change to those three sections |
| `tv-home/android/app/build.gradle.kts` | `versionName`/`versionCode` (each release), the native home's build setup | Releases from the fork |

Not yet listed: the native home's changes to `MainActivity.kt` and the other upstream Kotlin files (stage 7 of
`docs/superpowers/plans/2026-12-09-optimize-and-debug.md` completes this list).
