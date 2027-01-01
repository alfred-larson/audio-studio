package studio.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class PreviewPhase { IDLE, RESOLVING, BUFFERING, READY, PAUSED, ENDED }

// Use the decoded media timeline, never the catalogue duration. Several
// formats round their last timestamp, and a preview can be intentionally short.
internal fun prematureAudioEnd(positionMs: Long, durationMs: Long, excerpt: Boolean) =
    !excerpt && positionMs >= 0 && durationMs > 0 &&
        durationMs - positionMs > maxOf(3_000L, durationMs / 50)

internal interface PreviewOutput {
    val positionMs: Long
    fun start(stream: OnlineStream, positionMs: Long, state: (PreviewPhase) -> Unit,
              error: (code: Int?, network: Boolean) -> Unit)
    fun toggle()
    fun release()
}

/** One owner for link resolution, the decoder and recovery. All callbacks run on Main.
 * A buffering player still owns the transport, even when it emits no audio. */
internal class PreviewSession(
    private val scope: CoroutineScope,
    private val output: PreviewOutput,
    private val resolve: suspend (OnlineTrack) -> OnlineStream,
    private val stallMs: Long = 25_000L,
    private val retryMs: Long = 650L
) {
    var track by mutableStateOf<OnlineTrack?>(null)
        private set
    var phase by mutableStateOf(PreviewPhase.IDLE)
        private set
    var failure by mutableStateOf<Pair<OnlineTrack, String>?>(null)
        private set
    var excerpt by mutableStateOf(false)
        private set
    var recovering by mutableStateOf(false)
        private set
    private var prepared by mutableStateOf(false)
    private var attempt = 0
    private var request: Job? = null
    private var watchdog: Job? = null
    private var resumeMs = 0L
    private var retries = 0

    val playing get() = phase == PreviewPhase.READY || phase == PreviewPhase.BUFFERING || phase == PreviewPhase.RESOLVING
    val preparing get() = if (!prepared && playing) track?.key else null

    fun listen(item: OnlineTrack) {
        if (item.key == track?.key) {
            if (phase == PreviewPhase.RESOLVING) stop() else output.toggle()
            return
        }
        stop()
        track = item
        resolveAt(item)
    }

    private fun release() {
        attempt++
        request?.cancel()
        request = null
        watchdog?.cancel()
        watchdog = null
        output.release()
    }

    fun stop() {
        release()
        track = null
        phase = PreviewPhase.IDLE
        failure = null
        prepared = false
        excerpt = false
        recovering = false
        retries = 0
        resumeMs = 0L
    }

    private fun fail(item: OnlineTrack, detail: String) {
        stop()
        failure = item to detail
    }

    private fun resolveAt(item: OnlineTrack) {
        val token = attempt
        phase = PreviewPhase.RESOLVING
        request = scope.launch {
            try {
                if (recovering) delay(retryMs)
                val stream = resolve(item)
                ensureActive()
                if (attempt != token) return@launch
                excerpt = stream.excerpt
                update(item, PreviewPhase.BUFFERING)
                output.start(stream, resumeMs, { next ->
                    if (attempt == token) update(item, next)
                }, { code, network ->
                    if (attempt == token) {
                        val detail = code?.let { "Media response code: $it" } ?: if (network) "timeout" else ""
                        val transient = if (code == null) network else code == 403 || code == 410 || retryableStatus(code)
                        if (transient && playing) recover(item, detail) else fail(item, detail)
                    }
                })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (attempt == token) fail(item, error.message.orEmpty())
            }
        }
    }

    private fun update(item: OnlineTrack, next: PreviewPhase) {
        if (next == phase) return
        watchdog?.cancel()
        watchdog = null
        phase = next
        if (next == PreviewPhase.BUFFERING) {
            val token = attempt
            watchdog = scope.launch {
                delay(stallMs)
                if (attempt == token && phase == PreviewPhase.BUFFERING) recover(item, "timeout")
            }
        } else if (next == PreviewPhase.READY) {
            prepared = true
            recovering = false
        } else if (next == PreviewPhase.ENDED) {
            resumeMs = 0L
            retries = 0
        }
    }

    private fun recover(item: OnlineTrack, detail: String) {
        val position = maxOf(resumeMs, output.positionMs)
        // Renew a temporary media link once. A second recovery requires real
        // playback progress, so a failed start or a dead connection cannot loop.
        if (retries >= 2 || retries > 0 && position - resumeMs < 30_000L) {
            fail(item, detail)
            return
        }
        resumeMs = position
        retries++
        release()
        recovering = true
        resolveAt(item)
    }
}
