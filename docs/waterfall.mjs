// The waterfall voice, as an ES module shared by the browser player and the
// Node conformance check. Same per-sample path as NoiseSynth.kt:
// white -> leaky -> drive -> sub shelf -> two-pole tilt -> DC blocker ->
// swell -> soft clip -> gain.

/**
 * @param {object} voice  the "voice" object from voice.json
 * @param {number} seed
 * @returns {{ fill(out: Float32Array): void }}
 */
export function createSynth(voice, seed = 1) {
  const rate = voice.sampleRate;
  const dt = 1 / rate;
  const leakIncrement = voice.leakIncrement;
  const leakDecay = voice.leakDecay;
  const drive = voice.drive;
  const subGain = voice.subGain;
  const subCoefficient = 1 - Math.exp((-2 * Math.PI * voice.subCutoffHz) / rate);
  const tilt = 1 - Math.exp((-2 * Math.PI * voice.tiltHz) / rate);
  const swellRadians = 2 * Math.PI * voice.swellRateHz;
  const swellDepth = voice.swellDepth;
  const gain = voice.gain;

  // xorshift32: identical output on every platform, unlike each runtime's RNG.
  let state = (seed | 0) || 0x9e3779b9;
  const white = () => {
    state ^= state << 13;
    state ^= state >>> 17;
    state ^= state << 5;
    state |= 0;
    return ((state >>> 0) / 4294967296) * 2 - 1;
  };

  const leaky = new Float64Array(2);
  const sub = new Float64Array(2);
  const lp1 = new Float64Array(2);
  const lp2 = new Float64Array(2);
  const dcIn = new Float64Array(2);
  const dcOut = new Float64Array(2);
  let time = 0;

  return {
    fill(out) {
      let index = 0;
      const frames = out.length >> 1;
      for (let frame = 0; frame < frames; frame++) {
        time += dt;
        const swell = 1 + swellDepth * Math.sin(swellRadians * time);
        for (let channel = 0; channel < 2; channel++) {
          leaky[channel] = (leaky[channel] + leakIncrement * white()) / leakDecay;
          let body = leaky[channel] * drive;

          sub[channel] += (body - sub[channel]) * subCoefficient;
          body += sub[channel] * subGain;

          lp1[channel] += (body - lp1[channel]) * tilt;
          lp2[channel] += (lp1[channel] - lp2[channel]) * tilt;

          let value = lp2[channel] - dcIn[channel] + 0.995 * dcOut[channel];
          dcIn[channel] = lp2[channel];
          dcOut[channel] = value;

          value *= swell;
          out[index++] = (value / (1 + Math.abs(value))) * gain;
        }
      }
    },
  };
}
