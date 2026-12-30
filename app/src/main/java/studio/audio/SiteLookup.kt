package studio.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.InterruptedIOException

internal enum class SiteIssue { TIMEOUT, FAILED, CANCELED }

internal val soundCloudRetryLabel get() = localText(
    "Повторяем запрос к SoundCloud…", "Retrying SoundCloud…", "Повторюємо запит до SoundCloud…"
)

internal data class SiteReply(
    val rows: List<SiteTrack> = emptyList(),
    val next: Int? = 0,
    val loading: Boolean = false,
    val retrying: Boolean = false,
    val issue: SiteIssue? = null
)

/** Each site owns its own timeout, retry and pagination. The existing YouTube
 * search still owns its video IDs, continuations and preview/download state. */
internal class SiteLookup(
    private val scope: CoroutineScope,
    private val soundCloud: suspend (String, Int) -> SitePage,
    private val bandcamp: suspend (String) -> SitePage = BandcampSearch::search,
    private val timeoutMs: Long = 36_000L
) {
    var attempts by mutableStateOf(emptyList<Attempt>())
        private set

    inner class Attempt(val site: SearchSite, private val term: String) {
        private var job: Job? = null
        var reply by mutableStateOf(SiteReply())
            private set

        fun load() {
            val current = reply
            val offset = current.next ?: return
            if (this !in attempts || current.loading) return
            reply = current.copy(loading = true, issue = null)
            job = scope.launch {
                // A cold scsearch unpacks yt-dlp and does two additional
                // network round trips. Pages after the first reuse its cache.
                val limit = if (site == SearchSite.SOUNDCLOUD && offset == 0) timeoutMs
                            else minOf(timeoutMs, 23_000L)
                val page = try {
                    when (site) {
                        SearchSite.SOUNDCLOUD -> soundCloudRequest(limit, onRetry = {
                            reply = reply.copy(retrying = true)
                        }) { soundCloud(term, offset) }
                        SearchSite.BANDCAMP -> withTimeoutOrNull(limit) { bandcamp(term) }
                        SearchSite.YOUTUBE -> error("YouTube has its own search")
                    }
                } catch (e: Exception) {
                    ensureActive()
                    reply = current.copy(issue = if (e is InterruptedIOException) SiteIssue.TIMEOUT else SiteIssue.FAILED)
                    return@launch
                }
                ensureActive()
                if (page == null) {
                    reply = current.copy(issue = SiteIssue.TIMEOUT)
                } else {
                    val rows = (current.rows + page.tracks).distinctBy { it.id }
                    val next = page.nextOffset?.takeIf { it > offset && rows.size > current.rows.size }
                    reply = SiteReply(rows, next)
                }
            }
        }

        fun cancel() {
            job?.cancel()
            if (reply.loading) reply = reply.copy(loading = false, retrying = false, issue = SiteIssue.CANCELED)
        }
    }

    fun clear() {
        attempts.forEach { it.cancel() }
        attempts = emptyList()
    }

    fun submit(term: String, sites: Set<SearchSite>) {
        clear()
        val text = SearchInput().edit(term).submit().submitted ?: return
        attempts = SearchSite.entries.filter { it in sites && it != SearchSite.YOUTUBE }.map { Attempt(it, text) }
        attempts.forEach { it.load() }
    }
}
