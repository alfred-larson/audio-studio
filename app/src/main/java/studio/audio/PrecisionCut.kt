package studio.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

internal const val MIN_CUT_FRAMES = 240L

/** Frame indices are always in the original stereo source. End is exclusive. */
internal data class CutRange(val start: Long, val end: Long) {
    val length get() = end - start
    fun edge(left: Boolean) = if (left) start else end

    fun at(left: Boolean, value: Long, total: Long, inside: Boolean = false): CutRange {
        if (inside) {
            // Handles may meet, but the result must still have audio. Permit
            // an existing very short remainder from a normal trim to grow.
            val limit = total - minOf(MIN_CUT_FRAMES, total - length)
            return if (left) copy(start = value.coerceIn(maxOf(0L, end - limit), end))
                else copy(end = value.coerceIn(start, minOf(total, start + limit)))
        }
        // A saved edit can predate today's minimum handle spacing.
        val min = minOf(MIN_CUT_FRAMES, total, length)
        return if (left) copy(start = value.coerceIn(0, end - min))
            else copy(end = value.coerceIn(start + min, total))
    }
}

/** A small stereo window for the cut inspector, shared by gestures and drawing. */
internal class StereoWindow(val start: Long, val pcm: FloatArray) {
    val count = pcm.size / 2
    val scale = .95f / pcm.fold(.015f) { top, sample -> max(top, abs(sample)) }

    fun frame(position: Double): Long = start + (count * position.coerceIn(0.0, 1.0)).roundToLong()
}

internal enum class EdgeAction { TRIM, QUIET, JOIN }

/**
 * Works on the editor's local little-endian float file only. The quiet scan
 * reads blocks from both ends, stops at the first audible sample in either
 * channel, and never modifies a file. Peak-based tests preserve short attacks
 * and antiphase stereo. No allocation proportional to track length.
 */
internal class PrecisionCut(path: File, private val frames: Long) : Closeable {
    private val source = RandomAccessFile(path, "r")
    private val chunk = 8192
    private val bytes = ByteArray(chunk * 8)
    private val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()

    init {
        if (frames !in 1..Long.MAX_VALUE / 8 || source.length() != frames * 8) {
            source.close()
            error(localText("Не удалось прочитать запись", "Couldn’t read this recording", "Не вдалося прочитати запис"))
        }
    }

    override fun close() { source.close() }

    private fun read(start: Long, count: Int, buffer: FloatArray, offset: Int = 0) {
        require(start >= 0 && count >= 0 && start + count <= frames)
        source.seek(start * 8)
        var copied = 0
        while (copied < count) {
            val n = min(chunk, count - copied)
            source.readFully(bytes, 0, n * 8)
            floats.position(0)
            floats.get(buffer, offset + copied * 2, n * 2)
            copied += n
        }
        for (i in offset until offset + 2 * count) {
            val value = buffer[i]
            buffer[i] = if (value.isFinite()) value.coerceIn(-16f, 16f) else 0f
        }
    }

    fun window(center: Long, span: Int): StereoWindow {
        require(span in 2..SAMPLE_RATE * 2)
        val count = minOf(span.toLong(), frames).toInt()
        val start = (center.coerceIn(0L, frames) - count / 2).coerceIn(0L, frames - count)
        val sample = FloatArray(count * 2)
        read(start, count, sample)
        return StereoWindow(start, sample)
    }

    fun adjust(
        range: CutRange, action: EdgeAction, threshold: Int = -48, paddingMs: Int = 16,
        inside: Boolean = false, checkActive: () -> Unit = {}
    ): CutRange? {
        require(range.start >= 0 && range.end <= frames)
        require(if (inside) range.length in 0 until frames else range.length >= minOf(MIN_CUT_FRAMES, frames))
        checkActive()
        return when (action) {
            EdgeAction.TRIM -> trim(range, threshold, paddingMs, inside, checkActive)
            EdgeAction.QUIET -> quiet(range, inside)
            EdgeAction.JOIN -> join(range, inside, checkActive)
        }
    }

    private fun trim(range: CutRange, db: Int, paddingMs: Int, inside: Boolean, checkActive: () -> Unit): CutRange? {
        require(db in -90..-6 && paddingMs in 0..500)
        val threshold = 10.0.pow(db / 20.0).toFloat()
        val samples = FloatArray(chunk * 2)
        fun edge(span: CutRange, left: Boolean): Long? {
            var progress = 0L
            while (progress < span.length) {
                checkActive()
                val count = minOf(chunk.toLong(), span.length - progress).toInt()
                val start = if (left) span.start + progress else span.end - progress - count
                read(start, count, samples)
                for (i in 0 until count) {
                    val pos = if (left) i else count - 1 - i
                    val loud = max(abs(samples[pos * 2]), abs(samples[pos * 2 + 1]))
                    if (loud >= threshold) return start + pos
                }
                progress += count
            }
            return null
        }
        val pad = SAMPLE_RATE * paddingMs / 1000
        if (inside) {
            // Scan *away* from the cut. Never bring back deleted samples or
            // trim the outer ends of the recording in this mode.
            val before = edge(CutRange(0, range.start), false)
            val after = edge(CutRange(range.end, frames), true)
            if (before == null && after == null) return null
            val a = before?.let { minOf(range.start, it + 1 + pad) } ?: 0L
            val b = after?.let { maxOf(range.end, it - pad) } ?: frames
            return if (frames - (b - a) >= MIN_CUT_FRAMES) CutRange(a, b) else range
        }
        val first = edge(range, true) ?: return null
        val last = edge(range, false) ?: return null
        val length = (last + 1 - first + 2 * pad).coerceIn(minOf(MIN_CUT_FRAMES, range.length), range.length)
        val start = (first - (length - (last + 1 - first)) / 2).coerceIn(range.start, range.end - length)
        // If only one side has silence do not transfer the unused pad to the
        // other side, except when the clip would be shorter than five ms.
        val a = maxOf(range.start, first - pad)
        val b = minOf(range.end, last + 1 + pad)
        return if (b - a >= MIN_CUT_FRAMES) CutRange(a, b) else CutRange(start, start + length)
    }

    private fun quiet(range: CutRange, inside: Boolean): CutRange {
        val retained = if (inside) frames - range.length else range.length
        val search = minOf((retained - MIN_CUT_FRAMES) / 2, SAMPLE_RATE / 200L)
        if (search <= 0) return range
        val sound = FloatArray(2 * (search.toInt() + 1))
        fun choice(origin: Long, forward: Boolean): Int {
            val available = if (forward) frames - origin else origin
            if (available < 2) return 0
            val limit = minOf(search, available - 1).toInt()
            val span = limit + 1
            read(if (forward) origin else origin - span, span, sound)
            var best = Double.POSITIVE_INFINITY
            var offset = 0
            for (shift in 0..limit) {
                val pos = 2 * if (forward) shift else limit - shift
                val peak = max(abs(sound[pos]), abs(sound[pos + 1])).toDouble()
                val cost = peak * peak + 1e-8 * shift / limit
                if (cost < best) {
                    best = cost
                    offset = shift
                }
            }
            return offset
        }
        return if (inside) CutRange(range.start - choice(range.start, false), range.end + choice(range.end, true))
            else CutRange(range.start + choice(range.start, true), range.end - choice(range.end, false))
    }

    /** Compare the value and first difference across a prospective loop seam
     * on both channels. A pure zero crossing on one channel can still click
     * on the other. Search at most three ms inward at either edge. */
    private fun join(range: CutRange, inside: Boolean, checkActive: () -> Unit): CutRange {
        val available = if (inside) minOf(range.start - 2, frames - range.end - 2,
            (frames - range.length - MIN_CUT_FRAMES) / 2) else (range.length - MIN_CUT_FRAMES) / 2
        val limit = minOf(available, SAMPLE_RATE * 3 / 1000L).toInt()
        if (limit <= 0) return range
        val size = limit + 2
        val left = FloatArray(2 * size)
        val right = FloatArray(2 * size)
        read(if (inside) range.end else range.start, size, left)
        read((if (inside) range.start else range.end) - size, size, right)
        var best = Double.POSITIVE_INFINITY
        var a = 0
        var b = 0
        for (i in 0..limit) {
            if (i % 16 == 0) checkActive()
            for (j in 0..limit) {
                var cost = 1e-7 * (i + j) / limit
                for (ch in 0..1) {
                    val x = i * 2 + ch
                    val y = (size - j - 1) * 2 + ch
                    val step = (left[x] - right[y]).toDouble()
                    val prior = step - (right[y] - right[y - 2])
                    val next = step - (left[x + 2] - left[x])
                    cost += prior * prior + next * next + step * step * .01
                }
                if (cost < best) {
                    best = cost
                    a = i
                    b = j
                }
            }
        }
        return if (inside) CutRange(range.start - b, range.end + a)
            else CutRange(range.start + a, range.end - b)
    }
}
