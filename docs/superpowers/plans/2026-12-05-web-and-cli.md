# Web Player and CLI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The same waterfall voice, playable on a work machine — a browser page served by GitHub Pages and a stdlib-only Python CLI that renders WAV — with the voice defined once as data and verified across all three implementations.

**Architecture:** `docs/voice.json` (the Pages root, so the browser can reach it) holds the seven DSP constants and the measured reference metrics. Kotlin, JavaScript and Python each read it and each must reproduce the reference within tight tolerances; that conformance check is what makes "the same sound" a fact rather than a claim.

**Tech Stack:** Kotlin/JUnit (existing), plain ES modules + AudioWorklet + vanilla HTML, Python 3 stdlib (`wave`, `math`), GitHub Pages served from `/docs`.

**Spec:** `docs/superpowers/specs/2026-12-04-brown-noise-app-design.md` (this plan extends the voice, not the app).

## Global Constraints

- The voice constants are fixed and already shipped: leak `(b + 0.02*white)/1.02`, drive `7.0`, sub cut `110 Hz` gain `1.2`, two-pole tilt `1200 Hz`, swell `0.05 Hz` at `0.12`, master gain `0.15` (≈ −27 dBFS), sample rate `44100`, speaker boost `5.6`.
- No new runtime dependencies in the Android app. Test-only dependencies are limited to `junit:junit:4.13.2` and `org.json:json:20240303` (the latter only because Android's stub `org.json` throws in JVM tests).
- The web player and the CLI must not require a build step: ES modules loaded directly, Python stdlib only.
- `docs/` is the GitHub Pages root (`/docs` from `main`). The existing `docs/superpowers/` files stay where they are.
- Python and Node conformance runs must be deterministic given `--seed`, and must not depend on the Android toolchain.
- Every task ends with a commit.
- Numbers in tests are tolerances around measured values, not aspirational targets.

## Review Focus

1. **The three implementations drifting apart.** A constant edited in one place only is the failure this whole design exists to prevent; the JSON must be the only place a constant lives, and each implementation must fail loudly if it disagrees.
2. **Audible seams or clicks.** The browser must not stutter when the tab is backgrounded or the worklet's buffer underruns; the CLI WAV must be sample-continuous with no click at start or end.
3. **Level on laptop/desktop speakers.** −27 dBFS is inaudible on a laptop speaker, so the page and CLI need the speaker boost or they will be judged "silent" while working perfectly.
4. **A page that cannot start without a user gesture.** Browsers refuse to start audio without one; the start button must be the trigger, and the UI must not claim to play if the context is suspended.
5. **A CLI that silently writes a truncated or corrupt WAV** (wrong byte order, wrong frame count, huge files). Wrong length or endianness is the failure mode.

---

### Task 1: Voice as data, with Kotlin pinned to it

**Files:**
- Create: `docs/voice.json`
- Create: `app/src/main/java/com/brownnoise/VoiceSpec.kt`
- Modify: `app/src/main/java/com/brownnoise/NoiseSynth.kt` (use `VoiceSpec`)
- Modify: `app/build.gradle.kts` (add `testImplementation("org.json:json:20240303")`)
- Test: `app/src/test/java/com/brownnoise/VoiceSpecTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces: `voice.json` with shape
  ```json
  {"voice": {"sampleRate": 44100, "leakIncrement": 0.02, "leakDecay": 1.02,
             "drive": 7.0, "subCutoffHz": 110.0, "subGain": 1.2,
             "tiltHz": 1200.0, "swellRateHz": 0.05, "swellDepth": 0.12,
             "gain": 0.15, "speakerGain": 5.6},
   "reference": {"rmsDbfs": 0.0, "peak": 0.0, "stereoCorrelation": 0.0,
                 "highBandShare8k": 0.0, "lowToHighRatio": 0.0}}
  ```
  and `object VoiceSpec` exposing each constant as `const val`, used by `NoiseSynth`.

- [ ] **Step 1: Write the failing test**

`VoiceSpecTest.kt` reads `../docs/voice.json` (unit tests run in `app/`), parses it with `org.json.JSONObject`, and has two tests:

- `every constant in voice.json matches the Kotlin spec`: for each of the 11 keys, asserts `JSONObject.getDouble(key) == VoiceSpec.<constant>` exactly. Missing file, missing key, or a value edited in one place only must fail.
- `the Kotlin synth reproduces the reference metrics`: renders 5 s warm-up + 20 s at seed 1, computes `rmsDbfs`, `peak`, `stereoCorrelation`, `highBandShare8k`, `lowToHighRatio` (same definitions as `NoiseSynthTest`), and asserts each within: `±0.2 dB`, `±2%`, `±0.03`, `±10% relative`, `±5% relative`.

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew testDebugUnitTest --tests 'com.brownnoise.VoiceSpecTest'`
Expected: FAIL — `voice.json` does not exist (`FileNotFoundException`).

- [ ] **Step 3: Create `voice.json`, `VoiceSpec`, and wire `NoiseSynth` to it**

Write `voice.json` with the constants above. Fill the `reference` block by measuring once (temporarily print the five numbers from the test, paste them, then delete the print). `VoiceSpec` holds the same values as `const val`; `NoiseSynth` reads every constant from `VoiceSpec` and keeps no numeric literals of its own except `0.995` (the DC-blocker coefficient, which is part of the filter's shape and stays with the algorithm).

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew testDebugUnitTest`
Expected: `BUILD SUCCESSFUL`, 11 tests (8 existing + 2 new + the speaker test).

- [ ] **Step 5: Commit**

```bash
git add voice.json app && git commit -m "feat: voice constants as data, pinned by a Kotlin conformance test"
```

---

### Task 2: Python CLI with `--check`

**Files:**
- Create: `tools/waterfall.py`
- Modify: `README.md` (usage line)

**Interfaces:**
- Consumes: `voice.json`.
- Produces: `python3 tools/waterfall.py --minutes N --out FILE [--speaker] [--seed S] [--rate R]` writing a 16-bit stereo WAV; `python3 tools/waterfall.py --check` renders 20 s at seed 1 and compares to the `reference` block, exiting non-zero on drift.

- [ ] **Step 1: Write the failing check**

Run: `python3 tools/waterfall.py --check`
Expected: FAIL — `can't open file ... No such file or directory`.

- [ ] **Step 2: Implement the synth and the WAV writer**

`--check` prints one line per metric (`name  measured  reference  tolerance  ok|FAIL`) and exits 1 if any fail. The renderer must write a correct RIFF header with `wave`, `sampwidth=2`, `nchannels=2`, `framerate` from `voice.json`, and must not accumulate more than one chunk in memory (write in 1-second blocks).

- [ ] **Step 3: Run the check to verify it passes**

Run: `python3 tools/waterfall.py --check`
Expected: five `ok` lines, exit 0.

- [ ] **Step 4: Verify a real render**

Run:
```bash
python3 tools/waterfall.py --minutes 2 --out /tmp/bn.wav && \
  ffprobe -v error -show_entries stream=channels,sample_rate,duration -of csv=p=0 /tmp/bn.wav
```
Expected: `2,44100,120.000000`-equivalent output (2 channels, 44100 Hz, 120 s), file ≈ 21 MB.

- [ ] **Step 5: Commit**

```bash
git add tools/waterfall.py README.md && git commit -m "feat: stdlib-only WAV generator for the same voice"
```

---

### Task 3: Browser player, served by Pages

**Files:**
- Create: `docs/waterfall.mjs` (the voice, as an ES module)
- Create: `docs/noise-worklet.mjs` (an `AudioWorkletProcessor` that pulls from it)
- Create: `docs/index.html`
- Create: `tools/check_voice.mjs` (Node conformance runner)
- Modify: `README.md`

**Interfaces:**
- Consumes: `voice.json` (fetched at runtime by the page; read from disk by Node).
- Produces: `docs/waterfall.mjs` exporting `createSynth(voice, seed)` returning `{ fill(Float32Array interleavedStereo) }`; the page at `https://bpbenpatterson.github.io/brown-noise/`.

- [ ] **Step 1: Write the failing conformance check**

Run: `node tools/check_voice.mjs`
Expected: FAIL — cannot find module `../docs/waterfall.mjs`.

- [ ] **Step 2: Implement `docs/waterfall.mjs` and make the check pass**

Same formula order as Kotlin: white → leaky → drive → sub shelf → two-pole tilt → DC blocker → swell → soft clip → gain. `check_voice.mjs` renders 20 s at seed 1 and applies the same five metrics and tolerances as Task 2, printing the same table shape.

Run: `node tools/check_voice.mjs`
Expected: five `ok` lines, exit 0.

- [ ] **Step 3: Build the page and worklet**

`index.html`: dark page, one large Start/Stop button, a "Earbuds / Speakers" toggle (speakers multiplies by `speakerGain`), a volume slider, a sleep timer (Off/30/60/90 min), and a status line. The worklet receives `{voice, gain, playing}` via `port.postMessage`. Start only from the button's click handler; reflect `audioContext.state` in the status line so the UI never claims to play while suspended.

- [ ] **Step 4: Verify the page in a real browser**

```bash
cd docs && python3 -m http.server 8765 &
chromium --headless --disable-gpu --no-sandbox --virtual-time-budget=5000 \
  --dump-dom http://localhost:8765/ | grep -E "Start|Speakers"
chromium --headless --disable-gpu --no-sandbox --screenshot=/tmp/bn-page.png \
  --window-size=900,1200 http://localhost:8765/
```
Expected: the DOM contains the button and the speaker toggle; the screenshot shows the page (look at it). Audio itself cannot be heard headlessly — the DSP proof is `check_voice.mjs`, and the human partner does the listening check.

- [ ] **Step 5: Enable Pages and verify the live URL**

```bash
gh api -X POST repos/bpbenpatterson/brown-noise/pages \
  -f 'source[branch]=main' -f 'source[path]=/docs'
sleep 45 && curl -s -o /dev/null -w "%{http_code}\n" https://bpbenpatterson.github.io/brown-noise/
```
Expected: `201` from the API (or an existing-Pages message), then `200` from the URL.

- [ ] **Step 6: Commit and push**

```bash
git add docs tools README.md && git commit -m "feat: browser player and Pages site for the same voice"
git push origin main
```
