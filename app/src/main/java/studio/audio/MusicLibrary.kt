package studio.audio

import android.content.Context
import android.content.Intent
import android.net.Uri

import android.provider.DocumentsContract
import android.provider.OpenableColumns

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class MusicLibrary(private val context: Context) {

    private val resolver = context.contentResolver

    private val preferences = context.getSharedPreferences("audio-library-v3", Context.MODE_PRIVATE)

    private val history = context.getSharedPreferences("audio-recent-v1", Context.MODE_PRIVATE)
    private var savedPreview: List<LibraryTrack>? = null

    internal suspend fun recent(book: MusicBook) = withContext(Dispatchers.IO) {
        ListeningHistory.read(history.getString("history", null), book.byId.keys)
    }

    internal fun saveRecent(recent: ListeningHistory) {
        history.edit().putString("history", recent.serialize()).apply()
    }

    private val extensions = setOf(
        "mp3", "flac", "wav", "ogg", "opus", "aac", "m4a",
        "aiff", "aif", "alac", "webm", "wma", "amr", "mka"
    )

    fun retain(uri: Uri, allowDelete: Boolean = false): Boolean {
        // Preserve the write grant returned for an individual local document,
        // including Create Document. Never broaden permission for a folder.
        val file = if (allowDelete) TrackFileId.read(uri.toString()) else null
        if (file != null && !file.media && runCatching {
                resolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }.isSuccess) return true
        return runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        }.getOrDefault(false)
    }

    suspend fun file(uri: Uri): LibraryTrack = withContext(Dispatchers.IO) {
        val name = resolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: "Audio"

        LibraryTrack(uri = uri.toString(), name = name)
    }

    suspend fun scanFolder(tree: Uri): List<LibraryTrack> = withContext(Dispatchers.IO) {
        val result = ArrayList<LibraryTrack>()
        val queue = ArrayDeque<Pair<String, String>>()
        val visited = HashSet<String>()

        queue.addLast(DocumentsContract.getTreeDocumentId(tree) to "")

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()

            val (parent, folder) = queue.removeFirst()

            if (!visited.add(parent)) continue

            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)

            resolver.query(children, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    currentCoroutineContext().ensureActive()

                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2).orEmpty()

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        queue.addLast(id to if (folder.isEmpty()) name else "$folder/$name")
                        continue
                    }

                    val extension = name.substringAfterLast(".", "").lowercase()

                    if (!mime.startsWith("audio/") && extension !in extensions) continue

                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

                    result.add(LibraryTrack(uri = uri.toString(), name = name, folder = folder))
                }
            }
        }

        result.sortedWith(
            compareBy<LibraryTrack> { it.folder.lowercase() }.thenBy { it.name.lowercase() }
        )
    }

    // Keep v3's track array readable on an in-place upgrade. Membership and
    // ordering are committed in the same transaction, never as separate files.
    internal suspend fun save(book: MusicBook, tracksChanged: Boolean): Boolean = withContext(Dispatchers.IO) {
        // The large device queue is encoded once per selection. Keep the queue
        // and its order in one atomic commit, separate from the user's tracks.
        val changed = savedPreview !== book.preview
        val resume = if (!changed) !savedPreview.isNullOrEmpty() else
            resumablePreview(book.preview, book.byId.keys)
        val ok = preferences.edit().apply {
            if (tracksChanged) putString("tracks", encodeTracks(book.tracks))
            if (changed) {
                if (resume) putString("preview", encodeTracks(book.preview)) else remove("preview")
            }
            putString("playlists", book.settings(resume))
        }.commit()
        if (ok) savedPreview = if (resume) book.preview else emptyList()
        ok
    }

    internal suspend fun load(): MusicBook = withContext(Dispatchers.IO) {
        val tracks = decodeTracks(preferences.getString("tracks", "[]") ?: "[]")
        val preview = preferences.getString("preview", null)?.let(::decodeTracks).orEmpty()
        MusicBook.read(tracks, preferences.getString("playlists", null), preview).also {
            savedPreview = it.preview
        }
    }
}
