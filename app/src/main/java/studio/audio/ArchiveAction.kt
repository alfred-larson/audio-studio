package studio.audio

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ArchiveAction(vm: StudioViewModel, save: () -> Unit) {
    val region = vm.selection
    val cues = remember(vm.cues, region) { vm.cues.retained(region.cutAt, region.cutFrames) }
    val inSelection = cues.entries.any { it.frame > vm.start && it.frame < vm.end }
    var preview by remember(vm.source?.pcm) { mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    StudioButton(style = ButtonStyle.OUTLINE,
        onClick = { preview = true }, enabled = inSelection && !vm.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) {
        StudioIcon(Glyph.Bookmark, null, Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Text(appText(R.string.ui_split_at_markers), maxLines = 2)
    }
    if (!inSelection) Text(appText(R.string.ui_add_a_marker_inside_the_selection_to),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (!preview) return
    val config = vm.currentConfig(forExport = true)
    val pieces = remember(cues, config.params, config.start, config.end, config.keepTail) {
        wavePieces(cues, config.start, config.end, config.params, config.outputFrames)
    }
    val tooLarge = pieces.any { !it.fitsRiff }
    val size = Formatter.formatShortFileSize(LocalContext.current, config.outputFrames * 8L)
    StudioDialog(
        onDismissRequest = { preview = false },
        title = { Text(appText(R.string.ui_split_clips_at_markers)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 404.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(appText(R.string.ui_the_zip_includes_an_m3u8_playlist_and, pieces.size, size))
                }
                item {
                    Text(appText(R.string.ui_effects_and_speed_changes_continue_across_cuts),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (tooLarge) item {
                    Text(appText(R.string.ui_add_more_markers_to_split_clips_larger), color = MaterialTheme.colorScheme.error)
                }
                if (pieces.size < 2) item {
                    Text(appText(R.string.ui_move_the_markers_farther_apart_within_the), color = MaterialTheme.colorScheme.error)
                }
                items(pieces, key = { it.file }) { part ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SongTitle(part.file, Modifier.weight(1f), fontSize = 14.sp)
                        Text(formatTime(part.frames), fontFamily = LocalNumericFont.current, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !tooLarge && pieces.size > 1 && !vm.busy,
                onClick = { preview = false; save() }
            ) { Text(appText(R.string.ui_save_zip)) }
        },
        dismissButton = { TextButton(onClick = { preview = false }) { Text(appText(R.string.ui_cancel)) } }
    )
}
