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

    private val secondsPerSample = 1.0 / SAMPLE_RATE
    private val tiltCoefficient = 1.0 - exp(-2.0 * PI * TILT_HZ / SAMPLE_RATE)
    private val subCoefficient = 1.0 - exp(-2.0 * PI * SUB_CUTOFF_HZ / SAMPLE_RATE)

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
            val swell = 1.0 + SWELL_DEPTH * sin(2.0 * PI * SWELL_RATE_HZ * time)
            for (channel in 0 until CHANNELS) {
                out[index++] = nextSample(channel, swell)
            }
        }
    }

    private fun nextSample(channel: Int, swell: Double): Short {
        // Brown body: leaky integration of white noise gives the -6 dB/octave slope.
        val white = random.nextDouble(-1.0, 1.0)
        leaky[channel] = (leaky[channel] + 0.02 * white) / 1.02
        var body = leaky[channel] * DRIVE

        // Weight below the body: a low shelf around 110 Hz.
        sub[channel] += (body - sub[channel]) * subCoefficient
        body += sub[channel] * SUB_GAIN

        // Dark top: two poles at 1.2 kHz takes the hiss out.
        lowPassStageOne[channel] += (body - lowPassStageOne[channel]) * tiltCoefficient
        lowPassStageTwo[channel] += (lowPassStageOne[channel] - lowPassStageTwo[channel]) * tiltCoefficient

        var value = lowPassStageTwo[channel] - dcPreviousIn[channel] + 0.995 * dcPreviousOut[channel]
        dcPreviousIn[channel] = lowPassStageTwo[channel]
        dcPreviousOut[channel] = value

        value *= swell
        val shaped = value / (1.0 + abs(value))
        return (shaped * GAIN * outputScale * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
    }

    companion object {
        private const val CHANNELS = 2
        private const val SAMPLE_RATE = 44_100

        private const val DRIVE = 7.0
        private const val SUB_CUTOFF_HZ = 110.0
        private const val SUB_GAIN = 1.2
        private const val TILT_HZ = 1_200.0
        private const val SWELL_RATE_HZ = 0.05
        private const val SWELL_DEPTH = 0.12

        /**
         * Tuned by ear and measurement: -27 dBFS RMS. The phone at minimum
         * media volume was still too loud at -18, and the phone cannot go lower.
         */
        private const val GAIN = 0.15
    }
}
