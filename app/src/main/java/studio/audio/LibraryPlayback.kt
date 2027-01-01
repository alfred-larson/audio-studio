package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun LibraryHeading(
    vm: StudioViewModel,
    count: String,
    downloads: Boolean,
    pin: (Boolean) -> Unit,
    dismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val usable = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale
    val stay = vm.keepBrowsing
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(appText(R.string.ui_music), fontSize = (if (usable < 310) 20 else 24).sp,
            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            letterSpacing = (-.65).sp, modifier = Modifier.weight(1f))
        if (usable > if (downloads) 355 else 308) {
            Text(count, fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        if (downloads) {
            IconButton(onClick = { vm.offline.opened = true }) {
                StudioIcon(Glyph.Download, appText(R.string.ui_offline_copies))
            }
        }
        IconToggleButton(
            checked = stay,
            onCheckedChange = pin,
            modifier = Modifier.semantics {
                stateDescription = if (stay) appText(R.string.ui_the_list_will_stay_open_when_a)
                    else appText(R.string.ui_the_list_will_close_when_a_track)
            }
        ) {
            val bg = if (stay) colors.primary else Color.Transparent
            val ink = if (stay) colors.onPrimary else colors.onSurfaceVariant
            val badge = if (stay && LocalAppearance.current.liquidGlass)
                Modifier.insetGlass(bg.copy(LocalAppearance.current.actionTint)) else Modifier.background(bg)
            Box(Modifier.size(34.dp).clip(MaterialTheme.shapes.medium).then(badge),
                contentAlignment = Alignment.Center) {
                StudioIcon(Glyph.Pin, if (stay) appText(R.string.ui_unpin_music) else appText(R.string.ui_pin_music),
                    Modifier.size(20.dp).rotate(if (stay) 0f else 35f), ink)
            }
        }
        IconButton(onClick = dismiss) { StudioIcon(Glyph.Close, appText(R.string.ui_close_music)) }
    }
}

/** Progress reads occur only during drawing. Browsing a long list must not
 * recompose the library, a filter, or any rows at audio frame rate. */
@Composable
private fun MiniProgress(vm: StudioViewModel) {
    val position = remember { mutableLongStateOf(vm.playerPosition()) }
    val start = vm.start
    val end = vm.end
    val playing = vm.playing
    LaunchedEffect(playing, start, end, vm.cursor, vm.source?.pcm) {
        position.longValue = vm.playerPosition()
        while (playing) withFrameNanos {
            position.longValue = vm.playerPosition()
        }
    }
    val ink = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(3.dp)) {
        val ratio = (position.longValue - start).toFloat() / (end - start).coerceAtLeast(1L)
        drawRect(ink.copy(alpha = .14f))
        drawRect(ink, size = Size(size.width * ratio.coerceIn(0f, 1f), size.height))
    }
}

@Composable
internal fun LibraryPlayback(vm: StudioViewModel, listen: () -> Unit, edit: () -> Unit) {
    val pending = vm.pendingTrack
    val source = vm.source
    if (pending == null && source == null) return
    val colors = MaterialTheme.colorScheme
    val compact = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 340
    val enabled = !vm.busy && source != null
    val loading = vm.loadProgress
    val title = pending?.title ?: vm.artwork.title ?: source?.name?.withoutAudioExtension().orEmpty()
    val subtitle = if (pending != null) loading?.stage ?: appText(R.string.ui_opening_file)
        else vm.artwork.artist ?: vm.currentTrack?.subtitle?.takeIf(String::isNotEmpty) ?: "Audio Studio"

    Surface(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).insetGlass(colors.primary.copy(.16f)),
        shape = MaterialTheme.shapes.medium,
        color = if (LocalAppearance.current.liquidGlass) Color.Transparent else colors.primaryContainer,
        contentColor = colors.onPrimaryContainer
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, top = 4.dp, bottom = 4.dp, end = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.weight(1f)
                        .clickable(enabled, onClickLabel = appText(R.string.ui_open_player), role = Role.Button, onClick = listen)
                        .padding(start = if (compact) 10.dp else 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!compact) {
                        if (pending == null) LibraryCover(vm, vm.currentTrackUri.orEmpty(), true, 44.dp)
                        else GeneratedCover(pending.uri, Modifier.size(44.dp))
                        Spacer(Modifier.width(10.dp))
                    }
                    TrackLabels(Modifier.weight(1f), title, subtitle, scrollTitle = true)
                }
                if (loading != null) {
                    IconButton(onClick = vm::cancel) {
                        StudioIcon(Glyph.Close, appText(R.string.ui_cancel_download), Modifier.size(21.dp))
                    }
                } else {
                    IconButton(onClick = edit, enabled = enabled) {
                        StudioIcon(Glyph.Tune, appText(R.string.ui_open_editor), Modifier.size(21.dp))
                    }
                }
                StudioActionButton(enabled = enabled || vm.loading, onClick = vm::togglePlay, playing = vm.shouldPlay) {
                    StudioIcon(if (vm.shouldPlay) Glyph.Pause else Glyph.PlayArrow,
                        if (vm.shouldPlay) appText(R.string.ui_pause) else appText(R.string.ui_cue_sheet_play), Modifier.size(24.dp))
                }
                IconButton(enabled = vm.nextAvailable && (!vm.busy || vm.loading), onClick = vm::nextTrack) {
                    StudioIcon(Glyph.SkipNext, appText(R.string.ui_next_track))
                }
            }
            if (pending == null) MiniProgress(vm)
            else LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
        }
    }
}
