package studio.audio

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Projects keep the compressed source and the edit decisions. No decoded PCM,
 * server keys, URL, Android URI grant or absolute path belongs to a project. */
internal class StudioProject(
    val id: String,
    val title: String,
    val modified: Long,
    val blob: String,
    val bytes: Long,
    val frames: Long,
    val session: SavedSession,
    val preview: IntArray
)

internal class ProjectIndex(val projects: List<StudioProject>, val broken: Int) {
    val byId by lazy { projects.associateBy { it.id } }
    val bytes = projects.distinctBy { it.blob }.sumOf { it.bytes }
}

internal fun projectTitle(raw: String) = raw.mediaLabel(72).trimEnd { it.isHighSurrogate() || it.isWhitespace() }

/** Access is serialized by ProjectShelf. Only manifests reference audio objects.
 * A new manifest is committed last, so a failed update leaves the last save intact. */
internal class ProjectFiles(
    private val dir: File,
    private val space: () -> Long = { dir.usableSpace },
    private val link: (File, File) -> Unit = { new, original -> Files.createLink(new.toPath(), original.toPath()) }
) {
    private val validDigest = Regex("[0-9a-f]{64}")
    private val workFile = Regex("[0-9a-f-]{36}\\.part")
    private val maxManifest = 256 * 1024
    private fun manifest(id: String): File {
        require(projectIdPattern.matches(id))
        return File(dir, "$id.studio")
    }

    private fun source(hash: String): File {
        require(validDigest.matches(hash))
        return File(dir, "$hash.audio")
    }

    private fun temporary() = File(dir, "${UUID.randomUUID()}.part")

    fun newImport(): File {
        check(dir.isDirectory || dir.mkdirs()) { localText("Не удалось создать папку проектов", "Couldn’t create the projects folder", "Не вдалося створити папку проєктів") }
        return temporary().also { check(it.createNewFile()) }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun audio(project: StudioProject): File {
        val original = source(project.blob)
        require(original.isFile && original.length() == project.bytes && project.bytes > 0) {
            localText("Не удалось прочитать оригинал проекта", "Couldn’t read the original project audio", "Не вдалося прочитати оригінальне аудіо проєкту")
        }
        return original
    }

    fun scan(): ProjectIndex {
        if (!dir.exists()) return ProjectIndex(emptyList(), 0)
        val files = checkNotNull(dir.listFiles()) { localText("Нет доступа к проектам", "Can’t access projects", "Немає доступу до проєктів") }
        var invalid = 0
        val entries = buildList {
            for (file in files) {
                if (workFile.matches(file.name)) {
                    file.delete()
                    continue
                }
                if (!file.name.endsWith(".studio")) continue
                try {
                    add(read(file.nameWithoutExtension))
                } catch (_: Exception) {
                    // Preserve damaged entries and their audio; they may be recoverable.
                    invalid++
                }
            }
        }
        return ProjectIndex(entries.sortedByDescending { it.modified }, invalid)
    }

    private fun read(id: String): StudioProject {
        val file = manifest(id)
        require(file.isFile && file.length() in 1..maxManifest.toLong())
        val data = JSONObject(file.readText())
        require(data.getInt("version") == 1 && data.getString("id") == id)
        val title = projectTitle(data.getString("title"))
        val frames = data.getLong("frames")
        require(title.isNotEmpty() && frames in 1L..Long.MAX_VALUE / 8L)
        val session = decodeSession(data.getJSONObject("edit"), frames).copy(
            original = "", pcm = "", projectId = id, track = ""
        )
        require(SoundPreset.validParams(session.params))
        val wave = data.optJSONArray("wave") ?: JSONArray()
        val preview = IntArray(minOf(72, wave.length())) { wave.optInt(it, 0).coerceIn(0, 100) }
        val row = StudioProject(id, title, data.getLong("modified"), data.getString("blob"),
            data.getLong("bytes"), frames, session, preview)
        audio(row)
        return row
    }

    private fun write(row: StudioProject) {
        val edit = encodeSession(row.session)
        val body = JSONObject().apply {
            put("version", 1)
            put("id", row.id)
            put("title", row.title)
            put("modified", row.modified)
            put("blob", row.blob)
            put("bytes", row.bytes)
            put("frames", row.frames)
            put("edit", edit)
            put("wave", JSONArray().also { a -> row.preview.forEach { a.put(it) } })
        }.toString().toByteArray()
        require(body.size <= maxManifest)
        val scratch = temporary()
        try {
            FileOutputStream(scratch).use {
                it.write(body)
                it.fd.sync()
            }
            move(scratch, manifest(row.id))
        } finally {
            scratch.delete()
        }
    }

    private suspend fun copySource(original: File, temp: File): String {
        val length = original.length()
        require(length > 0L && original.isFile) { localText("Оригинал недоступен. Откройте трек заново", "Original unavailable. Reopen this track", "Оригінал недоступний. Відкрийте трек знову") }
        val linked = try {
            link(temp, original)
            true
        } catch (_: Exception) {
            temp.delete()
            false
        }
        if (!linked) require(length <= space() - OFFLINE_RESERVE) { localText("Недостаточно места для проекта", "Not enough space for this project", "Недостатньо місця для проєкту") }
        val digest = digest(if (linked) temp else original, if (linked) null else temp)
        require(temp.length() == length)
        return digest
    }

    private suspend fun digest(source: File, copy: File? = null): String {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        val context = currentCoroutineContext()
        source.inputStream().use { input ->
            copy?.let { FileOutputStream(it) }.use { output ->
                while (true) {
                    context.ensureActive()
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(n > 0)
                    sha.update(buffer, 0, n)
                    output?.write(buffer, 0, n)
                }
                output?.fd?.sync()
            }
        }
        return sha.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }

    suspend fun verify(project: StudioProject): File {
        val file = audio(project)
        check(digest(file) == project.blob) { localText("Оригинал проекта повреждён", "The original audio in this project is damaged", "Оригінальне аудіо в проєкті пошкоджено") }
        return file
    }

    suspend fun save(
        title: String, edit: SavedSession, frames: Long, original: File,
        replace: StudioProject? = null, now: Long = System.currentTimeMillis(),
        preview: IntArray = IntArray(0)
    ): StudioProject {
        require(frames > 0 && edit.start in 0 until frames && edit.end in (edit.start + 1)..frames)
        require(SoundPreset.validParams(edit.params))
        val label = projectTitle(title)
        require(label.isNotBlank())
        check(dir.isDirectory || dir.mkdirs()) { localText("Не удалось создать папку проектов", "Couldn’t create the projects folder", "Не вдалося створити папку проєктів") }
        val id = replace?.id ?: UUID.randomUUID().toString()
        if (replace != null) {
            val current = read(id)
            check(current.modified == replace.modified && current.blob == replace.blob) { localText("Проект уже изменился", "This project has already changed", "Цей проєкт уже змінився") }
        }
        val temp = temporary()
        val clean = edit.copy(
            name = edit.name.mediaLabel(220).ifBlank { localText("Аудио", "Audio", "Аудіо") }, original = "", pcm = "", track = "", projectId = id,
            repeat = if (edit.repeat == RepeatMode.PLAYLIST) RepeatMode.OFF else edit.repeat,
            params = edit.params.copyOf()
        )
        try {
            val key = copySource(original, temp)
            currentCoroutineContext().ensureActive()
            val target = source(key)
            val added = !target.exists()
            val record = StudioProject(id, label, now, key, temp.length(), frames, clean, preview.copyOf())
            // Content-addressed audio may be shared by multiple named takes.
            if (added || target.length() != record.bytes ||
                (!Files.isSameFile(temp.toPath(), target.toPath()) && digest(target) != key)) {
                currentCoroutineContext().ensureActive()
                move(temp, target)
            }
            try {
                write(record)
            } catch (e: Exception) {
                if (added) target.delete()
                throw e
            }
            if (replace != null && replace.blob != key) release(replace.blob)
            return record
        } finally {
            temp.delete()
        }
    }

    fun delete(project: StudioProject) {
        val current = read(project.id)
        check(current.modified == project.modified && current.blob == project.blob) { localText("Проект уже изменился", "This project has already changed", "Цей проєкт уже змінився") }
        check(manifest(project.id).delete()) { localText("Не удалось удалить проект", "Couldn’t delete this project", "Не вдалося видалити проєкт") }
        release(project.blob)
    }

    private fun release(digest: String) {
        val index = runCatching { scan() }.getOrNull() ?: return
        if (index.broken == 0 && index.projects.none { it.blob == digest }) source(digest).delete()
    }
}
