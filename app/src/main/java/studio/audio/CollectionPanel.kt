package studio.audio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private fun CollectionKind.icon() = when (this) {
    CollectionKind.ALBUM -> Glyph.Album
    CollectionKind.ARTIST -> Glyph.Headphones
    CollectionKind.FOLDER -> Glyph.FolderOpen
    CollectionKind.SOURCE -> Glyph.Library
}

private fun MusicCollection.summary() = listOfNotNull(
    trackCountText(songs.size),
    if (complete && seconds in 1..Int.MAX_VALUE.toLong()) durationLabel(seconds.toInt()) else null
).joinToString(" · ")

@Composable
private fun collectionIndex(vm: StudioViewModel, kind: CollectionKind, saved: Boolean): CollectionIndex? {
    val songs = vm.music.book.tracks
    val keys = if (saved) vm.offline.offlineKeys else null
    return key(songs, kind, keys) {
        val result by produceState<CollectionIndex?>(null) {
            value = withContext(Dispatchers.Default) { CollectionIndex(songs, kind, keys) { ensureActive() } }
        }
        result
    }
}

@Composable
private fun CollectionTile(
    vm: StudioViewModel, item: MusicCollection, kind: CollectionKind, size: Dp, open: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val artist = kind == CollectionKind.ARTIST
    val cover = item.songs.first().uri
    val active = cover == vm.currentTrackUri
    Column(
        Modifier.width(size).clip(MaterialTheme.shapes.medium).clickable(onClick = open),
        horizontalAlignment = if (artist) Alignment.CenterHorizontally else Alignment.Start
    ) {
        Box(if (artist) Modifier.clip(CircleShape) else Modifier) {
            LibraryCover(vm, cover, active, size, badge = false)
        }
        Spacer(Modifier.height(8.dp))
        SongTitle(item.title, fontWeight = FontWeight.Bold,
            fontSize = 15.sp, lineHeight = 19.sp)
        Text(item.subtitle.ifBlank { item.summary() }, style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
    }
}

/** Show only albums already saved. Opening the library never initiates a
 * remote catalog request or a download of the original media. */
@Composable
internal fun HomeCollections(vm: StudioViewModel, open: (String?) -> Unit) {
    val entries = collectionIndex(vm, CollectionKind.ALBUM, false)?.entries
    val albums = remember(entries) { entries?.values?.filterNot { it.unnamed }?.take(10) }
    StudioCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StudioIcon(Glyph.Library, null, Modifier.size(21.dp), MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(appText(R.string.ui_collection), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { open(null) }) {
                Text(appText(R.string.ui_browse))
                StudioIcon(Glyph.Forward, null, Modifier.size(18.dp))
            }
        }
        if (!albums.isNullOrEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(albums, key = { it.key }) { group ->
                    CollectionTile(vm, group, CollectionKind.ALBUM, 126.dp) { open(group.key) }
                }
            }
        } else {
            Text(appText(R.string.ui_albums_artists_folders_and_offline_music),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CollectionTracks(
    vm: StudioViewModel, group: MusicCollection, play: (PlayRequest) -> Unit
) {
    val songs = group.songs
    val colors = MaterialTheme.colorScheme
    var inspect by remember { mutableStateOf<LibraryTrack?>(null) }
    var batch by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    inspect?.let { TrackDetails(vm, it, { inspect = null }, play) }
    if (batch) OfflineBatch(vm.offline, songs) { batch = false }
    if (add) ChoosePlaylistDialog(vm.music, songs) { add = false }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item("header") {
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                val id = songs.first().uri
                LibraryCover(vm, id, id == vm.currentTrackUri, 94.dp, badge = false)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(group.title, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 25.sp)
                    if (group.subtitle.isNotBlank()) Text(group.subtitle, color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(group.summary(), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val available = !vm.exporting && !vm.restoring
                StudioButton(onClick = { vm.music.playAll(OPEN_ALBUM, false, songs)?.let(play) },
                    modifier = Modifier.weight(1f).heightIn(min = 46.dp), enabled = available) {
                    StudioIcon(Glyph.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(appText(R.string.ui_play), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { vm.music.playAll(OPEN_ALBUM, true, songs)?.let(play) }, enabled = available) {
                    StudioIcon(Glyph.Shuffle, appText(R.string.ui_shuffle))
                }
                IconButton(onClick = { add = true }) { StudioIcon(Glyph.QueueMusic, appText(R.string.ui_add_all_tracks_to_playlist)) }
                if (songs.any { it.remote && !vm.offline.saved(it) && !vm.offline.queued(it) }) {
                    IconButton(onClick = { batch = true }, enabled = vm.offline.ready) {
                        StudioIcon(Glyph.Download, appText(R.string.ui_save_offline))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        items(songs, key = { it.uri }) { song ->
            SavedTrackRow(vm, song, { play(vm.music.choose(song, OPEN_ALBUM, songs)) }, { inspect = song })
        }
    }
}

@Composable
private fun CollectionGrid(
    vm: StudioViewModel, kind: CollectionKind, index: CollectionIndex, query: String,
    order: CollectionOrder, grid: LazyGridState, saved: Boolean, open: (String) -> Unit
) {
    val results = key(index, query, order) {
        val items by produceState<List<MusicCollection>?>(null) {
            if (query.isNotBlank()) delay(85)
            value = withContext(Dispatchers.Default) { index.results(query, order) { ensureActive() } }
        }
        items
    }
    when {
        results == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        results.isEmpty() -> Text(when {
            query.isNotBlank() -> appText(R.string.ui_no_matches)
            saved -> appText(R.string.ui_tracks_on_this_device_and_offline_copies)
            else -> appText(R.string.ui_add_tracks_to_my_music)
        }, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 18.dp))
        else -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val gap = 14.dp
            val list = kind == CollectionKind.FOLDER || kind == CollectionKind.SOURCE
            val columns = if (list) 1 else ((maxWidth + gap) / (148.dp * LocalDensity.current.fontScale))
                .toInt().coerceIn(1, 5)
            val size = ((maxWidth - gap * (columns - 1)) / columns).coerceIn(48.dp, 280.dp)
            LazyVerticalGrid(columns = GridCells.Fixed(columns), state = grid,
                verticalArrangement = Arrangement.spacedBy(if (list) 4.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                contentPadding = PaddingValues(top = 8.dp, bottom = 22.dp)) {
                items(results, key = { it.key }) { item ->
                    if (list) {
                        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                            .clickable { open(item.key) }.heightIn(min = 70.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val id = item.songs.first().uri
                            LibraryCover(vm, id, id == vm.currentTrackUri, 54.dp)
                            Spacer(Modifier.width(13.dp))
                            val text = listOf(item.subtitle, item.summary()).filter(String::isNotBlank).joinToString(" · ")
                            TrackLabels(Modifier.weight(1f), item.title, text, scrollTitle = true)
                            StudioIcon(Glyph.Forward, null, Modifier.size(20.dp), MaterialTheme.colorScheme.primary)
                        }
                    } else CollectionTile(vm, item, kind, size) { open(item.key) }
                }
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CollectionPanel(
    vm: StudioViewModel, initialAlbum: String? = null, close: () -> Unit, play: (PlayRequest) -> Unit
) {
    var kind by rememberSaveable { mutableStateOf(CollectionKind.ALBUM) }
    var order by rememberSaveable { mutableStateOf(CollectionOrder.NAME) }
    var offline by rememberSaveable { mutableStateOf(false) }
    var active by rememberSaveable { mutableStateOf(initialAlbum) }
    var search by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val scheme = MaterialTheme.colorScheme
    val grid = rememberLazyGridState()
    val page = collectionIndex(vm, kind, offline)
    val group = active?.let { page?.entries?.get(it) }
    LaunchedEffect(page, active) {
        if (page != null && group == null && active != null) active = null
    }
    fun back() {
        keyboard?.hide()
        when {
            active != null -> active = null
            search -> { search = false; query = ""; grid.requestScrollToItem(0) }
            else -> close()
        }
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ListeningSheetBars()
        BackHandler(active != null || search, onBack = ::back)
        Column(Modifier.fillMaxWidth().fillMaxHeight(.93f)
            .nestedScroll(LibraryScrollBoundary).draggable(rememberDraggableState { }, Orientation.Vertical)
            .navigationBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            if (search && active == null) {
                LibraryQuery(query, { query = it; grid.requestScrollToItem(0) }, appText(R.string.ui_title_artist_or_track), close = ::back)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                if (active != null) IconButton(onClick = ::back) {
                    StudioIcon(Glyph.Back, appText(R.string.ui_back_to_collection))
                }
                Text(if (active != null) kind.label else if (offline) appText(R.string.ui_offline) else appText(R.string.ui_collection),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (active == null) {
                    IconButton(onClick = { search = true }) { StudioIcon(Glyph.Search, appText(R.string.ui_search_collection)) }
                    FilledTonalIconToggleButton(checked = offline, onCheckedChange = {
                        offline = it
                        grid.requestScrollToItem(0)
                    }) { StudioIcon(Glyph.Download, appText(R.string.ui_offline_only), Modifier.size(21.dp)) }
                    Box {
                        IconButton(onClick = { menu = true }) { StudioIcon(Glyph.FilterAlt, appText(R.string.ui_sort_collection)) }
                        DropdownMenu(menu, { menu = false }) {
                            CollectionOrder.entries.forEach { option ->
                                DropdownMenuItem(
                                    leadingIcon = {
                                        if (order == option) StudioIcon(Glyph.Check, appText(R.string.ui_selected), tint = scheme.primary)
                                    },
                                    text = { Text(option.label) },
                                    onClick = {
                                        order = option
                                        menu = false
                                        grid.requestScrollToItem(0)
                                    }
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_collection)) }
            }
            if (active == null && (!search || !compactLibrary())) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (category in CollectionKind.entries) {
                        FilterChip(
                            selected = kind == category,
                            leadingIcon = { StudioIcon(category.icon(), null, Modifier.size(17.dp)) },
                            label = { Text(category.label) }, shape = studioButtonShape,
                            onClick = { kind = category; grid.requestScrollToItem(0) }
                        )
                    }
                }
            }
            when {
                page == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                group != null -> key(group.key) {
                    CollectionTracks(vm, group) { request -> close(); play(request) }
                }
                else -> CollectionGrid(vm, kind, page, query, order, grid, offline) {
                    keyboard?.hide()
                    active = it
                }
            }
        }
    }
}
