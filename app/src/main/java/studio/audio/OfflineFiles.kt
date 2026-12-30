package studio.audio

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal const val OFFLINE_RESERVE = 128L * 1024L * 1024L

// Never put a title, URL, service identifier or credential in a filesystem path.
internal fun offlineKey(id: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
    val hex = "0123456789abcdef"
    return buildString(64) {
        for (byte in digest) {
            val value = byte.toInt() and 255
            append(hex[value shr 4])
            append(hex[value and 15])
        }
    }
}

/** App-private copies of compressed originals. A completed file is immutable.
 * Work and final files share a directory, so a failed copy can never replace a good one. */
internal class OfflineFiles(
    private val dir: File, private val free: () -> Long = { dir.usableSpace }
) {
    private val keyPattern = Regex("[0-9a-f]{64}")
    private fun path(key: String): File {
        require(keyPattern.matches(key))
        return File(dir, "$key.audio")
    }

    /** Called once before any writes. Retain complete files across restarts. */
    fun scan(): Map<String, Long> = buildMap {
        for (file in dir.listFiles().orEmpty()) {
            val key = file.name.substringBefore('.')
            if (!keyPattern.matches(key) || !file.isFile) continue
            when (file.extension) {
                "part" -> file.delete()
                "audio" -> if (file.name == "$key.audio") {
                    val bytes = file.length()
                    if (bytes > 0) put(key, bytes) else file.delete()
                }
            }
        }
    }

    fun find(key: String, bytes: Long): File? =
        path(key).takeIf { bytes > 0 && it.isFile && it.length() == bytes }

    fun remove(key: String): Boolean {
        val file = path(key)
        return !file.exists() || file.delete()
    }

    private fun ensureSpace(bytes: Long) {
        require(bytes <= free() - OFFLINE_RESERVE) { localText("Недостаточно места для офлайн-копии", "Not enough space for an offline copy", "Недостатньо місця для офлайн-копії") }
    }

    suspend fun receive(
        target: File, stream: InputStream, expected: Long,
        progress: suspend (Long, Long) -> Unit
    ) {
        require(expected != 0L) { localText("Сервер прислал пустой файл", "The server returned an empty file", "Сервер повернув порожній файл") }
        ensureSpace(expected.coerceAtLeast(1L))
        val buffer = ByteArray(128 * 1024)
        var written = 0L
        var checkAt = 0L
        val context = currentCoroutineContext()
        target.outputStream().use { out ->
            while (true) {
                context.ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                require(count > 0) { localText("Не удалось получить аудио", "Couldn’t retrieve audio", "Не вдалося отримати аудіо") }
                if (written >= checkAt) {
                    ensureSpace((expected - written).coerceAtLeast(count.toLong()))
                    checkAt = written + 1024L * 1024L
                }
                written += count
                require(expected < 0L || written <= expected) { localText("Изменился размер файла", "File size has changed", "Розмір файлу змінився") }
                out.write(buffer, 0, count)
                progress(written, expected)
            }
            require(written > 0) { localText("Пустой аудиофайл", "Empty audio file", "Порожній аудіофайл") }
            require(expected < 0L || written == expected) { localText("Файл получен не полностью", "Incomplete download", "Завантаження не завершено") }
            context.ensureActive()
            out.fd.sync()
        }
    }

    suspend fun save(
        key: String, original: File?,
        download: suspend (File) -> Unit
    ): Long {
        val final = path(key)
        check(dir.isDirectory || dir.mkdirs()) { localText("Не удалось открыть хранилище аудио", "Couldn’t access audio storage", "Немає доступу до сховища аудіо") }
        val tmp = File.createTempFile("$key.", ".part", dir)
        try {
            if (original != null && original.isFile && original.length() > 0) {
                // Both files live on the private volume. Removing the editor's
                // copy later only unlinks that name, even if a link was made.
                val linked = try {
                    Files.delete(tmp.toPath())
                    Files.createLink(tmp.toPath(), original.toPath())
                    true
                } catch (_: IOException) {
                    false
                } catch (_: UnsupportedOperationException) {
                    false
                }
                if (!linked) {
                    original.inputStream().use { receive(tmp, it, original.length()) { _, _ -> } }
                }
            } else download(tmp)
            val bytes = tmp.length()
            require(bytes > 0) { localText("Файл получен не полностью", "Incomplete download", "Завантаження не завершено") }
            currentCoroutineContext().ensureActive()
            Files.move(tmp.toPath(), final.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return bytes
        } finally {
            tmp.delete()
        }
    }
}
