package studio.audio

import android.content.Context
import androidx.compose.runtime.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

// A growing decode emits new waveforms every 175 ms. Only react when enough
// additional music has arrived for a meaningful estimate, or on completion.
internal fun tempoStage(frames: Long, growing: Boolean): Int = when {
    frames < SAMPLE_RATE * 4L -> 0
    !growing -> Int.MAX_VALUE
    frames >= SAMPLE_RATE * 64L -> 64
    frames >= SAMPLE_RATE * 24L -> 24
    frames >= SAMPLE_RATE * 8L -> 8
    else -> 0
}

// Final waveforms are computed identically on import, prefetch and restore.
// Avoid file names, URLs and fresh UUIDs. Never key the cache by a prefix.
internal fun AudioSource.tempoKey(): String {
    var hash = frames xor -3750763034362895579L
    for (sample in waveform) hash = (hash xor sample.toRawBits().toLong()) * 1099511628211L
    return hash.toULong().toString(16)
}

internal class TrackTempo(context: Context) {
    private val cache by lazy { context.getSharedPreferences("track_tempo_v1", Context.MODE_PRIVATE) }
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private data class Result(val pcm: File, val bpm: Double)
    private var current by mutableStateOf<Result?>(null)
    private var next by mutableStateOf<Result?>(null)

    fun value(pcm: File?): Double? = current?.takeIf { it.pcm == pcm }?.bpm
        ?: next?.takeIf { it.pcm == pcm }?.bpm

    // Run independently of the visible player, including playlist advances,
    // a cancelled stream, restored projects and background playback.
    suspend fun follow(source: () -> AudioSource?, growing: () -> Boolean) {
        snapshotFlow { source()?.pcm }.collectLatest { pcm ->
            current = next?.takeIf { it.pcm == pcm }
            if (pcm == null || current != null) return@collectLatest
            snapshotFlow {
                source()?.takeIf { it.pcm == pcm }?.let { tempoStage(it.frames, growing()) } ?: 0
            }.collect { stage ->
                if (stage == 0) return@collect
                val audio = source()?.takeIf { it.pcm == pcm } ?: return@collect
                val complete = stage == Int.MAX_VALUE
                if (!complete && current != null) return@collect
                val detected = estimate(audio, complete) ?: return@collect
                if (source()?.pcm == pcm) current = Result(pcm, detected)
            }
        }
    }

    suspend fun prepare(audio: AudioSource) {
        next = estimate(audio, true)?.let { Result(audio.pcm, it) }
    }

    private suspend fun estimate(audio: AudioSource, complete: Boolean): Double? = withContext(worker) {
        try {
            val key = if (complete) audio.tempoKey() else null
            if (key != null) {
                val cached = cache.getFloat(key, 0f).toDouble()
                if (cached in BeatGrid.MIN..BeatGrid.MAX) return@withContext cached
            }
            ensureActive()
            val bpm = NativeAudio.tempo(audio.pcm.absolutePath)?.firstOrNull()
                ?.takeIf { it in BeatGrid.MIN..BeatGrid.MAX } ?: return@withContext null
            ensureActive()
            if (key != null) {
                val entries = cache.all
                val edit = cache.edit()
                if (entries.size >= 512) entries.keys.take(64).forEach { edit.remove(it) }
                edit.putFloat(key, bpm.toFloat()).apply()
            }
            bpm
        } catch (_: Exception) {
            ensureActive()
            null // Tempo is optional. A failure must never interrupt playback.
        }
    }
}
