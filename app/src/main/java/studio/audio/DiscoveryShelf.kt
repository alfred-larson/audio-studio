package studio.audio

import android.content.Context
import android.net.ConnectivityManager
import android.util.AtomicFile
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.File

/**
 * One on-demand session per app. Only the music sheet can start a refresh.
 * Leaving the sheet cancels requests but the last complete page and votes survive.
 */
internal class DiscoveryShelf(
    private val app: Context,
    private val scope: CoroutineScope,
    private val library: LibraryShelf,
    private val device: DeviceBrowser,
    private val network: NetworkSearch
) {
    private val disk by lazy { AtomicFile(File(app.noBackupFilesDir, "discovery-v1.json")) }
    private val writes = Channel<TasteState>(Channel.CONFLATED)
    private var operation: Job? = null
    private var opened = false
    private var loaded = false
    var state by mutableStateOf(TasteState(), referentialEqualityPolicy())
        private set
    var loading by mutableStateOf(false)
        private set
    var generating by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var needsMusic by mutableStateOf(false)
        private set
    var undo by mutableStateOf<TasteSong?>(null)
        private set
    private var undoLiked = false
    private var excluded by mutableStateOf(emptySet<String>())

    init {
        scope.launch(Dispatchers.IO) {
            for (snapshot in writes) {
                try {
                    persist(snapshot)
                } catch (_: Exception) {
                    ensureActive()
                    withContext(Dispatchers.Main.immediate) {
                        if (snapshot === state) message = appText(R.string.ui_couldnt_save_this_mix_on_the_device)
                    }
                }
            }
        }
    }

    private fun persist(value: TasteState) {
        if (value == TasteState()) {
            disk.delete()
            return
        }
        var copy = value
        var bytes = encodeTaste(copy).toByteArray()
        while (bytes.size > DISCOVERY_MAX_BYTES && copy.radios.isNotEmpty()) {
            copy = copy.copy(radios = copy.radios.dropLast(5))
            bytes = encodeTaste(copy).toByteArray()
        }
        check(bytes.size <= DISCOVERY_MAX_BYTES)
        val out = disk.startWrite()
        try {
            out.write(bytes)
            disk.finishWrite(out)
        } catch (e: Exception) {
            disk.failWrite(out)
            throw e
        }
    }

    private suspend fun read(): TasteState = withContext(Dispatchers.IO) {
        try {
            disk.openRead().use {
                if (it.channel.size() > DISCOVERY_MAX_BYTES) TasteState()
                else decodeTaste(it.bufferedReader().readText())
            }
        } catch (_: Exception) {
            ensureActive()
            TasteState()
        }
    }

    private suspend fun songs(): List<TasteSeed> {
        library.awaitReady()
        val onDevice = device.forSearch()
        val snapshot = library.book
        val history = library.recent
        return withContext(Dispatchers.Default) {
            discoveryLibrary(snapshot, history, onDevice?.music.orEmpty()) { ensureActive() }
        }
    }

    private fun publish(next: TasteState) {
        state = next
        writes.trySend(next)
    }

    fun enter() {
        if (opened || !network.youtube) return
        opened = true
        loading = true
        operation = scope.launch {
            try {
                if (!loaded) {
                    state = read()
                    loaded = true
                }
                if (state.picks.isNotEmpty()) {
                    val snapshot = state
                    val local = songs()
                    excluded = withContext(Dispatchers.Default) {
                        val input = recoverArtists(local, snapshot.radios)
                        val profile = TasteProfile(input, TasteState())
                        val available = (input.map { it.song.key } + snapshot.positive.map { it.key }).toSet()
                        snapshot.picks.filter { profile.owns(it.song) || it.reason.key !in available }
                            .map { it.song.id }.toSet()
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = appText(R.string.ui_couldnt_read_your_library)
            } finally {
                if (operation === coroutineContext.job || isActive) loading = false
            }
        }
    }

    fun leave() {
        opened = false
        needsMusic = false
        stop()
        message = null
    }

    fun stop() {
        operation?.cancel()
        operation = null
        loading = false
        generating = false
        undo = null
    }

    val visiblePicks by derivedStateOf {
        state.picks.filterNot { state.hidden(it.song) || it.song.id in excluded }
    }

    fun refresh() {
        if (!opened || !network.youtube || generating || loading) return
        generating = true
        needsMusic = false
        message = null
        undo = null
        operation = scope.launch {
            try {
                val local = songs()
                ensureActive()
                if (!network.youtube || !opened) return@launch
                val snapshot = state
                val connected = app.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
                val result = withContext(Dispatchers.Default) {
                    val now = System.currentTimeMillis()
                    val api = lazy { YoutubeMusicMetadata() }
                    try {
                        discover(local, snapshot, now = now, loadLimit = if (connected) null else 0) {
                            api.value.radio(it, now)
                        }
                    } finally {
                        if (api.isInitialized()) api.value.close()
                    }
                }
                ensureActive()
                if (!network.youtube || !opened) return@launch
                if (result.picks.isNotEmpty()) excluded = emptySet()
                publish(result.state)
                needsMusic = result.eligible == 0
                message = when {
                    needsMusic -> null
                    result.picks.isNotEmpty() -> when {
                        result.added == 0 && (result.limited || !connected || result.errors > 0) ->
                            appText(R.string.ui_mix_from_saved_recommendations)
                        else -> null
                    }
                    !connected -> appText(R.string.ui_youre_offline_new_recommendations_are_unavailable)
                    result.limited -> appText(R.string.ui_youtube_music_temporarily_declined_these_requests_try)
                    result.errors > 0 -> appText(R.string.ui_youtube_music_didnt_respond_check_your_connection)
                    result.state.radios.isEmpty() -> appText(R.string.ui_no_exact_matches_check_the_titles_and)
                    else -> appText(R.string.ui_no_new_tracks_yet_tap_the_heart)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                message = appText(R.string.ui_couldnt_create_a_mix_try_again)
            } finally {
                if (operation === coroutineContext.job || isActive) generating = false
            }
        }
    }

    fun like(song: TasteSong) {
        if (generating || loading) return
        publish(state.vote(song, if (state.liked(song)) 0 else 1))
    }

    fun hide(song: TasteSong, alreadyKnown: Boolean) {
        if (generating || loading) return
        undo = song
        undoLiked = state.liked(song)
        publish(state.vote(song, if (alreadyKnown) ALREADY_KNOWN else -1))
    }

    fun restore() {
        val song = undo ?: return
        undo = null
        publish(state.vote(song, if (undoLiked) 1 else 0))
    }

    fun dismissUndo() { undo = null }

    fun clear() {
        stop()
        loaded = true
        needsMusic = false
        message = null
        excluded = emptySet()
        publish(TasteState())
    }
}
