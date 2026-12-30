package studio.audio

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

private fun little(x: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(x).array()
private fun comments(vararg fields: String): ByteArray = ByteArrayOutputStream().also { out ->
    out.write(little(1))
    out.write('x'.code)
    out.write(little(fields.size))
    for (field in fields) {
        val bytes = field.toByteArray()
        out.write(little(bytes.size))
        out.write(bytes)
    }
}.toByteArray()

private fun flac(text: ByteArray) = "fLaC".toByteArray() + byteArrayOf(0, 0, 0, 34) + ByteArray(34) +
    byteArrayOf(6, 0, 0x22, 0x40) + ByteArray(0x2240) +
    byteArrayOf(0x84.toByte(), (text.size shr 16).toByte(), (text.size shr 8).toByte(), text.size.toByte()) + text

private fun page(index: Int, flags: Int, bytes: ByteArray, segments: ByteArray) =
    "OggS".toByteArray() + byteArrayOf(0, flags.toByte()) + ByteArray(8) + little(6776) + little(index) +
        little(0) + byteArrayOf(segments.size.toByte()) + segments + bytes

fun main() {
    val file = File.createTempFile("words", ".input")
    fun read(bytes: ByteArray): String? {
        file.writeBytes(bytes)
        return embeddedLyrics(file)
    }
    try {
        val local = "[00:02.321]Проверка"
        val payload = comments("LYRICS=plain", "SyNceDLyRiCs=$local")
        check(read(flac(payload)) == local)
        check(read(flac(comments("lyrics=A=B\nC"))) == "A=B\nC")
        check(read(flac(comments("DESCRIPTION=$local"))) == null)
        check(read(flac(comments("UNSYNCEDLYRICS=instrumental"))) == null)
        for (opus in listOf(false, true)) {
            val head = if (opus) "OpusHead" else "\u0001vorbis\u0000"
            val marker = if (opus) "OpusTags" else "\u0003vorbis"
            val first = page(0, 2, head.toByteArray(), byteArrayOf(8))
            val block = marker.toByteArray() + payload
            val second = page(1, 0, block, byteArrayOf(block.size.toByte()))
            check(read(first + second) == local)
            val split = marker.toByteArray() + comments("ARTIST=" + "X".repeat(280), "LYRICS=$local")
            val a = page(1, 0, split.copyOf(255), byteArrayOf(255.toByte()))
            val b = split.copyOfRange(255, split.size)
            val laces = byteArrayOf(b.size.toByte())
            check(read(first + a + page(2, 1, b, laces)) == local)
            check(read(first + a + page(2, 0, b, laces)) == null)
            check(read(first + a + page(3, 1, b, laces)) == null)
            for (i in second.indices) check(read(first + second.copyOf(i)) == null)
        }
        check(read(flac(little(Int.MAX_VALUE) + ByteArray(8))) == null)
        check(read(flac(little(0) + little(-100))) == null)
        check(read(flac(little(0) + little(1) + little(Int.MAX_VALUE))) == null)
        val rng = Random(37)
        for (magic in listOf("ID3", "fLaC", "OggS", "1234ftyp", "WAVE")) {
            repeat(120) { read(magic.toByteArray() + rng.nextBytes(rng.nextInt(0, 128))) }
        }
        println("FLAC, Ogg Vorbis / Opus metadata, continued packets, large and truncated fields, 600 random headers OK")
    } finally { file.delete() }
}
