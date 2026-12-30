package studio.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile

/** Keep only an explicitly requested offline transfer alive when the display
 * turns off. The queue lives in the application, never in the activity or
 * notification. The service is neither sticky nor started at boot. */
class OfflineService : Service() {
    internal companion object {
        const val SHOW = "studio.audio.OFFLINE_STATUS"
        const val CHANNEL = "studio_offline_v1"
        private const val ID = 1210
        private const val CANCEL = "studio.audio.CANCEL_OFFLINE"
        private const val LEASE = 3L * 60L * 1000L

        fun begin(context: Context): Boolean = try {
            context.startForegroundService(Intent(context, OfflineService::class.java)) != null
        } catch (_: RuntimeException) {
            false
        }
    }

    private val offline get() = (application as StudioApplication).studio.offline
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var updates: Job? = null
    private lateinit var manager: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null
    private var renewAt = 0L

    private data class Status(val remaining: Int, val step: Int, val phase: String)

    private fun status(): Status {
        val current = offline.active
        val step = if (current?.knownSize == true) (current.progress * 10).toInt().coerceIn(0, 10) else -1
        return Status(offline.inQueue, step, current?.phase ?: appText(R.string.ui_preparing))
    }

    override fun onCreate() {
        super.onCreate()
        manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, appText(R.string.ui_offline_copies), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }

    private fun notice(state: Status): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java)
            .setAction(SHOW).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val stop = PendingIntent.getService(this, ID, Intent(this, OfflineService::class.java).setAction(CANCEL), flags)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentTitle(appText(R.string.ui_saving_offline))
            .setContentText(state.phase + " · " + trackCountText(state.remaining))
            .setProgress(10, state.step.coerceAtLeast(0), state.step < 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, appText(R.string.ui_cancel_all), stop).build())
            .build()
    }

    // Only renew on queue progress. Even a hung transfer cannot retain the
    // partial wake lock indefinitely. Never wake the display.
    private fun holdForProgress() {
        val now = SystemClock.elapsedRealtime()
        if (now < renewAt) return
        val power = getSystemService(PowerManager::class.java) ?: return
        val lock = wakeLock ?: power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "studio.audio:Offline").also {
            it.setReferenceCounted(false)
            wakeLock = it
        }
        try {
            lock.acquire(LEASE)
            renewAt = now + LEASE / 2
        } catch (_: SecurityException) {
            // Foreground transfers still work on devices that withhold a lock.
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            offline.cancelAll()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val state = status()
        try {
            val notification = notice(state)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else startForeground(ID, notification)
        } catch (_: RuntimeException) {
            offline.foregroundUnavailable()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        updates?.cancel()
        updates = scope.launch {
            var previous = state
            snapshotFlow { status() }.takeWhile { it.remaining > 0 }.collect { value ->
                holdForProgress()
                if (previous != value) {
                    previous = value
                    if (manager.areNotificationsEnabled()) {
                        try {
                            manager.notify(ID, notice(value))
                        } catch (_: SecurityException) {
                            // Permission may have been revoked during a transfer.
                        }
                    }
                }
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        offline.timedOut()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
