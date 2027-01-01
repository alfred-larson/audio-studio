package studio.audio

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

internal val mediaHttpStatus = Regex("""(?i)\b(?:HTTP(?:/\d(?:\.\d)?)?(?: error)?|response code)[: ]+([45]\d\d)\b""")
internal val temporaryNetworkError = Regex(
    """(?i)timed? out|timeout|connection (?:reset|refused|aborted|failed)|remote end closed|temporary failure|network is unreachable|unexpected eof|broken pipe|incomplete ?read|content too short|connection closed|connection lost"""
)
internal fun retryableStatus(code: Int) = when (code) {
    408, 500, 502, 503, 504 -> true
    else -> false
}

private fun canRetryMedia(error: Exception, downloading: Boolean): Boolean {
    if (error is javax.net.ssl.SSLException || error is CancellationException) return false
    val message = error.message.orEmpty()
    val reason = message.lowercase()
    // A login challenge, permission error or quota takes precedence over an earlier
    // warning in the same extractor log. Numeric IDs are not HTTP status codes.
    if (listOf("private track", "premium", "preview only", "drm", "geo restricted", "not authorized",
            "retry-after", "too many requests", "certificate verify", "no space left").any { it in reason }) return false
    val issue = youtubeIssue(message)
    if (issue?.openVideo == true && !issue.renewTransfer) return false
    val codes = mediaHttpStatus.findAll(message).map { it.groupValues[1].toInt() }.toList()
    if (codes.isNotEmpty()) return codes.all { retryableStatus(it) || it == 403 && downloading && issue?.renewTransfer == true }
    return (downloading && issue?.renewTransfer == true) || error is java.net.SocketTimeoutException ||
        error is java.net.SocketException || error is java.io.EOFException || temporaryNetworkError.containsMatchIn(message)
}

/** Re-resolve once on a transient start failure. After the first byte the native
 * downloader owns byte ranges and fragment retries. Never join two different formats. */
internal suspend fun <T> mediaTransfer(
    directory: File? = null,
    renewing: () -> Unit = {},
    retryDelay: Long = 650L,
    run: suspend () -> T
): T {
    try {
        return run()
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        if (!canRetryMedia(error, downloading = directory != null)) throw error
        if (directory != null) {
            val partials = directory.listFiles()?.filter { it.name.startsWith("raw.") } ?: throw error
            if (partials.any { !it.isFile || it.length() > 0L && !it.name.endsWith(".ytdl") }) throw error
            for (file in partials) if (!file.delete()) throw error
        }
    }
    renewing()
    delay(retryDelay)
    currentCoroutineContext().ensureActive()
    return run()
}

/**
 * One budget across initialization, the initial request and any format fallback.
 * A log line about retries or a new fragment does not demonstrate progress.
 * Only actual output growth extends the deadline.
 */
internal suspend fun <T> awaitYoutube(
    output: File? = null,
    waitMs: Long = 24_000L,
    pollMs: Long = 1_000L,
    clock: () -> Long = { System.nanoTime() / 1_000_000L },
    site: SearchSite = SearchSite.YOUTUBE,
    block: suspend () -> T
): T = coroutineScope {
    val timeout = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
        var lastSize = 0L
        var lastChange = clock()
        while (true) {
            val remaining = waitMs - (clock() - lastChange)
            check(remaining > 0) {
                when {
                    site != SearchSite.YOUTUBE -> "${site.label} timeout"
                    output == null -> localText("YouTube не отвечает. Проверьте соединение и повторите попытку.", "YouTube isn’t responding. Check your connection and try again.", "YouTube не відповідає. Перевірте з’єднання й повторіть спробу.")
                    lastSize == 0L -> (when (StudioLanguage.current) { StudioLanguage.EN -> "YouTube didn’t start the transfer within ${waitMs / 1000} s. Try again."; StudioLanguage.UK -> "YouTube не почав передавання аудіо за ${waitMs / 1000} с. Повторіть спробу."; StudioLanguage.RU -> "YouTube не начал передачу аудио за ${waitMs / 1000} с. Повторите попытку." })
                    else -> (when (StudioLanguage.current) { StudioLanguage.EN -> "Download interrupted. No data from YouTube for ${waitMs / 1000} s."; StudioLanguage.UK -> "Завантаження перервано. Від YouTube немає даних уже ${waitMs / 1000} с."; StudioLanguage.RU -> "Загрузка прервалась. От YouTube нет данных ${waitMs / 1000} с." })
                }
            }
            delay(if (output == null) remaining else minOf(remaining, pollMs))
            if (output != null) {
                val size = output.listFiles()?.maxOfOrNull { file ->
                    if (file.name.startsWith("raw.") && !file.name.endsWith(".ytdl")) file.length() else 0L
                } ?: 0L
                if (size > lastSize) {
                    lastSize = size
                    lastChange = clock()
                }
            }
        }
    }
    try {
        block()
    } finally {
        timeout.cancel()
    }
}
