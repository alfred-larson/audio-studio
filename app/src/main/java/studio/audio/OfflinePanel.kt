package studio.audio

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
internal fun OfflineNotice(offline: OfflineAudio) {
    val active = offline.active
    val message = offline.message
    val failed = offline.failed
    LaunchedEffect(message, active) {
        if (message != null && active == null) {
            delay(if (failed == null) 3800 else 9000)
            offline.dismiss()
        }
    }
    if (active == null && message == null) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (active != null) {
            Column(Modifier.weight(1f)
                .clickable(onClickLabel = appText(R.string.ui_view_offline_copies)) { offline.opened = true }
                .padding(vertical = 7.dp)) {
                val count = if (offline.inQueue > 1) " · " + trackCountText(offline.inQueue) else ""
                if (offline.foregroundLimited) Text(appText(R.string.ui_keep_the_app_open_until_this_finishes),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                SongTitle(active.phase + count + " · " + active.track.title, fontSize = 12.sp)
                Spacer(Modifier.height(5.dp))
                if (active.knownSize) {
                    LinearProgressIndicator(progress = { active.progress }, modifier = Modifier.fillMaxWidth())
                } else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            IconButton(onClick = { offline.cancel(active.track.uri) }) {
                StudioIcon(Glyph.Close, appText(R.string.ui_cancel_save))
            }
        } else {
            val several = failed != null && offline.failureCount > 1
            val notice = if (several) appText(R.string.ui_couldnt_save) + trackCountText(offline.failureCount)
                else listOfNotNull(failed?.title, message).joinToString(" · ")
            Text(notice, Modifier.weight(1f),
                fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (several) {
                TextButton(onClick = { offline.opened = true; offline.dismiss() }) { Text(appText(R.string.ui_back_to_list)) }
            } else if (failed != null) {
                IconButton(onClick = { offline.add(listOf(failed)) }) { StudioIcon(Glyph.RestartAlt, appText(R.string.ui_try_again)) }
            }
            IconButton(onClick = offline::dismiss) { StudioIcon(Glyph.Close, appText(R.string.ui_dismiss_message)) }
        }
    }
}

@Composable
internal fun OfflineBatch(offline: OfflineAudio, tracks: List<LibraryTrack>, close: () -> Unit) {
    val candidates = tracks.filter { it.remote && !offline.saved(it) && !offline.queued(it) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_offline_panel_save_offline)) },
        text = {
            Text(appText(R.string.ui_to_download) + trackCountText(candidates.size) +
                appText(R.string.ui_copies_stay_in_the_app_wi_fi))
        },
        confirmButton = {
            TextButton(enabled = candidates.isNotEmpty(), onClick = {
                offline.add(candidates)
                close()
            }) { Text(appText(R.string.ui_save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_cancel)) } }
    )
}

@Composable
internal fun ColumnScope.OfflinePanel(vm: StudioViewModel, play: (PlayRequest) -> Unit) {
    val offline = vm.offline
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pending by remember(offline) { derivedStateOf { offline.queued } }
    val failures by remember(offline) { derivedStateOf { offline.failures } }
    val library = vm.playlist
    val tracks by remember(library) { derivedStateOf { library.filter(offline::saved) } }
    val space = Formatter.formatShortFileSize(context, offline.totalBytes)
    var confirm by remember { mutableStateOf(false) }
    fun close() { offline.opened = false }
    BackHandler(onBack = ::close)
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(appText(R.string.ui_delete_offline_copies)) },
        text = { Text(appText(R.string.ui_copies_use_links_playlists_and_your_open, space)) },
        confirmButton = {
            TextButton(onClick = { confirm = false; offline.clear() }) {
                Text(appText(R.string.ui_delete_copies), color = colors.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(appText(R.string.ui_cancel)) } }
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::close) { StudioIcon(Glyph.Back, appText(R.string.ui_back_to_my_music)) }
        TrackLabels(Modifier.weight(1f), appText(R.string.ui_offline_copies), trackCountText(offline.count) + " · " + space)
        if (offline.count > 0) IconButton(onClick = { confirm = true }) {
            StudioIcon(Glyph.Delete, appText(R.string.ui_delete_all_copies))
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        if (pending.isNotEmpty()) {
            item("notifications") { TransferNotifications() }
            item("pending") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(appText(R.string.ui_offline_panel_queued) + pending.size, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = offline::cancelAll) { Text(appText(R.string.ui_cancel_all)) }
                }
            }
            items(pending, key = { "wait:" + it.uri }) { song ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TrackLabels(Modifier.weight(1f), song.title, song.detail, scrollTitle = true)
                    IconButton(onClick = { offline.cancel(song.uri) }) { StudioIcon(Glyph.Close, appText(R.string.ui_stop_saving_this_track)) }
                }
            }
        }
        if (failures.isNotEmpty()) {
            item("rejected") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(appText(R.string.ui_offline_panel_not_saved) + failures.size, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    if (failures.size > 1) TextButton(onClick = offline::retryFailed) { Text(appText(R.string.ui_retry_all)) }
                }
            }
            items(failures, key = { "failure:" + it.track.uri }) { failure ->
                val song = failure.track
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SongTitle(song.title, style = MaterialTheme.typography.titleSmall)
                        Text(failure.reason, style = MaterialTheme.typography.bodySmall, color = colors.error)
                    }
                    IconButton(onClick = { offline.add(listOf(song)) }) {
                        StudioIcon(Glyph.RestartAlt, appText(R.string.ui_try_saving_again, song.title))
                    }
                    IconButton(onClick = { offline.clearFailure(song.uri) }) {
                        StudioIcon(Glyph.Close, appText(R.string.ui_dismiss_error_for, song.title))
                    }
                }
            }
        }
        if (tracks.isNotEmpty()) {
            item("play") {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val enabled = !vm.exporting && !vm.restoring
                    StudioButton(onClick = { vm.music.playAll(OPEN_ALBUM, false, tracks)?.let(play) },
                        enabled = enabled, modifier = Modifier.weight(1f).heightIn(min = 46.dp)) {
                        StudioIcon(Glyph.PlayArrow, null, Modifier.size(19.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(appText(R.string.ui_play_all))
                    }
                    IconButton(enabled = enabled,
                        onClick = { vm.music.playAll(OPEN_ALBUM, true, tracks)?.let(play) }) {
                        StudioIcon(Glyph.Shuffle, appText(R.string.ui_shuffle))
                    }
                }
            }
        } else if (pending.isEmpty() && failures.isEmpty()) item("empty") {
            Text(appText(R.string.ui_open_the_menu_on_a_network_track),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 14.dp))
        }
        items(tracks, key = { "saved:" + it.uri }) { song ->
            val selected = song.uri == vm.currentTrackUri
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .clickable(enabled = !vm.exporting && !vm.restoring) {
                        play(vm.music.choose(song, OPEN_ALBUM, tracks))
                    }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LibraryCover(vm, song.uri, selected)
                Spacer(Modifier.width(10.dp))
                val size = Formatter.formatShortFileSize(context, offline.bytes(song))
                TrackLabels(Modifier.weight(1f), song.title, listOf(size, song.detail).filter(String::isNotBlank).joinToString(" · "), selected, scrollTitle = true)
                IconButton(onClick = { offline.remove(song.uri) }, enabled = !offline.busy(song)) {
                    StudioIcon(Glyph.Remove, appText(R.string.ui_delete_copy_of, song.title))
                }
            }
        }
    }
}
