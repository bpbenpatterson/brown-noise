// Conformance check for the browser implementation: render 20 s and compare
// the same five metrics the Kotlin and Python implementations are held to.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { createSynth } from "../docs/waterfall.mjs";

const here = dirname(fileURLToPath(import.meta.url));
const spec = JSON.parse(readFileSync(join(here, "..", "docs", "voice.json"), "utf8"));
const { voice, reference } = spec;

const rate = voice.sampleRate;
const synth = createSynth(voice, 1);
synth.fill(new Float32Array(rate * 5 * 2)); // warm-up
const block = new Float32Array(rate * 20 * 2);
synth.fill(block);

const toInt = (value) => {
  const scaled = Math.trunc(value * 32767);
  return scaled > 32767 ? 32767 : scaled < -32767 ? -32767 : scaled;
};

const left = [];
const right = [];
for (let i = 0; i < block.length; i += 2) {
  left.push(toInt(block[i]));
  right.push(toInt(block[i + 1]));
}

const mean = (values) => values.reduce((sum, v) => sum + v, 0) / values.length;
const rms = (values) => Math.sqrt(values.reduce((sum, v) => sum + v * v, 0) / values.length);
const highBandRms = (values, cutoff) => {
  const a = 1 / (1 + (2 * Math.PI * cutoff) / rate);
  let previousIn = 0;
  let previousOut = 0;
  let total = 0;
  for (const value of values) {
    const out = a * (previousOut + value - previousIn);
    previousIn = value;
    previousOut = out;
    total += out * out;
  }
  return Math.sqrt(total / values.length);
};
const lowBandRms = (values, cutoff) => {
  const a = 1 - Math.exp((-2 * Math.PI * cutoff) / rate);
  let state = 0;
  let total = 0;
  for (const value of values) {
    state += (value - state) * a;
    total += state * state;
  }
  return Math.sqrt(total / values.length);
};

const meanLeft = mean(left);
const meanRight = mean(right);
const varianceLeft = left.reduce((sum, v) => sum + (v - meanLeft) ** 2, 0) / left.length;
const varianceRight = right.reduce((sum, v) => sum + (v - meanRight) ** 2, 0) / right.length;
const covariance = left.reduce((sum, v, i) => sum + (v - meanLeft) * (right[i] - meanRight), 0) / left.length;
const level = rms(left);
const high = highBandRms(left, 8000);

const measured = {
  rmsDbfs: 20 * Math.log10(level / 32767),
  peak: left.reduce((max, v) => Math.max(max, Math.abs(v)), 0),
  stereoCorrelation: covariance / Math.sqrt(varianceLeft * varianceRight),
  highBandShare8k: (high * high) / (level * level),
  lowToHighRatio: lowBandRms(left, 200) / highBandRms(left, 2000),
};

const tolerances = {
  rmsDbfs: 0.2,
  peak: 0.1, // a maximum over one random realisation; 10% still catches a 1 dB gain error
  stereoCorrelation: 0.03,
  highBandShare8k: 0.1,
  lowToHighRatio: 0.05,
};

let failures = 0;
for (const [key, allowed] of Object.entries(tolerances)) {
  const expected = reference[key];
  const limit = key === "rmsDbfs" || key === "stereoCorrelation" ? allowed : Math.abs(expected) * allowed;
  const ok = Math.abs(measured[key] - expected) <= limit;
  if (!ok) failures++;
  console.log(
    `${key.padEnd(20)} measured=${measured[key].toFixed(6).padEnd(14)} ` +
      `reference=${expected.toFixed(6).padEnd(14)} tol=±${limit.toFixed(6).padEnd(10)} ${ok ? "ok" : "FAIL"}`,
  );
}
console.log(failures === 0 ? "voice.json reproduced" : `${failures} metric(s) drifted`);
process.exit(failures === 0 ? 0 : 1);
