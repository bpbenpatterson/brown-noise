package com.brownnoise

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.IBinder
import android.os.Process

class NoiseService : Service() {

    private var track: AudioTrack? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int =
        when (intent?.action) {
            ACTION_STOP -> {
                stopPlayback()
                stopSelf()
                START_NOT_STICKY
            }
            // ACTION_START and a null intent after a system restart both resume.
            else -> {
                startPlayback()
                START_STICKY
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopPlayback()
        super.onDestroy()
    }

    private fun startPlayback() {
        if (thread != null) return

        startForeground(NOTIFICATION_ID, buildNotification())

        val generator = BrownNoiseGenerator()
        val minBufferBytes =
            AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufferSizeBytes = maxOf(minBufferBytes * 2, 32_768)

        val newTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bufferSizeBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        newTrack.play()
        track = newTrack
        running = true
        Playback.setPlaying(true)

        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buffer = ShortArray(FRAMES_PER_WRITE)
            while (running) {
                generator.fill(buffer)
                if (newTrack.write(buffer, 0, buffer.size) < 0) break
            }
        }, "brown-noise").also { it.start() }
    }

    private fun stopPlayback() {
        running = false
        try {
            thread?.join(2_000)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        thread = null

        track?.let { stopping ->
            runCatching {
                stopping.pause()
                stopping.flush()
                stopping.stop()
            }
            stopping.release()
        }
        track = null

        Playback.setPlaying(false)
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Playback",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.app_name))
            .setOngoing(true)
            .build()

    companion object {
        const val ACTION_START = "com.brownnoise.action.START"
        const val ACTION_STOP = "com.brownnoise.action.STOP"

        private const val CHANNEL_ID = "brown_noise_playback"
        private const val NOTIFICATION_ID = 1
        private const val SAMPLE_RATE = 44_100
        private const val FRAMES_PER_WRITE = 2_048

        fun start(context: Context) {
            val intent = Intent(context, NoiseService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, NoiseService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
