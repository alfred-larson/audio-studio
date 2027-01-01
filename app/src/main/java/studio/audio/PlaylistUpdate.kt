package studio.audio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun PlaylistUpdate(imports: LibraryImports, change: PlaylistChange) {
    val colors = MaterialTheme.colorScheme
    val newer = change.newEntries
    var exact by remember(change) { mutableStateOf(false) }
    val applyAll = exact || newer.isEmpty()
    val missing = change.missing
    val skipped = change.received.skipped
    StudioDialog(
        onDismissRequest = imports::dismissReview,
        title = { Text(appText(R.string.ui_update_playlist)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(change.current.name, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(change.host + " · " + trackCountText(change.count),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                HorizontalDivider()
                if (newer.isNotEmpty()) {
                    Text(appText(R.string.ui_new_tracks) + newer.size, color = colors.primary,
                        style = MaterialTheme.typography.titleSmall)
                    for (entry in newer.take(4)) {
                        SongTitle(entry.track.title)
                    }
                    if (newer.size > 4) Text(appText(R.string.ui_more) + trackCountText(newer.size - 4),
                        color = colors.onSurfaceVariant)
                }
                if (missing > 0) Text(appText(R.string.ui_missing_from_source) + trackCountText(missing),
                    color = colors.onSurfaceVariant)
                if (skipped > 0) Text(appText(R.string.ui_skipped_links, skipped), color = colors.error)
                if (newer.isEmpty() && missing == 0) Text(appText(R.string.ui_the_track_order_changed_at_the_source))
                if (newer.isNotEmpty()) {
                    ToggleRow(appText(R.string.ui_match_tracks_and_order), exact) { exact = it }
                }
                Text(
                    when {
                        !applyAll -> appText(R.string.ui_new_tracks_go_at_the_end_existing)
                        missing > 0 -> appText(R.string.ui_tracks_missing_from_the_source_will_leave)
                        else -> appText(R.string.ui_track_order_will_match_the_source)
                    },
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            StudioButton(onClick = { imports.update(exact = applyAll) }, enabled = !imports.working) {
                Text(when {
                    !applyAll -> appText(R.string.ui_add_new_tracks)
                    missing > 0 -> appText(R.string.ui_match_tracks)
                    else -> appText(R.string.ui_refresh)
                })
            }
        },
        dismissButton = { TextButton(onClick = imports::dismissReview) { Text(appText(R.string.ui_cancel)) } }
    )
}
