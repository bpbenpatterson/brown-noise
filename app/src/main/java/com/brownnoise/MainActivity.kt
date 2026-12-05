package com.brownnoise

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var toggle: Button

    private val stateListener: (Boolean) -> Unit = { playing -> render(playing) }

    private companion object {
        const val NOTIFICATION_PERMISSION_REQUEST = 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.status)
        toggle = findViewById(R.id.toggle)
        toggle.setOnClickListener {
            if (Playback.isPlaying) {
                NoiseService.stop(this)
            } else {
                ensureNotificationPermission()
                NoiseService.start(this)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Playback.addListener(stateListener)
        render(Playback.isPlaying)
    }

    override fun onStop() {
        Playback.removeListener(stateListener)
        super.onStop()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Granted while already playing: re-run start so the foreground
        // notification appears without interrupting the audio.
        if (requestCode == NOTIFICATION_PERMISSION_REQUEST &&
            grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED &&
            Playback.isPlaying
        ) {
            NoiseService.start(this)
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_PERMISSION_REQUEST)
        }
    }

    private fun render(playing: Boolean) {
        statusText.setText(if (playing) R.string.status_playing else R.string.status_stopped)
        toggle.setText(if (playing) R.string.action_stop else R.string.action_start)
        toggle.setBackgroundResource(if (playing) R.drawable.bg_toggle else R.drawable.bg_toggle_off)
    }
}
