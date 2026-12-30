package studio.audio

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * For a single AAC track with an index at EOF, feed a fast-start view to a
 * non-seekable decoder. The editor always saves the original stream verbatim.
 * One small conditional range at most. All other layouts follow the ordinary
 * path, including a local decode if the demuxer needs to seek.
 */
internal class Mp4Stream private constructor(
    private val insert: Long,
    private val tail: Long,
    private val index: ByteArray,
    private val relocated: ByteArray,
    val endFrame: Long
) {
    /** Compare the server's actual trailing bytes even if FFmpeg has exited. */
    fun verify(offset: Long, bytes: ByteArray, count: Int) {
        if (offset + count <= tail) return
        val from = maxOf(0L, tail - offset).toInt()
        for (i in from until count) {
            val at = offset + i - tail
            check(at in 0 until index.size.toLong() && bytes[i] == index[at.toInt()]) {
                localText("Сервер изменил индекс M4A. Откройте трек заново", "The server changed the M4A index. Reopen this track", "Сервер змінив індекс M4A. Відкрийте трек знову")
            }
        }
    }

    /** Source order: prefix, mdat, moov. Pipe order: prefix, adjusted moov, mdat. */
    fun write(out: OutputStream, offset: Long, bytes: ByteArray, count: Int) {
        if (offset >= tail) return
        val n = minOf(count.toLong(), tail - offset).toInt()
        if (offset <= insert && insert < offset + n) {
            val first = (insert - offset).toInt()
            out.write(bytes, 0, first)
            out.write(relocated)
            out.write(bytes, first, n - first)
        } else out.write(bytes, 0, n)
    }

    companion object {
        private const val HEAD = 65536
        private const val MAX_INDEX = 512 * 1024

        fun probe(input: BufferedInputStream, length: Long, fetch: (Long) -> ByteArray?): Mp4Stream? {
            // Avoid an extra round trip for small files.
            if (length < 128 * 1024) return null
            input.mark(HEAD + 16)
            try {
                val data = DataInputStream(input)
                var offset = 0L
                repeat(24) { i ->
                    if (offset > HEAD || length - offset < 8) return null
                    val word = data.readInt().toLong() and 0xffffffffL
                    val type = data.readInt()
                    if (i == 0 && type != 0x66747970) return null // ftyp
                    val header = if (word == 1L) 16 else 8
                    val size = if (word == 1L) data.readLong() else word
                    if (size < header || size > length - offset) return null
                    if (type == 0x6d646174) { // mdat
                        val tail = offset + size
                        if (length - tail !in 16..MAX_INDEX.toLong() || length - tail > size) return null
                        val bytes = fetch(tail) ?: return null
                        if (bytes.size.toLong() != length - tail) return null
                        val movie = Mp4Audio.Box(bytes, 0, bytes.size).child("moov") ?: return null
                        if (movie.size != bytes.size - 8) return null
                        val end = Mp4Audio.aacEnd(movie, requirePadding = false) ?: return null
                        val relocated = move(movie, offset + header, tail) ?: return null
                        return Mp4Stream(offset, tail, bytes, relocated, end)
                    }
                    if (i > 0 && type != 0x66726565 && type != 0x77696465 &&
                        type != 0x736b6970) return null // free, wide, skip
                    if (offset + size > HEAD || data.skipBytes(size.toInt() - header) != size.toInt() - header)
                        return null
                    offset += size
                }
                return null
            } catch (_: EOFException) {
                return null
            } finally {
                input.reset()
            }
        }

        /** Verify that every byte belongs to a contiguous chunk of this one
         * self-contained audio track. Never modify caller-provided metadata. */
        private fun move(movie: Mp4Audio.Box, first: Long, end: Long): ByteArray? {
            val minf = movie.child("trak")?.child("mdia")?.child("minf") ?: return null
            val dref = minf.child("dinf")?.child("dref") ?: return null
            val url = dref.child("url ", 8) ?: return null
            if (dref.size != 20 || dref.int(4) != 1 || url.size != 4 || url.int(0) != 1) return null
            val stbl = minf.child("stbl") ?: return null
            val small = stbl.child("stco")
            val large = stbl.child("co64")
            if (small != null && large != null) return null
            val offsets = small ?: large ?: return null
            val stride = if (small == null) 8 else 4
            if (offsets.size < 8 || offsets.int(0) != 0) return null
            val chunks = offsets.int(4)
            if (chunks <= 0 || offsets.size.toLong() != 8L + chunks * stride.toLong()) return null
            val map = stbl.child("stsc") ?: return null
            if (map.size < 20 || map.int(0) != 0 || map.int(8) != 1) return null
            val rows = map.int(4)
            if (rows !in 1..chunks || map.size != 8 + rows * 12) return null
            val sizes = stbl.child("stsz") ?: return null
            if (sizes.size < 12 || sizes.int(0) != 0) return null
            val fixed = sizes.int(4)
            val samples = sizes.int(8)
            if (fixed < 0 || samples <= 0 || sizes.size.toLong() !=
                (if (fixed == 0) 12L + samples * 4L else 12L)) return null

            val result = movie.bytes.copyOf()
            val out = ByteBuffer.wrap(result)
            var cursor = first
            var read = 0
            var row = 0
            for (chunk in 1..chunks) {
                if (row + 1 < rows && map.int(20 + row * 12) == chunk) row++
                if (map.int(16 + row * 12) != 1) return null
                val count = map.int(12 + row * 12)
                if (count !in 1..samples - read) return null
                val pos = 8 + (chunk - 1) * stride
                val old = if (stride == 8) offsets.long(pos) else offsets.int(pos).toLong() and 0xffffffffL
                if (old != cursor || old > Long.MAX_VALUE - result.size) return null
                val relocated = old + result.size
                if (stride == 8) out.putLong(offsets.start + pos, relocated)
                else {
                    if (relocated > 0xffffffffL) return null
                    out.putInt(offsets.start + pos, relocated.toInt())
                }
                if (fixed > 0) {
                    val bytes = count * fixed.toLong()
                    if (bytes > end - cursor) return null
                    cursor += bytes
                } else for (packet in read until read + count) {
                    val bytes = sizes.int(12 + 4 * packet)
                    if (bytes <= 0 || bytes > end - cursor) return null
                    cursor += bytes
                }
                read += count
            }
            return result.takeIf { cursor == end && read == samples && row + 1 == rows }
        }
    }
}
