package com.brownnoise

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sqrt

/** Metrics shared by every implementation, so conformance means the same thing. */
object VoiceMetrics {

    fun dbfs(level: Double): Double = 20 * log10(level / 32767.0)

    fun mean(x: DoubleArray): Double = x.sum() / x.size

    fun rms(x: DoubleArray): Double = sqrt(x.sumOf { it * it } / x.size)

    fun correlation(a: DoubleArray, b: DoubleArray): Double {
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

    fun highBandRms(x: DoubleArray, cutoffHz: Double, sampleRate: Int = 44_100): Double {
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

    fun lowBandRms(x: DoubleArray, cutoffHz: Double, sampleRate: Int = 44_100): Double {
        val a = 1.0 - exp(-2 * Math.PI * cutoffHz / sampleRate)
        var state = 0.0
        var sum = 0.0
        for (value in x) {
            state += (value - state) * a
            sum += state * state
        }
        return sqrt(sum / x.size)
    }

    fun highBandShare(x: DoubleArray, cutoffHz: Double): Double {
        val high = highBandRms(x, cutoffHz)
        return (high * high) / (rms(x) * rms(x))
    }

    fun lowToHighRatio(x: DoubleArray): Double =
        lowBandRms(x, 200.0) / highBandRms(x, 2_000.0)

    fun maxAbs(x: DoubleArray): Double = x.maxOf { abs(it) }
}
