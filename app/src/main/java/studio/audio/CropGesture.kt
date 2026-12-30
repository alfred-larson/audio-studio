package studio.audio

import kotlin.math.*

internal enum class CropGrab { START, END, CLIP }
internal enum class StrokeDirection { WAIT, HORIZONTAL, VERTICAL }

/** Lock the gesture once. A stationary press must never edit on pointer-down. */
internal fun strokeDirection(dx: Float, dy: Float, slop: Float) = when {
    max(abs(dx), abs(dy)) <= slop -> StrokeDirection.WAIT
    abs(dx) > abs(dy) -> StrokeDirection.HORIZONTAL
    else -> StrokeDirection.VERTICAL
}

/** One horizontal drag uses the original scale, including while a stream grows. */
internal class CropGesture(
    val selection: CutRange,
    val total: Long,
    val initial: Float,
    val span: Float,
    radius: Float
) {
    private val left = (selection.start.toDouble() / total * span).toFloat()
    private val right = (selection.end.toDouble() / total * span).toFloat()
    private val closestLeft = abs(initial - left) <= abs(initial - right)
    private val near = min(abs(initial - left), abs(initial - right)) <= radius
    val inSelection = initial in left..right
    val grab = when {
        !near && inSelection && selection.length < total -> CropGrab.CLIP
        closestLeft -> CropGrab.START
        else -> CropGrab.END
    }

    init {
        require(total > 0 && selection.start >= 0 && selection.end <= total &&
            selection.length >= minOf(MIN_CUT_FRAMES, total) &&
            span.isFinite() && span > 0 && initial.isFinite() && radius.isFinite() && radius >= 0)
    }

    private fun delta(x: Float) = (((x - initial).toDouble() / span).coerceIn(-1.0, 1.0) * total).roundToLong()
    fun frame(x: Float): Long = ((x.toDouble() / span).coerceIn(0.0, 1.0) * total).roundToLong()

    fun drag(x: Float, snap: ((Long) -> Long)? = null): CutRange = when (grab) {
        CropGrab.CLIP -> {
            val maxStart = total - selection.length
            val start = (selection.start + delta(x)).coerceIn(0, maxStart)
            val aligned = (snap?.invoke(start) ?: start).coerceIn(0, maxStart)
            CutRange(aligned, aligned + selection.length)
        }
        else -> {
            val left = grab == CropGrab.START
            val next = if (near) selection.edge(left) + delta(x) else frame(x)
            selection.at(left, next, total)
        }
    }

    fun outsideTap(): CutRange = if (inSelection || near) selection
        else selection.at(closestLeft, frame(initial), total)
}
