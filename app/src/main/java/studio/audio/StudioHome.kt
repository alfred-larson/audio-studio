package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun StudioHome(
    vm: StudioViewModel, padding: PaddingValues, open: () -> Unit, editor: () -> Unit,
    listen: () -> Unit, library: (Boolean) -> Unit
) {
    val shelf = vm.music
    val book = shelf.book
    val current = vm.source != null
    var showMix by rememberSaveable { mutableStateOf(false) }
    var showRecent by rememberSaveable { mutableStateOf(false) }
    var collections by rememberSaveable { mutableStateOf(false) }
    var selectedAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    val recent = remember(shelf.recent, book.tracks) { shelf.recent.ids.mapNotNull(book.byId::get) }
    fun browse(group: String = ALL_MUSIC, offline: Boolean = false) {
        vm.offline.opened = offline
        shelf.view(group)
        library(false)
    }
    fun search() {
        vm.leaveSources()
        library(true)
    }
    fun play(request: PlayRequest) {
        showRecent = false
        editor()
        vm.playTrack(request)
    }
    if (collections) CollectionPanel(vm, selectedAlbum, { collections = false }, ::play)
    if (showMix) MixPanel(vm, { showMix = false }, ::play)
    if (showRecent) RecentDialog(vm, recent, { showRecent = false }, ::play)
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        PanelColumn(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val order = vm.layout.visible(LayoutZone.HOME).filter { id ->
                if (!current && vm.busy) return@filter id == "current"
                when (id) {
                    "mix" -> book.tracks.size >= 3
                    "projects" -> vm.projects.index.projects.isNotEmpty() || vm.projects.index.broken > 0 ||
                        vm.projects.error != null
                    "groups" -> book.lists.isNotEmpty() || book.tracks.isNotEmpty() || book.preview.isNotEmpty()
                    "collection", "picks" -> book.tracks.isNotEmpty()
                    "emptyEditor" -> !current
                    else -> true
                }
            }
            if (order.isEmpty()) item("layout") { EmptyLayout(vm, LayoutZone.HOME) }
            for (id in order) {
                when (id) {
                    "current" -> item(id) {
                        if (current) CurrentProject(vm, editor, listen)
                        else WelcomePanel(vm, open) { if (it) search() else browse() }
                    }
                    "groups" -> item(id) {
                        StudioCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(appText(R.string.ui_playlists), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                if (book.tracks.size > 1) TextButton(
                                    enabled = !vm.busy,
                                    onClick = { shelf.playAll(ALL_MUSIC, shuffle = true)?.let(::play) }
                                ) {
                                    StudioIcon(Glyph.Shuffle, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(appText(R.string.ui_listening_stage_shuffle), fontSize = 13.sp)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (book.likes.isNotEmpty()) item(FAVORITES) {
                                    GroupCard(FAVORITES, appText(R.string.ui_favorites), book.likes.size, Glyph.Favorite) { browse(FAVORITES) }
                                }
                                items(book.lists, key = { it.id }) { playlist ->
                                    GroupCard(playlist.id, playlist.name, playlist.ids.size, Glyph.Library) { browse(playlist.id) }
                                }
                                if (book.lineup.isNotEmpty()) item(UP_NEXT) {
                                    GroupCard(UP_NEXT, appText(R.string.ui_queue), book.lineup.size, Glyph.QueueMusic) { browse(UP_NEXT) }
                                }
                                if (book.tracks.isNotEmpty()) item(ALL_MUSIC) {
                                    GroupCard(ALL_MUSIC, appText(R.string.ui_all_tracks), book.tracks.size, Glyph.Album) { browse() }
                                }
                            }
                        }
                    }
                    "picks" -> item(id) {
                        StudioCard {
                            val picks = recent.ifEmpty { book.tracks.takeLast(4).reversed() }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (recent.isEmpty()) appText(R.string.ui_in_my_music) else appText(R.string.ui_recently_played),
                                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                IconButton(onClick = { showRecent = true }) {
                                    StudioIcon(Glyph.AccessTime, appText(R.string.ui_listening_history))
                                }
                            }
                            val count = minOf(picks.size, 4)
                            repeat(count) { index ->
                                val track = picks[index]
                                RecentRow(vm, track, index, count) { play(shelf.choose(track)) }
                            }
                        }
                    }
                    "projects" -> item(id) {
                        HomeProjects(vm)
                    }
                    "collection" -> item(id) {
                        HomeCollections(vm) { selectedAlbum = it; collections = true }
                    }
                    "emptyEditor" -> item(id) {
                        StudioCard {
                            Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable(onClick = editor).heightIn(min = 48.dp)) {
                                StudioIcon(Glyph.Tune, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(12.dp))
                                TrackLabels(Modifier.weight(1f), appText(R.string.ui_open_studio), appText(R.string.ui_adjust_your_sound_before_choosing_a_track))
                                StudioIcon(Glyph.Forward, null, Modifier.size(20.dp))
                            }
                        }
                    }
                    "sources" -> item(id) {
                        StudioCard {
                            if (current) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OpenEntry(Modifier.weight(1f), Glyph.QueueMusic, appText(R.string.ui_my_music)) { browse() }
                                    OpenEntry(Modifier.weight(1f), Glyph.Search, appText(R.string.ui_studio_home_search), ::search)
                                }
                            } else SectionTitle(appText(R.string.ui_music_sources))
                            CatalogSources(vm, "") { library(true) }
                            if (vm.projects.index.projects.isEmpty()) RestoreProjectButton(vm)
                            if (vm.offline.hasContent) {
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                        .clickable { browse(offline = true) }.heightIn(min = 48.dp)
                                        .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically
                                ) {
                                    StudioIcon(Glyph.Download, null, Modifier.size(21.dp), MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(10.dp))
                                    Text(appText(R.string.ui_offline_copies), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text(vm.offline.summary, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    "mix" -> item(id) {
                        HomeMix(vm, { showMix = true }, ::play)
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentProject(vm: StudioViewModel, edit: () -> Unit, listen: () -> Unit) {
    val audio = vm.source ?: return
    val colors = MaterialTheme.colorScheme
    val title = vm.artwork.title ?: audio.name.withoutAudioExtension()
    val subtitle = vm.artwork.artist ?: vm.currentTrack?.subtitle?.takeIf { it.isNotBlank() }
    StudioCard {
        Row(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = appText(R.string.ui_open_player), onClick = listen),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LibraryCover(vm, vm.currentTrackUri.orEmpty(), true, 94.dp, badge = false)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    when {
                        vm.loading -> appText(R.string.ui_opening_track)
                        vm.playing -> appText(R.string.ui_studio_home_now_playing)
                        else -> appText(R.string.ui_paused)
                    }, color = colors.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                )
                SongTitle(title, fontSize = 21.sp, lineHeight = 24.sp, letterSpacing = (-.5).sp,
                    fontWeight = FontWeight.Bold)
                SongTitle(subtitle ?: formatTime(vm.end - vm.start).substringBefore('.'), fontSize = 14.sp,
                    color = colors.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StudioButton(onClick = listen, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                StudioIcon(Glyph.Headphones, null, Modifier.size(19.dp))
                Spacer(Modifier.width(7.dp))
                Text(appText(R.string.ui_player))
            }
            OpenEntry(Modifier.weight(1f), Glyph.Tune, appText(R.string.ui_go_to_studio), edit)
        }
    }
}

@Composable
private fun GroupCard(key: String, title: String, count: Int, icon: Glyph, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val simple = LocalVisualMode.current.simple
    val expressive = LocalAppearance.current.expressive
    val dark = LocalAppearance.current.dark
    val tint = when (key) {
        FAVORITES -> Color(0xffeb4778)
        UP_NEXT -> Color(0xff00a99b)
        ALL_MUSIC -> colors.primary
        else -> Color.hsl((key.hashCode().ushr(1) % 360).toFloat(), .64f, .52f)
    }
    val paper = lerp(colors.surface, tint, if (dark) .20f else .15f)
    val paint = lerp(colors.onSurface, tint, if (dark) .52f else .59f)
    val width = 128.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
    val tile = Modifier.width(width).clip(MaterialTheme.shapes.medium).studioFill(paper, tint.copy(.17f))
    val surface = if (simple || expressive) tile else tile.drawWithCache {
        val center = Offset(size.width * .94f, size.height * .09f)
        val brush = Brush.radialGradient(listOf(tint.copy(.46f), tint.copy(0f)), center, size.width * .86f)
        val stroke = Stroke(width = 1.4.dp.toPx())
        onDrawBehind {
            drawRect(brush)
            for (i in 0..5) drawCircle(paint.copy(.15f), size.width * (.14f + i * .06f), center, style = stroke)
        }
    }
    Column(surface.clickable(onClick = open).padding(12.dp)) {
        if (expressive) {
            MaterialEmblem(icon, 44.dp, fill = paint, ink = colors.surface)
        } else Box(Modifier.size(33.dp).background(colors.surface.copy(.66f), CircleShape),
            contentAlignment = Alignment.Center) {
            StudioIcon(icon, null, Modifier.size(19.dp), paint)
        }
        Spacer(Modifier.height(14.dp))
        SongTitle(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(trackCountText(count), color = colors.onSurfaceVariant, fontSize = 12.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecentRow(vm: StudioViewModel, track: LibraryTrack, index: Int, count: Int, play: () -> Unit) {
    val current = track.uri == vm.currentTrackUri && vm.source != null
    if (LocalAppearance.current.expressive) {
        MaterialSong(vm, track, index, count, current, !vm.busy, play)
        return
    }
    val shelf = vm.music
    val liked = track.uri in shelf.book.liked
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
        .clickable(enabled = !vm.busy, onClickLabel = appText(R.string.ui_play), onClick = play).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        LibraryCover(vm, track.uri, current)
        Spacer(Modifier.width(12.dp))
        TrackLabels(Modifier.weight(1f), track.title, track.detail, current, scrollTitle = true)
        IconButton(onClick = { shelf.toggleLike(track) }) {
            StudioIcon(if (liked) Glyph.Favorite else Glyph.Heart,
                if (liked) appText(R.string.ui_remove_from_favorites) else appText(R.string.ui_studio_home_add_to_favorites), Modifier.size(21.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecentDialog(vm: StudioViewModel, items: List<LibraryTrack>, close: () -> Unit, play: (PlayRequest) -> Unit) {
    val shelf = vm.music
    val recent = shelf.recent
    var confirming by rememberSaveable { mutableStateOf(false) }
    StudioSheet(onDismissRequest = close) {
        LazyColumn(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp),
            contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(appText(R.string.ui_history), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_history)) }
                }
                ToggleRow(appText(R.string.ui_remember_recent_plays), recent.enabled) { shelf.clearHistory(it); confirming = false }
                Text(appText(R.string.ui_keeps_up_to_40_tracks_from_my),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (items.isNotEmpty()) {
                    if (!confirming) TextButton(onClick = { confirming = true }) { Text(appText(R.string.ui_clear_history)) }
                    else Row {
                        TextButton(onClick = { confirming = false }) { Text(appText(R.string.ui_cancel)) }
                        TextButton(onClick = { shelf.clearHistory(true); confirming = false }) { Text(appText(R.string.ui_yes_clear)) }
                    }
                } else Spacer(Modifier.height(16.dp))
            }
            itemsIndexed(items, key = { _, track -> track.uri }) { index, track ->
                RecentRow(vm, track, index, items.size) { play(shelf.choose(track)) }
            }
        }
    }
}
