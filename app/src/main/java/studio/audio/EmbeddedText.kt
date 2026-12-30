package studio.audio

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.util.Locale

private val releaseDate = Regex("""[0-9]{4}([T -].*)?""")

internal fun musicYear(value: String?): String? = value?.trim('\u0000', '\uFEFF', ' ')
    ?.takeIf { it.length <= 128 && releaseDate.matches(it) && !it.startsWith("0000") }?.take(4)

/** A QuickTime creation timestamp describes the container, not the music.
 * A zero timestamp decodes to 1904. Keep even a real release in that year. */
internal fun releaseYear(file: File, year: String?, date: String?): String? {
    musicYear(year)?.let { return it }
    if (Mp4Audio.hasFileType(file)) return Mp4Audio.year(file)
    return Id3Text.year(file) ?: musicYear(date)
}

/** Treat embedded text as input, never as a path or a network request. */
internal fun usableLyrics(value: String): String? {
    if (value.length !in 1..128_000) return null
    val text = value.trim('\u0000', '\uFEFF', ' ', '\r', '\n').replace("\r\n", "\n").replace('\r', '\n')
    if (text.isEmpty() || '\u0000' in text || text.count { it == '\n' } > 5000 ||
        text.count { it == '[' } > 10_000 || text.lineSequence().any { it.length > 4096 }) return null
    return text.takeIf(::hasLyricsText)
}

/**
 * Read ID3v2.3/4 fields Android's media retriever may omit. Seek past cover
 * art without decoding it. Never follow links, inflate compressed tags, or
 * load a whole tag just to find a year or a local lyrics frame.
 */
internal object Id3Text {
    fun year(file: File): String? = scan(file, lyrics = false)
    fun lyrics(file: File): String? = scan(file, lyrics = true)
    private val timeIds = setOf("TYER", "TDRC")
    private val textIds = setOf("USLT", "SYLT", "TXXX")

    private fun scan(file: File, lyrics: Boolean): String? = try {
        RandomAccessFile(file, "r").use { read(it, lyrics) }
    } catch (_: IOException) { null } catch (_: SecurityException) { null }

    private fun read(input: RandomAccessFile, lyrics: Boolean): String? {
        if (input.length() < 10) return null
        val version = when (input.readInt()) {
            0x49443303 -> 3
            0x49443304 -> 4
            else -> return null
        }
        if (input.readUnsignedByte() == 255) return null
        val flags = input.readUnsignedByte()
        // Skip globally unsynchronised tags rather than using incorrect frame boundaries.
        if (flags and 0x80 != 0) return null
        val size = input.length32(syncSafe = true)
        val end = 10L + size
        if (size !in 10..32 * 1024 * 1024 || end > input.length()) return null
        if (flags and 0x40 != 0) {
            val extended = input.length32(version == 4)
            if (extended !in 6..size) return null
            input.seek(10L + extended + if (version == 4) 0 else 4)
        }
        var best: String? = null
        var score = 0
        var budget = if (lyrics) 640 * 1024 else 256
        var left = 512
        val id = ByteArray(4)
        while (--left >= 0 && end - input.filePointer >= 10 && budget > 0) {
            input.readFully(id)
            if (id.any { it.toInt() !in 48..57 && it.toInt() !in 65..90 }) break
            val key = String(id, Charsets.US_ASCII)
            val length = input.length32(version == 4)
            val options = input.readUnsignedShort()
            val next = input.filePointer + length
            if (length <= 0 || next > end) break
            if (key !in (if (lyrics) textIds else timeIds) || length > budget || options and 0xff != 0) {
                input.seek(next)
                continue
            }
            budget -= length
            val bytes = ByteArray(length)
            input.readFully(bytes)
            val value = decode(key, bytes) ?: continue
            if (!lyrics) return value
            val normalized = usableLyrics(value) ?: continue
            val quality = if (parseLyrics(normalized).synced) 2 else 1
            if (quality > score) {
                best = normalized
                if (quality == 2) break
                score = quality
            }
        }
        return best
    }

    private fun RandomAccessFile.length32(syncSafe: Boolean): Int {
        if (!syncSafe) return readInt()
        var length = 0
        repeat(4) {
            val b = readUnsignedByte()
            if (b >= 128) return -1
            length = (length shl 7) or b
        }
        return length
    }

    private fun decode(key: String, data: ByteArray): String? {
        val codec = when (data[0].toInt()) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> return null
        }
        val text = TextFrame(data, codec)
        when (key) {
            "TYER", "TDRC" -> {
                val value = text.rest().trim()
                return musicYear(value)
            }
            "USLT" -> {
                text.position = 4
                text.field() ?: return null
                return text.rest()
            }
            "TXXX" -> {
                val label = text.field()?.trim()?.uppercase(Locale.ROOT) ?: return null
                if (label !in setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS")) return null
                return text.rest()
            }
            "SYLT" -> {
                // Type 1 = lyrics. Only absolute millisecond timestamps.
                if (data.size < 8 || data[4].toInt() != 2 || data[5].toInt() != 1) return null
                text.position = 6
                text.field() ?: return null
                val lines = mutableListOf<Cue>()
                var last = -1L
                while (text.position < data.size) {
                    if (lines.size == 10_000) return null
                    val value = text.field() ?: return null
                    if (data.size - text.position < 4) return null
                    var ms = 0L
                    repeat(4) { ms = (ms shl 8) or (data[text.position++].toLong() and 255) }
                    if (ms < last || ms >= 600_000_000L) return null
                    last = ms
                    lines += Cue(ms, value)
                }
                return synchronizedLines(lines)
            }
            else -> return null
        }
    }

    private class TextFrame(val data: ByteArray, var charset: Charset) {
        var position = 1
        val step = if (charset == Charsets.UTF_16 || charset == Charsets.UTF_16BE) 2 else 1

        private fun decode(from: Int, end: Int): String {
            if (from >= end) return ""
            if (step == 2 && end - from >= 2) {
                val first = data[from].toInt()
                val second = data[from + 1].toInt()
                if (first == -1 && second == -2) charset = Charsets.UTF_16LE
                if (first == -2 && second == -1) charset = Charsets.UTF_16BE
            }
            return String(data, from, end - from, charset).removePrefix("\uFEFF")
        }

        fun field(): String? {
            val start = position
            while (position + step <= data.size) {
                position += step
                if (data[position - step].toInt() == 0 && data[position - 1].toInt() == 0) {
                    return decode(start, position - step)
                }
            }
            return null
        }

        fun rest(): String = decode(position, data.size).trimEnd('\u0000')
    }

    private fun synchronizedLines(items: List<Cue>): String {
        // Many writers store one complete line per entry. Syllable writers
        // signal a new line with a line break and keep spaces in the text.
        val breaks = items.any { '\n' in it.text || '\r' in it.text }
        if (!breaks) return items.joinToString("\n") { timedRow(it.ms, it.text.trim()) }
        val result = StringBuilder()
        val words = StringBuilder()
        var start = 0L
        var previous = 0L
        fun flush() {
            if (words.isNotBlank()) result.append(timedRow(start, words.toString().trim())).append('\n')
            words.clear()
        }
        for (entry in items) {
            val segments = entry.text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
            for ((i, part) in segments.withIndex()) {
                if (i > 0) flush()
                if (part.isEmpty()) continue
                if (words.isEmpty()) start = entry.ms
                else if (entry.ms > previous) {
                    val mark = timedRow(entry.ms, "")
                    words.append('<').append(mark, 1, mark.lastIndex).append('>')
                }
                words.append(part)
                previous = entry.ms
            }
        }
        flush()
        return result.toString()
    }
}
