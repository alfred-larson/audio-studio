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
    client: CatalogClient,
    soundCloud: suspend (String, Int) -> SitePage
) {
    private val lookup = ServerLookup(scope, client::browse, ::catalogError)
    private val catalogs = SiteLookup(scope, soundCloud)
    val siteResults get() = catalogs.attempts
    private var reading: Job? = null
    private var waiting: String? = null
    var sources by mutableStateOf<List<SearchAccess>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var sites by mutableStateOf(SearchSite.entries.filter {
        preferences.getBoolean(it.preference, it == SearchSite.YOUTUBE)
    }.toSet())
        private set
    val youtube get() = SearchSite.YOUTUBE in sites
    var results by mutableStateOf(emptyList<ServerLookup.Attempt>())
        private set

    val privateCount get() = sources.orEmpty().count { it.enabled }
    val remoteEnabled get() = sites.isNotEmpty() || privateCount > 0
    val onlySite get() = sites.singleOrNull()?.takeIf { privateCount == 0 }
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
        catalogs.clear()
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

    suspend fun configure(selected: Set<SearchSite>, enabled: Set<ServerKind>) {
        val old = sources.orEmpty()
        if (enabled != old.filter { it.enabled }.map { it.kind }.toSet()) {
            vault.searchSettings(old, enabled)
        }
        // Turning a source on does not send an old search to the new host.
        clear()
        sites = selected.toSet()
        val edit = preferences.edit()
        SearchSite.entries.forEach { edit.putBoolean(it.preference, it in sites) }
        edit.apply()
        if (sources === old) sources = old.map { SearchAccess(it.target, it.kind in enabled) }
    }

    fun submit(term: String) {
        clear()
        catalogs.submit(term, sites)
        val list = sources
        if (list == null) {
            waiting = term
            prepare()
        } else results = lookup.submit(term, list)
    }
}
