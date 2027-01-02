package studio.audio.stems

import okio.BufferedSource
import okio.buffer
import okio.sink
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val MAX_BYTES = 512L * 1024 * 1024

internal fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(128 * 1024)
    inputStream().use { stream ->
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
    }
    return okio.ByteString.of(*digest.digest()).hex()
}

internal fun File.publish(target: File) {
    Files.move(toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

internal fun File.writeAtomic(value: String) {
    val tmp = File.createTempFile("meta-", ".part", parentFile)
    try {
        tmp.writeText(value)
        tmp.publish(this)
    } finally {
        tmp.delete()
    }
}

// Only stereo PCM returned by the four-output form enters the decoder.
// Permit LIST and other RIFF chunks, but no truncated, floating point or
// multi-data files, even when a server or an archive provided a valid hash.
internal fun File.wavFrames(): Long = RandomAccessFile(this, "r").use { wav ->
    fun le32() = Integer.reverseBytes(wav.readInt()).toLong() and 0xffffffffL
    fun le16() = java.lang.Short.reverseBytes(wav.readShort()).toInt() and 65535
    val bad = BadResult("Invalid stem WAV")
    if (length() !in 48..MAX_BYTES || wav.readInt() != 0x52494646 ||
        le32() + 8 != length() || wav.readInt() != 0x57415645) throw bad
    var format = false
    var samples = 0L
    var chunks = 0
    while (wav.filePointer < length()) {
        if (++chunks > 256) throw bad
        val id = wav.readInt()
        val len = le32()
        val next = wav.filePointer + len + (len and 1L)
        if (next > length()) throw bad
        when (id) {
            0x666d7420 -> {
                if (format || len < 16 || le16() != 1 || le16() != 2 || le32() != 44100L ||
                    le32() != 176400L || le16() != 4 || le16() != 16) throw bad
                format = true
            }
            0x64617461 -> {
                if (!format || samples > 0 || len < 4 || len % 4 != 0L) throw bad
                samples = len / 4
            }
        }
        wav.seek(next)
    }
    if (samples == 0L) throw bad
    samples
}

internal fun copyLimited(data: BufferedSource, size: Long, dest: File, limit: Long, received: (Long) -> Unit) {
    if (size > limit) throw BadResult("Файл дорожки слишком большой.")
    var count = 0L
    dest.sink().buffer().use { sink ->
        while (true) {
            val n = data.read(sink.buffer, 64 * 1024L)
            if (n == -1L) break
            count += n
            if (count > limit) throw BadResult("Файл дорожки слишком большой.")
            sink.emitCompleteSegments()
            received(count)
        }
    }
    if (size >= 0 && count != size) throw IOException("Загрузка дорожки прервана.")
}
