package com.brownnoise

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * The waterfall voice: a brown-noise body with weight below the body's
 * range, a dark top end, independent left/right streams, and a slow swell.
 *
 * Writes interleaved stereo 16-bit frames: L, R, L, R, ...
 */
class NoiseSynth(seed: Long = 1) {

    private val random = Random(seed)

    private val leaky = DoubleArray(CHANNELS)
    private val sub = DoubleArray(CHANNELS)
    private val lowPassStageOne = DoubleArray(CHANNELS)
    private val lowPassStageTwo = DoubleArray(CHANNELS)
    private val dcPreviousIn = DoubleArray(CHANNELS)
    private val dcPreviousOut = DoubleArray(CHANNELS)

    private val secondsPerSample = 1.0 / VoiceSpec.SAMPLE_RATE
    private val tiltCoefficient = 1.0 - exp(-2.0 * PI * VoiceSpec.TILT_HZ / VoiceSpec.SAMPLE_RATE)
    private val subCoefficient = 1.0 - exp(-2.0 * PI * VoiceSpec.SUB_CUTOFF_HZ / VoiceSpec.SAMPLE_RATE)

    private var time = 0.0

    /**
     * Extra gain applied on top of [GAIN], in linear units. The phone's own
     * speaker is far less efficient than earbuds, so the service raises this
     * when the audio is routed there rather than making earbud listeners
     * endure a level chosen for a loudspeaker.
     */
    @Volatile
    var outputScale: Double = 1.0

    fun fill(out: ShortArray) {
        var index = 0
        while (index + 1 < out.size) {
            time += secondsPerSample
            val swell = 1.0 + VoiceSpec.SWELL_DEPTH * sin(2.0 * PI * VoiceSpec.SWELL_RATE_HZ * time)
            for (channel in 0 until CHANNELS) {
                out[index++] = nextSample(channel, swell)
            }
        }
    }

    private fun nextSample(channel: Int, swell: Double): Short {
        // Brown body: leaky integration of white noise gives the -6 dB/octave slope.
        val white = random.nextDouble(-1.0, 1.0)
        leaky[channel] = (leaky[channel] + VoiceSpec.LEAK_INCREMENT * white) / VoiceSpec.LEAK_DECAY
        var body = leaky[channel] * VoiceSpec.DRIVE

        // Weight below the body: a low shelf around 110 Hz.
        sub[channel] += (body - sub[channel]) * subCoefficient
        body += sub[channel] * VoiceSpec.SUB_GAIN

        // Dark top: two poles at 1.2 kHz takes the hiss out.
        lowPassStageOne[channel] += (body - lowPassStageOne[channel]) * tiltCoefficient
        lowPassStageTwo[channel] += (lowPassStageOne[channel] - lowPassStageTwo[channel]) * tiltCoefficient

        var value = lowPassStageTwo[channel] - dcPreviousIn[channel] + 0.995 * dcPreviousOut[channel]
        dcPreviousIn[channel] = lowPassStageTwo[channel]
        dcPreviousOut[channel] = value

        value *= swell
        val shaped = value / (1.0 + abs(value))
        return (shaped * VoiceSpec.GAIN * outputScale * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
    }

    private companion object {
        private const val CHANNELS = 2
    }
}
