package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class ListeningPage(private val caption: StudioLabel, val icon: Glyph) {
    COVER(StudioLabel("Обложка", "Artwork", "Обкладинка"), Glyph.Album), WORDS(StudioLabel("Текст", "Lyrics", "Текст"), Glyph.Lyrics), QUEUE(StudioLabel("Очередь", "Queue", "Черга"), Glyph.QueueMusic);

    val title: String get() = caption.text
}

@Composable
internal fun ListeningStage(
    vm: StudioViewModel,
    preferred: ListeningPage?,
    hasLyrics: Boolean,
    show: (ListeningPage) -> Unit,
    library: () -> Unit,
    lyrics: @Composable () -> Unit
) {
    val pages = remember(vm.layout) { vm.layout.visible(LayoutZone.PAGES).map { ListeningPage.valueOf(it) } }
    if (pages.isEmpty()) return
    val autoLyrics = vm.layout[LayoutZone.PAGES] == LayoutZone.PAGES.defaults && hasLyrics
    val page = preferred?.takeIf { it in pages } ?: if (autoLyrics) ListeningPage.WORDS else pages.first()
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberPixelHaptics()
    Column(Modifier.fillMaxSize().padding(top = 6.dp)) {
        if (page != ListeningPage.COVER) StreamProgress(vm)
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            when (page) {
                ListeningPage.COVER -> ListeningCover(vm, onChange = { show(ListeningPage.COVER) }) {
                    if (ListeningPage.QUEUE in pages) show(ListeningPage.QUEUE) else library()
                }
                ListeningPage.WORDS -> lyrics()
                ListeningPage.QUEUE -> ListeningQueue(vm, library)
            }
        }
        if (pages.size > 1) BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 6.dp)) {
            val width = maxWidth.value / LocalDensity.current.fontScale
            val icons = width >= 328f
            val iconsOnly = width < 209f
            val glass = LocalAppearance.current.liquidGlass
            Box(Modifier.fillMaxWidth().clip(CircleShape)
                .background(scheme.surfaceVariant.copy(if (glass) .35f else .72f))
                .selectableGroup().padding(3.dp)) {
                StudioSegments(List(pages.size) { 1f }, pages.indexOf(page), Role.Tab, 40.dp, { i ->
                    if (pages[i] != page || preferred == null) {
                        haptics.click()
                        show(pages[i])
                    }
                }) { i, ink ->
                    val choice = pages[i]
                    if (icons || iconsOnly) {
                        StudioIcon(choice.icon, choice.title.takeIf { iconsOnly }, Modifier.size(19.dp), ink)
                        if (!iconsOnly) Spacer(Modifier.width(6.dp))
                    }
                    if (!iconsOnly) {
                        Text(choice.title, color = ink, fontWeight = FontWeight.SemiBold,
                            fontSize = if (width < 255f) 12.sp else 13.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningCover(vm: StudioViewModel, onChange: () -> Unit, queue: () -> Unit) {
    val seed = vm.currentTrackUri ?: vm.source?.name.orEmpty()
    val scheme = MaterialTheme.colorScheme
    val track = vm.currentTrack
    val songs = vm.lineup
    val wrap = vm.repeatMode == RepeatMode.PLAYLIST
    val following = remember(songs, vm.currentTrackUri, wrap) { songs.adjacent(vm.currentTrackUri, true, wrap) }
    val previous = remember(songs, vm.currentTrackUri, wrap) { songs.adjacent(vm.currentTrackUri, false, wrap) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 6.dp)) {
        val footer = maxHeight >= 264.dp && (songs.isNotEmpty() || track != null)
        val loading by remember(vm) { derivedStateOf { vm.loadProgress != null } }
        val cap = if (footer) maxHeight - 60.dp else maxHeight
        val edge = minOf(cap, maxWidth, 482.dp).coerceAtLeast(1.dp)
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            ArtworkSwipe(vm, edge, seed, previous?.uri, following?.uri, onChange)
            if (footer) {
                Spacer(Modifier.height(10.dp))
                // Reuse the footer so a load starting/finishing cannot resize
                // the sleeve just as the swipe reaches its target.
                val row = Modifier.widthIn(max = 482.dp).fillMaxWidth().heightIn(min = 48.dp)
                if (loading) Box(row) { StreamProgress(vm) }
                else Row(row, verticalAlignment = Alignment.CenterVertically) {
                    val next = following.takeIf { wrap && it?.uri != vm.currentTrackUri }
                    val label = when {
                        next != null -> appText(R.string.ui_listening_stage_up_next)
                        vm.repeatMode == RepeatMode.TRACK -> appText(R.string.ui_repeat_track)
                        else -> appText(R.string.ui_now_playing)
                    }
                    val book = vm.music.book
                    Row(
                        Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                            .clickable(onClickLabel = appText(R.string.ui_open_queue), onClick = queue)
                            .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StudioIcon(if (next == null) Glyph.Album else Glyph.NextInQueue, null, Modifier.size(20.dp), scheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(label, color = scheme.onSurfaceVariant, fontSize = 11.sp,
                                lineHeight = 14.sp, maxLines = 1)
                            SongTitle(next?.title ?: vm.artwork.album?.takeIf { it.isNotBlank() }
                                ?: if (songs.any { it.uri == seed }) book.groupName(book.queue.source) else "Audio Studio",
                                fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (track != null) LikeButton(vm.music, track)
                }
            }
        }
        if (!footer && loading) {
            Surface(modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 482.dp),
                shape = MaterialTheme.shapes.medium, color = scheme.surface.copy(alpha = .94f)) {
                StreamProgress(vm)
            }
        }
    }
}

@Composable
private fun ListeningQueue(vm: StudioViewModel, library: () -> Unit) {
    val book = vm.music.book
    val songs = book.lineup
    val active = vm.currentTrackUri
    val index = remember(songs, active) { songs.indexOfFirst { it.uri == active } }
    val scheme = MaterialTheme.colorScheme
    if (songs.isEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (LocalAppearance.current.expressive) {
                MaterialEmblem(Glyph.QueueMusic)
                Spacer(Modifier.height(16.dp))
            }
            Text(appText(R.string.ui_queue_is_empty), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = library) { Text(appText(R.string.ui_choose_music)) }
        }
        return
    }
    val list = rememberLazyListState(index.coerceAtLeast(0))
    LaunchedEffect(index, book.queue.source) {
        if (index >= 0) list.scrollToItem(index)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 13.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 7.dp)) {
                SongTitle(book.groupName(book.queue.source),
                    fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 19.sp)
                Text(if (index < 0) trackCountText(songs.size) else appText(R.string.ui_of, index + 1, songs.size),
                    color = scheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
            }
            IconToggleButton(checked = book.queue.shuffle, onCheckedChange = { vm.music.shuffle(it, active) }) {
                StudioIcon(Glyph.Shuffle, if (book.queue.shuffle) appText(R.string.ui_in_order) else appText(R.string.ui_listening_stage_shuffle),
                    tint = if (book.queue.shuffle) scheme.primary else scheme.onSurfaceVariant)
            }
            IconButton(onClick = library) { StudioIcon(Glyph.Library, appText(R.string.ui_open_library)) }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().clipToBounds(), state = list) {
            itemsIndexed(songs, key = { _, song -> song.uri }) { position, song ->
                val playing = active == song.uri
                val canPlay = !vm.exporting && !vm.restoring
                val play = {
                    if (playing) vm.togglePlay() else vm.playTrack(vm.music.choose(song, UP_NEXT))
                }
                if (LocalAppearance.current.expressive) {
                    MaterialSong(vm, song, position, songs.size, playing, canPlay, play)
                    return@itemsIndexed
                }
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .then(if (playing) Modifier.studioFill(scheme.primaryContainer.copy(.8f)) else Modifier)
                        .semantics { selected = playing }
                        .clickable(enabled = canPlay, onClick = play).padding(horizontal = 7.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LibraryCover(vm, song.uri, playing)
                    Spacer(Modifier.width(12.dp))
                    TrackLabels(Modifier.weight(1f), song.title, song.detail, playing, scrollTitle = true)
                    LikeButton(vm.music, song)
                }
            }
        }
    }
}

@Composable
internal fun EmptyLyrics(
    message: String,
    busy: Boolean,
    streaming: Boolean,
    choices: Boolean,
    search: () -> Unit,
    edit: () -> Unit,
    pickFile: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        if (LocalAppearance.current.expressive) MaterialEmblem(Glyph.Lyrics)
        else StudioIcon(Glyph.Lyrics, null, Modifier.size(32.dp), colors.primary)
        Spacer(Modifier.height(10.dp))
        Text(when {
            streaming -> appText(R.string.ui_lyrics_will_appear_when_the_track_loads)
            busy -> appText(R.string.ui_finding_lyrics)
            else -> message.ifBlank { appText(R.string.ui_add_lyrics_to_this_track) }
        }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        if (busy) StudioProgress(Modifier.fillMaxWidth(.56f))
        if (!streaming) {
            if (!busy) {
                StudioButton(onClick = search) {
                    StudioIcon(Glyph.Search, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (choices) appText(R.string.ui_choose_version) else if (message.isBlank()) appText(R.string.ui_find_lyrics) else appText(R.string.ui_refine_search))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = pickFile) { Text(appText(R.string.ui_from_file)) }
                TextButton(onClick = edit) { Text(appText(R.string.ui_custom_lyrics)) }
            }
        }
    }
}
