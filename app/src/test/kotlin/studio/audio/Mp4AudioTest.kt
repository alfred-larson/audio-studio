package studio.audio

import java.io.ByteArrayInputStream
import java.io.DataOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

private fun words(vararg x: Int) = ByteArrayOutputStream().also {
    val data = DataOutputStream(it)
    for (n in x) data.writeInt(n)
}.toByteArray()

private fun atom(name: String, data: ByteArray) = words(8 + data.size) + name.toByteArray(Charsets.ISO_8859_1) + data

private fun movie(
    total: Int = 888832 + 1024, prime: Int = 1024, duration: Int = 888000,
    rate: Int = 48000, base: Int = rate, codec: String = "mp4a", wide: Boolean = false,
    editRate: Int = 0x10000, tracks: Int = 1, mismatch: Boolean = false
): ByteArray {
    val count = (total + 1023) / 1024
    val diff = count * 1024 - total
    val times = if (diff == 0) words(0, 1, count, 1024) else words(0, 2, count - 1, 1024, 1, 1024 - diff)
    val stbl = atom("stts", times) +
        atom("stsz", words(0, 0, if (mismatch) count + 1 else count) + ByteArray(count * 4)) +
        atom("stsd", words(0, 1) + atom(codec, ByteArray(28)))
    val edit = if (wide) words(0x1000000, 1, 0, duration, 0, prime, editRate) else
        words(0, 1, duration, prime, editRate)
    fun clock(scale: Int, length: Int) = if (wide)
        words(0x1000000, 0, 0, 0, 0, scale, 0, length) else words(0, 0, 0, scale, length)
    val mdia = atom("mdhd", clock(rate, total)) + atom("hdlr", words(0, 0, 0x736f756e)) +
        atom("minf", atom("stbl", stbl))
    val track = atom("trak", atom("mdia", mdia) + atom("edts", atom("elst", edit)))
    val text = atom("©lyr", atom("data", words(1, 0) + "[00:01.000]Проверка".toByteArray()))
    val user = atom("udta", atom("meta", words(0) + atom("ilst", text)))
    return atom("moov", atom("mvhd", clock(base, duration)) + if (tracks == 2) track + track else track + user)
}

fun main() {
    val file = File.createTempFile("aac-edit", ".mp4")
    val type = atom("ftyp", words(0x6d703432, 0, 0x69736f6d))
    val data = atom("mdat", ByteArray(25_003))
    val ok = movie()
    val random = Random(385)
    fun inspect(bytes: ByteArray, expected: Long?, fromPipe: Long? = expected) {
        file.writeBytes(bytes)
        check(Mp4Audio.endFrame(file) == expected)
        for (size in listOf(-1L, bytes.size.toLong())) {
            val stream = ByteArrayInputStream(bytes).buffered(23)
            check(Mp4Audio.endFrame(stream, size) == fromPipe)
            check(stream.readBytes().contentEquals(bytes))
        }
    }
    try {
        inspect(type + ok + data, 888000L)
        check(Mp4Audio.lyrics(file) == "[00:01.000]Проверка")
        check(releaseYear(file, null, "19040101T000000.000Z") == null)
        check(releaseYear(file, "", "2025-11-18") == null) // container timestamp
        check(releaseYear(file, "1904", "2025-11-18") == "1904")
        for (date in listOf("1904", "2018-03-26", "1998", "0000", "99991", "199", "190a", "2025?", "")) {
            val text = atom("©day", atom("data", words(1, 0) + date.toByteArray()))
            val user = atom("udta", atom("meta", words(0) + atom("ilst", text)))
            file.writeBytes(type + data + atom("moov", user))
            val year = releaseYear(file, null, "19040101T000000.000Z")
            check(year == if (date in setOf("1904", "2018-03-26", "1998")) date.take(4) else null)
        }
        file.writeBytes("fLaC0000".toByteArray())
        check(releaseYear(file, null, "2024-12-01") == "2024")
        inspect(type + data + ok, 888000L, null)
        inspect(type + movie(wide = true), 888000L)
        inspect(type + movie(base = 1000, duration = 18500), 888000L)
        inspect(type + movie(total = 888000 + 1024), 888000L)
        inspect(type + movie(total = 44100 + 1024, duration = 44100, rate = 44100), 48000L)
        inspect(type + movie(total = 44101 + 1024, duration = 44101, rate = 44100), 48002L)
        inspect(type + movie(duration = 888832), null)
        inspect(type + movie(codec = "alac"), null)
        inspect(type + movie(tracks = 2), null)
        inspect(type + movie(mismatch = true), null)
        inspect(type + movie(editRate = 0), null)
        inspect(type + movie(prime = -1), null)
        inspect(type + movie(duration = 10), null)
        inspect(type + movie(duration = Int.MAX_VALUE), null)
        inspect(type + atom("moof", words(0)) + ok, null)
        inspect(type + atom("free", ByteArray(600_000)) + ok, 888000L, null)
        inspect(type + words(1, 0x6d6f6f76, 0, ok.size + 8) + ok.copyOfRange(8, ok.size), 888000L)
        inspect(type + words(1, 0x6d6f6f76, Int.MAX_VALUE, 0), null)
        for (n in 0 until ok.size step 71) inspect(type + ok.copyOf(n), null)
        repeat(650) {
            val mutated = ok.copyOf().apply {
                repeat(6) { this[random.nextInt(size)] = random.nextInt(256).toByte() }
            }
            file.writeBytes(type + mutated)
            val frames = Mp4Audio.endFrame(file)
            if (frames != null) check(frames > 0)
            Mp4Audio.lyrics(file)
            Mp4Audio.year(file)
        }
        println("M4A: front and tail index, edit list v0/v1, AAC padding, 44.1/48 kHz, lyrics, 650 corruptions and pipe rewind OK")
    } finally { file.delete() }
}
