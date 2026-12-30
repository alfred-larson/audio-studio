package studio.audio

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

private val wavePatterns get() = linkedMapOf(
    appText(R.string.ui_ramp) to listOf(.62, .68, .8, .97, 1.18, 1.4, 1.45, .90),
    appText(R.string.ui_dive) to listOf(1.0, 1.0, 1.0, .94, .50, .78, 1.2, 1.1),
    appText(R.string.ui_two_waves) to listOf(1.0, 1.28, 1.0, .72, 1.0, 1.14, 1.0, .86)
)

@Composable
internal fun DrawingControls(vm: StudioViewModel, curve: SpeedSweep, selected: Int, select: (Int) -> Unit) {
    val n = curve.points.size
    val scheme = MaterialTheme.colorScheme
    Text(appText(R.string.ui_draw_across_the_graph_or_tap_a),
        color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 5.dp))

    val index = selected.coerceIn(0, n - 1)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { select((index + n - 1) % n) }) {
            StudioIcon(Glyph.Back, appText(R.string.ui_previous_point), Modifier.size(19.dp))
        }
        Box(Modifier.weight(1f)) {
            key(index) {
                ParamSlider(vm, Control(Param.PATH_FIRST + index, appText(R.string.ui_point_of, index + 1, n), .25, 2.0, .001, "×"))
            }
        }
        IconButton(onClick = { select((index + 1) % n) }) {
            StudioIcon(Glyph.Forward, appText(R.string.ui_next_point), Modifier.size(19.dp))
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(appText(R.string.ui_points), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            ChoiceRow(speedPathSizes.map { it.toString() }, n.toString()) { choice ->
                val count = choice.toInt()
                if (count != n) {
                    select((index.toDouble() * count / n).roundToInt() % count)
                    vm.setSweep(curve.samplePath(count))
                }
            }
        }
    }
    ChoiceRow(wavePatterns.keys.toList() + appText(R.string.ui_from_two_points)) { name ->
        val next = wavePatterns[name]?.let { curve.copy(points = it) } ?: curve.copy(points = emptyList())
        select(0)
        vm.setSweep(next.samplePath(n))
    }
}

/** A vertical gesture belongs to the surrounding editor. A tap sets one
 * point, a horizontal stroke fills skipped points and commits as one undo. */
@Composable
internal fun DrawingPad(
    vm: StudioViewModel, curve: SpeedSweep, phase: DoubleState, selected: Int, select: (Int) -> Unit
) {
    val n = curve.points.size
    val scheme = MaterialTheme.colorScheme
    val accent = if (vm.bypass) scheme.onSurfaceVariant else scheme.primary
    val current by rememberUpdatedState(curve)
    val choose by rememberUpdatedState(select)
    val haptics = rememberPixelHaptics()
    val inset = 8.dp
    val flat = LocalVisualMode.current.simple
    Box(Modifier.fillMaxWidth().height(154.dp)
        .semantics { contentDescription = appText(R.string.ui_speed_curve_from_0_25_to_2, n) }
        .pointerInput(vm, vm.source?.pcm?.name, n) {
            val edge = inset.toPx()
            val hit = 7.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown()
                val width = size.width - 2 * edge
                val height = size.height - 2 * edge
                if (width <= 0f || height <= 0f || vm.busy) return@awaitEachGesture
                fun index(p: Offset) = ((p.x - edge) * n / width).roundToInt().coerceIn(0, n)
                fun rate(p: Offset): Double {
                    val raw = (2.0 - (p.y - edge) * 1.75 / height).coerceIn(.25, 2.0)
                    return if (abs(raw - 1.0) <= .018) 1.0 else raw
                }
                var last = index(down.position)
                var value = rate(down.position)
                var changed = false
                var drawing = current
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        if (!changed) {
                            val delta = change.position - down.position
                            when (strokeDirection(delta.x, delta.y, viewConfiguration.touchSlop)) {
                                StrokeDirection.VERTICAL -> break
                                StrokeDirection.WAIT -> {
                                    if (change.pressed) continue
                                    change.consume()
                                    choose(last % n)
                                    val old = drawing.points[last % n]
                                    if (abs(old - value) * height / 1.75 > hit) {
                                        vm.setSweep(drawing.drawPath(last, value, last, value))
                                    }
                                    haptics.click()
                                    break
                                }
                                StrokeDirection.HORIZONTAL -> {
                                    changed = true
                                    haptics.click()
                                }
                            }
                        }
                        change.consume()
                        val next = index(change.position)
                        val speed = rate(change.position)
                        drawing = drawing.drawPath(last, value, next, speed)
                        choose(next % n)
                        vm.setSweep(drawing, gesture = Param.PATH_ENABLED)
                        last = next
                        value = speed
                        if (!change.pressed) break
                    }
                } finally {
                    if (changed) vm.finishEdit()
                }
            }
        }
        .drawWithCache {
            val edge = inset.toPx()
            val w = (size.width - 2 * edge).coerceAtLeast(1f)
            val h = size.height - 2 * edge
            fun x(f: Double) = edge + w * f.toFloat()
            fun y(rate: Double) = edge + h * ((2.0 - rate) / 1.75).toFloat()
            val steps = n * 16
            val line = Path().apply {
                moveTo(x(0.0), y(curve.points.first()))
                for (i in 1..steps) {
                    val f = i.toDouble() / steps
                    lineTo(x(f), y(curve.rateAt(f)))
                }
            }
            val fill = Path().apply {
                addPath(line)
                lineTo(x(1.0), y(.25))
                lineTo(x(0.0), y(.25))
                close()
            }
            val grid = accent.copy(.15f)
            val unity = accent.copy(.46f)
            val ticks = doubleArrayOf(.25, .5, 1.0, 1.5, 2.0)
            val tint = Brush.verticalGradient(listOf(accent.copy(.23f), accent.copy(0f)))
            val stroke = Stroke(width = 2.3.dp.toPx(), cap = StrokeCap.Round)
            val dot = minOf(4.dp.toPx(), .28f * w / n)
            val ring = 6.7.dp.toPx()
            val width = 1.dp.toPx()
            onDrawBehind {
                for (t in ticks) {
                    val level = y(t)
                    drawLine(if (t == 1.0) unity else grid, Offset(edge, level), Offset(edge + w, level), width)
                }
                for (i in 0..n) {
                    val px = x(i.toDouble() / n)
                    drawLine(grid, Offset(px, edge), Offset(px, edge + h), width)
                }
                if (!flat) drawPath(fill, tint)
                drawPath(line, accent, style = stroke)
                for (i in 0..n) {
                    val point = Offset(x(i.toDouble() / n), y(curve.points[i % n]))
                    if (i % n == selected) {
                        drawCircle(accent, ring, point)
                        drawCircle(scheme.surface, ring * .62f, point)
                    } else drawCircle(accent, dot, point)
                }
                val where = phase.doubleValue
                val playhead = Offset(x(where), y(curve.rateAt(where)))
                drawLine(scheme.onSurface.copy(.58f), Offset(playhead.x, 0f),
                    Offset(playhead.x, size.height), width)
                drawCircle(scheme.onSurface, 2.5.dp.toPx(), playhead)
            }
        })
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("0,25–2×", fontFamily = LocalNumericFont.current, fontSize = 12.sp, color = scheme.onSurfaceVariant)
        Text(appText(R.string.ui_average) + formatted(curve.mean, .01) + "×", fontSize = 12.sp, color = scheme.onSurfaceVariant)
    }
}
