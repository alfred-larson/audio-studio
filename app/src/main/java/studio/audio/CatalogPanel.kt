package studio.audio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun LibraryQuery(
    value: String, update: (String) -> Unit, placeholder: String,
    close: (() -> Unit)? = null, filters: (() -> Unit)? = null,
    collection: (() -> Unit)? = null, focusOnOpen: Boolean = false,
    maxLength: Int = 180, recognize: (() -> Unit)? = null, submit: (() -> Unit)? = null
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(close != null) {
        if (close != null || focusOnOpen) focus.requestFocus()
    }
    val keyboard = LocalSoftwareKeyboardController.current
    fun search() {
        keyboard?.hide()
        if (value.isNotBlank()) submit?.invoke()
    }
    val colors = MaterialTheme.colorScheme
    val glass = LocalAppearance.current.liquidGlass
    val expressive = LocalAppearance.current.expressive
    OutlinedTextField(
        value = value, onValueChange = { update(it.take(maxLength)) },
        singleLine = true,
        placeholder = { Text(placeholder, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = {
            when {
                close != null -> IconButton(onClick = { keyboard?.hide(); close() }) {
                    StudioIcon(Glyph.Back, appText(R.string.ui_close_search))
                }
                filters != null -> IconButton(onClick = { keyboard?.hide(); filters() }) {
                    StudioIcon(Glyph.Tune, appText(R.string.ui_search_sources))
                }
                else -> StudioIcon(Glyph.Search, null)
            }
        },
        trailingIcon = if (value.isNotEmpty()) ({
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { update("") }) { StudioIcon(Glyph.Close, appText(R.string.ui_clear_search), Modifier.size(20.dp)) }
                if (submit != null) {
                    StudioActionButton(onClick = ::search, enabled = value.isNotBlank(), modifier = Modifier.padding(end = 4.dp)) {
                        StudioIcon(Glyph.Forward, appText(R.string.ui_search), Modifier.size(21.dp))
                    }
                }
            }
        }) else if (recognize != null) ({
            StudioActionButton(onClick = { keyboard?.hide(); recognize() },
                modifier = Modifier.padding(end = 4.dp).size(44.dp)) {
                StudioIcon(Glyph.Mic, recognitionTitle(), Modifier.size(23.dp))
            }
        }) else if (collection != null) ({
            IconButton(onClick = { keyboard?.hide(); collection() }) {
                StudioIcon(Glyph.Library, appText(R.string.ui_browse_collection), tint = colors.primary)
            }
        }) else null,
        textStyle = MaterialTheme.typography.bodyMedium,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { search() }),
        shape = if (expressive) studioButtonShape else MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = when {
                glass -> Color.Transparent
                expressive -> colors.surfaceContainerHighest
                else -> colors.surfaceVariant.copy(.76f)
            },
            focusedContainerColor = when {
                glass -> colors.primary.copy(.09f)
                expressive -> colors.surfaceContainerHigh
                else -> colors.surface
            },
            unfocusedBorderColor = if (glass || expressive) Color.Transparent else colors.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth().insetGlass(colors.surface.copy(.36f)).focusRequester(focus)
    )
}

@Composable
internal fun searchResults(tracks: List<LibraryTrack>, input: String): SearchResults? {
    val term = input.trim()
    if (term.isEmpty()) return remember(tracks) { SearchResults(tracks) }
    // A row from the previous group must not remain clickable while the
    // current filter is pending. Cancel an obsolete scan during fast typing.
    return key(term, tracks) {
        val current by produceState<SearchResults?>(null) {
            delay(85)
            value = withContext(Dispatchers.Default) { tracks.ranked(term) { ensureActive() } }
        }
        current
    }
}

/** Device access follows the visible screen and existing permission. The
 * scan can finish while the user types. Only the ranking job follows input. */
@Composable
internal fun catalogMatches(vm: StudioViewModel, input: String): SearchResults? {
    val term = input.trim()
    if (term.isEmpty()) return null
    val device = vm.device
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val phone = if (term.length >= 2 && device.inSearch) {
        key(device, lifecycle, device.revision) {
            val scanned by produceState<DeviceIndex?>(null) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    try {
                        delay(240)
                        value = device.forSearch()
                        awaitCancellation()
                    } finally {
                        value = null
                    }
                }
            }
            scanned
        }
    } else null

    val saved = vm.playlist
    val projects = vm.projects.index
    val server = vm.server.page.tracks
    val album = vm.server.detail?.tracks.orEmpty()
    val jelly = vm.jelly.page.tracks
    val jellyAlbum = vm.jelly.detail?.tracks.orEmpty()
    val folder = vm.web.collection?.tracks ?: vm.web.page?.tracks.orEmpty()
    val result = remember(term, saved, projects, phone, server, album, folder, jelly, jellyAlbum) {
        mutableStateOf<SearchResults?>(null)
    }
    LaunchedEffect(result) {
        delay(85)
        result.value = withContext(Dispatchers.Default) {
            searchSources(term, saved, projects.projects.map { it.song() }, phone,
                listOf(server, album, folder, jelly, jellyAlbum)) { ensureActive() }
        }
    }
    return result.value
}

@Composable
internal fun matchingTracks(tracks: List<LibraryTrack>, input: String) = searchResults(tracks, input)?.items.orEmpty()

@Composable
internal fun TrackLabels(
    modifier: Modifier, title: String, detail: String, current: Boolean = false, scrollTitle: Boolean = false,
    duration: String = ""
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val weight = if (current) FontWeight.Bold else FontWeight.SemiBold
        val ink = if (current) colors.primary else colors.onSurface
        if (scrollTitle) SongTitle(title, fontSize = 14.sp, fontWeight = weight, color = ink)
        else Text(title, fontSize = 14.sp, fontWeight = weight, color = ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (duration.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (detail.isNotBlank()) Text(detail, Modifier.weight(1f), fontSize = 12.sp, lineHeight = 15.sp,
                    color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(duration, fontSize = 12.sp, lineHeight = 15.sp, color = colors.onSurfaceVariant, maxLines = 1)
            }
        } else if (detail.isNotBlank()) Text(detail, fontSize = 12.sp,
            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun TrackSetControls(vm: StudioViewModel, tracks: List<LibraryTrack>, play: (PlayRequest) -> Unit) {
    if (tracks.isEmpty()) return
    val available = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale
    val saved = vm.music.book.byId
    val pending = remember(tracks, saved) { tracks.filterNot { it.uri in saved } }
    var savingToList by remember { mutableStateOf(false) }
    if (savingToList) ChoosePlaylistDialog(vm.music, tracks) { savingToList = false }
    val canPlay = !vm.exporting && !vm.restoring
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        StudioButton(
            onClick = { vm.music.playAll(OPEN_ALBUM, false, tracks)?.let(play) },
            modifier = Modifier.weight(1f).heightIn(min = 46.dp), enabled = canPlay
        ) {
            if (available < 266f) StudioIcon(Glyph.PlayArrow, appText(R.string.ui_play_all))
            else {
                if (available >= 345f) {
                    StudioIcon(Glyph.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(appText(R.string.ui_play_all), fontSize = if (available < 315f) 12.sp else 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = { vm.music.playAll(OPEN_ALBUM, true, tracks)?.let(play) }, enabled = canPlay) {
            StudioIcon(Glyph.Shuffle, appText(R.string.ui_shuffle))
        }
        IconButton(onClick = { savingToList = true }) {
            StudioIcon(Glyph.QueueMusic, appText(R.string.ui_add_all_tracks_to_playlist))
        }
        IconButton(onClick = { vm.music.addTo(ALL_MUSIC, pending) },
            enabled = pending.isNotEmpty() && !vm.imports.working) {
            StudioIcon(if (pending.isEmpty()) Glyph.Check else Glyph.Add,
                if (pending.isEmpty()) appText(R.string.ui_all_tracks_are_in_my_music) else appText(R.string.ui_add_all_to_my_music))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PlayableSong(
    vm: StudioViewModel, tracks: List<LibraryTrack>, i: Int, play: (PlayRequest) -> Unit,
    discovery: Boolean = false, useLibrary: Boolean = false
) {
    val track = tracks[i]
    val colors = MaterialTheme.colorScheme
    val canPlay = !vm.exporting && !vm.restoring
    var save by remember(track.uri) { mutableStateOf(false) }
    if (save) ChoosePlaylistDialog(vm.music, listOf(track)) { save = false }
    val current = vm.currentTrackUri == track.uri
    val added = track.uri in vm.music.book.byId
    Row(
        Modifier.fillMaxWidth().then(
            if (LocalAppearance.current.expressive) Modifier.trackSurface(i == 0, i == tracks.lastIndex, current)
            else Modifier.clip(MaterialTheme.shapes.small))
            .combinedClickable(
                enabled = canPlay,
                hapticFeedbackEnabled = vm.hapticsEnabled,
                onClick = {
                    play(if (useLibrary && added) vm.music.choose(track)
                        else vm.music.choose(track, OPEN_ALBUM, tracks))
                },
                onLongClickLabel = appText(R.string.ui_catalog_panel_add_to_playlist),
                onLongClick = { save = true }
            ).trackInset().heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (discovery || !track.remote) {
            LibraryCover(vm, track.uri, current)
            Spacer(Modifier.width(10.dp))
        } else if (current) StudioIcon(Glyph.GraphicEq, appText(R.string.ui_playing), Modifier.width(32.dp), tint = colors.primary)
        else Text((i + 1).toString(), Modifier.width(32.dp), fontSize = 12.sp, color = colors.onSurfaceVariant)
        val detail = if (discovery) track.searchDetail(added) else track.detail
        TrackLabels(Modifier.weight(1f), track.title, detail, current, scrollTitle = true)
        LikeButton(vm.music, track)
        if (discovery && added) IconButton(onClick = { save = true }) {
            StudioIcon(Glyph.QueueMusic, appText(R.string.ui_add_to_playlist))
        } else IconButton(onClick = { vm.music.addTo(ALL_MUSIC, listOf(track)) },
            enabled = !added && !vm.imports.working) {
            StudioIcon(if (added) Glyph.Check else Glyph.Add, if (added) appText(R.string.ui_already_in_my_music) else appText(R.string.ui_add_track))
        }
    }
}
