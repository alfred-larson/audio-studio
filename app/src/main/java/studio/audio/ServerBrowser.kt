package studio.audio

import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Explicit opt-in. Access is read on first open, never while typing a query
 * in another provider. Album detail has its own request and back stack. */
internal class ServerBrowser(
    private val scope: CoroutineScope,
    private val links: LinkVault,
    private val client: CatalogClient,
    private val connectionChanged: () -> Unit,
    val jellyfin: Boolean = false
) {
    var visible by mutableStateOf(false)
        private set
    var access by mutableStateOf<PersonalServer?>(null)
        private set
    var challenge by mutableStateOf<JellyCode?>(null)
        private set
    var editing by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set
    var connectionError by mutableStateOf<String?>(null)
        private set
    var input by mutableStateOf("")
        private set
    var query by mutableStateOf(ServerQuery(ServerSection.ALBUMS))
        private set
    var page by mutableStateOf(ServerPage())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set
    var collection by mutableStateOf<ServerCollection?>(null)
        private set
    var loadingDetails by mutableStateOf(false)
        private set
    var detail by mutableStateOf<ServerPage?>(null)
        private set
    var detailError by mutableStateOf<String?>(null)
        private set

    private var initialized = false
    private var searching: Job? = null
    private var opening: Job? = null
    private var incoming = ""

    fun enter(term: String) {
        visible = true
        incoming = term.trim()
        if (connecting) return
        if (!initialized) {
            connectOperation {
                access = if (jellyfin) links.jellyfin() else links.connection()
                initialized = true
                if (visible) showSource()
            }
        } else showSource()
    }

    private fun showSource() {
        editing = access == null
        if (editing) return
        val term = incoming
        incoming = ""
        if (term.isNotBlank()) {
            edit(term)
            submit()
        } else if (revision == 0) select(ServerSection.ALBUMS)
    }

    fun back() {
        when {
            challenge != null && !connecting -> cancelChallenge()
            editing && access != null -> {
                editing = false
                connectionError = null
            }
            collection != null -> closeDetails()
            else -> leave()
        }
    }

    fun leave() {
        visible = false
        incoming = ""
        if (challenge != null) cancelChallenge()
    }

    fun cancelChallenge() {
        challenge = null
        connectionError = null
    }

    fun settings() {
        connectionError = null
        editing = true
    }

    private fun connectOperation(operation: suspend () -> Unit) {
        if (connecting) return
        connecting = true
        connectionError = null
        scope.launch {
            try {
                operation()
            } catch (e: Exception) {
                connectionError = catalogError(e)
                editing = true
            } finally {
                connecting = false
            }
        }
    }

    fun initiate(address: String) {
        if (!jellyfin || access != null || challenge != null) return
        connectOperation {
            val result = client.initiate(JellyPortal.create(address, BuildConfig.VERSION_NAME))
            if (visible && editing) challenge = result
        }
    }

    fun authorize() {
        val code = challenge ?: return
        connectOperation {
            val proposed = client.authenticate(code)
            try {
                links.saveJellyfin(proposed)
                connectionChanged()
            } catch (e: Exception) {
                challenge = null
                endSession(proposed)
                throw e
            }
            challenge = null
            clearResults()
            initialized = true
            access = proposed
            editing = false
            if (visible) showSource()
        }
    }

    private suspend fun endSession(previous: JellyServer) = try {
        withTimeoutOrNull(4500) { client.logout(previous); true } ?: false
    } catch (e: Exception) {
        kotlin.coroutines.coroutineContext.ensureActive()
        false
    }

    fun connect(address: String, key: String) {
        if (jellyfin) return
        connectOperation {
            val proposed = ServerAccess.create(address, key)
            client.ping(proposed)
            links.saveConnection(proposed)
            connectionChanged()
            clearResults()
            initialized = true
            access = proposed
            editing = false
            if (visible) showSource()
        }
    }

    fun disconnect() {
        connectOperation {
            val previous = access
            if (jellyfin) links.saveJellyfin(null) else links.saveConnection(null)
            connectionChanged()
            clearResults()
            initialized = true
            access = null
            challenge = null
            editing = true
            incoming = ""
            if (previous is JellyServer && !endSession(previous)) {
                connectionError = appText(R.string.ui_connection_removed_from_this_device_end_the)
            }
        }
    }

    private fun clearResults() {
        closeDetails()
        searching?.cancel()
        query = ServerQuery(ServerSection.ALBUMS)
        page = ServerPage()
        error = null
        input = ""
        busy = false
        revision = 0
    }

    fun edit(text: String) {
        input = text.take(180)
    }

    fun showMatches(found: ServerLookup.Attempt) {
        val reply = found.result.value.page ?: return
        if (connecting || jellyfin != (found.source.kind == ServerKind.JELLY)) return
        clearResults()
        visible = true
        editing = false
        initialized = true
        access = found.source.target
        query = found.query
        input = query.term
        page = reply
        revision++
    }

    fun submit() {
        val term = input.trim()
        if (term.isNotBlank()) load(ServerQuery(ServerSection.TRACKS, term))
    }

    fun select(section: ServerSection) {
        input = ""
        load(ServerQuery(section))
    }

    fun more() {
        if (busy) return
        val offset = page.next ?: if (error != null) 0 else return
        load(query.copy(offset = offset))
    }

    private fun load(request: ServerQuery) {
        val target = access ?: return
        closeDetails()
        searching?.cancel()
        if (request.offset == 0) {
            page = ServerPage()
            revision++
        }
        query = request
        busy = true
        error = null
        searching = scope.launch {
            try {
                val result = client.browse(target, request)
                ensureActive()
                page = if (request.offset == 0) result else page.append(result)
            } catch (e: Exception) {
                ensureActive()
                error = catalogError(e)
            }
            busy = false
        }
    }

    fun open(item: ServerCollection) {
        if (access == null) return
        closeDetails()
        collection = item
        moreDetails()
    }

    fun moreDetails() {
        val target = access ?: return
        val item = collection ?: return
        if (loadingDetails) return
        val before = detail
        val offset = before?.next ?: if (before == null) 0 else return
        val request = query.copy(collection = item, offset = offset)
        detailError = null
        loadingDetails = true
        opening = scope.launch {
            try {
                val result = client.browse(target, request)
                ensureActive()
                detail = before?.append(result) ?: result
            } catch (e: Exception) {
                ensureActive()
                detailError = catalogError(e)
            }
            loadingDetails = false
        }
    }

    private fun closeDetails() {
        opening?.cancel()
        loadingDetails = false
        collection = null
        detail = null
        detailError = null
    }
}
