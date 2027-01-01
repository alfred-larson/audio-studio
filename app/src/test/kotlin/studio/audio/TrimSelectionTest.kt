package studio.audio

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.Test

class TrimSelectionTest {
    @Test fun initialSwitchParksBothGripsInTheMiddleWithoutRemovingAudio() {
        for (n in listOf(1L, 2L, 239L, 240L, 241L, 9999L, 48000L * 3600)) {
            val full = TrimSelection(n)
            val edit = full.toggle()
            check(edit.inside && edit.a == n / 2 && edit.b == edit.a)
            check(edit.duration == n && edit.cutAt == 0L && edit.cutFrames == 0L)
            check(edit.toggle() == full)
            check(edit.changed(0, n).duration >= minOf(n, MIN_CUT_FRAMES))
        }
        val original = TrimSelection(10000L, 1267, 8101)
        check(original.toggle().range == original.range)
        check(original.toggle().toggle() == original)
        check(runCatching { TrimSelection(300, 0, 300, true) }.isFailure)
    }

    @Test fun waveformCursorAndReverseMapEveryAudibleSampleExactlyOnce() {
        for (n in 1L..31L) for (a in 0..n) for (b in a..n) {
            if (a == 0L && b == n) continue
            val edit = TrimSelection(n, a, b, true)
            val kept = (0 until n).filter { it !in a until b }
            check(edit.duration == kept.size.toLong())
            for ((i, frame) in kept.withIndex()) {
                val t = i.toLong()
                check(edit.display(t) == frame)
                check(edit.source(t, false) == frame)
                check(edit.source(t, true) == kept[kept.lastIndex - i])
                check(edit.time(frame) == t)
                check(edit.playback(frame, false) == t)
                check(edit.playback(frame, true) == kept.lastIndex - t)
            }
            for (frame in 0 until n) {
                check(edit.keeps(frame) == (frame in kept))
                check(edit.mirror(edit.mirror(frame)) == frame)
                if (!edit.keeps(frame)) check(edit.mirror(frame) == frame)
                for (reverse in listOf(false, true)) {
                    val target = edit.playback(frame, reverse)
                    check(target in edit.start until edit.end)
                    check(edit.keeps(edit.source(target, reverse)))
                }
            }
        }
    }

    @Test fun handlesCanSeparateRejoinAndTravelAtBothEdges() {
        val mid = CutRange(5000, 5000)
        fun drag(x: Float, y: Float) = CropGesture(mid, 10000, x, 500f, 26f, true).drag(y)
        check(drag(238f, 188f) == CutRange(4000, 5000))
        check(drag(262f, 312f) == CutRange(5000, 6000))
        check(drag(250f, 300f) == CutRange(5000, 6000))
        check(drag(250f, 200f) == CutRange(4000, 5000))
        val clip = CropGesture(CutRange(1000, 3000), 10000, 100f, 500f, 24f, true)
        check(clip.grab == CropGrab.CLIP && clip.drag(450f) == CutRange(8000, 10000))
        check(CropGesture(clip.selection, 10000, 450f, 500f, 26f, true).outsideTap() == clip.selection)
        for (x in listOf(0f, .4f, 5f, 18f, 120f, 400f, 499f, 500f)) {
            val handles = WaveGrips(x, x, 500f, 9f)
            check(handles.left + 9f < x && handles.right - 9f > x)
            check(handles.hit(handles.left, 24f) == CropGrab.START)
            check(handles.hit(handles.right, 24f) == CropGrab.END)
        }
        val rng = Random(865)
        repeat(25000) {
            val n = rng.nextLong(1, 200_000_000L)
            val a = rng.nextLong(n + 1)
            val b = rng.nextLong(a, minOf(n, n - minOf(n, MIN_CUT_FRAMES) + a) + 1)
            val region = TrimSelection(n, a, b, true)
            val drag = CropGesture(region.range, n, rng.nextFloat() * 600 - 50, 500f, 26f, true)
            val range = drag.drag(rng.nextFloat() * 800 - 150)
            val next = region.changed(range.start, range.end)
            check(next.range == range && next.duration >= minOf(n, MIN_CUT_FRAMES))
            check(next.toggle().duration >= minOf(n, MIN_CUT_FRAMES))
            check(next.extend(n + 13).duration >= next.duration)
        }
    }

    @Test fun exportDropsOnlyMarkersInTheCutAndKeepsOriginalPositionsInTheEditor() {
        val all = listOf(500L, 1000, 2100, 3400, 4100)
        val cues = all.fold(CueList.EMPTY) { c, frame -> c.add(frame, 5000) }
        val kept = cues.retained(1000, 2400)
        check(kept.entries.map { it.frame } == listOf(500L, 1000, 1700))
        check(kept.at(1000)?.label == cues.at(3400)?.label)
        check(cues.entries.map { it.frame } == all && cues.retained(0, 0) === cues)
        val p = defaultParams()
        val lengths = listOf(500L, 500L, 700L, 900L)
        check(wavePieces(kept, 0, 2600, p, 2600).map { it.frames } == lengths)
        p[Param.REVERSE] = 1.0
        check(wavePieces(kept, 0, 2600, p, 2600).map { it.frames } == lengths.reversed())
    }

    @Test fun captionsAndWordMarksUseTheJoinedClockBeforeSpeedAndReverse() {
        val value = TimedText(listOf(Cue(0, "A"), Cue(500, "B"), Cue(1600, "C"),
            Cue(2100, "D"), Cue(2600, "E")), true)
        val p = defaultParams()
        val start = 500 * 48L
        val removed = 1600 * 48L
        val n = 1400 * 48L
        val kept = value.rendered(0, n, p, 0, start, removed)
        check(kept.map { it.text } == listOf("A", "D", "E"))
        check(kept.map { it.at } == listOf(0L, 500L, 1000L))
        check(kept.last().until == 1400L)
        val words = TimedText(listOf(Cue(0, "a b c", listOf(WordMark(0, 0), WordMark(900, 2),
            WordMark(2100, 4)))), true).rendered(0, n, p, 0, start, removed).single()
        check(words.words == listOf(WordMark(0, 0), WordMark(500, 4)))
        p[Param.SPEED] = 2.0
        p[Param.REVERSE] = 1.0
        val reversed = value.rendered(0, n, p, 0, start, removed)
        check(reversed.map { it.text } == listOf("E", "D", "A"))
        check(reversed.map { it.at } == listOf(0L, 200L, 450L))
        check(reversed.last().until == 700L)
    }

    @Test fun savedProjectsTakeABUndoAndOldSessionsKeepTheirOwnModes() {
        val p = defaultParams()
        val regular = EditPoint(p, 2000, 5500, false, false)
        val cut = EditPoint(p, 2000, 5500, false, false, true)
        val parked = EditPoint(p, 5000, 5000, false, false, true)
        val history = EditTimeline()
        history.record(regular)
        history.record(cut, -1)
        history.finish(parked)
        check(history.undo(parked)!!.same(cut))
        check(history.undo(cut)!!.same(regular))
        check(history.redo(regular)!!.same(cut))
        check(history.switch(cut)!!.same(cut))
        check(history.switch(parked)!!.same(cut))
        val saved = SavedSession("Test.wav", "", "", 2000, 5500, 5900, p, RepeatMode.TRACK,
            false, false, ExportOptions(), notes = history.notes(CueList.EMPTY), removeInside = true)
        val json = encodeSession(saved)
        val restored = decodeSession(json, 10000)
        check(restored.removeInside && restored.cursor == 5900L)
        check(restored.notes.alternate!!.same(parked))
        fun item(edit: SavedSession) = StudioProject("46bf23ee-554c-4495-9341-9af984d5dd31", "test",
            1, "e".repeat(64), 937, 10000, edit, intArrayOf(2, 4))
        val project = item(restored)
        check(project.listeningFrames == 6500L)
        check(project.playback(10000, RepeatMode.TRACK).cursor == 0L)
        val edge = item(restored.copy(start = 10000, end = 10000))
        check(edge.playback(11000, null).end == 10000L)
        json.remove("remove_inside")
        val old = decodeSession(json, 10000)
        check(!old.removeInside && old.cursor == old.start)
        json.put("remove_inside", true).put("start", 0).put("end", 10000)
        check(!decodeSession(json, 10000).removeInside)
    }

    @Test fun gripsStayOutsideTheWaveAndHiddenEdgesDoNotCatchZoomedDrags() {
        val grips = WaveGrips(0f, 372f, 372f, 7.5f)
        check(grips.left - 7.5f >= -17f && grips.left + 7.5f < 0f)
        check(grips.right + 7.5f <= 389f && grips.right - 7.5f > 372f)
        check(grips.hit(-10f, 24f) == CropGrab.START)
        check(grips.hit(381f, 24f) == CropGrab.END)
        check(grips.hit(186f, 24f) == null)
        val zoomed = WaveGrips(-100f, 414f, 372f, 7.5f)
        check(zoomed.hit(0f, 24f) == null && zoomed.hit(372f, 24f) == null)
        val selected = CutRange(2000L, 8000L)
        for (x in listOf(88f, 412f)) {
            check(CropGesture(selected, 10000L, x, 500f, 26f, true).onGrip(24f))
        }
        check(!CropGesture(selected, 10000L, 260f, 500f, 26f, true).onGrip(24f))
    }

    @Test fun stalePlaybackReportsCannotReplaceASeekOnTheJoinedTimeline() {
        val old = EngineConfig(defaultParams(), 0, 10000)
        val edit = old.copy(end = 6500, cutAt = 2000, cutFrames = 3500)
        val file = PlayingFile(File("test.pcm"), old, 7000)
        file.reposition(7000)
        file.reselect(edit, 3500)
        check(file.takeSeek(old) == -1L)
        file.report(old, 7350)
        check(file.position == 3500L)
        check(file.takeSeek(edit) == 3500L)
        file.reposition(20)
        file.report(edit, 3577)
        check(file.position == 20L && file.takeSeek(edit) == 20L)
        file.report(edit, 37)
        check(file.position == 37L && file.takeSeek(edit) == -1L)
    }

    @Test fun liveTrimNeverPostsASeekOrDrainsThePreviousSelection() {
        val old = EngineConfig(defaultParams(), 0, 10000)
        val edit = old.copy(end = 6500, cutAt = 2000, cutFrames = 3500)
        val file = PlayingFile(File("test.pcm"), old, 7000)
        val chain = PlaybackChain {}
        val id = chain.begin(file)
        file.reselect(edit, 3500)
        check(file.position == 3500L && file.takeSeek(edit) == -1L)
        check(!chain.drained(id, file, old) && chain.running)
        file.report(old, 7350)
        check(file.position == 3500L)
        file.report(edit, 3812)
        check(file.position == 3812L)
        check(chain.drained(id, file, edit))
    }

    @Test fun preciseTrimSearchesOutwardsWithoutBringingDeletedAudioBack() {
        val file = File.createTempFile("cut", ".pcm")
        try {
            val samples = ByteBuffer.allocate(8000 * 8).order(ByteOrder.LITTLE_ENDIAN)
            repeat(8000) { i ->
                val level = if (i in 2100..2699 || i in 4700..5299) 0f else .7f
                samples.putFloat(level).putFloat(-level)
            }
            file.writeBytes(samples.array())
            PrecisionCut(file, 8000).use { scan ->
                val cut = CutRange(2700, 4700)
                check(scan.adjust(cut, EdgeAction.TRIM, paddingMs = 0, inside = true) == CutRange(2100, 5300))
                for (selection in listOf(cut, CutRange(0, 0), CutRange(8000, 8000),
                    CutRange(0, 7100), CutRange(2200, 2201), CutRange(1, 7761))) {
                    for (action in EdgeAction.entries) {
                        val next = scan.adjust(selection, action, inside = true) ?: continue
                        check(next.start in 0..selection.start && next.end in selection.end..8000L)
                        check(8000 - next.length >= 240L)
                    }
                }
            }
        } finally { file.delete() }
    }
}
