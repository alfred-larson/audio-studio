package studio.audio

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
internal fun ListeningRoom(vm: StudioViewModel, onBack: () -> Unit, library: () -> Unit) {
    ListeningPalette(vm) { ListeningContent(vm, onBack, library) }
}

@Composable
private fun ListeningContent(vm: StudioViewModel, onBack: () -> Unit, library: () -> Unit) {
    val audio = vm.source ?: return
    val scheme = MaterialTheme.colorScheme
    val simple = LocalVisualMode.current.simple
    val context = LocalContext.current.applicationContext
    val store = remember(audio.pcm, vm.streaming) { LyricsLibrary(context, (vm.currentTrackUri ?: audio.name) + "|" + audio.frames) }
    var reversedName by remember(store) { mutableStateOf(store.reversed) }
    val song = remember(audio.pcm, vm.streaming, vm.sourceArtwork, reversedName) {
        val info = songInfo(audio, vm.sourceArtwork)
        if (reversedName && info.inferredOrder) info.reversed() else info
    }
    val reverse = !vm.bypass && vm.params[Param.REVERSE] > .5
    val region = vm.selection
    fun mapFrame(frame: Long) = region.source(frame, reverse)
    val clock = remember(audio.pcm) { mutableLongStateOf(mapFrame(vm.cursor)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(audio.pcm, lifecycle, vm.playing, vm.cursor, reverse, region) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                clock.longValue = mapFrame(vm.playerPosition())
                if (vm.playing) withFrameNanos { } else break
            } while (isActive)
        }
    }

    var monitorSheet by rememberSaveable { mutableStateOf(false) }
    var options by rememberSaveable { mutableStateOf(false) }
    var blur by rememberSaveable { mutableStateOf(false) }
    val monitor = vm.monitorOptions
    val order = remember(vm.layout) { vm.layout.listening() }
    val words = "pages" in order && "WORDS" in vm.layout.visible(LayoutZone.PAGES)
    var preferred by rememberSaveable { mutableStateOf<ListeningPage?>(null) }
    val lyrics: @Composable () -> Unit = {
        val pick: (ListeningPage) -> Unit = { preferred = it }
        // Only the lyrics belong to one file. Keep the queue, tab strip and
        // cover alive while a stream attaches or a new track starts.
        val page = when {
            !words -> LyricsPage(false) {}
            vm.streaming -> LyricsPage(false) {
                EmptyLyrics("", busy = true, streaming = true, choices = false,
                    search = {}, edit = {}, pickFile = {})
            }
            else -> key(audio.pcm) {
                LyricsPane(vm, audio, song, store, { reversedName = true; store.reversed = true },
                    clock, blur, options, { options = false },
                    { blur = !blur }, { vm.seek(region.playback(it, reverse)) }, pick)
            }
        }
        if (page != null) ListeningStage(vm, preferred, page.available, pick, library) {
            key(audio.pcm) { page.content() }
        }
    }
    val part: @Composable (String, Boolean, Dp) -> Unit = { id, compact, monitorHeight ->
        when (id) {
            "monitor" -> if (monitor.mode != MonitorMode.OFF && monitorHeight > 0.dp) {
                OutputMonitor(vm.playing && !monitorSheet, monitor, { monitorSheet = true },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(monitorHeight))
            }
            "seek" -> SeekStrip(vm, clock, reverse, region)
            "transport" -> Box(Modifier.fillMaxWidth().height(if (compact) 70.dp else 84.dp)
                .padding(horizontal = if (compact) 2.dp else 10.dp), contentAlignment = Alignment.Center) {
                PlayerButtons(vm, LayoutZone.ROOM_BUTTONS, library = library, compact = compact)
            }
        }
    }
    val header: @Composable (Boolean) -> Unit = { compact ->
        // Local tags can arrive a few frames after the PCM changes. Keep
        // showing the known library title during that interval.
        val entry = vm.pendingTrack ?: vm.currentTrack?.takeIf {
            !reversedName && vm.sourceArtwork.title.isNullOrBlank() && it.tagTitle.isNotBlank()
        }
        val title = if (entry == null) song else song.copy(title = entry.title, artist = entry.artist)
        ListeningHeader(vm, title, compact, onBack,
            if ("monitor" in order) ({ monitorSheet = true }) else null,
            if (words) ({ options = true }) else null)
        // A custom layout can hide all listening pages. Keep cancel available.
        if ("pages" !in order) StreamProgress(vm)
    }

    // One uninterrupted reading surface. Dim just enough of a bright animated
    // backdrop to keep the typography and transport legible in either theme.
    val backdrop = if (simple) Modifier else Modifier.background(Brush.verticalGradient(listOf(
        scheme.surface.copy(.68f), scheme.surface.copy(.60f), scheme.surface.copy(.78f)
    )))
    BoxWithConstraints(Modifier.fillMaxSize().then(backdrop).safeDrawingPadding()) {
        val roomHeight = maxHeight
        val roomWidth = maxWidth
        val hasPages = "pages" in order
        if (hasPages && maxWidth > roomHeight && maxWidth >= 472.dp) {
            val leftWidth = maxOf(252.dp, maxWidth * .47f)
            val compact = leftWidth < 305.dp || roomHeight < 280.dp
            val height = if (roomHeight >= 246.dp) minOf(96.dp, roomHeight * .21f) else 0.dp
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.fillMaxHeight().width(leftWidth), verticalArrangement = Arrangement.SpaceEvenly) {
                    header(compact)
                    for (id in order) if (id != "pages") key(id) { part(id, compact, height) }
                }
                Box(Modifier.fillMaxHeight().weight(1f)) { lyrics() }
            }
        } else {
            Column(Modifier.widthIn(max = 700.dp).fillMaxSize().align(Alignment.TopCenter)) {
                header(roomWidth < 340.dp || roomHeight < 460.dp)
                if (!hasPages) Spacer(Modifier.weight(1f))
                if (order.isEmpty()) {
                    TextButton(onClick = { vm.arranging = LayoutZone.ROOM },
                        modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(appText(R.string.ui_choose_controls)) }
                }
                val compact = roomWidth < 300.dp || roomHeight < 565.dp
                val height = when {
                    !hasPages -> (roomHeight * .36f).coerceIn(0.dp, (roomHeight - 242.dp).coerceAtLeast(0.dp))
                    roomHeight < 460.dp -> 0.dp
                    roomHeight < 580.dp -> 62.dp
                    else -> 82.dp
                }
                for (id in order) key(id) {
                    if (id == "pages") Box(Modifier.fillMaxWidth().weight(1f)) { lyrics() }
                    else part(id, compact, height)
                }
                if (!hasPages) Spacer(Modifier.weight(1f))
            }
        }
    }
    if (monitorSheet) MonitorSheet(vm) { monitorSheet = false }
}

@Composable
private fun ListeningHeader(vm: StudioViewModel, song: SongInfo, compact: Boolean, back: () -> Unit,
                            monitor: (() -> Unit)?, lyrics: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val audio = vm.source ?: return
    var details by rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    if (details) {
        val track = vm.pendingTrack ?: vm.currentTrack ?: LibraryTrack("", audio.name)
        TrackDetails(vm, track, { details = false }) { vm.playTrack(it) }
    }
    Row(Modifier.fillMaxWidth().height(if (compact) 62.dp else 76.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { StudioIcon(Glyph.Back, appText(R.string.ui_go_to_editor)) }
        Column(Modifier.weight(1f)
            .clickable(onClickLabel = appText(R.string.ui_track_info), role = Role.Button) { details = true }
            .heightIn(min = 48.dp).padding(horizontal = if (compact) 3.dp else 11.dp),
            verticalArrangement = Arrangement.Center) {
            SongTitle(song.title,
                fontSize = if (compact) 15.sp else 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
            SongTitle(song.artist.ifBlank { "Audio Studio" }, fontSize = 13.sp, lineHeight = 17.sp,
                color = colors.onSurface.copy(.73f))
        }
        SleepButton(vm.sleepTimer)
        if (monitor != null) IconButton(onClick = monitor) { StudioIcon(Glyph.GraphicEq, appText(R.string.ui_visualizer)) }
        if (lyrics != null) IconButton(onClick = lyrics, enabled = !vm.streaming) { StudioIcon(Glyph.Lyrics, appText(R.string.ui_lyrics_settings)) }
    }
}

private fun shortTime(seconds: Long) = "${seconds / 60}:" + (seconds % 60).toString().padStart(2, '0')

@Composable
private fun SeekStrip(vm: StudioViewModel, clock: LongState, reverse: Boolean, region: TrimSelection) {
    val from = region.start
    val to = region.end
    val span = (to - from).coerceAtLeast(1)
    val colors = MaterialTheme.colorScheme
    val identity = vm.source?.pcm
    var drag by remember(identity) { mutableStateOf<Float?>(null) }
    val start by rememberUpdatedState(from)
    val length by rememberUpdatedState(span)
    fun relative() = region.playback(clock.longValue, reverse) - from
    fun seek(fraction: Float) = vm.seek(start + (length * fraction.coerceIn(0f, 1f)).toLong())
    val seconds by remember(clock, reverse, region) {
        derivedStateOf { (drag?.let { (span * it).toLong() } ?: relative()) / SAMPLE_RATE }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        val style = LocalAppearance.current
        // Keep the frame clock's draw invalidations inside the seek track.
        // The labels and the lyrics on the other side can stay recorded.
        val touch = Modifier.fillMaxWidth().height(36.dp).graphicsLayer()
            .semantics {
                contentDescription = appText(R.string.ui_playback_position)
                progressBarRangeInfo = ProgressBarRangeInfo(seconds.toFloat(), 0f..(span.toFloat() / SAMPLE_RATE))
                setProgress { value -> seek(value * SAMPLE_RATE / span); true }
            }.pointerInput(identity) {
                detectTapGestures { seek(it.x / size.width) }
            }.pointerInput(identity) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f) },
                    onDragCancel = { drag = null },
                    onDragEnd = { drag?.let { seek(it) }; drag = null }
                ) { event, _ ->
                    event.consume()
                    drag = (event.position.x / size.width).coerceIn(0f, 1f)
                }
            }
        fun position() = (drag ?: relative().toFloat() / span).coerceIn(0f, 1f)
        if (style.expressive) {
            val animate = style.animations && !LocalVisualMode.current.simple && vm.playing && drag == null
            Box(touch, contentAlignment = Alignment.Center) {
                // The parent exposes seconds to TalkBack. The decorative wave
                // must not introduce a second 0..1 progress control.
                LinearWavyProgressIndicator(progress = ::position,
                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
                    trackColor = colors.onSurface.copy(.24f), gapSize = 8.dp, stopSize = 3.dp,
                    wavelength = 24.dp, waveSpeed = if (animate) 28.dp else 0.dp,
                    amplitude = if (animate) WavyProgressIndicatorDefaults.indicatorAmplitude else { _ -> 0f })
                Canvas(Modifier.matchParentSize()) {
                    val x = position() * size.width
                    val r = if (drag == null) 10.dp.toPx() else 14.dp.toPx()
                    drawLine(colors.primary, Offset(x, center.y - r), Offset(x, center.y + r),
                        4.dp.toPx(), StrokeCap.Round)
                }
            }
        } else Canvas(touch) {
            val x = size.width * position()
            val h = if (drag == null) 4.dp.toPx() else 6.dp.toPx()
            val y = center.y
            drawLine(colors.onSurface.copy(.23f), Offset(0f, y), Offset(size.width, y), h, StrokeCap.Round)
            drawLine(colors.primary, Offset(0f, y), Offset(x, y), h, StrokeCap.Round)
            drawCircle(colors.primary, if (drag == null) 5.dp.toPx() else 8.dp.toPx(), Offset(x, y))
        }
        val timeStyle = LocalTextStyle.current.copy(fontFeatureSettings = "tnum",
            fontFamily = LocalNumericFont.current, fontSize = 12.sp, lineHeight = 16.sp)
        PlaybackTimes(vm, shortTime(seconds), shortTime(span / SAMPLE_RATE), timeStyle,
            colors.onSurface.copy(.72f)) { relative() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private class LyricsPage(val available: Boolean, val content: @Composable () -> Unit)

@Composable
private fun LyricsPane(vm: StudioViewModel, audio: AudioSource, song: SongInfo,
                       store: LyricsLibrary, confirmReverse: () -> Unit,
                       clock: LongState, blur: Boolean, options: Boolean, close: () -> Unit,
                       toggleBlur: () -> Unit, seek: (Long) -> Unit,
                       show: (ListeningPage) -> Unit): LyricsPage? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(store.automatic) }
    var correction by remember { mutableIntStateOf(store.correction) }
    var raw by remember { mutableStateOf("") }
    var embedded by remember { mutableStateOf<String?>(null) }
    val parsed = remember(raw) { parseLyrics(raw) }
    var query by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var choices by remember { mutableStateOf(emptyList<LyricsChoice>()) }
    var message by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var job by remember { mutableStateOf<Job?>(null) }
    var stamping by remember { mutableStateOf(false) }
    val stamps = remember { mutableStateListOf<Long>() }
    val words = remember(parsed) { parsed.lines.filter { it.text.isNotBlank() } }
    val sourceMs = remember { derivedStateOf { clock.longValue * 1000 / SAMPLE_RATE } }
    val active by remember(parsed, correction) { derivedStateOf { parsed.indexAt(sourceMs.value - correction) } }

    fun runTask(action: suspend () -> Unit) {
        job?.cancel()
        loading = true
        message = ""
        job = scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: java.net.UnknownHostException) { message = appText(R.string.ui_cant_reach_the_lyrics_catalog) }
            catch (_: java.net.SocketTimeoutException) { message = appText(R.string.ui_the_lyrics_catalog_took_too_long_to) }
            catch (_: java.net.ConnectException) { message = appText(R.string.ui_cant_reach_the_lyrics_catalog) }
            catch (_: SecurityException) { message = appText(R.string.ui_cant_access_this_file_select_it_again) }
            catch (_: Exception) { message = appText(R.string.ui_couldnt_open_lyrics) }
            finally { if (isActive) loading = false }
        }
    }

    suspend fun applyText(value: String, id: Long? = null, automatic: Boolean = false) {
        if (!hasLyricsText(value)) {
            message = appText(R.string.ui_no_lyrics_in_this_file)
            return
        }
        try {
            store.save(value)
        } catch (_: java.io.IOException) {
            message = appText(R.string.ui_couldnt_save_lyrics_on_this_device)
            return
        }
        selectedId = id
        raw = value
        correction = 0
        store.correction = 0
        if (!automatic) {
            editing = false
            stamping = false
            stamps.clear()
            show(ListeningPage.WORDS)
            dialog = false
            close()
        }
    }

    suspend fun findLyrics(term: String, target: SongInfo, automatic: Boolean) {
        val found = if (automatic) store.automaticSearch(target, vm.sourceArtwork.album) else store.search(term, target.duration)
        currentCoroutineContext().ensureActive()
        choices = found.choices
        if (found.reversed) {
            confirmReverse()
            query = target.reversed().query
        }
        when {
            found.text != null -> applyText(found.text, found.selected?.id, automatic)
            found.missingText && choices.isEmpty() -> message = appText(R.string.ui_no_lyrics_on_lrclib_yet)
            found.missingText -> message = appText(R.string.ui_only_other_versions_have_lyrics)
            choices.isEmpty() -> message = appText(R.string.ui_lyrics_not_found)
            else -> message = appText(R.string.ui_choose_a_version) + choices.size
        }
    }

    val keyboard = LocalSoftwareKeyboardController.current
    fun search(automatic: Boolean = false) {
        val term = query.ifBlank { song.query }
        if (term.isBlank()) return
        keyboard?.hide()
        choices = emptyList()
        runTask { findLyrics(term, song, automatic) }
    }

    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runTask {
            val value = withContext(Dispatchers.IO) {
                val reader = requireNotNull(context.contentResolver.openInputStream(uri)).bufferedReader()
                reader.use {
                    val chars = CharArray(128001)
                    var n = 0
                    while (n < chars.size) {
                        val count = it.read(chars, n, chars.size - n)
                        if (count < 0) break
                        n += count
                    }
                    if (n == chars.size) return@withContext null
                    String(chars, 0, n)
                }
            }
            if (value == null) message = appText(R.string.ui_lyrics_exceed_128_000_characters)
            else applyText(value)
        }
    }
    LaunchedEffect(Unit) {
        runTask {
            val cached = store.cached()
            embedded = withContext(Dispatchers.IO) {
                embeddedLyrics(audio.original)
            }
            raw = cached ?: embedded.orEmpty()
            if (raw.isEmpty() && auto) {
                vm.awaitArtwork()
                val info = songInfo(audio, vm.sourceArtwork)
                val latest = if (store.reversed && info.inferredOrder) info.reversed() else info
                query = latest.query
                if (auto && vm.source === audio) findLyrics(latest.query, latest, true)
            }
        }
    }

    if (options || dialog) {
        fun dismiss() { dialog = false; editing = false; custom = false; close() }
        StudioSheet(onDismissRequest = { dismiss() }) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (editing) appText(R.string.ui_custom_lyrics) else appText(R.string.ui_lyrics), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = { dismiss() }) { Text(appText(R.string.ui_done)) }
                }
                if (editing) {
                    StudioTextField(value = draft, onValueChange = { draft = it.take(128000) },
                        modifier = Modifier.fillMaxWidth().height(220.dp), placeholder = { Text(appText(R.string.ui_paste_plain_text_lrc_srt_or_webvtt)) })
                    StudioButton(enabled = draft.isNotBlank() && !loading, onClick = {
                        runTask { applyText(draft) }
                    }) { Text(appText(R.string.ui_save)) }
                } else {
                    if (parsed.synced) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(appText(R.string.ui_offset), Modifier.weight(1f))
                            TextButton(onClick = { correction -= 100; store.correction = correction }) { Text("−100") }
                            TextButton(onClick = { correction = 0; store.correction = 0 }) { Text(appText(R.string.ui_ms, correction)) }
                            TextButton(onClick = { correction += 100; store.correction = correction }) { Text("+100") }
                        }
                        if (remember(parsed) { parsed.lines.any { it.words.isNotEmpty() } }) {
                            Text(appText(R.string.ui_word_timing_available_tap_a_word_to),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!LocalVisualMode.current.simple) ToggleRow(appText(R.string.ui_blur_distant_lines), blur) { toggleBlur() }
                    }
                    StudioTextField(query, { query = it.take(200) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(song.query, maxLines = 1) },
                        singleLine = true, label = { Text(appText(R.string.ui_artist_and_track)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { if (!loading) search() }),
                        trailingIcon = {
                            IconButton(enabled = !loading, onClick = { search() }) { StudioIcon(Glyph.Search, appText(R.string.ui_find)) }
                        })
                    ToggleRow(appText(R.string.ui_search_lrclib_automatically), auto) {
                        auto = it
                        store.automatic = it
                        if (it && raw.isEmpty()) search(true)
                        if (!it && loading) { job?.cancel(); loading = false }
                    }
                    embedded?.let { original ->
                        if (original == raw) {
                            Text(appText(R.string.ui_embedded_lyrics), color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge)
                        } else {
                            TextButton(enabled = !loading, onClick = { runTask { applyText(original) } }) {
                                Text(appText(R.string.ui_restore_embedded_lyrics))
                            }
                        }
                    }
                    Text(appText(R.string.ui_first_we_check_for_lyrics_on_your),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { vm.pickDocument { importFile.launch(arrayOf("*/*")) } }) { Text(appText(R.string.ui_open_file)) }
                        CaptionExportButton(vm, parsed, correction)
                        TextButton(onClick = { custom = !custom }) { Text(if (custom) appText(R.string.ui_collapse) else appText(R.string.ui_custom_lyrics)) }
                    }
                    Text(appText(R.string.ui_lrc_txt_srt_or_webvtt), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall)
                    if (custom) {
                        TextButton(onClick = { draft = raw; editing = true }) { Text(appText(R.string.ui_enter_lyrics)) }
                        if (words.isNotEmpty()) TextButton(onClick = {
                            message = ""
                            stamps.clear()
                            stamping = true
                            dismiss()
                        }) { Text(appText(R.string.ui_sync_lyrics)) }
                    }
                }
                if (loading) StudioProgress(Modifier.fillMaxWidth())
                if (message.isNotBlank()) Text(message, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                if (!editing) choices.forEach { choice ->
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().clickable(enabled = !loading) {
                        runTask {
                            val text = store.text(choice)
                            if (hasLyricsText(text)) applyText(text, choice.id)
                            else {
                                choices = choices.filterNot { it.id == choice.id }
                                message = appText(R.string.ui_no_lyrics_for_this_recording)
                            }
                        }
                    }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        StudioIcon(if (choice.id == selectedId) Glyph.Check else Glyph.Lyrics, null, Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(choice.info.title, fontWeight = FontWeight.SemiBold)
                            val type = if (choice.synced) appText(R.string.ui_synced) else appText(R.string.ui_plain_text)
                            Text(listOf(choice.info.artist, choice.album, type).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(shortTime(choice.info.duration.roundToLong()), fontSize = 12.sp, fontFamily = LocalNumericFont.current)
                    }
                }
            }
        }
    }

    if (stamping && words.isNotEmpty()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.Center) {
            Text(appText(R.string.ui_timed_of, stamps.size, words.size), fontSize = 13.sp)
            Text(words.getOrNull(stamps.size)?.text ?: appText(R.string.ui_all_lines_synced), fontSize = 22.sp,
                fontWeight = FontWeight.Bold, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (stamps.size < words.size) {
                StudioButton(onClick = {
                    val now = sourceMs.value
                    if (now > (stamps.lastOrNull() ?: -1L)) { message = ""; stamps.add(now) }
                    else message = appText(R.string.ui_seek_past_the_previous_timestamp)
                }) { Text(appText(R.string.ui_line_starts_now)) }
            } else {
                StudioButton(enabled = !loading, onClick = {
                    val saved = words.mapIndexed { i, line -> timedRow(stamps[i], line.text) }.joinToString("\n")
                    runTask { applyText(saved) }
                }) { Text(appText(R.string.ui_save_timestamps)) }
            }
            Row {
                TextButton(onClick = { stamping = false; stamps.clear() }) { Text(appText(R.string.ui_cancel)) }
                TextButton(enabled = stamps.isNotEmpty(), onClick = { stamps.removeAt(stamps.lastIndex) }) { Text(appText(R.string.ui_undo_last_step)) }
            }
            if (message.isNotBlank()) Text(message, fontSize = 12.sp)
        }
        return null
    }

    return LyricsPage(raw.isNotBlank()) {
        if (raw.isBlank()) EmptyLyrics(
            message, loading, streaming = false, choices = choices.isNotEmpty(),
            search = {
                dialog = true
                if (choices.isEmpty() && message.isBlank()) search(automatic = true)
            },
            edit = { dialog = true; draft = raw; editing = true },
            pickFile = { vm.pickDocument { importFile.launch(arrayOf("*/*")) } }
        ) else TranslatedLyrics(vm.translations, parsed, active) { translations ->
            LyricsScroll(parsed, active, blur, translations, sourceMs, correction) { ms ->
                seek((ms + correction) * SAMPLE_RATE / 1000)
            }
        }
    }
}

@Composable
private fun LyricsScroll(
    parsed: TimedText, active: Int, blur: Boolean, translations: Map<Int, String>,
    clock: State<Long>, correction: Int, seek: (Long) -> Unit
) {
    val list = rememberLazyListState()
    val dragging by list.interactionSource.collectIsDraggedAsState()
    var manual by remember(parsed) { mutableStateOf(false) }
    LaunchedEffect(dragging) {
        if (dragging) manual = true
        else if (manual) {
            delay(4500)
            manual = false
        }
    }
    LaunchedEffect(active, manual, parsed) {
        if (!manual && parsed.synced) {
            val target = active.coerceAtLeast(0)
            if (abs(list.firstVisibleItemIndex - target) > 6) list.scrollToItem(target)
            else list.animateScrollToItem(target)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bilingual = translations.isNotEmpty()
        val focus = if (bilingual) { if (maxHeight < 320.dp) .16f else .26f } else .36f
        val top = if (parsed.synced) maxHeight * focus else 28.dp
        val bottom = if (parsed.synced) maxHeight - top else 36.dp
        val compact = maxWidth < 300.dp || maxHeight < 260.dp
        val font = when {
            compact -> 18.sp
            maxWidth < 355.dp || maxHeight < 300.dp -> 22.sp
            bilingual -> 25.sp
            else -> 27.sp
        }
        val inset = if (compact) 14.dp else 22.dp
        val duration = LocalAppearance.current.duration(240)
        val simple = LocalVisualMode.current.simple
        val edges = if (simple) Modifier else {
            val fade = remember {
                Brush.verticalGradient(0f to Color.Transparent, .12f to Color.Black, .86f to Color.Black, 1f to Color.Transparent)
            }
            Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent { drawContent(); drawRect(fade, blendMode = BlendMode.DstIn) }
        }
        LazyColumn(Modifier.fillMaxSize().then(edges),
            state = list, contentPadding = PaddingValues(start = inset, end = inset, top = top, bottom = bottom)) {
            itemsIndexed(parsed.lines) { i, line ->
                val selected = i == active
                val distance = abs(i - active)
                val emphasis by animateFloatAsState(if (selected) 1f else 0f, tween(duration), label = appText(R.string.ui_current_line))
                val dim = if (!parsed.synced || manual) .87f else if (distance <= 1) .64f else .44f
                val translation = translations[i]?.takeUnless { it.equals(line.text, ignoreCase = true) }
                Column(Modifier.fillMaxWidth().clickable(enabled = parsed.synced) {
                        manual = false
                        seek(line.ms)
                    }.padding(vertical = if (compact) 7.dp else 10.dp).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        alpha = dim + (1f - dim) * emphasis
                        scaleX = .92f + .08f * emphasis
                        scaleY = scaleX
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, .5f)
                    }.then(if (!simple && blur && parsed.synced && !manual && distance > 1) Modifier.blur(2.dp) else Modifier)) {
                    KaraokeLine(line, selected, clock, correction, font) { ms ->
                        manual = false
                        seek(ms)
                    }
                    if (translation != null) {
                        Text(translation, modifier = Modifier.padding(top = 5.dp),
                            fontSize = font * (if (compact) .76f else .69f), lineHeight = font * .96f, fontWeight = FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(.9f))
                    }
                }
            }
        }
        if (manual && parsed.synced) StudioButton(style = ButtonStyle.TONAL, onClick = { manual = false },
            modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp)) { Text(appText(R.string.ui_jump_to_current_line)) }
    }
}
