package studio.audio

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Read local captions only on the listening screen. No container or network search by filename. */
internal fun embeddedLyrics(file: File): String? = try {
    DataInputStream(file.inputStream().buffered()).use { input ->
        val signature = input.readInt()
        when {
            signature ushr 8 == 0x494433 -> Id3Text.lyrics(file)
            signature == 0x664c6143 -> VorbisText.flac(input) // fLaC
            signature == 0x4f676753 -> VorbisText.ogg(input) // OggS
            input.readInt() == 0x66747970 -> Mp4Audio.lyrics(file) // ftyp
            else -> null
        }
    }
} catch (_: IOException) { null } catch (_: SecurityException) { null }

/** FLAC metadata block type 4 and the second packet of Ogg Vorbis / Opus
 * contain the same little-endian UTF-8 comment list with different headers. */
private object VorbisText {
    private const val MAX_BYTES = 1024 * 1024
    private val fields = setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "UNSYNCED LYRICS", "SYNCED LYRICS")

    fun flac(input: DataInputStream): String? {
        var budget = 32 * 1024 * 1024
        repeat(128) {
            val header = input.readInt()
            val type = header ushr 24 and 127
            val length = header and 0xffffff
            if (length > budget || type == 127) return null
            budget -= length
            if (type == 4) {
                if (length !in 8..MAX_BYTES) return null
                val payload = ByteArray(length)
                input.readFully(payload)
                return readComments(payload, 0)
            }
            if (header < 0 || input.skipBytes(length) != length) return null
        }
        return null
    }

    fun ogg(input: DataInputStream): String? {
        val packet = ByteArrayOutputStream()
        val segment = ByteArray(255)
        var serial = 0
        var continuing = false
        var opus: Boolean? = null
        repeat(64) { page ->
            if (page != 0 && input.readInt() != 0x4f676753 || input.readUnsignedByte() != 0) return null
            val flags = input.readUnsignedByte()
            if ((flags and 1 != 0) != continuing || (flags and 2 != 0) != (page == 0)) return null
            input.readLong() // granule
            val stream = input.readInt()
            if (page == 0) serial = stream
            if (serial != stream || Integer.reverseBytes(input.readInt()) != page) return null
            input.readInt() // optional text is not used to decode audio
            val laces = ByteArray(input.readUnsignedByte())
            input.readFully(laces)
            for (lace in laces) {
                val n = lace.toInt() and 255
                if (packet.size() + n > MAX_BYTES) return null
                input.readFully(segment, 0, n)
                packet.write(segment, 0, n)
                continuing = n == 255
                if (continuing) continue
                val bytes = packet.toByteArray()
                if (bytes.size < 8) return null
                val head = String(bytes, 0, 8, Charsets.ISO_8859_1)
                if (opus == null) {
                    opus = when {
                        head == "OpusHead" -> true
                        head.startsWith("\u0001vorbis") -> false
                        else -> return null
                    }
                    packet.reset()
                } else return when {
                    opus == true && head == "OpusTags" -> readComments(bytes, 8)
                    opus == false && head.startsWith("\u0003vorbis") -> readComments(bytes, 7)
                    else -> null
                }
            }
        }
        return null
    }

    private fun readComments(data: ByteArray, offset: Int): String? {
        val read = ByteBuffer.wrap(data, offset, data.size - offset).order(ByteOrder.LITTLE_ENDIAN)
        if (read.remaining() < 8) return null
        val vendor = read.int
        if (vendor !in 0..(read.remaining() - 4)) return null
        read.position(read.position() + vendor)
        val count = read.int
        if (count !in 1..2048) return null
        var plain: String? = null
        repeat(count) {
            if (read.remaining() < 4) return null
            val length = read.int
            if (length !in 0..read.remaining()) return null
            val start = read.position()
            read.position(start + length)
            if (length !in 8..512_032) return@repeat
            val separator = (start until start + minOf(length, 28)).firstOrNull {
                data[it].toInt() == '='.code
            } ?: return@repeat
            val name = String(data, start, separator - start, Charsets.US_ASCII).uppercase(Locale.ROOT)
            if (name !in fields) return@repeat
            val value = String(data, separator + 1, start + length - separator - 1, Charsets.UTF_8)
            val text = usableLyrics(value) ?: return@repeat
            if (parseLyrics(text).synced) return text
            if (plain == null) plain = text
        }
        return plain
    }
}
