# Brown Noise — design

2026-12-04

## Intent

A one-button Android app that plays brown noise and, crucially, **keeps
playing with the screen off**, so it can be used to fall asleep. Tap once
to start, tap once to stop, nothing else.

## Goals

- One tap starts noise; one tap stops it. Nothing to configure.
- Audio survives screen lock, app switch, and Doze.
- The button tells the truth: it reads "Start" or "Stop" and never lies
  about what the audio engine is doing.
- While playing, an ongoing notification shows "Brown noise playing" with
  a Stop action.
- Stops when something else takes the audio, such as an incoming call or
  another app starting playback.
- Sounds like a huge waterfall: deep, wide, dark-topped, and slow-moving,
  rather than a loud static hiss.
- Runs on the connected phone (the connected test phone, Android 13, API
  33), and on any Android 8.0+ (API 26) device.

## Non-goals

- Sleep timer, fade in/out, in-app volume slider, other noise colors
  (pink/white/rain), multiple presets, settings screen, widget.
- Play Store release. Distribution is `adb install` to the connected phone.
- Auto-start on boot, resume after reboot.

## Anti-goals

- Audio that dies when the screen locks (the whole point).
- Audio still playing after the user taps Stop.
- A process that keeps a wakelock or an audio track alive after playback
  ends, or after the user clears the notification.

## Constraints

- Toolchain on the machine: JDK 21, Gradle 9.7.1, Android SDK at
  `$HOME/.local/opt/android-sdk` with platforms 34/35 and
  build-tools 34/35. No Kotlin/Gradle caches yet, so build #1 is slow.
- Device reachable over adb, so no emulator is needed for testing.
- New, empty project directory: `/mnt/data/projects/brown_noise`.

## Approaches

**A. Stream noise into `AudioTrack` from a foreground service — chosen.**
A tight loop synthesises samples and writes them to a streaming
`AudioTrack`. No audio assets, instant start/stop with no loop seam,
~150 lines of DSP-free code, exact control over the spectrum, and the
foreground service is what makes screen-off playback legal.

**B. Ship a pre-rendered seamless loop as an OGG and play it with
`MediaPlayer.setLooping(true)`.** Less code, but the loop point is audible
unless it is long or crossfaded, it adds a multi-MB asset, and loop
restarts can click. Nothing about it is better here.

**C. Web Audio in a WebView.** Not a real option: needs a WebView kept
alive, worse battery, and cannot hold a proper foreground audio service.

UI: plain Android views (no Compose, no AppCompat, no third-party
libraries at all) — one screen with one large button. Compose would add
dependencies and build time to draw a single button. This is my call; say
so now if you want Compose.

Gradle/AGP versions get pinned to a working pair with a wrapper, so the
build is reproducible rather than dependent on the system Gradle.

## Design

- **Kotlin, single module, no dependencies.** `minSdk 26`, `targetSdk 35`,
  compile against SDK 35 (installed). Kotlin stdlib only; the UI uses
  framework views and `android:Theme.Material` on a dark background.
- **`MainActivity`** — one full-screen dark screen with a single very large
  round button and a small status line. Label reads "Start" when stopped,
  "Stop" when playing. First tap on Android 13+ requests
  `POST_NOTIFICATIONS` and starts playback regardless of the answer (a
  foreground service still runs without the notification being visible).
  State comes from an in-process singleton, so the button and the service
  cannot disagree.
- **`NoiseService`** — foreground service with
  `foregroundServiceType="mediaPlayback"` plus the matching manifest
  permissions (`FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`).
  `START_STICKY`, `stopWithTask=false` so swiping the app away does not
  silently kill the night's noise.
- **Audio path** — `AudioTrack` in `MODE_STREAM` on the `STREAM_MUSIC`
  usage, 44.1 kHz, **stereo**, 16-bit PCM, buffer of `max(minBufferSize,
  8192 frames)` ×2 so a Doze stall cannot underrun. A dedicated
  priority-boosted thread generates and blocks on writes; it exits on stop.
- **Noise algorithm — the waterfall voice.** Two independent noise streams,
  one per ear, each a leaky integrator over uniform white noise
  (`b = (b + 0.02 * white) / 1.02`, the −6 dB/octave brown slope) with a
  110 Hz low shelf adding weight below the body, then a two-pole low-pass at
  1.2 kHz that kills the hiss (a waterfall's top end is dark, not airy),
  then a DC blocker and a soft clip. A 0.05 Hz swell at ±12% moves the
  level slowly, so it breathes like water instead of roaring flat. Measured:
  **−27 dBFS RMS**, peak under 4 k, left/right correlation ≈ 0.
- **Level** — deliberately quiet: this is sleep audio on headphones. The
  first voice shipped at −12 dBFS and was uncomfortably loud; −18 dBFS was
  still too loud with the phone at *minimum* media volume, and the phone
  cannot go lower, so the master gain is now −27 dBFS. Chosen by ear on the
  connected phone; the phone's media keys remain the volume control.
- **Level follows the output** — the same digital level is comfortable in
  earbuds but inaudible on a nightstand, so the service watches the audio
  route: 1.0x for anything but the built-in speaker, and +10 dB (3.16x) on
  the built-in speaker, updated while playing if the route changes.
- **Notification** — low-importance, ongoing, silent channel. Shows
  "Brown noise playing" with a Stop action; tapping the body opens the
  activity. Stop from the notification stops audio, the service, and the
  button state in one path — the same code path as the button.
- **Lifecycle** — start and stop are single idempotent actions
  (`ACTION_START` / `ACTION_STOP`). Pressing the button while starting is
  harmless. Activity `onDestroy` never stops audio; only an explicit stop
  does.
- **Audio focus** — playback takes `AUDIOFOCUS_GAIN` on the media stream
  and stops (not pauses) on `AUDIOFOCUS_LOSS` or `LOSS_TRANSIENT`, so a
  call or another player ends the noise and the button honestly reads
  "Start". Focus is abandoned on stop.
- **Icon** — simple adaptive icon drawn as a vector (soft brown waveform on
  dark), no image assets.

## Verification

1. `./gradlew assembleDebug` succeeds.
2. `adb install -r` succeeds on the connected test phone.
3. Launch, tap Start: audio audible, button reads Stop, notification
   appears.
4. Lock the screen for 60 s: audio still playing (`adb shell dumpsys
   audio_flinger | grep -i track`, plus ears).
5. Stop from the notification, and stop from the button: audio ends,
   notification clears, button returns to Start.
6. No stray audio thread or service after stop (`dumpsys activity
   services` shows no `NoiseService`).

## Left to the builder

- Exact button size, corner radius, colours, type sizes, notification
  wording, and icon artwork.
- The scaling constant for loudness, tuned by ear.
- Whether the status line says anything beyond Start/Stop.
