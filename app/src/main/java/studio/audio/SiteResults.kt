package studio.audio

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.flow.first

internal const val SITE_PREVIEW_COUNT = 3

@Composable
internal fun SiteTitle(title: String, more: (() -> Unit)? = null) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth.value / LocalDensity.current.fontScale < 350f
        Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (more != null) {
                val label = appText(R.string.ui_all_results)
                TextButton(onClick = more, modifier = Modifier.semantics { contentDescription = "$label · $title" }) {
                    if (compact) {
                        Text(appText(R.string.ui_all))
                        Spacer(Modifier.width(4.dp))
                        StudioIcon(Glyph.Forward, null, Modifier.size(16.dp))
                    } else Text(label)
                }
            }
        }
    }
}

@Composable
internal fun SitePaging(attempt: SiteLookup.Attempt, list: LazyListState) {
    val reply = attempt.reply
    if (reply.loading || reply.issue != null || reply.next == null || reply.rows.isEmpty()) return
    LaunchedEffect(attempt, reply.next, list) {
        val tail = reply.rows.takeLast(4).map { it.key }.toSet()
        snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key in tail } }.first { it }
        attempt.load()
    }
}

internal fun LazyListScope.siteGroup(
    attempt: SiteLookup.Attempt, compact: Boolean, expand: (SearchSite) -> Unit, stop: () -> Unit
) {
    val reply = attempt.reply
    val site = attempt.site
    val more = compact && reply.rows.size > SITE_PREVIEW_COUNT
    item("title/$site") {
        SiteTitle(site.label, if (more) ({ expand(site) }) else null)
    }
    items(if (compact) reply.rows.take(SITE_PREVIEW_COUNT) else reply.rows,
        key = { it.key }, contentType = { "site-track" }) { track ->
        SiteSongRow(track, stop)
    }
    if (!more && (reply.loading || reply.issue != null || reply.rows.isEmpty())) item("status/$site") {
        when {
            reply.loading -> SiteProgress(attempt::cancel)
            reply.issue != null -> {
                val message = when (reply.issue) {
                    SiteIssue.CANCELED -> R.string.ui_operation_canceled
                    SiteIssue.TIMEOUT -> R.string.ui_site_timeout
                    SiteIssue.FAILED -> R.string.ui_search_failed
                }
                SiteNotice(appText(message), reply.issue != SiteIssue.CANCELED, attempt::load)
            }
            else -> Text(appText(R.string.ui_no_matches), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun SiteProgress(cancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        LinearProgressIndicator(Modifier.weight(1f))
        TextButton(onClick = cancel) { Text(appText(R.string.ui_cancel)) }
    }
}

@Composable
internal fun SiteNotice(message: String, error: Boolean, retry: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (retry != null) TextButton(onClick = retry) { Text(appText(R.string.ui_try_again)) }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SiteSongRow(track: SiteTrack, stop: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme
    val label = track.site.label
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
        .combinedClickable(role = Role.Button, onClickLabel = appText(R.string.ui_open_site_track, label),
            onLongClickLabel = appText(R.string.ui_copy_track_link), onLongClick = {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText(track.title, track.page))
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context,
                    appText(R.string.ui_track_link_copied), Toast.LENGTH_SHORT).show()
            }, onClick = {
                stop()
                try {
                    uriHandler.openUri(track.page)
                } catch (_: Exception) {
                    Toast.makeText(context, appText(R.string.ui_couldnt_open_site, label), Toast.LENGTH_SHORT).show()
                }
            }).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        MusicCover(46.dp, current = false, playing = false) {
            GeneratedCover(track.key, Modifier.fillMaxSize())
            if (track.artwork != null) {
                AsyncImage(track.artwork, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
            SongTitle(track.title, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
            if (track.artist.isNotBlank()) Text(track.artist, color = colors.onSurfaceVariant, fontSize = 12.sp,
                lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (track.detail.isNotBlank()) Text(track.detail, color = colors.onSurfaceVariant, fontSize = 11.sp,
                lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        StudioIcon(Glyph.OpenInNew, null, Modifier.padding(horizontal = 12.dp).size(20.dp), colors.primary)
    }
}
