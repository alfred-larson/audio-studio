package studio.audio

import kotlin.math.roundToLong

import android.content.Intent
import android.webkit.MimeTypeMap
import android.os.Bundle

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val vm: StudioViewModel by lazy {
        (application as StudioApplication).studio
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(StudioLocales.activityContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null &&
            intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) receive(intent)
        enableEdgeToEdge()

        setContent {
            val thermal = thermalStatus()
            val mode = when {
                severeHeat(thermal) -> VisualMode.COOLING
                vm.powerSaving -> VisualMode.POWER_SAVING
                else -> VisualMode.NORMAL
            }
            val saved = vm.appearance
            val appearance = remember(saved, mode) { saved.forDisplay(mode) }
            StudioTheme(appearance = appearance) {
                val view = LocalView.current
                val display = view.display
                val modeId = display?.mode?.modeId
                DisposableEffect(view, display, modeId) {
                    if (display != null) {
                        val current = display.mode
                        val peak = display.supportedModes.filter {
                            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
                        }.maxOfOrNull { it.refreshRate } ?: current.refreshRate
                        if (window.attributes.preferredRefreshRate != peak) {
                            window.attributes = window.attributes.apply { preferredRefreshRate = peak }
                        }
                    }
                    onDispose { }
                }
                if (android.os.Build.VERSION.SDK_INT >= 35 && vm.playing) {
                    DisposableEffect(view) {
                        val previous = view.requestedFrameRate
                        view.requestedFrameRate = android.view.View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                        onDispose { view.requestedFrameRate = previous }
                    }
                }

                SideEffect {
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !vm.dark
                        isAppearanceLightNavigationBars = !vm.dark
                    }
                }

                val platformHaptics = LocalHapticFeedback.current
                val sharedHaptics = remember(view, platformHaptics) {
                    PixelHaptics(view, platformHaptics) { vm.hapticsEnabled }
                }

                CompositionLocalProvider(
                    LocalPixelHaptics provides sharedHaptics,
                    LocalHapticFeedback provides sharedHaptics,
                    LocalOverscrollFactory provides if (appearance.panelEffects || mode.simple) null else LocalOverscrollFactory.current,
                    LocalVisualMode provides mode
                ) {
                    Box(Modifier.fillMaxSize()) {
                        BackdropMotion(appearance)
                        StudioBackdrop(vm, thermal)
                        StudioScreen(vm, ::finishAndRemoveTask)
                    }
                }
            }
        }
    }

    private fun receive(incoming: Intent) {
        if (incoming.action == OfflineService.SHOW) {
            vm.offline.reveal = true
            setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
            return
        }
        incomingShare(incoming)?.let { item ->
            vm.incoming = item
            // Do not replay a share after configuration changes or from Recents.
            setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.discoveryTasks.enter()
        vm.uiVisible = true
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            vm.recognition.hideMicrophone()
            vm.discoveryTasks.leave()
            vm.uiVisible = false
            vm.cancelYoutubeSearch()
            vm.cancelOnlineDownload()
        }
        vm.flushAppearance()
        vm.saveSession()
        vm.saveSpectrumSettings()
        super.onStop()
    }
}

@Composable
fun StudioScreen(vm: StudioViewModel, exit: () -> Unit) {
    CaptionDestination(vm)
    vm.openError?.let { message ->
        StudioDialog(
            onDismissRequest = vm::dismissOpenError,
            title = { Text(appText(R.string.ui_couldnt_open_audio)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = vm::dismissOpenError) { Text(appText(R.string.ui_close)) } }
        )
    }
    var visitHome by rememberSaveable { mutableStateOf(false) }
    var emptyWorkspace by rememberSaveable { mutableStateOf(false) }
    val home = visitHome || (vm.source == null && !emptyWorkspace)
    fun studio() {
        visitHome = false
        emptyWorkspace = vm.source == null && !vm.busy
    }
    fun dashboard() {
        visitHome = vm.source != null
        emptyWorkspace = false
    }

    val openFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            visitHome = false
            emptyWorkspace = false
            vm.load(uri)
        }
    }

    var exportSource by rememberSaveable { mutableStateOf<String?>(null) }
    fun saveResult(uri: android.net.Uri?, split: Boolean) {
        val expected = exportSource
        exportSource = null
        if (uri != null) vm.export(uri, split, expected)
    }
    fun audioDocument(name: String): Intent {
        val extension = name.substringAfterLast('.', "").lowercase()
        // The picker deduplicates before the extension only with the right MIME type.
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            ?: fallbackAudioMime(extension)
        return Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(type)
            .putExtra(Intent.EXTRA_TITLE, name)
    }
    val createFile = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK }
        saveResult(uri, false)
    }
    val createArchive = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { saveResult(it, true) }
    fun saveAudio(split: Boolean) {
        exportSource = vm.prepareExport() ?: return
        vm.pickDocument({ exportSource = null }) {
            if (split) {
                val title = vm.source?.name.orEmpty().withoutAudioExtension().mediaLabel(85).ifBlank { "Audio" }
                createArchive.launch(appText(R.string.ui_clips_zip, title))
            } else {
                createFile.launch(audioDocument(vm.exportPlan().filename))
            }
        }
    }

    val open = {
        if (!vm.busy) vm.pickDocument {
            openFile.launch(
                arrayOf(
                    "audio/*",
                    "application/ogg",
                    "application/octet-stream"
                )
            )
        }
    }

    var listening by rememberSaveable { mutableStateOf(false) }
    var libraryVisible by rememberSaveable { mutableStateOf(false) }
    var onlineSearch by rememberSaveable { mutableStateOf(false) }
    var recognitionSearch by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(vm.offline.reveal) {
        if (vm.offline.reveal) {
            onlineSearch = false
            libraryVisible = true
        }
    }
    var customization by rememberSaveable { mutableStateOf(false) }
    val screens = rememberSaveableStateHolder()
    val youtubeList = rememberLazyListState()
    val libraryList = rememberLazyListState()
    val saveOnline = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK }
        vm.finishOnlinePicker(uri)
        if (uri != null) {
            visitHome = false
            emptyWorkspace = false
            customization = false
            listening = false
            libraryVisible = false
        }
    }
    BackHandler(enabled = !customization && !libraryVisible && !vm.playing && !vm.busy && !vm.scanning, onBack = exit)
    BackHandler(enabled = (visitHome || emptyWorkspace && vm.source == null) && !customization && !libraryVisible) {
        visitHome = false
        emptyWorkspace = false
    }
    BackHandler(enabled = customization && !libraryVisible) { customization = false }

    BackHandler(enabled = listening && !libraryVisible) { listening = false }
    val editing = vm.arranging
    if (editing != null) {
        LayoutEditor(vm, editing)
    } else if (libraryVisible) {
        // The editor's saved scroll positions and expanded sections are restored
        // when the sheet closes. Do not run invisible waveform / EQ draw loops.
        LibrarySheet(
            vm = vm,
            startOnline = onlineSearch,
            recognitionSearch = recognitionSearch,
            youtubeList = youtubeList,
            libraryList = libraryList,
            openTrack = { track ->
                customization = false
                visitHome = false
                emptyWorkspace = false
                vm.playTrack(track)
            },
            openLink = { url ->
                customization = false
                visitHome = false
                emptyWorkspace = false
                vm.openLink(url)
                libraryVisible = false
            },
            saveOnline = { name ->
                vm.openOnlinePicker()
                vm.pickDocument({ vm.finishOnlinePicker(null) }) { saveOnline.launch(audioDocument(name)) }
            },
            showTrack = { player ->
                customization = false
                studio()
                listening = player
                libraryVisible = false
            },
            dismiss = { libraryVisible = false }
        )
    } else if (listening && vm.source != null) {
        screens.SaveableStateProvider("listening") {
            ListeningRoom(vm, onBack = { listening = false }) {
                onlineSearch = false
                libraryVisible = true
            }
        }
    } else {
        StudioWorkspace(
            vm, screens, customization, home, open, listen = { listening = true },
            navigate = { if (home) studio() else dashboard() },
            onCustomize = { customization = !customization },
            showLibrary = { online ->
                onlineSearch = online || vm.onlineDownload != null || vm.youtubeSearching
                libraryVisible = true
            },
            save = ::saveAudio
        )
    }

    if (vm.recognition.visible) RecognitionSheet(vm) { song ->
        vm.recognition.close()
        vm.leaveSources()
        vm.cancelYoutubeSearch()
        vm.clearOnlineDownloadError()
        vm.catalog.clear()
        vm.catalog.edit(song.query)
        if (vm.catalog.network.remoteEnabled && vm.onlineDownload == null && vm.catalog.submit())
            vm.searchYoutube()
        youtubeList.requestScrollToItem(0)
        recognitionSearch++
        onlineSearch = true
        libraryVisible = true
    }

    Projects(vm) { item ->
        visitHome = false
        emptyWorkspace = false
        listening = false
        customization = false
        libraryVisible = false
        vm.openProject(item)
    }

    // Keep the file confirmation above the library sheet after rotation.
    TrackFileRemovalDialog(vm)
    val shared = vm.incoming
    if (shared != null) key(shared) {
        fun editor() {
            vm.incoming = null
            visitHome = false
            emptyWorkspace = false
            listening = false
            customization = false
            libraryVisible = false
        }
        SharedIntake(
            shared, vm, dismiss = { vm.incoming = null }, editor = ::editor,
            library = {
                editor()
                vm.offline.opened = false
                vm.music.view(ALL_MUSIC)
                onlineSearch = false
                libraryVisible = true
            },
            search = {
                editor()
                vm.leaveSources()
                vm.catalog.clear()
                vm.catalog.edit(it)
                onlineSearch = true
                libraryVisible = true
            }
        )
    }
}

@Composable
private fun StudioWorkspace(
    vm: StudioViewModel,
    screens: SaveableStateHolder,
    customization: Boolean,
    home: Boolean,
    open: () -> Unit,
    listen: () -> Unit,
    navigate: () -> Unit,
    onCustomize: () -> Unit,
    showLibrary: (Boolean) -> Unit,
    save: (Boolean) -> Unit
) {
    val messages = remember { SnackbarHostState() }
    EditorFeedback(vm.savedEffects, messages)
    val sections = remember(vm.layout, customization, home) {
        if (customization || home) null else dockSections(vm.layout.visible(LayoutZone.DOCK))
    }
    val mainVisible = remember(sections, vm.layout) { mutableStateOf(false) }
    val overlay = remember(sections) { DockOverlay() }
    Scaffold(
        snackbarHost = { SnackbarHost(messages) },
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .studioGlass(bar = true)
                    .background(studioPanelColor)
            ) {
                StudioHeader(
                    vm = vm,
                    customization = customization,
                    home = home,
                    navigate = navigate,
                    onCustomize = onCustomize,
                    onOnline = { showLibrary(true) }
                )
            }
        },
        bottomBar = {
            if (vm.source != null && vm.layout[LayoutZone.DOCK].any(LayoutSlot::shown)) {
                if (sections == null) StudioBottomBar(vm, open, { showLibrary(false) }, listen)
                else EditorDock(sections, overlay, mainVisible) { actions ->
                    PlayerButtons(vm, LayoutZone.DOCK, open, { showLibrary(false) }, listen, actions = actions)
                }
            }
        }
    ) { padding ->
        val screen = when {
            customization -> "appearance"
            home -> "home"
            else -> "editor"
        }
        screens.SaveableStateProvider(screen) {
            when {
                customization -> AppearancePanel(vm, padding)
                home -> StudioHome(vm, padding, open, navigate, listen, showLibrary)
                else -> {
                    val bottom = with(LocalDensity.current) { padding.calculateBottomPadding().toPx() }
                    val watch = if (sections == null) null else WatchPlay(mainVisible, bottom)
                    CompositionLocalProvider(LocalEditorPlay provides watch) {
                        StudioEditor(vm, open, padding, save, listen, showLibrary, overlay)
                    }
                }
            }
        }
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StudioEditor(
    vm: StudioViewModel,
    open: () -> Unit,
    padding: PaddingValues,
    save: (Boolean) -> Unit,
    listen: () -> Unit,
    showLibrary: (Boolean) -> Unit,
    overlay: DockOverlay
) {
        val listState = rememberLazyListState()
        val editorScope = rememberCoroutineScope()
        val order = remember(vm.layout, vm.source != null) { vm.layout.editor(vm.source != null) }
        val advancedSpeed = rememberSaveable { mutableStateOf(false) }
        fun goTo(id: String) {
            val index = order.indexOf(id)
            if (index >= 0) editorScope.launch { listState.animateScrollToItem(index) }
        }
        fun speedOptions() {
            advancedSpeed.value = true
            goTo("advanced-speed")
        }
        // An imported project can have automation enabled even if its card is hidden.
        if (advancedSpeed.value && "advanced-speed" !in order) {
            StudioDialog(onDismissRequest = { advancedSpeed.value = false },
                text = { Column(Modifier.verticalScroll(rememberScrollState())) { SpeedAutomation(vm) } },
                confirmButton = { TextButton(onClick = { advancedSpeed.value = false }) { Text(appText(R.string.ui_done)) } })
        }
        LaunchedEffect(listState) {
            if (vm.loading) listState.scrollToItem(order.indexOf("player").coerceAtLeast(0))
        }
        val inset = if (LocalEditorPlay.current != null) padding.calculateBottomPadding() else 0.dp
        // The dock floats above the list. Only actual buttons cover it. Inset
        // the final item so even the last control scrolls clear of the dock.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() - inset)
                .dockUnderlay(overlay, inset)
                .clipToBounds(),
            contentAlignment = Alignment.TopCenter
        ) {
            PanelColumn(
                state = listState,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 14.dp,
                    end = 14.dp,
                    top = 12.dp,
                    bottom = 16.dp + inset
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (order.isEmpty()) item("layout") {
                    EmptyLayout(vm, LayoutZone.EDITOR)
                }
                for (id in order) when (id) {
                    "player" -> item(key = id) {
                        if (vm.source == null) WelcomePanel(vm, open, showLibrary)
                        else PlayerCard(vm, open, listen, { showLibrary(false) },
                            if ("export" in order) ({ goTo("export") }) else null)
                    }
                    "stems" -> item(key = id) {
                        vm.source?.let { StemPanel(vm, it, if ("main" in order) ({ goTo("main") }) else null) }
                    }
                    "crop" -> item(key = id) { CropPanel(vm) }
                    "presets" -> item(key = id) { PresetsPanel(vm) }
                    "main" -> item(key = id) { MainEffects(vm, ::speedOptions) }
                    "reverb" -> item(key = id) {
                        ExpandableSection(appText(R.string.ui_reverb), Glyph.Waves) {
                            ChoiceRow(choices = roomPresets.keys.toList(), onSelect = vm::room)
                            ControlGroup(vm, Controls.reverb)
                        }
                    }
                    "bass" -> item(key = id) {
                        ExpandableSection(appText(R.string.ui_bass_boost), Glyph.Speaker) {
                            ChoiceRow(choices = bassPresets.keys.toList(), onSelect = vm::bass)

                            Selection(
                                title = appText(R.string.ui_filter_type),
                                value = if (vm.params[Param.BASS_TYPE] > 0.5) {
                                    "Peaking"
                                } else {
                                    "Low Shelf"
                                },
                                choices = listOf("Low Shelf", "Peaking"),
                                onSelect = {
                                    vm.change(Param.BASS_TYPE, if (it == "Peaking") 1.0 else 0.0)
                                }
                            )

                            ControlGroup(vm, Controls.bass)
                        }
                    }
                    "orbit" -> item(key = id) { OrbitPanel(vm) }
                    "eq-header" -> item(key = id) { EqualizerPanel(vm) }
                    "echo" -> item(key = id) {
                        ExpandableSection(appText(R.string.ui_delay_and_echo), Glyph.AccessTime) {
                            ParamToggle(vm, Param.ECHO, appText(R.string.ui_enable_echo))
                            ControlGroup(vm, Controls.echo)
                            ParamToggle(vm, Param.PING, "Ping-pong")
                        }
                    }
                    "stereo" -> item(key = id) {
                        ExpandableSection(appText(R.string.ui_stereo_and_balance), Glyph.Headphones) {
                            ParamToggle(vm, Param.SWAP_CHANNELS, appText(R.string.ui_swap_left_and_right_channels))
                            ControlGroup(vm, Controls.stereo)
                        }
                    }
                    "color" -> item(key = id) {
                        ExpandableSection(appText(R.string.ui_reverse_and_tone), Glyph.FastRewind) {
                            ParamToggle(vm, Param.REVERSE, "Reverse")
                            ControlGroup(vm, Controls.color)
                        }
                    }
                    "filters" -> item(key = id) {
                        ExpandableSection(appText(R.string.ui_frequency_filters), Glyph.FilterAlt) {
                            ParamToggle(vm, Param.FILTERS, appText(R.string.ui_enable_filters))
                            ControlGroup(vm, Controls.filters)
                        }
                    }
                    "dynamics" -> item(key = id) { DynamicsPanel(vm) }
                    "advanced-speed" -> item(key = id) { AdvancedSpeed(vm, advancedSpeed) }
                    "export" -> item(key = id) { ExportPanel(vm = vm, save = save) }
                    "diagnostics" -> item(key = id) { DiagnosticsPanel(vm) }
                }

            }
        }
}

@Composable
private fun StudioBottomBar(vm: StudioViewModel, open: () -> Unit, library: () -> Unit, listen: () -> Unit) {
    Surface(modifier = Modifier.studioGlass(bar = true), color = studioPanelColor,
        contentColor = MaterialTheme.colorScheme.onSurface) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.fillMaxWidth().navigationBarsPadding()
                .height(if (LocalAppearance.current.iris) 60.dp else 72.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center) {
                PlayerButtons(vm, LayoutZone.DOCK, open, library, listen)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StudioHeader(
    vm: StudioViewModel,
    customization: Boolean,
    home: Boolean,
    navigate: () -> Unit,
    onCustomize: () -> Unit,
    onOnline: () -> Unit
) {
    val haptics = rememberPixelHaptics()
    val appearance = LocalAppearance.current
    val usable = LocalWindowInfo.current.containerDpSize.width.value / LocalDensity.current.fontScale
    val compact = usable < if (appearance.iris) 308 else 363
    val poster = !customization && appearance.iris && appearance.font == StudioFont.MANROPE
    val branded = !customization && !compact && !appearance.iris && appearance.font == StudioFont.ONEST
    Surface(color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
        )) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (appearance.iris) 56.dp else 62.dp)
                    .padding(start = if (customization) 6.dp else 16.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (customization) {
                    StudioToolButton(onClick = onCustomize) { StudioIcon(Glyph.Back, appText(R.string.ui_back)) }
                }
                val canNavigate = !customization && (!home || vm.source != null)
                val action = if (customization) Modifier else Modifier
                    .combinedClickable(
                        hapticFeedbackEnabled = false,
                        onClickLabel = if (!canNavigate) appText(R.string.ui_appearance) else if (home) appText(R.string.ui_back_to_studio) else appText(R.string.ui_go_home),
                        onLongClickLabel = appText(R.string.ui_customize_layout),
                        onLongClick = { haptics.click(); vm.arranging = LayoutZone.EDITOR },
                        onClick = {
                            haptics.click()
                            if (canNavigate) navigate() else onCustomize()
                        }
                    )
                Row(Modifier.weight(1f).then(action).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!customization && !compact) {
                        StudioMark(Modifier.size(33.dp))
                        Spacer(Modifier.width(10.dp))
                    }
                    val header = LocalTextStyle.current
                    FittedLabel(
                        text = when {
                            customization -> appText(R.string.ui_appearance)
                            poster -> "AUDIO STUDIO"
                            else -> "Audio Studio"
                        },
                        maximum = when {
                            poster -> 27.sp
                            branded -> 17.sp
                            compact -> 18.sp
                            appearance.iris -> 22.sp
                            else -> 20.sp
                        },
                        minimum = 12.sp,
                        style = if (poster) header.copy(fontFamily = StudioFont.OSWALD.family,
                            fontWeight = FontWeight.Bold, letterSpacing = (-.95).sp, lineHeight = 31.sp,
                            textGeometricTransform = androidx.compose.ui.text.style.TextGeometricTransform(skewX = -.16f))
                        else header.copy(fontFamily = if (branded) StudioFont.UNBOUNDED.family else header.fontFamily,
                            fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp),
                        modifier = Modifier.weight(1f, fill = false).padding(end = if (poster) 5.dp else 0.dp)
                    )
                    if (canNavigate && home) {
                        Spacer(Modifier.width(4.dp))
                        StudioIcon(if (home) Glyph.Tune else Glyph.ExpandMore,
                            if (home) appText(R.string.ui_studio) else appText(R.string.ui_home), Modifier.size(20.dp))
                    }
                }

                if (customization) {
                    StudioToolButton(onClick = { vm.arranging = LayoutZone.EDITOR }) {
                        StudioIcon(Glyph.Drag, appText(R.string.ui_customize_layout))
                    }
                    StudioToolButton(onClick = vm::toggleTheme) {
                        StudioIcon(if (vm.dark) Glyph.LightMode else Glyph.DarkMode, appText(R.string.ui_switch_theme))
                    }
                } else for (actionId in vm.layout.visible(LayoutZone.TOP)) key(actionId) {
                    when (actionId) {
                        "theme" -> StudioToolButton(onClick = vm::toggleTheme) {
                            StudioIcon(if (vm.dark) Glyph.LightMode else Glyph.DarkMode,
                                appText(R.string.ui_switch_theme), Modifier.size(23.dp))
                        }
                        "palette" -> StudioToolButton(onClick = { haptics.click(); onCustomize() }) {
                            StudioIcon(Glyph.Palette, appText(R.string.ui_appearance))
                        }
                        "search" -> StudioToolButton(onClick = { haptics.click(); onOnline() }) {
                            StudioIcon(Glyph.Search, appText(R.string.ui_search_music), Modifier.size(25.dp))
                        }
                    }
                }
            }

            StreamProgress(vm)
            vm.onlineDownload?.let { download ->
                SongTitle(
                    "${download.label} · ${download.track.title}",
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOnline)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    fontSize = 12.sp
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
internal fun StreamProgress(vm: StudioViewModel) {
    val progress = vm.loadProgress ?: return
    val playing = vm.playing
    val waiting = if (playing) {
        val buffering by produceState(vm.player.buffering) {
            while (true) {
                delay(180)
                value = vm.player.buffering
            }
        }
        buffering
    } else false
    val fraction = progress.fraction
    val label = when {
        vm.loading -> vm.pendingTrack?.title?.let { progress.stage + " · " + it } ?: progress.stage
        vm.reversed && vm.currentConfig(forPlayback = true).growing ->
            appText(R.string.ui_reverse_when_loaded)
        waiting -> appText(R.string.ui_buffering)
        else -> appText(R.string.ui_available) + formatTime(vm.source?.frames ?: 0L).substringBeforeLast('.')
    }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SongTitle(label, modifier = Modifier.weight(1.7f, fill = false), fontSize = 12.sp)
        if (fraction == null || fraction >= 1f) {
            StudioProgress(modifier = Modifier.weight(1f))
        } else {
            StudioProgress(progress = { fraction }, modifier = Modifier.weight(1f))
            Text("${(fraction * 100).toInt()}%", fontFamily = LocalNumericFont.current, fontSize = 12.sp)
        }
        IconButton(onClick = vm::cancel) { StudioIcon(Glyph.Close, appText(R.string.ui_cancel_download), Modifier.size(20.dp)) }
    }
}

@Composable
private fun PlayerCard(
    vm: StudioViewModel, open: () -> Unit, listen: () -> Unit, library: () -> Unit, export: (() -> Unit)?
) {
    val window = LocalWindowInfo.current.containerDpSize
    val narrow = window.width < 360.dp
    val landscape = window.height < 510.dp
    val parts = remember(vm.layout) { vm.layout.player() }
    val wide = LocalEditorPlay.current != null && useWidePlayer(window, parts)
    StudioCard {
        if (wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PlayerTitle(vm, listen, export, narrow, landscape)
                    Spacer(Modifier.height(10.dp))
                    PlayerButtons(vm, LayoutZone.TRANSPORT, open, library, listen)
                }
                Column(Modifier.weight(1.1f)) {
                    Waveform(vm = vm, onOpen = open, modifier = Modifier.height(92.dp))
                    Spacer(Modifier.height(5.dp))
                    PlaybackClock(vm)
                }
            }
        }
        for (index in (if (wide) 4 else 0) until parts.size) key(parts[index]) {
            val id = parts[index]
            if (index != 0) {
                val before = parts[index - 1]
                val gap = when {
                    id == "track" || before == "track" -> 14.dp
                    id == "clock" || before == "clock" -> 5.dp
                    else -> 9.dp
                }
                Spacer(Modifier.height(gap))
            }
            when (id) {
                "track" -> PlayerTitle(vm, listen, export, narrow, landscape)
                "wave" -> Waveform(vm = vm, onOpen = open, modifier = Modifier.height(
                    if (landscape) 92.dp else if (narrow) 120.dp else 148.dp))
                "clock" -> PlaybackClock(vm)
                "transport" -> PlayerButtons(vm, LayoutZone.TRANSPORT, open, library, listen)
                "tools" -> EditorTools(vm)
                "meter" -> LevelMeter(vm)
            }
        }
    }
}

@Composable
private fun PlayerTitle(
    vm: StudioViewModel, listen: () -> Unit, export: (() -> Unit)?, narrow: Boolean, landscape: Boolean
) {
    val audio = vm.source
    var details by rememberSaveable(audio?.pcm?.name) { mutableStateOf(false) }
    if (details && audio != null) {
        val track = vm.currentTrack ?: LibraryTrack("", audio.name)
        TrackDetails(vm, track, { details = false }) { vm.playTrack(it) }
    }
    val cover = Modifier.size(if (narrow || landscape) 48.dp else 62.dp)
        .clip(MaterialTheme.shapes.medium)
        .clickable(enabled = !vm.loading, onClickLabel = appText(R.string.ui_lyrics_and_player), onClick = listen)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (narrow) 6.dp else 9.dp)
    ) {
        val artwork = vm.artwork
        val picture = artwork.bitmap
        val iris = LocalAppearance.current.iris

        if (picture != null) {
            Image(
                bitmap = remember(picture) { picture.asImageBitmap() },
                contentDescription = appText(R.string.ui_artwork),
                contentScale = ContentScale.Crop,
                modifier = cover
            )
        } else {
            GeneratedCover(vm.currentTrackUri ?: vm.source?.name.orEmpty(),
                cover)
        }

        Column(modifier = Modifier.weight(1f)
            .clickable(enabled = audio != null && !vm.loading, onClickLabel = appText(R.string.ui_track_info)) { details = true }
            .heightIn(min = 48.dp).padding(horizontal = 2.dp),
            verticalArrangement = Arrangement.Center
        ) {
            SongTitle(
                text = artwork.title?.takeIf { it.isNotBlank() }
                    ?: vm.source?.name?.substringBeforeLast(".")
                    ?: "Audio Studio",
                fontSize = if (iris) 19.sp else 16.sp,
                fontWeight = if (iris) FontWeight.Bold else FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(5.dp))

            SongTitle(
                text = artwork.artist?.takeIf { it.isNotBlank() }
                    ?: vm.source?.name
                    ?: appText(R.string.ui_choose_an_audio_file),
                fontSize = if (iris) 13.sp else 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        EditorMenu(vm, listen, export) { vm.arranging = LayoutZone.PLAYER }
    }
}

@Composable
fun PlaybackClock(vm: StudioViewModel) {
    val identity = vm.source?.pcm
    var position by remember(identity) { mutableLongStateOf(vm.cursor) }
    var visible by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(identity, vm.playing, vm.cursor, lifecycle, visible) {
        if (!visible) return@LaunchedEffect
        if (!vm.playing) {
            position = vm.cursor
            return@LaunchedEffect
        }

        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                position = vm.playerPosition()
                delay(50)
            }
        }
    }

    val tight = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 280
    val numeric = LocalTextStyle.current.copy(
        fontFamily = LocalNumericFont.current, fontSize = if (tight) 11.sp else 13.sp,
        fontFeatureSettings = "tnum"
    )
    val clock = Modifier.heightIn(min = 34.dp).onVisibilityChanged(minFractionVisible = 0f) {
        if (it) position = if (vm.playing) vm.playerPosition() else vm.cursor
        visible = it
    }
    PlaybackTimes(vm, formatTime(position), formatTime(vm.end), numeric,
        MaterialTheme.colorScheme.onSurfaceVariant, clock) { position - vm.start }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropPanel(vm: StudioViewModel) {
    ExpandableSection(appText(R.string.ui_trim_audio), Glyph.ContentCut) {
        val audio = vm.source

        if (audio == null) {
            Text(
                text = appText(R.string.ui_open_an_audio_file_first),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            val total = audio.frames
            val region = vm.selection
            val left = region.a
            val right = region.b
            val minimum = if (region.inside) 0L else minOf(total, MIN_CUT_FRAMES)
            ToggleRow(appText(R.string.ui_remove_inside), region.inside, onChange = vm::removeInside)
            Text(
                text = "${formatTime(left)} — ${formatTime(right)}",
                fontFamily = LocalNumericFont.current
            )
            CropTrack(vm, audio)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioButton(
                    onClick = {
                        vm.crop(minOf(region.display(vm.playerPosition()), right - minimum), right)
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(appText(R.string.ui_start)) }

                StudioButton(
                    onClick = { vm.crop(left, maxOf(left + minimum, region.display(vm.playerPosition()))) },
                    modifier = Modifier.weight(1f)
                ) { Text(appText(R.string.ui_end)) }

                IconButton(onClick = vm::resetCrop) {
                    StudioIcon(Glyph.RestartAlt, contentDescription = appText(R.string.ui_reset_trim))
                }
            }

            AudioSlider(
                control = Control(
                    id = -1,
                    title = appText(R.string.ui_start),
                    min = 0.0,
                    // Both thumbs share the waveform's scale. Moving the end
                    // must not change the visual position of the start.
                    max = total / SAMPLE_RATE.toDouble(),
                    step = 0.001,
                    unit = appText(R.string.ui_s)
                ),
                value = left / SAMPLE_RATE.toDouble(),
                finished = vm::finishEdit,
                onChange = { vm.trim((it * SAMPLE_RATE).roundToLong(), vm.selection.b) }
            )

            AudioSlider(
                control = Control(
                    id = -2,
                    title = appText(R.string.ui_end),
                    min = 0.0,
                    max = total / SAMPLE_RATE.toDouble(),
                    step = 0.001,
                    unit = appText(R.string.ui_s)
                ),
                value = right / SAMPLE_RATE.toDouble(),
                finished = vm::finishEdit,
                onChange = { vm.trim(vm.selection.a, (it * SAMPLE_RATE).roundToLong()) }
            )

            PrecisionButton(vm, audio)
            BeatTools(vm)
            ControlGroup(vm, Controls.fades)
        }
    }
}

@Composable
fun MainEffects(vm: StudioViewModel, speedOptions: () -> Unit) {
    StudioCard {
        SectionTitle(appText(R.string.ui_main_effects), icon = Glyph.Tune)
        if (vm.stemMix != null) StemFocus(vm)
        Spacer(Modifier.height(14.dp))

        for (id in vm.layout.effects(vm.source != null)) key(id) {
            when (id) {
                "speed" -> BasicSpeed(vm, speedOptions)
                "reverb" -> ParamSlider(vm, Controls.main.first { it.id == Param.REVERB })
                "bass" -> ParamSlider(vm, Controls.main.first { it.id == Param.BASS })
                "volume" -> ParamSlider(vm, Controls.main.first { it.id == Param.VOLUME })
                "level" -> vm.source?.let { LoudnessButton(vm, it) }
                "bypass" -> ToggleRow(
                    title = appText(R.string.ui_play_original_without_effects),
                    checked = vm.bypass,
                    onChange = vm::setBypassEnabled
                )
            }
        }
    }
}

@Composable
private fun AdvancedSpeed(vm: StudioViewModel, expanded: MutableState<Boolean>) {
    ExpandableSection(appText(R.string.ui_advanced_speed_controls), Glyph.ShowChart, expanded = expanded) {
        SpeedAutomation(vm)
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Text(appText(R.string.ui_algorithm), style = MaterialTheme.typography.titleSmall)
        val algorithms = listOf("Quality", "Performance", "Legacy")
        val algorithm = vm.params[Param.ALGORITHM].toInt().coerceIn(0, 2)

        ChoiceRow(
            choices = algorithms,
            selected = algorithms[algorithm],
            onSelect = {
                vm.change(Param.ALGORITHM, algorithms.indexOf(it).toDouble())
            }
        )

        Text(
            text = when (algorithm) {
                0 -> "Sinc 32 taps · WSOLA"
                1 -> appText(R.string.ui_cubic_interpolation_ola)
                else -> appText(R.string.ui_linear_interpolation_granular)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun OrbitPanel(vm: StudioViewModel) {
    ExpandableSection("8D Audio", Glyph.SurroundSound) {
        val p = vm.params
        val mode = OrbitMode.entries[p[Param.ORBIT_MODE].toInt()]
        val modes = listOf(OrbitMode.CIRCLE, OrbitMode.STOPS, OrbitMode.PENDULUM, OrbitMode.CLASSIC)
        ParamToggle(vm, Param.ORBIT, appText(R.string.ui_spatial_motion))
        ChoiceRow(modes.map { it.title }, mode.title) { label ->
            if (label == mode.title && p[Param.ORBIT] < .5) vm.toggle(Param.ORBIT, true)
            else vm.change(Param.ORBIT_MODE, modes.first { it.title == label }.ordinal.toDouble())
        }
        Text(
            when {
                p[Param.DEPTH] == 0.0 -> appText(R.string.ui_increase_depth_to_hear_the_motion)
                p[Param.RPM] == 0.0 -> appText(R.string.ui_the_sound_is_stationary_set_its_position)
                p[Param.X_ON] < .5 || p[Param.Z_ON] < .5 || p[Param.X] == 0.0 || p[Param.Z] == 0.0 ->
                    appText(R.string.ui_for_a_full_circle_enable_x_and)
                mode == OrbitMode.CIRCLE -> appText(R.string.ui_the_sound_moves_continuously_around_you_use)
                mode == OrbitMode.STOPS -> appText(R.string.ui_the_sound_eases_to_a_stop_every)
                mode == OrbitMode.PENDULUM -> appText(R.string.ui_at_the_end_of_the_arc_the)
                else -> appText(R.string.ui_the_original_8d_sound_for_saved_projects)
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val directions = listOf(appText(R.string.ui_clockwise), appText(R.string.ui_counterclockwise))
        ChoiceRow(directions, if (p[Param.DIRECTION] > 0) directions.first() else directions.last()) {
            vm.change(Param.DIRECTION, if (it == directions.first()) 1.0 else -1.0)
        }
        if (mode == OrbitMode.PENDULUM) ParamSlider(vm, Controls.orbitArc)
        if (mode == OrbitMode.STOPS || mode == OrbitMode.PENDULUM) ParamSlider(vm, Controls.orbitHold)
        ControlGroup(vm, Controls.orbit.take(3))
        Text(appText(R.string.ui_0_front_90_right_180_back_90),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        var axes by rememberSaveable { mutableStateOf(false) }
        TextButton(onClick = { axes = !axes }) {
            StudioIcon(if (axes) Glyph.Remove else Glyph.Add, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(appText(R.string.ui_motion_axes))
        }
        if (axes) {
            ParamToggle(vm, Param.X_ON, appText(R.string.ui_x_axis_left_right))
            if (p[Param.X_ON] > .5) ParamSlider(vm, Controls.orbit[3])
            ParamToggle(vm, Param.Y_ON, appText(R.string.ui_y_axis_height))
            if (p[Param.Y_ON] > .5) ParamSlider(vm, Controls.orbit[4])
            ParamToggle(vm, Param.Z_ON, appText(R.string.ui_z_axis_front_back))
            if (p[Param.Z_ON] > .5) ParamSlider(vm, Controls.orbit[5])
        }
    }
}

@Composable
fun EqualizerPanel(vm: StudioViewModel) {
    ExpandableSection(appText(R.string.ui_equalizer), Glyph.Equalizer) {
        ParamToggle(vm, Param.EQ, appText(R.string.ui_enable_equalizer))

        ChoiceRow(choices = eqPresets.keys.toList(), onSelect = vm::eqPreset)

        val spectrumSettings = vm.spectrumSettings

        Spacer(Modifier.height(12.dp))
        EqGraph(vm = vm, settings = spectrumSettings)
        Spacer(Modifier.height(12.dp))

        ExpandableSection(appText(R.string.ui_analyzer_settings), Glyph.ShowChart) {
            SpectrumControls(spectrumSettings)
        }

        Spacer(Modifier.height(16.dp))

        WithSharedRailMotion {
            for (i in 0 until EQ_BAND_COUNT) {
                key(i) { EqualizerBand(vm, i) }
            }
        }

        StudioButton(
            onClick = { vm.eqPreset("Flat") },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(appText(R.string.ui_reset_equalizer))
        }
    }
}

@Composable
fun EqualizerBand(vm: StudioViewModel, index: Int) {
    var expanded by rememberSaveable { mutableStateOf(false) }

    val id = Param.gain(index)
    val frequency by remember(vm, index) { derivedStateOf { vm.params[Param.frequency(index)] } }
    val gain by remember(vm, id) { derivedStateOf { vm.params[id] } }

    val label = if (frequency >= 1000) {
        appText(R.string.ui_khz, formatted(frequency / 1000.0, 0.01))
    } else {
        appText(R.string.ui_hz, frequency.toInt())
    }

    val haptics = rememberPixelHaptics()

    val bandHaptics = remember(index, haptics) {
        SliderHaptics(haptics, -18.0, 18.0, 0.0)
    }

    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.widthIn(min = 74.dp)
            ) {
                Text(text = label, fontSize = 12.sp)
            }

            StudioSlider(
                parameter = id,
                value = gain.toFloat().coerceIn(-18f, 18f),
                onValueChange = { raw ->
                    val next = kotlin.math.round(raw * 100.0) / 100.0
                    bandHaptics.move(vm.params[id], next)
                    vm.drag(id, next)
                },
                onValueChangeFinished = { bandHaptics.finish(); vm.finishEdit() },
                valueRange = -18f..18f,
                modifier = Modifier.weight(1f)
            )

            TextButton(
                onClick = { expanded = !expanded },
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                Text(
                    text = formatted(gain, 0.01),
                    fontFamily = LocalNumericFont.current,
                    fontSize = 12.sp
                )
            }
        }

        SectionReveal(expanded) {
            ParamSlider(vm, Control(Param.frequency(index), appText(R.string.ui_frequency), 20.0, 22000.0, 1.0, appText(R.string.ui_main_activity_hz)))
            ParamSlider(vm, Control(Param.gain(index), appText(R.string.ui_gain), -18.0, 18.0, 0.01, appText(R.string.ui_main_activity_db)))
            ParamSlider(vm, Control(Param.q(index), appText(R.string.ui_q_factor), 0.1, 12.0, 0.01, "Q"))
        }
    }
}

@Composable
fun DynamicsPanel(vm: StudioViewModel) {
    ExpandableSection(appText(R.string.ui_compressor_and_limiter), Glyph.Compress) {
        ParamToggle(vm, Param.COMPRESSOR, appText(R.string.ui_compressor))
        ControlGroup(vm, Controls.compressor)

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        ParamToggle(vm, Param.LIMITER, appText(R.string.ui_limiter))
        ParamSlider(vm, Controls.limiter)
    }
}

@Composable
fun ExportPanel(vm: StudioViewModel, save: (Boolean) -> Unit) {
    val options = vm.options
    val format = options.format
    val floating = options.renderPolicy == RenderPolicy.FLOAT_RAW

    StudioCard {
        SectionTitle(appText(R.string.ui_export), appText(R.string.ui_audio_is_processed_on_this_device), icon = Glyph.Download)
        if (vm.stemMix != null) StemExport(vm)
        Spacer(Modifier.height(10.dp))

        Selection(
            title = appText(R.string.ui_format),
            value = format.title,
            choices = ExportFormat.entries.map { it.title },
            onSelect = { title ->
                val next = ExportFormat.entries.first { it.title == title }

                vm.changeExport(options.copy(
                    format = next,
                    rate = 48000,
                    bits = 24,
                    renderPolicy = RenderPolicy.TRANSPARENT,
                    bitrate = when (next) {
                        ExportFormat.MP3 -> 320
                        ExportFormat.OPUS -> 192
                        else -> 256
                    }
                ))
            }
        )

        Selection(
            title = appText(R.string.ui_peak_handling),
            value = options.renderPolicy.title,
            choices = RenderPolicy.entries.map { it.title },
            onSelect = { selected ->
                val policy = RenderPolicy.entries.first { it.title == selected }

                vm.changeExport(options.copy(renderPolicy = policy))
            }
        )

        val lossy = format in listOf(
            ExportFormat.MP3,
            ExportFormat.AAC,
            ExportFormat.M4A,
            ExportFormat.OPUS
        )

        if (lossy) {
            val rates = if (format == ExportFormat.OPUS) {
                listOf(32, 48, 64, 80, 96, 128, 160, 192, 224, 256, 320, 384, 448, 510)
            } else {
                listOf(64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
            }

            Selection(
                title = appText(R.string.ui_bitrate),
                value = appText(R.string.ui_kbps, options.bitrate),
                choices = rates.map { appText(R.string.ui_kbps, it) },
                onSelect = {
                    vm.changeExport(options.copy(bitrate = it.substringBefore(" ").toInt()))
                }
            )
        }

        val lossless = format in listOf(
            ExportFormat.WAV,
            ExportFormat.FLAC,
            ExportFormat.ALAC,
            ExportFormat.AIFF
        )

        if (floating) {
            Text(appText(R.string.ui_main_activity_wav_32_bit_float_48_khz), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 8.dp))
        } else if (lossless) {
            val bits = if (format == ExportFormat.WAV) {
                listOf("16 bit", "24 bit", "32 bit Float")
            } else {
                listOf("16 bit", "24 bit")
            }

            Selection(
                title = appText(R.string.ui_bit_depth),
                value = if (options.bits == 32) "32 bit Float" else "${options.bits} bit",
                choices = bits,
                onSelect = {
                    vm.changeExport(options.copy(bits = it.substringBefore(" ").toInt()))
                }
            )
        }

        if (format == ExportFormat.FLAC) {
            Selection(
                title = appText(R.string.ui_flac_compression),
                value = options.compression.toString(),
                choices = (0..12).map { it.toString() },
                onSelect = { vm.changeExport(options.copy(compression = it.toInt())) }
            )
        }

        if (format == ExportFormat.OGG) {
            Selection(
                title = appText(R.string.ui_vorbis_quality),
                value = options.quality.toString(),
                choices = (-1..10).map { it.toString() },
                onSelect = { vm.changeExport(options.copy(quality = it.toInt())) }
            )
        }

        if (format != ExportFormat.AUTO && !floating) {
            val rates = when (format) {
                ExportFormat.OPUS -> listOf(48000)
                ExportFormat.MP3 -> listOf(44100, 48000)
                else -> listOf(44100, 48000, 88200, 96000)
            }

            Selection(
                title = appText(R.string.ui_frequency),
                value = appText(R.string.ui_hz, options.rate),
                choices = rates.map { appText(R.string.ui_hz, it) },
                onSelect = {
                    vm.changeExport(options.copy(rate = it.substringBefore(" ").toInt()))
                }
            )
        }

        ToggleRow(
            title = appText(R.string.ui_keep_effect_tails),
            checked = vm.keepTail,
            onChange = vm::setTailEnabled
        )

        TagsAction(vm)
        Spacer(Modifier.height(12.dp))
        ExportInformation(vm)
        Spacer(Modifier.height(16.dp))

        if (vm.exporting) {
            StudioProgress(
                progress = { vm.progress.coerceIn(0f, 1f) },
                modifier = if (LocalAppearance.current.expressive) Modifier.fillMaxWidth()
                    else Modifier.fillMaxWidth().height(6.dp)
            )
            Spacer(Modifier.height(16.dp))
        }

        StudioButton(
            enabled = vm.source != null && vm.loadProgress == null,
            onClick = { if (vm.exporting) vm.cancel() else save(false) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
        ) {
            StudioIcon(
                imageVector = if (vm.exporting) Glyph.Close else Glyph.Download,
                contentDescription = null
            )

            Spacer(Modifier.width(10.dp))

            Text(
                text = when {
                    vm.exporting -> appText(R.string.ui_cancel_export)
                    vm.loadProgress != null -> appText(R.string.ui_save_when_loaded)
                    else -> appText(R.string.ui_save_audio)
                },
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        if (!vm.exporting && vm.source != null && vm.loadProgress == null && vm.cues.entries.isNotEmpty()) {
            ArchiveAction(vm) { save(true) }
        }
        Spacer(Modifier.height(14.dp))

        Text(
            text = vm.status,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
fun ExportInformation(vm: StudioViewModel) {
    if (vm.source == null) return

    val config = vm.currentConfig(forExport = true)

    val duration = config.outputFrames

    val plan = vm.exportPlan()
    val options = plan.options

    val text = buildString {
        if (plan.method == ExportMethod.ORIGINAL) {
            append(appText(R.string.ui_original_without_re_encoding))
        } else if (plan.method == ExportMethod.TAGS) {
            append(appText(R.string.ui_only_tags_will_change_audio_wont_be))
        } else {
            if (vm.options.format == ExportFormat.AUTO) append(appText(R.string.ui_wav_32_bit_float_48_khz))
            append(appText(R.string.ui_duration))
            append(formatTime(duration))

            if (config.tailFrames > 0) {
                append(appText(R.string.ui_effect_tail))
                append(formatTime(config.tailFrames))
            }

            if (options.format == ExportFormat.WAV || options.format == ExportFormat.AUTO) {
                val bits = if (options.format == ExportFormat.AUTO) 32 else options.bits
                val rate = if (options.format == ExportFormat.AUTO) SAMPLE_RATE else options.rate

                val bytes = duration.toDouble() / SAMPLE_RATE * rate * 2 * bits / 8

                append(appText(R.string.ui_size))
                append(String.format(Locale.US, "%.2f", bytes / 1048576.0))
                append(appText(R.string.ui_mb))
            }

            if (options.format in listOf(
                    ExportFormat.MP3,
                    ExportFormat.AAC,
                    ExportFormat.M4A,
                    ExportFormat.OPUS
                )
            ) {
                val bytes = duration.toDouble() / SAMPLE_RATE * options.bitrate * 1000 / 8

                append(appText(R.string.ui_estimated_size))
                append(String.format(Locale.US, "%.2f", bytes / 1048576.0))
                append(appText(R.string.ui_mb))
            }
        }
    }

    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun DiagnosticsPanel(vm: StudioViewModel) {
    ExpandableSection(appText(R.string.ui_diagnostics), Glyph.MonitorHeart) {
        var underruns by remember { mutableIntStateOf(0) }
        var transitions by remember { mutableIntStateOf(0) }
        var memory by remember { mutableLongStateOf(0L) }
        var nativeMemory by remember { mutableLongStateOf(0L) }

        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    underruns = vm.player.underruns
                    transitions = vm.player.transitions

                    val runtime = Runtime.getRuntime()
                    memory = (runtime.totalMemory() - runtime.freeMemory()) / 1048576L
                    nativeMemory = android.os.Debug.getNativeHeapAllocatedSize() / 1048576L

                    delay(1000)
                }
            }
        }

        Text("Audio Studio ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (vm.appearance.visuals.enabled || LocalVisualMode.current.simple) {
            Text(appText(R.string.ui_main_activity_background, vm.visualStats.status), fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }
        Text(appText(R.string.ui_audio_output_oboe), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text(appText(R.string.ui_processing_48_000_hz_float32), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text(appText(R.string.ui_dsp_block_size_512_frames), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            appText(R.string.ui_audio_buffer_underruns, underruns),
            fontSize = 13.sp,
            color = if (underruns == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
        )
        Spacer(Modifier.height(8.dp))
        if (transitions > 0) {
            Text(appText(R.string.ui_transitions_without_restarting_audio_output, transitions), fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }
        Text(appText(R.string.ui_java_heap_mb, memory), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text(appText(R.string.ui_native_heap_mb, nativeMemory), fontSize = 13.sp)

        val pcm = vm.source?.pcm

        if (pcm != null) {
            Spacer(Modifier.height(8.dp))
            Text(appText(R.string.ui_pcm_on_disk_mb, pcm.length() / 1048576L), fontSize = 13.sp)
        }

        Spacer(Modifier.height(12.dp))

        Text(
            appText(R.string.ui_this_counts_how_often_the_output_ran),
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
