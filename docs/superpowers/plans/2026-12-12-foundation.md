# שלב 1: בסיס בטוח (Implementation Plan)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** כל גרסה חדשה של הבית מגיעה לממיר דרך "בדוק עדכונים", חתומה במפתח המגובה, מפרויקט GitHub של תומר, ובלי מחשב.

**Architecture:**
- **הסקריפט:** כל מה שחדש נכתב בקבצים חדשים שלנו (`scripts/fork_release.py`, ‏`.github/workflows/home-tests.yml`). ה-`release.sh` של היוצר לא נגעים בו, כי הוא בונה 6 קבצים, ‏Samsung וחתימות Setup שאין לנו.
- **החתימה:** המפתח הוא אותו `debug.keystore` שכבר חתם על מה שמותקן בממיר.
- **הקונפיג:** ה-APK הציבורי נושא את `config.example.json`. ההגדרות האישיות עוברות לממיר פעם אחת, דרך אותו intent ש-`apply.sh` שולח, ונשמרות ב-SharedPreferences ‏`home`/`config`, ששורדות עדכונים.

**Tech Stack:** Kotlin ו-Robolectric (ReleaseChannel), ‏Python 3.11 עם pytest (הסקריפט), ‏gh CLI, ‏keytool ו-apksigner, ‏GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-12-home-roadmap-design.md` (שלב 1)

## Global Constraints
- טביעת האצבע של המפתח: `3B:6B:B5:60:9D:63:D3:98:D1:59:3B:53:1C:C1:CC:A3:E9:F1:AF:12:5B:0D:AC:E6:0F:B2:64:44:D2:6B:BD:20` (alias `androiddebugkey`, סיסמה `android`). לא מחליפים מפתח.
- `versionName` בתבנית `0.13.33.N` (ארבעה מספרים, בלי מקף). ‏`versionCode` עולה ב-1 בכל release. היום: `49` / `0.13.33-native.1`.
- ה-fork: `tomerbasat10-debug/couch-tv`, ציבורי. שם הקובץ ב-release: `couch-tv-home.apk`, כמו שה-Updater מצפה.
- **לפני כל push:** ‏`scripts/privacy-scan.sh` עם exit 0. לעולם לא נכנסים: `config.json`, ‏`.env`, ‏`keys/`, ‏`dist/`.
- **פעולות שדורשות אישור מפורש של תומר באותו רגע:**
  - יצירת ה-fork והפרסום הראשון.
  - כל push.
  - כל `gh release create`.
- **אישור ההתקנה בטלוויזיה** (מסך Android "להתקין?") נשאר לתומר.

## Review Focus
1. **מפתח חסר או מפתח אחר** בזמן release: הסקריפט חייב לסרב **לפני** הבנייה, ולא לפרסם APK שהממיר ידחה. הבדיקה: `test_refuses_wrong_fingerprint` ב-Task 1.
2. **ההגדרות האישיות דולפות ל-APK ציבורי:** ‏`assets/www/tv/config.js` ב-APK חייב להיות זה של `config.example.json`. הבדיקה: `test_apk_config_must_be_example` ב-Task 3.
3. **תג שכבר קיים** (מקומית או ב-GitHub): הסקריפט מסרב. הבדיקה: `test_refuses_existing_tag` ב-Task 3.
4. **אחרי העדכון הממיר מאבד את ההגדרות** (שעון 12 שעות, סידני): מוודאים בממיר את השעון ב-24 שעות ואת מזג האוויר של תל אביב אחרי ההתקנה. זה צעד בדיקה ב-Task 5.
5. **מידע פרטי בהיסטוריה שנדחפת:** כתובות 10.0.0.x, קוד הצימוד ושמות ב-docs/ שכתבנו. ‏`privacy-scan.sh` כולל את ההיסטוריה, ומה שהוא מוצא מתוקן לפני ה-push. צעד ב-Task 4.

---

### Task 0: גיבוי המפתח מחוץ למחשב ⚠️ החלטה של תומר
- [ ] **Step 1:** מעתיקים את `~\Downloads\tv latncher\keys\debug.keystore` (2618 בתים, SHA-256 של הקובץ `1a868b61…357e`) למקום שתומר בוחר מחוץ למחשב, למשל דיסק-און-קי או ענן פרטי.
- [ ] **Step 2:** בודקים את העותק: `sha256sum` שלו זהה. אם הוא בענן, מורידים אותו בחזרה ובודקים.
- [ ] **Step 3:** רושמים במסמך הסטטוס **איפה** הגיבוי. לא רושמים את הקובץ עצמו ולא את הסיסמה (היא `android`, הסיסמה הסטנדרטית של מפתח debug).

### Task 1: בדיקת המפתח

**Files:**
- Create: `scripts/fork_release.py`
- Test: `tests/test_fork_release.py`

**Interfaces:**
- Produces:
  - `KEY_SHA256: str`: הקבוע מ-Global Constraints, באותיות גדולות ובנקודתיים.
  - `fingerprint(keystore: Path, alias="androiddebugkey", password="android") -> str`: מריץ `keytool -list -v`.
  - `check_key(keystore: Path | None) -> None`: זורק `SystemExit` עם הודעה ברורה כשהקובץ חסר או שהטביעה שונה.

- [ ] **Step 1: Write the failing tests**
  - `test_fingerprint_reads_keytool`: יוצרים keystore זמני עם `keytool -genkeypair -alias androiddebugkey -storepass android -keypass android -dname CN=t -keyalg RSA -validity 1`. מצפים ש-`fingerprint` מחזיר 32 זוגות hex מופרדים בנקודתיים.
  - `test_refuses_wrong_fingerprint`: ‏`check_key` על אותו keystore זמני זורק `SystemExit`, והודעה מכילה `fingerprint`.
  - `test_refuses_missing_key`: ‏`check_key(None)` ו-`check_key(Path("nope"))` זורקים `SystemExit`.
  - `test_accepts_the_real_key`: מסומן `skipif` כש-`COUCHTV_KEYSTORE` לא מוגדר. ‏`check_key(Path(os.environ["COUCHTV_KEYSTORE"]))` לא זורק.
- [ ] **Step 2: Run tests to verify they fail**
  - Run: `python -m pytest tests/test_fork_release.py -q`
  - Expected: FAIL, ‏`ModuleNotFoundError: fork_release`
- [ ] **Step 3: Implement** את `fingerprint` ואת `check_key` ב-`scripts/fork_release.py`. הטביעה נלקחת מהשורה `SHA256:` בפלט של keytool.
- [ ] **Step 4: Run tests to verify they pass**
  - Run: `COUCHTV_KEYSTORE="~/Downloads/tv latncher/keys/debug.keystore" python -m pytest tests/test_fork_release.py -q`
  - Expected: 4 passed
- [ ] **Step 5: Commit**
  - `git add scripts/fork_release.py tests/test_fork_release.py`
  - `git commit -m "fork release: refuse a missing or different signing key"`

### Task 2: גרסאות `0.13.33.N`

**Files:**
- Modify: `scripts/fork_release.py`
- Modify: `tv-home/android/app/src/test/java/app/couchtv/launcher/ReleaseChannelTest.kt`
- Test: `tests/test_fork_release.py`

**Interfaces:**
- Produces:
  - `bump(gradle_text: str) -> tuple[str, str, int]`: מחזיר את הטקסט החדש, את ה-versionName החדש ואת ה-versionCode החדש. הוא מעלה את `versionCode` ב-1, ואת `versionName` מעביר כך:
    - `0.13.33-native.1` הופך ל-`0.13.33.2`.
    - `0.13.33.N` הופך ל-`0.13.33.N+1`.
    - כל צורה אחרת זורקת `SystemExit`.

- [ ] **Step 1: Write the failing tests**
  - Python:
    - `test_bump_from_native`: הקלט `versionCode = 49` ו-`versionName = "0.13.33-native.1"`. מצפים ל-`("…50…\"0.13.33.2\"…", "0.13.33.2", 50)`.
    - `test_bump_four_part`: מ-`0.13.33.2` ו-50 ל-`0.13.33.3` ו-51.
    - `test_bump_refuses_unknown`: ‏`"1.0"` זורק.
  - Kotlin, ב-`ReleaseChannelTest`, הבדיקה `fourPartVersionsOrderAndAreStable`:
    - `newer("0.13.33.2","0.13.33.1")`
    - `newer("0.13.33.2","0.13.33")`
    - `newer("0.13.33.2","0.13.33-native.1")`
    - `!newer("0.13.33.9","0.13.34")`
    - `stableOk(Release("v0.13.33.2", false, false, true))`
- [ ] **Step 2: Run tests to verify they fail**
  - Run: `python -m pytest tests/test_fork_release.py -q`
  - Expected: Python FAIL, ‏`bump` לא קיים.
  - הבדיקה ב-Kotlin עשויה לעבור כבר עכשיו, כי `compare` כבר משווה כל מספר של מספרים. אם היא עוברת, זה ממצא שנרשם: ה-ledger מתעד "התנהגות קיימת, הבדיקה נועלת אותה".
- [ ] **Step 3: Implement** את `bump` עם regex על שתי השורות.
- [ ] **Step 4: Run tests to verify they pass**
  - Run: `python -m pytest tests/test_fork_release.py -q`
  - ומ-PowerShell, ב-`tv-home/android`: `.\gradlew.bat --no-daemon -q testDebugUnitTest --tests "app.couchtv.launcher.ReleaseChannelTest"`
  - Expected: הכל עובר.
- [ ] **Step 5: Commit**
  - `git commit -m "fork release: four-part versions"`

### Task 3: הסקריפט `fork_release.py build|publish`

**Files:**
- Modify: `scripts/fork_release.py`
- Test: `tests/test_fork_release.py`

**Interfaces:**
- Consumes: `check_key`, ‏`bump` (Tasks 1 ו-2).
- Produces:
  - `FORK = "tomerbasat10-debug/couch-tv"`
  - `apk_config(apk: Path) -> str`: התוכן של `assets/www/tv/config.js` מתוך ה-zip.
  - `check_apk_config(apk: Path, example: Path) -> None`: זורק כשה-JSON שבתוך `config.js` שונה מ-`config.example.json`. ההשוואה היא של אובייקטים, לא של טקסט.
  - `check_tag_free(tag: str, local_tags: list[str], remote_tags: list[str]) -> None`: זורק כשהתג קיים.
  - `main(argv)` עם שתי פקודות:
    - **`build`:**
      1. עץ נקי.
      2. `check_key($COUCHTV_KEYSTORE)`.
      3. `bump` ל-`build.gradle.kts`, ו-commit "release 0.13.33.N".
      4. בדיקות הבית ב-gradle.
      5. `assembleRelease -PconfigJson=config.example.json -PupdateRepo=tomerbasat10-debug/couch-tv`.
      6. ‏`apksigner verify --print-certs` חייב להראות את `KEY_SHA256` בלי נקודתיים.
      7. `check_apk_config`.
      8. העתקה ל-`dist/fork/couch-tv-home.apk` ורישום של `dist/fork/BUILT-FROM`.
    - **`publish --version X`:**
      1. ה-APK נבנה מה-HEAD הנוכחי (לפי `BUILT-FROM`).
      2. `check_tag_free`.
      3. `privacy-scan.sh` עם exit 0.
      4. `git tag vX`.
      5. `git push fork native-home vX`, ביחד.
      6. `gh release create vX dist/fork/couch-tv-home.apk --repo FORK --title "couch-tv X"`.
  - Gradle, keytool ו-apksigner נמצאים לפי `JAVA_HOME` ו-`ANDROID_HOME`. ב-Windows הסקריפט רץ ב-Python מ-PowerShell.

- [ ] **Step 1: Write the failing tests**
  - `test_apk_config_must_be_example`:
    - zip זמני עם `assets/www/tv/config.js` = `window.COUCH_CONFIG = {"a":1};` ו-`example.json` = `{"a":1}` עובר.
    - עם `{"a":2}` הוא זורק.
  - `test_refuses_existing_tag`: ‏`check_tag_free("v0.13.33.2", ["v0.13.33.2"], [])` זורק, וגם `([], ["v0.13.33.2"])` זורק. ‏`([], [])` עובר.
- [ ] **Step 2: Run tests to verify they fail**
  - Run: `python -m pytest tests/test_fork_release.py -q`
  - Expected: FAIL על שתי הבדיקות החדשות.
- [ ] **Step 3: Implement** את הפונקציות ואת `main`. ‏`config.js` מפורק עם אותו חוק כמו `HomeConfig.fromJs`: ה-JSON שבין ה-`=` הראשון ל-`;` האחרון.
- [ ] **Step 4: Run tests to verify they pass**
  - Run: `python -m pytest tests/test_fork_release.py -q`
  - Expected: all passed
  - ובמחשב: `python scripts/fork_release.py build`
  - Expected: ‏`dist/fork/couch-tv-home.apk` קיים, ו-`apksigner` מראה את הטביעה.
  - **זה ה-release הראשון (`0.13.33.2`), שעדיין לא מתפרסם.**
- [ ] **Step 5: Commit**
  - `git commit -m "fork release: build and publish steps"`

### Task 4: ה-fork, ה-CI והדחיפה הראשונה ⚠️ אישור של תומר

**Files:**
- Create: `.github/workflows/home-tests.yml`
- Modify: `docs/superpowers/plans/2026-12-12-foundation.md` (ledger בלבד)

- [ ] **Step 1: workflow**
  - ‏`home-tests.yml` רץ ב-push וב-pull_request על `native-home`.
  - Ubuntu, ‏JDK 21 ו-Android SDK 34.
  - מריץ `tv-home/android/gradlew -p tv-home/android --no-daemon testDebugUnitTest`.
  - אותו cache של Robolectric כמו `build.yml`.
- [ ] **Step 2: privacy scan על כל ההיסטוריה**
  - Run: `bash scripts/privacy-scan.sh`
  - Expected: exit 0. כל ממצא, למשל כתובות 10.0.0.x או קוד צימוד ב-docs שלנו, מתוקן ב-commit לפני ה-push.
  - אם הממצא נמצא בהיסטוריה עצמה, **עוצרים ושואלים**: שכתוב היסטוריה דורש החלטה של תומר.
- [ ] **Step 3: ⚠️ אישור, ואז fork**
  - `gh repo fork Seagey/couch-tv --clone=false`
  - `git remote add fork https://github.com/tomerbasat10-debug/couch-tv.git`
  - `git push fork native-home`
- [ ] **Step 4: CI ירוק**
  - Run: `gh run list --repo tomerbasat10-debug/couch-tv --workflow home-tests.yml --limit 1`
  - Expected: `completed success`
- [ ] **Step 5: Commit** (ה-workflow נכנס לפני ה-push שב-Step 3)
  - `git commit -m "ci: run the home's Kotlin tests on the fork"`

### Task 5: ההגדרות עוברות ל-prefs, ובדיקה מקצה לקצה בממיר ⚠️ אישור של תומר

**Interfaces:**
- Consumes: `fork_release.py build|publish` (Task 3), ‏`tv-home/tools/home-config.py`, ושורת `am start -n app.couchtv.launcher/.FromComputer --es config_b64 …` של `apply.sh` (שורה 266 בערך).

- [ ] **Step 1: מסירת ההגדרות פעם אחת**
  - Run: `CFG64=$(python tv-home/tools/home-config.py)`, ואחריו `adb -s <box> shell "am force-stop app.couchtv.launcher; am start -n app.couchtv.launcher/.FromComputer --es bridge none --es config_b64 $CFG64"`
  - Expected: הבית עולה, השעון ב-24 שעות, ותל אביב במזג האוויר.
- [ ] **Step 2: התקנה של `0.13.33.2` מהמחשב**
  - Run: `adb install -r dist/fork/couch-tv-home.apk`, ואחריו `cmd package compile -m speed-profile -f app.couchtv.launcher`
  - Expected: `dumpsys package app.couchtv.launcher | grep versionName` מראה `0.13.33.2`. השעון עדיין ב-24 שעות והמקום עדיין תל אביב, כי ההגדרות ב-prefs ולא ב-APK (Review Focus 4).
- [ ] **Step 3: ⚠️ אישור, ואז release של `0.13.33.3`**
  - Run: `python scripts/fork_release.py build && python scripts/fork_release.py publish --version 0.13.33.3`
  - Expected: ה-release קיים ב-GitHub עם `couch-tv-home.apk`.
- [ ] **Step 4: עדכון מהטלוויזיה**
  - בבית: הגדרות › הטלוויזיה הזו › עדכונים › בדוק עכשיו. תומר מאשר את מסך ההתקנה של Android.
  - Expected: ‏`versionName` = `0.13.33.3`. השעון ב-24 שעות, תל אביב, וסדר ה-Dock נשמר.
- [ ] **Step 5: רישום**
  - מסמך הסטטוס מקבל רשומה מתוארכת.
  - בזיכרון: ה-fork, ה-remote `fork`, ואיך משחררים גרסה.
