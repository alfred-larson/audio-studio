package studio.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.*
import kotlin.random.Random

fun main() {
    check(formatTime(-1) == "0:00.000" && formatTime(0) == "0:00.000")
    check(formatTime(23) == "0:00.000" && formatTime(24) == "0:00.001")
    check(formatTime(23233) == "0:00.484" && formatTime(120767) == "0:02.516")
    check(formatTime(60L * SAMPLE_RATE - 1) == "1:00.000")
    check(formatTime(90L * 60 * SAMPLE_RATE + 42) == "90:00.001")
    val root = Files.createTempDirectory("as-precision").toFile()
    val pcm = root.resolve("input.f32")
    fun write(count: Int, sample: (Int, Int) -> Float) {
        val buffer = ByteBuffer.allocate(count * 8).order(ByteOrder.LITTLE_ENDIAN)
        repeat(count) { i -> buffer.putFloat(sample(i, 0)).putFloat(sample(i, 1)) }
        pcm.writeBytes(buffer.array())
    }
    try {
        val n = 127_119
        val all = CutRange(0, n.toLong())
        val x = 17237
        val y = 110915
        write(n) { i, channel ->
            when {
                i == 0 -> Float.NaN
                i == 108 -> Float.POSITIVE_INFINITY
                i == 500 || i == n - 500 -> .002f
                i == x && channel == 1 -> .7f
                i == y && channel == 0 -> -.4f
                i in 30000..100000 -> if (channel == 0) .28f else -.28f
                else -> 0f
            }
        }
        val original = pcm.readBytes()
        PrecisionCut(pcm, n.toLong()).use { cut ->
            val start = x - 768L
            val end = y + 1 + 768L
            check(cut.adjust(all, EdgeAction.TRIM) == CutRange(start, end))
            check(cut.adjust(all, EdgeAction.TRIM, -60, 0) == CutRange(500, n - 499L))
            check(cut.adjust(all, EdgeAction.TRIM, -48, 0) == CutRange(x.toLong(), y + 1L))
            check(cut.adjust(CutRange(x.toLong(), end), EdgeAction.TRIM) == CutRange(x.toLong(), end))
            check(cut.adjust(CutRange(0, 17000), EdgeAction.TRIM) == null)
            check(cut.adjust(CutRange(19000, 104000), EdgeAction.TRIM, -36, 0) == CutRange(30000, 100001))
            check(cut.adjust(CutRange(1000, 19000), EdgeAction.TRIM, -36, 0)?.length == 240L)
            check(cut.window(0, 200).let { it.start == 0L && it.scale.isFinite() && it.pcm.none { v -> !v.isFinite() } })
            check(cut.window(n.toLong(), 300).frame(1.0) == n.toLong())
            check(cut.window(x.toLong(), 192).let { it.frame(.5) == x.toLong() && it.pcm[193] == .7f })
            var checks = 0
            check(runCatching {
                cut.adjust(all, EdgeAction.TRIM) { if (++checks > 2) throw CancellationException() }
            }.exceptionOrNull() is CancellationException)
            check(runCatching { cut.adjust(CutRange(-1, n.toLong()), EdgeAction.QUIET) }.isFailure)
            check(runCatching { cut.window(10, Int.MAX_VALUE) }.isFailure)
        }
        check(original.contentEquals(pcm.readBytes()))
        check(runCatching { PrecisionCut(pcm, n + 1L).close() }.isFailure)

        write(4096) { i, channel ->
            if (i == 42 || i == 4012 || (i < 40 && channel == 0)) 0f else if (channel == 0) .4f else -.8f
        }
        PrecisionCut(pcm, 4096L).use {
            check(it.adjust(CutRange(0, 4096), EdgeAction.QUIET) == CutRange(42, 4013))
            val tiny = CutRange(31, 271)
            for (action in EdgeAction.entries) check(it.adjust(tiny, action) == tiny)
        }

        // Two phase-offset oscillators form an exact periodic calibration
        // signal. Deliberately cut at a non-integral period.
        val sample = { i: Int, ch: Int ->
            (.55 * sin(2 * PI * (i % 96) / 96 + .8 * ch)).toFloat()
        }
        write(12355, sample)
        fun seam(range: CutRange): Double {
            return (0..1).sumOf { ch ->
                val x0 = sample(range.start.toInt(), ch)
                val x1 = sample(range.start.toInt() + 1, ch)
                val y1 = sample(range.end.toInt() - 1, ch)
                val y0 = sample(range.end.toInt() - 2, ch)
                abs((x0 - y1) - (x1 - x0)).toDouble() + abs((x0 - y1) - (y1 - y0))
            }
        }
        val bad = CutRange(35, 12355)
        PrecisionCut(pcm, bad.end).use {
            val joined = checkNotNull(it.adjust(bad, EdgeAction.JOIN))
            check(joined.start >= bad.start && joined.end <= bad.end)
            check(joined.start - bad.start <= 144 && bad.end - joined.end <= 144)
            check(seam(joined) < seam(bad) * .02)
            val rng = Random(62)
            repeat(8000) { i ->
                val left = rng.nextLong(0, bad.end - 240)
                val range = CutRange(left, rng.nextLong(left + 240, bad.end + 1))
                val changed = if (i % 100 == 0) it.adjust(range, EdgeAction.JOIN)!!
                    else range.at(rng.nextBoolean(), rng.nextLong(-10000, 28000), bad.end)
                check(changed.start >= 0 && changed.end <= bad.end && changed.length >= 240)
            }
        }
        for (len in listOf(1, 2, 77, 239, 240, 241, 242, 243, 244)) {
            write(len) { _, _ -> 1f }
            PrecisionCut(pcm, len.toLong()).use {
                val range = CutRange(0, len.toLong())
                for (action in EdgeAction.entries) check(it.adjust(range, action) == range)
                check(it.window(0, 400).count == len)
            }
        }
        println("Precision editing: 8,000 ranges, stereo, antiphase, threshold and pad, loop, tiny source, invalid floats and cancellation OK")
    } finally { root.deleteRecursively() }
}
