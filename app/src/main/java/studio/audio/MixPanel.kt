package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
private fun mixTracks(vm: StudioViewModel, style: MixStyle, variation: Int): List<LibraryTrack>? {
    val book = vm.music.book
    val recent = vm.music.recent
    val today = LocalDate.now().toEpochDay()
    val copies = if (style == MixStyle.OFFLINE) vm.offline.offlineKeys else emptySet()
    // Tapping a heart on a row must not reorder the sheet under a finger.
    // Rebuild on refresh, mode changes, additions/removals or a new day.
    val result = remember(book.tracks, style, today, variation, copies) {
        mutableStateOf<List<LibraryTrack>?>(null)
    }
    LaunchedEffect(result) {
        result.value = withContext(Dispatchers.Default) {
            val seed = (today shl 32) xor variation.toLong()
            libraryMix(style, book.tracks, book.liked, recent, seed, copies) { ensureActive() }
        }
    }
    return result.value
}

private fun mixRequest(type: MixStyle, songs: List<LibraryTrack>, index: Int = 0) =
    PlayRequest(songs[index], TrackQueue(OPEN_ALBUM, mix = type), songs, cycle = true)

@Composable
internal fun HomeMix(vm: StudioViewModel, open: () -> Unit, play: (PlayRequest) -> Unit) {
    val songs = mixTracks(vm, MixStyle.DAILY, 0).orEmpty()
    val colors = MaterialTheme.colorScheme
    val flat = LocalVisualMode.current.simple
    val tiny = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 285f
    val base = colors.primaryContainer
    val surface = if (flat) Modifier.background(base) else Modifier.background(Brush.horizontalGradient(
        listOf(lerp(base, colors.primary, .24f), base, lerp(base, colors.surface, .43f))))
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).then(surface)
            .clickable(onClickLabel = appText(R.string.ui_open_mixes), role = Role.Button, onClick = open)
            .padding(start = if (tiny) 13.dp else 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!tiny) {
            if (flat || songs.isEmpty()) {
                Box(Modifier.size(58.dp).background(colors.primary, CircleShape), contentAlignment = Alignment.Center) {
                    StudioIcon(Glyph.AutoAwesome, null, Modifier.size(27.dp), colors.onPrimary)
                }
            } else {
                Box(Modifier.size(78.dp, 66.dp), contentAlignment = Alignment.CenterStart) {
                    for (i in minOf(2, songs.lastIndex) downTo 0) {
                        Box(Modifier.offset(x = (i * 11).dp).rotate((i - 1) * 8f)) {
                            LibraryCover(vm, songs[i].uri, false, 55.dp, badge = false)
                        }
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(appText(R.string.ui_my_mix), color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold,
                fontSize = 19.sp, letterSpacing = (-.4).sp, lineHeight = 23.sp)
            val summary = if (songs.isEmpty()) appText(R.string.ui_creating_mix) else trackCountText(songs.size) + appText(R.string.ui_for_today)
            Text(summary, color = colors.onPrimaryContainer.copy(.85f), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(7.dp))
        FilledIconButton(enabled = !vm.busy && songs.isNotEmpty(), modifier = Modifier.size(48.dp),
            onClick = { play(mixRequest(MixStyle.DAILY, songs)) }) {
            StudioIcon(Glyph.PlayArrow, appText(R.string.ui_play_my_mix), Modifier.size(28.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MixPanel(vm: StudioViewModel, close: () -> Unit, play: (PlayRequest) -> Unit) {
    var style by rememberSaveable { mutableStateOf(MixStyle.DAILY) }
    var variation by rememberSaveable { mutableIntStateOf(0) }
    val tracks = mixTracks(vm, style, variation)
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    var saving by remember { mutableStateOf<List<LibraryTrack>?>(null) }
    saving?.let { ChoosePlaylistDialog(vm.music, it) { saving = null } }
    fun start(index: Int) {
        if (tracks.isNullOrEmpty() || vm.busy) return
        close()
        play(mixRequest(style, tracks, index))
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ListeningSheetBars()
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(.91f)
                .nestedScroll(LibraryScrollBoundary).draggable(rememberDraggableState { }, Orientation.Vertical)
                .navigationBarsPadding().padding(horizontal = 18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_mixes), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                IconButton(onClick = { variation++; list.requestScrollToItem(0) }, enabled = !tracks.isNullOrEmpty()) {
                    StudioIcon(Glyph.Refresh, appText(R.string.ui_create_again))
                }
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_mixes)) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (choice in MixStyle.entries) {
                    FilterChip(selected = style == choice, onClick = {
                        if (style != choice) {
                            style = choice
                            variation = 0
                            list.requestScrollToItem(0)
                        }
                    }, label = { Text(choice.title) })
                }
            }
            PlaylistNotice(vm.music)
            if (tracks == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 12.dp))
                return@Column
            }
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp)) {
                item("summary") {
                    Text(when {
                        style == MixStyle.OFFLINE && tracks.isEmpty() ->
                            appText(R.string.ui_tracks_on_this_device_projects_in_my)
                        style == MixStyle.OFFLINE -> appText(R.string.ui_only_tracks_on_this_device_projects_and)
                        style == MixStyle.REDISCOVER && vm.music.recent.enabled ->
                            appText(R.string.ui_starts_with_tracks_outside_your_recent_plays)
                        style == MixStyle.REDISCOVER -> appText(R.string.ui_starts_with_tracks_outside_your_favorites_listening)
                        else -> appText(R.string.ui_favorites_more_by_the_same_artists_and)
                    }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 10.dp))
                    if (tracks.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                            StudioButton({ start(0) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = !vm.busy) {
                                StudioIcon(Glyph.PlayArrow, null, Modifier.size(21.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(appText(R.string.ui_mix_panel_play) + tracks.size)
                            }
                            OutlinedIconButton(onClick = { saving = tracks }, modifier = Modifier.size(48.dp)) {
                                StudioIcon(Glyph.QueueMusic, appText(R.string.ui_save_to_playlist))
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                itemsIndexed(tracks, key = { _, song -> song.uri }) { i, song ->
                    val current = song.uri == vm.currentTrackUri && vm.source != null
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                        .clickable(enabled = !vm.busy, onClickLabel = appText(R.string.ui_play)) { start(i) }
                        .heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
                        LibraryCover(vm, song.uri, current)
                        Spacer(Modifier.width(12.dp))
                        TrackLabels(Modifier.weight(1f), song.title, song.detail, current, scrollTitle = true)
                        LikeButton(vm.music, song)
                    }
                }
            }
        }
    }
}
