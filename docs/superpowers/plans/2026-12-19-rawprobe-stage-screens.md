# RawProbe Per-Stage Screens Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make RawProbe answer, at every moment, what stage it is on, what it is doing, what it captured, and whether to continue or re-run — without changing a single measured number.

**Architecture:** One Activity, Jetpack Compose + Material 3. The measurement code (`runAll`, `step`, `test*`, `log`, `save`) keeps its shape and keeps writing to `sb`; only the layer that *shows* `sb` changes. The screen shows one stage at a time via a `stageStart` offset into `sb`; the file on disk stays the complete log. A pure top-level `verdictOf(log)` classifies the run, unit-tested on the JVM.

**Tech Stack:** Kotlin 1.9.22, AGP 8.2.0, Compose BOM 2024.02.02, compose compiler 1.5.10, Material 3, JUnit 4.13.2, POSIX shell tests.

**Spec:** `docs/superpowers/specs/2026-12-19-probe-stage-screens-design.md`

## Global Constraints

- No byte of any RAW/frame is written to disk. `ImageReader` is closed immediately; only a small in-RAM bitmap is kept, and only the latest one.
- Build only on GitHub Actions. Never compile on the phone.
- CI runs every `tests/*.sh` before any compile step.
- These literals in `MainActivity.kt` must survive unchanged (existing tests grep them):
  `private fun testExposureAcceptance`, `testExposureAcceptance {`, `result.get(CaptureResult.SENSOR_EXPOSURE_TIME)`, `DITOLAK HAL`, `private fun meanY`, `CaptureRequest.SENSOR_FRAME_DURATION`, `SENSOR_INFO_MAX_FRAME_DURATION`, `getOutputMinFrameDuration`, `tidak ada callback`, `GAGAL exposure`, `finishUp()`, `step("codecs")`, `GAGAL $label`.
- `probe-no-getkeys.sh` rejects `.keys` and `getKeys(` anywhere in `MainActivity.kt`. Comments are stripped from this file by user request, so every line is scanned — Compose code must not use either.
- `step("codecs") { testCodecs() }` call sites stay exactly that shape: `step()` cannot grow a second positional parameter. Stage titles are resolved from a map keyed by label.
- `versionCode` stays `1`. Nothing outside `probe/`, `tests/`, `.github/workflows/probe.yml`, and `docs/` is touched.
- All user-facing strings are Indonesian.
- No comments are added to probe source.

## Specification Corrections

The approved spec's verdict table was written before the code was re-read. Three rules are wrong against the actual log format; one marker is missing. `verdictOf` implements the corrected rules below — these are not open choices.

1. **`berhenti: batas waktu` is a NORMAL completion.** `stop("batas waktu")` at `MainActivity.kt:317` is the 20 s timer firing on a successful RAW run. Rule: a `berhenti:` line is fatal **unless** its message is exactly `batas waktu`.
2. **`gagal` alone matches a normal line.** `MainActivity.kt:266` prints `gagal         : onCaptureFailed=… onCaptureBufferLost=…` on every successful RAW run. Rule: any line containing `onCaptureFailed=` is never fatal; only then does a lowercase `gagal` count.
3. **`lempar` was missing from the failure markers.** `openCamera lempar` (361), `capture lempar` (526), `openCamera eksposur lempar` (564) contain none of the listed markers. Rule: `lempar` is fatal.
4. **`dilewati` is fatal.** `RAW test dilewati: izin CAMERA tidak diberikan` (124) and `data tidak lengkap — tes dilewati` (416) mean the run proved nothing; the verdict must not read SELESAI.
5. **A clamp is fatal.** If any line reports `dilapor` different from `minta`, the HAL applied something other than what was requested — the exact finding this probe exists for. That must never be reported as SELESAI.
6. **The Ulangi button appears only on a normal completion.** `onStop()` (`622`) also calls `finishUp()` and can fire mid-run with the camera still open; tapping Ulangi then risks `ERROR_CAMERA_IN_USE` (`349`) on the second run. The button is gated on a flag set only by the normal end path.

## Review Focus

1. **Second run after Ulangi** — pending `postDelayed` callbacks or a half-closed camera from run 1 make run 2 fail. *Test:* Task 4 asserts the exact reset sequence and the completion gate; Task 6 runs the probe twice on device.
2. **HAL reports an exposure different from the requested one** — a clamp must not read as success. *Test:* Task 2 JUnit fixture `clamped`.
3. **Normal run output misread as failure** — `berhenti: batas waktu` and the `onCaptureFailed=` counter line appear in every healthy run. *Test:* Task 2 JUnit fixture `cleanRun`.
4. **First frame never arrives, or thumbnail extraction throws** — the stage must still complete and still close the image. *Test:* Task 5 asserts `finally` + `img?.close()` and the one-shot guard.
5. **Rotation or backgrounding mid-run** — a partial log must still be saved and must not offer Ulangi. *Test:* Task 4 asserts the `onStop` guard is untouched.

---

### Task 1: Compose + Material 3 wiring (drop-in, behaviour unchanged)

**Files:**
- Modify: `probe/build.gradle.kts`
- Modify: `probe/src/main/AndroidManifest.xml:8`
- Modify: `probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt:37-76,615-620`
- Test: `tests/probe-compose.sh` (create)

**Interfaces:**
- Consumes: nothing.
- Produces: `MainActivity : ComponentActivity()`; fields `logText: MutableState<String>` and `extraText: MutableState<String>`; `render(extra: String = "")` writes to those two states; `@Composable private fun LogView(text: String, extra: String)`.

- [ ] **Step 1: Write `tests/probe-compose.sh`**

POSIX sh, same shape as the existing tests:

```sh
#!/bin/sh
g=probe/build.gradle.kts
m=probe/src/main/AndroidManifest.xml
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'compose = true' "$g" || { echo "FAIL: compose build feature missing"; exit 1; }
grep -q 'kotlinCompilerExtensionVersion = "1.5.10"' "$g" || { echo "FAIL: compose compiler version must match androidApp (Kotlin 1.9.22)"; exit 1; }
grep -q 'androidx.compose:compose-bom:2024.02.02' "$g" || { echo "FAIL: compose BOM must match androidApp"; exit 1; }
grep -q 'androidx.activity:activity-compose:1.8.2' "$g" || { echo "FAIL: activity-compose missing"; exit 1; }
grep -q 'srcDir("src/test/kotlin")' "$g" || { echo "FAIL: Kotlin test source root not registered — unit tests would silently not run"; exit 1; }
grep -q 'libs\.' "$g" && { echo "FAIL: probe has no version catalog; use explicit coordinates"; exit 1; }
grep -q 'Theme.Material.Light.NoActionBar' "$m" || { echo "FAIL: Compose needs a no-action-bar theme"; exit 1; }
grep -q 'ComponentActivity' "$f" || { echo "FAIL: not a ComponentActivity"; exit 1; }
grep -q 'setContent' "$f" || { echo "FAIL: setContent missing"; exit 1; }
grep -q 'material3.MaterialTheme' "$f" || { echo "FAIL: MaterialTheme missing"; exit 1; }

echo "PASS: probe wired for Compose + Material 3"
```

- [ ] **Step 2: Run the tests to confirm they fail**

Run: `for t in tests/*.sh; do echo "--- $t"; sh "$t" || exit 1; done`
Expected: FAIL at `probe-compose.sh` on `compose = true`.

- [ ] **Step 3: Add Compose to `probe/build.gradle.kts`**

`buildFeatures { compose = true }` and `composeOptions { kotlinCompilerExtensionVersion = "1.5.10" }` inside the `android { }` block (versions copied from `androidApp/build.gradle.kts`), and replace the empty `dependencies {}` with:

```kotlin
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.02.02"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.8.2")
    testImplementation("junit:junit:4.13.2")
}
```

`junit` lands here so Task 2 does not reopen this file. `foundation` is not listed: `androidApp` proves it arrives transitively through `material3`.

Also add `sourceSets { named("test") { java.srcDir("src/test/kotlin") } }` — without it the test file is never compiled and CI would pass with zero tests.

- [ ] **Step 4: Change the theme in `probe/src/main/AndroidManifest.xml`**

`android:theme="@android:style/Theme.Material.Light"` → `android:theme="@android:style/Theme.Material.Light.NoActionBar"`.

- [ ] **Step 5: Move `MainActivity` onto Compose**

Replace `class MainActivity : Activity()` with `class MainActivity : ComponentActivity()`. Imports: drop `android.widget.TextView`, `android.widget.ScrollView`, `android.view.View`, `android.graphics.Typeface`; add `androidx.activity.ComponentActivity`, `androidx.activity.compose.setContent`, `androidx.compose.foundation.isSystemInDarkTheme`, `androidx.compose.foundation.layout.*`, `androidx.compose.foundation.rememberScrollState`, `androidx.compose.foundation.verticalScroll`, `androidx.compose.material3.*`, `androidx.compose.runtime.*`, `androidx.compose.ui.*`, `androidx.compose.ui.platform.LocalContext`, `androidx.compose.ui.text.font.FontFamily`, `androidx.compose.ui.unit.sp`.

In `onCreate`, delete the `tv` / `scroll` construction and `setContentView`; keep `window.addFlags(FLAG_KEEP_SCREEN_ON)`, the `HandlerThread`, and the permission branch — but call a new `private fun startProbe()` that holds the existing permission check, so Task 4 can reuse it. Keep `onRequestPermissionsResult` as is, adding `super.onRequestPermissionsResult(...)` as its first line.

Add the two states and rewrite `render`:

```kotlin
private val logText = mutableStateOf("")
private val extraText = mutableStateOf("")

private fun render(extra: String = "") {
    runOnUiThread {
        logText.value = sb.toString()
        extraText.value = extra
    }
}
```

Set the content, copying `androidApp/MainActivity.kt`'s `colorScheme` selection verbatim:

```kotlin
setContent {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme) {
        LogView(logText.value, extraText.value)
    }
}
```

Top-level `@Composable private fun LogView(text: String, extra: String)` — a `Column` with `fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)` containing one `Text(text + extra, fontFamily = FontFamily.Monospace, fontSize = 11.sp)`, plus:

```kotlin
LaunchedEffect(Unit) {
    val state = rememberScrollState()
    snapshotFlow { state.maxValue }.collect { state.scrollTo(it) }
}
```

`rememberScrollState()` must be read once in the composable body and passed into the effect, not called inside `LaunchedEffect`.

- [ ] **Step 6: Run all shell tests**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: all PASS, including `probe-compose.sh`.

- [ ] **Step 7: Commit and push; CI must be green**

```bash
git add probe/build.gradle.kts probe/src/main/AndroidManifest.xml probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt tests/probe-compose.sh
git commit -m "probe: move the log screen to Compose + Material 3"
git push
```

Run: `gh run list --limit 1` — expect the `Build RAW Probe` run SUCCESS. A failure here is almost always a missing import or a wrong compose-compiler version.

---

### Task 2: `verdictOf` + JUnit fixtures + CI unit-test step

**Files:**
- Create: `probe/src/test/kotlin/com/dxnz/rawprobe/VerdictTest.kt`
- Create: `tests/probe-unit-test.sh`
- Modify: `probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt` (top-level, outside the class)
- Modify: `.github/workflows/probe.yml`

**Interfaces:**
- Consumes: nothing.
- Produces: top-level `fun verdictOf(log: String): String` in package `com.dxnz.rawprobe`, returning exactly one of `"ULANGI"`, `"ULANGI — adegan gelap"`, `"SELESAI, ada catatan"`, `"SELESAI"`. Top-level (not a member) so the JVM test never loads `MainActivity`.

- [ ] **Step 1: Write `tests/probe-unit-test.sh`**

```sh
#!/bin/sh
g=probe/build.gradle.kts
t=probe/src/test/kotlin/com/dxnz/rawprobe/VerdictTest.kt
w=.github/workflows/probe.yml

test -f "$t" || { echo "FAIL: verdict unit test missing"; exit 1; }
grep -q 'junit:junit' "$g" || { echo "FAIL: junit dependency missing"; exit 1; }
grep -q 'srcDir("src/test/kotlin")' "$g" || { echo "FAIL: test source root missing"; exit 1; }
grep -q 'testDebugUnitTest' "$w" || { echo "FAIL: CI never runs the unit tests"; exit 1; }

echo "PASS: verdict unit test is wired into CI"
```

- [ ] **Step 2: Run the tests to confirm they fail**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: FAIL at `probe-unit-test.sh` on the missing test file.

- [ ] **Step 3: Write `VerdictTest.kt`**

Four fixture strings built from real log lines only. `cleanRun` must contain **both** `berhenti: batas waktu` and `gagal         : onCaptureFailed=0  onCaptureBufferLost=0` — it is the regression test for Specification Corrections 1 and 2.

| Fixture | Contains | Expected |
|---|---|---|
| `cleanRun` | `berhenti: batas waktu`, the `onCaptureFailed=0` counter line, four `minta/dilapor/luma` rows at 5.9–6.2 with `dilapor == minta`, `thermal : sebelum=0 sesudah=0`, `starved=0` | `SELESAI` |
| `thermalRise` | `cleanRun` plus `thermal       : sebelum=0 sesudah=2` | `SELESAI, ada catatan` |
| `starvedRun` | `cleanRun` with `starved=3` | `SELESAI, ada catatan` |
| `sessionFail` | `cleanRun` plus `configure sesi eksposur GAGAL` | `ULANGI` |
| `cameraLost` | `cleanRun` with `berhenti: kamera terputus` instead of `batas waktu` | `ULANGI` |
| `lemparFail` | `cleanRun` plus `minta=100000000ns  capture lempar: java.lang.IllegalStateException` | `ULANGI` |
| `skipped` | `cleanRun` plus `RAW test dilewati: izin CAMERA tidak diberikan` | `ULANGI` |
| `clamped` | `minta=10000000000ns  dilapor=100000000ns  frame=100000000ns  luma=2.8` (four such rows) | `ULANGI` |
| `darkScene` | four rows `minta=…  dilapor=…  luma=2.8`, all `dilapor == minta` | `ULANGI — adegan gelap` |
| `noLuma` | `minta=100000000ns  dilapor=100000000ns  frame=100000000ns  luma=tidak ada` | `ULANGI — adegan gelap` |

One `@Test fun` per fixture, each asserting `assertEquals(expected, verdictOf(fixture))`.

- [ ] **Step 4: Implement `verdictOf` in `MainActivity.kt`**

Top-level, below the class. The body is fixed logic, not a choice:

```kotlin
private val LUMA_LINE = Regex("minta=(\\d+)ns\\s+dilapor=(-?\\d+)ns.*luma=([0-9.]+)")
private val THERMAL_LINE = Regex("thermal\\s*: sebelum=(-?\\d+) sesudah=(-?\\d+)")
private val STARVED_LINE = Regex("starved=(\\d+)")
private val FAILED_LINE = Regex("onCaptureFailed=(\\d+)")

fun verdictOf(log: String): String {
    val lines = log.lines()

    val fatal = lines.any { raw ->
        val l = raw.lowercase()
        when {
            "oncapturefailed=" in l -> false
            "berhenti:" in l -> "berhenti: batas waktu" !in l
            "gagal" in l -> true
            "ditolak hal" in l -> true
            "error=" in l -> true
            "tidak ada callback" in l -> true
            "lempar" in l -> true
            "butuh api 29+" in l -> true
            "dilewati" in l -> true
            else -> false
        }
    }
    if (fatal) return "ULANGI"

    val lumaLines = lines.filter { "luma=" in it }
    if (lumaLines.isNotEmpty()) {
        if (lumaLines.any { "luma=tidak ada" in it }) return "ULANGI — adegan gelap"
        val rows = lumaLines.mapNotNull { LUMA_LINE.find(it)?.groupValues }
        if (rows.size == lumaLines.size) {
            if (rows.any { it[1] != it[2] }) return "ULANGI"
            val nums = rows.mapNotNull { it[3].toDoubleOrNull() }
            if (nums.size >= 4 && nums.all { it < 5.0 } && nums.max() - nums.min() <= 1.0)
                return "ULANGI — adegan gelap"
        }
    }

    val thermalUp = lines.any { raw ->
        val m = THERMAL_LINE.find(raw)?.groupValues ?: return@any false
        val a = m[1].toIntOrNull() ?: return@any false
        val b = m[2].toIntOrNull() ?: return@any false
        a >= 0 && b > a
    }
    val starved = STARVED_LINE.find(log)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    val failed = FAILED_LINE.find(log)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    if (thermalUp || starved > 0 || failed > 0) return "SELESAI, ada catatan"
    return "SELESAI"
}
```

Branch order is the spec's precedence: fatal → clamp/dark → catatan → SELESAI.

- [ ] **Step 5: Add the unit-test step to `.github/workflows/probe.yml`**

Between `Run shell tests` and `Build probe APK`:

```yaml
      - name: Run unit tests
        run: ./gradlew -p probe testDebugUnitTest
```

Shell tests still run before any compile — unchanged ordering.

- [ ] **Step 6: Run the shell tests locally**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: all PASS.

- [ ] **Step 7: Commit and push; CI must be green**

```bash
git add probe/src/test/kotlin/com/dxnz/rawprobe/VerdictTest.kt tests/probe-unit-test.sh probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt .github/workflows/probe.yml
git commit -m "probe: classify run verdict with a unit-tested pure function"
git push
```

Run: `gh run view <run-id>` — expect SUCCESS including `Run unit tests`. The JVM test cannot be run on the phone (compilation is CI-only), so CI **is** the red/green gate: a wrong rule shows up as a named fixture failure, not as a silent pass.

---

### Task 3: Stage framing — one stage per screen

**Files:**
- Create: `tests/probe-stage-screens.sh`
- Modify: `probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt:83-136,203-218,391-411,601-620`

**Interfaces:**
- Consumes: `render(extra: String = "")`, `logText`/`extraText` from Task 1; `step(label, body)` unchanged.
- Produces: `private fun beginStage(title: String)`; observable `stageIndex`, `stageTotal`, `stageTitle`, `thumbnail: MutableState<Bitmap?>`; plain `stageStart: Int`; `@Composable private fun ProbeScreen()` replaces `LogView`.

- [ ] **Step 1: Write `tests/probe-stage-screens.sh`**

```sh
#!/bin/sh
f=probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt

grep -q 'private fun beginStage' "$f" || { echo "FAIL: stage boundary missing"; exit 1; }
grep -q 'sb.substring(stageStart)' "$f" || { echo "FAIL: screen must show only the current stage"; exit 1; }
grep -q 'stageTotal' "$f" || { echo "FAIL: stage count missing"; exit 1; }
grep -q 'TAHAP ' "$f" || { echo "FAIL: stage header missing"; exit 1; }

echo "probe-stage-screens: stage framing present"
```

- [ ] **Step 2: Run the tests to confirm they fail**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: FAIL at `probe-stage-screens.sh` on `beginStage`.

- [ ] **Step 3: Add the stage bookkeeping**

Fields: plain `private var stageStart = 0`; observable `private val stageIndex = mutableStateOf(0)`, `stageTotal = mutableStateOf(0)`, `stageTitle = mutableStateOf("")`, and `private val thumbnail = mutableStateOf<Bitmap?>(null)` (import `android.graphics.Bitmap`). The thumbnail state is declared here, not in Task 5, because Task 4's `restart()` already clears it — declaring it later would leave Task 4 uncompilable. It stays `null` until Task 5 fills it.

```kotlin
private fun beginStage(title: String) {
    stageStart = sb.length
    stageTitle.value = title
    stageIndex.value = stageIndex.value + 1
}
```

Titles are resolved inside `step()` from a map, so `step("codecs") { … }` call sites never change:

```kotlin
private val STAGE_TITLE = mapOf(
    "codecs" to "Daftar codec",
    "cameraQuery" to "Karakteristik kamera",
    "bandwidth" to "Bandwidth RAM"
)

private fun step(label: String, body: () -> Unit) {
    beginStage(STAGE_TITLE[label] ?: label)
    try { body() } catch (t: Throwable) { log("  GAGAL $label: $t") }
}
```

`GAGAL $label` literal stays byte-identical.

- [ ] **Step 4: Set the stage for the two camera tests and the total**

In `runAll`, after `val rawIds = rawCameras()`: `stageTotal.value = if (hasCameraPermission) 4 + rawIds.size else 3`.

In `jalankan(i)`, immediately before the `try` that calls `testRawSustained`: `beginStage("Uji ketahanan RAW · kamera ${rawIds[i]}")`.

In `akhir()`, immediately before `try { testExposureAcceptance { akhir() } }`: `beginStage("Penerimaan waktu eksposur")`.

- [ ] **Step 5: Show only the current stage**

`render()` becomes `logText.value = sb.substring(stageStart)`. `stageStart` is read on the UI thread inside `runOnUiThread`, so no cross-thread concern.

`finishUp()` keeps its `render("\n---\ntersimpan: $saved")` signature and its one non-empty `extra`.

- [ ] **Step 6: Replace `LogView` with `ProbeScreen`**

Member composable `private fun ProbeScreen()` inside `MainActivity` (so it reads the state fields directly, no parameter list). Contents, top to bottom:

- Header: `TAHAP ${stageIndex.value} DARI ${stageTotal.value}` and `stageTitle.value`. No timer yet — it belongs to the screen that also knows when the run ended, so Task 4 adds it rather than rewriting this one.
- The stage text: `Text(logText.value + extraText.value, fontFamily = FontFamily.Monospace, fontSize = 11.sp)` in the same scrolling `Column` as Task 1, keeping the `snapshotFlow { state.maxValue }` auto-pin.

`setContent` calls `ProbeScreen()` instead of `LogView(…)`.

- [ ] **Step 7: Run the shell tests**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: all PASS.

- [ ] **Step 8: Commit and push; CI green**

```bash
git add probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt tests/probe-stage-screens.sh
git commit -m "probe: show one stage per screen"
git push
```

---

### Task 4: Verdict screen, summary, and the Ulangi button

**Files:**
- Modify: `probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt:83-136,607-627`
- Modify: `tests/probe-stage-screens.sh`

**Interfaces:**
- Consumes: `verdictOf(log: String): String` (Task 2), `beginStage(title: String)` (Task 3), `startProbe()` (Task 1).
- Produces: observable `stageResults: List<Pair<String, String>>`, `finalVerdict: String`, `finished: Boolean`; `private fun restart()`.

- [ ] **Step 1: Extend `tests/probe-stage-screens.sh`**

Add:

```sh
grep -q 'verdictOf(sb.toString())' "$f" || { echo "FAIL: final verdict not computed from the whole log"; exit 1; }
grep -q 'removeCallbacksAndMessages(null)' "$f" || { echo "FAIL: pending stage callbacks not cleared before a re-run"; exit 1; }
grep -q 'sb.setLength(0)' "$f" || { echo "FAIL: log not cleared — run 2 would append to run 1"; exit 1; }
grep -q 'normalEnd' "$f" || { echo "FAIL: Ulangi must be gated on a normal completion"; exit 1; }
grep -q 'if (!started || persisted) return' "$f" || { echo "FAIL: onStop guard changed"; exit 1; }
```

- [ ] **Step 2: Run the tests to confirm they fail**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: FAIL on `verdictOf(sb.toString())`.

- [ ] **Step 3: Collect per-stage results and the final verdict**

Observable `stageResults = mutableStateOf(listOf<Pair<String, String>>())`, `finalVerdict = mutableStateOf("")`, `finished = mutableStateOf(false)`; plain `private var normalEnd = false`.

`beginStage` closes the previous stage before moving the offset:

```kotlin
private fun beginStage(title: String) {
    if (stageIndex.value > 0)
        stageResults.value = stageResults.value +
            (stageTitle.value to verdictOf(sb.substring(stageStart)))
    stageStart = sb.length
    stageTitle.value = title
    stageIndex.value = stageIndex.value + 1
}
```

`finishUp()` keeps `if (persisted) return` / `persisted = true` / `save` / `render(extra)` and adds closing the last stage plus `finalVerdict.value = verdictOf(sb.toString())`.

Set `normalEnd = true` on exactly two lines: in `akhir()` right before `step("bandwidth")`, and in the permission-denied branch right before its `step("bandwidth")`. Never in `onStop()`.

- [ ] **Step 4: Add `restart()`**

```kotlin
private fun restart() {
    handler.removeCallbacksAndMessages(null)
    sb.setLength(0)
    stageStart = 0
    stageIndex.value = 0
    stageResults.value = emptyList()
    stageTitle.value = ""
    finalVerdict.value = ""
    finished.value = false
    persisted = false
    started = false
    thumbnail.value = null
    extraText.value = ""
    normalEnd = false
    startProbe()
}
```

`startProbe()` is the permission check extracted in Task 1, so a re-run re-requests permission if it was revoked.

- [ ] **Step 5: Set `finished` on the normal path only**

Add `finished.value = true` immediately **after** the existing `finishUp()` call in `akhir()` and after the existing `finishUp()` in the permission-denied branch. Do not move `finishUp()` — the file must be written before the screen offers a re-run, and `finishUp()` is what writes it.

```kotlin
fun akhir() {
    normalEnd = true
    step("bandwidth") { testBandwidth() }
    finishUp()
    finished.value = true
}
```

`onStop()` keeps calling `finishUp()` and gains nothing else — `finished` stays false, so no button appears.

- [ ] **Step 6: Render the summary**

In `ProbeScreen`, when `finished.value && normalEnd`: show `stageResults.value` as one `✓`/`✗` line per stage (`✗` when the verdict starts with `ULANGI`, else `✓`, with the note after an em dash), then `finalVerdict.value`, then the saved path from `extraText.value`, then a Material 3 `Button("Ulangi") { restart() }`. Otherwise the stage screen from Task 3.

Add the header timer here, where the run's end is known: `var tick by remember { mutableIntStateOf(0) }` plus `LaunchedEffect(finished.value) { if (!finished.value) { tick = 0; while (true) { delay(1000); tick++ } } }`, rendered as `mm:ss`. Keying on `finished` resets the count on a re-run and stops the loop at the summary.

- [ ] **Step 7: Run the shell tests**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: all PASS.

- [ ] **Step 8: Commit and push; CI green**

```bash
git add probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt tests/probe-stage-screens.sh
git commit -m "probe: show verdict, summary and a re-run button"
git push
```

---

### Task 5: Thumbnail of the first frame per camera stage

**Files:**
- Modify: `probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt:224-236,427-437`
- Modify: `tests/probe-stage-screens.sh`

**Interfaces:**
- Consumes: `beginStage` (clears the thumbnail), `thumbnail: MutableState<Bitmap?>` declared in Task 3, `ProbeScreen` display slot.
- Produces: `private fun thumbOf(img: Image): Bitmap`.

- [ ] **Step 1: Extend `tests/probe-stage-screens.sh`**

Add:

```sh
grep -q 'private fun thumbOf' "$f" || { echo "FAIL: thumbnail extraction missing"; exit 1; }
grep -q 'thumbTried' "$f" || { echo "FAIL: one-shot guard missing — sampling every frame would starve the queue"; exit 1; }
grep -q 'img?.close()' "$f" || { echo "FAIL: image not closed in finally — buffer leak"; exit 1; }
grep -q 'asImageBitmap' "$f" || { echo "FAIL: thumbnail never rendered"; exit 1; }
```

- [ ] **Step 2: Run the tests to confirm they fail**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: FAIL on `thumbOf`.

- [ ] **Step 3: Implement `thumbOf`**

```kotlin
private fun thumbOf(img: Image): Bitmap {
    val step = maxOf(1, img.width / 320)
    val bw = img.width / step
    val bh = img.height / step
    val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
    val p = img.planes[0]
    val buf = p.buffer
    val rs = p.rowStride
    val ps = p.pixelStride
    val cap = buf.capacity()
    for (y in 0 until bh) {
        val row = y * step * rs
        for (x in 0 until bw) {
            val idx = row + x * step * ps
            if (idx >= cap) break
            val v = buf.get(idx).toInt() and 0xFF
            bmp.setPixel(x, y, Color.rgb(v, v, v))
        }
    }
    return bmp
}
```

Plane 0 is the Y plane for `YUV_420_888` and the Bayer plane for `RAW_SENSOR`; averaging is skipped deliberately — Bayer samples read as luminance closely enough for a preview, and a full demosaic in the 20 s window would touch the measured fps. The `cap` guard bounds every index.

- [ ] **Step 4: Sample once in the RAW listener**

Replace `MainActivity.kt:224-236`. The empty `catch` at 233 is the existing leak: an exception before line 229 skips `img.close()` while `maxImages` is only 4.

```kotlin
var thumbTried = false
reader.setOnImageAvailableListener({ r ->
    var img: Image? = null
    try {
        img = r.acquireNextImage()
        if (img != null) {
            consumed++
            if (!thumbTried) {
                thumbTried = true
                val bmp = thumbOf(img)
                runOnUiThread { thumbnail.value = bmp }
            }
        } else {
            starved++
        }
    } catch (e: Exception) {
    } finally {
        img?.close()
    }
}, handler)
```

- [ ] **Step 5: Sample once in the exposure listener**

`MainActivity.kt:427-437` already closes in `finally`. Add a `var thumbTried = false` beside `luma`/`lumaAt`, and inside the existing `try` after `lumaAt = System.nanoTime()`:

```kotlin
if (!thumbTried) {
    thumbTried = true
    val bmp = thumbOf(img)
    runOnUiThread { thumbnail.value = bmp }
}
```

`luma`, `lumaAt`, `consumed` and `starved` are untouched; one extra pass over 320×240 pixels is milliseconds, once per stage.

Fallback from the spec, to be applied only if the measured fps actually moves after this task: drop `thumbOf` from the RAW listener and keep it on the exposure stage alone. Compare against the last known-good run before deciding — do not drop it preemptively.

- [ ] **Step 6: Display it and clear it per stage**

In `ProbeScreen`, above the stage text: `if (thumbnail.value != null) Image(thumbnail.value!!.asImageBitmap(), contentDescription = null)`. Add `thumbnail.value = null` at the end of `beginStage`.

The previous bitmap is not `recycle()`d — Compose may still be drawing it, and recycling a bitmap in use crashes. It is dereferenced instead, so only one is ever live and the GC frees it.

- [ ] **Step 7: Run the shell tests**

Run: `for t in tests/*.sh; do sh "$t" || exit 1; done`
Expected: all PASS.

- [ ] **Step 8: Commit and push; CI green**

```bash
git add probe/src/main/kotlin/com/dxnz/rawprobe/MainActivity.kt tests/probe-stage-screens.sh
git commit -m "probe: show the frame each camera stage actually captured"
git push
```

---

### Task 6: On-device verification (needs your approval for `su`)

**Files:** none modified.

- [ ] **Step 1: Confirm CI is green and fetch the APK**

Run: `gh run list --limit 1` then download the `raw-probe-apk` artifact of the successful run into `$PREFIX/tmp/opencode/probe-apk/`.

- [ ] **Step 2: Show the install command and wait for approval**

`su -c 'pm install -r <path-to-apk>'` — the exact command is shown before it runs; `su` needs fresh approval.

- [ ] **Step 3: Run the probe twice back to back**

Point the camera at a lit scene. First run must reach the summary screen with a verdict and the **Ulangi** button; tap it; the second run must reach its own summary without `ERROR_CAMERA_IN_USE` and without the log of run 1 in run 2's file.

- [ ] **Step 4: Read the saved log**

Confirm the file in `/sdcard/Download/rawprobe-*.txt` is a single complete run and that its verdict matches what the screen showed.

## Open item for the user

`fd = want` (spec item 2, still unconfirmed) — without it the 10 s shot stays impossible by construction, because our own `coerceIn` caps frame duration at 142,857,142 ns. This plan does not change it; it is a separate one-line decision.
