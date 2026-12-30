package studio.audio

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import org.json.JSONObject

fun main() = runBlocking {
    val directory = Files.createTempDirectory("as-checks").toFile()
    try {
        val root = File(directory, "work")
        val audio = File(directory, "first")
        val second = File(directory, "second")
        audio.writeBytes(ByteArray(1_100_053) { it.toByte() })
        second.writeBytes(ByteArray(101) { (it + 90).toByte() })
        val data = ProjectFiles(root)
        val frames = 454300L
        val markers = CueList.EMPTY.add(64000, frames).add(72000, frames).change(72000, "Вход", 3)
        val other = EditPoint(defaultParams(), 20, null, false, false)
        val config = defaultParams().apply {
            this[Param.SWEEP] = 1.0
            this[Param.SWEEP_PERIOD] = 8.5241
        }
        val libraryId = "studio:link/hidden"
        val snapshot = SavedSession(
            "Signal.flac", "private-source.input", "temporary.f32", 34000, 256000, 81234, config, RepeatMode.PLAYLIST,
            true, false, ExportOptions(ExportFormat.FLAC, rate = 96000, bits = 24), 123.45, 93.5, true,
            ClipNotes(markers, other, true), libraryId
        )
        check(data.scan().projects.isEmpty())
        val preview = projectWave(floatArrayOf(.2f, -.25f, .1f, 1.5f, -.6f, .8f))
        check(preview.contentEquals(intArrayOf(50, 100)))
        check(projectWave(FloatArray(4096 * 3) { if (it == 21) 1f else .05f }).size == 72)
        val first = data.save(" Один  / \\   ", snapshot, frames, audio, now = 111, preview = preview)
        check(first.title == "Один")
        val manifest = File(root, first.id + ".studio").readText()
        check(!manifest.contains("hidden") && !manifest.contains("temporary") && !manifest.contains("private-source"))
        val loaded = data.scan().projects.single()
        check(loaded.title == first.title && loaded.id == first.id && loaded.bytes == audio.length())
        check(data.verify(loaded).readBytes().contentEquals(audio.readBytes()))
        check(loaded.preview.contentEquals(preview))
        val restored = loaded.session
        check(snapshot.matchesProject(restored))
        check(snapshot.copy(cursor = 140000).matchesProject(restored))
        check(!snapshot.copy(start = 16).matchesProject(restored))
        check(!snapshot.copy(notes = ClipNotes()).matchesProject(restored))
        check(!snapshot.copy(bpm = 112.6).matchesProject(restored))
        check(restored.notes.second && restored.notes.alternate!!.same(other))
        check(restored.notes.cues.entries == markers.entries && restored.magnetic && restored.bpm == 123.45)
        check(restored.repeat == RepeatMode.OFF && restored.cursor == snapshot.cursor && restored.track == "")
        check(restored.options == snapshot.options && restored.params.contentEquals(config))
        check(restored.start == snapshot.start && restored.end == snapshot.end && restored.bypass && !restored.keepTail)
        check(restored.projectId == first.id)
        val two = data.save("Два", snapshot.copy(repeat = RepeatMode.TRACK), frames, audio, now = 222)
        check(two.session.repeat == RepeatMode.TRACK)
        check(two.blob == first.blob && two.id != first.id)
        check(data.scan().bytes == audio.length() && data.scan().projects.first().id == two.id)
        audio.delete()
        check(data.verify(first).length() == first.bytes)
        check(runCatching { data.save("Пусто", snapshot, frames, audio, first) }.isFailure)
        check(File(root, first.id + ".studio").readText() == manifest)
        check(runCatching { data.save(" ", snapshot, frames, second, first) }.isFailure)
        check(runCatching { data.save("X", snapshot.copy(start = frames), frames, second, first) }.isFailure)
        val failed = ProjectFiles(root, { OFFLINE_RESERVE }, { _, _ -> error("no hard links") })
        check(runCatching { failed.save("Сбой", snapshot, frames, second, first) }.isFailure)
        check(File(root, first.id + ".studio").readText() == manifest)
        val fallback = ProjectFiles(root, { OFFLINE_RESERVE + 1024 }, { _, _ -> error("no hard links") })
        val updated = fallback.save("Вместо первого", snapshot, frames, second, first, 333)
        check(updated.id == first.id && updated.blob != first.blob)
        check(!Files.isSameFile(data.verify(updated).toPath(), second.toPath()))
        check(data.verify(two).length() == two.bytes)
        check(runCatching { data.delete(first) }.isFailure)
        check(runCatching { data.save("Устарел", snapshot, frames, second, first) }.isFailure)
        val oldBlob = data.audio(two)
        data.delete(two)
        check(!oldBlob.exists() && data.scan().projects.single().title == updated.title)
        val damagedBlob = data.audio(updated)
        damagedBlob.writeBytes(ByteArray(second.length().toInt()))
        check(runCatching { data.verify(updated) }.isFailure)
        val repaired = data.save("Снова", snapshot, frames, second, updated, 444)
        check(data.verify(repaired).readBytes().contentEquals(second.readBytes()))
        val untouched = File(directory, "unrelated")
        untouched.writeText("safe")
        val broken = File(root, "55555555-5555-5555-5555-555555555555.studio")
        broken.writeText(JSONObject(manifest).put("id", broken.nameWithoutExtension).put("blob", "../unrelated").toString())
        check(data.scan().broken == 1 && data.scan().projects.size == 1 && broken.exists())
        broken.delete()
        data.delete(repaired)
        check(untouched.readText() == "safe")
        check(root.listFiles().orEmpty().isEmpty())
        val oldJson = encodeSession(snapshot)
        oldJson.remove("track")
        oldJson.remove("notes")
        oldJson.put("repeat", "SELECTION").put("cursor", frames + 1)
        val legacy = decodeSession(oldJson, frames)
        check(legacy.track == null && legacy.repeat == RepeatMode.PLAYLIST && legacy.cursor == snapshot.start)
        check(legacy.params.contentEquals(snapshot.params))
        check(legacy.notes.cues.entries.isEmpty())
        println("Projects: local snapshots, A/B, cue points, shared source, rollback, disk limit, repair and v2 migration OK")
    } finally {
        directory.deleteRecursively()
    }
}
