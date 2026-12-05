package com.brownnoise

import kotlin.math.abs
import kotlin.random.Random

/**
 * Streams brown noise: white noise integrated by a leaky accumulator, which
 * gives the -6 dB/octave slope, then DC-blocked and softly clipped so the
 * output stays inside 16-bit range without harsh clipping.
 */
class BrownNoiseGenerator(private val random: Random = Random(1)) {
    private var leaky = 0.0
    private var dcPrevIn = 0.0
    private var dcPrevOut = 0.0

    fun next(): Short {
        val white = random.nextDouble(-1.0, 1.0)
        leaky = (leaky + 0.02 * white) / 1.02
        val unfiltered = leaky * 7.0
        val filtered = unfiltered - dcPrevIn + 0.995 * dcPrevOut
        dcPrevIn = unfiltered
        dcPrevOut = filtered
        val shaped = filtered / (1.0 + abs(filtered))
        return (shaped * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
    }

    fun fill(out: ShortArray) {
        for (i in out.indices) out[i] = next()
    }
}
