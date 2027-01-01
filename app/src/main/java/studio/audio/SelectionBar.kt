package studio.audio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SelectionBar(
    vm: StudioViewModel, group: String, rows: List<LibraryTrack>, selection: TrackSelection,
    update: (TrackSelection?) -> Unit, play: (PlayRequest) -> Unit
) {
    val shelf = vm.music
    val songs = remember(selection, rows) { selection.chosen(rows) }
    val count = songs.size
    val full = count > 0 && count == rows.size
    val width = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale
    val compact = width < 368f
    val short = LocalConfiguration.current.screenHeightDp / LocalDensity.current.fontScale < 540
    var actions by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }
    val duration = remember(songs) {
        if (songs.any { it.seconds <= 0 }) "" else
            durationLabel(songs.sumOf { it.seconds.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }
    fun close() { update(null) }
    BackHandler(!choose && !offline && !actions) { close() }
    if (choose) ChoosePlaylistDialog(shelf, songs) { choose = false }
    if (offline) OfflineBatch(vm.offline, songs) { offline = false }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::close) { StudioIcon(Glyph.Close, appText(R.string.ui_finish_selecting)) }
        val label = appText(R.string.ui_of, count, rows.size)
        TrackLabels(Modifier.weight(1f).semantics { contentDescription = appText(R.string.ui_selection_bar_selected, label) },
            if (width < 295) count.toString() else label, duration)
        IconButton(onClick = {
            update(if (full) TrackSelection() else selection.all(rows))
        }, enabled = rows.isNotEmpty()) {
            StudioIcon(if (full) Glyph.Deselect else Glyph.SelectAll, if (full) appText(R.string.ui_deselect) else appText(R.string.ui_select_all))
        }
        if (!compact) {
            IconButton(onClick = { choose = true }, enabled = count > 0) {
                StudioIcon(Glyph.QueueMusic, appText(R.string.ui_catalog_panel_add_to_playlist))
            }
        }
        StudioActionButton(onClick = {
            shelf.playAll(OPEN_ALBUM, false, songs)?.let { close(); play(it) }
        }, enabled = count > 0 && !vm.exporting && !vm.restoring) {
            StudioIcon(Glyph.PlayArrow, appText(R.string.ui_play_selection))
        }
        Box {
            IconButton(onClick = { actions = true }, enabled = count > 0) {
                StudioIcon(Glyph.More, appText(R.string.ui_selection_options))
            }
            StudioMenu(expanded = actions, onDismissRequest = { actions = false }) {
                if (compact) ActionItem(appText(R.string.ui_catalog_panel_add_to_playlist), Glyph.QueueMusic) { actions = false; choose = true }
                ActionItem(appText(R.string.ui_selection_bar_play_next), Glyph.NextInQueue, songs.any { it.uri != vm.currentTrackUri }) {
                    actions = false
                    shelf.enqueue(songs, vm.currentTrackUri)
                    close()
                }
                if (songs.any { it.uri !in shelf.book.liked }) {
                    ActionItem(appText(R.string.ui_add_to_favorites), Glyph.Favorite) {
                        actions = false
                        shelf.addTo(FAVORITES, songs.filterNot { it.uri in shelf.book.liked })
                        close()
                    }
                }
                if (songs.any { it.uri !in shelf.book.byId }) {
                    ActionItem(appText(R.string.ui_add_to_my_music), Glyph.Library) {
                        actions = false
                        shelf.addTo(ALL_MUSIC, songs)
                        close()
                    }
                } else if (songs.any { it.remote && !vm.offline.saved(it) && !vm.offline.queued(it) }) {
                    ActionItem(appText(R.string.ui_save_offline), Glyph.Download, vm.offline.ready) {
                        actions = false
                        offline = true
                    }
                }
                if (group == FAVORITES || shelf.book.lists.any { it.id == group }) {
                    HorizontalDivider()
                    ActionItem(if (group == FAVORITES) appText(R.string.ui_remove_from_favorites) else appText(R.string.ui_remove_from_playlist), Glyph.Remove) {
                        actions = false
                        shelf.removeSelected(group, songs)
                        close()
                    }
                }
            }
        }
    }
    if (!short && count == 1 && rows.size > 2) {
        Text(appText(R.string.ui_touch_and_hold_another_track_to_select), Modifier.padding(bottom = 6.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
