package studio.audio

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** Once, only if a media transfer failed before the first byte. Renew the URL through
 * the ordinary public request. A login prompt, rate limit or metadata refusal is final. */
internal suspend fun <T> youtubeTransfer(
    directory: File,
    renewing: () -> Unit,
    retryDelay: Long = 850L,
    run: suspend () -> T
): T {
    try {
        return run()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        if (youtubeIssue(error.message.orEmpty())?.renewTransfer != true) throw error
        val partials = directory.listFiles()?.filter { it.name.startsWith("raw.") } ?: throw error
        if (partials.any { !it.isFile || it.length() > 0L }) throw error
        for (file in partials) if (!file.delete()) throw error
    }
    renewing()
    delay(retryDelay)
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
