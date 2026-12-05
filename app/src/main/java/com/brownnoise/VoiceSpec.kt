package com.brownnoise

/**
 * The voice constants. These are duplicated in `voice.json`, which is the
 * shared definition used by the browser player and the Python CLI;
 * `VoiceSpecTest` fails if the two ever disagree.
 */
object VoiceSpec {
    const val SAMPLE_RATE = 44_100
    const val LEAK_INCREMENT = 0.02
    const val LEAK_DECAY = 1.02
    const val DRIVE = 7.0
    const val SUB_CUTOFF_HZ = 110.0
    const val SUB_GAIN = 1.2
    const val TILT_HZ = 1_200.0
    const val SWELL_RATE_HZ = 0.05
    const val SWELL_DEPTH = 0.12
    const val GAIN = 0.15
    const val SPEAKER_GAIN = 5.6
}
