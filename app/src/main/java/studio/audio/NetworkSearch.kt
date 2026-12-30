package studio.audio

import android.content.SharedPreferences
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Account-specific opt-ins are stored in the encrypted vault. A new
 * connection never inherits the previous account's search preferences. */
internal class NetworkSearch(
    private val scope: CoroutineScope,
    private val vault: LinkVault,
    private val preferences: SharedPreferences,
    client: CatalogClient
) {
    private val lookup = ServerLookup(scope, client::browse, ::catalogError)
    private var reading: Job? = null
    private var waiting: String? = null
    var sources by mutableStateOf<List<SearchAccess>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var youtube by mutableStateOf(preferences.getBoolean("search_youtube", true))
        private set
    var results by mutableStateOf(emptyList<ServerLookup.Attempt>())
        private set

    val privateCount get() = sources.orEmpty().count { it.enabled }
    val remoteEnabled get() = youtube || privateCount > 0
    /** Local read only. It never submits the name being typed. */
    fun prepare() {
        if (reading?.isActive == true || sources != null) return
        error = null
        reading = scope.launch {
            try {
                val list = vault.searchAccounts()
                ensureActive()
                sources = list
                waiting?.let { results = lookup.submit(it, list) }
                waiting = null
            } catch (e: Exception) {
                ensureActive()
                error = catalogError(e)
                waiting = null
            }
        }
    }

    fun clear() {
        lookup.clear()
        waiting = null
        results = emptyList()
    }

    fun invalidate() {
        clear()
        reading?.cancel()
        sources = null
        error = null
    }

    suspend fun configure(includeYoutube: Boolean, enabled: Set<ServerKind>) {
        val old = sources.orEmpty()
        if (enabled != old.filter { it.enabled }.map { it.kind }.toSet()) {
            vault.searchSettings(old, enabled)
        }
        // Turning a source on does not send an old search to the new host.
        clear()
        youtube = includeYoutube
        preferences.edit().putBoolean("search_youtube", youtube).apply()
        if (sources === old) sources = old.map { SearchAccess(it.target, it.kind in enabled) }
    }

    fun submit(term: String) {
        clear()
        val list = sources
        if (list == null) {
            waiting = term
            prepare()
        } else results = lookup.submit(term, list)
    }
}
