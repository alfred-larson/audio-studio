package studio.audio

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal enum class BackdropKind { PHOTO, VIDEO }

// Identity distinguishes two attempts to open the very same document.
internal class BackdropMedia(val kind: BackdropKind, val uri: Uri)

/** The system picker grants read access to a single item. Commit a replacement
 * only once the renderer has displayed it, keeping the previous choice on failure. */
internal class BackdropStore(context: Context) {
    private val prefs = context.getSharedPreferences("studio-backdrop", Context.MODE_PRIVATE)
    private val resolver = context.contentResolver
    private val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private var saved = prefs.getString("uri", null)?.let { text ->
        val kind = BackdropKind.entries.find { it.name == prefs.getString("kind", null) }
        val uri = Uri.parse(text)
        if (kind != null && valid(uri)) BackdropMedia(kind, uri) else null
    }
    private var ownsGrant = prefs.getBoolean("own_grant", false)
    var selected by mutableStateOf(saved)
        private set
    var unavailable by mutableStateOf(false)
        private set

    private fun valid(uri: Uri) = uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank()

    fun choose(kind: BackdropKind, uri: Uri) {
        unavailable = !valid(uri)
        if (!unavailable) selected = BackdropMedia(kind, uri)
    }

    fun useTheme() {
        val old = saved
        saved = null
        selected = null
        unavailable = false
        prefs.edit().clear().apply()
        if (old != null && ownsGrant) release(old.uri)
        ownsGrant = false
    }

    fun failed(media: BackdropMedia) {
        if (selected !== media) return
        if (media === saved) useTheme() else selected = saved
        unavailable = true
    }

    fun shown(media: BackdropMedia) {
        if (selected !== media || media === saved) return
        val old = saved
        val same = old?.uri == media.uri
        val own = try {
            when {
                same -> ownsGrant
                resolver.persistedUriPermissions.any { it.uri == media.uri && it.isReadPermission } -> false
                else -> {
                    resolver.takePersistableUriPermission(media.uri, read)
                    true
                }
            }
        } catch (_: Exception) {
            failed(media)
            return
        }
        prefs.edit().putString("uri", media.uri.toString()).putString("kind", media.kind.name)
            .putBoolean("own_grant", own).apply()
        if (!same && old != null && ownsGrant) release(old.uri)
        ownsGrant = own
        saved = media
    }

    private fun release(uri: Uri) {
        runCatching { resolver.releasePersistableUriPermission(uri, read) }
    }
}

/** Fraction of the source sampled on each axis for a centered, edge-to-edge crop. */
internal fun backdropCrop(sourceAspect: Float, outputAspect: Float, crop: FloatArray) {
    require(sourceAspect > 0f && sourceAspect.isFinite() && outputAspect > 0f && outputAspect.isFinite())
    crop[0] = minOf(1f, outputAspect / sourceAspect)
    crop[1] = minOf(1f, sourceAspect / outputAspect)
}
