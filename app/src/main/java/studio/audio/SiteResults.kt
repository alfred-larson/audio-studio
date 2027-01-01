package studio.audio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    attempt: SiteLookup.Attempt, compact: Boolean, expand: (SearchSite) -> Unit,
    row: @Composable (SiteTrack, Int, Int) -> Unit
) {
    val reply = attempt.reply
    val site = attempt.site
    val more = compact && reply.rows.size > SITE_PREVIEW_COUNT
    item("title/$site") {
        SiteTitle(site.label, if (more) ({ expand(site) }) else null)
    }
    val tracks = if (compact) reply.rows.take(SITE_PREVIEW_COUNT) else reply.rows
    itemsIndexed(tracks, key = { _, track -> track.key }, contentType = { _, _ -> "site-track" }) { i, track ->
        row(track, i, tracks.size)
    }
    if (!more && (reply.loading || reply.issue != null || reply.rows.isEmpty())) item("status/$site") {
        when {
            reply.loading -> {
                if (reply.retrying) Text(soundCloudRetryLabel, style = MaterialTheme.typography.bodyMedium)
                SiteProgress(attempt::cancel)
            }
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
        StudioProgress(Modifier.weight(1f))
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
