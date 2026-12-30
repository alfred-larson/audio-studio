package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** A two-handle overview. Vertical motion always belongs to the scrolling editor. */
@Composable
internal fun CropTrack(vm: StudioViewModel, audio: AudioSource) {
    val total = audio.frames
    if (total <= 0L) return
    val current by rememberUpdatedState(total)
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    val start = vm.start
    val end = vm.end
    val wave = audio.waveform
    val grips = 9.dp
    val inset = with(LocalDensity.current) { grips.toPx() }
    val shape = with(LocalDensity.current) { 12.dp.toPx() }
    val bars = remember(wave) {
        val n = wave.size / 3
        val samples = FloatArray(min(n, 240))
        var maxPeak = .016f
        for (i in samples.indices) {
            var peak = 0f
            for (j in i * n / samples.size until (i + 1) * n / samples.size) {
                val value = max(wave[3*j], -wave[3*j + 1])
                if (value.isFinite()) peak = max(peak, value)
            }
            samples[i] = peak
            maxPeak = max(maxPeak, peak)
        }
        for (i in samples.indices) samples[i] /= maxPeak
        samples
    }

    BoxWithConstraints(Modifier.fillMaxWidth().height(62.dp).pointerInput(audio.pcm, inset) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val n = current
            val span = size.width - 2 * inset
            if (span <= 0 || vm.start >= vm.end || vm.end > n || vm.busy) return@awaitEachGesture
            val action = CropGesture(CutRange(vm.start, vm.end), n, down.position.x - inset, span, 18.dp.toPx())
            var moving = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val move = event.changes.singleOrNull() ?: break
                    if (move.id != down.id || move.isConsumed) break
                    if (!moving) {
                        val shift = move.position - down.position
                        when (strokeDirection(shift.x, shift.y, viewConfiguration.touchSlop)) {
                            StrokeDirection.VERTICAL -> break
                            StrokeDirection.HORIZONTAL -> {
                                haptics.click()
                                moving = true
                            }
                            StrokeDirection.WAIT -> {
                                if (move.pressed) continue
                                move.consume()
                                if (action.inSelection) vm.seek(action.frame(action.initial))
                                else {
                                    val next = action.outsideTap()
                                    if (next != action.selection) {
                                        vm.trim(next.start, next.end)
                                        vm.finishEdit()
                                    }
                                }
                                break
                            }
                        }
                    }
                    if (!move.pressed) break
                    move.consume()
                    val snap = vm.beats.grid?.takeIf { vm.beats.magnetic }
                    val next = action.drag(move.position.x - inset) { frame -> snap?.nearest(frame, n) ?: frame }
                    if (action.grab == CropGrab.CLIP) vm.crop(next.start, next.end, gesture = true)
                    else vm.trim(next.start, next.end)
                }
            } finally {
                if (moving) vm.finishEdit()
            }
        }
    }) {
        val span = (constraints.maxWidth - 2 * inset).coerceAtLeast(1f)
        fun x(frame: Long) = inset + (frame.toDouble() / total * span).toFloat()
        val left = x(start)
        val right = x(end)
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height * .76f
            val y = (size.height - h) / 2f
            drawRoundRect(scheme.surfaceVariant, Offset(0f, y), Size(size.width, h), CornerRadius(shape))
            drawRect(scheme.primary.copy(.14f), Offset(left, y), Size(right - left, h))
            val lane = span / bars.size.coerceAtLeast(1)
            for (i in bars.indices) {
                val at = inset + lane * (i + .5f)
                val half = max(1f, h * bars[i] * .38f)
                val ink = if (at in left..right) scheme.primary else scheme.onSurfaceVariant.copy(.33f)
                drawLine(ink, Offset(at, center.y - half), Offset(at, center.y + half), lane * .7f,
                    cap = StrokeCap.Round)
            }
            drawGrip(left, inset, h, scheme.primary, scheme.onPrimary)
            drawGrip(right, inset, h, scheme.primary, scheme.onPrimary)
        }
        for (isLeft in listOf(true, false)) {
            val minLength = minOf(MIN_CUT_FRAMES, total)
            val lo = if (isLeft) 0L else start + minLength
            val hi = if (isLeft) end - minLength else total
            val frame = if (isLeft) start else end
            val offset = x(frame)
            fun update(next: Long): Boolean {
                val value = next.coerceIn(lo, hi)
                if (value == frame) return false
                if (isLeft) vm.trim(value, vm.end) else vm.trim(vm.start, value)
                vm.finishEdit()
                return true
            }
            // TalkBack and keyboards can operate either end without dragging.
            Box(Modifier.offset {
                IntOffset((offset - 22.dp.toPx()).roundToInt().coerceIn(0, (constraints.maxWidth - 44.dp.roundToPx()).coerceAtLeast(0)), 0)
            }.width(44.dp).fillMaxHeight().semantics {
                contentDescription = if (isLeft) appText(R.string.ui_trim_start) else appText(R.string.ui_trim_end)
                stateDescription = formatTime(frame)
                progressBarRangeInfo = ProgressBarRangeInfo(frame.toFloat(), lo.toFloat()..hi.toFloat())
                setProgress { requested -> requested.isFinite() && update(requested.roundToLong()) }
            }.onKeyEvent { key ->
                if (key.type != KeyEventType.KeyDown) false
                else when (key.key) {
                    Key.DirectionLeft -> update(frame - 480)
                    Key.DirectionRight -> update(frame + 480)
                    else -> false
                }
            }.focusable())
        }
    }
    Text(
        if (start == 0L && end == total) appText(R.string.ui_drag_the_waveform_edges_to_select_a)
        else appText(R.string.ui_drag_the_middle_to_move_the_selection),
        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
    )
    Spacer(Modifier.height(6.dp))
}

private fun DrawScope.drawGrip(x: Float, half: Float, h: Float, fill: Color, mark: Color) {
    val y = (size.height - h) / 2f - 2.dp.toPx()
    drawRoundRect(fill, Offset(x - half, y), Size(2 * half, size.height - 2 * y),
        CornerRadius(half * .73f))
    for (delta in listOf(-.24f, .24f)) {
        drawLine(mark, Offset(x + half * delta, center.y - h * .17f),
            Offset(x + half * delta, center.y + h * .17f), 1.6.dp.toPx(), cap = StrokeCap.Round)
    }
}
