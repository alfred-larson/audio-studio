package studio.audio

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random
import kotlin.math.*

fun main() {
    val total = 90L * SAMPLE_RATE
    var marks = CueList.EMPTY.add(8000, total).add(0, total).add(24999, total)
    check(marks.entries.map { it.frame } == listOf(0L, 8000L, 24999L))
    check(marks.add(8000, total) === marks && marks.add(-1, total) === marks)
    check(marks.add(total, total) === marks)
    marks = marks.change(8000, "  Один    \u0000припев 🎧\n", 4)
    check(marks.at(8000)?.label == "Один припев 🎧")
    check(marks.change(8000, " ", 0) === marks)
    check(marks.change(8000, "X", -1) === marks)
    check(marks.nearest(7990, 10, 0, 9000) == 8000L)
    check(marks.nearest(7990, 10, 0, 8000) == null)
    check(marks.nearest(4000, 5510, 0, total) == 0L)
    check(marks.nearest(8000, 10, 9000, total) == null)
    check(marks.nearest(24980, 10, 0, total) == null)
    check(marks.slice(8000, total) == 8000L to 24999L)
    check(marks.slice(24999, total) == 24999L to total)
    check(marks.add(8004, total).slice(8000, total) == null)
    check(marks.remove(0).at(0) == null)
    check(CueList.read(marks.json(), total).entries == marks.entries)
    check(CueList.read(JSONArray().put(1).put(null).put(JSONObject().put("frame", -1L)), total).entries.isEmpty())
    check(CueList.read(marks.json(), 8000).entries.single().frame == 0L)
    check(CueList.title("x".repeat(47) + "🎧") == "x".repeat(47))
    var maxed = CueList.EMPTY
    repeat(300) { maxed = maxed.add(it * 240L, total) }
    check(maxed.entries.size == 256 && CueList.read(maxed.json(), total).entries == maxed.entries)
    val a = EditPoint(defaultParams(), 137, null, false, false)
    val b = EditPoint(defaultParams().apply {
        this[Param.SWEEP] = 1.0
        this[Param.SWEEP_PERIOD] = 3.125
        this[Param.REVERSE] = 1.0
    }, 20, 200_000, true, true)
    val t = EditTimeline()
    check(t.notes(CueList.EMPTY).json() == null)
    check(t.switch(a).same(a))
    val record = t.notes(marks)
    val json = checkNotNull(record.json())
    check(record.second)
    val notes = ClipNotes.read(JSONObject(json.toString()), total)
    check(notes.cues.entries == marks.entries && notes.second && notes.alternate!!.same(a))
    val resumed = EditTimeline(notes = notes)
    check(resumed.state().second && resumed.state().comparing && !resumed.state().undo)
    check(resumed.switch(b).same(a))
    val again = ClipNotes.read(resumed.notes(marks).json(), total)
    check(!again.second && again.alternate!!.same(b))
    check(EditTimeline(notes = again).switch(a).same(b))
    json.getJSONObject("alternate").put("values", JSONArray().put(0))
    val damaged = ClipNotes.read(json, total)
    check(!damaged.second && damaged.alternate == null && damaged.cues.entries == marks.entries)
    val random = Random(4868)
    repeat(20_000) {
        val frames = random.nextLong(2L, 1_000_000_000L)
        val start = random.nextLong(frames - 1)
        val end = random.nextLong(start+1, frames+1)
        val frame = random.nextLong(frames)
        val display = cuePosition(frame, start, end, true)
        check(cuePosition(display, start, end, true) == frame)
        if (frame !in start until end) check(frame == display)
        else check(display in start until end)
        val span = (frames / (random.nextFloat()*11 + 1)).coerceAtLeast(2f)
        val window = (frames - span) * random.nextFloat()
        val cached = waveCacheStart(window, span)
        check(cached <= window + Math.ulp(window))
        check(window + span <= cached + 2 * span + 2 * Math.ulp(window + span))
    }
    println("Clip notes: 20,000 reverse and zoom windows, 256 cues, independent A/B resume, invalid alternative recovery OK")
}
