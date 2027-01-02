package studio.audio

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
private fun InfoCell(label: String, value: String, glyph: Glyph, open: (() -> Unit)? = null) {
    if (value.isBlank()) return
    val scheme = MaterialTheme.colorScheme
    val action = if (open == null) Modifier else Modifier.clip(MaterialTheme.shapes.medium)
        .clickable(onClickLabel = appText(R.string.ui_all_tracks), role = Role.Button, onClick = open)
    Row(Modifier.fillMaxWidth().then(action).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        StudioIcon(glyph, null, Modifier.size(22.dp), scheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
        if (open != null) StudioIcon(Glyph.Forward, null, Modifier.size(19.dp), scheme.primary)
    }
}

@Composable
private fun TrackFacts(vm: StudioViewModel, song: LibraryTrack, current: Boolean, section: (TrackSection) -> Unit) {
    val audio = if (current) vm.source else null
    val art = if (audio != null) vm.sourceArtwork else null
    val complete = audio != null && !vm.streaming
    val context = LocalContext.current
    val bytes = if (complete) key(audio.original) {
        val length by produceState(0L) {
            value = withContext(Dispatchers.IO) { audio.original.length() }
        }
        length
    } else 0L
    InfoCell(appText(R.string.ui_artist), song.artist, Glyph.Headphones) { section(TrackSection.ARTIST) }
    InfoCell(appText(R.string.ui_album), song.album, Glyph.Album) { section(TrackSection.ALBUM) }
    val source = listOf(song.origin(), song.credit,
        if (song.remote && vm.offline.saved(song)) appText(R.string.ui_saved_offline) else "")
        .filter(String::isNotBlank).joinToString(" · ")
    InfoCell(appText(R.string.ui_source), source, Glyph.Library)
    val recording = (audio?.name ?: song.name).mediaLabel(220)
    val info = listOfNotNull(
        recording.takeIf { it.isNotBlank() && it != song.title },
        art?.year,
        song.number.takeIf { it > 0 }?.let { "№ $it" },
        if (bytes > 0) Formatter.formatShortFileSize(context, bytes) else null
    ).joinToString(" · ")
    InfoCell(appText(R.string.ui_recording), info, Glyph.AudioFile)
    if (complete) {
        val format = listOfNotNull(
            art?.sampleRate?.let { rate ->
                val khz = String.format(Locale.ROOT, "%.3f", rate / 1000.0).trimEnd('0').trimEnd('.').replace('.', ',')
                appText(R.string.ui_khz, khz)
            },
            art?.sourceBits?.let { appText(R.string.ui_bit, it) },
            art?.averageBitrate?.let(::audioKbps)?.let { appText(R.string.ui_track_details_kbps, it) }
        ).joinToString(" · ")
        InfoCell(appText(R.string.ui_original_file), format, Glyph.Equalizer)
        val rendered = vm.currentConfig().outputFrames
        InfoCell(appText(R.string.ui_original_duration), formatTime(audio.frames), Glyph.AccessTime)
        if (rendered != audio.frames) InfoCell(appText(R.string.ui_after_edits), formatTime(rendered), Glyph.ContentCut)
    } else {
        InfoCell(appText(R.string.ui_track_details_duration), durationLabel(song.seconds), Glyph.AccessTime)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackDetails(
    vm: StudioViewModel, selected: LibraryTrack, dismiss: () -> Unit, play: (PlayRequest) -> Unit
) {
    val book = vm.music.book
    val entry = book.byId[selected.uri] ?: selected
    val audio = vm.source
    val current = audio != null && (entry.uri.isEmpty() || vm.currentTrackUri == entry.uri)
    val art = if (current) vm.artwork else null
    val track = remember(entry, art, audio?.frames, vm.streaming) {
        if (art == null || audio == null || vm.streaming) entry else
            ReadTags(art.title, art.artist, art.album, art.trackNumber, audio.frames).applyTo(entry)
    }
    val colors = MaterialTheme.colorScheme
    var section by rememberSaveable(selected.uri) { mutableStateOf(TrackSection.INFO) }
    fun close() {
        if (section == TrackSection.INFO) dismiss() else section = TrackSection.INFO
    }
    val group = if (section != TrackSection.INFO) {
        val result = remember(track, section, book.tracks, book.preview) { mutableStateOf<List<LibraryTrack>?>(null) }
        LaunchedEffect(result) {
            result.value = withContext(Dispatchers.Default) {
                tracksFrom(track, section, book.tracks, book.preview) { ensureActive() }
            }
        }
        result.value
    } else emptyList()
    val open: (PlayRequest) -> Unit = { dismiss(); play(it) }
    StudioSheet(onDismissRequest = dismiss) {
        BackHandler(section != TrackSection.INFO, onBack = ::close)
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).nestedScroll(LibraryScrollBoundary)
            .draggable(rememberDraggableState { }, Orientation.Vertical)
            .navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (section != TrackSection.INFO) IconButton(onClick = ::close) {
                    StudioIcon(Glyph.Back, appText(R.string.ui_back_to_track_info))
                }
                Text(when (section) {
                    TrackSection.INFO -> appText(R.string.ui_track_info)
                    TrackSection.ARTIST -> appText(R.string.ui_artist)
                    TrackSection.ALBUM -> appText(R.string.ui_album)
                }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = dismiss) { StudioIcon(Glyph.Close, appText(R.string.ui_close_track_info)) }
            }
            key(section) {
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 20.dp)) {
                    item("hero") {
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            LibraryCover(vm, entry.uri, current, 88.dp, badge = false)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(when (section) {
                                    TrackSection.INFO -> track.title
                                    TrackSection.ARTIST -> track.artist
                                    TrackSection.ALBUM -> track.album
                                }, fontSize = 21.sp, lineHeight = 24.sp, letterSpacing = (-.4).sp,
                                    fontWeight = FontWeight.Bold)
                                if (section != TrackSection.INFO && group != null) {
                                    Text(trackCountText(group.size), style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant)
                                }
                            }
                            if (track.uri.isNotBlank() && section == TrackSection.INFO) LikeButton(vm.music, track)
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                    if (section == TrackSection.INFO) {
                        val file = when {
                            current && audio != null && !vm.streaming && !vm.loading ->
                                RecognitionFile.Editor(audio, track.title)
                            track.uri.startsWith("content://") ->
                                RecognitionFile.Document(android.net.Uri.parse(track.uri), track.title)
                            else -> null
                        }
                        if (file != null) {
                            item("identify") {
                                ActionItem(recognitionTitle(), Glyph.GraphicEq) {
                                    dismiss()
                                    vm.recognition.open(file)
                                }
                            }
                        }
                        item("info") { TrackFacts(vm, track, current) { section = it } }
                    } else if (group == null) {
                        item("loading") { StudioProgress(Modifier.fillMaxWidth()) }
                    } else {
                        item("options") {
                            Text(if (group.isEmpty()) appText(R.string.ui_no_matches_in_your_library_or_queue)
                                else appText(R.string.ui_from_my_music_and_the_current_queue),
                                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 10.dp))
                            if (group.isNotEmpty()) TrackSetControls(vm, group, open)
                        }
                        itemsIndexed(group, key = { _, row -> row.uri }) { i, _ ->
                            PlayableSong(vm, group, i, open)
                        }
                    }
                }
            }
        }
    }
}
