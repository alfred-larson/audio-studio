package studio.audio

private fun samplePoint(id: Int) = EditPoint(
    doubleArrayOf(id.toDouble(), -1.0, 0.125),
    id.toLong(), if (id % 2 == 0) null else 999L,
    id % 3 == 2, id % 4 == 2
)

fun main() {
    val history = EditTimeline(64)
    val a = samplePoint(0)
    check(history.state() == EditAvailability())
    check(history.undo(a) == null && history.redo(a) == null)
    repeat(10000) { history.record(samplePoint(it), 77) }
    val applied = samplePoint(10000)
    history.finish(applied)
    check(history.undo(applied)!!.same(a))
    check(!history.state().undo && history.state().redo)
    history.record(a, 3)
    history.record(applied, 3)
    history.finish(a)
    check(!history.state().undo && history.state().redo)
    check(history.redo(a)!!.same(applied))
    val b = history.switch(applied)
    check(b.same(applied))
    check(history.state() == EditAvailability(second = true, comparing = true))
    applied.values[0] = 100.0
    history.record(b)
    b.values[0] = 1.0
    check(history.switch(b).same(samplePoint(10000)))
    check(!history.state().second)
    check(history.undo(samplePoint(10000))!!.same(a))
    check(history.switch(a).same(b))
    check(history.undo(b)!!.same(samplePoint(10000)))
    history.copyToOther(samplePoint(222))
    check(history.switch(samplePoint(10000)).same(samplePoint(222)))
    check(history.undo(samplePoint(222))!!.same(a))
    val stream = EditTimeline()
    val open = EditPoint(doubleArrayOf(.5), 500, null, false, true)
    val cut = EditPoint(doubleArrayOf(.5), 500, 1400, false, true)
    stream.record(open, 1)
    stream.record(cut, 2)
    check(stream.undo(a)!!.bounds(7450) == 500L to 1400L)
    check(stream.undo(cut)!!.bounds(7450) == 500L to 7450L)
    check(cut.bounds(6) == 0L to 6L)
    check(cut.bounds(0) == 0L to 0L)
    check(cut.bounds(523) == 283L to 523L)
    val limited = EditTimeline(64)
    repeat(500) { limited.record(samplePoint(it)) }
    for (i in 499 downTo 436) check(limited.undo(samplePoint(i + 1))!!.same(samplePoint(i)))
    check(limited.undo(samplePoint(436)) == null)
    check(limited.redo(samplePoint(436))!!.same(samplePoint(437)))
    limited.record(samplePoint(437))
    check(limited.redo(a) == null)
    println("Edit timeline OK: 10000 updates coalesced, 64 undo steps, independent A/B branches, growing and tiny files")
}
