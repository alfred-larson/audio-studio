package studio.audio

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Bounded, read-only ISO BMFF metadata. Never read or search through an mdat.
 * Only trust a single audio track, unit-rate edit and consistent AAC sample
 * table for trimming. Complex edits and fragmented files use normal decoding.
 */
internal object Mp4Audio {
    private const val PREFIX = 512 * 1024
    private const val MAX_MOVIE = 4 * 1024 * 1024

    fun endFrame(file: File): Long? = movie(file)?.let { aacEnd(it) }
    fun lyrics(file: File) = textTag(file, "©lyr", 512_000)?.let(::usableLyrics)

    fun year(file: File) = musicYear(textTag(file, "©day", 128))

    fun hasFileType(file: File) = try {
        DataInputStream(file.inputStream()).use {
            it.readInt()
            it.readInt() == 0x66747970 // ftyp
        }
    } catch (_: IOException) { false } catch (_: SecurityException) { false }

    private fun textTag(file: File, id: String, limit: Int): String? {
        val movie = movie(file) ?: return null
        val metadata = movie.child("udta")?.child("meta") ?: movie.child("meta") ?: return null
        val value = metadata.child("ilst", 4)?.child(id)?.child("data") ?: return null
        if (value.size !in 9..(8 + limit)) return null
        val charset = when (value.int(0)) {
            1 -> Charsets.UTF_8
            2 -> Charsets.UTF_16BE
            else -> return null
        }
        return value.text(8, value.size - 8, charset)
    }

    /** Fast-start file on a non-seekable input. Restore every byte for FFmpeg. */
    fun endFrame(input: BufferedInputStream, length: Long): Long? {
        input.mark(PREFIX + 16)
        try {
            val max = if (length > 0) minOf(PREFIX.toLong(), length) else PREFIX.toLong()
            val moov = readMovie(DataInputStream(input), max, prefix = true) ?: return null
            return aacEnd(moov)
        } catch (_: EOFException) {
            return null
        } finally {
            input.reset()
        }
    }

    private fun movie(file: File) = try {
        DataInputStream(file.inputStream().buffered()).use { readMovie(it, file.length(), prefix = false) }
    } catch (_: IOException) { null } catch (_: SecurityException) { null }

    private fun readMovie(input: DataInputStream, size: Long, prefix: Boolean): Box? {
        var left = size
        repeat(64) { index ->
            if (left < 8) return null
            val word = input.readInt().toLong() and 0xffffffffL
            val id = input.readInt()
            if (index == 0 && id != 0x66747970) return null // ftyp
            val header = if (word == 1L) 16 else 8
            if (left < header) return null
            val length = if (word == 1L) input.readLong() else word
            if (length < header || length > left) return null
            val payload = length - header
            when (id) {
                0x6d6f6f76 -> { // moov
                    if (payload !in 8..MAX_MOVIE.toLong()) return null
                    val bytes = ByteArray(payload.toInt())
                    input.readFully(bytes)
                    return Box(bytes, 0, bytes.size)
                }
                0x6d646174 -> if (prefix) return null // mdat
                0x6d6f6f66 -> return null // moof
                else -> if (prefix && payload > 65536) return null
            }
            var skip = payload
            while (skip > 0) {
                val n = input.skip(skip)
                if (n <= 0) return null
                skip -= n
            }
            left -= length
        }
        return null
    }

    /** Views over the one moov buffer. Offsets below are relative to each payload. */
    internal class Box(val bytes: ByteArray, val start: Int, val size: Int) {
        private val buffer = ByteBuffer.wrap(bytes)
        fun text(at: Int, n: Int, charset: java.nio.charset.Charset = Charsets.ISO_8859_1) =
            String(bytes, start + at, n, charset)
        fun int(at: Int): Int = buffer.getInt(start + at)
        fun long(at: Int): Long = buffer.getLong(start + at)

        fun child(type: String, from: Int = 0): Box? {
            var offset = from
            var found: Box? = null
            var count = 0
            while (offset < size) {
                if (size - offset < 8 || ++count > 2048) return null
                val n = int(offset)
                if (n < 8 || n > size - offset) return null
                if (text(offset + 4, 4) == type) {
                    if (found != null) return null
                    found = Box(bytes, start + offset + 8, n - 8)
                }
                offset += n
            }
            return found
        }

        fun clock(): Pair<Int, Long>? {
            if (size < 20) return null
            val from = when (int(0)) {
                0 -> 12
                0x01000000 -> if (size >= 32) 20 else return null
                else -> return null
            }
            val scale = int(from)
            val length = if (from == 12) int(from + 4).toLong() and 0xffffffffL else long(from + 4)
            if (scale !in 1..1_000_000_000 || length <= 0) return null
            return scale to length
        }
    }

    internal fun aacEnd(movie: Box, requirePadding: Boolean = true): Long? {
        if (movie.child("mvex") != null) return null
        val (base, duration) = movie.child("mvhd")?.clock() ?: return null
        val track = movie.child("trak") ?: return null
        val media = track.child("mdia") ?: return null
        val handler = media.child("hdlr") ?: return null
        if (handler.size < 12 || handler.text(8, 4) != "soun") return null
        val (scale, total) = media.child("mdhd")?.clock() ?: return null
        if (scale !in 8000..192000) return null
        val table = media.child("minf")?.child("stbl") ?: return null
        val desc = table.child("stsd") ?: return null
        if (desc.size < 16 || desc.int(4) != 1 || desc.child("mp4a", 8) == null) return null

        val edit = track.child("edts")?.child("elst") ?: return null
        if (edit.size !in listOf(20, 28) || edit.int(4) != 1 || edit.int(edit.size - 4) != 0x10000) return null
        val wide = edit.size == 28
        if (edit.int(0) != (if (wide) 0x01000000 else 0)) return null
        val length = if (wide) edit.long(8) else edit.int(8).toLong() and 0xffffffffL
        val first = if (wide) edit.long(16) else edit.int(12).toLong()
        if (first !in 0L..4096L || length != duration || length > base * 86_400L) return null

        val sizes = table.child("stsz") ?: return null
        val timing = table.child("stts") ?: return null
        if (sizes.size < 12 || timing.size !in listOf(16, 24)) return null
        val count = sizes.int(8)
        val rows = timing.int(4)
        if (count !in 1..20_000_000 || sizes.int(4) == 0 && sizes.size != 12 + count * 4 ||
            rows != (timing.size - 8) / 8 || timing.int(8) != count - rows + 1 ||
            timing.int(12) != 1024) return null
        val final = if (rows == 1) 1024 else timing.int(20)
        if (final !in 1..1024 || rows == 2 && timing.int(16) != 1 ||
            total != (count - 1L) * 1024 + final) return null

        // Reject inconsistent or long edits. Round presentation time up to
        // avoid cutting the last real sample with coarse movie time bases.
        fun rescale(time: Long, from: Int, to: Int): Long =
            time / from * to + (time % from * to + from - 1L) / from
        val mediaFrames = total - first
        val presented = rescale(length, base, scale)
        val frames = minOf(mediaFrames, presented)
        val padding = count * 1024L - first - frames
        if (frames <= 0 || padding !in 0..1023L || (requirePadding && padding == 0L) ||
            presented > mediaFrames + (scale / base + 1L)) return null
        return rescale(frames, scale, SAMPLE_RATE)
    }
}
