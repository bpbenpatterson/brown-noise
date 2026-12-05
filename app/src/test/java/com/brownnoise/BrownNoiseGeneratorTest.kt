package com.brownnoise

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

class BrownNoiseGeneratorTest {

    @Test
    fun `level is audible and never rails`() {
        val x = sample()
        val level = rms(x)
        assertTrue("rms was $level, expected it in 6000..12000", level in 6000.0..12000.0)
        val peak = maxAbs(x)
        assertTrue("peak was $peak, expected under 32000", peak < 32000.0)
    }

    @Test
    fun `signal is centred with no DC offset`() {
        val offset = mean(sample())
        assertEquals("mean was $offset", 0.0, offset, 200.0)
    }

    @Test
    fun `character is brown, adjacent samples strongly correlated`() {
        val x = sample()
        val r1 = lag1Correlation(x)
        assertTrue("lag-1 correlation was $r1, expected > 0.90", r1 > 0.90)
        val ratio = firstDifferenceRatio(x)
        assertTrue("first difference ratio was $ratio, expected < 0.15", ratio < 0.15)
    }

    @Test
    fun `same seed produces the same samples`() {
        assertArrayEquals(
            BrownNoiseGenerator(Random(7)).fillOf(5_000),
            BrownNoiseGenerator(Random(7)).fillOf(5_000),
        )
    }

    @Test
    fun `fill writes every element and never rails`() {
        // Short.MIN_VALUE is the untouched marker; the generator clamps to -32767..32767
        val buffer = ShortArray(1_000) { Short.MIN_VALUE }
        BrownNoiseGenerator(Random(3)).fill(buffer)
        assertTrue(buffer.none { it == Short.MIN_VALUE })
    }

    companion object {
        private const val WARM_UP = 20_000
        private const val SAMPLE_COUNT = 400_000

        private fun BrownNoiseGenerator.fillOf(n: Int): ShortArray =
            ShortArray(n).also { fill(it) }

        private fun sample(seed: Int = 1, n: Int = SAMPLE_COUNT): DoubleArray {
            val generator = BrownNoiseGenerator(Random(seed))
            generator.fill(ShortArray(WARM_UP))
            val buffer = ShortArray(n)
            generator.fill(buffer)
            return DoubleArray(n) { buffer[it].toDouble() }
        }

        private fun mean(x: DoubleArray): Double = x.sum() / x.size

        private fun variance(x: DoubleArray): Double {
            val m = mean(x)
            return x.sumOf { (it - m) * (it - m) } / x.size
        }

        private fun rms(x: DoubleArray): Double = sqrt(x.sumOf { it * it } / x.size)

        private fun maxAbs(x: DoubleArray): Double = x.maxOf { abs(it) }

        private fun lag1Correlation(x: DoubleArray): Double {
            var sum = 0.0
            for (i in 0 until x.size - 1) sum += x[i] * x[i + 1]
            return sum / (x.size - 1) / variance(x)
        }

        private fun firstDifferenceRatio(x: DoubleArray): Double {
            var sum = 0.0
            for (i in 0 until x.size - 1) {
                val difference = x[i + 1] - x[i]
                sum += difference * difference
            }
            return sum / (x.size - 1) / variance(x)
        }
    }
}
