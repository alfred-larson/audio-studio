package studio.audio

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val COVER_JPEG_LIMIT = 2 * 1024 * 1024
private val digestId = Regex("[0-9a-f]{64}")
internal fun coverId(value: String?) = value?.takeIf { digestId.matches(it) }

/** Projects and the live editor can reference the same normalized JPEG.
 * Keys contain no provider URI, photo identifier, or original filename. */
internal class CoverFiles(private val directory: File) {
    private fun checksum(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data)
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

    @Synchronized fun store(jpeg: ByteArray): String {
        require(jpeg.size in 4..COVER_JPEG_LIMIT && jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte())
        val key = checksum(jpeg)
        require(directory.isDirectory || directory.mkdirs())
        val output = File(directory, "$key.jpg")
        if (read(key) != null) {
            output.setLastModified(System.currentTimeMillis())
            return key
        }
        val scratch = File.createTempFile("cover-", ".part", directory)
        try {
            FileOutputStream(scratch).use {
                it.write(jpeg)
                it.fd.sync()
            }
            Files.move(scratch.toPath(), output.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return key
        } finally {
            scratch.delete()
        }
    }

    @Synchronized fun read(key: String): ByteArray? {
        if (coverId(key) == null) return null
        val file = File(directory, "$key.jpg")
        if (!file.isFile || file.length() !in 4L..COVER_JPEG_LIMIT.toLong()) return null
        return runCatching { file.readBytes() }.getOrNull()?.takeIf { checksum(it) == key }
    }

    /** At startup only. Be conservative with failed project scans and give
     * an interrupted photo picker a day to reopen its unfinished draft. */
    @Synchronized fun clean(keep: Set<String>, now: Long = System.currentTimeMillis()) {
        val cutoff = now - 24 * 60 * 60 * 1000L
        for (file in directory.listFiles().orEmpty()) {
            if (!file.isFile || file.lastModified() >= cutoff) continue
            val key = coverId(file.nameWithoutExtension)
            if (file.name.startsWith("cover-") && file.extension == "part" ||
                file.extension == "jpg" && key != null && key !in keep) file.delete()
        }
    }
}
