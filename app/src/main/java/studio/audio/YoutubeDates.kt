package studio.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val publishedFormat = DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.US)
    .withResolverStyle(ResolverStyle.STRICT)
private val shortDate = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)
private val exactDate = Regex("""\b[A-Z][a-z]{2} \d{1,2}, \d{4}$""")

private fun formattedDate(text: String, format: DateTimeFormatter): String? =
    runCatching { LocalDate.parse(text, format) }.getOrNull()
        ?.takeIf { it.year >= 2005 }?.format(shortDate)

internal fun youtubeUploadDate(text: String) = if (text.length == 8)
    formattedDate(text, DateTimeFormatter.BASIC_ISO_DATE) else null

/** Fetch only YouTube's public publication date, never a playback URL or an estimated year. */
internal suspend fun YoutubeMusicMetadata.publishedOn(id: String): String? {
    require(id.matches(discoveryVideoId))
    val data = call("next", JSONObject().put("videoId", id),
        "contents/twoColumnWatchNextResults/results/results/contents/videoPrimaryInfoRenderer/dateText/simpleText",
        watchInfo = true)
    data.obj("contents", "twoColumnWatchNextResults", "results", "results")
        ?.optJSONArray("contents").objects { row ->
            val label = row.obj("videoPrimaryInfoRenderer", "dateText")
                ?.optString("simpleText", "") ?: return@objects
            // Also covers the "Premiered" and "Streamed live on" forms.
            val date = exactDate.find(label.trim())?.value ?: return@objects
            return formattedDate(date, publishedFormat)
        }
    return null
}

/** Session cache only. Never persist an additional viewing history. */
internal class YoutubeDates(
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    private val get: suspend (String) -> String?
) {
    private val entries = linkedMapOf<String, String?>()
    private val lock = Mutex()
    private var nextRequest = 0L
    private var pausedUntil = 0L

    suspend fun visible(ids: List<String>, show: (String, String) -> Unit) = lock.withLock {
        val needed = ids.distinct().filter { it.matches(discoveryVideoId) }
        for (id in needed) entries[id]?.let { show(id, it) }
        for (id in needed) {
            if (id in entries) continue
            if (now() < pausedUntil) break
            delay(nextRequest - now())
            nextRequest = now() + 550L
            val date = try {
                get(id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val http = error as? DiscoveryHttpError
                val limited = http?.code == 429 || http?.code == 403
                val cooldown = if (limited) 300L else 30L
                pausedUntil = now() + (http?.retrySeconds ?: 0L).coerceIn(cooldown, 3600L) * 1000L
                break
            }
            if (entries.size >= 384) entries.remove(entries.keys.first())
            entries[id] = date
            if (date != null) show(id, date)
        }
    }
}
