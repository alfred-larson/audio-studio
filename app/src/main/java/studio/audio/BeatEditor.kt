package studio.audio

import android.os.SystemClock
import androidx.compose.runtime.*
import kotlinx.coroutines.*

/** The grid belongs to one source, not a global preset. Switching files creates
 * a fresh editor. A cancelled stream restores the previous instance. */
internal class BeatEditor(
    private val scope: CoroutineScope,
    private val save: () -> Unit,
    initial: BeatGrid? = null,
    snap: Boolean = false
) {
    var grid by mutableStateOf(initial)
        private set
    var magnetic by mutableStateOf(initial != null && snap)
        private set
    var running by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var taps by mutableIntStateOf(0)
        private set

    private val timer = TapTempo()
    private var analysis: Job? = null

    fun align(value: Boolean) {
        magnetic = value && grid != null
        save()
    }

    fun stop() {
        analysis?.cancel()
        analysis = null
        running = false
        timer.clear()
        taps = 0
        message = null
    }

    fun set(value: BeatGrid?) {
        stop()
        if (grid == null || value == null) magnetic = value != null
        grid = value
        save()
    }

    fun detect(audio: AudioSource) {
        stop()
        if (audio.frames < SAMPLE_RATE * 4L) {
            message = appText(R.string.ui_automatic_detection_needs_at_least_4_seconds)
            return
        }
        running = true
        analysis = scope.launch {
            val result = try {
                withContext(Dispatchers.Default) { NativeAudio.tempo(audio.pcm.absolutePath) }
            } catch (e: Exception) {
                ensureActive()
                null
            }
            ensureActive()
            running = false
            analysis = null
            if (result == null || result.size < 3 || result[0] !in BeatGrid.MIN..BeatGrid.MAX ||
                result[1] !in 0.0..audio.frames.toDouble() || result[2] !in 0.0..1.0) {
                message = appText(R.string.ui_couldnt_find_a_steady_beat_tap_the)
            } else {
                set(BeatGrid(result[0], result[1], result[2]))
                if (result[2] < .45) message = appText(R.string.ui_tempo_is_approximate_listen_to_check_the)
            }
        }
    }

    fun tap(position: Long, playing: Boolean) {
        if (running) stop()
        val tempo = timer.tap(SystemClock.elapsedRealtimeNanos(), position.takeIf { playing }, position)
        taps = timer.taps
        message = if (taps < 3) appText(R.string.ui_keep_tapping_to_the_beat) else null
        if (tempo != null) {
            if (grid == null) magnetic = true
            grid = tempo
            save()
        }
    }

    fun trim(from: Long, to: Long, start: Long, end: Long, total: Long, inside: Boolean = false): Pair<Long, Long> {
        val beats = grid?.takeIf { magnetic } ?: return from to to
        // Only snap the edited edge. Never round a precise opposite edge through Float.
        val left = if (from == start) start else beats.nearest(from, total)
        val right = if (to == end) end else beats.nearest(to, total)
        return if (right - left >= (if (inside) 0L else minOf(total, MIN_CUT_FRAMES))) left to right else start to end
    }
}
