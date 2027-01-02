package studio.audio

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import studio.audio.stems.*
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/** Local-only diagnostic trail. The caller supplies only stage names,
 * durations, counts and fixed error categories. Never store remote IDs,
 * addresses, filenames, tags, exception messages or waveform data. */
internal class StemLog(private val file: File, scope: CoroutineScope) {
    private val lines = Channel<String>(256)
    private val limit = 240

    init {
        scope.launch(Dispatchers.IO) {
            val latest = ArrayDeque<String>()
            runCatching {
                if (file.isFile && file.length() < 128 * 1024) {
                    val saved = file.readLines().takeLast(limit)
                    latest.addAll(saved)
                }
            }
            for (entry in lines) {
                Log.i("StudioStems", entry)
                if (latest.size >= limit) latest.removeFirst()
                latest.addLast(entry)
                runCatching {
                    if (file.length() > 64 * 1024) file.writeAtomic(latest.joinToString("\n", postfix = "\n"))
                    else file.appendText("$entry\n")
                }
            }
        }
    }

    fun append(message: String) { lines.trySend("${Instant.now()} $message") }
}

internal class StemController(
    private val app: Application, private val scope: CoroutineScope, files: AudioFiles
) {
    private val connectivity get() = app.getSystemService(ConnectivityManager::class.java)
    private fun offline() = runCatching { connectivity.activeNetwork == null }.getOrDefault(false)
    private val bank = StemBank(files, ::offline)
    private val preferences = app.getSharedPreferences("stem-timing", 0)
    val log = StemLog(File(app.noBackupFilesDir, "stem-events.log"), scope)
    private var job: Job? = null
    var task by mutableStateOf<SplitTask?>(null)
        private set
    var elapsed by mutableIntStateOf(0)
        private set
    var issue by mutableStateOf<SplitFailure?>(null)
        private set

    fun directory(key: String): File = bank.packs.decoded(key)
    fun estimate(audio: AudioSource) = splitEstimate(audio.frames, preferences.getFloat("ratio", .94f).toDouble())
    suspend fun inspect(audio: AudioSource): SplitAction {
        val invalid = issue?.let { it.source == audio.pcm && it.issue == SplitIssue.RESULT } == true
        return try {
            bank.inspect(audio, skipCache = invalid)
        } catch (_: IOException) {
            SplitAction.UPLOAD
        }
    }

    // Listen only while a network task is alive. An active network can still
    // be slow or unreachable, so byte and heartbeat timers run independently.
    private fun watchConnection(start: Long, journal: Journal): ConnectivityManager.NetworkCallback? {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = changed(false)
            override fun onLost(network: Network) = changed(offline())
            private fun changed(lost: Boolean) {
                scope.launch {
                    val current = task ?: return@launch
                    if (current.started == start && current.offline != lost) {
                        journal(if (lost) "network lost" else "network available")
                        task = current.copy(offline = lost)
                    }
                }
            }
        }
        return runCatching { connectivity.registerDefaultNetworkCallback(callback); callback }.getOrNull()
    }

    suspend fun restore(audio: AudioSource, saved: SavedSession): Map<String, List<FloatArray>> {
        if (saved.stemKeys().isEmpty()) return emptyMap()
        try {
            val result = bank.restore(audio, saved)
            log.append("restore packs=${result.size} frames=${audio.frames}")
            return result
        } catch (e: Exception) {
            log.append("restore failed ${errorCode(e)}")
            throw e
        }
    }

    fun start(
        audio: AudioSource, action: SplitAction, keep: Set<String>?, active: Set<String>,
        attach: (PreparedStems) -> Boolean
    ) {
        if (task != null) return
        issue = null
        elapsed = 0
        val start = SystemClock.elapsedRealtime()
        val predicted = if (action == SplitAction.UPLOAD) estimate(audio) else 0
        val initial = SplitTask(audio.pcm, start, predicted)
        task = initial
        if (action != SplitAction.OPEN && !StemService.begin(app)) foregroundUnavailable()
        val journal: Journal = { message -> log.append("+${SystemClock.elapsedRealtime() - start}ms $message") }
        journal("start htdemucs 4ch frames=${audio.frames} estimate=${predicted}s action=$action")
        val latest = AtomicReference(initial.progress)
        val update: Progress = { next ->
            val before = latest.getAndSet(next)
            if (before.step != next.step || before.count != next.count) journal("${next.step} ${next.count}")
            val at = ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
            scope.launch {
                val previous = task
                if (previous?.started == start && !previous.cancelling && latest.get() === next)
                    task = previous.copy(progress = next, signalAt = at)
            }
        }
        job = scope.launch {
            val watch = if (action != SplitAction.OPEN) watchConnection(start, journal) else null
            val ticker = launch {
                var stalled = false
                while (isActive) {
                    delay(1000)
                    elapsed = ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
                    val current = task ?: break
                    val quiet = current.warning(elapsed) != null
                    if (quiet != stalled) {
                        journal("${current.progress.step} stalled=$quiet bytes=${current.progress.bytes}")
                        stalled = quiet
                    }
                }
            }
            try {
                if (keep != null) bank.tidy(keep, active)
                val timeout = maxOf(900_000L, estimate(audio) * 4000L / SPLIT_MARGIN)
                val result = withTimeout(timeout) { bank.split(audio, action, update, journal) }
                ensureActive()
                val seconds = (SystemClock.elapsedRealtime() - start) / 1000.0
                if (!result.cached && action == SplitAction.UPLOAD && audio.frames >= 30 * 48000L) {
                    val measured = ((seconds - 8.0) * 48000.0 / audio.frames).coerceIn(.15, 6.0)
                    val average = preferences.getFloat("ratio", .94f) * .75 + measured * .25
                    preferences.edit().putFloat("ratio", average.toFloat()).apply()
                }
                update(SplitProgress(SplitStep.READY))
                if (attach(result)) journal("attached cached=${result.cached}")
                else journal("source changed, saved offline")
            } catch (e: Exception) {
                val at = latest.get()
                val problem = when {
                    e is TimeoutCancellationException -> SplitIssue.TIMEOUT
                    e is CancellationException -> SplitIssue.CANCELLED
                    e is StemTooLong -> SplitIssue.SIZE
                    e is StemSpaceLow || "ENOSPC" in e.message.orEmpty() -> SplitIssue.STORAGE
                    e is SpaceQuota -> SplitIssue.QUOTA
                    e is ExpiredJob || e is HttpFailure && e.status in listOf(404, 410) &&
                        at.step in setOf(SplitStep.SEPARATE, SplitStep.DOWNLOAD) -> SplitIssue.EXPIRED
                    e is HttpFailure || e is SpaceUnavailable -> SplitIssue.SERVICE
                    e is BadResult || e is MissingStems || e is org.json.JSONException ->
                        if (at.step in setOf(SplitStep.CHECK, SplitStep.UPLOAD, SplitStep.SUBMIT))
                            SplitIssue.SERVICE else SplitIssue.RESULT
                    e is NoConnection || at.network && offline() -> SplitIssue.OFFLINE
                    e is java.io.InterruptedIOException -> SplitIssue.TIMEOUT
                    at.network && e is IOException -> SplitIssue.NETWORK
                    else -> SplitIssue.LOCAL
                }
                journal("stop ${problem.name} ${errorCode(e)} at=${at.step} bytes=${at.bytes} count=${at.count}")
                issue = SplitFailure(audio.pcm, problem, at)
            } finally {
                ticker.cancel()
                if (watch != null) runCatching { connectivity.unregisterNetworkCallback(watch) }
                task = null
                job = null
            }
        }
    }

    fun foregroundUnavailable() {
        task = task?.copy(foreground = false)
        log.append("background service unavailable")
    }

    fun cancel() {
        task = task?.copy(cancelling = true)
        job?.cancel()
    }
}
