// Exercises the worklet's own wiring without a browser, by stubbing the two
// globals an AudioWorkletGlobalScope provides.
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";

const here = dirname(fileURLToPath(import.meta.url));
const spec = JSON.parse(readFileSync(join(here, "..", "docs", "voice.json"), "utf8"));

let registered = null;
globalThis.sampleRate = spec.voice.sampleRate;
globalThis.AudioWorkletProcessor = class {
  constructor() {
    this.port = { postMessage() {}, onmessage: null };
  }
};
globalThis.registerProcessor = (name, processor) => {
  registered = { name, processor };
};

await import("../docs/noise-worklet.mjs");

if (!registered || registered.name !== "waterfall") {
  console.error("worklet did not register as 'waterfall'");
  process.exit(1);
}

const processor = new registered.processor({
  processorOptions: { voice: spec.voice, gain: spec.voice.speakerGain },
});

const frames = 128;
let peak = 0;
let energy = 0;
let count = 0;
for (let block = 0; block < 400; block++) {
  const left = new Float32Array(frames);
  const right = new Float32Array(frames);
  processor.process([], [[left, right]]);
  for (let i = 0; i < frames; i++) {
    peak = Math.max(peak, Math.abs(left[i]), Math.abs(right[i]));
    energy += left[i] * left[i];
    count++;
  }
}

const rms = Math.sqrt(energy / count);
const dbfs = 20 * Math.log10((rms * 32767) / 32767);
const expected = spec.reference.rmsDbfs + 20 * Math.log10(spec.voice.speakerGain);
const ok = Math.abs(dbfs - expected) < 0.5 && peak < 1.0;

console.log(`worklet registered=${registered.name} frames=${count} rmsDbfs=${dbfs.toFixed(2)} expected≈${expected.toFixed(2)} peak=${peak.toFixed(3)}`);
console.log(ok ? "worklet output matches the voice at speaker gain" : "worklet output does not match");
process.exit(ok ? 0 : 1);
