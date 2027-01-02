package studio.audio

import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

// Keep unconsumed list motion inside the content, including flings at the first row.
internal object LibraryScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(0f, available.y)
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(0f, available.y)
}

private enum class MusicTab(private val caption: StudioLabel, val icon: Glyph) {
    MINE(StudioLabel("Моя музыка", "My music", "Моя музика"), Glyph.QueueMusic), FIND(StudioLabel("Поиск", "Search", "Пошук"), Glyph.Search), FOR_YOU(StudioLabel("Для вас", "For you", "Для вас"), Glyph.Headphones);

    val title: String get() = caption.text
}

@Composable
internal fun compactLibrary(): Boolean {
    val density = LocalDensity.current
    val height = LocalConfiguration.current.screenHeightDp
    return height < 635 || height / density.fontScale < 540 || WindowInsets.ime.getBottom(density) > 0
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySheet(
    vm: StudioViewModel,
    startOnline: Boolean,
    recognitionSearch: Int,
    youtubeList: LazyListState,
    libraryList: LazyListState,
    saveOnline: (String) -> Unit,
    openLink: (String) -> Unit,
    openTrack: (PlayRequest) -> Unit,
    showTrack: (player: Boolean) -> Unit,
    dismiss: () -> Unit
) {
    var selection by rememberSaveable(recognitionSearch) {
        mutableStateOf(when {
            startOnline || vm.onlineDownload != null || vm.youtubeSearching -> MusicTab.FIND
            else -> MusicTab.MINE
        })
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current.applicationContext
    val preview = remember(vm, scope) { PreviewSession(scope, OnlinePreview(context), vm.youtube::stream) }
    val recommendations = vm.catalog.network.sites.isNotEmpty()
    val tab = if (selection == MusicTab.FOR_YOU && !recommendations) MusicTab.FIND else selection
    val keyboard = LocalSoftwareKeyboardController.current
    val scheme = MaterialTheme.colorScheme
    val compact = compactLibrary()
    val height = LocalConfiguration.current.screenHeightDp
    val hasPlayer = height >= 635 && height / LocalDensity.current.fontScale >= 540
    var pinHint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pinHint) {
        if (pinHint != null) {
            delay(3100)
            pinHint = null
        }
    }
    LaunchedEffect(vm.offline.reveal) {
        if (vm.offline.reveal) {
            keyboard?.hide()
            selection = MusicTab.MINE
            vm.offline.opened = true
            vm.offline.reveal = false
        }
    }
    vm.imports.change?.let { PlaylistUpdate(vm.imports, it) }
    val play: (PlayRequest) -> Unit = {
        keyboard?.hide()
        openTrack(it)
        if (!hasPlayer || !vm.keepBrowsing) dismiss()
    }
    StudioSheet(
        onDismissRequest = dismiss,
        overBackdrop = true,
        dragHandle = {
            Box(Modifier.fillMaxWidth().height(if (compact) 22.dp else 30.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(42.dp, 4.dp).background(scheme.onSurfaceVariant.copy(.55f), CircleShape))
            }
        }
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight()
                .nestedScroll(LibraryScrollBoundary)
                // Only the handle above this column can drag the sheet.
                .draggable(rememberDraggableState { }, Orientation.Vertical)
                .navigationBarsPadding().imePadding().padding(horizontal = if (compact) 12.dp else 16.dp)
        ) {
            if (!compact) {
                LibraryHeading(
                    vm,
                    count = if (tab == MusicTab.FOR_YOU) {
                        val count = vm.discovery.count
                        if (count > 0 && !vm.discovery.loading) trackCountText(count) else ""
                    } else trackCountText(vm.playlist.size),
                    downloads = tab == MusicTab.MINE && !vm.offline.opened && vm.offline.hasContent,
                    pin = { stay ->
                        vm.changeBrowsing(stay)
                        pinHint = if (stay) appText(R.string.ui_the_list_will_stay_open_during_playback)
                            else appText(R.string.ui_library_sheet_the_list_will_close_when_a_track)
                    },
                    dismiss = dismiss
                )
            }
            MusicTabs(tab, recommendations) {
                keyboard?.hide()
                selection = it
            }
            Spacer(Modifier.height(if (compact) 6.dp else 12.dp))
            when (tab) {
                MusicTab.MINE -> if (vm.offline.opened) OfflinePanel(vm, play)
                    else LocalMusic(vm, libraryList, openLink, play)
                MusicTab.FIND, MusicTab.FOR_YOU -> key(tab) {
                    SearchPanel(vm, preview, youtubeList, saveOnline, openLink, play,
                        discover = tab == MusicTab.FOR_YOU,
                        addMusic = {
                            vm.offline.opened = false
                            selection = MusicTab.MINE
                        },
                        browseDevice = {
                            vm.device.enter("")
                            selection = MusicTab.FIND
                        })
                }
            }
            // Keep notices below the weighted list. They can resize its
            // viewport but never move the toolbar or the first visible result.
            val importing = vm.imports.working || vm.imports.notice != null
            val progress = tab == MusicTab.MINE &&
                (vm.offline.active != null || vm.offline.message != null)
            if (importing || vm.music.notice != null || progress || pinHint != null) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).insetGlass().semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    shape = MaterialTheme.shapes.medium,
                    color = if (LocalAppearance.current.liquidGlass) Color.Transparent
                        else scheme.surfaceVariant,
                    contentColor = scheme.onSurface
                ) {
                    Box(Modifier.fillMaxWidth().padding(start = 12.dp), contentAlignment = Alignment.CenterStart) {
                        when {
                            importing -> ImportNotice(vm.imports)
                            vm.music.notice != null -> PlaylistNotice(vm.music)
                            progress -> OfflineNotice(vm.offline)
                            else -> Text(pinHint.orEmpty(), Modifier.padding(vertical = 12.dp, horizontal = 5.dp),
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if (!compact && !preview.playing) {
                LibraryPlayback(vm, listen = { showTrack(true) }, edit = { showTrack(false) })
            }
        }
    }
}

@Composable
private fun MusicTabs(current: MusicTab, recommendations: Boolean, select: (MusicTab) -> Unit) {
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    val tabs = remember(recommendations) { MusicTab.entries.filter { recommendations || it != MusicTab.FOR_YOU } }
    val measurer = LocalStudioMeasurer.current
    val style = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    BoxWithConstraints(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
        .studioFill(scheme.surfaceVariant, scheme.surface.copy(.33f)).padding(4.dp)) {
        // Use the selected typeface and system text scale. Keep all labels visible
        // before spending spare width on icons. Don't let a wide label eat a neighbour.
        val density = LocalDensity.current
        val room = constraints.maxWidth
        val ln = with(density) { 12.dp.toPx() }
        val icon = with(density) { 22.dp.toPx() }
        val touch = with(density) { 48.dp.toPx() }
        fun widths(size: Int) = tabs.map {
            measurer.measure(it.title, style = style.copy(fontSize = size.sp), maxLines = 1).size.width.toFloat()
        }
        fun total(values: List<Float>, icons: Boolean) = values.sumOf {
            maxOf(touch, it + ln + if (icons) icon else 0f).toDouble()
        }.toFloat()
        val normal = widths(13)
        val compact = total(normal, true) > room
        val small = if (compact) widths(12) else normal
        val icons = total(small, true) <= room
        val reduce = compact && (icons || total(normal, false) > room)
        val single = if (reduce) small else normal
        val wrap = total(single, false) > room
        // At accessibility scales, size each tab to its widest word. Equal
        // thirds can clip the last character of «музыка» on a 320 dp screen.
        val sizes = if (!wrap) single else tabs.map { tab ->
            tab.title.split(' ').maxOf { word ->
                measurer.measure(word, style = style.copy(fontSize = 12.sp), maxLines = 1).size.width.toFloat()
            }
        }
        val shrink = if (wrap) (room / total(sizes, false)).coerceAtMost(1f) else 1f
        val font = if (reduce) (12f * shrink).sp else 13.sp
        val rowHeight = if (wrap) with(density) { (32f * shrink).sp.toDp() + 8.dp } else 42.dp
        val space = ((room - total(sizes, icons)) / tabs.size).coerceAtLeast(0f)
        val weights = sizes.map { space + maxOf(touch, it + ln + if (icons) icon else 0f) }
        Box(Modifier.selectableGroup()) {
            StudioSegments(weights, tabs.indexOf(current), Role.Tab, rowHeight, { i ->
                if (tabs[i] != current) {
                    haptics.click()
                    select(tabs[i])
                }
            }) { i, ink ->
                val tab = tabs[i]
                if (icons) {
                    StudioIcon(tab.icon, null, Modifier.size(17.dp), ink)
                    Spacer(Modifier.width(5.dp))
                }
                Text(tab.title, style = style, fontSize = font, lineHeight = (16f * shrink).sp,
                    color = ink, maxLines = if (wrap) 2 else 1,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun ImportNotice(imports: LibraryImports) {
    val notice = imports.notice
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(5500)
            imports.clearNotice()
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (imports.working) StudioProgress(Modifier.weight(1f))
        else Text(notice.orEmpty(), Modifier.weight(1f), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = { if (imports.working) imports.cancel() else imports.clearNotice() }) {
            StudioIcon(Glyph.Close, if (imports.working) appText(R.string.ui_cancel_import) else appText(R.string.ui_dismiss_message), Modifier.size(19.dp))
        }
    }
}

@Composable
private fun ColumnScope.LocalMusic(
    vm: StudioViewModel,
    list: LazyListState,
    openLink: (String) -> Unit,
    play: (PlayRequest) -> Unit
) {
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addFiles(it) }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::addFolder) }
    val playlist = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm.imports::importFile) }
    fun openPlaylist() = vm.pickDocument { playlist.launch(arrayOf("*/*")) }
    var linkDialog by rememberSaveable { mutableStateOf(false) }
    if (linkDialog) {
        AudioLinkDialog(
            close = { linkDialog = false },
            file = { linkDialog = false; openPlaylist() },
            open = { linkDialog = false; openLink(it) },
            add = { text, title, linked -> linkDialog = false; vm.imports.addUrl(text, title, linked) }
        )
    }

    PlaylistTracks(vm, list, play, ::openPlaylist) {
        val gap = if (LocalAppearance.current.expressive) ButtonGroupDefaults.ConnectedSpaceBetween else 8.dp
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            AddSource(appText(R.string.ui_files), Glyph.AudioFile, ButtonJoin.START) {
                vm.pickDocument { files.launch(arrayOf("audio/*", "application/ogg", "video/webm")) }
            }
            AddSource(appText(R.string.ui_folder), Glyph.FolderOpen, ButtonJoin.MIDDLE, enabled = !vm.scanning) { vm.pickDocument { folder.launch(null) } }
            AddSource(appText(R.string.ui_link), Glyph.Link, ButtonJoin.END, enabled = !vm.imports.working && !vm.exporting) { linkDialog = true }
        }
    }
}

@Composable
private fun RowScope.AddSource(
    title: String, icon: Glyph, join: ButtonJoin, enabled: Boolean = true, action: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val style = LocalAppearance.current
    @Composable fun Content(modifier: Modifier) {
        Column(modifier.heightIn(min = 58.dp).padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            StudioIcon(icon, null, Modifier.size(22.dp), if (enabled) colors.primary else colors.outline)
            Spacer(Modifier.height(4.dp))
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    if (style.liquidGlass || style.expressive) {
        StudioButton(action, Modifier.weight(1f), enabled, PaddingValues(0.dp), ButtonStyle.TONAL, join) {
            if (style.iris) {
                // Give all three labels the same priority as the tabs above them.
                val room = LocalWindowInfo.current.containerDpSize.width.value / LocalDensity.current.fontScale
                Row(Modifier.padding(horizontal = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (room >= 290) {
                        StudioIcon(icon, null, Modifier.size(18.dp), LocalContentColor.current)
                        Spacer(Modifier.width(5.dp))
                    }
                    FittedLabel(title, maximum = 13.sp, minimum = 10.sp,
                        style = LocalTextStyle.current.copy(fontWeight = FontWeight.SemiBold))
                }
            } else {
                Content(Modifier.fillMaxWidth())
            }
        }
    } else {
        Content(Modifier.weight(1f).clip(MaterialTheme.shapes.small).background(colors.primaryContainer)
            .clickable(enabled = enabled, onClick = action))
    }
}

@Composable
internal fun LibraryCover(
    vm: StudioViewModel, uri: String, current: Boolean,
    size: androidx.compose.ui.unit.Dp = 46.dp, badge: Boolean = true
) {
    val playingArt = if (current) vm.artwork.bitmap else null
    val image = playingArt ?: rememberLibraryArt(vm, uri)
    MusicCover(size, current && badge, vm.playing) {
        if (image != null) {
            Image(remember(image) { image.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            GeneratedCover(uri.ifBlank { vm.source?.name.orEmpty() }, Modifier.fillMaxSize())
        }
    }
}

// Both the list and the artwork swipe use the same bounded thumbnail cache.
// Never open a remote audio stream just to preview its cover.
@Composable
internal fun rememberLibraryArt(vm: StudioViewModel, uri: String): android.graphics.Bitmap? {
    val covers = vm.libraryCovers
    val project = if (uri.startsWith(PROJECT_REF)) vm.projects.lookup(uri.substring(PROJECT_REF.length)) else null
    val cacheKey = project?.artCacheKey ?: uri
    if (project == null && !uri.startsWith("content:") && !uri.startsWith("file:")) return covers.cached(uri)
    return key(cacheKey) {
        val thumbnail by produceState(remember { covers.cached(cacheKey) }) {
            value = if (project == null) covers.load(uri)
                else covers.load(cacheKey) { vm.projects.thumbnail(project, vm.coverImages) }
        }
        thumbnail
    }
}

@Composable
internal fun MusicCover(
    size: androidx.compose.ui.unit.Dp, current: Boolean, playing: Boolean, pending: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(size)) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape((size * .215f).coerceIn(11.dp, 21.dp)))
            .background(colors.surfaceVariant), contentAlignment = Alignment.Center, content = content)
        if (current || pending) {
            Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(21.dp)
                .background(colors.primary, CircleShape).border(1.5.dp, colors.surface, CircleShape),
                contentAlignment = Alignment.Center) {
                if (pending) CircularProgressIndicator(Modifier.size(12.dp), color = colors.onPrimary, strokeWidth = 2.dp)
                else StudioIcon(if (playing) Glyph.GraphicEq else Glyph.Pause, null, Modifier.size(14.dp), colors.onPrimary)
            }
        }
    }
}

@Composable
internal fun AudioLinkDialog(
    close: () -> Unit, file: (() -> Unit)?,
    open: (String) -> Unit, add: (String, String, Boolean) -> Unit,
    initial: String = "", initialName: String = "", enabled: Boolean = true
) {
    // Don't persist signed links in savedInstanceState.
    val context = LocalContext.current
    var text by remember { mutableStateOf(initial) }
    var title by remember { mutableStateOf(initialName) }
    var emptyClipboard by remember { mutableStateOf(false) }
    val isPlaylist = remember(text) { playlistLink(text) != null }
    var linked by remember(isPlaylist) { mutableStateOf(false) }
    val valid = remember(text) { isPlaylist || audioLink(text) != null }
    StudioDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_audio_link)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioTextField(
                    value = text,
                    onValueChange = { text = it.trim().take(8193); emptyClipboard = false },
                    placeholder = { Text("https://…/track.mp3") }, label = { Text(appText(R.string.ui_https_link)) },
                    isError = text.isNotEmpty() && !valid,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        if (enabled && valid) { if (isPlaylist) add(text, title, linked) else open(text) }
                    }),
                    trailingIcon = {
                        if (text.isNotEmpty()) IconButton(onClick = { text = "" }) {
                            StudioIcon(Glyph.Close, appText(R.string.ui_clear_link))
                        } else IconButton(onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            val clip = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                            text = (clip?.text ?: clip?.uri)?.toString().orEmpty().trim().take(8193)
                            emptyClipboard = text.isEmpty()
                        }) { StudioIcon(Glyph.Paste, appText(R.string.ui_paste_link)) }
                    }
                )
                Text(
                    when {
                        emptyClipboard -> appText(R.string.ui_copy_an_audio_link_and_tap_paste)
                        text.isNotEmpty() && !valid -> appText(R.string.ui_enter_a_direct_https_link_without_a)
                        isPlaylist -> appText(R.string.ui_your_library_stores_track_links_audio_loads)
                        else -> appText(R.string.ui_open_your_track_now_or_add_it)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (text.isNotEmpty() && !valid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isPlaylist) {
                    ToggleRow(appText(R.string.ui_remember_source), linked, Glyph.Refresh) { linked = it }
                    if (linked) Text(
                        appText(R.string.ui_the_link_will_be_encrypted_on_this),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (valid && (!isPlaylist || linked)) {
                    StudioTextField(value = title, onValueChange = { title = it.take(160) },
                        label = { Text(if (isPlaylist) appText(R.string.ui_playlist_name) else appText(R.string.ui_name_in_library)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth())
                }
                if (file != null && text.isBlank()) TextButton(onClick = file) {
                    StudioIcon(Glyph.QueueMusic, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.ui_open_m3u_file))
                }
            }
        },
        confirmButton = {
            if (valid) TextButton(enabled = enabled, onClick = { add(text, title, linked) }) {
                Text(when {
                    linked -> appText(R.string.ui_connect)
                    isPlaylist -> appText(R.string.ui_import)
                    else -> appText(R.string.ui_add_to_my_music)
                })
            }
            if (!isPlaylist) TextButton(enabled = enabled && valid, onClick = { open(text) }) { Text(appText(R.string.ui_open_in_editor)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_cancel)) } }
    )
}
