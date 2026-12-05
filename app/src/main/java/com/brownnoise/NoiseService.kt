package com.brownnoise

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioRouting
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.IBinder
import android.os.Process
import android.util.Log

class NoiseService : Service() {

    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var focusRequest: AudioFocusRequest? = null
    private var routingListener: AudioRouting.OnRoutingChangedListener? = null

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()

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
        // Post (or re-post) the notification first: a repeat start is how the
        // activity surfaces the notification after a late permission grant.
        startForeground(NOTIFICATION_ID, buildNotification())

        if (thread != null) return

        val synth = NoiseSynth()
        val minBufferBytes =
            AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val bufferSizeBytes = maxOf(minBufferBytes * 2, 32_768)

        if (!requestFocus()) {
            stopPlayback()
            stopSelf()
            return
        }

        val newTrack = try {
            AudioTrack.Builder()
                .setAudioAttributes(audioAttributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(bufferSizeBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (failure: RuntimeException) {
            // No audio path available: leave the button honest instead of crashing.
            stopPlayback()
            stopSelf()
            return
        }

        try {
            newTrack.play()
        } catch (failure: RuntimeException) {
            newTrack.release()
            stopPlayback()
            stopSelf()
            return
        }

        track = newTrack
        applyOutputGain(newTrack, synth)
        routingListener = AudioRouting.OnRoutingChangedListener { applyOutputGain(newTrack, synth) }
            .also { newTrack.addOnRoutingChangedListener(it, null) }
        running = true
        Playback.setPlaying(true)

        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buffer = ShortArray(FRAMES_PER_WRITE)
            while (running) {
                synth.fill(buffer)
                // The track can be released under us by stopPlayback; a dead
                // track must end the thread, not crash the app.
                val written = runCatching { newTrack.write(buffer, 0, buffer.size) }.getOrNull()
                if (written == null || written < 0) break
            }
        }, "brown-noise").also { it.start() }
    }

    /**
     * Sleep audio must not play through a call or over another app's music:
     * losing focus stops the noise outright, so the button never lies.
     */
    private fun requestFocus(): Boolean {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    stopPlayback()
                    stopSelf()
                }
            }
            .build()
        focusRequest = request
        val granted = getSystemService(AudioManager::class.java)
            .requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) focusRequest = null
        return granted
    }

    private fun abandonFocus() {
        focusRequest?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    /**
     * The phone's own speaker is much less efficient than earbuds, so the same
     * digital level is fine in your ears and inaudible on a nightstand.
     */
    private fun applyOutputGain(track: AudioTrack, synth: NoiseSynth) {
        val onSpeaker = track.routedDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        synth.outputScale = if (onSpeaker) SPEAKER_GAIN else 1.0
        Log.i(TAG, "routed=${track.routedDevice?.type} outputScale=${synth.outputScale}")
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
            routingListener?.let { stopping.removeOnRoutingChangedListener(it) }
            routingListener = null
            runCatching {
                stopping.pause()
                stopping.flush()
                stopping.stop()
            }
            stopping.release()
        }
        track = null

        abandonFocus()
        Playback.setPlaying(false)
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setSound(null, null)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopNoise = PendingIntent.getService(
            this,
            1,
            Intent(this, NoiseService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_noise)
            .setContentTitle(getString(R.string.notification_title))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(0, getString(R.string.notification_stop), stopNoise)
            .build()
    }

    companion object {
        const val ACTION_START = "com.brownnoise.action.START"
        const val ACTION_STOP = "com.brownnoise.action.STOP"

        private const val CHANNEL_ID = "brown_noise_playback"
        private const val NOTIFICATION_ID = 1
        private const val SAMPLE_RATE = 44_100
        private const val FRAMES_PER_WRITE = 4_096
        private const val TAG = "NoiseService"

        /**
         * +15 dB. A phone speaker cannot reproduce the 110 Hz body this voice
         * is built on, so it needs substantially more level than earbuds just
         * to read as "there". Measured: earbud -27 dBFS, speaker peaks at
         * about -4 dBFS, still short of the rails.
         */
        private const val SPEAKER_GAIN = 5.6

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
