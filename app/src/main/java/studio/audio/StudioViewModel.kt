package studio.audio

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri

import androidx.compose.runtime.*
import androidx.core.content.ContextCompat

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

import org.json.JSONArray

import java.io.File
import java.util.Locale
import kotlin.math.*

internal data class OnlineDownload(
    val track: OnlineTrack,
    val stage: String,
    val percent: Int? = null,
    val saveAs: String? = null
) {
    val label get() = if (percent == null) stage else "$stage · $percent%"
}

internal data class OnlineFailure(val site: SearchSite, val message: String, val videoId: String? = null)

class StudioViewModel(private val application: Application) {

    private val viewModelScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate
    )

    internal var playbackService: PlaybackService? = null
    internal var uiVisible = false

    private val preferences = application.getSharedPreferences(
        "audio-studio",
        Context.MODE_PRIVATE
    )

    internal var layout by mutableStateOf(StudioLayout.decode(preferences.getString("screen_layout", null)))
        private set
    internal var arranging by mutableStateOf<LayoutZone?>(null)

    internal fun applyLayout(next: StudioLayout) {
        if (next != layout) {
            layout = next
            preferences.edit().putString("screen_layout", next.encode()).apply()
        }
        arranging = null
    }

    internal var incoming by mutableStateOf<SharedContent?>(null)
    internal val translations = TranslationSession(application, viewModelScope)
    internal val captions = CaptionFiles(application, viewModelScope)

    private val files = AudioFiles(application)
    internal val coverImages get() = files.covers
    private val sessionStore = SessionStore(application)
    private val library = MusicLibrary(application)
    internal val recognition = RecognitionController(application, viewModelScope, files, library)
    private val links = LinkVault(application)
    internal val catalog = CatalogBrowser(viewModelScope, links, preferences) { term, offset ->
        youtube.searchSoundCloud(term, offset)
    }
    internal val server = ServerBrowser(viewModelScope, links, catalog.client, catalog.network::invalidate)
    internal val jelly = ServerBrowser(viewModelScope, links, catalog.client, catalog.network::invalidate, jellyfin = true)

    internal fun leaveSources() {
        server.leave()
        jelly.leave()
        web.leave()
        device.leave()
    }
    internal val web = WebBrowser(viewModelScope, links, catalog.client)
    internal val device = DeviceBrowser(application, viewModelScope)
    internal val libraryCovers = LibraryCovers(application)
    internal val offline = OfflineAudio(application, viewModelScope, links, files, ::completedOriginal)
    private val nextAudio = NextTrackPreparation(application, files, offline)
    internal val music = LibraryShelf(viewModelScope, library, links, libraryCovers, offline)
    internal val fileRemoval = TrackFileRemoval(application, viewModelScope, music, ::onFileDeleted)
    internal val imports = LibraryImports(application, viewModelScope, music, catalog.client)
    private val audioManager = application.getSystemService(AudioManager::class.java)

    private var saveJob: Job? = null
    private var settingsSaveJob: Job? = null
    private var audioUpdateJob: Job? = null

    private val focusRequest = AudioFocusRequest.Builder(
        AudioManager.AUDIOFOCUS_GAIN
    ).setAudioAttributes(
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    ).setOnAudioFocusChangeListener { change ->
        if (change < 0) viewModelScope.launch { requestPause() }
    }.build()

    private fun setSleepLevel(level: Float) { player.sleepLevel = level }

    internal val sleepTimer: SleepTimer = SleepTimer(
        viewModelScope, ::setSleepLevel, ::requestPause, ::syncAudio
    )

    val player: AudioPlayer = AudioPlayer { error ->
        val stoppedAt = playerPosition()

        playing = false

        cursor = if (error == null) end else stoppedAt

        audioManager.abandonAudioFocusRequest(focusRequest)

        if (error != null) status = error

        val timedOut = error == null && sleepTimer.consumeEnd()
        val advance = if (!timedOut && error == null && repeatMode == RepeatMode.PLAYLIST)
            QueueAdvance.start(lineup, currentTrackUri) else null
        if (advance != null) follow(advance) else playbackService?.playbackEnded()

        saveSession()
    }

    private val appearanceStore = AppearanceStore(preferences)
    internal val backdrop = BackdropStore(application)
    // Keep only the inactive Lavender variant here. The active one always
    // uses the original preferences, so upgrades retain the user's edits.
    private val lavenderPair by lazy {
        application.getSharedPreferences("audio-studio-lavender-pair", Context.MODE_PRIVATE)
    }
    private var appearanceSaveJob: Job? = null
    var appearance by mutableStateOf(appearanceStore.load())
        private set
    val dark get() = appearance.dark
    val visualStats = VisualStats()

    // Independent of themes, appearance resets and Android's thermal state.
    var powerSaving by mutableStateOf(preferences.getBoolean("power_saving", false))
        private set

    internal var hapticsEnabled by mutableStateOf(preferences.getBoolean("haptics_enabled", true))
        private set

    internal fun changeHaptics(enabled: Boolean) {
        hapticsEnabled = enabled
        preferences.edit().putBoolean("haptics_enabled", enabled).apply()
    }

    internal var keepBrowsing by mutableStateOf(preferences.getBoolean("keep_browsing", false))
        private set

    internal fun changeBrowsing(enabled: Boolean) {
        keepBrowsing = enabled
        preferences.edit().putBoolean("keep_browsing", enabled).apply()
    }

    internal var prepareNext by mutableStateOf(preferences.getBoolean("prepare_next_local", true))
        private set

    internal var transition by mutableStateOf(TrackTransition.read(preferences.getString("track_transition", null)))
        private set
    internal var crossfadeSeconds by mutableIntStateOf(preferences.getInt("track_fade_seconds", 3).coerceIn(1, 10))
        private set

    internal fun selectTransition(next: TrackTransition) {
        transition = next
        preferences.edit().putString("track_transition", next.name).apply()
    }

    internal fun setCrossfade(seconds: Int) {
        val value = seconds.coerceIn(1, 10)
        if (value == crossfadeSeconds) return
        crossfadeSeconds = value
        preferences.edit().putInt("track_fade_seconds", value).apply()
    }

    internal fun changePreparation(enabled: Boolean) {
        prepareNext = enabled
        preferences.edit().putBoolean("prepare_next_local", enabled).apply()
    }

    fun changePowerSaving(enabled: Boolean) {
        powerSaving = enabled
        preferences.edit().putBoolean("power_saving", enabled).apply()
    }

    var source by mutableStateOf<AudioSource?>(null)
        private set

    private var baseParams by mutableStateOf(defaultParams())
    internal var stemMix by mutableStateOf<StemMix?>(null)
        private set
    val params: DoubleArray get() = stemMix?.focus?.values ?: baseParams
    internal val separation = StemController(application, viewModelScope, files)
    private var stemWaves by mutableStateOf<Map<String, List<FloatArray>>>(emptyMap())
    internal fun stemWave(stem: Stem) = stemWaves[stemMix?.key]?.getOrNull(stem.ordinal)
    internal var exportStem by mutableStateOf<Stem?>(null)
        private set

    internal var selection by mutableStateOf(TrimSelection(0L))
        private set
    val start get() = selection.start
    val end get() = selection.end

    var cursor by mutableLongStateOf(0L)
        private set

    var playing by mutableStateOf(false)
        private set

    var loading by mutableStateOf(false)
        private set

    var exporting by mutableStateOf(false)
        private set

    var bypass by mutableStateOf(false)
        private set

    var repeatMode by mutableStateOf(RepeatMode.OFF)
        private set

    var keepTail by mutableStateOf(true)
        private set

    // The editor outlives the activity. Resolve idle prompts again after a locale switch.
    private var statusText by mutableStateOf<String?>(null)
    var status: String
        get() = statusText ?: appText(if (source == null) R.string.ui_choose_an_audio_file else R.string.ui_audio_ready_to_edit)
        private set(value) {
            statusText = if (value == appText(R.string.ui_audio_ready_to_edit)) null else value
        }

    var progress by mutableFloatStateOf(0f)
        private set

    var options by mutableStateOf(ExportOptions())
        private set
    internal var exportTags by mutableStateOf<TrackTags?>(null)
        private set

    var artwork by mutableStateOf(TrackArtwork())
        private set
    // Linked edits have a name and a cover of their own. Keep the source tags
    // for identifying lyrics and restoring the original fields on export.
    internal var sourceArtwork by mutableStateOf(TrackArtwork())
        private set

    private var history = EditTimeline()
    internal var edits by mutableStateOf(EditAvailability())
        private set
    internal val savedEffects = EffectLibrary(application, viewModelScope)
    internal val projects = ProjectShelf(application, viewModelScope, files)
    internal var activeProject by mutableStateOf<String?>(null)
        private set
    internal val project get() = projects.lookup(activeProject)

    private fun editPoint() = with(selection) {
        EditPoint(baseParams, a, b.takeUnless { it == frames && (!inside || a != b) },
            bypass, keepTail, inside, stemMix)
    }

    private fun recordEdit(group: Int? = null) {
        if (status == appText(R.string.ui_effects_reset)) status = appText(R.string.ui_audio_ready_to_edit)
        history.record(editPoint(), group)
        edits = history.state()
    }

    internal fun finishEdit() {
        history.finish(editPoint())
        edits = history.state()
    }

    private fun restoreEdit(point: EditPoint?) {
        edits = history.state()
        point ?: return
        baseParams = point.values.copyOf()
        stemMix = point.stems
        exportStem = null
        if (!busy && !streaming) status = appText(R.string.ui_audio_ready_to_edit)
        keepTail = point.keepTail
        bypass = point.bypass
        val total = source?.frames ?: 0L
        val (left, right) = point.bounds(total)
        placeSelection(TrimSelection(total, left, right, point.removeInside && total > 0L))
    }

    internal fun undo() = restoreEdit(history.undo(editPoint()))
    internal fun redo() = restoreEdit(history.redo(editPoint()))

    internal fun compareTake() {
        val creating = !edits.comparing
        restoreEdit(history.switch(editPoint()))
        if (creating) savedEffects.message(appText(R.string.ui_created_copy_b_adjust_the_sound_and))
    }

    internal fun copyTake() {
        history.copyToOther(editPoint())
        scheduleSessionSave()
        edits = history.state()
        savedEffects.message(if (edits.second) appText(R.string.ui_copied_version_b_to_a) else appText(R.string.ui_copied_version_a_to_b))
    }

    internal fun applyPreset(preset: SoundPreset) {
        if (!SoundPreset.validParams(preset.values)) return
        apply(preset.values.copyOf())
        savedEffects.message(appText(R.string.ui_applied, preset.name))
    }

    internal fun drag(id: Int, value: Double) {
        val group = if (id in 48 until Param.EQ_END) Param.frequency((id - 48) / 3) else id
        change(id, value, group)
    }

    internal var cues by mutableStateOf(CueList.EMPTY)
        private set
    internal val reversed get() = stemMix == null && !bypass && params[Param.REVERSE] > .5

    internal fun replaceCues(value: CueList) {
        if (cues === value) return
        cues = value
        scheduleSessionSave()
    }

    internal fun addCue(display: Long): Long? {
        val frames = source?.frames ?: return null
        if (busy || end <= start) return null
        if (display !in start..end) {
            savedEffects.message(appText(R.string.ui_add_a_marker_inside_the_selection))
            return null
        }
        val point = selection.source(display.coerceAtMost(end - 1), reversed)
        val snapped = beats.grid?.takeIf { beats.magnetic }?.nearest(point, frames)
            ?.takeIf(selection::keeps) ?: point
        val updated = cues.add(snapped, frames)
        if (updated === cues) {
            savedEffects.message(if (cues.at(snapped) == null) appText(R.string.ui_up_to_markers, CueList.LIMIT) else appText(R.string.ui_theres_already_a_marker_here))
            return null
        }
        replaceCues(updated)
        return snapped
    }

    internal fun toCue(frame: Long) {
        if (!selection.keeps(frame) || busy) return
        seek(selection.playback(frame, reversed))
    }

    internal var beats by mutableStateOf(BeatEditor(viewModelScope, ::scheduleSessionSave))
        private set

    internal fun trim(from: Long, to: Long) {
        val audio = source ?: return
        val (left, right) = beats.trim(from, to, selection.a, selection.b, audio.frames, selection.inside)
        crop(left, right, gesture = true)
    }

    internal fun loopSelection(enabled: Boolean) {
        repeatMode = if (enabled) RepeatMode.TRACK else RepeatMode.OFF
        if (!playing && cursor !in start until end) cursor = start
        syncAudio()
    }

    private var artworkJob: Job? = null
    private var playingEntry: LibraryTrack? = null
    private fun entryArt() = playingEntry?.takeIf { it.remote }?.let {
        TrackArtwork(title = it.title, artist = it.artist.ifBlank { it.folder }, album = it.album.ifBlank { null })
    } ?: TrackArtwork()

    val playlist get() = music.book.tracks
    internal val lineup get() = music.book.lineup
    internal val currentTrack: LibraryTrack?
        get() = currentTrackUri?.let { music.book.byId[it] ?: playingEntry?.takeIf { e -> e.uri == it } ?: music.book.previewById[it] }

    var currentTrackUri by mutableStateOf(
        preferences.getString("current_track_uri", null)
    )
        private set

    var scanning by mutableStateOf(false)
        private set


    internal val discoveryTasks get() = (application as StudioApplication).discoveryTasks
    internal val discovery by lazy {
        DiscoveryShelf(application as StudioApplication, viewModelScope, music, device, catalog.network)
    }
    internal val youtube get() = (application as StudioApplication).catalogAudio
    private var youtubeSearchJob: Job? = null
    private var onlineDownloadJob: Job? = null
    private var onlineDestination: CompletableDeferred<Uri?>? = null
    internal var onlineDownload by mutableStateOf<OnlineDownload?>(null)
        private set
    internal var youtubeSearchFailed by mutableStateOf(false)
        private set
    internal var youtubeSearching by mutableStateOf(false)
        private set
    internal var networkBlocked by mutableStateOf(false)
        private set
    private val youtubeQuery get() = catalog.query.submitted.orEmpty()
    internal var youtubeResults by mutableStateOf(emptyList<YoutubeTrack>())
        private set
    private var youtubeSearchTerm = ""
    private var youtubeNext by mutableStateOf<YoutubePageKey?>(null)
    internal var youtubeMusicSearch by mutableStateOf(false)
        private set
    internal val currentYoutubeSearch get() = catalog.network.youtube && catalog.query.submitted != null &&
        youtubeSearchTerm == catalog.query.submitted
    internal val canPageYoutube get() = youtubeNext != null && currentYoutubeSearch && !youtubeSearchFailed
    internal var youtubePageError by mutableStateOf(false)
        private set
    internal var youtubePaging by mutableStateOf(false)
        private set
    internal var onlineDownloadError by mutableStateOf<OnlineFailure?>(null)
        private set
    var youtubeStatus by mutableStateOf("")
        private set

    var restoring by mutableStateOf(false)
        private set

    private var exportJob: Job? = null
    private var loadJob: Job? = null

    private val neutral = defaultParams()

    val busy: Boolean
        get() = loading || exporting || restoring

    fun changeAppearance(next: Appearance) {
        if (next == appearance) return
        if (next.palette.look != appearance.palette.look) lavenderPair.edit().clear().apply()
        appearance = next
        appearanceSaveJob?.cancel()
        appearanceSaveJob = viewModelScope.launch {
            delay(240)
            appearanceStore.save(appearance)
            appearanceSaveJob = null
        }
    }

    fun flushAppearance() {
        appearanceSaveJob?.cancel() ?: return
        appearanceSaveJob = null
        appearanceStore.save(appearance)
    }

    internal var monitorOptions by mutableStateOf(MonitorOptions(
        mode = MonitorMode.entries.find { it.name == preferences.getString("monitor_mode", null) } ?: MonitorMode.BOTH,
        millis = preferences.getInt("monitor_ms", 24).takeIf { it in listOf(12, 24, 50, 100) } ?: 24,
        stereo = preferences.getBoolean("monitor_stereo", true),
        bars = preferences.getBoolean("monitor_bars", true),
        peaks = preferences.getBoolean("monitor_peaks", true)
    ))
        private set

    internal fun changeMonitor(options: MonitorOptions) {
        monitorOptions = options
        preferences.edit().putString("monitor_mode", options.mode.name)
            .putInt("monitor_ms", options.millis)
            .putBoolean("monitor_stereo", options.stereo)
            .putBoolean("monitor_bars", options.bars)
            .putBoolean("monitor_peaks", options.peaks).apply()
    }

    val spectrumSettings = SpectrumSettings().apply {
        enabled = preferences.getBoolean("spectrum_enabled", true)
        peaks = preferences.getBoolean("spectrum_peaks", true)
        heatmap = preferences.getBoolean("spectrum_heatmap", false)
        fps = preferences.getInt("spectrum_fps", FOLLOW_DISPLAY)
        range = preferences.getInt("spectrum_range", 90)
        release = preferences.getInt("spectrum_release", 105)
        weight = preferences.getString("spectrum_weight", "4.5") ?: "4.5"
    }

    fun saveSpectrumSettings() {
        val s = spectrumSettings

        preferences.edit()
            .putBoolean("spectrum_enabled", s.enabled)
            .putBoolean("spectrum_peaks", s.peaks)
            .putBoolean("spectrum_heatmap", s.heatmap)
            .putInt("spectrum_fps", s.fps)
            .putInt("spectrum_range", s.range)
            .putInt("spectrum_release", s.release)
            .putString("spectrum_weight", s.weight)
            .apply()
    }

    fun playerPosition(): Long {
        return (if (playing) player.position else cursor).coerceIn(start, end)
    }

    // Keep a stable snapshot across playback ticks and transition checks.
    // Only editing the mix rebuilds the four flat arrays sent to native code.
    private val renderedStems by derivedStateOf {
        stemMix?.let { mix -> mix.clock() to mix.render(separation.directory(mix.key)) }
    }

    fun currentConfig(forPlayback: Boolean = false, forExport: Boolean = false): EngineConfig {
        val active = if (bypass) null else renderedStems
        val only = exportStem?.takeIf { forExport && active != null }
        return EngineConfig(
            params = if (bypass) neutral else active?.first ?: baseParams,
            stems = if (only == null) active?.second else stemMix?.let { it.render(separation.directory(it.key), only) },
            // Preview and export share the same selection. Repeat only changes what happens at its end.
            start = start,
            end = end,
            loop = forPlayback && repeatMode == RepeatMode.TRACK && !sleepTimer.untilEnd,
            keepTail = keepTail,
            growing = forPlayback && streaming && with(selection) {
                if (inside) a == b || b < frames else b == frames
            },
            cutAt = selection.cutAt,
            cutFrames = selection.cutFrames
        )
    }

    private fun syncAudio(selectionSent: Boolean = false) {
        if (playing && !selectionSent && audioUpdateJob?.isActive != true) {
            audioUpdateJob = viewModelScope.launch {
                delay(8)
                if (playing) player.update(currentConfig(forPlayback = true))
            }
        }

        playbackService?.scheduleUpdate()
        scheduleSessionSave()
        scheduleSettingsSave()
    }

    fun toggleTheme() {
        val current = appearance
        if (current.palette.look != StudioLook.LAVENDER) {
            changeAppearance(current.toggleMode())
            return
        }
        val pair = AppearanceStore(lavenderPair)
        val saved = if (lavenderPair.contains("dark")) pair.load() else null
        pair.save(current)
        changeAppearance(current.toggleMode(saved))
        flushAppearance()
    }

    internal fun resetAppearance() {
        backdrop.useTheme()
        lavenderPair.edit().clear().apply()
        changeAppearance(Appearance.defaults())
    }

    private var onReady by mutableStateOf<PlaybackRequest?>(null)
    internal var pendingTrack by mutableStateOf<LibraryTrack?>(null)
        private set
    internal val waitingToPlay get() = loading && onReady?.autoStart == true
    internal val pausedWhileLoading get() = loading && onReady?.paused == true
    internal val shouldPlay get() = playing || waitingToPlay
    internal val nextAvailable by derivedStateOf {
        lineup.adjacent(pendingTrack?.uri ?: currentTrackUri, true, repeatMode == RepeatMode.PLAYLIST) != null
    }
    internal var loadProgress by mutableStateOf<LoadProgress?>(null)
        private set
    internal val streaming get() = loadProgress != null && !loading

    private val trackTempo = TrackTempo(application)
    internal val originalBpm: Double?
        get() = beats.grid?.bpm ?: trackTempo.value(source?.pcm)

    init {
        viewModelScope.launch { trackTempo.follow({ source }, { streaming }) }
    }
    internal var openError by mutableStateOf<String?>(null)
        private set
    fun dismissOpenError() { openError = null }

    // Roll back synchronously so that tapping the next item cannot attach the
    // previous decoder's delayed progress or leave an incomplete project saved.
    private var rollback: (() -> Unit)? = null

    private fun cancelLoad() {
        val restore = rollback ?: return
        rollback = null
        loadJob?.cancel()
        loadJob = null
        restore()
        status = appText(R.string.ui_download_canceled)
    }

    private suspend fun completedOriginal(track: LibraryTrack): File? {
        // If this exact source is still arriving, reuse it as soon as the
        // decoder has accepted it. Do not fetch it twice in parallel.
        if (streaming && currentTrackUri == track.uri) {
            snapshotFlow { !streaming || currentTrackUri != track.uri }.first { it }
        }
        return source?.original?.takeIf { currentTrackUri == track.uri && !streaming }
    }

    internal fun openLink(text: String) {
        val url = audioLink(text) ?: return
        load(Uri.parse(url.toString()), playAfterLoad = true)
    }

    fun load(uri: Uri, playAfterLoad: Boolean = false, title: String? = null) =
        startLoading(uri, playAfterLoad, title, null)

    internal fun openProject(item: StudioProject) {
        if (busy || projects.busy) return
        startLoading(Uri.EMPTY, false, item.session.name, null, item)
    }

    private fun installTrack(audio: AudioSource, entry: LibraryTrack?, trackUri: String?, linked: Boolean) {
        artworkJob?.cancel()
        translations.reset()
        playingEntry = entry
        beats = BeatEditor(viewModelScope, ::scheduleSessionSave)
        history = EditTimeline()
        stemMix = null
        stemWaves = emptyMap()
        exportStem = null
        cues = CueList.EMPTY
        edits = history.state()
        sourceArtwork = entryArt()
        artwork = if (linked) TrackArtwork(title = entry?.title, artist = entry?.subtitle) else sourceArtwork
        source = audio
        selection = TrimSelection(audio.frames)
        cursor = 0L
        currentTrackUri = trackUri
        activeProject = null
        exportTags = null
    }

    private fun startLoading(
        uri: Uri, playAfterLoad: Boolean, title: String?,
        request: PlayRequest?, directProject: StudioProject? = null,
        advance: QueueAdvance? = null
    ) {
        if (exporting || restoring) return
        val entry = request?.track
        val linked = entry?.uri?.startsWith(PROJECT_REF) == true
        var project = directProject
        cancelLoad()
        openError = null
        loading = true
        pause()
        saveSession()
        onReady = PlaybackRequest(playAfterLoad, sleepTimer.stops)
        pendingTrack = entry
        if (playAfterLoad) bufferForPlayback()
        val previous = source
        val oldSelection = selection
        val oldCursor = cursor
        val oldUri = currentTrackUri
        val oldProject = activeProject
        val oldEntry = playingEntry
        val oldHistory = history
        val oldCues = cues
        val oldBeats = beats
        oldBeats.stop()
        val oldParams = baseParams
        val oldMix = stemMix
        val oldWaves = stemWaves
        val oldTarget = exportStem
        var preparedWaves = emptyMap<String, List<FloatArray>>()
        val oldOptions = options
        val oldTags = exportTags
        val oldRepeat = repeatMode
        val oldBypass = bypass
        val oldTail = keepTail
        val remote = entry?.remote == true || uri.scheme.equals("https", ignoreCase = true)
        val trackUri = when {
            project != null -> null
            remote -> entry?.takeIf { it.remote }?.uri
            else -> uri.toString()
        }
        var attached = false
        var undoQueue: (() -> Unit)? = null
        status = if (remote) appText(R.string.ui_connecting) else appText(R.string.ui_opening_file)
        loadProgress = LoadProgress(status, null)

        val restore: () -> Unit = {
            onReady = null
            pendingTrack = null
            if (attached) {
                pause()
                val partial = source
                source = previous
                selection = oldSelection
                cursor = oldCursor
                baseParams = oldParams
                stemMix = oldMix
                stemWaves = oldWaves
                exportStem = oldTarget
                options = oldOptions
                exportTags = oldTags
                repeatMode = oldRepeat
                bypass = oldBypass
                keepTail = oldTail
                currentTrackUri = oldUri
                activeProject = oldProject
                playingEntry = oldEntry
                undoQueue?.invoke()
                beats.stop()
                beats = oldBeats
                cues = oldCues
                history = oldHistory
                edits = history.state()
                if (previous != null) loadArtwork(previous)
                else {
                    translations.reset()
                    sourceArtwork = TrackArtwork()
                    artwork = TrackArtwork()
                }
                viewModelScope.launch(Dispatchers.IO) { partial?.delete() }
            }
            loading = false
            loadProgress = null
            if (previous == null) playbackService?.stopForSourceChange()
            else {
                playbackService?.scheduleUpdate()
                playbackService?.playbackEnded()
            }
        }
        rollback = restore

        fun attach(audio: AudioSource, complete: Boolean) {
            if (!attached) {
                val startRequested = onReady?.let { it.autoStart && sleepTimer.allowAutoplay(it.sleepGeneration) } == true
                val keepPaused = pausedWhileLoading
                onReady = null
                pendingTrack = null
                if (!startRequested && !keepPaused) playbackService?.stopForSourceChange()
                installTrack(audio, entry, trackUri, linked)
                val selected = project
                if (selected != null) {
                    stemWaves = preparedWaves
                    installEdits(audio, selected.playback(audio.frames, if (linked) oldRepeat else null))
                } else if (oldProject != null) {
                    // Saved project settings never become the next file's DSP defaults.
                    baseParams = defaultParams()
                    options = ExportOptions()
                    bypass = false
                    keepTail = true
                    repeatMode = RepeatMode.OFF
                    restorePersistentSettings()
                    if (oldUri?.startsWith(PROJECT_REF) == true || oldRepeat == RepeatMode.PLAYLIST) {
                        repeatMode = oldRepeat
                    }
                }
                if (request != null) {
                    undoQueue = music.activate(request)
                    if (request.cycle) repeatMode = RepeatMode.PLAYLIST
                }
                attached = true
                loading = false
                if (startRequested && playbackService?.resumeLoadedTrack() != true) play()
                if (keepPaused) playbackService?.playbackPaused()
                if (advance != null && advance.skipped > 0) {
                    val count = trackCountText(advance.skipped)
                    savedEffects.message(appText(R.string.ui_skipped_tracks_unavailable, count))
                }
            } else {
                // A manual right trim stays pinned as data arrives. Only a
                // selection that reaches the buffer edge follows new frames.
                selection = selection.extend(audio.frames)
                source = audio
                if (playing) player.update(currentConfig(forPlayback = true))
                playbackService?.scheduleUpdate()
            }
            if (complete) loadArtwork(audio)
        }

        loadJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                val selected = if (linked) projects.forPlayback(requireNotNull(entry)) else directProject
                project = selected
                val result = entry?.takeIf { selected == null }?.let { nextAudio.take(it) } ?: run {
                    val resolved = if (selected == null && entry?.remote == true) {
                        offline.local(entry)?.let { RemoteAudio(it) } ?: links.resolve(entry)
                    } else null
                    val input = if (selected != null) projects.input(selected) else resolved?.uri ?: uri
                    files.decode(input, selected?.session?.name ?: title, progressive = playAfterLoad && selected == null,
                        privateSource = resolved?.privateSource == true, authorization = resolved?.authorization,
                        fromNetwork = remote || entry?.shared == true || selected != null) { update ->
                        withContext(Dispatchers.Main.immediate) {
                            if (rollback !== restore) return@withContext
                            loadProgress = update.copy(prefix = null)
                            status = update.stage
                            update.prefix?.let { attach(it, complete = false) }
                        }
                    }
                }
                if (selected != null && selected.session.stemKeys().isNotEmpty()) {
                    try {
                        preparedWaves = separation.restore(result, selected.session)
                    } catch (error: Throwable) {
                        withContext(NonCancellable + Dispatchers.IO) { result.delete() }
                        throw error
                    }
                }
                if (rollback !== restore) {
                    withContext(NonCancellable + Dispatchers.IO) { result.delete() }
                    return@launch
                }
                loadProgress = null
                attach(result, complete = true)
                if (playing) music.listened(currentTrackUri)
                preferences.edit().putString("current_track_uri", currentTrackUri).apply()
                if (request?.cycle == true) scheduleSettingsSave()
                status = appText(R.string.ui_audio_ready_to_edit)
                rollback = null
                loadJob = null
                saveSession()
                viewModelScope.launch(Dispatchers.IO) { previous?.delete() }
            } catch (error: Exception) {
                if (rollback !== restore) return@launch
                rollback = null
                loadJob = null
                // Only advance before the first sample. Never skip past user
                // edits or start another item after pause, stop or timer expiry.
                val maySkip = advance != null && !attached && error !is CancellationException &&
                    repeatMode == RepeatMode.PLAYLIST && onReady?.permitted(sleepTimer.stops) == true &&
                    sleepTimer.allowAutoplay(sleepTimer.stops) &&
                    !error.isStorageFull()
                val next = if (maySkip) advance?.afterFailure(lineup) else null
                if (next != null) {
                    onReady = null
                    pendingTrack = null
                    loading = false
                    loadProgress = null
                    follow(next)
                    return@launch
                }
                restore()
                status = when {
                    error is CancellationException -> appText(R.string.ui_download_canceled)
                    linked || project != null -> when {
                        error.isStorageFull() ->
                            appText(R.string.ui_not_enough_space_to_open_this_project)
                        else -> appText(R.string.ui_couldnt_open_this_project_check_your_original)
                    }
                    error is SecurityException -> appText(R.string.ui_reopen_the_file_and_allow_access)
                    error.message.orEmpty().contains("audio-work") ->
                        appText(R.string.ui_couldnt_recognize_the_audio_check_the_file)
                    else -> error.message?.take(180) ?: appText(R.string.ui_couldnt_open_audio)
                }
                if (error !is CancellationException) openError = if (advance != null && advance.skipped > 0)
                    appText(R.string.ui_couldnt_continue_the_queue, status) else status
            }
        }
        loadJob?.start()
    }

    internal fun requestPause() {
        if (waitingToPlay) {
            onReady = onReady?.pause()
            playbackService?.playbackPaused(keepLoading = false)
        }
        pause()
    }

    // Publish BUFFERING before the very first byte. Headphone buttons,
    // a noisy output and the lock screen can then cancel the play intent.
    private fun bufferForPlayback() {
        if (playbackService?.awaitingTrack() == true || !waitingToPlay) return
        try {
            ContextCompat.startForegroundService(application,
                Intent(application, PlaybackService::class.java).setAction(PlaybackService.ACTION_BUFFER))
        } catch (_: RuntimeException) {
            // Foreground service starts can be disallowed in the background.
            // Never unexpectedly start playing when the user returns.
            if (!uiVisible) onReady = onReady?.pause()
        }
    }

    internal fun requestPlayWhenReady() {
        if (!loading) return
        onReady = onReady?.resume(sleepTimer.stops)
        bufferForPlayback()
    }

    fun togglePlay() {
        when {
            shouldPlay -> requestPause()
            loading -> requestPlayWhenReady()
            else -> play()
        }
    }

    fun play() {
        if (source == null || busy || playing || restoring) return

        try {
            ContextCompat.startForegroundService(
                application,
                Intent(application, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_PLAY)
            )
        } catch (error: Exception) {
            status = appText(R.string.ui_couldnt_start_playback, error.message)
        }
    }

    internal fun startFromService(): Boolean {
        val audio = source ?: return false

        if (busy || restoring) return false
        if (playing) return true

        val focus = audioManager.requestAudioFocus(focusRequest)

        if (focus != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status = appText(R.string.ui_audio_output_is_busy)
            return false
        }

        if (cursor >= end || cursor < start) cursor = start

        playing = true
        player.play(audio.pcm, currentConfig(forPlayback = true), cursor)
        if (!streaming) music.listened(currentTrackUri)

        return true
    }

    fun pause() {
        if (!playing) return

        cursor = playerPosition()
        playing = false
        player.pause()
        audioManager.abandonAudioFocusRequest(focusRequest)

        playbackService?.playbackPaused()
        saveSession()
    }

    fun seek(frame: Long) {
        if (end <= start) return

        cursor = frame.coerceIn(start, end - 1)

        if (playing) player.seek(cursor)

        playbackService?.scheduleUpdate()
        scheduleSessionSave()
        scheduleSettingsSave()
    }

    fun move(seconds: Int) {
        seek(playerPosition() + seconds.toLong() * SAMPLE_RATE)
    }

    internal fun seekDisplay(frame: Long) = seek(selection.time(frame))

    fun crop(from: Long, to: Long, gesture: Boolean = false) {
        if (source == null) return
        val next = selection.changed(from, to)
        if (selection == next) return
        recordEdit(if (gesture) -1 else null)
        placeSelection(next)
    }

    internal fun removeInside(enabled: Boolean) {
        if (source == null || selection.inside == enabled) return
        recordEdit()
        placeSelection(selection.toggle())
    }

    private fun placeSelection(next: TrimSelection) {
        val before = selection
        val moved = before.frames > 0 && next.frames > 0 && (before.start != next.start ||
            before.end != next.end || before.cutAt != next.cutAt || before.cutFrames != next.cutFrames)
        if (moved) {
            val current = playerPosition()
            val physical = before.source(current, reversed)
            selection = next
            cursor = when {
                next.keeps(physical) -> next.playback(physical, reversed)
                next.inside -> (if (reversed) end - next.a else next.a).takeIf { it in start until end } ?: start
                else -> start
            }
            if (playing) player.reselect(currentConfig(forPlayback = true), cursor)
        } else selection = next
        syncAudio(selectionSent = moved)
    }

    fun resetCrop() {
        val audio = source ?: return
        val full = TrimSelection(audio.frames)
        if (selection == full) return
        recordEdit()
        placeSelection(full)
    }

    fun cycleRepeat() {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.TRACK
            RepeatMode.TRACK -> RepeatMode.PLAYLIST
            RepeatMode.PLAYLIST -> RepeatMode.OFF
        }
        if (!playing && cursor !in start until end) cursor = start
        syncAudio()
    }

    fun setTailEnabled(value: Boolean) {
        if (keepTail == value) return
        recordEdit()
        keepTail = value
        syncAudio()
    }

    fun setBypassEnabled(value: Boolean) {
        if (bypass == value) return
        recordEdit()
        bypass = value
        exportStem = null
        syncAudio()
    }

    fun value(id: Int): Double {
        return if (id == Param.PITCH && params[Param.INDEPENDENT] < 0.5) {
            speedToPitch(params[Param.SPEED])
        } else {
            params[id]
        }
    }

    fun change(id: Int, value: Double, gesture: Int? = null) {
        if (!value.isFinite()) return

        if (id !in params.indices ||
            (id != Param.PITCH &&
                id != Param.INDEPENDENT &&
                abs(params[id] - value) < 0.0000001)) {
            return
        }

        val p = params.copyOf()

        when (id) {
            Param.SPEED -> {
                p[id] = value.coerceIn(0.25, 2.0)
                if (p[Param.INDEPENDENT] < 0.5) p[Param.PITCH] = speedToPitch(p[id])
            }
            Param.PITCH -> {
                p[id] = value.coerceIn(-24.0, 12.0)
                if (stemMix != null) p[Param.INDEPENDENT] = 1.0
                if (p[Param.INDEPENDENT] < 0.5) {
                    p[Param.SPEED] = pitchToSpeed(p[id]).coerceIn(0.25, 2.0)
                }
            }
            Param.INDEPENDENT -> {
                p[Param.PITCH] = if (p[Param.SWEEP] > .5 && value > .5) 0.0 else speedToPitch(p[Param.SPEED])
                p[id] = value
            }
            Param.SWEEP_FROM, Param.SWEEP_TO, in Param.PATH_FIRST until Param.PATH_END ->
                p[id] = value.coerceIn(.25, 2.0)
            Param.SWEEP_PERIOD -> p[id] = value.coerceIn(.5, 60.0)
            else -> p[id] = value
        }

        when (id) {
            in Param.RPM..Param.Z_ON, Param.ORBIT_MODE, Param.ORBIT_ARC, Param.ORBIT_HOLD -> p[Param.ORBIT] = 1.0
            in Param.DELAY..Param.ECHO_MIX -> p[Param.ECHO] = 1.0
            Param.HIGH_PASS, Param.LOW_PASS -> p[Param.FILTERS] = 1.0
            in Param.THRESHOLD..Param.MAKEUP -> p[Param.COMPRESSOR] = 1.0
            Param.CEILING -> p[Param.LIMITER] = 1.0
            in 48 until Param.EQ_END -> p[Param.EQ] = 1.0
        }

        apply(p, gesture, id.changesSpeed())
    }

    internal fun setSweep(curve: SpeedSweep, gesture: Int? = null) {
        apply(params.copyOf().also(curve::writeTo), gesture, speed = true)
    }

    fun toggle(id: Int, enabled: Boolean) {
        change(id, if (enabled) 1.0 else 0.0)
    }

    private fun apply(updated: DoubleArray, gesture: Int? = null, speed: Boolean = false) {
        val mix = stemMix
        if (mix != null) {
            updateMix(mix.effects(updated, speed), gesture)
            return
        }
        if (!bypass && params.contentEquals(updated)) return
        recordEdit(gesture)
        baseParams = updated
        bypass = false
        syncAudio()
    }

    internal fun splitStems(audio: AudioSource, action: studio.audio.stems.SplitAction) {
        if (busy || loadProgress != null || source?.pcm != audio.pcm || stemMix != null) return
        val keep = projects.takeIf { it.ready && !it.busy && it.index.broken == 0 }
            ?.index?.projects?.flatMapTo(mutableSetOf()) { it.session.stemKeys() }
        separation.start(audio, action, keep, stemWaves.keys) { result ->
            // The editor can change tracks while a remote job runs.
            if (source?.pcm != audio.pcm || loadProgress != null || busy || stemMix != null) false
            else {
                finishEdit()
                stemWaves = stemWaves + (result.key to result.waves)
                updateMix(StemMix.create(result.key, baseParams))
                saveSession()
                true
            }
        }
    }

    private fun updateMix(next: StemMix?, group: Int? = null) {
        if (!bypass && stemMix.matches(next)) return
        recordEdit(group)
        stemMix = next
        if (next == null) exportStem = null
        bypass = false
        syncAudio()
    }

    internal fun closeStems() {
        if (stemMix != null && !busy) updateMix(null)
    }

    internal fun selectStem(stem: Stem) {
        val mix = stemMix ?: return
        if (mix.track == stem) return
        finishEdit()
        stemMix = mix.copy(selected = stem.ordinal)
        scheduleSessionSave()
    }

    internal fun stemMute(stem: Stem) {
        val mix = stemMix ?: return
        updateMix(mix.edit(stem.ordinal) { it.copy(muted = !it.muted, solo = false) })
    }

    internal fun stemSolo(stem: Stem) {
        val mix = stemMix ?: return
        updateMix(mix.edit(stem.ordinal) { it.copy(solo = !it.solo, muted = false) })
    }

    internal fun allStems(instrumental: Boolean) {
        val mix = stemMix ?: return
        updateMix(mix.copy(lanes = mix.lanes.mapIndexed { index, lane ->
            lane.copy(muted = instrumental && index == Stem.VOCALS.ordinal, solo = false)
        }))
    }

    internal fun resetStemLevels() {
        val mix = stemMix ?: return
        val reset = mix.resetLevels()
        if (reset === mix) return
        // A single edit, including the master. Keep original monitoring as it was.
        recordEdit()
        stemMix = reset
        syncAudio()
    }

    internal fun setMaster(value: Double, dragging: Boolean = false) {
        if (!value.isFinite()) return
        val mix = stemMix
        if (mix == null) change(Param.VOLUME, value)
        else updateMix(mix.copy(master = value.coerceIn(0.0, 300.0)), if (dragging) -3 else null)
    }

    internal fun stemVolume(stem: Stem, value: Double) {
        val mix = stemMix ?: return
        if (!value.isFinite()) return
        updateMix(mix.edit(stem.ordinal) {
            it.copy(values = it.values.copyOf().apply { this[Param.VOLUME] = value.coerceIn(0.0, 300.0) })
        }, -10 - stem.ordinal)
    }

    internal fun laneSelection(): TrimSelection =
        stemMix?.focus?.selection(source?.frames ?: 0L) ?: selection

    internal fun stemTrim(from: Long, to: Long, snap: Boolean = true) {
        val region = laneSelection()
        val (left, right) = if (snap) beats.trim(from, to, region.a, region.b, region.frames, region.inside)
            else from to to
        stemWindow(region.changed(left, right), dragging = true)
    }

    internal fun stemWindow(region: TrimSelection, dragging: Boolean = false) {
        val mix = stemMix ?: return
        if (source?.frames != region.frames) return
        updateMix(mix.edit(mix.selected) { it.window(region) }, if (dragging) -2 else null)
    }

    internal fun chooseStemExport(stem: Stem?) {
        if (!busy && stemMix != null && !bypass) exportStem = stem
    }

    fun preset(name: String) {
        val selected = presets[name] ?: return
        apply(selected.copyOf())
    }

    fun room(name: String) {
        val values = roomPresets[name] ?: return
        val p = params.copyOf()

        for (i in values.indices) p[Param.DECAY + i] = values[i]

        apply(p)
    }

    fun bass(name: String) {
        val values = bassPresets[name] ?: return
        val p = params.copyOf()

        p[Param.BASS_TYPE] = values[0]
        p[Param.BASS_FREQ] = values[1]
        p[Param.BASS_Q] = values[2]
        p[Param.BASS] = values[3]
        p[Param.SATURATION] = values[4]

        apply(p)
    }

    fun eqPreset(name: String) {
        val values = eqPresets[name] ?: return
        val p = params.copyOf()

        for (i in 0 until 10) {
            p[Param.frequency(i)] = frequencies[i].toDouble()
            p[Param.gain(i)] = values[i].toDouble()
            p[Param.q(i)] = 1.4
        }

        p[Param.EQ] = 1.0
        apply(p)
    }

    fun reset() {
        apply(defaultParams())
        bypass = false
        savePersistentSettings()
        saveSession()
        status = appText(R.string.ui_effects_reset)
    }

    private fun originalSound(): Boolean {
        if (loadProgress != null || stemMix != null && !bypass) return false
        val audio = source ?: return false

        if (start != 0L || end != audio.frames) return false

        val p = currentConfig().params

        return p[Param.SWEEP] <= .5 && p[Param.SPEED] == 1.0 &&
            (p[Param.INDEPENDENT] < 0.5 || p[Param.PITCH] == 0.0) &&
            p[Param.VOLUME] == 100.0 &&
            p[Param.BASS] == 0.0 &&
            p[Param.REVERB] == 0.0 &&
            p[Param.SATURATION] == 0.0 &&
            p[Param.REVERSE] < .5 &&
            p[Param.SWAP_CHANNELS] < .5 &&
            p[Param.DRIVE] == 0.0 &&
            p[Param.BITCRUSH] == 0.0 &&
            p[Param.WIDTH] == 100.0 &&
            p[Param.PAN] == 0.0 &&
            p[Param.FADE_IN] == 0.0 &&
            p[Param.FADE_OUT] == 0.0 &&
            p[Param.ORBIT] < 0.5 &&
            p[Param.FILTERS] < 0.5 &&
            p[Param.COMPRESSOR] < 0.5 &&
            p[Param.LIMITER] < 0.5 &&
            (p[Param.ECHO] < 0.5 || p[Param.ECHO_MIX] == 0.0) &&
            (p[Param.EQ] < 0.5 || (0 until 10).all { p[Param.gain(it)] == 0.0 })
    }

    internal fun exportPlan(): ExportPlan {
        val name = source?.name ?: "Audio.wav"
        val target = exportStem?.takeIf { stemMix != null && !bypass }
        val title = if (target == null) name else name.substringBeforeLast('.') + " · " + target.title + ".wav"
        return planExport(title, options, originalSound(), exportTags != null)
    }

    internal fun sourceTags(): TrackTags {
        val tags = sourceArtwork
        val artist = tags.artist?.takeUnless { playingEntry?.let { e -> e.remote &&
            e.artist.isBlank() && e.folder == it } == true }
        return TrackTags(tags.title.orEmpty(), artist.orEmpty(), tags.album.orEmpty(),
            tags.year.orEmpty().take(4), tags.trackNumber.orEmpty()).cleaned()
    }

    internal fun changeTags(next: TrackTags?) {
        if (busy || streaming || source == null) return
        exportTags = next?.cleaned()?.takeUnless { it == sourceTags() }
        saveSession()
    }

    internal fun changeExport(value: ExportOptions) {
        if (exporting) return
        options = if (value.renderPolicy == RenderPolicy.FLOAT_RAW) value.fixedOutput() else value
        scheduleSettingsSave()
        scheduleSessionSave()
    }

    /** A few Android builds ship with DocumentsUI disabled. Release any
     * pending request as well as explaining why the chooser didn't open. */
    internal fun pickDocument(onFailure: () -> Unit = {}, launch: () -> Unit) {
        val message = try {
            launch()
            return
        } catch (_: android.content.ActivityNotFoundException) {
            appText(R.string.ui_enable_the_system_files_app_to_choose)
        } catch (_: SecurityException) {
            appText(R.string.ui_android_restricted_access_to_the_file_picker)
        }
        onFailure()
        android.widget.Toast.makeText(application, message, android.widget.Toast.LENGTH_LONG).show()
    }

    internal fun prepareExport(): String? {
        val audio = source ?: return null
        if (busy || streaming || loadProgress != null) return null
        if (!bypass && exportStem == null && stemMix?.mask == 0) {
            openError = localText("Включите хотя бы одну дорожку", "Unmute at least one track", "Увімкніть хоча б одну доріжку")
            return null
        }
        pause()
        return exportIdentity(audio)
    }

    // A separation can finish while Android's document picker is open.
    private fun exportIdentity(audio: AudioSource): String {
        val active = stemMix?.takeUnless { bypass } ?: return audio.pcm.name
        return audio.pcm.name + "/" + active.key + "/" + (exportStem?.id ?: "mix")
    }

    internal fun export(destination: Uri, split: Boolean, expected: String?) {
        val audio = source ?: return
        if (busy || streaming || loadProgress != null || expected != exportIdentity(audio)) {
            openError = appText(R.string.ui_the_track_changed_open_the_save_dialog)
            return
        }

        pause()
        exporting = true
        progress = 0f

        val config = currentConfig(forExport = true).let { it.copy(params = it.params.copyOf()) }
        config.stems?.let { separation.log.append("export start mask=${it.audible}") }
        val sections = if (split) cues else null
        val plan = exportPlan()
        val overrides = exportTags

        exportJob = viewModelScope.launch {
            try {
                if (overrides == null && !split && plan.method == ExportMethod.RENDER) awaitArtwork()
                val result = files.export(
                    source = audio,
                    destination = destination,
                    config = config,
                    plan = plan,
                    tags = overrides ?: sourceTags(),
                    sections = sections
                ) { value, text ->
                    viewModelScope.launch {
                        progress = value
                        status = text
                    }
                }

                if (config.stems != null) separation.log.append("export done frames=${result.frames} bytes=${result.bytes}")
                val size = String.format(Locale.US, "%.2f", result.bytes / 1048576.0)

                val db = result.peak?.let {
                    if (it > 0.0) String.format(Locale.US, "%.2f", 20.0 * log10(it)) else "−∞"
                }

                status = buildString {
                    append(appText(R.string.ui_studio_view_model_done))
                    if (result.pieces > 1) append("${result.pieces} WAV · ")
                    append(formatTime(result.frames))
                    append(appText(R.string.ui_studio_view_model_mb, size))
                    if (db != null) append(appText(R.string.ui_peak_db, db))
                }
            } catch (cancel: CancellationException) {
                if (config.stems != null) separation.log.append("export cancelled")
                status = appText(R.string.ui_export_canceled)
            } catch (error: Exception) {
                if (config.stems != null) separation.log.append("export failed ${studio.audio.stems.errorCode(error)}")
                status = when {
                    error.isStorageFull() -> appText(R.string.ui_not_enough_space_to_export)
                    error.message == appText(R.string.ui_select_the_artwork_again) -> appText(R.string.ui_select_the_artwork_again)
                    plan.method == ExportMethod.TAGS && !split ->
                        appText(R.string.ui_couldnt_write_tags_without_re_encoding_choose)
                    else -> appText(R.string.ui_couldnt_save_audio_check_available_storage_the)
                }
            } finally {
                exporting = false
                progress = 0f
            }
        }
    }

    fun cancel() {
        exportJob?.cancel()
        cancelLoad()
    }

    internal suspend fun awaitArtwork() { artworkJob?.join() }

    private fun loadArtwork(audio: AudioSource) {
        translations.reset()
        artworkJob?.cancel()
        val fallback = entryArt()
        sourceArtwork = fallback
        val linked = playingEntry?.takeIf { it.projectKey != null }
        artwork = if (linked != null) TrackArtwork(title = linked.title, artist = linked.subtitle) else fallback

        artworkJob = viewModelScope.launch {
            val result = ArtworkReader.read(audio.original)

            val entry = playingEntry ?: music.readyEntry(currentTrackUri)
            if (source === audio) {
                if (playingEntry == null) playingEntry = entry
                val tags = entryArt()
                sourceArtwork = result.copy(
                    title = result.title?.takeIf { it.isNotBlank() } ?: tags.title,
                    artist = result.artist?.takeIf { it.isNotBlank() } ?: tags.artist,
                    album = result.album?.takeIf { it.isNotBlank() } ?: tags.album
                )
                val projectKey = entry?.projectKey
                val edit = exportTags
                val custom = if (projectKey != null && edit?.coverKey != null) {
                    try { coverImages.preview(edit.coverKey) } catch (_: Exception) { ensureActive(); null }
                } else null
                if (source !== audio) return@launch
                artwork = if (projectKey != null) sourceArtwork.copy(
                    title = entry.title,
                    artist = edit?.artist?.ifBlank { appText(R.string.ui_studio_view_model_project) } ?: result.artist ?: appText(R.string.ui_studio_view_model_project),
                    album = edit?.album ?: result.album,
                    bitmap = if (edit?.includeCover == false) null else custom ?: result.bitmap,
                    hue = when {
                        edit?.includeCover == false -> null
                        custom != null -> ArtworkReader.hue(custom)
                        else -> result.hue
                    }
                ) else sourceArtwork
                if (!streaming && activeProject == null) {
                    music.readTags(currentTrackUri,
                        ReadTags(result.title, result.artist, result.album, result.trackNumber, audio.frames))
                }
                playbackService?.refreshArtwork()
                if (entry != null && (entry.remote || projectKey != null)) {
                    val cacheKey = projects.lookup(projectKey)?.artCacheKey ?: entry.uri
                    artwork.bitmap?.let { libraryCovers.retain(cacheKey, it) }
                }
            }
        }
    }

    private fun savePersistentSettings() {
        if (loadProgress != null || activeProject != null || restoring) return
        val values = JSONArray()
        baseParams.forEach { values.put(it) }

        preferences.edit()
            .putString("persistent_dsp_v3", values.toString())
            .putBoolean("persistent_loop", repeatMode == RepeatMode.TRACK)
            .putString("persistent_repeat", repeatMode.name)
            .putBoolean("persistent_bypass", bypass)
            .putBoolean("persistent_tail", keepTail)
            .putString("persistent_format", options.format.name)
            .putInt("persistent_bits", options.bits)
            .putInt("persistent_bitrate", options.bitrate)
            .putInt("persistent_rate", options.rate)
            .putInt("persistent_quality", options.quality)
            .putInt("persistent_compression", options.compression)
            .putString("persistent_render_policy", options.renderPolicy.name)
            .apply()
    }

    private fun scheduleSettingsSave() {
        settingsSaveJob?.cancel()

        settingsSaveJob = viewModelScope.launch {
            delay(450)
            savePersistentSettings()
        }
    }

    private fun restorePersistentSettings() {
        runCatching {
            val data = preferences.getString("persistent_dsp_v3", null) ?: return
            val restored = JSONArray(data).readDspParams()
            require(restored[Param.SPEED] in 0.25..2.0)

            baseParams = restored

            repeatMode = RepeatMode.restore(preferences.getString("persistent_repeat", null), preferences.getBoolean("persistent_loop", false))
            bypass = preferences.getBoolean("persistent_bypass", false)
            keepTail = preferences.getBoolean("persistent_tail", true)

            options = ExportOptions(
                format = ExportFormat.valueOf(preferences.getString("persistent_format", "AUTO") ?: "AUTO"),
                bits = preferences.getInt("persistent_bits", 24),
                bitrate = preferences.getInt("persistent_bitrate", 320),
                rate = preferences.getInt("persistent_rate", 48000),
                quality = preferences.getInt("persistent_quality", 8),
                compression = preferences.getInt("persistent_compression", 8),
                renderPolicy = RenderPolicy.valueOf(
                    preferences.getString("persistent_render_policy", "TRANSPARENT") ?: "TRANSPARENT"
                )
            )
        }
    }

    fun changeAutoplay(value: Boolean) {
        repeatMode = if (value) RepeatMode.PLAYLIST else RepeatMode.OFF
        syncAudio()
    }

    private fun onFileDeleted(uris: Set<String>) {
        device.fileDeleted()
        if (pendingTrack?.uri in uris) cancelLoad()
        if (currentTrackUri in uris) {
            // The editor owns a private working copy. Keep unsaved edits,
            // but stop playback and detach the now-deleted library entry.
            requestPause()
            currentTrackUri = null
            playingEntry = null
            preferences.edit().remove("current_track_uri").apply()
            saveSession()
        }
    }

    fun addFiles(uris: List<Uri>, shared: Boolean = false) {
        if (uris.isEmpty()) return
        val group = music.visible
        viewModelScope.launch {
            try {
                var temporary = false
                val tracks = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        if (!library.retain(uri, allowDelete = !shared)) temporary = true
                        val file = library.file(uri)
                        if (shared) file.copy(name = file.name.mediaLabel().ifBlank { appText(R.string.ui_audio_recording) }, shared = true)
                        else file
                    }
                }
                music.addFiles(tracks, group, temporary)
                status = appText(R.string.ui_studio_view_model_selected) + trackCountText(tracks.size)
            } catch (error: Exception) {
                status = appText(R.string.ui_couldnt_open_the_selected_files)
                music.message(status)
            }
        }
    }

    fun addFolder(tree: Uri) {
        if (scanning) return

        scanning = true
        val group = music.visible
        viewModelScope.launch {
            try {
                val retained = withContext(Dispatchers.IO) { library.retain(tree) }
                val tracks = library.scanFolder(tree)

                music.addFiles(tracks, group, !retained)
                status = appText(R.string.ui_studio_view_model_found) + trackCountText(tracks.size)
            } catch (error: Exception) {
                status = appText(R.string.ui_couldnt_open_folder)
                music.message(status)
            } finally {
                scanning = false
            }
        }
    }

    fun playTrack(track: LibraryTrack) = playTrack(music.choose(track))

    internal fun playTrack(request: PlayRequest) {
        if (exporting || restoring) return
        val track = request.track
        if (track.uri == currentTrackUri && source != null && loadProgress == null &&
            (activeProject == null || track.projectKey == activeProject)) {
            music.activate(request)
            if (request.cycle) changeAutoplay(true)
            seek(start)
            if (!playing) play()
            return
        }
        startLoading(Uri.parse(track.uri), true, track.name, request)
    }

    private fun follow(advance: QueueAdvance) {
        val track = advance.track
        val request = music.choose(track, UP_NEXT)
        if (track.uri == currentTrackUri) playTrack(request)
        else startLoading(Uri.parse(track.uri), true, track.name, request, advance = advance)
    }

    fun nextTrack() {
        val next = lineup.adjacent(pendingTrack?.uri ?: currentTrackUri, true, repeatMode == RepeatMode.PLAYLIST) ?: return
        playTrack(music.choose(next, UP_NEXT))
    }

    fun previousTrack() {
        val previous = lineup.adjacent(pendingTrack?.uri ?: currentTrackUri, false, repeatMode == RepeatMode.PLAYLIST)
        if (previous != null) playTrack(music.choose(previous, UP_NEXT)) else seek(start)
    }

    private fun youtubeError(error: Exception, fallback: String): String {
        val message = error.message.orEmpty()
        youtubeIssue(message)?.let {
            networkBlocked = false
            return it.message
        }
        networkBlocked = runCatching {
            application.getSystemService(ConnectivityManager::class.java).activeNetwork == null
        }.getOrDefault(true) || message.contains("Permission denied", true)
        return when {
            networkBlocked -> appText(R.string.ui_no_network_access_check_your_connection_and)
            else -> youtubeErrorText(message, fallback)
        }
    }

    internal fun clearOnlineDownloadError() {
        if (onlineDownload == null) onlineDownloadError = null
    }

    fun searchYoutube() {
        val query = youtubeQuery.trim()
        if (!catalog.network.youtube || query.isBlank() || youtubeSearching || onlineDownload != null) return
        if (youtubeSearchTerm != query) {
            youtubeResults = emptyList()
            youtubeNext = null
            youtubeMusicSearch = false
        }
        youtubeSearchTerm = query
        youtubeSearchFailed = false
        youtubePageError = false
        networkBlocked = false
        clearOnlineDownloadError()
        if (runCatching { application.getSystemService(ConnectivityManager::class.java).activeNetwork == null }
                .getOrDefault(false)) {
            youtubeSearchFailed = true
            networkBlocked = true
            youtubeStatus = appText(R.string.ui_no_network_access_check_your_connection_and)
            return
        }
        youtubeSearching = true
        youtubeStatus = appText(R.string.ui_searching_for_tracks)
        youtubeSearchJob = viewModelScope.launch {
            try {
                val page = youtube.search(query)
                ensureActive()
                if (youtubeSearchTerm != query || catalog.query.submitted != query) return@launch
                youtubeResults = page.tracks
                youtubeNext = page.next
                youtubeMusicSearch = page.music
                youtubeStatus = if (youtubeResults.isEmpty()) appText(R.string.ui_no_matches_on_youtube_or_youtube_music) else appText(R.string.ui_found, youtubeResults.size)
            } catch (cancel: CancellationException) {
                youtubeStatus = ""
            } catch (error: Exception) {
                youtubeSearchFailed = true
                youtubeStatus = youtubeError(error, appText(R.string.ui_search_failed))
            } finally {
                youtubeSearching = false
            }
        }
    }

    internal fun retryYoutubePage() {
        youtubePageError = false
    }

    internal suspend fun loadMoreYoutube() {
        val next = youtubeNext ?: return
        val term = youtubeSearchTerm
        if (!canPageYoutube || youtubePaging || youtubeSearching || onlineDownload != null) return
        youtubePaging = true
        youtubePageError = false
        try {
            val page = youtube.search(term, next)
            currentCoroutineContext().ensureActive()
            if (youtubeSearchTerm != term || youtubeNext != next) return
            val merged = (youtubeResults + page.tracks).distinctBy { it.id }
            youtubeNext = page.next.takeIf { it != next && merged.size > youtubeResults.size }
            youtubeResults = merged
            youtubeStatus = appText(R.string.ui_found, merged.size)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            if (youtubeSearchTerm == term && youtubeNext == next) youtubePageError = true
        } finally {
            youtubePaging = false
        }
    }

    internal fun downloadOnline(track: OnlineTrack) {
        if (track.site !in catalog.network.sites || onlineDownload != null || busy) return
        networkBlocked = false
        clearOnlineDownloadError()
        onlineDownload = OnlineDownload(track, appText(R.string.ui_getting_audio_stream))
        onlineDownloadJob = viewModelScope.launch {
            val directory = File(application.cacheDir, "youtube-import")
            try {
                val (file, audio, seconds) = youtube.download(track, directory) { stage, percent ->
                    launch {
                        if (onlineDestination == null && onlineDownload?.track?.key == track.key) {
                            onlineDownload = OnlineDownload(track, stage, percent)
                        }
                    }
                }
                val name = track.title.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
                    .take(120).trim().ifEmpty { "Audio" }
                val destination = CompletableDeferred<Uri?>()
                onlineDestination = destination
                onlineDownload = OnlineDownload(track, appText(R.string.ui_choose_where_to_save), saveAs = "$name.${file.extension}")
                val uri = destination.await() ?: return@launch
                onlineDownload = OnlineDownload(track, appText(R.string.ui_saving_audio))
                importOnline(track, file, uri, seconds)
                if (track is YoutubeTrack) youtubeStatus = appText(R.string.ui_saved_to_my_music_no_re_encoding, audio.description)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val detail = error.message.orEmpty()
                val message = when {
                    onlineDestination != null -> appText(R.string.ui_couldnt_save_audio)
                    track is YoutubeTrack -> youtubeError(error, appText(R.string.ui_audio_download_failed))
                    else -> mediaErrorText(track.site, detail, appText(R.string.ui_audio_download_failed))
                }
                val video = (track as? YoutubeTrack)?.id?.takeIf { youtubeIssue(detail)?.openVideo == true }
                onlineDownloadError = OnlineFailure(track.site, message, video)
                if (onlineDestination != null) status = message
            } finally {
                try {
                    withContext(NonCancellable + Dispatchers.IO) { directory.deleteRecursively() }
                } finally {
                    // Resuming on Main after cleanup can itself throw cancellation.
                    onlineDestination = null
                    onlineDownload = null
                }
            }
        }
    }

    fun openOnlinePicker() {
        onlineDownload = onlineDownload?.copy(saveAs = null)
    }

    fun finishOnlinePicker(uri: Uri?) {
        onlineDestination?.complete(uri)
    }

    fun cancelYoutubeSearch() {
        youtubeSearchJob?.cancel()
    }

    fun cancelOnlineDownload() {
        // The system document picker stops the activity while it waits for a destination.
        if (onlineDestination == null || onlineDownload?.saveAs != null) onlineDownloadJob?.cancel()
    }

    private suspend fun importOnline(track: OnlineTrack, file: File, destination: Uri, seconds: Int) {
        val resolver = application.contentResolver

        withContext(Dispatchers.IO) {
            val output = resolver.openOutputStream(destination, "wt")
                ?: error(appText(R.string.ui_couldnt_open_the_save_location))

            output.use { out ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(256 * 1024)

                    while (true) {
                        currentCoroutineContext().ensureActive()

                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > 0) out.write(buffer, 0, count)
                    }

                    out.flush()
                }
            }

            library.retain(destination, allowDelete = true)
        }

        val added = LibraryTrack(
            uri = destination.toString(),
            name = "${track.title}.${file.extension}",
            folder = track.site.label,
            online = true,
            artist = track.artist.mediaLabel(150),
            catalogOrigin = (track as? SiteTrack)?.origin(),
            seconds = seconds.coerceAtLeast(0)
        )

        music.merge(listOf(added))

        if (busy) status = appText(R.string.ui_saved_to_my_music, track.title)
        else load(uri = destination, playAfterLoad = uiVisible)
    }

    fun saveSession() {
        savePersistentSettings()

        if (restoring || loadProgress != null) return

        val audio = source ?: return
        sessionStore.save(snapshot(audio))
    }

    private fun snapshot(audio: AudioSource) = SavedSession(
            name = audio.name,
            original = audio.original.name,
            pcm = audio.pcm.name,
            start = selection.a,
            end = selection.b,
            removeInside = selection.inside,
            cursor = playerPosition(),
            params = baseParams.copyOf(),
            stems = stemMix,
            repeat = repeatMode,
            bypass = bypass,
            keepTail = keepTail,
            options = options,
            bpm = beats.grid?.bpm ?: 0.0,
            anchor = beats.grid?.anchor ?: 0.0,
            magnetic = beats.magnetic,
            notes = history.notes(cues),
            track = currentTrackUri.orEmpty(),
            projectId = activeProject,
            tags = exportTags
        )

    internal fun projectChanged(): Boolean {
        val audio = source ?: return false
        val item = project ?: return false
        return !snapshot(audio).matchesProject(item.session)
    }

    internal fun saveProject(name: String, previous: StudioProject?, addToMusic: Boolean = false) {
        val audio = source ?: return
        if (busy || streaming || projects.busy || !projects.ready) return
        finishEdit()
        val state = snapshot(audio)
        projects.save(name, audio, state, previous) { record ->
            val linked = record.song()
            if (previous != null) libraryCovers.forget(previous.artCacheKey)
            music.refreshProjects(projects.index)
            if (addToMusic) music.addTo(ALL_MUSIC, listOf(linked))
            if (source?.pcm == audio.pcm && loadProgress == null) {
                activeProject = record.id
                if (currentTrackUri?.startsWith(PROJECT_REF) == true) {
                    val next = linked.takeIf { addToMusic || currentTrackUri == linked.uri }
                    playingEntry = next
                    currentTrackUri = next?.uri
                    preferences.edit().putString("current_track_uri", currentTrackUri).apply()
                    loadArtwork(audio)
                }
                saveSession()
            }
            projects.show(null)
            savedEffects.message(appText(R.string.ui_saved_project, record.title))
        }
    }

    internal fun deleteProject(item: StudioProject) {
        if (busy) return
        projects.delete(item) {
            libraryCovers.forget(item.artCacheKey)
            music.refreshProjects(projects.index, item.libraryUri)
            if (activeProject == item.id) {
                activeProject = null
                if (currentTrackUri == item.libraryUri) {
                    currentTrackUri = null
                    playingEntry = null
                    preferences.edit().remove("current_track_uri").apply()
                    source?.let { loadArtwork(it) }
                }
                saveSession()
            }
        }
    }

    private fun installEdits(audio: AudioSource, saved: SavedSession) {
        source = audio
        activeProject = saved.projectId
        selection = TrimSelection(audio.frames, saved.start, saved.end, saved.removeInside)
        cursor = saved.cursor
        saved.track?.let { currentTrackUri = it.ifBlank { null } }
        cues = saved.notes.cues
        history = EditTimeline(notes = saved.notes)
        edits = history.state()
        baseParams = saved.params
        stemMix = saved.stems
        exportStem = null
        repeatMode = saved.repeat
        bypass = saved.bypass
        keepTail = saved.keepTail
        options = saved.options
        exportTags = saved.tags
        val grid = saved.bpm.takeIf { it in BeatGrid.MIN..BeatGrid.MAX }?.let {
            BeatGrid(it, saved.anchor.takeIf { point -> point in 0.0..audio.frames.toDouble() } ?: 0.0)
        }
        beats = BeatEditor(viewModelScope, ::scheduleSessionSave, grid, saved.magnetic)
    }

    private fun scheduleSessionSave() {
        saveJob?.cancel()

        saveJob = viewModelScope.launch {
            delay(650)
            saveSession()
        }
    }

    init {
        viewModelScope.launch {
            snapshotFlow {
                if (music.initialized && projects.ready && !projects.busy) projects.index else null
            }.collectLatest { index -> if (index != null) music.refreshProjects(index) }
        }
    }

    private fun upcoming(): Pair<File, LibraryTrack>? {
        val current = currentTrackUri ?: return null
        val pcm = source?.pcm ?: return null
        if (!prepareNext || !playing || busy || streaming || powerSaving ||
            repeatMode != RepeatMode.PLAYLIST || sleepTimer.untilEnd || offline.inQueue > 0) return null
        val next = QueueAdvance.start(lineup, current)?.track ?: return null
        if (next.uri == current || offline.busy(next) || !NextTrackPolicy.eligible(next, offline.saved(next))) return null
        return pcm to next
    }

    private data class JoinOptions(val config: EngineConfig, val choice: TrackTransition, val seconds: Int, val nextParams: DoubleArray)

    private fun joinOptions(): JoinOptions? {
        if (transition == TrackTransition.NORMAL || activeProject != null || start != 0L || end != source?.frames)
            return null
        return JoinOptions(currentConfig(forPlayback = true), transition, crossfadeSeconds, if (bypass) neutral else baseParams)
    }

    // Keep the decoded file available for ordinary Next even when the user
    // tweaks an effect. Only the lightweight incoming DSP has to be replaced.
    private suspend fun offerTransition(previous: File, next: LibraryTrack, audio: AudioSource) {
        snapshotFlow { joinOptions() }.collectLatest { options ->
            options ?: return@collectLatest
            val plan = TransitionPlan.create(options.config, audio.frames, options.choice, options.seconds, options.nextParams)
                ?: return@collectLatest
            while (true) {
                val wait = plan.waitMillis(playerPosition())
                if (wait <= 350L) break
                delay(wait - 325L)
            }
            player.prepareTransition(previous, audio.pcm, plan) { accept ->
                while (true) {
                    val wait = plan.waitMillis(playerPosition())
                    if (wait == 0L) break
                    delay(wait)
                }
                val outgoing = source ?: return@prepareTransition
                val committed = nextAudio.commit(next, audio) {
                    source === outgoing && upcoming() == (previous to next) && joinOptions() == options &&
                        sleepTimer.allowAutoplay(sleepTimer.stops) && plan.waitMillis(playerPosition()) == 0L && accept()
                }
                if (committed) {
                    // Same foreground service, audio focus and output stream.
                    beats.stop()
                    installTrack(audio, next, next.uri, linked = false)
                    music.listened(next.uri)
                    preferences.edit().putString("current_track_uri", next.uri).apply()
                    status = appText(R.string.ui_audio_ready_to_edit)
                    loadArtwork(audio)
                    playbackService?.scheduleUpdate()
                    saveSession()
                    viewModelScope.launch(Dispatchers.IO) { outgoing.delete() }
                }
            }
        }
    }

    // Queue edits and stopping playback invalidate a speculative decode.
    // The pair is stable across progress ticks and real-time effect edits.
    init {
        viewModelScope.launch {
            snapshotFlow { upcoming() }.collectLatest { plan ->
                plan ?: return@collectLatest
                while (playing && plan.first == source?.pcm) {
                    val wait = NextTrackPolicy.waitMillis(
                        if (bypass) neutral else params, start, playerPosition(), end
                    )
                    if (wait == 0L) {
                        nextAudio.prepare(plan.second) { audio ->
                            coroutineScope {
                                launch { trackTempo.prepare(audio) }
                                offerTransition(plan.first, plan.second, audio)
                            }
                        }
                        break
                    }
                    delay(wait)
                }
            }
        }
    }

    private fun pruneCoverImages() {
        viewModelScope.launch {
            snapshotFlow { projects.ready && !projects.busy }.first { it }
            val index = projects.index
            if (index.broken != 0) return@launch
            val keep = index.projects.mapNotNullTo(mutableSetOf()) { it.session.tags?.coverKey }
            exportTags?.coverKey?.let { keep += it }
            withContext(Dispatchers.IO) { runCatching { coverImages.clean(keep) } }
        }
    }

    fun restoreSession() {
        if (restoring || source != null) return

        restorePersistentSettings()
        restoring = true

        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    files.clearOldFiles(starting = true)
                    sessionStore.read()
                }

                if (saved == null) return@launch

                status = appText(R.string.ui_restoring_project)

                val audio = withContext(Dispatchers.IO) { sessionStore.restoreAudio(saved) }

                val restoredStems = runCatching { separation.restore(audio, saved) }
                stemWaves = restoredStems.getOrDefault(emptyMap())
                val opened = if (restoredStems.isSuccess) saved
                    else saved.copy(stems = null, notes = ClipNotes(saved.notes.cues))
                installEdits(audio, opened)
                if (saved.projectId == null && saved.stemKeys().isEmpty()) restorePersistentSettings()
                loadArtwork(audio)
                playing = false
                status = if (restoredStems.isSuccess) appText(R.string.ui_last_project_restored)
                    else localText("Не удалось восстановить стемы. Открыт оригинал.",
                        "Couldn’t restore the stems. Opened the original.", "Не вдалося відновити стеми. Відкрито оригінал.")
            } catch (error: Exception) {
                sessionStore.clear()
                status = appText(R.string.ui_couldnt_restore_project, error.message)
            } finally {
                restoring = false
                pruneCoverImages()
            }
        }
    }
}

private fun Throwable.isStorageFull(): Boolean = message.orEmpty().let { reason ->
    listOf("места", "недостаточно", "місця", "ENOSPC", "enough space", "no space", "insufficient space",
        "enough storage").any { reason.contains(it, ignoreCase = true) }
}
