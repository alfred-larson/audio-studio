package studio.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class ServerKind(val label: String) {
    OPEN("OpenSubsonic"), JELLY("Jellyfin")
}

internal class SearchAccess(val target: PersonalServer, val enabled: Boolean) {
    val kind = when (target) {
        is ServerAccess -> ServerKind.OPEN
        is JellyServer -> ServerKind.JELLY
    }
}

internal data class ServerReply(
    val loading: Boolean = true, val page: ServerPage? = null, val error: String? = null
)

/** An explicit search has its own lifecycle, independent of the currently
 * open provider page. Completed replies stay usable if another host is down. */
internal class ServerLookup(
    private val scope: CoroutineScope,
    private val browse: suspend (PersonalServer, ServerQuery) -> ServerPage,
    private val describe: (Exception) -> String
) {
    inner class Attempt internal constructor(val source: SearchAccess, val query: ServerQuery) {
        private var job: Job? = null
        private val response = MutableStateFlow(ServerReply())
        val result = response.asStateFlow()

        fun load() {
            if (this !in attempts || job?.isActive == true || response.value.page != null) return
            response.value = ServerReply()
            job = scope.launch {
                val answer = try {
                    ServerReply(loading = false, page = browse(source.target, query))
                } catch (e: Exception) {
                    ensureActive()
                    ServerReply(loading = false, error = describe(e))
                }
                ensureActive()
                response.value = answer
            }
        }

        internal fun cancel() { job?.cancel() }
    }

    private var attempts = emptyList<Attempt>()

    fun clear() {
        val old = attempts
        attempts = emptyList()
        old.forEach { it.cancel() }
    }

    fun submit(term: String, sources: List<SearchAccess>): List<Attempt> {
        clear()
        val text = term.trim()
        if (text.isEmpty() || "://" in text || text.any { it.isISOControl() }) return emptyList()
        val query = ServerQuery(ServerSection.TRACKS, text.take(180))
        attempts = sources.filter { it.enabled }.distinctBy { it.kind }.map { Attempt(it, query) }
        attempts.forEach { it.load() }
        return attempts
    }
}
