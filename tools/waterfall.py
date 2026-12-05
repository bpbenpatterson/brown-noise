#!/usr/bin/env python3
"""Render the brown-noise waterfall voice to a WAV, or check that this
implementation still matches voice.json.

Pure standard library, so it runs anywhere Python 3 does — including WSL.

    python3 tools/waterfall.py --minutes 60 --out brown.wav
    python3 tools/waterfall.py --minutes 30 --out brown.wav --speaker
    python3 tools/waterfall.py --check
"""

from __future__ import annotations

import argparse
import array
import json
import math
import os
import random
import sys

VOICE_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "docs", "voice.json")
BLOCK_FRAMES = 44100  # one second per write, so a long render stays flat in memory


def load_spec():
    with open(VOICE_FILE, encoding="utf-8") as handle:
        document = json.load(handle)
    return document["voice"], document["reference"]


class Synth:
    """The same per-sample path as NoiseSynth.kt: white -> leaky -> drive ->
    sub shelf -> two-pole tilt -> DC blocker -> swell -> soft clip -> gain."""

    __slots__ = (
        "rng", "rand", "dt", "leak_increment", "leak_decay", "drive",
        "sub_gain", "sub_coefficient", "tilt", "swell_rate", "swell_depth",
        "gain", "swell_radians", "leaky", "sub", "lp1", "lp2", "dc_in", "dc_out", "time",
    )

    def __init__(self, voice: dict, seed: int = 1):
        rate = voice["sampleRate"]
        self.rng = random.Random(seed)
        self.rand = self.rng.random
        self.dt = 1.0 / rate
        self.leak_increment = voice["leakIncrement"]
        self.leak_decay = voice["leakDecay"]
        self.drive = voice["drive"]
        self.sub_gain = voice["subGain"]
        self.sub_coefficient = 1.0 - math.exp(-2 * math.pi * voice["subCutoffHz"] / rate)
        self.tilt = 1.0 - math.exp(-2 * math.pi * voice["tiltHz"] / rate)
        self.swell_rate = voice["swellRateHz"]
        self.swell_depth = voice["swellDepth"]
        self.gain = voice["gain"]
        self.swell_radians = 2 * math.pi * self.swell_rate
        self.leaky = [0.0, 0.0]
        self.sub = [0.0, 0.0]
        self.lp1 = [0.0, 0.0]
        self.lp2 = [0.0, 0.0]
        self.dc_in = [0.0, 0.0]
        self.dc_out = [0.0, 0.0]
        self.time = 0.0

    def render(self, frames: int, scale: float = 1.0) -> array.array:
        """Interleaved stereo 16-bit frames."""
        out = array.array("h", bytes(2 * frames * 2))  # frames * 2 channels * 2 bytes
        rand = self.rand
        leak_increment = self.leak_increment
        leak_decay = self.leak_decay
        drive = self.drive
        sub_gain = self.sub_gain
        sub_coefficient = self.sub_coefficient
        tilt = self.tilt
        gain = self.gain * scale
        swell_radians = self.swell_radians
        swell_depth = self.swell_depth
        dt = self.dt
        index = 0
        for _ in range(frames):
            self.time += dt
            swell = 1.0 + swell_depth * math.sin(swell_radians * self.time)
            for channel in (0, 1):
                leaky = (self.leaky[channel] + leak_increment * (rand() * 2.0 - 1.0)) / leak_decay
                self.leaky[channel] = leaky
                body = leaky * drive

                sub = self.sub[channel] + (body - self.sub[channel]) * sub_coefficient
                self.sub[channel] = sub
                body += sub * sub_gain

                lp1 = self.lp1[channel] + (body - self.lp1[channel]) * tilt
                self.lp1[channel] = lp1
                lp2 = self.lp2[channel] + (lp1 - self.lp2[channel]) * tilt
                self.lp2[channel] = lp2

                value = lp2 - self.dc_in[channel] + 0.995 * self.dc_out[channel]
                self.dc_in[channel] = lp2
                self.dc_out[channel] = value

                shaped = (value * swell) / (1.0 + abs(value * swell))
                sample = int(shaped * gain * 32767.0)
                out[index] = 32767 if sample > 32767 else (-32767 if sample < -32767 else sample)
                index += 1
        return out


def write_wav(path: str, synth: Synth, rate: int, seconds: float, scale: float) -> int:
    import wave

    total_frames = int(rate * seconds)
    written = 0
    with wave.open(path, "wb") as wav:
        wav.setnchannels(2)
        wav.setsampwidth(2)
        wav.setframerate(rate)
        while written < total_frames:
            frames = min(BLOCK_FRAMES, total_frames - written)
            wav.writeframes(synth.render(frames, scale).tobytes())
            written += frames
    return total_frames


def metrics(samples: list[float], right: list[float]) -> dict:
    count = len(samples)
    mean = sum(samples) / count
    variance = sum((value - mean) ** 2 for value in samples) / count
    rms = math.sqrt(sum(value * value for value in samples) / count)
    right_mean = sum(right) / count
    covariance = sum((samples[i] - mean) * (right[i] - right_mean) for i in range(count))
    right_variance = sum((value - right_mean) ** 2 for value in right) / count
    correlation = covariance / count / math.sqrt(variance * right_variance)

    def high_band_rms(values, cutoff):
        a = 1.0 / (1.0 + 2 * math.pi * cutoff / 44100)
        previous_in = previous_out = total = 0.0
        for value in values:
            out = a * (previous_out + value - previous_in)
            previous_in, previous_out = value, out
            total += out * out
        return math.sqrt(total / len(values))

    def low_band_rms(values, cutoff):
        a = 1.0 - math.exp(-2 * math.pi * cutoff / 44100)
        state = total = 0.0
        for value in values:
            state += (value - state) * a
            total += state * state
        return math.sqrt(total / len(values))

    high = high_band_rms(samples, 8000.0)
    return {
        "rmsDbfs": 20 * math.log10(rms / 32767.0),
        "peak": max(abs(value) for value in samples),
        "stereoCorrelation": correlation,
        "highBandShare8k": (high * high) / (rms * rms),
        "lowToHighRatio": low_band_rms(samples, 200.0) / high_band_rms(samples, 2000.0),
    }


def check(voice: dict, reference: dict) -> int:
    synth = Synth(voice, seed=1)
    synth.render(voice["sampleRate"] * 5)  # warm-up
    block = synth.render(voice["sampleRate"] * 20)
    left = [float(block[i]) for i in range(0, len(block), 2)]
    right = [float(block[i]) for i in range(1, len(block), 2)]
    measured = metrics(left, right)

    # Peak is a maximum over one random realisation, so it moves a few percent
    # between implementations even when the DSP is identical; 10% still catches
    # any real gain error (1 dB is 12%) and any clipping.
    tolerances = {
        "rmsDbfs": 0.2,
        "peak": 0.10,
        "stereoCorrelation": 0.03,
        "highBandShare8k": 0.10,
        "lowToHighRatio": 0.05,
    }
    failures = 0
    for key, allowed in tolerances.items():
        expected = reference[key]
        actual = measured[key]
        limit = allowed if key in ("rmsDbfs", "stereoCorrelation") else abs(expected) * allowed
        ok = abs(actual - expected) <= limit
        failures += 0 if ok else 1
        print(f"{key:20s} measured={actual:<14.6f} reference={expected:<14.6f} tol=±{limit:<10.6f} {'ok' if ok else 'FAIL'}")
    print("voice.json reproduced" if failures == 0 else f"{failures} metric(s) drifted")
    return 0 if failures == 0 else 1


def main(argv: list[str]) -> int:
    voice, reference = load_spec()
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--minutes", type=float, default=60.0, help="length in minutes (default 60)")
    parser.add_argument("--out", default="brown-noise.wav", help="output WAV path")
    parser.add_argument("--speaker", action="store_true", help="apply the +15 dB speaker gain")
    parser.add_argument("--seed", type=int, default=1, help="noise seed (default 1)")
    parser.add_argument("--check", action="store_true", help="verify this implementation against voice.json")
    args = parser.parse_args(argv)

    if args.check:
        return check(voice, reference)

    seconds = args.minutes * 60.0
    scale = voice["speakerGain"] if args.speaker else 1.0
    synth = Synth(voice, seed=args.seed)
    written = write_wav(args.out, synth, voice["sampleRate"], seconds, scale)
    size_mb = os.path.getsize(args.out) / (1024 * 1024)
    print(f"wrote {args.out}: {written} frames ({seconds / 60:.1f} min), {size_mb:.1f} MB, "
          f"{'speaker' if args.speaker else 'earbud'} level")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
