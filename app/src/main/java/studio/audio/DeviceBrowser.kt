package studio.audio

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore.Audio.Media as Songs
import androidx.compose.runtime.*
import kotlinx.coroutines.*

/** Device results live in memory. The permission prompt belongs to the device
 * page, never the main search. Only an explicit save writes to LibraryShelf. */
internal class DeviceBrowser(private val app: Context, private val scope: CoroutineScope) {
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    private val preferences = app.getSharedPreferences("audio-studio", Context.MODE_PRIVATE)
    var inSearch by mutableStateOf(preferences.getBoolean("search_device_music", true))
        private set
    var revision by mutableIntStateOf(0)
        private set

    fun fileDeleted() {
        revision++
        clear()
        if (visible) checkPermission()
    }

    fun toggleSearch() {
        inSearch = !inSearch
        preferences.edit().putBoolean("search_device_music", inSearch).apply()
    }

    /** This job belongs to the visible search screen. It cannot change the
     * user's sort order, filters or the navigation stack of the device page. */
    suspend fun forSearch(): DeviceIndex? {
        fun allowed() = inSearch && app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (!allowed()) return null
        return try {
            scan(onlyMusic = true).takeIf { allowed() }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    var granted by mutableStateOf(false)
        private set
    var visible by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var index by mutableStateOf<DeviceIndex?>(null)
        private set
    var error by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var tab by mutableStateOf(DeviceTab.TRACKS)
        private set
    var sort by mutableStateOf(DeviceSort.RECENT)
    var includeOther by mutableStateOf(false)
        private set
    var selection by mutableStateOf<DeviceGroup?>(null)
        private set
    private var previousQuery = ""
    private var loading: Job? = null

    fun enter(term: String) {
        visible = true
        tab = DeviceTab.TRACKS
        query = term.trim()
        selection = null
        includeOther = false
        checkPermission()
    }

    fun checkPermission() {
        granted = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (!granted) clear()
        else if (visible && !busy && index == null && !error) refresh()
    }

    fun back() {
        if (selection != null) {
            query = previousQuery
            selection = null
        } else leave()
    }

    fun leave() {
        visible = false
        clear()
    }

    fun group(value: DeviceGroup) {
        previousQuery = query
        query = ""
        selection = value
    }

    fun select(value: DeviceTab) {
        if (selection != null) back()
        tab = value
    }

    fun showOther(enabled: Boolean) {
        if (selection != null) back()
        includeOther = enabled
    }

    private fun clear() {
        loading?.cancel()
        index = null
        selection = null
        error = false
        busy = false
    }

    fun refresh() {
        if (!visible || !granted || busy) return
        if (selection != null) back()
        busy = true
        error = false
        loading = scope.launch {
            try {
                index = scan()
            } catch (e: Exception) {
                ensureActive()
                granted = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
                error = granted
                index = null
            }
            busy = false
        }
    }

    private suspend fun scan(onlyMusic: Boolean = false): DeviceIndex = withContext(Dispatchers.IO) {
        val signal = CancellationSignal()
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { signal.cancel() }
        }
        try {
            val collection = Songs.EXTERNAL_CONTENT_URI
            val projection = buildList {
                addAll(listOf(Songs._ID, Songs.DISPLAY_NAME, Songs.TITLE, Songs.ARTIST, Songs.ALBUM,
                    Songs.DURATION, Songs.DATE_ADDED, Songs.ALBUM_ID, Songs.TRACK, Songs.IS_MUSIC))
                if (Build.VERSION.SDK_INT >= 29) add(Songs.RELATIVE_PATH)
            }.toTypedArray()
            val found = ArrayList<DeviceSong>()
            val filter = if (onlyMusic) "${Songs.IS_MUSIC} != 0" else null
            val rows = checkNotNull(app.contentResolver.query(collection, projection, filter, null, null, signal))
            rows.use {
                val path = if (Build.VERSION.SDK_INT >= 29) rows.getColumnIndex(Songs.RELATIVE_PATH) else -1
                while (rows.moveToNext()) {
                    ensureActive()
                    val id = rows.getLong(0)
                    if (id <= 0L) continue
                    found.add(DeviceSong.read(
                        ContentUris.withAppendedId(collection, id).toString(),
                        rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4),
                        if (path < 0) null else rows.getString(path), rows.getLong(5), rows.getLong(6),
                        rows.getLong(7), rows.getInt(8), rows.getInt(9) != 0
                    ))
                }
            }
            DeviceIndex(found)
        } finally {
            watcher.cancel()
        }
    }
}
