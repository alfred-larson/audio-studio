package studio.audio

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * One owner per service, shared by the UI and the background job in this process.
 * Public operations run on Main. A concurrent vote or reset wins over a slow refresh.
 */
internal class DiscoveryCache(context: Context, val site: SearchSite) {
    private val name = when (site) {
        SearchSite.YOUTUBE -> "discovery-v1.json"
        SearchSite.SOUNDCLOUD -> "discovery-soundcloud-v1.json"
        SearchSite.BANDCAMP -> "discovery-bandcamp-v1.json"
    }
    private val file = AtomicFile(File(context.noBackupFilesDir, name))
    private val disk = Mutex()
    private val firstLoad = Mutex()
    private var loaded = false
    var state by mutableStateOf(TasteState(), referentialEqualityPolicy())
        private set
    var saveFailed by mutableStateOf(false)
        private set
    @Volatile private var revision = 0L

    suspend fun load(): TasteState = firstLoad.withLock {
        if (!loaded) {
            val value = withContext(Dispatchers.IO) {
                disk.withLock {
                    try {
                        file.openRead().use {
                            if (it.channel.size() > DISCOVERY_MAX_BYTES) TasteState()
                            else decodeTaste(it.bufferedReader().readText(), site)
                        }
                    } catch (_: Exception) {
                        ensureActive()
                        TasteState()
                    }
                }
            }
            if (!loaded) {
                state = value
                loaded = true
            }
        }
        state
    }

    fun publish(value: TasteState, scope: CoroutineScope): Job {
        loaded = true
        state = value
        val number = ++revision
        return scope.launch {
            val success = try {
                withContext(Dispatchers.IO) {
                    disk.withLock {
                        if (revision == number) persist(value)
                    }
                }
                true
            } catch (_: Exception) {
                ensureActive()
                false
            }
            if (revision == number) saveFailed = !success
        }
    }

    private fun persist(value: TasteState) {
        if (value == TasteState()) {
            file.delete()
            return
        }
        var copy = value
        var bytes = encodeTaste(copy).toByteArray()
        while (bytes.size > DISCOVERY_MAX_BYTES && copy.radios.isNotEmpty()) {
            copy = copy.copy(radios = copy.radios.dropLast(5))
            bytes = encodeTaste(copy).toByteArray()
        }
        check(bytes.size <= DISCOVERY_MAX_BYTES)
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}

/** No player, audio downloads or artwork requests are needed to build a mix. */
internal suspend fun buildDiscovery(
    site: SearchSite, library: List<TasteSeed>, state: TasteState, youtube: YoutubeRepository,
    connected: Boolean, peers: List<TasteRadio>, background: Boolean = false,
    onRetry: suspend () -> Unit = {}
): DiscoveryResult = withContext(Dispatchers.Default) {
    val now = System.currentTimeMillis()
    val music = lazy { YoutubeMusicMetadata() }
    val band = lazy { BandcampRadio(background = background) }
    val provider = when (site) {
        SearchSite.YOUTUBE -> RadioLoader { music.value.radio(it, now) }
        SearchSite.SOUNDCLOUD -> SoundCloudRadio(now, youtube::matchSoundCloud, youtube::relatedSoundCloud, onRetry)
        SearchSite.BANDCAMP -> RadioLoader { band.value.radio(it, now) }
    }
    val load = when {
        !connected -> 0
        background -> 1
        else -> null
    }
    try {
        discover(library, state, now = now, loadLimit = load, site = site, peers = peers, fetch = provider)
    } finally {
        if (music.isInitialized()) music.value.close()
        if (band.isInitialized()) band.value.close()
    }
}
