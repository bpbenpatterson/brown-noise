# Brown Noise

One button. Deep, wide brown noise that keeps playing with the screen off.

<img src="docs/screenshot.png" alt="The app: a big brown Start button on a dark screen" width="260">

Written for sleeping or focusing: no timer, no colours, no settings screen.

## What it does

- Tap the big button to start; tap again to stop.
- Plays as a foreground service, so it survives screen lock, app switches and
  Doze. The notification shows "Brown noise playing" with a Stop action.
- Stops itself when another app takes audio focus, or when a call arrives.
- Silence is a low-importance channel: it never makes a sound or vibrates.

## The sound

A waterfall, not a hiss: measured at −27 dBFS RMS with peaks under −19 dBFS,
a two-pole low-pass at 1.2 kHz (about 0.09% of the energy above 8 kHz), a
low shelf at 110 Hz, a 0.05 Hz swell, and two independently generated
channels (left/right correlation ≈ 0.01, so it is genuinely stereo).

The level follows the output: −27 dBFS into earbuds, and about 10 dB more
when the audio is routed to the phone's own speaker, which needs it.

Everything is synthesised sample by sample into an `AudioTrack`; there are
no audio assets.

## The same sound on a computer

The voice is defined once, in [`docs/voice.json`](docs/voice.json), and reproduced by
three implementations that are checked against each other.

**Browser** — <https://bpbenpatterson.github.io/brown-noise/> (nothing to
install; generates forever with no loop).

**WAV, offline** — stdlib-only Python, so it runs in WSL:

```bash
python3 tools/waterfall.py --minutes 60 --out brown.wav
python3 tools/waterfall.py --minutes 60 --out brown.wav --speaker   # +15 dB for laptop speakers
python3 tools/waterfall.py --check                                  # verify against voice.json
```

A 60-minute file is about 600 MB at 44.1 kHz stereo 16-bit, and takes a couple
of minutes to render.

## Building

Requires a JDK 21 (with `javac` — a JRE will fail on `javaCompiler`), the
Android SDK with platform 35 and build-tools 35.0.1, and a device or
emulator.

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
export JAVA_HOME=/path/to/jdk-21
./gradlew testDebugUnitTest      # 8 unit tests: level, peak, width, spectrum
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The Gradle wrapper pins Gradle 8.14.3 with AGP 8.13.2 and Kotlin 2.2.20.
There are no runtime dependencies at all: no AndroidX, no Compose, no
coroutines. `junit:junit:4.13.2` is the only test dependency.

## Layout

| File | Responsibility |
|------|----------------|
| `NoiseSynth.kt` | The voice. Pure Kotlin, unit tested, no Android types. |
| `NoiseService.kt` | Foreground service: focus, `AudioTrack`, notification, teardown. |
| `Playback.kt` | The single source of truth for "is it playing". |
| `MainActivity.kt` | One button, one status line, notification permission. |

## Licence

MIT — see [LICENSE](LICENSE).
