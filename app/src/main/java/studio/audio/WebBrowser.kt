package studio.audio

import androidx.compose.runtime.*
import kotlinx.coroutines.*

/** Read one folder at a time unless the listener explicitly requests a
 * batch of subfolders. Only metadata and opaque track IDs are kept here. */
internal class WebBrowser(
    private val scope: CoroutineScope,
    private val links: LinkVault,
    private val client: CatalogClient
) {
    var visible by mutableStateOf(false)
        private set
    var access by mutableStateOf<WebFolders?>(null)
        private set
    var editing by mutableStateOf(false)
        private set
    var connecting by mutableStateOf(false)
        private set
    var connectionError by mutableStateOf<String?>(null)
        private set
    var input by mutableStateOf("")
        private set
    var path by mutableStateOf<List<String>>(emptyList())
        private set
    var page by mutableStateOf<WebPage?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    var collection by mutableStateOf<WebCollection?>(null)
        private set
    var includeChildren by mutableStateOf(false)
        private set
    var readingChildren by mutableStateOf(false)
        private set
    var childError by mutableStateOf<String?>(null)
        private set

    private var initialized = false
    private var job: Job? = null
    private val parents = LinkedHashMap<List<String>, WebPage>(6, .75f, true)
    private var fromSearch = ""

    fun enter(term: String) {
        visible = true
        fromSearch = term.trim()
        if (connecting) return
        if (!initialized) {
            configure {
                access = links.web()
                initialized = true
                showSource()
            }
        } else showSource()
    }

    private fun showSource() {
        editing = access == null
        if (editing || !visible) return
        if (fromSearch.isNotBlank()) edit(fromSearch)
        fromSearch = ""
        if (page == null && !busy) open(path, false)
    }

    fun edit(value: String) {
        input = value.take(256)
    }

    fun back() {
        when {
            editing && access != null -> {
                editing = false
                connectionError = null
                if (page == null && !busy) open(path, false)
            }
            !editing && includeChildren -> currentOnly()
            !editing && path.isNotEmpty() -> open(path.dropLast(1))
            else -> leave()
        }
    }

    fun leave() {
        visible = false
        fromSearch = ""
        cancel()
    }

    private fun cancel() {
        job?.cancel()
        job = null
        busy = false
        readingChildren = false
    }

    fun currentOnly() {
        cancel()
        includeChildren = false
    }

    fun stopReading() {
        if (readingChildren) cancel()
    }

    private fun clearChildren() {
        collection = null
        includeChildren = false
        childError = null
    }

    fun browseChildren() {
        if (busy || readingChildren || page == null || editing || !visible) return
        includeChildren = true
        if (collection == null) moreChildren()
    }

    fun moreChildren() {
        val root = page ?: return
        val server = access ?: return
        if (!visible || !includeChildren || busy || readingChildren || editing) return
        val previous = collection
        if (previous != null && !previous.hasMore) return
        readingChildren = true
        childError = null
        job = scope.launch {
            try {
                withContext(Dispatchers.Default) {
                    val snapshot = previous ?: WebCollection.start(root)
                    if (previous == null) withContext(Dispatchers.Main.immediate) { collection = snapshot }
                    snapshot.more({ next -> client.web(server, next) }) { fresh ->
                        withContext(Dispatchers.Main.immediate) { collection = fresh }
                    }
                }
            } catch (e: Exception) {
                ensureActive()
                childError = catalogError(e)
            } finally {
                if (isActive) readingChildren = false
            }
        }
    }

    fun settings() {
        cancel()
        connectionError = null
        editing = true
    }

    private fun configure(operation: suspend () -> Unit) {
        if (connecting) return
        connecting = true
        connectionError = null
        scope.launch {
            try {
                operation()
            } catch (e: Exception) {
                connectionError = catalogError(e)
                if (access == null) editing = true
            } finally {
                connecting = false
            }
        }
    }

    fun connect(address: String, login: String, key: String) = configure {
        val candidate = WebFolders.connect(address, login, key)
        val root = client.web(candidate, emptyList())
        links.saveWeb(candidate)
        reset(candidate, root)
        showSource()
    }

    fun disconnect() = configure {
        links.saveWeb(null)
        fromSearch = ""
        reset(null, null)
        editing = true
    }

    private fun reset(connection: WebFolders?, root: WebPage?) {
        cancel()
        clearChildren()
        initialized = true
        access = connection
        parents.clear()
        path = emptyList()
        page = root
        input = ""
        error = null
    }

    fun enter(folder: WebFolder) = open(path + folder.segment)

    fun refresh() = open(path, resetQuery = false, reload = true)

    private fun open(target: List<String>, resetQuery: Boolean = true, reload: Boolean = false) {
        val server = access ?: return
        cancel()
        clearChildren()
        if (resetQuery) edit("")
        if (target.size > path.size) page?.let { previous ->
            if (previous.tracks.size + previous.folders.size <= 2000) {
                parents[path] = previous
                if (parents.size > 4) parents.remove(parents.keys.first())
            }
        }
        path = target
        error = null
        page = if (reload) null else parents.remove(target)
        if (page != null) return
        busy = true
        job = scope.launch {
            try {
                val result = client.web(server, target)
                ensureActive()
                page = result
            } catch (e: Exception) {
                ensureActive()
                error = catalogError(e)
            } finally {
                if (isActive) busy = false
            }
        }
    }
}
