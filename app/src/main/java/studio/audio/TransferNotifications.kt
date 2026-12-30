package studio.audio

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Offer an opt-in only from the copy queue. Starting a transfer or playing a
 * track does not itself open a notification permission dialog. */
@Composable
internal fun TransferNotifications() {
    val context = LocalContext.current
    val notifications = remember(context) { context.getSystemService(NotificationManager::class.java) }
    var enabled by remember { mutableStateOf(notifications.areNotificationsEnabled()) }
    var requested by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        enabled = allowed
        requested = true
    }
    LifecycleResumeEffect(context) {
        enabled = notifications.areNotificationsEnabled()
        onPauseOrDispose { }
    }
    if (!enabled) TextButton(onClick = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requested) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            val settings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            if (settings.resolveActivity(context.packageManager) != null) context.startActivity(settings)
        }
    }) {
        Text(if (requested) appText(R.string.ui_notification_settings) else appText(R.string.ui_show_progress_in_notifications))
    }
}
