package studio.audio

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.random.Random

private fun ints(vararg words: Int): ByteArray = ByteBuffer.allocate(words.size * 4)
    .apply { for (w in words) putInt(w) }.array()

private fun pack(type: String, data: ByteArray) = ints(data.size + 8) + type.toByteArray() + data
private val prefix = pack("ftyp", ints(0x4d344120, 512, 0x69736f6d)) + pack("free", ints(1))
private val content = pack("mdat", ByteArray(200 * 1024) { (it * 163 / 23).toByte() })
private val front = prefix + content

private fun index(
    shift: Int = 0, wide: Boolean = false, fixed: Boolean = false, external: Boolean = false,
    count: Int = 76, position: Int = 2, bad: Int = 0, rows: Int = 2, second: Int = 0
): ByteArray {
    val total = 204024
    val presentation = total - 1024
    val from = prefix.size + 8 + shift
    val to = from + 124 * 1024 + second
    val offsets = if (wide) pack("co64", ints(0, 2, 0, from, 0, to)) else pack("stco", ints(0, 2, from, to))
    val sizes = if (fixed) ints(0, 1024, 200) else
        ints(0, 0, 200, *IntArray(200) { if (it == 198) 1024 + bad else 1024 })
    val stbl = pack("stsd", ints(0, 1) + pack("mp4a", ByteArray(28))) +
        pack("stts", ints(0, 2, 199, 1024, 1, 248)) + pack("stsz", sizes) + offsets +
        pack("stsc", ints(0, rows, 1, 124, 1, position, count, 1))
    val dref = pack("dref", ints(0, 1) + pack("url ", ints(if (external) 0 else 1)))
    val info = pack("dinf", dref) + pack("stbl", stbl)
    fun clock(samples: Int) = ints(0, 0, 0, 48000, samples)
    val mdia = pack("mdhd", clock(total)) + pack("hdlr", ints(0, 0, 0x736f756e)) + pack("minf", info)
    val edts = pack("elst", ints(0, 1, presentation, 1024, 0x10000))
    val track = pack("edts", edts) + pack("mdia", mdia)
    return pack("moov", pack("mvhd", clock(presentation)) + pack("trak", track))
}

fun main() {
    fun probe(tail: ByteArray, head: ByteArray = front, attempts: Int = 1): Mp4Stream? {
        var requests = 0
        val input = ByteArrayInputStream(head).buffered(19)
        val view = Mp4Stream.probe(input, head.size.toLong() + tail.size) {
            requests++
            check(it == head.size.toLong())
            tail
        }
        check(requests == attempts)
        check(input.readBytes().contentEquals(head))
        return view
    }

    for (wide in listOf(false, true)) for (fixed in listOf(false, true)) {
        val tail = index(wide = wide, fixed = fixed)
        val stream = checkNotNull(probe(tail))
        check(stream.endFrame == 203000L)
        val original = front + tail
        val expected = prefix + index(tail.size, wide, fixed) + content
        for (n in listOf(1, 11, 32, 33, 75, 1024, 8191, 32768, 499999)) {
            val out = ByteArrayOutputStream()
            val block = ByteArray(n)
            var seen = 0
            while (seen < original.size) {
                val count = minOf(n, original.size - seen)
                original.copyInto(block, 0, seen, seen + count)
                stream.verify(seen.toLong(), block, count)
                stream.write(out, seen.toLong(), block, count)
                seen += count
            }
            check(out.toByteArray().contentEquals(expected))
        }
        val changed = original.copyOf().apply { this[lastIndex]++ }
        check(runCatching { stream.verify(0, changed, changed.size) }.isFailure)
        check(original.contentEquals(front + index(wide = wide, fixed = fixed)))
    }

    val ok = index()
    check(probe(ok, prefix + pack("moof", ints(1)) + content, 0) == null)
    check(probe(ok, prefix + ok + content, 0) == null)
    check(probe(ok, prefix + pack("mdat", ByteArray(1024)), 0) == null)
    check(probe(ByteArray(600_000), attempts = 0) == null)
    for (bad in listOf(index(-1), index(1), index(second = -1111), index(second = Int.MAX_VALUE),
        index(bad = 1), index(bad = -1024), index(external = true), index(count = 0), index(count = 1024),
        index(position = 1), index(position = 3), index(rows = 1), index(rows = Int.MAX_VALUE),
        ok + pack("free", ints(0)), ok.copyOf(ok.size - 1))) check(probe(bad) == null)
    val rng = Random(3892)
    val header = front.copyOf(64)
    repeat(2200) {
        val bytes = ok.copyOf()
        repeat(5) { bytes[rng.nextInt(bytes.size)] = rng.nextInt(256).toByte() }
        val input = ByteArrayInputStream(header).buffered(24)
        Mp4Stream.probe(input, (front.size + bytes.size).toLong()) { bytes }
        check(input.readBytes().contentEquals(header))
    }
    println("M4A stream: stco/co64, 36 chunk sizes/layouts, tail mismatch, invalid references, 2200 damaged indices OK")
}
