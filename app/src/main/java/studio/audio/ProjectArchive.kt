package studio.audio

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import studio.audio.stems.StemPacks
import studio.audio.stems.track
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A portable copy of an edit. No content grant, vault key, project ID,
 * scratch path or playlist membership is restored from an external file. */
internal data class ProjectCopy(
    val title: String, val frames: Long, val session: SavedSession, val preview: IntArray,
    val cover: ByteArray?
)

/**
 * The ZIP is readable with ordinary tools. Use an ordered, very small set of
 * entries so a pipe from a documents provider needs just one audio scratch file.
 * No entry name ever becomes a path. The final checksum list is written last.
 */
internal object ProjectArchive {
    private const val FORMAT = "studio.audio.project"
    private const val MANIFEST = "project.json"
    private const val COVER = "cover.jpg"
    private const val AUDIO = "source.audio"
    private const val CHECKSUMS = "SHA256SUMS"
    private const val MAX_JSON = 256 * 1024
    private const val MAX_BYTES = 4L * 1024 * 1024 * 1024
    private const val BLOCK = 128 * 1024

    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
    private fun sums(metadata: ByteArray, cover: ByteArray?, original: String, tracks: Map<String, String>) = buildString {
        append(hash(metadata)).append("  $MANIFEST\n")
        if (cover != null) append(hash(cover)).append("  $COVER\n")
        append(original).append("  $AUDIO\n")
        tracks.forEach { (path, hash) -> append(hash).append("  ").append(path).append('\n') }
    }.toByteArray()

    private fun trackName(group: Int, stem: Stem) = "stems/$group/${stem.id}.wav"

    private fun manifest(project: StudioProject, sizes: List<Long>): ByteArray {
        val fields = encodeSession(project.session)
        for (key in listOf("original", "pcm", "track", "project_id")) fields.remove(key)
        return JSONObject().apply {
            put("format", FORMAT)
            put("version", if (sizes.isEmpty()) 1 else 2)
            if (sizes.isNotEmpty()) put("stem_bytes", JSONArray(sizes))
            put("title", projectTitle(project.title))
            put("frames", project.frames)
            put("bytes", project.bytes)
            put("edit", fields)
            put("wave", JSONArray().also { a -> project.preview.take(72).forEach { a.put(it) } })
        }.toString().toByteArray().also { require(it.size <= MAX_JSON) }
    }

    /** Keep deeply nested, lenient JSON away from Android's recursive parser. */
    private fun parse(bytes: ByteArray): JSONObject {
        val s = bytes.decodeToString(throwOnInvalidSequence = true)
        var string = false
        var escape = false
        var depth = 0
        for (ch in s) {
            if (string) when {
                escape -> escape = false
                ch == '\\' -> escape = true
                ch == '"' -> string = false
            } else when (ch) {
                '"' -> string = true
                '[', '{' -> require(++depth <= 12)
                ']', '}' -> require(--depth >= 0)
                '\'', '/', '#', '\\', '\u0000' -> error(localText("Неверный формат проекта", "Invalid project format", "Неправильний формат проєкту"))
            }
        }
        require(depth == 0 && !string)
        val parser = JSONTokener(s)
        val doc = parser.nextValue() as JSONObject
        require(parser.nextClean() == '\u0000')
        return doc
    }

    private fun session(json: JSONObject, frames: Long): SavedSession {
        val edit = decodeSession(json, frames)
        require(SoundPreset.validParams(edit.params))
        require(edit.start == json.getLong("start") && edit.end == json.getLong("end"))
        require(edit.removeInside == json.optBoolean("remove_inside"))
        require((edit.bpm == 0.0 || edit.bpm in BeatGrid.MIN..BeatGrid.MAX) &&
            edit.anchor in 0.0..frames.toDouble())
        val notes = json.optJSONObject("notes")
        require(notes?.has("alternate") != true || edit.notes.alternate != null)
        require((notes?.optJSONArray("cues")?.length() ?: 0) == edit.notes.cues.entries.size)
        with(edit.options) {
            require(bitrate in 32..510 && bits in listOf(16, 24, 32) &&
                rate in listOf(44100, 48000, 88200, 96000) && quality in -1..10 && compression in 0..12)
        }
        return edit.copy(
            name = edit.name.mediaLabel(220).ifBlank { localText("Аудио", "Audio", "Аудіо") },
            original = "", pcm = "", projectId = null, track = null,
            repeat = if (edit.repeat == RepeatMode.PLAYLIST) RepeatMode.OFF else edit.repeat
        )
    }

    private suspend fun copy(
        input: InputStream, output: OutputStream, expected: Long, progress: (Int) -> Unit
    ): String {
        val context = currentCoroutineContext()
        val block = ByteArray(BLOCK)
        val sha = MessageDigest.getInstance("SHA-256")
        var count = 0L
        var last = 0
        while (true) {
            context.ensureActive()
            val n = input.read(block)
            if (n < 0) break
            require(n > 0 && n <= expected - count)
            sha.update(block, 0, n)
            output.write(block, 0, n)
            count += n
            val percent = (count * 100 / expected).toInt().coerceAtMost(99)
            if (percent > last) {
                progress(percent)
                last = percent
            }
        }
        check(count == expected) { localText("Исходная запись получена не полностью", "The original recording is incomplete", "Оригінальний запис неповний") }
        context.ensureActive()
        return sha.digest().hex()
    }

    // Keep the no-stems overload for old callers and version-one round trips.
    suspend fun write(
        output: OutputStream, project: StudioProject, original: File, cover: ByteArray?,
        progress: (Int) -> Unit = {}
    ) = write(output, project, original, cover, null, progress)

    suspend fun write(
        output: OutputStream, project: StudioProject, original: File, cover: ByteArray?,
        packs: StemPacks?, progress: (Int) -> Unit = {}
    ) {
        require(project.bytes in 1..MAX_BYTES && original.length() == project.bytes)
        require(project.frames in 1..MAX_BYTES / 8)
        val key = project.session.tags?.coverKey
        if (key == null) require(cover == null)
        else require(cover != null && cover.size <= COVER_JPEG_LIMIT && hash(cover) == key) {
            localText("В проекте не хватает обложки", "Project artwork is missing", "Немає обкладинки проєкту")
        }
        val tracks = linkedMapOf<String, File>()
        project.session.stemKeys().forEachIndexed { index, hash ->
            val dir = requireNotNull(packs).verify(hash, project.blob, project.frames)
            for (stem in Stem.entries) tracks[trackName(index, stem)] = dir.track(stem)
        }
        val sizes = tracks.values.map { it.length() }
        val manifest = manifest(project, sizes)
        val bytes = TransferProgress(project.bytes + sizes.sum(), progress)
        ZipOutputStream(output.buffered(BLOCK)).use { zip ->
            fun add(name: String, data: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
            add(MANIFEST, manifest)
            zip.setLevel(Deflater.NO_COMPRESSION)
            if (cover != null) add(COVER, cover)
            zip.putNextEntry(ZipEntry(AUDIO))
            val digest = original.inputStream().use { copy(it, zip, project.bytes, bytes.part(project.bytes)) }
            zip.closeEntry()
            check(digest == project.blob) { localText("Оригинал проекта повреждён", "The original audio in this project is damaged", "Оригінальне аудіо в проєкті пошкоджено") }
            val hashes = tracks.mapValues { (path, wav) ->
                zip.putNextEntry(ZipEntry(path))
                val hash = wav.inputStream().use { copy(it, zip, wav.length(), bytes.part(wav.length())) }
                zip.closeEntry()
                hash
            }
            add(CHECKSUMS, sums(manifest, cover, digest, hashes))
        }
    }

    private class TransferProgress(private val total: Long, val report: (Int) -> Unit) {
        private var sent = 0L
        private var last = 0

        fun part(length: Long): (Int) -> Unit {
            val before = sent
            sent += length
            return { percent ->
                val value = ((before * 100 + length * percent) / total).toInt().coerceAtMost(99)
                if (value > last) {
                    last = value
                    report(value)
                }
            }
        }
    }

    /** The caller supplies and removes a unique scratch file. Never publish
     * it until verification and an independent audio probe both succeed. */
    suspend fun read(
        input: InputStream, scratch: File, available: Long, progress: (Int) -> Unit = {}
    ): ProjectCopy = read(input, scratch, available, null, progress)

    suspend fun read(
        input: InputStream, scratch: File, available: Long, packs: StemPacks?, progress: (Int) -> Unit = {}
    ): ProjectCopy = ZipInputStream(input.buffered(BLOCK)).use { zip ->
        fun open(name: String, max: Long) {
            val entry = zip.nextEntry
            require(entry != null && entry.name == name && !entry.isDirectory && entry.size <= max) {
                localText("Выберите ZIP, созданный в «Моих проектах»", "Choose a ZIP created in My projects", "Виберіть ZIP-архів, створений у «Моїх проєктах»")
            }
        }
        fun small(name: String, max: Int): ByteArray {
            open(name, max.toLong())
            val data = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = zip.read(buffer)
                if (n < 0) break
                require(n > 0 && data.size() + n <= max)
                data.write(buffer, 0, n)
            }
            return data.toByteArray()
        }
        val raw = small(MANIFEST, MAX_JSON)
        val header = parse(raw)
        val version = header.getInt("version")
        require(header.getString("format") == FORMAT && version in 1..2) {
            localText("Формат проекта не поддерживается", "Unsupported project format", "Непідтримуваний формат проєкту")
        }
        val title = projectTitle(header.getString("title"))
        val frames = header.getLong("frames")
        val bytes = header.getLong("bytes")
        require(title.isNotEmpty() && frames in 1..MAX_BYTES / 8 && bytes in 1..MAX_BYTES)
        require(available > OFFLINE_RESERVE && bytes <= available - OFFLINE_RESERVE) {
            localText("Недостаточно места для проекта", "Not enough space for this project", "Недостатньо місця для проєкту")
        }
        val edit = session(header.getJSONObject("edit"), frames)
        val keys = edit.stemKeys()
        require((version == 2) == keys.isNotEmpty())
        val sizes = if (version == 1) emptyList() else {
            val array = header.getJSONArray("stem_bytes")
            require(packs != null && array.length() == keys.size * Stem.entries.size)
            List(array.length()) { i ->
                array.getLong(i).also { n ->
                    require(n in 48..minOf(studio.audio.stems.MAX_BYTES, frames * 147L / 160L * 4 + 1024 * 1024))
                }
            }
        }
        require(sizes.sum() <= available - OFFLINE_RESERVE - bytes)
        val transfer = TransferProgress(bytes + sizes.sum(), progress)
        val wave = header.getJSONArray("wave")
        require(wave.length() <= 72)
        val preview = IntArray(wave.length()) { wave.getInt(it).coerceIn(0, 100) }
        val cover = edit.tags?.coverKey?.let {
            val jpeg = small(COVER, COVER_JPEG_LIMIT)
            require(jpeg.size >= 4 && jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte() && hash(jpeg) == it)
            jpeg
        }
        open(AUDIO, bytes)
        require(scratch.isFile && scratch.length() == 0L)
        val digest = FileOutputStream(scratch).use { output ->
            copy(zip, output, bytes, transfer.part(bytes)).also { output.fd.sync() }
        }
        val staged = linkedMapOf<String, File>()
        val hashes = linkedMapOf<String, String>()
        try {
            keys.forEachIndexed { index, key ->
                val dir = requireNotNull(packs).temporary()
                staged[key] = dir
                for (stem in Stem.entries) {
                    val path = trackName(index, stem)
                    val length = sizes[hashes.size]
                    open(path, length)
                    hashes[path] = FileOutputStream(dir.track(stem)).use { output ->
                        copy(zip, output, length, transfer.part(length)).also { output.fd.sync() }
                    }
                }
                require(packs.keyFor(dir, digest, frames) == key)
            }
            check(small(CHECKSUMS, 2048).contentEquals(sums(raw, cover, digest, hashes)) && zip.nextEntry == null) {
                localText("Проверьте целостность архива проекта", "Check the project archive for damage", "Перевірте цілісність архіву проєкту")
            }
            currentCoroutineContext().ensureActive()
            staged.forEach { (key, dir) -> requireNotNull(packs).publish(dir, digest, frames, key) }
            ProjectCopy(title, frames, edit, preview, cover)
        } finally {
            staged.values.forEach { it.deleteRecursively() }
        }
    }
}
