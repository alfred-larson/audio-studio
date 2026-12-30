package studio.audio

import kotlinx.coroutines.*
import java.io.File

/**
 * Render through the same engine as export, with a private reader and no output file.
 * A block is short enough to allow cancellation during long tracks. Give live playback
 * first use of the CPU and keep all file access and DSP off the UI thread.
 */
internal object RenderAnalysis {
    private val worker = Dispatchers.Default.limitedParallelism(1)

    suspend fun measure(pcm: File, config: EngineConfig, progress: suspend (Int) -> Unit): LoudnessReport =
        withContext(worker) {
            require(!config.loop && !config.growing && config.start < config.end)
            val expected = config.outputFrames.coerceAtLeast(1)
            val handle = NativeAudio.open(pcm.absolutePath)
            try {
                config.applyTo(handle, immediate = true)
                NativeAudio.seek(handle, config.start)
                var frames = 0L
                var last = 0
                var blocks = 0
                while (true) {
                    ensureActive()
                    val step = NativeAudio.scanBlock(handle)
                    if (step == 0) break
                    frames += step
                    val percent = (frames * 100 / expected).coerceAtMost(99).toInt()
                    if (percent > last) {
                        progress(percent)
                        last = percent
                    }
                    if (++blocks % 16 == 0) delay(1)
                }
                ensureActive()
                LoudnessReport.read(NativeAudio.scanResult(handle))
            } finally {
                NativeAudio.close(handle)
            }
        }
}
