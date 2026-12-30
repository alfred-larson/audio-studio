package studio.audio

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

private val correlationLabels = Array(201) { i ->
    val v = abs(i - 100)
    (if (i < 100) "−" else if (i > 100) "+" else "") + (v / 100) + "," + (v % 100).toString().padStart(2, '0')
}
private val sideLabels = Array(101) { "Side · $it%" }

@Composable
internal fun StereoPlot(field: StereoField, revision: IntState, large: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val pencil = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND } }
    val text = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    } }
    Canvas(modifier.semantics { contentDescription = appText(R.string.ui_vectorscope) }) {
        revision.intValue
        val radius = size.minDimension * (if (large) .42f else .486f)
        if (radius <= 0f) return@Canvas
        val mid = center
        val ink = colors.onSurface
        val line = .75.dp.toPx()
        drawCircle(colors.primary.copy(.05f), radius)
        drawCircle(ink.copy(.20f), radius, style = Stroke(line))
        val grid = ink.copy(.19f)
        if (large) drawCircle(grid, radius * .5f, style = Stroke(line * .7f))
        val axis = radius * .707107f
        for (i in -1..1 step 2) {
            val offset = Offset(i * axis, -axis)
            drawLine(grid, mid + offset, mid - offset, line)
        }
        drawLine(grid, Offset(mid.x, mid.y - radius), Offset(mid.x, mid.y + radius), line)
        drawLine(grid, Offset(mid.x - radius, mid.y), Offset(mid.x + radius, mid.y), line)
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            if (large) {
                text.color = colors.onSurfaceVariant.toArgb()
                text.textSize = min(11.sp.toPx(), radius * .2f)
                canvas.drawText("L", mid.x - radius * .83f, mid.y - axis, text)
                canvas.drawText("R", mid.x + radius * .83f, mid.y - axis, text)
            }
            if (field.count > 0) {
                val count = canvas.save()
                canvas.translate(mid.x, mid.y)
                canvas.scale(radius, radius)
                pencil.strokeWidth = (if (large) 1.65.dp else 1.22.dp).toPx() / radius
                pencil.color = colors.primary.copy(if (large) .66f else .45f).toArgb()
                canvas.drawPoints(field.points, 0, field.count, pencil)
                canvas.restoreToCount(count)
            }
        }
    }
}

@Composable
internal fun CorrelationBar(field: StereoField, revision: IntState, large: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val font = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    } }
    Canvas(modifier.semantics { contentDescription = appText(R.string.ui_l_r_channel_correlation) }) {
        revision.intValue
        val w = size.width
        val h = size.height
        if (w < 1f || h < 1f) return@Canvas
        val correlation = field.correlation
        val side = field.sideEnergy
        val accent = if (correlation < -.2f) scheme.error else scheme.primary
        val y = if (large) h * .53f else h * .72f
        val stroke = minOf(h * .14f, 4.dp.toPx())
        val inset = stroke + 1
        val middle = Offset(w / 2f, y)
        drawLine(scheme.onSurface.copy(.12f), Offset(inset, y), Offset(w - inset, y), stroke)
        drawLine(scheme.onSurface.copy(.6f), middle.copy(y = y - stroke * 1.2f),
            middle.copy(y = y + stroke * 1.2f), 1.dp.toPx())
        if (correlation.isFinite()) {
            val to = middle.copy(x = middle.x + correlation * (middle.x - inset))
            drawLine(accent, middle, to, stroke)
            drawCircle(accent, stroke, to)
        }
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val sub = scheme.onSurfaceVariant.toArgb()
            val value = if (correlation.isNaN()) "—" else correlationLabels[(100 + correlation * 100).roundToInt()]
            font.textSize = minOf(if (large) 21.sp.toPx() else 12.sp.toPx(), h * .38f, w * .118f)
            font.textAlign = Paint.Align.CENTER
            font.color = accent.toArgb()
            canvas.drawText(value, middle.x, y - stroke * 1.9f, font)
            font.textSize = minOf(if (large) 12.sp.toPx() else 10.sp.toPx(), h * .34f, w * .085f)
            font.color = sub
            font.textAlign = Paint.Align.LEFT
            canvas.drawText("−1", 0f, y - stroke * 1.9f, font)
            font.textAlign = Paint.Align.RIGHT
            canvas.drawText("+1", w, y - stroke * 1.9f, font)
            if (large && side.isFinite()) {
                font.textAlign = Paint.Align.CENTER
                canvas.drawText(sideLabels[(side * 100).roundToInt()], middle.x, h * .90f, font)
            }
        }
    }
}
