import { createSynth } from "./waterfall.mjs";

class WaterfallProcessor extends AudioWorkletProcessor {
  constructor(options) {
    super();
    const { voice, gain } = options.processorOptions;
    this.synth = createSynth(voice, 1);
    this.gain = typeof gain === "number" ? gain : 1;
    this.buffer = null;
    this.announced = false;
    this.port.onmessage = (event) => {
      if (typeof event.data.gain === "number") this.gain = event.data.gain;
    };
  }

  process(inputs, outputs) {
    const output = outputs[0];
    const left = output[0];
    const right = output[1] ?? output[0];
    const frames = left.length;

    if (!this.buffer || this.buffer.length !== frames * 2) {
      this.buffer = new Float32Array(frames * 2);
    }
    this.synth.fill(this.buffer);
    for (let i = 0; i < frames; i++) {
      left[i] = this.buffer[i * 2] * this.gain;
      right[i] = this.buffer[i * 2 + 1] * this.gain;
    }

    if (!this.announced) {
      this.announced = true;
      this.port.postMessage({ type: "running", sampleRate });
    }
    return true;
  }
}

registerProcessor("waterfall", WaterfallProcessor);
