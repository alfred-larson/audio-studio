package studio.audio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Test

class PreviewSessionTest {
    @Test fun anEarlyEndRequiresAnActualMissingTailAndAFullStream() {
        check(prematureAudioEnd(4_000L, 25_000L, false))
        check(!prematureAudioEnd(4_000L, 25_000L, true))
        check(!prematureAudioEnd(4_000L, Long.MIN_VALUE + 1, false))
        check(!prematureAudioEnd(9_000L, 11_000L, false))
        check(!prematureAudioEnd(176_500L, 180_000L, false))
        check(!prematureAudioEnd(11_000L, 11_000L, false))
    }
    private val one = YoutubeTrack("aaaaaaaaaa1", "First", "Group", 180, null)
    private val two = one.copy(id = "aaaaaaaaaa2", title = "Second")
    private val stream = OnlineStream("https://example.test/stream", emptyMap())

    private class Output : PreviewOutput {
        var starts = mutableListOf<Long>()
        override var positionMs = 0L
        var live = false
        var toggles = 0
        lateinit var emit: (PreviewPhase) -> Unit
        lateinit var failure: (Int?, Boolean) -> Unit
        override fun start(stream: OnlineStream, positionMs: Long, state: (PreviewPhase) -> Unit,
                           error: (code: Int?, network: Boolean) -> Unit) {
            check(!live)
            this.positionMs = positionMs
            live = true
            starts.add(positionMs)
            emit = state
            failure = error
        }
        override fun toggle() { toggles++ }
        override fun release() { live = false }
    }

    @Test fun rebufferNeverShowsTheEditorOrRestartsTheLoadingPanel() = runBlocking {
        val audio = Output()
        val session = PreviewSession(this, audio, { stream })
        session.listen(one)
        check(session.playing && session.preparing == one.key)
        yield()
        audio.emit(PreviewPhase.READY)
        repeat(5) {
            audio.emit(PreviewPhase.BUFFERING)
            check(session.track == one && session.playing && session.preparing == null)
            audio.emit(PreviewPhase.READY)
        }
        audio.emit(PreviewPhase.BUFFERING)
        session.listen(one)
        check(audio.toggles == 1)
        audio.emit(PreviewPhase.PAUSED)
        check(!session.playing && session.track == one)
        audio.emit(PreviewPhase.ENDED)
        check(!session.playing)
        check(audio.starts == listOf(0L))
        session.stop()
    }

    @Test fun networkRecoveryUsesTheCursorAndIgnoresReleasedPlayers() = runBlocking {
        val audio = Output()
        val session = PreviewSession(this, audio, { stream }, retryMs = 0L)
        session.listen(one)
        yield()
        audio.emit(PreviewPhase.READY)
        val old = audio.emit
        val oldError = audio.failure
        audio.positionMs = 32_500
        audio.failure(403, true)
        old(PreviewPhase.PAUSED)
        check(session.playing && session.recovering && session.preparing == null)
        yield()
        oldError(401, true)
        audio.emit(PreviewPhase.READY)
        check(session.playing && session.track == one && !session.recovering)
        check(audio.starts == listOf(0L, 32_500L))
        audio.failure(null, true)
        yield()
        check(!session.playing && !audio.live && session.failure?.first == one)
        check(audio.starts.size == 2)
    }

    @Test fun denialRateLimitAndDecoderFailuresAreFinal() = runBlocking {
        for (code in listOf(401, 404, 429, null)) {
            val audio = Output()
            val session = PreviewSession(this, audio, { stream }, retryMs = 0L)
            session.listen(one)
            yield()
            audio.failure(code, false)
            yield()
            check(audio.starts.size == 1 && session.failure?.first == one && !audio.live)
        }
    }

    @Test fun switchingAndStoppingCancelResolutionAndRecovery() = runBlocking {
        val audio = Output()
        val cancelled = CompletableDeferred<Unit>()
        val session = PreviewSession(this, audio, {
            if (it == one) try { awaitCancellation() } finally { cancelled.complete(Unit) }
            stream
        })
        session.listen(one)
        yield()
        session.listen(two)
        withTimeout(1_000) { cancelled.await() }
        yield()
        check(audio.starts.size == 1 && session.track == two)
        audio.failure(503, true)
        session.stop()
        audio.emit(PreviewPhase.READY)
        yield()
        check(audio.starts.size == 1 && !audio.live && !session.playing && session.failure == null)
    }

    @Test fun stalledStreamGetsOneBoundedRetryAndNoRetryAfterPause() = runBlocking {
        val audio = Output()
        val session = PreviewSession(this, audio, { stream }, stallMs = 60L, retryMs = 0L)
        session.listen(one)
        withTimeout(2_000) { while (session.failure == null) delay(10) }
        check(audio.starts.size == 2 && !audio.live)
        session.listen(two)
        yield()
        audio.emit(PreviewPhase.PAUSED)
        delay(110)
        check(session.track == two && audio.starts.size == 3)
        audio.failure(503, true)
        check(!session.playing && session.failure?.first == two)
    }
}
