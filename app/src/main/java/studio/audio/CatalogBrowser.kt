package studio.audio

import android.content.SharedPreferences
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope

internal class CatalogBrowser(
    scope: CoroutineScope, links: LinkVault, preferences: SharedPreferences,
    val client: CatalogClient = CatalogClient(),
    soundCloud: suspend (String, Int) -> SitePage
) {
    val network = NetworkSearch(scope, links, preferences, client, soundCloud)
    var query by mutableStateOf(SearchInput())
        private set

    fun edit(value: String) {
        val next = query.edit(value)
        if (next.submitted != query.submitted) network.clear()
        query = next
    }

    fun clear() {
        network.clear()
        query = SearchInput()
    }

    fun resetProviders() {
        network.clear()
        query = query.reset()
    }

    fun submit(): Boolean {
        query = query.submit()
        val term = query.submitted ?: return false
        network.submit(term)
        return network.youtube
    }
}
