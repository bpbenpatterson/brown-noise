package com.brownnoise

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import java.io.File

/**
 * `voice.json` is the shared definition of the voice: the Android app, the
 * browser player and the Python CLI all read it. These tests fail if the
 * Kotlin copy drifts from the JSON, or if the synth stops sounding like the
 * reference the other implementations are held to.
 */
class VoiceSpecTest {

    private val root = JSONObject(File("../docs/voice.json").readText())
    private val voice = root.getJSONObject("voice")
    private val reference = root.getJSONObject("reference")

    @Test
    fun `every constant in the shared voice file matches the Kotlin spec`() {
        val spec = mapOf(
            "sampleRate" to VoiceSpec.SAMPLE_RATE.toDouble(),
            "leakIncrement" to VoiceSpec.LEAK_INCREMENT,
            "leakDecay" to VoiceSpec.LEAK_DECAY,
            "drive" to VoiceSpec.DRIVE,
            "subCutoffHz" to VoiceSpec.SUB_CUTOFF_HZ,
            "subGain" to VoiceSpec.SUB_GAIN,
            "tiltHz" to VoiceSpec.TILT_HZ,
            "swellRateHz" to VoiceSpec.SWELL_RATE_HZ,
            "swellDepth" to VoiceSpec.SWELL_DEPTH,
            "gain" to VoiceSpec.GAIN,
            "speakerGain" to VoiceSpec.SPEAKER_GAIN,
        )
        for ((key, kotlinValue) in spec) {
            assertEquals("voice.json '$key' disagrees with VoiceSpec", kotlinValue, voice.getDouble(key), 0.0)
        }
        assertEquals("unexpected key count in voice.json", spec.size, voice.length())
    }

    @Test
    fun `the Kotlin synth reproduces the reference metrics`() {
        val interleaved = render(seconds = 20, seed = 1)
        val left = DoubleArray(interleaved.size / 2) { interleaved[it * 2].toDouble() }
        val right = DoubleArray(interleaved.size / 2) { interleaved[it * 2 + 1].toDouble() }

        val measured = mapOf(
            "rmsDbfs" to VoiceMetrics.dbfs(VoiceMetrics.rms(left)),
            "peak" to VoiceMetrics.maxAbs(left),
            "stereoCorrelation" to VoiceMetrics.correlation(left, right),
            "highBandShare8k" to VoiceMetrics.highBandShare(left, 8_000.0),
            "lowToHighRatio" to VoiceMetrics.lowToHighRatio(left),
        )
        val tolerance = mapOf(
            "rmsDbfs" to 0.2,
            "peak" to 0.02,
            "stereoCorrelation" to 0.03,
            "highBandShare8k" to 0.10,
            "lowToHighRatio" to 0.05,
        )

        val failures = mutableListOf<String>()
        for ((key, value) in measured) {
            val expected = reference.getDouble(key)
            val allowed = when (key) {
                "rmsDbfs", "stereoCorrelation" -> tolerance.getValue(key)
                else -> abs(expected) * tolerance.getValue(key)
            }
            if (abs(value - expected) > allowed) {
                failures += "$key measured=$value reference=$expected allowed=±$allowed"
            }
        }
        assertTrue("measured $measured\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    private fun render(seconds: Int, seed: Long): ShortArray {
        val synth = NoiseSynth(seed = seed)
        synth.fill(ShortArray(VoiceSpec.SAMPLE_RATE * 5 * 2))
        val buffer = ShortArray(VoiceSpec.SAMPLE_RATE * seconds * 2)
        synth.fill(buffer)
        return buffer
    }
}
