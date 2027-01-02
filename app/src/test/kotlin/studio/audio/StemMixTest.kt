package studio.audio

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import studio.audio.stems.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipInputStream

internal fun splitWav(frames: Int = 4410, code: Int = 1): ByteArray {
    val bytes = frames * 4
    return ByteBuffer.allocate(bytes + 44).apply {
        order(ByteOrder.LITTLE_ENDIAN)
        put("RIFF".toByteArray()).putInt(bytes + 36)
        put("WAVEfmt ".toByteArray()).putInt(16)
        putShort(1).putShort(2).putInt(44100).putInt(176400).putShort(4).putShort(16)
        put("data".toByteArray()).putInt(bytes)
        repeat(frames) { putShort(code.toShort()).putShort((-code).toShort()) }
    }.array()
}

class StemMixTest {
    private val key = "ac".repeat(32)
    private val initial = StemMix.create(key, defaultParams())

    @Test fun volumeResetChangesAllFiveLevelsInOneUndoStep() {
        val gains = listOf(0.0, 300.0, 99.9, 100.0)
        val before = initial.copy(selected = 2, master = 75.0, lanes = initial.lanes.mapIndexed { i, lane ->
            lane.copy(values = lane.values.copyOf().apply {
                this[Param.VOLUME] = gains[i]
                this[Param.SPEED] = 1.4
                this[Param.REVERB] = i * 7.0
            }, muted = i == 1, solo = i == 2, from = 48000L, to = 96000L, inside = i == 0)
        })
        fun point(mix: StemMix) = EditPoint(defaultParams(), 0, null, true, false, stems = mix)
        val history = EditTimeline()
        history.record(point(before))
        val after = before.resetLevels()
        check(before.hasLevelEdits && after.master == 100.0 && !after.hasLevelEdits)
        check(after.selected == before.selected && after.mask == before.mask)
        for (i in after.lanes.indices) {
            val expected = before.lanes[i]
            check(expected.values[Param.VOLUME] == gains[i])
            check(after.lanes[i].same(expected.copy(values = expected.values.copyOf().apply { this[Param.VOLUME] = 100.0 })))
        }
        check(after.resetLevels() === after)
        check(initial.copy(master = 0.0).resetLevels().same(initial))
        val restored = checkNotNull(history.undo(point(after)))
        check(restored.bypass && before.same(restored.stems) && !history.state().undo)
        check(after.same(history.redo(restored)?.stems))
    }

    @Test fun timeEstimateFollowsDurationAndCanOverrun() {
        check(splitEstimate(0) == 240)
        check(splitEstimate(6_666_240) == 278)
        check(splitEstimate(119L * 48000) == 240)
        check(splitEstimate(60 * 48000) < splitEstimate(180 * 48000))
        check(splitEstimate(120 * 48000, 1.6) > splitEstimate(120 * 48000))
        check(splitEstimate(120 * 48000, Double.NaN) == splitEstimate(120 * 48000))
        val status = SplitTask(File("audio"), 0L, 120)
        check(status.remaining(121) == null)
    }

    @Test fun transitionsKeepTempoAndFilesOfEachSongSeparate() {
        val outgoing = initial.effects(defaultParams().apply { this[Param.SPEED] = 1.6 }, speed = true)
        val current = EngineConfig(outgoing.clock(), 0L, 48000L * 20, stems = outgoing.render(File("first")))
        val next = defaultParams().apply { this[Param.SPEED] = .75 }
        val crossfade = TransitionPlan.create(current, 48000L * 6, TrackTransition.CROSSFADE, 5, next)!!
        check(crossfade.next.stems == null && crossfade.next.params[Param.SPEED] == .75)
        check(crossfade.overlap == 48000 * 4)
        check(current.stems != null && current.params[Param.SPEED] == 1.6)
        val gapless = TransitionPlan.create(current, 48000L * 6, TrackTransition.GAPLESS, 0)!!
        check(gapless.next.stems == null && gapless.overlap == 0)
    }

    @Test fun energyStripsShowDynamicsWhenPeaksAreIdentical() {
        val wave = FloatArray(3 * 84 * 4) { i ->
            when (i % 3) {
                0 -> 1f
                1 -> -1f
                else -> if (i < 12) .02f else .38f
            }
        }
        val levels = stemEnvelope(wave)
        check(levels[0] < 10 && levels[1] >= 99)
        check(stemEnvelope(FloatArray(360)).all { it == 0 })
        check(stemEnvelope(floatArrayOf()).isEmpty())
    }

    @Test fun stemsFollowMainEffectsOnInstallResetAndUpgrade() {
        val expected = listOf("player", "crop", "presets", "main", "stems", "reverb")
        check(StudioLayout.default.editor(true).take(6) == expected)
        val beta = StudioLayout.decode("EDITOR=player,stems,-crop,presets,main,reverb")
        check(beta.editor(true).take(5) == expected - "crop")
        check(beta.reset(LayoutZone.EDITOR).editor(true).take(6) == expected)
        val movedBack = beta.move(LayoutZone.EDITOR, "stems", 1)
        check(StudioLayout.decode(movedBack.encode()) == movedBack)
        val hidden = StudioLayout.decode("EDITOR=player,-stems,crop,presets,main")
        check("stems" !in hidden.editor(true))
        check(hidden.toggle(LayoutZone.EDITOR, "stems").editor(true).take(6) == expected)
    }

    @Test fun editorRestoresCustomizedSlotAndMigratesOldLayouts() {
        val old = StudioLayout.decode("EDITOR=presets,player,-crop,main")
        check(old.editor(true).take(4) == listOf("presets", "player", "main", "stems"))
        check("stems" !in old.editor(false))
        val custom = StudioLayout.decode("EDITOR=stems,presets,player,main")
        check(custom.editor(true).first() == "stems")
        val changed = old.move(LayoutZone.EDITOR, "stems", 0).toggle(LayoutZone.EDITOR, "stems")
        check(StudioLayout.decode(changed.encode()) == changed)
    }

    @Test fun localEditsDoNotChangeClockOrOtherTracks() {
        val vocal = initial.effects(defaultParams().apply {
            this[Param.REVERB] = 15.0
            this[Param.SPEED] = .45
            this[Param.INDEPENDENT] = 1.0
            this[Param.PITCH] = 3.0
            this[Param.SWEEP] = 1.0
        })
        check(vocal.focus.values[Param.REVERB] == 15.0 && vocal.focus.values[Param.PITCH] == 3.0)
        check(vocal.lanes.drop(1).all { it.values.contentEquals(defaultParams()) })
        check(vocal.lanes.all { it.values[Param.SPEED] == 1.0 && it.values[Param.SWEEP] == 0.0 })
        val drums = vocal.copy(selected = 1)
        check(drums.same(vocal) && !initial.same(vocal))
        val faster = drums.effects(defaultParams().apply {
            this[Param.SPEED] = 1.5
            this[Param.SWEEP] = 1.0
            this[Param.SWEEP_PERIOD] = 2.25
            this[Param.PATH_FIRST] = .6
        }, speed = true)
        check(faster.lanes.all { it.values[Param.SPEED] == 1.5 && it.values[Param.SWEEP] == 1.0 &&
            it.values[Param.SWEEP_PERIOD] == 2.25 && it.values[Param.PATH_FIRST] == .6 })
        check(faster.lanes[0].values[Param.PITCH] == 3.0)
        check(faster.lanes[1].values[Param.PITCH] == speedToPitch(1.5))
        check(faster.clock()[Param.SPEED] == 1.5 && faster.clock()[Param.REVERB] == 0.0)
        check(initial.focus.values.contentEquals(defaultParams()))
    }

    @Test fun mixAndIndividualExportsShareAllDecisionsExceptMask() {
        val edit = initial.edit(0) { it.copy(muted = true) }
            .edit(1) { it.copy(solo = true).window(TrimSelection(4800, 1100, 3100, true)) }
            .edit(2) { it.copy(solo = true) }
            .copy(master = 70.0)
        check(initial.mask == 15 && edit.mask == 6)
        val full = edit.render(File("m"))
        val only = edit.render(File("m"), Stem.VOCALS)
        check(only.audible == 1 && full.audible == 6 && !full.same(only))
        check(full.effects.contentEquals(only.effects))
        check(full.windows.contentEquals(longArrayOf(0,0,0, 1100,3100,1, 0,0,0, 0,0,0)))
        check(full.windows.contentEquals(only.windows))
        check(edit.clock()[Param.VOLUME] == 70.0)
        check(edit.lanes.all { it.values[Param.VOLUME] == 100.0 })
        check(edit.lanes[1].window(TrimSelection(4800)).selection(4800) == TrimSelection(4800))
    }

    @Test fun restoresCutsLaneChoiceAndBothTakesAndRejectsInconsistentClock() {
        val edit = initial.edit(2) { it.copy(solo = true).window(TrimSelection(4800, 1100, 2500, true)) }
            .copy(selected = 2, master = 68.0)
        val restored = StemMix.read(JSONObject(edit.json().toString()), 4800)!!
        check(edit.same(restored) && restored.track == Stem.BASS)
        val invalid = edit.json()
        invalid.getJSONObject("bass").getJSONArray("params").put(Param.SPEED, .3)
        check(runCatching { StemMix.read(invalid, 4800) }.isFailure)
        check(runCatching { StemMix.read(edit.json().put("key", "../escape"), 4800) }.isFailure)
        check(runCatching { StemMix.read(edit.json(), 1100) }.isFailure)
        val point = EditPoint(defaultParams(), 0, null, false, true, stems = edit)
        val original = EditPoint(defaultParams(), 0, null, false, true)
        val history = EditTimeline()
        history.record(original)
        check(history.undo(point)!!.same(original))
        check(history.redo(original)!!.same(point))
        check(history.switch(point).same(point))
        val take = EditPoint(defaultParams(), 0, null, false, true, stems = initial)
        check(history.switch(take).same(point))
        check(ClipNotes.read(history.notes(CueList.EMPTY).json(), 4800).alternate!!.same(take))
    }

    @Test fun projectZipIsSelfContainedAndBoundToOriginal() = runBlocking {
        val dir = Files.createTempDirectory("studio-stems").toFile()
        try {
            val original = File(dir, "recording").apply { writeBytes(splitWav()) }
            val packs = StemPacks(File(dir, "local"))
            val ready = packs.temporary()
            for (stem in Stem.entries) ready.track(stem).writeBytes(splitWav(code = stem.ordinal + 1))
            val hash = packs.publish(ready, original.sha256(), 4800)
            check(packs.find(original.sha256()) == hash)
            check(runCatching { packs.verify(hash, key, 4800) }.isFailure)
            val edit = initial.copy(key = hash, selected = 3).edit(0) { it.copy(muted = true) }
            val alternate = EditPoint(defaultParams(), 0, null, false, true, stems = edit.copy(master = 50.0))
            val session = SavedSession("song.wav", "private", "scratch", 0L, 4800L, 0L, defaultParams(),
                RepeatMode.OFF, false, true, ExportOptions(), notes = ClipNotes(alternate = alternate), stems = edit)
            val project = StudioProject("id", "test", 0, original.sha256(), original.length(), 4800,
                session, IntArray(4))
            val out = ByteArrayOutputStream()
            val progress = mutableListOf<Int>()
            ProjectArchive.write(out, project, original, null, packs) { progress.add(it) }
            check(progress.last() == 99 && progress.zipWithNext().all { (a,b) -> a < b })
            val zip = out.toByteArray()
            val names = ZipInputStream(zip.inputStream()).use { stream -> generateSequence { stream.nextEntry?.name }.toList() }
            check(names.count { it.endsWith(".wav") } == 4)
            check(names.none { it.endsWith("event.json") || it.endsWith(".f32") })
            val other = StemPacks(File(dir, "restored"))
            val scratch = File(dir, "file").apply { createNewFile() }
            val copy = ProjectArchive.read(ByteArrayInputStream(zip), scratch, Long.MAX_VALUE, other)
            check(copy.session.matchesProject(session) && copy.session.stems!!.selected == 3)
            check(scratch.sha256() == original.sha256() && other.verify(hash, scratch.sha256(), 4800).isDirectory)
            scratch.writeBytes(byteArrayOf())
            val broken = zip.copyOf().also { it[zip.size / 2] = (it[zip.size / 2].toInt() xor 1).toByte() }
            val damaged = StemPacks(File(dir, "broken"))
            check(runCatching { ProjectArchive.read(broken.inputStream(), scratch, Long.MAX_VALUE, damaged) }.isFailure)
            check(damaged.find(original.sha256()) == null)
            packs.tidy(setOf(hash), emptySet(), System.currentTimeMillis() + 30L * 86400000)
            check(packs.find(original.sha256()) == hash)
            packs.tidy(emptySet(), emptySet(), System.currentTimeMillis() + 30L * 86400000)
            check(packs.find(original.sha256()) == null)
        } finally {
            dir.deleteRecursively()
        }
    }
}
