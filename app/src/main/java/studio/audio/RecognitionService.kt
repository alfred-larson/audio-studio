package studio.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Required only while AudioPlaybackCapture reads sound from another player. */
class RecognitionService : Service() {
    private companion object {
        const val CHANNEL = "studio_recognition"
        const val ID = 1223
        const val STOP = "studio.audio.CANCEL_RECOGNITION"
    }

    private val controller get() = (application as StudioApplication).studio.recognition
    private var active = -1L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (Build.VERSION.SDK_INT < 29) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val session = intent?.getLongExtra("session", -1L) ?: -1L
        if (intent?.action == STOP) {
            controller.stopDevice(session)
            if (active == session || active == -1L) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        try {
            val title = localText("Распознавание музыки", "Music recognition", "Розпізнавання музики")
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    setShowBadge(false)
                })
            val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val open = PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), immutable)
            val stop = PendingIntent.getService(this, session.toInt(), Intent(this, RecognitionService::class.java)
                .setAction(STOP).putExtra("session", session), immutable)
            val notification = Notification.Builder(this, CHANNEL)
                .setContentTitle(title).setSmallIcon(R.drawable.ic_notification)
                .setContentText(localText("Слушаю звук приложений", "Listening to app audio", "Слухаю звук застосунків"))
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(null, appText(R.string.ui_cancel), stop).build()).build()
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            if (controller.serviceReady(session)) active = session else stopSelfResult(startId)
        } catch (_: RuntimeException) {
            controller.stopDevice(session, failed = true)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        controller.stopDevice(active, failed = true)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
