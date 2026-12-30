package studio.audio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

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
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            when (page) {
                ListeningPage.COVER -> ListeningCover(vm) {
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
            Row(
                Modifier.fillMaxWidth().clip(CircleShape)
                    .background(scheme.surfaceVariant.copy(.72f)).selectableGroup().padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (choice in pages) {
                    val active = page == choice
                    val ink = if (active) scheme.onPrimary else scheme.onSurfaceVariant
                    Row(
                        Modifier.weight(1f).clip(CircleShape)
                            .then(if (active) Modifier.background(scheme.primary) else Modifier)
                            .selectable(active, role = Role.Tab) {
                                if (!active || preferred == null) {
                                    haptics.click()
                                    show(choice)
                                }
                            }.heightIn(min = 40.dp).padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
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
}

@Composable
private fun ListeningCover(vm: StudioViewModel, queue: () -> Unit) {
    val image = vm.artwork.bitmap
    val seed = vm.currentTrackUri ?: vm.source?.name.orEmpty()
    val scheme = MaterialTheme.colorScheme
    val simple = LocalVisualMode.current.simple
    val haptics = rememberPixelHaptics()
    val track = vm.currentTrack
    val songs = vm.lineup
    val wrap = vm.repeatMode == RepeatMode.PLAYLIST
    val following = remember(songs, vm.currentTrackUri, wrap) { songs.adjacent(vm.currentTrackUri, true, wrap) }
    val shape = RoundedCornerShape(8)
    val motion = LocalAppearance.current.duration(200)
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 6.dp)) {
        val footer = maxHeight >= 264.dp && (songs.isNotEmpty() || track != null)
        val cap = if (footer) maxHeight - 60.dp else maxHeight
        val edge = minOf(cap, maxWidth, 482.dp).coerceAtLeast(1.dp)
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            var displacement by remember(seed, vm.busy) { mutableFloatStateOf(0f) }
            val offset by animateFloatAsState(
                displacement, tween(if (simple || displacement != 0f) 0 else motion),
                label = appText(R.string.ui_artwork_position)
            )
            val cover = Modifier.size(edge).graphicsLayer {
                translationX = offset * size.width
                if (!simple) {
                    rotationZ = offset * 8f
                    alpha = 1f - abs(offset) * .68f
                }
            }.then(if (simple || edge < 82.dp) Modifier else Modifier.shadow(9.dp, shape))
                .clip(shape).background(scheme.surfaceVariant)
                .pointerInput(seed, vm.busy, following?.uri, songs.isNotEmpty()) {
                    if (vm.busy || songs.isEmpty()) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragCancel = { displacement = 0f },
                        onDragEnd = {
                            val x = displacement
                            displacement = 0f
                            if (x <= -.18f && following != null) {
                                haptics.click()
                                vm.nextTrack()
                            } else if (x >= .18f) {
                                haptics.click()
                                vm.previousTrack()
                            }
                        }
                    ) { event, delta ->
                        event.consume()
                        displacement = (displacement + delta / size.width.coerceAtLeast(1)).coerceIn(-.46f, .46f)
                    }
                }.border(1.dp, scheme.onSurface.copy(.09f), shape)
            if (image != null) {
                Image(remember(image) { image.asImageBitmap() }, appText(R.string.ui_track_artwork), cover, contentScale = ContentScale.Crop)
            } else {
                GeneratedCover(seed, cover)
            }
            if (footer) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.widthIn(max = 482.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
            items(songs, key = { it.uri }) { song ->
                val playing = active == song.uri
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .then(if (playing) Modifier.background(scheme.primaryContainer.copy(.8f)) else Modifier)
                        .semantics { selected = playing }
                        .clickable(enabled = !vm.exporting && !vm.restoring) {
                            if (playing) vm.togglePlay() else vm.playTrack(vm.music.choose(song, UP_NEXT))
                        }.padding(horizontal = 7.dp, vertical = 7.dp),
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
        StudioIcon(Glyph.Lyrics, null, Modifier.size(32.dp), colors.primary)
        Spacer(Modifier.height(10.dp))
        Text(when {
            streaming -> appText(R.string.ui_lyrics_will_appear_when_the_track_loads)
            busy -> appText(R.string.ui_finding_lyrics)
            else -> message.ifBlank { appText(R.string.ui_add_lyrics_to_this_track) }
        }, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(.56f))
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
