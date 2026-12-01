package com.tools123.epubreader.data.speech

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import com.tools123.epubreader.R

/** The reader owns the synthesis job. The service owns its system playback controls and audio focus. */
class SpeechPlaybackService : Service() {
    private lateinit var session: MediaSession
    private lateinit var focus: AudioFocusRequest
    private var player: OnlineSpeechPlayer? = null
    private var resumeOnGain = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.settings_page_speech), NotificationManager.IMPORTANCE_LOW))
        session = MediaSession(this, "reader-speech").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPause() { resumeOnGain = false; player?.setPaused(true); publish() }
                override fun onPlay() { requestPlayback() }
                override fun onStop() { player?.interrupt() }
            })
            setMetadata(android.media.MediaMetadata.Builder().putString(android.media.MediaMetadata.METADATA_KEY_TITLE,
                getString(R.string.settings_page_speech)).build())
        }
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS -> player?.interrupt()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        if (player?.paused == false) resumeOnGain = true
                        player?.setPaused(true)
                        publish()
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnGain) {
                        resumeOnGain = false
                        player?.setPaused(false)
                        publish()
                    }
                }
            }.build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val next = active
        player = next
        session.isActive = next != null
        publish()
        if (next == null) stopSelf(startId) else when (intent?.action) {
            PAUSE -> { resumeOnGain = false; next.setPaused(true); publish() }
            STOP -> next.interrupt()
            else -> requestPlayback()
        }
        return START_NOT_STICKY
    }

    private fun requestPlayback() {
        if (getSystemService(AudioManager::class.java).requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            resumeOnGain = false
            player?.setPaused(false)
        } else player?.interrupt()
        publish()
    }

    private fun publish() {
        val state = if (player?.paused == false) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP).setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
        val playing = state == PlaybackState.STATE_PLAYING
        fun command(action: String) = android.app.PendingIntent.getService(this, 0,
            Intent(this, SpeechPlaybackService::class.java).setAction(action), android.app.PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.settings_page_speech)).setOnlyAlertOnce(true)
            .addAction(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                getString(if (playing) R.string.action_pause else R.string.action_play), command(if (playing) PAUSE else PLAY))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.action_stop), command(STOP))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1)).build()
        startForeground(8123, notification)
    }

    override fun onDestroy() {
        getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus)
        if (running === this) running = null
        session.release()
        if (player != null && active === player) player?.interrupt()
        super.onDestroy()
    }

    companion object {
        private const val PLAY = "speech.play"
        private const val PAUSE = "speech.pause"
        private const val STOP = "speech.stop"
        private const val CHANNEL = "reader_speech"
        private var running: SpeechPlaybackService? = null
        private var active: OnlineSpeechPlayer? = null

        internal fun start(context: Context, next: OnlineSpeechPlayer) {
            if (next === active) return
            active?.interrupt()
            active = next
            try { context.startForegroundService(Intent(context, SpeechPlaybackService::class.java)) }
            catch (failure: Exception) { active = null; throw failure }
        }

        internal fun finish(owner: OnlineSpeechPlayer) {
            if (active !== owner) return
            active = null
            // Deliver any pending foreground start before stopping, including a very quick cancellation.
            running?.takeIf { it.player === owner }?.stopSelf()
        }
    }
}
