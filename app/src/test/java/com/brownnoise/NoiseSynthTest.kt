package com.brownnoise

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.random.Random

class NoiseSynthTest {

    @Test
    fun `level is a quiet sleep level, not a loud roar`() {
        val level = rms(left())
        val dbfs = 20 * log10(level / 32767.0)
        assertTrue("rms was $level (${dbfs} dBFS), expected -28..-25 dBFS", dbfs in -28.0..-25.0)
    }

    @Test
    fun `peaks stay well below the rails`() {
        val peak = left().maxOf { abs(it) }
        assertTrue("peak was $peak, expected under 12000", peak < 12_000.0)
    }

    @Test
    fun `stereo channels are decorrelated, so it is wide not mono`() {
        val l = left()
        val r = right()
        val correlation = correlation(l, r)
        assertTrue("channel correlation was $correlation, expected |r| < 0.2", abs(correlation) < 0.2)
    }

    @Test
    fun `top end is dark, almost nothing above 8 kHz`() {
        val x = left()
        val share = highBandShare(x, cutoffHz = 8_000.0)
        assertTrue("high band share was $share, expected < 0.01", share < 0.01)
    }

    @Test
    fun `weight sits low, more energy under 200 Hz than above 2 kHz`() {
        val x = left()
        val low = bandRms(x, cutoffHz = 200.0)
        val midHigh = highBandRms(x, cutoffHz = 2_000.0)
        assertTrue("low=$low midHigh=$midHigh, expected low to dominate", low > midHigh * 3)
    }

    @Test
    fun `signal is centred with no DC offset`() {
        val offset = left().sum() / left().size
        assertEquals("mean was $offset", 0.0, offset, 200.0)
    }

    @Test
    fun `speaker boost is about 10 dB louder and still does not clip`() {
        val normal = dbfs(rms(left(seed = 1, scale = 1.0)))
        val boosted = dbfs(rms(left(seed = 1, scale = 3.16)))
        val gain = boosted - normal
        assertTrue("boost was $gain dB, expected 9.5..10.5 dB", gain in 9.5..10.5)
        val peak = left(seed = 1, scale = 3.16).maxOf { abs(it) }
        assertTrue("boosted peak was $peak, expected under 32000", peak < 32_000.0)
    }

    @Test
    fun `same seed produces the same samples`() {
        assertArrayEquals(NoiseSynth(seed = 7).fillOf(5_000), NoiseSynth(seed = 7).fillOf(5_000))
    }

    @Test
    fun `fill writes every element and never rails`() {
        // Short.MIN_VALUE is the untouched marker; the synth clamps to -32767..32767
        val buffer = ShortArray(1_000) { Short.MIN_VALUE }
        NoiseSynth(seed = 3).fill(buffer)
        assertTrue(buffer.none { it == Short.MIN_VALUE })
    }

    companion object {
        private const val WARM_UP_FRAMES = 44_100 * 5
        private const val SAMPLE_FRAMES = 44_100 * 20

        private fun NoiseSynth.fillOf(frames: Int): ShortArray =
            ShortArray(frames * 2).also { fill(it) }

        private fun dbfs(level: Double): Double = 20 * log10(level / 32767.0)

        private fun sample(seed: Long = 1, scale: Double = 1.0): ShortArray {
            val synth = NoiseSynth(seed = seed)
            synth.outputScale = scale
            synth.fill(ShortArray(WARM_UP_FRAMES * 2))
            return synth.fillOf(SAMPLE_FRAMES)
        }

        private fun left(seed: Long = 1, scale: Double = 1.0): DoubleArray {
            val interleaved = sample(seed, scale)
            return DoubleArray(interleaved.size / 2) { interleaved[it * 2].toDouble() }
        }

        private fun right(seed: Long = 1, scale: Double = 1.0): DoubleArray {
            val interleaved = sample(seed, scale)
            return DoubleArray(interleaved.size / 2) { interleaved[it * 2 + 1].toDouble() }
        }

        private fun mean(x: DoubleArray): Double = x.sum() / x.size

        private fun rms(x: DoubleArray): Double = sqrt(x.sumOf { it * it } / x.size)

        private fun correlation(a: DoubleArray, b: DoubleArray): Double {
            val ma = mean(a)
            val mb = mean(b)
            var covariance = 0.0
            var varianceA = 0.0
            var varianceB = 0.0
            for (i in a.indices) {
                covariance += (a[i] - ma) * (b[i] - mb)
                varianceA += (a[i] - ma) * (a[i] - ma)
                varianceB += (b[i] - mb) * (b[i] - mb)
            }
            return covariance / sqrt(varianceA * varianceB)
        }

        /** First-order high-pass, then the RMS of what gets through. */
        private fun highBandRms(x: DoubleArray, cutoffHz: Double, sampleRate: Int = 44_100): Double {
            val a = 1.0 / (1.0 + 2 * Math.PI * cutoffHz / sampleRate)
            var previousIn = 0.0
            var previousOut = 0.0
            var sum = 0.0
            for (value in x) {
                val out = a * (previousOut + value - previousIn)
                previousIn = value
                previousOut = out
                sum += out * out
            }
            return sqrt(sum / x.size)
        }

        private fun bandRms(x: DoubleArray, cutoffHz: Double, sampleRate: Int = 44_100): Double {
            val a = 1.0 - kotlin.math.exp(-2 * Math.PI * cutoffHz / sampleRate)
            var state = 0.0
            var sum = 0.0
            for (value in x) {
                state += (value - state) * a
                sum += state * state
            }
            return sqrt(sum / x.size)
        }

        private fun highBandShare(x: DoubleArray, cutoffHz: Double): Double {
            val high = highBandRms(x, cutoffHz)
            return (high * high) / (rms(x) * rms(x))
        }
    }
}
