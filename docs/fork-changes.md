# Changes to upstream files (Seagey/couch-tv) in this fork

Every edit to a file that upstream owns is a possible conflict when upstream is merged in. They are listed here so a
merge knows where to look. Our own code lives in new files (mostly `tv-home/android/.../home/`, `scripts/fork_release.py`,
`.maestro/`, `docs/superpowers/`).

| File | Change | Why |
|---|---|---|
| `samsung/build.py` (`couch_version`) | Accepts a four-part versionName and takes its first three parts | The fork numbers releases `0.13.33.N`; a Tizen widget version is x.y.z |
| `tv-home/android/app/build.gradle.kts` | `versionName`/`versionCode` (each release), the native home's build setup | Releases from the fork |

Not yet listed: the native home's changes to `MainActivity.kt` and the other upstream Kotlin files (stage 7 of
`docs/superpowers/plans/2026-12-09-optimize-and-debug.md` completes this list).
