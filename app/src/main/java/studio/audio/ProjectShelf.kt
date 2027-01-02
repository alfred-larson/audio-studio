package studio.audio

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

internal enum class ProjectPage { LIST, SAVE }

internal class ProjectShelf(
    application: Context, private val scope: CoroutineScope, private val audioFiles: AudioFiles
) {
    private val applicationContext = application.applicationContext
    private val files = ProjectFiles(File(application.noBackupFilesDir, "studio-projects"))
    private val lock = Mutex()
    private var transfer: Job? = null
    var progress by mutableIntStateOf(-1)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    var index by mutableStateOf(ProjectIndex(emptyList(), 0))
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var chosen by mutableStateOf<StudioProject?>(null)
        private set
    var page by mutableStateOf<ProjectPage?>(null)
        private set

    init { refresh() }

    fun choose(project: StudioProject?) { chosen = project }

    fun show(next: ProjectPage?) {
        if (busy && next != null) return
        if (ready && !busy) {
            error = null
            notice = null
        }
        page = next
    }

    fun lookup(id: String?) = if (id == null) null else index.byId[id]

    /** Read only the indexed original, on the thumbnail worker pool. */
    suspend fun thumbnail(item: StudioProject, images: CoverImages): Bitmap? {
        val tags = item.session.tags
        if (tags?.includeCover == false) return null
        return try {
            tags?.coverKey?.let { images.preview(it) }
                ?: ArtworkReader.thumbnail(applicationContext, Uri.fromFile(files.audio(item)))
        } catch (_: Exception) { currentCoroutineContext().ensureActive(); null }
    }

    suspend fun forPlayback(track: LibraryTrack): StudioProject {
        val key = track.projectKey ?: error(appText(R.string.ui_invalid_project_entry))
        // A failed initial scan must not keep playback in the loading state.
        // Archives stream to and from external providers. Playing a saved
        // project never needs to wait for an unrelated multi-GB transfer.
        snapshotFlow { !busy || ready && progress >= 0 }.first { it }
        return lookup(key) ?: error(appText(R.string.ui_project_unavailable))
    }

    fun suggestedName(name: String): String {
        val root = projectTitle(name).ifBlank { appText(R.string.ui_my_project) }
        var result = root
        var n = 2
        while (index.projects.any { it.title.equals(result, true) }) {
            val suffix = " · " + n++
            result = projectTitle(root.take(72 - suffix.length)) + suffix
        }
        return result
    }

    fun refresh() = edit({ Unit }, {})

    private fun <T> edit(
        action: suspend () -> T, done: (T) -> Unit, transferError: String? = null
    ) {
        if (busy) return
        busy = true
        error = null
        notice = null
        if (transferError != null) progress = 0
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val (item, updated) = withContext(Dispatchers.IO) {
                    // busy serializes mutations. Only deletion, replacement
                    // and committing a new import need to exclude reads.
                    val result = if (transferError != null) action() else lock.withLock { action() }
                    result to files.scan()
                }
                ready = true
                index = updated
                done(item)
            } catch (e: Exception) {
                ensureActive()
                error = e.message?.takeIf { e is IllegalStateException || e is IllegalArgumentException }
                    ?.takeIf { it.length < 110 && "/" !in it && it.any { c -> c in 'А'..'я' } }
                    ?: transferError ?: appText(R.string.ui_couldnt_update_projects_check_available_storage)
            } finally {
                progress = -1
                busy = false
                transfer = null
            }
        }
        if (transferError != null) transfer = job
        job.start()
    }

    fun cancelTransfer() {
        if (progress in 0..98 && transfer != null) {
            notice = appText(R.string.ui_operation_canceled)
            transfer?.cancel()
        }
    }

    private fun checkDocument(uri: Uri) {
        require(uri.scheme == "content" && uri.authority?.startsWith("studio.audio") == false)
    }

    fun exportArchive(id: String, uri: Uri) {
        val project = lookup(id) ?: return
        edit({
            checkDocument(uri)
            val cover = project.session.tags?.coverKey?.let { audioFiles.covers.backup(it) }
            val file = files.audio(project)
            applicationContext.writeDocument(uri) { out ->
                ProjectArchive.write(out, project, file, cover, audioFiles.stemPacks) { n -> progress = n }
            }
        }, { notice = appText(R.string.ui_saved_a_copy_of_as_a_zip, project.title) }, appText(R.string.ui_couldnt_save_the_zip_check_available_storage))
    }

    fun importArchive(uri: Uri) {
        if (busy || !ready) return
        show(ProjectPage.LIST)
        edit({
            checkDocument(uri)
            val scratch = files.newImport()
            try {
                val input = applicationContext.contentResolver.openInputStream(uri)
                    ?: error(appText(R.string.ui_cant_access_the_archive))
                val copy = input.use {
                    ProjectArchive.read(it, scratch, applicationContext.noBackupFilesDir.usableSpace, audioFiles.stemPacks) { n ->
                        progress = n
                    }
                }
                audioFiles.verifyOffline(scratch)
                currentCoroutineContext().ensureActive()
                copy.cover?.let { check(audioFiles.covers.restore(it) == copy.session.tags?.coverKey) }
                val title = suggestedName(copy.title)
                lock.withLock {
                    files.save(title, copy.session, copy.frames, scratch, preview = copy.preview)
                }
            } finally {
                scratch.delete()
            }
        }, { notice = appText(R.string.ui_restored, it.title) }, appText(R.string.ui_couldnt_read_this_project_check_the_zip))
    }

    fun save(title: String, audio: AudioSource, state: SavedSession, previous: StudioProject?, done: (StudioProject) -> Unit) {
        if (!ready) return
        edit({
            files.save(title, state, audio.frames, audio.original, previous, preview = projectWave(audio.waveform))
        }, done)
    }

    fun delete(project: StudioProject, done: () -> Unit) = edit({ files.delete(project) }, { done() })

    suspend fun input(project: StudioProject): Uri = withContext(Dispatchers.IO) {
        lock.withLock { Uri.fromFile(files.verify(project)) }
    }
}
