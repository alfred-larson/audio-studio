package studio.audio

/** Edits contain no PCM. A null end follows the file while more frames arrive. */
internal class EditPoint(
    val values: DoubleArray,
    val start: Long,
    val end: Long?,
    val bypass: Boolean,
    val keepTail: Boolean,
    val removeInside: Boolean = false,
    val stems: StemMix? = null
) {
    fun independentCopy() = EditPoint(values.copyOf(), start, end, bypass, keepTail, removeInside, stems)

    fun same(other: EditPoint): Boolean = start == other.start && end == other.end &&
        removeInside == other.removeInside && bypass == other.bypass && keepTail == other.keepTail &&
        values.contentEquals(other.values) && stems.matches(other.stems)

    fun bounds(frames: Long): Pair<Long, Long> {
        if (removeInside && frames > 0L) {
            val from = start.coerceIn(0, frames)
            val last = if (from == 0L) frames - 1 else frames
            return from to (end ?: frames).coerceIn(from, last)
        }
        val minimum = minOf(frames, 240L)
        val from = start.coerceIn(0L, frames - minimum)
        val to = (end ?: frames).coerceIn(from + minimum, frames)
        return from to to
    }
}

internal data class EditAvailability(
    val undo: Boolean = false,
    val redo: Boolean = false,
    val second: Boolean = false,
    val comparing: Boolean = false
)

/** Two independent takes. The first switch creates B as a copy of A.
 * Dragging either trim handle or an XY EQ node produces a single undo step. */
internal class EditTimeline(
    private val capacity: Int = 64,
    notes: ClipNotes = ClipNotes()
) {
    private class Branch {
        val undo = ArrayDeque<EditPoint>()
        val redo = ArrayDeque<EditPoint>()
        var parked: EditPoint? = null
    }

    private val slots = arrayOf(Branch(), Branch())
    private var active = 0
    private val current get() = slots[active]
    private var gesture: Int? = null
    private var initial: EditPoint? = null

    init {
        require(capacity > 0)
        if (notes.alternate != null) {
            active = if (notes.second) 1 else 0
            slots[1 - active].parked = notes.alternate.independentCopy()
        }
    }

    fun notes(cues: CueList) = ClipNotes(cues, slots[1 - active].parked?.independentCopy(), active == 1)

    fun state() = EditAvailability(
        undo = initial != null || current.undo.isNotEmpty(),
        redo = initial == null && current.redo.isNotEmpty(),
        second = active == 1,
        comparing = slots[1 - active].parked != null
    )

    private fun push(point: EditPoint) {
        current.redo.clear()
        if (current.undo.size >= capacity) current.undo.removeFirst()
        current.undo.addLast(point)
    }

    fun record(before: EditPoint, group: Int? = null) {
        if (group != null && group == gesture) return
        finish(before)
        if (group == null) push(before.independentCopy())
        else {
            gesture = group
            initial = before.independentCopy()
        }
    }

    fun finish(after: EditPoint) {
        val start = initial ?: return
        if (!start.same(after)) push(start)
        initial = null
        gesture = null
    }

    fun undo(point: EditPoint): EditPoint? {
        finish(point)
        val previous = current.undo.removeLastOrNull() ?: return null
        current.redo.addLast(point.independentCopy())
        return previous
    }

    fun redo(point: EditPoint): EditPoint? {
        finish(point)
        val next = current.redo.removeLastOrNull() ?: return null
        current.undo.addLast(point.independentCopy())
        return next
    }

    fun switch(point: EditPoint): EditPoint {
        finish(point)
        current.parked = point.independentCopy()
        active = 1 - active
        val next = current.parked ?: point.independentCopy()
        current.parked = null
        return next
    }

    fun copyToOther(point: EditPoint) {
        finish(point)
        val other = slots[1 - active]
        val previous = other.parked
        if (previous != null && !previous.same(point)) {
            if (other.undo.size >= capacity) other.undo.removeFirst()
            other.undo.addLast(previous)
            other.redo.clear()
        }
        other.parked = point.independentCopy()
    }
}
