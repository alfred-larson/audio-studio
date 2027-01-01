package studio.audio

import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private fun zip(entries: Map<String, ByteArray>) = ByteArrayOutputStream().also { out ->
    ZipOutputStream(out).use { zip ->
        for ((name, value) in entries) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(value)
            zip.closeEntry()
        }
    }
}.toByteArray()

fun main() = runBlocking {
    val root = Files.createTempDirectory("as-archive").toFile()
    try {
        val audio = File(root, "first")
        val scratch = File(root, "scratch")
        val store = ProjectFiles(File(root, "local"))
        val covers = CoverFiles(File(root, "art"))
        val art = byteArrayOf(-1, -40, 4, 5, 6, 9, -1, -39)
        val hash = covers.store(art)
        audio.writeBytes(ByteArray(470005) { (it * 127 + it / 8003).toByte() })
        val frames = 601000L
        val markers = CueList.EMPTY.add(30000, frames).add(72000, frames).change(72000, "Вход", 3)
        val alternate = EditPoint(defaultParams(), 20, null, false, false)
        val config = defaultParams().apply {
            this[Param.SWEEP] = 1.0
            this[Param.SWEEP_PERIOD] = 4.875
        }
        val snapshot = SavedSession(
            "Signal.flac", "private-source.input", "temporary.f32", 34000, 256000, 81234, config, RepeatMode.PLAYLIST,
            true, false, ExportOptions(ExportFormat.FLAC, rate = 96000, bits = 24), 123.45, 93.5, true,
            ClipNotes(markers, alternate, true), "studio:link/hidden", tags = TrackTags(
                title = "Трек", artist = "Audio Studio", year = "2026", number = "2/12", coverKey = hash
            )
        )
        val preview = intArrayOf(1, 26, 12, 72)
        val item = store.save("Мой проект", snapshot, frames, audio, preview = preview)
        suspend fun archive(row: StudioProject, pic: ByteArray?): ByteArray {
            val result = ByteArrayOutputStream()
            var last = 0
            ProjectArchive.write(result, row, audio, pic) {
                check(it > last)
                last = it
            }
            check(last == 99)
            return result.toByteArray()
        }
        val original = archive(item, art)
        val members = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(original)).use { input ->
            while (true) {
                val e = input.nextEntry ?: break
                members[e.name] = input.readBytes()
            }
        }
        check(members.keys.toList() == listOf("project.json", "cover.jpg", "source.audio", "SHA256SUMS"))
        val manifest = checkNotNull(members["project.json"]).decodeToString()
        for (secret in listOf("private-source", "temporary", item.id, "hidden", "project_id", "track\"\\s*:\\s*\"studio")) {
            check(secret !in manifest)
        }
        check(members["source.audio"]!!.contentEquals(audio.readBytes()))
        suspend fun restore(data: ByteArray, space: Long = 1_000_000_000, update: (Int) -> Unit = {}): ProjectCopy {
            scratch.writeBytes(ByteArray(0))
            return ProjectArchive.read(ByteArrayInputStream(data), scratch, space, update)
        }
        val restored = restore(original)
        check(restored.title == item.title && restored.frames == frames)
        check(restored.preview.contentEquals(preview) && restored.cover.contentEquals(art))
        check(snapshot.matchesProject(restored.session) && restored.session.cursor == snapshot.cursor)
        check(restored.session.track == null && restored.session.projectId == null)
        check(restored.session.notes.cues.entries == markers.entries)
        val again = store.save("Мой проект · 2", restored.session, frames, scratch)
        check(again.blob == item.blob && again.id != item.id && store.scan().projects.size == 2)
        // The middle can be empty (a freshly enabled cut) or non-empty.
        // Its handles are in source coordinates, the cursor in joined time.
        for (end in listOf(34000L, 256000L)) {
            val parked = EditPoint(defaultParams(), frames / 2, frames / 2, false, false, true)
            val cut = snapshot.copy(end = end, removeInside = true, cursor = 290000,
                notes = ClipNotes(markers, parked, true))
            val saved = store.save("Cut", cut, frames, audio)
            check(saved.session.matchesProject(store.scan().projects.first { it.id == saved.id }.session))
            val copy = restore(archive(saved, art))
            check(copy.session.matchesProject(cut) && copy.session.cursor == cut.cursor)
            check(copy.session.notes.alternate!!.same(parked))
            check(scratch.readBytes().contentEquals(audio.readBytes()))
            store.delete(saved)
        }
        val plain = store.save("Черновик", snapshot.copy(tags = null), frames, audio)
        val bare = restore(archive(plain, null))
        check(bare.cover == null && bare.session.tags == null)
        check(runCatching { archive(item, null) }.isFailure)
        check(runCatching { archive(item, art.copyOf().apply { this[2]++ }) }.isFailure)
        check(runCatching { restore(original, OFFLINE_RESERVE) }.isFailure)
        check(runCatching { restore(original) { throw CancellationException() } }.exceptionOrNull() is CancellationException)
        suspend fun reject(data: ByteArray) { check(runCatching { restore(data) }.isFailure) }
        suspend fun field(name: String, data: ByteArray) = reject(zip(members + (name to data)))
        reject(ByteArray(55000))
        reject(original.copyOf(54))
        reject(original.copyOf(original.size / 2))
        reject(zip(members.minus("cover.jpg")))
        reject(zip(members.minus("SHA256SUMS")))
        reject(zip(members + ("../private" to ByteArray(1))))
        reject(zip(mapOf("/absolute" to ByteArray(1)) + members))
        field("project.json", ByteArray(550000) { 0x20 })
        field("project.json", ("[".repeat(54000) + "]".repeat(54000)).toByteArray())
        field("project.json", JSONObject(manifest).put("frames", Long.MAX_VALUE).toString().toByteArray())
        field("project.json", JSONObject(manifest).apply {
            getJSONObject("edit").getJSONArray("params").put(0, -1.0)
        }.toString().toByteArray())
        field("source.audio", ByteArray(480000))
        field("source.audio", audio.readBytes().apply { this[4000]++ })
        field("cover.jpg", art.copyOf().apply { this[4]++ })
        field("SHA256SUMS", ByteArray(100))
        check(!File(root, "private").exists() && store.scan().projects.size == 3)
        println("Portable project ZIP: exact original, cover, A/B, cues, duplicate import, checksums, storage, cancellation and 15 invalid cases OK")
    } finally { root.deleteRecursively() }
}
