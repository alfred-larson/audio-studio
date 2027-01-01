package studio.audio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.*

// One small mask atlas shared by Canvas and OpenGL. Branches are drawn
// once, never tessellated by a composable or recalculated per fragment.
internal object SnowCrystals {
    const val TILE = 128
    const val RADIUS = 56f
    const val COLUMNS = 4
    const val COUNT = 8
    private const val ANGLES = 2048

    // Pack the pose with opacity so the particle pass still uses one vec4.
    fun pose(variant: Int, angle: Float, opacity: Float): Float {
        val step = (angle * (ANGLES / (2f * PI.toFloat()))).roundToInt() and (ANGLES - 1)
        return (step * COUNT + variant) + opacity * .5f
    }

    val atlas: Bitmap by lazy {
        val image = Bitmap.createBitmap(TILE * COLUMNS, TILE * (COUNT / COLUMNS), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        for (variant in 0 until COUNT) {
            canvas.save()
            canvas.translate(TILE * ((variant % COLUMNS) + .5f), TILE * ((variant / COLUMNS) + .5f))
            crystal(canvas, paint, variant)
            canvas.restore()
        }
        image
    }

    private fun crystal(c: Canvas, paint: Paint, kind: Int) {
        // Leave the inner third of each arm open. Small filled centres or
        // branches meeting the next arm merge into a disc through the glass.
        val arm = Path()
        fun needle(start: Float, end: Float, rise: Float, halfWidth: Float) {
            val dx = end - start
            val scale = halfWidth / hypot(dx, rise)
            val x = rise * scale
            val y = dx * scale
            arm.moveTo(start - x, y)
            arm.lineTo(start + dx * .65f - x * .76f, rise * .65f + y * .76f)
            arm.lineTo(end, rise)
            arm.lineTo(start + dx * .65f + x * .76f, rise * .65f - y * .76f)
            arm.lineTo(start + x, -y)
            arm.close()
        }
        fun pair(at: Float, end: Float, spread: Float, width: Float = 1.65f) {
            needle(at, end, spread, width)
            needle(at, end, -spread, width)
        }
        needle(0f, RADIUS, 0f, 2.15f)
        when (kind) {
            0 -> { pair(19f, 33f, 11f); pair(31f, 46f, 14f) }
            1 -> pair(25f, 45f, 18f, 2.1f)
            2 -> { pair(23f, 39f, 15f); pair(38f, 49f, 8f) }
            3 -> { pair(17f, 30f, 9f); pair(32f, 40f, 15f, 1.9f) }
            4 -> pair(28f, 42f, 17f, 2f)
            5 -> { pair(20f, 36f, 13f); pair(35f, 49f, 11f) }
            6 -> { pair(21f, 31f, 12f); pair(30f, 45f, 16f) }
            7 -> { pair(24f, 42f, 14f, 2f); pair(40f, 50f, 6f, 1.3f) }
        }
        repeat(6) {
            c.drawPath(arm, paint)
            c.rotate(60f)
        }
    }
}
