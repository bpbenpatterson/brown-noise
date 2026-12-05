# Brown Noise App Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A one-button Android app that plays brown noise and keeps playing with the screen off.

**Architecture:** One `Activity` drives one foreground `Service`. The service streams PCM into an `AudioTrack` from a dedicated thread, synthesising brown noise sample-by-sample; no audio files. An in-process `Playback` singleton is the single source of truth for the button label.

**Tech Stack:** Kotlin, framework-only Android views (no AndroidX, no Compose), AGP 8.13.2, Gradle 8.14.3 wrapper, JDK 21, JUnit 4 for unit tests.

**Spec:** `docs/superpowers/specs/2026-12-04-brown-noise-app-design.md`

## Global Constraints

- Application id and Kotlin package: `com.brownnoise`. Namespace: `com.brownnoise`.
- `minSdk 26`, `targetSdk 35`, `compileSdk 35`, build-tools `35.0.1`.
- Toolchain, verified working on this machine: AGP `8.13.2`, Kotlin `2.2.20`, Gradle wrapper `8.14.3`, JDK 21.
- **Export `JAVA_HOME` in every shell that runs Gradle:** `export JAVA_HOME=$HOME/.local/opt/jdk-21.0.13.1+2`. The `java` on `PATH` is a JRE with no `javac`; without this Gradle fails on `javaCompiler`.
- `local.properties` contains `sdk.dir=$HOME/.local/opt/android-sdk` and is gitignored.
- Java/Kotlin target `17` (`JavaVersion.VERSION_17`, `JvmTarget.JVM_17`). Do **not** use a toolchain block; it looks for a JDK 17 that is not installed.
- No runtime third-party dependencies. No AndroidX, no Compose, no coroutines. The only dependency in the whole project is `testImplementation("junit:junit:4.13.2")`.
- Every Gradle command is `./gradlew` from the project root: `/mnt/data/projects/brown_noise`.
- One adb device is attached (the test device, Android 13 / API 33). No emulator.
- Every task ends with a git commit.

## Review Focus

1. **Locking the screen immediately after tapping Start.** The audio must already be running before the screen goes off; if `AudioTrack.play()` and the write loop are started lazily or the service is not foregrounded first, the night is silent. Task 5 and Task 6.
2. **State divergence.** The button, the notification, and the audio thread can disagree (button says Stop while silent, or noise playing with no way to stop it). One `Playback` singleton, one stop path. Task 3.
3. **Rapid repeated taps.** Start/stop/start in under a second must not leak an `AudioTrack`, spawn a second generator thread, or crash on a released track. Task 3 and Task 6.
4. **Notification permission denied, or notifications turned off system-wide.** Playback must still work and must still be stoppable from the app. Task 5.
5. **An incoming call or another app taking audio focus.** The noise must not keep playing deafeningly through a call. Task 6.

---

### Task 1: Scaffold that builds, installs, and launches

**Files:**
- Create: `.gitignore`, `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `local.properties`
- Create: `gradle/wrapper/*`, `gradlew`, `gradlew.bat` (generated)
- Create: `app/build.gradle.kts`
- Create: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/res/values/strings.xml`, `colors.xml`, `themes.xml`
- Create: `app/src/main/res/layout/activity_main.xml`
- Create: `app/src/main/res/drawable/bg_toggle.xml`
- Create: `app/src/main/java/com/brownnoise/MainActivity.kt`
- Test: none (verification is the build plus a screenshot)

**Interfaces:**
- Consumes: nothing.
- Produces: `R.layout.activity_main` containing `TextView` with id `status` and `Button` with id `toggle`; theme `@style/Theme.BrownNoise`; strings `app_name`, `status_stopped`, `action_start`.

- [ ] **Step 1: Initialise the repo and generate the wrapper**

```bash
cd /mnt/data/projects/brown_noise
git init
printf 'rootProject.name = "brown-noise"\n' > settings.gradle.kts
export JAVA_HOME=$HOME/.local/opt/jdk-21.0.13.1+2
gradle wrapper --gradle-version 8.14.3
```
Expected: `BUILD SUCCESSFUL`, and `gradle/wrapper/gradle-wrapper.properties` contains `distributionUrl=https\://services.gradle.org/distributions/gradle-8.14.3-bin.zip`.

- [ ] **Step 2: Write the build files**

`settings.gradle.kts` — `pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }`, `dependencyResolutionManagement { repositories { google(); mavenCentral() } }`, then `rootProject.name = "brown-noise"` and `include(":app")`. Repository blocks are mandatory: without `google()` the Android plugin does not resolve.

Root `build.gradle.kts`:
```kotlin
plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
}
```

`app/build.gradle.kts`: the two plugins (no versions), `namespace = "com.brownnoise"`, `compileSdk = 35`, `defaultConfig` with `applicationId = "com.brownnoise"`, `minSdk = 26`, `targetSdk = 35`, `versionCode = 1`, `versionName = "1.0"`; `compileOptions` at `JavaVersion.VERSION_17`; `kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }`; the single `testImplementation("junit:junit:4.13.2")` dependency. No `buildFeatures` flags, no `androidx` test runner.

`gradle.properties`: `org.gradle.jvmargs=-Xmx2g`, `android.useAndroidX=false`.

`local.properties`: `sdk.dir=$HOME/.local/opt/android-sdk`.

`.gitignore`: `.gradle/`, `build/`, `app/build/`, `local.properties`, `.idea/`, `*.iml`, `captures/`.

- [ ] **Step 3: Write the manifest, theme, strings, colours, layout, and a placeholder activity**

Manifest: no `<uses-permission>` yet; `<application android:label="@string/app_name" android:theme="@style/Theme.BrownNoise">` with one activity `com.brownnoise.MainActivity`, `android:exported="true"`, MAIN/LAUNCHER intent filter.

`themes.xml`: `<style name="Theme.BrownNoise" parent="android:Theme.Material.NoActionBar">` with `android:windowBackground` = `@color/background`, `android:statusBarColor` = `@color/background`.

`colors.xml`: `background` `#12100E`, `button_on` `#C08A5E`, `button_off` `#3A322B`, `text_primary` `#EDE6E0`.

`strings.xml`: `app_name` "Brown Noise", `status_stopped` "Stopped", `status_playing` "Playing", `action_start` "Start", `action_stop` "Stop".

`activity_main.xml`: `FrameLayout` root (`@color/background`) → vertical `LinearLayout` centred with `TextView` id `status` (text `@string/status_stopped`, 18sp, `@color/text_primary`) and `Button` id `toggle` with `android:background="@drawable/bg_toggle"`, `layout_width/height` `220dp`, text `@string/action_start`, 28sp.

`bg_toggle.xml`: `<shape android:shape="oval">` with `<solid android:color="@color/button_on"/>`.

`MainActivity.kt`: `AppCompatActivity`-free — `class MainActivity : Activity()`, `onCreate` calls `setContentView(R.layout.activity_main)` only.

- [ ] **Step 4: Build, install, and launch**

```bash
export JAVA_HOME=$HOME/.local/opt/jdk-21.0.13.1+2
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.brownnoise/com.brownnoise.MainActivity
adb exec-out screencap -p > /tmp/brown-noise-task1.png
```
Expected: `BUILD SUCCESSFUL`; `Success`; `Starting: Intent`; the screenshot shows the dark screen with a brown circular "Start" button and the word "Stopped" above it. Look at the PNG.

- [ ] **Step 5: Commit**

```bash
git add -A
git commit -m "chore: scaffold one-screen Android app that builds and launches"
```

---

### Task 2: The waterfall voice, unit tested

**Files:**
- Create: `app/src/main/java/com/brownnoise/NoiseSynth.kt`
- Test: `app/src/test/java/com/brownnoise/NoiseSynthTest.kt`

**Interfaces:**
- Consumes: nothing (pure Kotlin, no `android.*` imports — it must run in a plain JVM unit test).
- Produces: `class NoiseSynth(seed: Long = 1) { fun fill(out: ShortArray) }`, writing **interleaved stereo** frames (`L, R, L, R, …`) and filling every element of `out`.

The voice was chosen by ear in a three-way audition (A deep still / B breathing / C big sub) on the connected phone. **C won.** Do not re-open the choice; do not add preset plumbing.

- [ ] **Step 1: Write the failing tests**

Eight tests in `NoiseSynthTest.kt`, each using `NoiseSynth(seed = 1)`, discarding 5 s of warm-up frames, then measuring 20 s. Bounds below are measured on this exact voice — the margins are wide, so do not widen them.

```kotlin
@Test fun `level is a quiet sleep level, not a loud roar`() {
    // measured -18.0 dBFS RMS (4092..4143 across seeds)
    assertTrue(dbfs in -19.0..-16.5)
}

@Test fun `peaks stay well below the rails`() {
    assertTrue(peak < 12_000.0)   // measured 9406..9868
}

@Test fun `stereo channels are decorrelated, so it is wide not mono`() {
    assertTrue(abs(correlation) < 0.2)   // measured |r| = 0.0075..0.015
}

@Test fun `top end is dark, almost nothing above 8 kHz`() {
    assertTrue(highBandShare < 0.01)     // measured 0.00086: 11x margin
}

@Test fun `weight sits low, more energy under 200 Hz than above 2 kHz`() {
    assertTrue(bandRms(200.0) > highBandRms(2_000.0) * 3)   // measured ratio 7.7
}

@Test fun `signal is centred with no DC offset`() {
    assertEquals(0.0, mean, 200.0)
}

@Test fun `same seed produces the same samples`() {
    assertArrayEquals(NoiseSynth(seed = 7).fillOf(5_000), NoiseSynth(seed = 7).fillOf(5_000))
}

@Test fun `fill writes every element and never rails`() {
    // Short.MIN_VALUE is the untouched marker; the synth clamps to -32767..32767
    val buffer = ShortArray(1_000) { Short.MIN_VALUE }
    NoiseSynth(seed = 3).fill(buffer)
    assertTrue(buffer.none { it == Short.MIN_VALUE })
}
```

Helpers in the test file: `left()`/`right()` (de-interleave), `rms`, `mean`, `correlation`, `bandRms(cutoff)` (one-pole low-pass), `highBandRms(cutoff)` (one-pole high-pass, `a = 1/(1 + 2*PI*cutoff/44100)`), `highBandShare` = high-band energy / total energy.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `./gradlew testDebugUnitTest --tests 'com.brownnoise.NoiseSynthTest'`
Expected: FAIL — `Unresolved reference 'NoiseSynth'`.

- [ ] **Step 3: Implement the voice**

One class, constants fixed, no parameters beyond the seed:

- Per sample, per channel: white noise → `leaky = (leaky + 0.02*white)/1.02` → `body = leaky * 7.0`.
- Low shelf: `sub += (body - sub) * (1 - exp(-2*PI*110/44100))`, then `body += sub * 1.2`.
- Two-pole low-pass at 1.2 kHz, coefficient `1 - exp(-2*PI*1200/44100)`, applied twice.
- DC blocker `y = x - prevIn + 0.995*prevOut`.
- Slow swell shared by both channels: `1 + 0.12*sin(2*PI*0.05*t)`.
- Soft clip `y/(1+|y|)`, then `* 0.42`, then clamp to `-32767..32767`.

`out` is interleaved: the loop advances two elements per frame and each channel keeps its own filter state.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `./gradlew testDebugUnitTest --tests 'com.brownnoise.NoiseSynthTest'`
Expected: `BUILD SUCCESSFUL`, 8 tests passed.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/brownnoise/NoiseSynth.kt app/src/test/java/com/brownnoise/NoiseSynthTest.kt
git commit -m "feat: waterfall voice - deep, dark-topped, wide and quiet"
```


### Task 3: Playback state and the streaming service

**Files:**
- Create: `app/src/main/java/com/brownnoise/Playback.kt`
- Create: `app/src/main/java/com/brownnoise/NoiseService.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Test: none (verified on device via adb; the DSP is already covered by Task 2)

**Interfaces:**
- Consumes: `NoiseSynth()` from Task 2 (`fill(ShortArray)` of interleaved stereo).
- Produces:
  ```kotlin
  object Playback {
      @Volatile val isPlaying: Boolean
      fun addListener(listener: (Boolean) -> Unit)
      fun removeListener(listener: (Boolean) -> Unit)
      fun setPlaying(playing: Boolean)   // called only by NoiseService
  }

  class NoiseService : Service() {
      companion object {
          const val ACTION_START: String = "com.brownnoise.action.START"
          const val ACTION_STOP: String = "com.brownnoise.action.STOP"
          fun start(context: Context)   // startForegroundService + ACTION_START
          fun stop(context: Context)    // startService + ACTION_STOP
      }
  }
  ```

- [ ] **Step 1: Write `Playback.kt`**

An `object` holding a `@Volatile private var playing`, a copy-on-write `CopyOnWriteArrayList<(Boolean) -> Unit>`. `isPlaying` returns `playing`. `setPlaying` stores and notifies a snapshot of the list. Listeners never throw into the audio thread — wrap each call in `runCatching`.

- [ ] **Step 2: Write `NoiseService.kt`**

`onStartCommand` switches on `intent?.action`: `ACTION_START` → `startPlayback()`, then `return START_STICKY`; `ACTION_STOP` → `stopPlayback(); stopSelf(); return START_NOT_STICKY`; anything else (including a null intent after a system restart) → `startPlayback()` and `START_STICKY`, so a restarted service resumes the noise rather than sitting silent.

`startPlayback()` is idempotent: return early if a generator thread already exists. Otherwise promote to foreground *first*, then create the track, then start the thread:
- `val synth = NoiseSynth()`; `AudioTrack` via `AudioTrack.Builder()`, `AudioAttributes` `USAGE_MEDIA` / `CONTENT_TYPE_SONIFICATION`, `AudioFormat` PCM 16-bit **stereo** at 44100 Hz, `MODE_STREAM`, `bufferSizeInBytes = maxOf(AudioTrack.getMinBufferSize(44100, CHANNEL_OUT_STEREO, ENCODING_PCM_16BIT) * 2, 32768)`. Call `track.play()`, then `Playback.setPlaying(true)`.
- Generator thread named `brown-noise`, `Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)`, loop `while (running) { synth.fill(buffer); if (track.write(buffer, 0, buffer.size) < 0) break }` with `buffer = ShortArray(4096)` (2048 stereo frames).

`stopPlayback()` is idempotent and safe when never started: clear `running`, `thread?.join(2000)`, `thread = null`, `track?.let { it.pause(); it.flush(); it.stop(); it.release() }`, `track = null`, `Playback.setPlaying(false)`. `stopPlayback()` must be reachable from `onDestroy` too, and `onDestroy` must call it — a killed service must never leave audio running.

In this task `startPlayback()` calls `startForeground(NOTIFICATION_ID, buildNotification())` where `buildNotification()` is a stub returning a `Notification.Builder(this, CHANNEL_ID)` with a placeholder channel created in `onCreate` (`IMPORTANCE_LOW`). Task 5 fills in the real content and the stop action; do not add `POST_NOTIFICATIONS` handling yet.

Manifest: `<service android:name=".NoiseService" android:exported="false" android:foregroundServiceType="mediaPlayback" android:stopWithTask="false" />`, and permissions `android.permission.FOREGROUND_SERVICE` and `android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK`.

- [ ] **Step 3: Build and install**

```bash
export JAVA_HOME=$HOME/.local/opt/jdk-21.0.13.1+2
./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
```
Expected: `BUILD SUCCESSFUL`, `Success`.

- [ ] **Step 4: Start the service from adb and verify audio is really running**

```bash
adb shell am start-foreground-service -n com.brownnoise/.NoiseService -a com.brownnoise.action.START
sleep 3
adb shell dumpsys activity services com.brownnoise | grep -E "NoiseService|isForeground"
adb shell dumpsys audio | sed -n '/players:/,/^$/p' | grep -i -A3 brownnoise
```
Expected: the service appears with `isForeground=true`, and the players section lists a `com.brownnoise` player in the `started`/`active` state with a non-zero sample rate. Listen to the phone: audible steady rumble, no clicks.

- [ ] **Step 5: Stop it and verify silence and no leftovers**

```bash
adb shell am start-service -n com.brownnoise/.NoiseService -a com.brownnoise.action.STOP
sleep 2
adb shell dumpsys activity services com.brownnoise | grep -c NoiseService
adb shell dumpsys audio | sed -n '/players:/,/^$/p' | grep -ci brownnoise
```
Expected: `0` and `0`, audio stopped. Then start and stop three times in a row (three `ACTION_START`/`ACTION_STOP` pairs, 300 ms apart) and confirm the counts stay `0`/`0` and `adb logcat -d | grep -i "fatal exception\|AudioTrack.*error"` is empty.

- [ ] **Step 6: Commit**

```bash
git add -A
git commit -m "feat: foreground service streams brown noise into AudioTrack"
```

---

### Task 4: The toggle button

**Files:**
- Modify: `app/src/main/java/com/brownnoise/MainActivity.kt`
- Create: `app/src/main/res/drawable/bg_toggle_off.xml`
- Test: none (on-device verification)

**Interfaces:**
- Consumes: `Playback.isPlaying`, `Playback.addListener`, `Playback.removeListener` (Task 3); `NoiseService.start(Context)`, `NoiseService.stop(Context)` (Task 3).
- Produces: nothing other tasks use.

- [ ] **Step 1: Wire the button**

In `MainActivity`: fields `statusText: TextView`, `toggle: Button`. `onCreate` finds both by id and sets `toggle.setOnClickListener { if (Playback.isPlaying) NoiseService.stop(this) else NoiseService.start(this) }`. `onStart` calls `Playback.addListener(::render)`; `onStop` calls `Playback.removeListener(::render)` and, guardedly, `toggle.setOnClickListener(null)` — no, keep the listener and just drop the state listener.

`render(playing: Boolean)` sets `statusText.text` to `R.string.status_playing`/`R.string.status_stopped`, `toggle.text` to `R.string.action_stop`/`R.string.action_start`, and swaps the button background between `@drawable/bg_toggle` (brown) and `@drawable/bg_toggle_off` (same shape, `<solid android:color="@color/button_off"/>`). Call `render(Playback.isPlaying)` at the end of `onStart` too, so a rotation or a return from background shows the truth.

All view work happens on the main thread: `Playback.setPlaying` posts listener calls with `Handler(Looper.getMainLooper()).post`, so a stop triggered from the audio thread or from the notification cannot touch views off-thread.

- [ ] **Step 2: Build, install, and drive it by hand**

```bash
export JAVA_HOME=$HOME/.local/opt/jdk-21.0.13.1+2
./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.brownnoise/com.brownnoise.MainActivity
adb shell input tap 540 1200   # button centre on a 1080x2400 screen
sleep 2 && adb exec-out screencap -p > /tmp/brown-noise-playing.png
```
Expected: audio starts; screenshot shows the grey button now reading "Stop" and the status line reading "Playing". Tap again: audio stops, screenshot reads "Start"/"Stopped". If the tap misses, compute the centre from `adb shell wm size` and the screenshot.

- [ ] **Step 3: Verify the state survives backgrounding**

```bash
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell dumpsys audio | sed -n '/players:/,/^$/p' | grep -ci brownnoise
adb shell am start -n com.brownnoise/com.brownnoise.MainActivity
adb exec-out screencap -p > /tmp/brown-noise-return.png
```
Expected: `1` while backgrounded (still playing), and the reopened app shows "Stop"/"Playing" — not a stale "Start".

- [ ] **Step 4: Commit**

```bash
git add -A
git commit -m "feat: single toggle button drives the noise service"
```

---

### Task 5: Notification with a working Stop action and permission handling

**Files:**
- Modify: `app/src/main/java/com/brownnoise/NoiseService.kt`
- Modify: `app/src/main/java/com/brownnoise/MainActivity.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/res/drawable/ic_stat_noise.xml`
- Modify: `app/src/main/res/values/strings.xml`
- Test: none (on-device verification)

**Interfaces:**
- Consumes: `NoiseService.ACTION_STOP`, `NoiseService.stop(Context)`.
- Produces: notification channel id `brown_noise_playback`, notification id `1`; strings `notification_channel_name`, `notification_title`, `notification_stop`.

- [ ] **Step 1: Build the real notification**

In `NoiseService`: channel `brown_noise_playback`, name `@string/notification_channel_name`, `IMPORTANCE_LOW`, `setSound(null, null)`, `enableVibration(false)`. `buildNotification()` returns a `Notification.Builder(this, CHANNEL_ID)` with `setSmallIcon(R.drawable.ic_stat_noise)`, `setContentTitle(R.string.notification_title)`, `setOngoing(true)`, `setSilent(true)`, `setCategory(Notification.CATEGORY_TRANSPORT)`; `setContentIntent` = `PendingIntent.getActivity(..., FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT)` opening `MainActivity`; `addAction` with `R.string.notification_stop` and a `PendingIntent.getService(..., ACTION_STOP, FLAG_IMMUTABLE or FLAG_UPDATE_CURRENT)`.

The stop action must route through the **same** `ACTION_STOP` path as the button — no separate teardown code.

`ic_stat_noise.xml`: 24dp vector, three vertical white rounded bars of and heights 8/16/11dp, `fillColor="#FFFFFFFF"`, `tint="@android:color/white"` unnecessary.

Manifest: add `android.permission.POST_NOTIFICATIONS`.

- [ ] **Step 2: Ask for notification permission on first tap**

In `MainActivity`, before `NoiseService.start(this)`, if `Build.VERSION.SDK_INT >= 33` and `checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED`, call `requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)`. Start playback regardless of the answer: a foreground service runs without a visible notification, and the button remains the stop control.

- [ ] **Step 3: Build, install, and verify both stop paths**

```bash
export JAVA_HOME=$HOME/.local/opt/jdk-21.0.13.1+2
./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm revoke com.brownnoise android.permission.POST_NOTIFICATIONS
adb shell am start -n com.brownnoise/com.brownnoise.MainActivity
```
Expected: tapping Start shows the system permission prompt. Grant it, noise plays, and `adb shell dumpsys notification --noredact | grep -A2 brownnoise` shows the ongoing notification with title "Brown noise playing" and a "Stop" action. Expand the shade with `adb shell cmd statusbar expand-notifications`, screenshot it, then tap the Stop action (`adb shell input tap` at the action's coordinates from the screenshot); confirm audio stops and `dumpsys audio` count returns to `0`.

Then re-run with permission **denied** (`adb shell pm revoke`, tap Start, dismiss the prompt): noise must still play, the button must still read "Stop", and tapping the button must still stop it.

- [ ] **Step 4: Commit**

```bash
git add -A
git commit -m "feat: ongoing notification with stop action and permission prompt"
```

---

### Task 6: Screen-off survival, audio focus, and the real icon

**Files:**
- Modify: `app/src/main/java/com/brownnoise/NoiseService.kt`
- Create: `app/src/main/res/drawable/ic_launcher_foreground.xml`
- Create: `app/src/main/res/values/ic_launcher_background.xml` (colour resource)
- Create: `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`
- Modify: `app/src/main/AndroidManifest.xml`
- Test: none (device verification is the deliverable)

**Interfaces:**
- Consumes: everything from Tasks 3–5.
- Produces: nothing other tasks use.

- [ ] **Step 1: Take audio focus, and give it back**

In `startPlayback()`, after `Playback.setPlaying(true)`, request focus with `AudioManager.requestAudioFocus(AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes).setOnAudioFocusChangeListener { change -> if (change == AUDIOFOCUS_LOSS || change == AUDIOFOCUS_LOSS_TRANSIENT) { stopPlayback(); stopSelf() } }.build())`. Release focus in `stopPlayback()`. Stopping on loss (rather than pausing) keeps the button honest: no ghost "Stop" while a call is in progress.

- [ ] **Step 2: Give it a real icon and name**

`ic_launcher_background.xml`: `<color name="ic_launcher_background">#12100E</color>`. `ic_launcher_foreground.xml`: 108dp vector, a soft brown (`#C08A5E`) three-bar waveform centred in the safe zone (66dp circle). `mipmap-anydpi-v26/ic_launcher.xml`: `<adaptive-icon>` with `android:background="@color/ic_launcher_background"` and `android:foreground="@drawable/ic_launcher_foreground"`. Manifest `<application android:icon="@mipmap/ic_launcher" android:label="@string/app_name">`.

- [ ] **Step 3: Build, install, and run the screen-off test**

```bash
export JAVA_HOME=$HOME/.local/opt/jdk-21.0.13.1+2
./gradlew assembleDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.brownnoise/com.brownnoise.MainActivity
adb shell input tap 540 1200
adb shell input keyevent KEYCODE_POWER
sleep 60
adb shell dumpsys audio | sed -n '/players:/,/^$/p' | grep -ci brownnoise
adb shell dumpsys deviceidle | grep -i "mState="
```
Expected: after 60 s with the screen off, the player count is still `1` and the app's uid still owns an active track. Listen to the phone with the screen locked: steady noise, no dropouts. Bring it back with `KEYCODE_POWER` + swipe up; the button still reads "Stop".

- [ ] **Step 4: Verify interruption and cleanup**

- Audio focus loss: with noise playing, start any other media app (or place a call with `adb shell am start -a android.intent.action.CALL -d tel:5551234567` where telephony is available). The noise must stop and the button must read "Start" when you return. If neither can be triggered on this device, log focus changes (`Log.i("NoiseService", "focus=$change")`) and confirm at minimum that focus was granted at start and abandoned at stop.
- While playing, `adb shell am force-stop com.brownnoise`: `dumpsys audio` must show no `brownnoise` player within 2 s.
- Toggle start/stop 10 times quickly with `adb shell input tap` in a loop; the app must not crash (`adb logcat -d | grep -i "FATAL EXCEPTION"` is empty) and must end in the state of the last tap.

- [ ] **Step 5: Commit**

```bash
git add -A
git commit -m "feat: audio focus handling, launcher icon, screen-off verified"
```
