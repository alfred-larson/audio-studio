package studio.audio

import kotlin.math.*

internal enum class CropGrab { START, END, CLIP }
internal enum class StrokeDirection { WAIT, HORIZONTAL, VERTICAL }

/** Wave coordinates exclude the side gutters. Each grip sits entirely
 * outside its own boundary, including at the first and last samples. */
internal class WaveGrips(a: Float, b: Float, width: Float, half: Float) {
    val left = if (a < -1f || a > width + 1f) Float.NEGATIVE_INFINITY else a - half * 1.1f
    val right = if (b < -1f || b > width + 1f) Float.POSITIVE_INFINITY else b + half * 1.1f

    fun hit(x: Float, tolerance: Float): CropGrab? {
        val dl = abs(x - left)
        val dr = abs(x - right)
        return when {
            minOf(dl, dr) > tolerance -> null
            dl <= dr -> CropGrab.START
            else -> CropGrab.END
        }
    }
}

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
    radius: Float,
    private val inside: Boolean = false
) {
    private val left = (selection.start.toDouble() / total * span).toFloat()
    private val right = (selection.end.toDouble() / total * span).toFloat()
    private val closestLeft = initial <= (left + right) * .5f
    private val near = min(abs(initial - left), abs(initial - right)) <= radius
    val inSelection = initial in left..right
    val grab = when {
        !near && inSelection && selection.length < total -> CropGrab.CLIP
        closestLeft -> CropGrab.START
        else -> CropGrab.END
    }

    init {
        require(total > 0 && selection.start >= 0 && selection.end <= total &&
            span.isFinite() && span > 0 && initial.isFinite() && radius.isFinite() && radius >= 0)
        require(if (inside) selection.length in 0 until total else selection.length > 0L)
    }

    private fun delta(x: Float) = (((x - initial).toDouble() / span).coerceIn(-1.0, 1.0) * total).roundToLong()
    fun frame(x: Float): Long = ((x.toDouble() / span).coerceIn(0.0, 1.0) * total).roundToLong()

    fun onGrip(gutter: Float) = initial in (left - gutter)..left || initial in right..(right + gutter)

    fun drag(x: Float, snap: ((Long) -> Long)? = null): CutRange = when (grab) {
        CropGrab.CLIP -> {
            val maxStart = total - selection.length
            val start = (selection.start + delta(x)).coerceIn(0, maxStart)
            val aligned = (snap?.invoke(start) ?: start).coerceIn(0, maxStart)
            CutRange(aligned, aligned + selection.length)
        }
        else -> {
            val left = if (inside && selection.length == 0L && abs(initial - left) < 1f)
                x < initial else grab == CropGrab.START
            val next = if (near) selection.edge(left) + delta(x) else frame(x)
            selection.at(left, next, total, inside)
        }
    }

    fun outsideTap(): CutRange = if (inside || inSelection || near) selection
        else selection.at(closestLeft, frame(initial), total)
}
