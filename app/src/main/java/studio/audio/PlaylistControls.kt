package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun PlaylistNotice(shelf: LibraryShelf) {
    val notice = shelf.notice ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(notice.text, Modifier.weight(1f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (notice.canUndo) TextButton(onClick = shelf::undoChange) { Text(appText(R.string.ui_undo)) }
        IconButton(onClick = shelf::dismissNotice) { StudioIcon(Glyph.Close, appText(R.string.ui_dismiss_message), Modifier.size(19.dp)) }
    }
}

@Composable
internal fun LikeButton(shelf: LibraryShelf, track: LibraryTrack) {
    val active = track.uri in shelf.book.liked
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    IconToggleButton(checked = active, onCheckedChange = { haptics.click(); shelf.toggleLike(track) },
        enabled = shelf.initialized) {
        StudioIcon(if (active) Glyph.Favorite else Glyph.Heart,
            if (active) appText(R.string.ui_remove_from_favorites) else appText(R.string.ui_add_to_favorites),
            Modifier.size(21.dp), tint = if (active) scheme.primary else scheme.onSurfaceVariant)
    }
}

@Composable
private fun GroupStrip(
    shelf: LibraryShelf, search: (() -> Unit)? = null, add: (() -> Unit)? = null,
    select: (String) -> Unit
) {
    val book = shelf.book
    val scheme = MaterialTheme.colorScheme
    val groups = remember(book.lists) {
        listOf(ALL_MUSIC, FAVORITES, UP_NEXT) + book.lists.map { it.id }
    }
    val strip = rememberLazyListState()
    var create by rememberSaveable { mutableStateOf(false) }
    if (create) PlaylistNameDialog(shelf) { create = false }
    val index = groups.indexOf(shelf.visible)
    val narrow = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 346
    var picker by rememberSaveable { mutableStateOf(false) }
    if (picker) GroupPicker(shelf, { id -> picker = false; select(id) }, { picker = false })
    LaunchedEffect(index, narrow) {
        if (index >= 0 && !narrow) {
            val info = strip.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == index }
            if (item == null || item.offset < 0 || item.offset + item.size > info.viewportEndOffset) {
                strip.scrollToItem(index)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        if (search != null) {
            IconButton(onClick = search) { StudioIcon(Glyph.Search, appText(R.string.ui_search_my_music)) }
        }
        if (narrow) {
            Row(
                Modifier.weight(1f).clip(CircleShape).studioFill(scheme.secondaryContainer, radius = 22.dp)
                    .clickable(onClickLabel = appText(R.string.ui_choose_playlist)) { picker = true }
                    .heightIn(min = 44.dp).padding(start = 14.dp, end = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SongTitle(if (shelf.visible == ALL_MUSIC) appText(R.string.ui_all) else book.groupName(shelf.visible),
                    Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                StudioIcon(Glyph.ExpandMore, appText(R.string.ui_playlist_controls_playlists), Modifier.size(22.dp), scheme.primary)
            }
        } else LazyRow(state = strip, modifier = Modifier.weight(1f).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            items(groups, key = { it }) { id ->
                val selected = id == shelf.visible
                val icon = when (id) {
                    FAVORITES -> Glyph.Favorite
                    UP_NEXT -> Glyph.QueueMusic
                    ALL_MUSIC -> null
                    else -> Glyph.Library
                }
                @Composable
                fun Name(color: androidx.compose.ui.graphics.Color) {
                    if (icon != null) {
                        StudioIcon(icon, null, Modifier.size(16.dp), color)
                        Spacer(Modifier.width(6.dp))
                    }
                    SongTitle(if (id == ALL_MUSIC) appText(R.string.ui_all) else book.groupName(id), fontSize = 13.sp,
                        color = color, fontWeight = FontWeight.SemiBold)
                }
                if (LocalAppearance.current.liquidGlass) {
                    LiquidAction({ select(id) }, Modifier.widthIn(max = 188.dp), true,
                        PaddingValues(horizontal = 13.dp, vertical = 6.dp), selected, role = Role.Tab) {
                        Name(LocalContentColor.current)
                    }
                    return@items
                }
                val expressive = LocalAppearance.current.expressive
                val source = remember { MutableInteractionSource() }
                val shape = if (expressive) studioPressShape(source, playing = selected) else CircleShape
                val ink = when {
                    !selected -> scheme.onSurfaceVariant
                    expressive -> scheme.onPrimary
                    else -> scheme.onPrimaryContainer
                }
                val fill = when {
                    !selected -> scheme.surfaceVariant
                    expressive -> scheme.primary
                    else -> scheme.primaryContainer
                }
                Box(
                    Modifier.widthIn(max = 188.dp).clip(shape)
                        .selectable(selected, role = Role.Tab, interactionSource = source) { select(id) }
                        .heightIn(min = if (expressive) 48.dp else 45.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        Modifier.background(fill, shape)
                            .then(if (!expressive && selected) Modifier.border(1.dp, scheme.primary.copy(.55f), shape) else Modifier)
                            .heightIn(min = 35.dp).padding(horizontal = 13.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Name(ink)
                    }
                }
            }
        }
        if (!narrow && groups.size > 3) {
            IconButton(onClick = { picker = true }) { StudioIcon(Glyph.ExpandMore, appText(R.string.ui_playlist_controls_playlists)) }
        }
        if (add != null) {
            IconButton(onClick = add) { StudioIcon(Glyph.FolderOpen, appText(R.string.ui_music_sources)) }
        }
        IconButton(enabled = shelf.initialized, onClick = { create = true }) {
            StudioIcon(Glyph.Add, appText(R.string.ui_create_playlist), tint = scheme.primary)
        }
    }
}

@Composable
internal fun ActionItem(text: String, icon: Glyph, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { StudioIcon(icon, null, Modifier.size(20.dp)) },
        enabled = enabled, onClick = onClick
    )
}

@Composable
private fun GroupHeading(
    vm: StudioViewModel,
    id: String,
    tracks: List<LibraryTrack>,
    play: (PlayRequest) -> Unit,
    importFile: () -> Unit,
    pick: () -> Unit,
    browse: () -> Unit
) {
    val shelf = vm.music
    val book = shelf.book
    val scheme = MaterialTheme.colorScheme
    val named = book.lists.firstOrNull { it.id == id }
    val active = book.queue.source == id || id == UP_NEXT
    val canPlay = tracks.isNotEmpty() && !vm.exporting && !vm.restoring
    val mixed = active && book.queue.shuffle
    val concise = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 365
    var actions by remember(id) { mutableStateOf(false) }
    var rename by remember(id) { mutableStateOf(false) }
    var fill by remember(id) { mutableStateOf(false) }
    var batch by remember(id) { mutableStateOf(false) }
    if (batch) OfflineBatch(vm.offline, tracks) { batch = false }
    if (rename && named != null) PlaylistNameDialog(shelf, named) { rename = false }
    if (fill) FillPlaylistDialog(shelf, id) { fill = false }
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        val detail = when {
            id == UP_NEXT -> book.groupName(book.queue.source)
            named?.feed != null -> trackCountText(tracks.size) + " · M3U"
            else -> trackCountText(tracks.size)
        }
        TrackLabels(Modifier.weight(1f), book.groupName(id), detail, scrollTitle = true)
        if ((named != null || id == FAVORITES) && !concise) {
            IconButton(onClick = { fill = true }) {
                StudioIcon(Glyph.Add, appText(R.string.ui_add_tracks_from_library), Modifier.size(21.dp))
            }
        }
        if (id == ALL_MUSIC || named != null || id == FAVORITES) {
            Box {
                IconButton(onClick = { actions = true }) {
                    StudioIcon(Glyph.More, appText(R.string.ui_playlist_options))
                }
                StudioMenu(expanded = actions, onDismissRequest = { actions = false }) {
                    if (tracks.isNotEmpty()) {
                        ActionItem(appText(R.string.ui_select_tracks), Glyph.SelectAll) { actions = false; pick() }
                    }
                    if (id == ALL_MUSIC) {
                        if (book.tracks.isNotEmpty()) {
                            ActionItem(appText(R.string.ui_browse_collection), Glyph.Library) { actions = false; browse() }
                        }
                        ActionItem(appText(R.string.ui_open_m3u_file), Glyph.QueueMusic) { actions = false; importFile() }
                    } else {
                        if (concise) ActionItem(appText(R.string.ui_add_tracks), Glyph.Add) { actions = false; fill = true }
                        if (tracks.any { it.remote && !vm.offline.saved(it) && !vm.offline.queued(it) }) {
                            ActionItem(appText(R.string.ui_save_offline), Glyph.Download, vm.offline.ready) {
                                actions = false
                                batch = true
                            }
                        }
                    }
                    ActionItem(appText(R.string.ui_offline_copies), Glyph.AudioFile) { actions = false; vm.offline.opened = true }
                    if (named?.feed != null) {
                        ActionItem(appText(R.string.ui_check_for_updates), Glyph.Refresh, !vm.imports.working) {
                            actions = false
                            vm.imports.review(named)
                        }
                        ActionItem(appText(R.string.ui_disconnect_source), Glyph.Link, !vm.imports.working) {
                            actions = false
                            shelf.disconnectFeed(id)
                        }
                    }
                    if (named != null) {
                        ActionItem(appText(R.string.ui_rename), Glyph.Edit) { actions = false; rename = true }
                        ActionItem(appText(R.string.ui_delete_playlist), Glyph.Delete) { actions = false; shelf.delete(id) }
                    }
                }
            }
        }
        IconButton(onClick = vm::cycleRepeat, enabled = !vm.busy) {
            val repeat = vm.repeatMode
            StudioIcon(if (repeat == RepeatMode.TRACK) Glyph.RepeatOne else Glyph.Repeat, repeat.title,
                Modifier.size(22.dp), if (repeat == RepeatMode.OFF) scheme.onSurfaceVariant else scheme.primary)
        }
        IconButton(
            enabled = canPlay && tracks.size > 1,
            onClick = {
                if (active && vm.currentTrackUri?.let { uri -> tracks.any { it.uri == uri } } == true) {
                    shelf.shuffle(!mixed, vm.currentTrackUri)
                } else if (active && mixed) shelf.shuffle(false, null)
                else shelf.playAll(id, true)?.let(play)
            }
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                StudioIcon(Glyph.Shuffle, if (mixed) appText(R.string.ui_in_order) else appText(R.string.ui_listening_stage_shuffle), Modifier.size(22.dp),
                    if (mixed) scheme.primary else scheme.onSurfaceVariant)
                if (mixed) Box(Modifier.size(4.dp).background(scheme.primary, CircleShape))
            }
        }
        StudioActionButton(enabled = canPlay, onClick = { shelf.playAll(id, false)?.let(play) }) {
            StudioIcon(Glyph.PlayArrow, appText(R.string.ui_repeat_playlist))
        }
    }
}

@Composable
private fun TrackActions(
    vm: StudioViewModel,
    id: String?,
    track: LibraryTrack,
    canMove: Boolean,
    atStart: Boolean,
    atEnd: Boolean,
    details: () -> Unit
) {
    val shelf = vm.music
    var actions by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    val local = remember(track.uri) { TrackFileId.read(track.uri) != null }
    if (choose) ChoosePlaylistDialog(shelf, listOf(track)) { choose = false }
    Box {
        IconButton(onClick = { actions = true }) {
            StudioIcon(Glyph.More, appText(R.string.ui_track_options_for, track.title), Modifier.size(23.dp))
        }
        StudioMenu(expanded = actions, onDismissRequest = { actions = false }) {
            ActionItem(appText(R.string.ui_play_next), Glyph.NextInQueue, track.uri != vm.currentTrackUri) {
                actions = false
                shelf.playNext(track, vm.currentTrackUri)
            }
            ActionItem(appText(R.string.ui_catalog_panel_add_to_playlist), Glyph.QueueMusic) { actions = false; choose = true }
            ActionItem(appText(R.string.ui_track_info), Glyph.Info) { actions = false; details() }
            if (track.remote && track.uri in shelf.book.byId) {
                val offline = vm.offline
                when {
                    offline.queued(track) -> ActionItem(appText(R.string.ui_cancel_save), Glyph.Close) {
                        actions = false
                        offline.cancel(track.uri)
                    }
                    offline.saved(track) -> ActionItem(appText(R.string.ui_delete_offline_copy), Glyph.Remove, !offline.busy(track)) {
                        actions = false
                        offline.remove(track.uri)
                    }
                    else -> ActionItem(appText(R.string.ui_save_offline), Glyph.Download, offline.ready && !offline.busy(track)) {
                        actions = false
                        offline.add(listOf(track))
                    }
                }
            }
            if (canMove && id != null) {
                HorizontalDivider()
                ActionItem(appText(R.string.ui_playlist_controls_move_up), Glyph.Up, !atStart) { actions = false; shelf.move(id, track.uri, -1) }
                ActionItem(appText(R.string.ui_playlist_controls_move_down), Glyph.Down, !atEnd) { actions = false; shelf.move(id, track.uri, 1) }
            }
            if (id != null && id != UP_NEXT && id != ALL_MUSIC) {
                HorizontalDivider()
                val label = if (id == FAVORITES) appText(R.string.ui_remove_from_favorites) else appText(R.string.ui_remove_from_playlist)
                ActionItem(label, Glyph.Remove) { actions = false; shelf.remove(id, track) }
            }
            if (id == ALL_MUSIC || local && track.uri in shelf.book.byId) {
                HorizontalDivider()
                ActionItem(appText(R.string.ui_remove_from_library), Glyph.Remove) {
                    actions = false
                    shelf.remove(ALL_MUSIC, track)
                }
                if (local) ActionItem(appText(R.string.ui_delete_from_device), Glyph.Delete,
                    !vm.scanning && !vm.busy && !vm.streaming && !vm.imports.working) {
                    actions = false
                    vm.fileRemoval.start(track)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SavedTrackRow(
    vm: StudioViewModel, track: LibraryTrack, open: () -> Unit, details: () -> Unit,
    modifier: Modifier = Modifier, id: String? = null,
    canMove: Boolean = false, first: Boolean = false, last: Boolean = false,
    checked: Boolean? = null, hold: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val current = track.uri == vm.currentTrackUri
    Row(
        modifier.fillMaxWidth().then(
            if (LocalAppearance.current.expressive) Modifier.trackSurface(first, last, checked ?: current)
            else Modifier.clip(MaterialTheme.shapes.small).then(
                if (checked == true) Modifier.studioFill(colors.primaryContainer, colors.primary.copy(.18f),
                    (LocalAppearance.current.radius * .55f).dp) else Modifier))
            .semantics {
                if (checked != null) {
                    role = Role.Checkbox
                    toggleableState = ToggleableState(checked)
                } else selected = current
            }
            .combinedClickable(
                enabled = checked != null || !vm.exporting && !vm.restoring,
                hapticFeedbackEnabled = vm.hapticsEnabled,
                onLongClickLabel = if (checked == null) appText(R.string.ui_select_tracks) else appText(R.string.ui_select_range),
                onLongClick = hold,
                onClick = open
            ).trackInset().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LibraryCover(vm, track.uri, current)
        Spacer(Modifier.width(12.dp))
        val iris = LocalAppearance.current.iris
        TrackLabels(Modifier.weight(1f), track.title, if (iris) track.description else track.detail, current,
            scrollTitle = true, duration = if (iris) durationLabel(track.seconds) else "")
        if (track.remote) when {
            vm.offline.saved(track) -> StudioIcon(Glyph.Download, appText(R.string.ui_available_offline), Modifier.size(17.dp), colors.primary)
            vm.offline.queued(track) -> StudioIcon(Glyph.AccessTime, appText(R.string.ui_playlist_controls_saving), Modifier.size(17.dp), colors.primary)
            else -> StudioIcon(Glyph.Cloud, appText(R.string.ui_online), Modifier.size(17.dp), colors.onSurfaceVariant)
        }
        if (checked == null) {
            LikeButton(vm.music, track)
            TrackActions(vm, id, track, canMove, first, last, details)
        } else StudioChoiceMark(checked, modifier = Modifier.padding(horizontal = 12.dp))
    }
}

@Composable
internal fun ColumnScope.PlaylistTracks(
    vm: StudioViewModel,
    list: LazyListState,
    play: (PlayRequest) -> Unit,
    importFile: () -> Unit,
    sources: @Composable () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val shelf = vm.music
    val book = shelf.book
    val id = shelf.visible
    val small = compactLibrary()
    val screen = LocalConfiguration.current
    val short = screen.screenHeightDp < 635 || screen.screenHeightDp / LocalDensity.current.fontScale < 540
    var searchOpen by rememberSaveable(id) { mutableStateOf(false) }
    var sourcesOpen by rememberSaveable(id) { mutableStateOf(false) }
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var fill by remember(id) { mutableStateOf(false) }
    if (fill) FillPlaylistDialog(shelf, id) { fill = false }
    var query by rememberSaveable(id) { mutableStateOf("") }
    var collections by rememberSaveable { mutableStateOf(false) }
    if (collections) CollectionPanel(vm, close = { collections = false }, play = play)
    var selectedSong by remember { mutableStateOf<LibraryTrack?>(null) }
    selectedSong?.let { TrackDetails(vm, it, { selectedSong = null }, play) }
    val tracks = remember(book, id) { book.group(id) }
    val search = searchResults(tracks, query)
    val filtered = search?.items.orEmpty()
    var selection by remember(id, query) { mutableStateOf<TrackSelection?>(null) }
    val picking = selection
    val focus = LocalFocusManager.current
    fun begin(value: TrackSelection) {
        focus.clearFocus()
        selection = value
    }
    fun select(next: String) {
        shelf.view(next)
        val current = if (next == UP_NEXT) book.lineup.indexOfFirst { item -> item.uri == vm.currentTrackUri } else -1
        list.requestScrollToItem(if (current > 2) current else 0)
    }
    if (picking != null) {
        SelectionBar(vm, id, filtered, picking, { selection = it }, play)
    } else if (!short || searchOpen || query.isNotBlank()) {
        LibraryQuery(query, { query = it; list.requestScrollToItem(0) }, appText(R.string.ui_search_my_music),
            close = if (short) ({ query = ""; searchOpen = false }) else null,
            collection = if (book.tracks.isNotEmpty()) ({ collections = true }) else null)
    }
    if (!small && picking == null) GroupStrip(shelf, select = ::select)
    if (vm.scanning || !shelf.initialized) StudioProgress(Modifier.fillMaxWidth())
    LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)) {
        if (query.isBlank() && !typing && picking == null) {
            item("heading:$id") {
                val collapse = short && tracks.isNotEmpty() && id == ALL_MUSIC
                if (small) GroupStrip(
                    shelf, search = if (short && !searchOpen) ({ searchOpen = true }) else null,
                    add = if (collapse) ({ sourcesOpen = !sourcesOpen }) else null,
                    select = ::select
                )
                if (id == ALL_MUSIC && (!collapse || sourcesOpen)) sources()
                GroupHeading(vm, id, tracks, play, importFile, { begin(TrackSelection()) }) { collections = true }
                if (id == UP_NEXT) {
                    TransitionControls(vm)
                }
            }
        }
        if (search == null) {
            item("pending") { StudioProgress(Modifier.fillMaxWidth()) }
        } else if (search.approximate) {
            item("suggestions") {
                Text(appText(R.string.ui_similar_tracks), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
            }
        } else if (filtered.isEmpty()) {
            item("empty") {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val icon = if (query.isBlank()) Glyph.QueueMusic else Glyph.Search
                    if (LocalAppearance.current.expressive) {
                        MaterialEmblem(if (query.isBlank() && id == FAVORITES) Glyph.Favorite else icon)
                    } else StudioIcon(icon, null, Modifier.size(38.dp), colors.primary)
                    Spacer(Modifier.height(12.dp))
                    val title = when {
                        query.isNotBlank() -> appText(R.string.ui_nothing_found)
                        id == FAVORITES -> appText(R.string.ui_tap_the_heart_next_to_a_track)
                        id == UP_NEXT -> appText(R.string.ui_queue_is_empty)
                        id != ALL_MUSIC -> appText(R.string.ui_no_tracks_here_yet)
                        else -> appText(R.string.ui_playlist_controls_add_music)
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (query.isBlank() && id == ALL_MUSIC) {
                        TextButton(onClick = importFile) { Text(appText(R.string.ui_import_m3u_playlist)) }
                    }
                    if (query.isBlank() && id != ALL_MUSIC && id != UP_NEXT) {
                        TextButton(onClick = { fill = true }) { Text(appText(R.string.ui_add_tracks)) }
                    }
                }
            }
        }
        itemsIndexed(filtered, key = { _, track -> track.uri }, contentType = { _, _ -> "track" }) { index, track ->
            SavedTrackRow(
                vm, track, {
                    if (picking == null) play(shelf.choose(track, id))
                    else selection = picking.toggle(track.uri)
                }, { selectedSong = track }, Modifier.animateItem(),
                id, query.isBlank() && filtered.size > 1, index == 0, index == filtered.lastIndex,
                checked = picking?.ids?.contains(track.uri),
                hold = {
                    if (picking == null) begin(TrackSelection().toggle(track.uri))
                    else selection = picking.range(filtered, index)
                }
            )
        }
    }
}
