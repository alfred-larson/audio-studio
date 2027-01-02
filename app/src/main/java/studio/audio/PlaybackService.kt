package studio.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo

import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState

import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

import androidx.core.content.ContextCompat

class PlaybackService : Service() {

    companion object {
        internal const val ACTION_BUFFER = "studio.audio.BUFFER"
        const val ACTION_PLAY = "studio.audio.PLAY"
        const val ACTION_PAUSE = "studio.audio.PAUSE"
        const val ACTION_STOP = "studio.audio.STOP"
        const val ACTION_BACK = "studio.audio.BACK"
        const val ACTION_FORWARD = "studio.audio.FORWARD"

        private const val CHANNEL_ID = "studio_playback_v2"
        private const val NOTIFICATION_ID = 1201
        private const val WAKE_TIMEOUT_MS = 10L * 60L * 1000L
        private const val PAUSE_GRACE_MS = 10L * 60L * 1000L
    }

    private val vm: StudioViewModel
        get() = (application as StudioApplication).studio

    private lateinit var session: MediaSession
    private lateinit var notifications: NotificationManager
    private lateinit var wakeLock: PowerManager.WakeLock

    private val handler = Handler(Looper.getMainLooper())

    private var foreground = false
    private var closing = false
    private var pendingUpdate = false
    private var metadataSignature = ""
    private var lastSaved = 0L
    private var wakeRenewal = 0L

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                vm.requestPause()
            }
        }
    }

    private val updateRunnable = Runnable {
        pendingUpdate = false

        if (!closing) {
            updateMetadata()
            updateState()
        }
    }

    // A pause releases the audio engine and wake lock immediately. After the
    // grace period drop foreground priority, leaving the controls resumable.
    private val detachAfterPause = Runnable {
        if (!closing && foreground && !vm.shouldPlay) {
            stopForeground(STOP_FOREGROUND_DETACH)
            foreground = false
        }
    }

    // A fast decode can queue PLAY immediately behind BUFFER. Stopping the
    // service synchronously on a stale BUFFER would also discard that PLAY.
    private val expireBuffer = Runnable {
        if (!vm.shouldPlay && !vm.pausedWhileLoading) stopPlayback()
    }

    private fun cancelIdleTimers() {
        handler.removeCallbacks(expireBuffer)
        handler.removeCallbacks(detachAfterPause)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (closing || !vm.playing) return

            updateState()

            val now = SystemClock.elapsedRealtime()
            if (now >= wakeRenewal) holdForPlayback()

            if (now - lastSaved >= 5000L) {
                lastSaved = now
                vm.saveSession()
            }

            handler.postDelayed(this, if (!vm.bypass && vm.params[Param.SWEEP] > .5) 250L else 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()

        vm.playbackService = this

        notifications = getSystemService(NotificationManager::class.java)

        val channel = NotificationChannel(
            CHANNEL_ID,
            appText(R.string.ui_music_playback),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = appText(R.string.ui_audio_studio_playback_controls)
            setShowBadge(false)
            enableVibration(false)
            enableLights(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        notifications.createNotificationChannel(channel)

        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AudioStudio:Playback")
            .apply { setReferenceCounted(false) }

        session = MediaSession(this, "AudioStudioSession")
        session.setSessionActivity(activityIntent())

        session.setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() = startPlayback()

                override fun onPause() = vm.requestPause()

                override fun onStop() = stopPlayback()

                override fun onSkipToPrevious() {
                    if (vm.lineup.isNotEmpty()) vm.previousTrack() else vm.move(-5)
                    updateState()
                }

                override fun onSkipToNext() {
                    if (vm.lineup.isNotEmpty()) vm.nextTrack() else vm.move(5)
                    updateState()
                }

                override fun onFastForward() {
                    vm.move(10)
                    updateState()
                }

                override fun onRewind() {
                    vm.move(-10)
                    updateState()
                }

                override fun onSeekTo(pos: Long) {
                    if (vm.loading) return
                    val frame = vm.start + pos.coerceAtLeast(0L) * SAMPLE_RATE / 1000L
                    vm.seek(frame)
                    updateState()
                }
            },
            handler
        )

        session.isActive = true

        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_EXPORTED
        )

        updateMetadata()
        updateState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_BUFFER -> bufferRequested()
            ACTION_PLAY -> startPlayback()
            ACTION_PAUSE -> vm.requestPause()
            ACTION_BACK -> {
                if (vm.lineup.isNotEmpty()) vm.previousTrack() else vm.move(-5)
                updateState()
            }
            ACTION_FORWARD -> {
                if (vm.lineup.isNotEmpty()) vm.nextTrack() else vm.move(5)
                updateState()
            }
            ACTION_STOP -> stopPlayback()
            else -> stopPlayback()
        }

        return START_NOT_STICKY
    }

    private fun startPlayback() {
        if (closing) return

        cancelIdleTimers()

        updateMetadata()

        if (!promote(active = true)) return

        if (vm.loading) {
            vm.requestPlayWhenReady()
            return
        }

        if (!vm.startFromService()) {
            stopPlayback()
            return
        }

        holdForPlayback()

        session.isActive = true
        updateMetadata()
        updateState()
        notifications.notify(NOTIFICATION_ID, buildNotification(true))

        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun holdForPlayback() {
        // Non-reference-counted: a long session renews the timeout. A stalled
        // or missing ticker cannot leave the CPU awake indefinitely.
        wakeLock.acquire(WAKE_TIMEOUT_MS)
        wakeRenewal = SystemClock.elapsedRealtime() + WAKE_TIMEOUT_MS / 2
    }

    fun scheduleUpdate() {
        if (closing || pendingUpdate) return

        pendingUpdate = true
        handler.postDelayed(updateRunnable, 100L)
    }

    private fun promote(active: Boolean): Boolean {
        if (closing) return false
        return try {
            val notice = buildNotification(active)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notice)
            }
            foreground = true
            true
        } catch (_: RuntimeException) {
            stopPlayback()
            false
        }
    }

    private fun bufferRequested() {
        if (vm.waitingToPlay) {
            awaitingTrack()
        } else if (!foreground && promote(active = vm.playing) && !vm.playing) {
            // Pause or cancellation can outrun the initial service command.
            // Honour a pending pause without ever restarting autoplay.
            if (vm.pausedWhileLoading) return playbackPaused(keepLoading = false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
            cancelIdleTimers()
            handler.postDelayed(expireBuffer, 1500L)
        }
    }

    fun awaitingTrack(): Boolean {
        if (closing || !vm.waitingToPlay) return false
        cancelIdleTimers()
        handler.removeCallbacks(ticker)
        updateMetadata()
        updateState()
        if (!foreground && !promote(active = true)) return false
        holdForPlayback()
        session.isActive = true
        notifications.notify(NOTIFICATION_ID, buildNotification(true))
        return true
    }

    fun playbackPaused(keepLoading: Boolean = true) {
        if (closing) return

        handler.removeCallbacks(ticker)

        if (wakeLock.isHeld) wakeLock.release()

        updateState()
        // A playlist transition must keep its foreground service until the next track is ready.
        if (keepLoading && vm.loading) return

        updateMetadata()
        notifications.notify(NOTIFICATION_ID, buildNotification(false))

        cancelIdleTimers()
        if (foreground) handler.postDelayed(detachAfterPause, PAUSE_GRACE_MS)
    }

    fun playbackEnded() = playbackPaused()

    fun stopForSourceChange() = stopPlayback()

    fun resumeLoadedTrack(): Boolean {
        if (closing) return false

        metadataSignature = ""
        updateMetadata()
        startPlayback()
        return true
    }

    fun refreshArtwork() {
        if (closing) return
        metadataSignature = ""
        updateMetadata()
        notifications.notify(NOTIFICATION_ID, buildNotification(vm.shouldPlay))
    }

    private fun updateMetadata() {
        val source = vm.source
        val pending = vm.pendingTrack
        if (!vm.loading && source == null) return
        val duration = if (vm.loading) (pending?.seconds ?: 0) * 1000L
            else (vm.end - vm.start).coerceAtLeast(0L) * 1000L / SAMPLE_RATE
        val signature = if (vm.loading) "pending:${pending?.uri}:$duration"
            else "${source?.pcm?.name}:$duration"

        if (signature == metadataSignature) return

        metadataSignature = signature

        val metadata = MediaMetadata.Builder()
            .apply {
                if (!vm.loading) vm.artwork.bitmap?.let { bitmap ->
                    putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bitmap)
                    putBitmap(MediaMetadata.METADATA_KEY_ART, bitmap)
                }
            }
            .putString(
                MediaMetadata.METADATA_KEY_TITLE,
                if (vm.loading) pending?.title ?: appText(R.string.ui_opening_audio)
                else vm.artwork.title ?: source?.name?.withoutAudioExtension() ?: "Audio Studio"
            )
            .putString(
                MediaMetadata.METADATA_KEY_ARTIST,
                if (vm.loading) pending?.subtitle?.ifBlank { null } ?: "Audio Studio"
                else vm.artwork.artist ?: "Audio Studio"
            )
            .putString(MediaMetadata.METADATA_KEY_ALBUM, if (vm.loading) pending?.album.orEmpty() else vm.artwork.album ?: "Audio Studio")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
            .build()

        session.setMetadata(metadata)
    }

    private fun updateState() {
        if (closing) return

        val at = vm.playerPosition()
        val relative = if (!vm.loading) (at - vm.start).coerceAtLeast(0L) else 0L
        val position = relative * 1000L / SAMPLE_RATE

        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_FAST_FORWARD

        val buffering = vm.waitingToPlay || vm.playing && vm.player.buffering
        val speed = when {
            !vm.playing || buffering -> 0f
            at >= vm.end -> 0f
            vm.bypass -> 1f
            else -> SpeedSweep.active(vm.params)?.let { it.rateAt(it.phaseAt(relative)) }?.toFloat()
                ?: vm.params[Param.SPEED].toFloat()
        }

        val state = PlaybackState.Builder()
            .setActions(actions)
            .setBufferedPosition(if (!vm.loading) (vm.end - vm.start).coerceAtLeast(0L) * 1000L / SAMPLE_RATE else 0L)
            .setState(
                when {
                    buffering -> PlaybackState.STATE_BUFFERING
                    vm.playing -> PlaybackState.STATE_PLAYING
                    else -> PlaybackState.STATE_PAUSED
                },
                position,
                speed,
                SystemClock.elapsedRealtime()
            )
            .build()

        session.setPlaybackState(state)
    }

    private fun activityIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        return PendingIntent.getActivity(
            this,
            100,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceIntent(action: String, request: Int): PendingIntent {
        val intent = Intent(this, PlaybackService::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        return if (action == ACTION_PLAY) {
            PendingIntent.getForegroundService(this, request, intent, flags)
        } else {
            PendingIntent.getService(this, request, intent, flags)
        }
    }

    private fun action(icon: Int, title: String, command: String, request: Int): Notification.Action {
        return Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, icon),
            title,
            serviceIntent(command, request)
        ).build()
    }

    private fun buildNotification(playing: Boolean): Notification {
        val pending = vm.pendingTrack
        val title = if (vm.loading) pending?.title ?: appText(R.string.ui_opening_audio)
            else vm.artwork.title ?: vm.source?.name?.withoutAudioExtension() ?: "Audio Studio"
        val byline = if (vm.loading) pending?.subtitle else vm.artwork.artist ?: vm.artwork.album
        val queue = vm.lineup.isNotEmpty()

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(byline?.ifBlank { null } ?: "Audio Studio")
            .setContentIntent(activityIntent())
            .setDeleteIntent(serviceIntent(ACTION_STOP, 105))
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(playing)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .addAction(if (queue) action(android.R.drawable.ic_media_previous, appText(R.string.ui_previous_track), ACTION_BACK, 101)
                else action(android.R.drawable.ic_media_rew, appText(R.string.ui_back_5_seconds), ACTION_BACK, 101))
            .addAction(
                action(
                    if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (playing) appText(R.string.ui_pause) else appText(R.string.ui_cue_sheet_play),
                    if (playing) ACTION_PAUSE else ACTION_PLAY,
                    102
                )
            )
            .addAction(if (queue) action(android.R.drawable.ic_media_next, appText(R.string.ui_next_track), ACTION_FORWARD, 103)
                else action(android.R.drawable.ic_media_ff, appText(R.string.ui_forward_5_seconds), ACTION_FORWARD, 103))
            .addAction(
                action(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    appText(R.string.ui_stop),
                    ACTION_STOP,
                    104
                )
            )

        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }

        if (!vm.loading) vm.artwork.bitmap?.let { builder.setLargeIcon(it) }

        return builder.build()
    }

    private fun stopPlayback() {
        if (closing) return

        closing = true
        handler.removeCallbacksAndMessages(null)

        vm.requestPause()

        vm.saveSession()

        if (wakeLock.isHeld) wakeLock.release()

        session.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifications.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        vm.saveSession()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        closing = true
        handler.removeCallbacksAndMessages(null)

        if (vm.playbackService === this) {
            vm.playbackService = null
            if (vm.shouldPlay) vm.requestPause()
        }

        if (wakeLock.isHeld) wakeLock.release()

        unregisterReceiver(noisyReceiver)

        session.isActive = false
        session.release()
        notifications.cancel(NOTIFICATION_ID)

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
