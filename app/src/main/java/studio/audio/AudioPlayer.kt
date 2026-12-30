package studio.audio

import android.os.Handler
import android.os.Looper
import android.os.Process

import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class AudioPlayer(
    private val onEnded: (String?) -> Unit
) : AutoCloseable {

    private val executor =
        ThreadPoolExecutor(0, 1, 1L, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
            Thread(task, "AudioStudio-DSP")
        }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val chain = PlaybackChain { handle -> executor.execute { NativeAudio.close(handle) } }

    val position get() = chain.current?.position ?: 0L
    val running get() = chain.running

    @Volatile
    internal var transitions = 0
        private set

    @Volatile
    var peak = 0f
        private set

    @Volatile
    var rms = 0f
        private set

    @Volatile
    var underruns = 0
        private set

    @Volatile
    var buffering = false
        private set

    // Independent of the render chain and Android's system volume.
    @Volatile
    internal var sleepLevel = 1f

    fun update(next: EngineConfig) {
        chain.current?.config?.set(next)
    }

    fun seek(frame: Long) {
        val file = chain.current ?: return
        file.seek.set(frame)
        file.position = frame
    }

    /** Allocate the incoming DSP off the audio thread. The UI controller
     * rechecks the queue, playback and file stamp before committing. A cancelled
     * coroutine always releases an unclaimed mapping, even during setup. */
    internal suspend fun prepareTransition(
        previous: File, pcm: File, plan: TransitionPlan,
        ready: suspend (commit: () -> Boolean) -> Unit
    ) {
        val before = chain.current?.takeIf { it.pcm == previous && running } ?: return
        val next = PlayingFile(pcm, plan.next, 0L, plan.overlap)
        var handle = 0L
        try {
            withContext(Dispatchers.IO) {
                handle = NativeAudio.open(pcm.absolutePath)
                check(handle != 0L)
                plan.next.applyTo(handle, immediate = true)
                NativeAudio.seek(handle, 0L)
            }
            ready {
                chain.advance(before, next, handle).also { if (it) handle = 0L }
            }
        } finally {
            if (handle != 0L) withContext(NonCancellable + Dispatchers.IO) { NativeAudio.close(handle) }
        }
    }

    fun play(pcm: File, initial: EngineConfig, from: Long) {
        val first = PlayingFile(pcm, initial, from)
        val id = chain.begin(first)
        buffering = false
        peak = 0f
        underruns = 0
        transitions = 0

        executor.execute {
            if (!chain.valid(id)) return@execute
            var active = first

            var handle = 0L
            var failure: String? = null
            var completed = false

            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)

                handle = NativeAudio.open(pcm.absolutePath)

                check(handle != 0L) { appText(R.string.ui_couldnt_start_audio_processing) }

                initial.applyTo(handle, immediate = true)
                NativeAudio.seek(handle, from)

                check(NativeAudio.openOutput(handle)) {
                    appText(R.string.ui_couldnt_open_the_oboe_audio_stream)
                }

                var lastConfig = initial
                var lastReport = System.nanoTime()
                var lastSeek = 0L
                var reconnects = 0
                var lastLevel = 1f

                while (chain.valid(id)) {
                    val file = chain.current ?: break
                    if (file !== active) {
                        val prepared = chain.claim(id, file)
                        if (prepared == 0L) break
                        val prior = handle
                        handle = prepared
                        active = file
                        lastConfig = file.initial
                        lastSeek = 0L
                        reconnects = 0
                        if (NativeAudio.follow(prior, prepared, file.overlap)) {
                            transitions++
                        } else {
                            NativeAudio.close(prior)
                            lastLevel = 1f
                            check(NativeAudio.openOutput(prepared)) { appText(R.string.ui_couldnt_open_the_oboe_audio_stream) }
                        }
                    }
                    val seekRequest = active.seek
                    val nextConfig = active.config.get()

                    if (nextConfig !== lastConfig) {
                        // Extending the buffered prefix is not a seek. Keep the
                        // existing PCM queue and effect tails intact.
                        val cropChanged = nextConfig.start != lastConfig.start ||
                            (nextConfig.end != lastConfig.end &&
                                !(lastConfig.growing && nextConfig.end > lastConfig.end))

                        nextConfig.applyTo(handle, immediate = false)
                        lastConfig = nextConfig

                        if (cropChanged) {
                            val current = active.position.coerceIn(
                                nextConfig.start,
                                nextConfig.end - 1
                            )
                            seekRequest.compareAndSet(-1L, current)
                        }
                    }

                    val now = System.nanoTime()

                    if (seekRequest.get() >= 0 && now - lastSeek >= 25_000_000L) {
                        val target = seekRequest.getAndSet(-1L)

                        if (target >= 0) {
                            NativeAudio.seek(handle, target)
                            active.position = target
                            lastSeek = now
                        }
                    }

                    val level = sleepLevel
                    if (level != lastLevel) {
                        NativeAudio.outputLevel(handle, level)
                        lastLevel = level
                    }
                    val pump = NativeAudio.pump(handle)
                    if (!chain.valid(id)) break
                    buffering = pump == 3
                    when (pump) {
                        -1 -> {
                            if (++reconnects > 2) error(appText(R.string.ui_audio_device_disconnected))

                            val resume = active.position

                            NativeAudio.close(handle)
                            handle = 0L
                            Thread.sleep(150)

                            if (!chain.valid(id)) break

                            handle = NativeAudio.open(active.pcm.absolutePath)
                            check(handle != 0L) { appText(R.string.ui_couldnt_start_audio_processing) }
                            lastLevel = 1f
                            lastConfig.applyTo(handle, immediate = true)
                            NativeAudio.seek(handle, resume)

                            check(NativeAudio.openOutput(handle)) {
                                appText(R.string.ui_couldnt_reconnect)
                            }
                        }

                        0 -> {
                            if (!chain.drained(id, active)) continue
                            active.position = lastConfig.end
                            completed = true
                            break
                        }

                        2 -> Thread.sleep(6)
                        3 -> Thread.sleep(15)
                    }

                    if (now - lastReport >= 5_000_000L) {
                        if (chain.valid(id)) {
                            if (seekRequest.get() < 0) {
                                active.position = NativeAudio.playedPosition(handle)
                                    .coerceIn(lastConfig.start, lastConfig.end)
                            }

                            peak = NativeAudio.outputPeak(handle)
                            rms = NativeAudio.outputRms(handle)
                            underruns = NativeAudio.underruns(handle)
                        }

                        lastReport = now
                    }
                }

            } catch (error: Exception) {
                failure = error.message ?: appText(R.string.ui_audio_engine_error)
            } finally {
                chain.finish(id)
                if (handle != 0L) NativeAudio.close(handle)

                if (chain.valid(id)) {
                    buffering = false
                    peak = 0f
                    rms = 0f

                    val result = failure

                    mainHandler.post {
                        if (chain.valid(id) && (completed || result != null)) {
                            onEnded(result)
                        }
                    }
                }
            }
        }
    }

    fun pause() {
        chain.pause()
        buffering = false
        peak = 0f
        rms = 0f
    }

    override fun close() {
        pause()
        executor.shutdown()
    }
}
