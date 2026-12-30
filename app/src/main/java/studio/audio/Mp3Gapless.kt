package studio.audio

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException

/**
 * A non-seekable MP3 input can retain encoder padding. Read a valid Xing/LAME
 * duration before decoding so FFmpeg can trim in the source sample rate, before
 * resampling. Leave untagged, inconsistent and concatenated files alone.
 */
internal fun mp3Samples(input: BufferedInputStream, length: Long): Long? {
    val maxTag = 4 * 1024 * 1024
    input.mark(maxTag + 512)
    try {
        val data = DataInputStream(input)
        val header = ByteArray(10)
        data.readFully(header)
        var skipped = 0L
        if (String(header, 0, 3, Charsets.US_ASCII) == "ID3") {
            var tag = 0
            for (i in 6..9) {
                if (header[i] < 0) return null
                tag = (tag shl 7) or header[i].toInt()
            }
            if (tag > maxTag || data.skipBytes(tag) != tag) return null
            skipped = tag + 10L
            data.readFully(header)
        }

        val second = header[1].toInt() and 255
        if (header[0].toInt() != -1 || second and 0xe6 != 0xe2) return null
        val version = (second shr 3) and 3
        if (version == 1) return null
        val mono = (header[3].toInt() and 0xc0) == 0xc0
        val sideInfo = if (version == 3) (if (mono) 17 else 32) else (if (mono) 9 else 17)
        data.skipBytes(4 + sideInfo - header.size)
        val code = data.readInt()
        if (code != 0x58696e67 && code != 0x496e666f) return null // Xing, Info
        val flags = data.readInt()
        if ((flags and 3) != 3 || flags !in 0..15) return null
        val frames = data.readInt()
        val bytes = data.readInt().toLong() and 0xffffffffL
        if (frames <= 0 || bytes <= 0 || (length > 0 && length - skipped - bytes !in 0L..128L)) return null
        if (flags and 4 != 0) data.skipBytes(100)
        if (flags and 8 != 0) data.skipBytes(4)
        data.readFully(header)
        if (String(header, 0, 4, Charsets.US_ASCII) !in setOf("LAME", "Lavc", "Lavf")) return null
        data.skipBytes(21 - header.size)
        val padding = (data.readUnsignedByte() shl 16) or data.readUnsignedShort()
        val delay = padding shr 12
        val end = padding and 4095
        if (end <= 529) return null
        return (frames.toLong() * (if (version == 3) 1152 else 576) - delay - end).takeIf { it > 0 }
    } catch (_: EOFException) {
        return null
    } finally {
        input.reset()
    }
}
