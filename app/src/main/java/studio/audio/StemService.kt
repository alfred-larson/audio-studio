package studio.audio

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.*

/** Only started on an explicit user request. No polling or network requests
 * from the service or on boot. A process restart offers a manual resume. */
class StemService : Service() {
    internal companion object {
        private const val CHANNEL = "studio_stems_v1"
        private const val ID = 1211
        private const val CANCEL = "studio.audio.CANCEL_STEMS"
        fun begin(context: Context) = try {
            context.startForegroundService(Intent(context, StemService::class.java)) != null
        } catch (_: RuntimeException) { false }
    }

    private val controller get() = (application as StudioApplication).studio.separation
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observe: Job? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private val title get() = localText("Разделение на стемы", "Separating stems", "Розділення на стеми")

    private fun notice(task: SplitTask?): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val stop = PendingIntent.getService(this, ID, Intent(this, StemService::class.java)
            .setAction(CANCEL).putExtra("started", task?.started ?: -1L), flags)
        val elapsed = controller.elapsed
        val time = splitDuration(elapsed)
        val passed = localText("Прошло $time", "Elapsed $time", "Минуло $time")
        val summary = task?.warning(elapsed) ?: task?.remaining(elapsed) ?: passed
        val text = if (task == null) title else "${task.label} · $summary"
        val detail = task?.takeIf { it.progress.network && !it.cancelling }?.detail(elapsed)
        val percent = task?.fraction?.let { (it * 100).toInt() }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setCategory(Notification.CATEGORY_PROGRESS)
            .setContentTitle(title).setContentText(text).setContentIntent(open)
            .setProgress(100, percent ?: 0, percent == null)
            .apply { if (detail != null) setStyle(Notification.BigTextStyle().bigText("$text\n$detail")) }
            .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, localText("Отменить", "Cancel", "Скасувати"), stop).build())
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == CANCEL) {
            if (controller.task?.started == intent.getLongExtra("started", -1L)) controller.cancel()
            if (controller.task == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            })
            val notice = notice(controller.task)
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, notice)
        } catch (_: RuntimeException) {
            controller.foregroundUnavailable()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        observe?.cancel()
        observe = scope.launch {
            // Android notifications need far fewer updates than the in-app
            // progress bar. Sample at most once per second, even on fast Wi-Fi.
            while (isActive) {
                delay(1000)
                val task = controller.task ?: break
                runCatching { if (manager.areNotificationsEnabled()) manager.notify(ID, notice(task)) }
            }
            // A cancellation intent has a newer startId than the observer.
            if (controller.task == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        controller.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
