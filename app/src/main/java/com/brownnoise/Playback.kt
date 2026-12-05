package com.brownnoise

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The one place that knows whether noise is playing. The service writes it,
 * the activity reads it, so the button can never contradict the audio.
 */
object Playback {
    @Volatile
    var isPlaying: Boolean = false
        private set

    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun addListener(listener: (Boolean) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (Boolean) -> Unit) {
        listeners.remove(listener)
    }

    fun setPlaying(playing: Boolean) {
        isPlaying = playing
        mainHandler.post {
            for (listener in listeners) {
                runCatching { listener(playing) }
            }
        }
    }
}
