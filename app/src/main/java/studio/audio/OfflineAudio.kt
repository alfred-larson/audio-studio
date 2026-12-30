package studio.audio

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.File

internal class SavingTrack(val track: LibraryTrack) {
    var progress by mutableFloatStateOf(0f)
    var knownSize by mutableStateOf(false)
    var phase by mutableStateOf(appText(R.string.ui_preparing))
}

internal class FailedSave(val track: LibraryTrack, val reason: String)

private sealed interface OfflineOperation {
    class Save(val track: LibraryTrack, val ordinal: Long) : OfflineOperation
    class Remove(val key: String) : OfflineOperation
}

/** All writes, including cancelled saves and manual removals, run in order.
 * The queue is only populated from explicit actions in the music library. */
internal class OfflineAudio(
    context: Context,
    scope: CoroutineScope,
    private val links: LinkVault,
    private val audio: AudioFiles,
    private val current: suspend (LibraryTrack) -> File?
) {
    private val app = context.applicationContext
    private var ordinal = 0L
    private val store = OfflineFiles(File(context.noBackupFilesDir, "offline-audio"))
    private val network = StreamInput(context)
    private val changes = Channel<OfflineOperation>(Channel.UNLIMITED)
    private val available = mutableStateMapOf<String, Long>()
    private val pending = mutableStateMapOf<String, OfflineOperation.Save>()
    private val rejected = mutableStateMapOf<String, FailedSave>()
    private val removing = mutableStateMapOf<String, Unit>()
    private val initialized = CompletableDeferred<Unit>()
    private var worker: Job? = null
    var reveal by mutableStateOf(false)
    var opened by mutableStateOf(false)
    var foregroundLimited by mutableStateOf(false)
        private set
    var active by mutableStateOf<SavingTrack?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var failed by mutableStateOf<LibraryTrack?>(null)
        private set
    var ready by mutableStateOf(false)
        private set

    val totalBytes get() = available.values.sum()
    /** Immutable snapshot shared with the mix worker. */
    val offlineKeys get() = available.toMap().keys
    val count get() = available.size
    val hasContent get() = count > 0 || inQueue > 0 || rejected.isNotEmpty()
    val failureCount get() = rejected.size
    val failures get() = rejected.values.toList()
    val summary get() = when {
        inQueue > 0 -> appText(R.string.ui_queued, inQueue)
        failureCount > 0 -> appText(R.string.ui_not_saved, failureCount)
        else -> trackCountText(count)
    }
    val inQueue get() = pending.size
    val queued get() = pending.values.sortedBy { it.ordinal }.map { it.track }

    init {
        scope.launch {
            val entries = withContext(Dispatchers.IO) {
                try { store.scan() } catch (_: SecurityException) { emptyMap() }
            }
            available.putAll(entries)
            ready = true
            initialized.complete(Unit)
            for (event in changes) {
                when (event) {
                    is OfflineOperation.Remove -> {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { store.remove(event.key) }.getOrDefault(false)
                        }
                        if (ok) available.remove(event.key)
                        else message = appText(R.string.ui_couldnt_remove_the_copy)
                        removing.remove(event.key)
                    }
                    is OfflineOperation.Save -> {
                        val track = event.track
                        if (pending[track.uri] !== event) continue
                        if (saved(track)) {
                            pending.remove(track.uri)
                            continue
                        }
                        val status = SavingTrack(track)
                        active = status
                        val job = launch {
                            try {
                                val original = current(track)
                                val length = save(status, original)
                                available[track.cacheKey] = length
                                rejected.remove(track.uri)
                            } catch (e: Exception) {
                                ensureActive()
                                failed = track
                                val reason = when (e) {
                                    is IllegalArgumentException, is IllegalStateException ->
                                        e.message?.takeIf { it.length <= 135 && "://" !in it && it.any { c -> c in 'А'..'я' } }
                                    else -> null
                                } ?: appText(R.string.ui_couldnt_save_audio_offline)
                                rejected[track.uri] = FailedSave(track, reason)
                                message = reason
                            }
                        }
                        worker = job
                        job.join()
                        // Handle cancellation in the small window between atomic
                        // rename on IO and delivery of its result to the UI.
                        if (job.isCancelled && !saved(track)) {
                            withContext(Dispatchers.IO) { runCatching { store.remove(track.cacheKey) } }
                        }
                        if (pending[track.uri] === event) pending.remove(track.uri)
                        active = null
                        worker = null
                        if (!job.isCancelled && pending.isEmpty() && failed == null) message = appText(R.string.ui_available_offline)
                    }
                }
            }
        }
    }

    private suspend fun save(status: SavingTrack, original: File?): Long = withContext(Dispatchers.IO) {
        val track = status.track
        store.save(track.cacheKey, original) { target ->
            val remote = links.resolve(track)
            network.read(remote.uri, track.name, remote.privateSource, remote.authorization) { _, stream, size, _ ->
                var last = 0L
                store.receive(target, stream, size) { received, total ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - last >= 200L || received == total) {
                        last = now
                        withContext(Dispatchers.Main.immediate) {
                            status.phase = appText(R.string.ui_saving)
                            status.knownSize = total > 0
                            if (total > 0) status.progress = received.toFloat() / total
                        }
                    }
                }
            }
            withContext(Dispatchers.Main.immediate) { status.phase = appText(R.string.ui_checking_audio) }
            audio.verifyOffline(target)
        }
    }

    /** Do not resolve a private URL or contact a service for a pinned track. */
    suspend fun local(track: LibraryTrack): Uri? {
        if (!track.remote) return null
        initialized.await()
        val key = track.cacheKey
        val length = available[key] ?: return null
        val file = withContext(Dispatchers.IO) { store.find(key, length) }
        if (file == null) {
            available.remove(key)
            return null
        }
        return Uri.fromFile(file)
    }

    fun bytes(track: LibraryTrack) = available[track.cacheKey] ?: 0L
    fun saved(track: LibraryTrack) = track.remote && available.isNotEmpty() && track.cacheKey in available
    fun queued(track: LibraryTrack) = track.uri in pending
    fun busy(track: LibraryTrack) = removing.isNotEmpty() && track.cacheKey in removing
    fun dismiss() {
        failed = null
        message = null
    }

    fun add(tracks: List<LibraryTrack>) {
        dismiss()
        val idle = pending.isEmpty()
        for (track in tracks) {
            if (!track.remote || saved(track) || queued(track) || busy(track)) continue
            rejected.remove(track.uri)
            val request = OfflineOperation.Save(track, ordinal++)
            pending[track.uri] = request
            changes.trySend(request)
        }
        if (idle && pending.isNotEmpty()) foregroundLimited = !OfflineService.begin(app)
    }

    fun foregroundUnavailable() {
        foregroundLimited = true
    }

    fun timedOut() {
        cancelAll()
        dismiss()
        message = appText(R.string.ui_background_download_timed_out_completed_copies_are)
    }

    fun clearFailure(id: String) {
        rejected.remove(id)
        if (failed?.uri == id) dismiss()
    }

    fun retryFailed() = add(failures.map { it.track })

    fun cancel(id: String) {
        if (pending.remove(id) != null && active?.track?.uri == id) worker?.cancel()
    }

    fun cancelAll() {
        pending.clear()
        worker?.cancel()
    }

    fun remove(id: String) {
        cancel(id)
        clearFailure(id)
        removeKey(offlineKey(id))
    }

    private fun removeKey(key: String) {
        if (removing.put(key, Unit) == null) changes.trySend(OfflineOperation.Remove(key))
    }

    fun clear() {
        cancelAll()
        rejected.clear()
        dismiss()
        available.keys.toList().forEach(::removeKey)
    }
}
