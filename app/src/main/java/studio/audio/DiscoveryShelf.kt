package studio.audio

import android.net.ConnectivityManager
import androidx.compose.runtime.*
import kotlinx.coroutines.*

internal val SearchSite.mixTitle get() = if (this == SearchSite.YOUTUBE) "YouTube Music" else label

internal class DiscoveryFeed(val site: SearchSite, val cache: DiscoveryCache) {
    val state get() = cache.state
    var excluded by mutableStateOf(emptySet<String>())
    var generating by mutableStateOf(false)
    var retrying by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    var needsMusic by mutableStateOf(false)
    val message get() = if (cache.saveFailed) appText(R.string.ui_couldnt_save_this_mix_on_the_device) else notice
    val picks by derivedStateOf {
        state.picks.filterNot { state.hidden(it.song) || it.song.id in excluded }
    }

    suspend fun reconcile(local: List<TasteSeed>) {
        val snapshot = state
        val hidden = if (snapshot.picks.isEmpty()) emptySet() else withContext(Dispatchers.Default) {
            val input = recoverArtists(local, snapshot.radios)
            val profile = TasteProfile(input, TasteState())
            val available = (input.map { it.song.key } + snapshot.positive.map { it.key }).toSet()
            snapshot.picks.filter { profile.owns(it.song) || it.reason.key !in available }
                .map { it.song.id }.toSet()
        }
        if (snapshot.picks === state.picks) excluded = hidden
    }

    fun showResult(result: DiscoveryResult, connected: Boolean) {
        if (result.picks.isNotEmpty()) excluded = emptySet()
        needsMusic = result.eligible == 0
        notice = when {
            needsMusic -> null
            result.picks.isNotEmpty() -> if (result.added == 0 && (result.limited || !connected || result.errors > 0))
                appText(R.string.ui_mix_from_saved_recommendations) else null
            !connected -> appText(R.string.ui_youre_offline_new_recommendations_are_unavailable)
            result.limited -> appText(R.string.ui_mix_limited, site.mixTitle)
            result.errors > 0 -> appText(R.string.ui_mix_unavailable, site.mixTitle)
            result.state.radios.isEmpty() -> appText(R.string.ui_no_exact_matches_check_the_titles_and)
            else -> appText(R.string.ui_no_new_tracks_yet_tap_the_heart)
        }
    }
}

/** One local snapshot per refresh. Each provider has separate ratings, results and backoff. */
internal class DiscoveryShelf(
    private val app: StudioApplication,
    private val scope: CoroutineScope,
    private val library: LibraryShelf,
    private val device: DeviceBrowser,
    private val network: NetworkSearch
) {
    private val tasks = app.discoveryTasks
    private val all = SearchSite.entries.associateWith { DiscoveryFeed(it, tasks.cache(it)) }
    val sections by derivedStateOf { all.values.filter { it.site in network.sites } }
    val count get() = sections.sumOf { it.picks.size }
    val generating get() = sections.any { it.generating }
    val background get() = tasks.enabled
    private var operation: Job? = null
    private var opened = false
    var loading by mutableStateOf(false)
        private set
    var undo by mutableStateOf<TasteSong?>(null)
        private set
    private var undoLiked = false

    private suspend fun songs(): List<TasteSeed> {
        library.awaitReady()
        val onDevice = device.forSearch()
        val snapshot = library.book
        val history = library.recent
        return withContext(Dispatchers.Default) {
            discoveryLibrary(snapshot, history, onDevice?.music.orEmpty()) { ensureActive() }
        }
    }

    fun enter() {
        if (opened || sections.isEmpty()) return
        opened = true
        loading = true
        val current = sections
        operation = scope.launch {
            try {
                for (feed in current) {
                    val state = feed.cache.load()
                    ensureActive()
                    if (state.preparedAt > 0) feed.cache.publish(state.opened(), scope)
                }
                // A large MediaStore scan must not hold back a prepared page.
                // Reconcile recent additions and removals after showing the cache.
                loading = false
                if (current.any { it.state.picks.isNotEmpty() }) {
                    val local = songs()
                    for (feed in current) feed.reconcile(local)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                current.forEach { it.notice = appText(R.string.ui_couldnt_read_your_library) }
            } finally {
                if (isActive || operation === coroutineContext.job) loading = false
            }
        }
    }

    fun leave() {
        opened = false
        stop()
        for (feed in all.values) {
            feed.needsMusic = false
            feed.notice = null
        }
    }

    fun stop() {
        operation?.cancel()
        operation = null
        all.values.forEach {
            it.generating = false
            it.retrying = false
        }
        loading = false
        undo = null
    }

    fun authorized(site: SearchSite) = tasks.authorized(site)

    fun findMusic(only: SearchSite?) {
        if (!opened || generating || loading) return
        tasks.allow(sections.map { it.site }.filter { only == null || it == only }.toSet())
        refresh(only)
    }

    fun refresh(only: SearchSite?) {
        val current = sections.filter { authorized(it.site) && (only == null || it.site == only) }
        if (!opened || current.isEmpty() || generating || loading) return
        operation?.cancel()
        undo = null
        for (feed in current) {
            feed.generating = true
            feed.retrying = false
            feed.needsMusic = false
            feed.notice = null
        }
        operation = scope.launch {
            try {
                val local = songs()
                ensureActive()
                val connected = app.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
                for (feed in current) launch feedJob@{
                    try {
                        if (!opened || feed.site !in network.sites) return@feedJob
                        val snapshot = feed.state
                        val result = buildDiscovery(feed.site, local, snapshot, app.catalogAudio, connected, tasks.peers(feed.site)) {
                            withContext(Dispatchers.Main.immediate) { feed.retrying = true }
                        }
                        ensureActive()
                        if (!opened || feed.site !in network.sites || snapshot !== feed.state) return@feedJob
                        feed.cache.publish(result.state, scope)
                        feed.showResult(result, connected)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        feed.notice = appText(R.string.ui_mix_unavailable, feed.site.mixTitle)
                    } finally {
                        if (isActive) {
                            feed.generating = false
                            feed.retrying = false
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                current.forEach {
                    it.generating = false
                    it.notice = appText(R.string.ui_couldnt_read_your_library)
                }
            }
        }
    }

    private fun feed(song: TasteSong) = all.getValue(song.listing?.site ?: SearchSite.YOUTUBE)

    fun like(song: TasteSong) {
        val feed = feed(song)
        if (loading || feed.generating) return
        feed.cache.publish(feed.state.vote(song, if (feed.state.liked(song)) 0 else 1), scope)
    }

    fun hide(song: TasteSong, alreadyKnown: Boolean) {
        val feed = feed(song)
        if (loading || feed.generating) return
        undo = song
        undoLiked = feed.state.liked(song)
        feed.cache.publish(feed.state.vote(song, if (alreadyKnown) ALREADY_KNOWN else -1), scope)
    }

    fun restore() {
        val song = undo ?: return
        undo = null
        val feed = feed(song)
        feed.cache.publish(feed.state.vote(song, if (undoLiked) 1 else 0), scope)
    }

    fun dismissUndo() { undo = null }

    fun clear() {
        stop()
        tasks.retain(emptySet())
        for (feed in all.values) {
            feed.needsMusic = false
            feed.notice = null
            feed.excluded = emptySet()
            feed.cache.publish(TasteState(), scope)
        }
    }
}
