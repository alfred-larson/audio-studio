package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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
internal fun CropTrack(vm: StudioViewModel, audio: AudioSource, stem: Stem? = null) {
    val total = audio.frames
    if (total <= 0L) return
    val current by rememberUpdatedState(total)
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    fun selection() = if (stem == null) vm.selection else vm.laneSelection()
    fun drag(a: Long, b: Long, move: Boolean = false) {
        if (stem != null) {
            if (vm.stemMix?.track == stem) vm.stemTrim(a, b, snap = !move)
        } else if (move) vm.crop(a, b, gesture = true)
        else vm.trim(a, b)
    }
    val region = selection()
    val start = region.a
    val end = region.b
    val inside = region.inside
    val wave = audio.waveform
    // Grips bracket the exact boundaries even when the two markers coincide.
    val half = with(LocalDensity.current) { 11.dp.toPx() }
    val inset = with(LocalDensity.current) { 24.dp.toPx() }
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

    BoxWithConstraints(Modifier.fillMaxWidth().height(68.dp).pointerInput(audio.pcm, inset, inside, stem) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val n = current
            val span = size.width - 2 * inset
            val selected = selection()
            if (span <= 0 || selected.frames != n || selected.inside != inside || vm.busy) return@awaitEachGesture
            val action = CropGesture(selected.range, n, down.position.x - inset, span, 26.dp.toPx(), inside)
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
                                if (action.onGrip(inset)) break
                                if (inside || action.inSelection) vm.seekDisplay(action.frame(action.initial))
                                else {
                                    val next = action.outsideTap()
                                    if (next != action.selection) {
                                        drag(next.start, next.end)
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
                    drag(next.start, next.end, move = action.grab == CropGrab.CLIP)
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
            drawRect((if (inside) scheme.error else scheme.primary).copy(.14f),
                Offset(left, y), Size(right - left, h))
            val lane = span / bars.size.coerceAtLeast(1)
            for (i in bars.indices) {
                val at = inset + lane * (i + .5f)
                val half = max(1f, h * bars[i] * .38f)
                val ink = if ((at >= left && at < right) != inside) scheme.primary
                    else scheme.onSurfaceVariant.copy(.33f)
                drawLine(ink, Offset(at, center.y - half), Offset(at, center.y + half), lane * .7f,
                    cap = StrokeCap.Round)
            }
            drawTrimGrip(left - inset / 2, half, h + 4.dp.toPx(), true, scheme.primary, scheme.onPrimary)
            drawTrimGrip(right + inset / 2, half, h + 4.dp.toPx(), false, scheme.primary, scheme.onPrimary)
        }
        for (isLeft in listOf(true, false)) {
            val lo = region.range.at(isLeft, 0, total, inside).edge(isLeft)
            val hi = region.range.at(isLeft, total, total, inside).edge(isLeft)
            val frame = if (isLeft) start else end
            val offset = if (isLeft) left - inset else right + inset
            fun update(next: Long): Boolean {
                val value = next.coerceIn(lo, hi)
                if (value == frame) return false
                if (isLeft) drag(value, selection().b) else drag(selection().a, value)
                vm.finishEdit()
                return true
            }
            // TalkBack and keyboards can operate either end without dragging.
            Box(Modifier.offset {
                IntOffset((offset - 24.dp.toPx()).roundToInt().coerceIn(0, (constraints.maxWidth - 48.dp.roundToPx()).coerceAtLeast(0)), 0)
            }.width(48.dp).fillMaxHeight().semantics {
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
    val small = MaterialTheme.typography.bodySmall
    if (inside && start != end) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            @Composable fun RowScope.Time(label: String, frames: Long, alignment: Alignment.Horizontal) {
                Column(Modifier.weight(1f), horizontalAlignment = alignment) {
                    Text(label, style = small, color = scheme.onSurfaceVariant)
                    Text(formatTime(frames), style = small, fontFamily = LocalNumericFont.current)
                }
            }
            Time(appText(R.string.ui_cut_removed), region.cutFrames, Alignment.Start)
            Time(appText(R.string.ui_cut_kept), region.duration, Alignment.End)
        }
    } else {
        Text(
            when {
                inside -> appText(R.string.ui_remove_inside_help)
                start == 0L && end == total -> appText(R.string.ui_drag_the_waveform_edges_to_select_a)
                else -> appText(R.string.ui_drag_the_middle_to_move_the_selection)
            },
            minLines = 2, style = small, color = scheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(6.dp))
}

internal fun DrawScope.drawTrimGrip(x: Float, half: Float, h: Float, left: Boolean, fill: Color, mark: Color) {
    val y = center.y - h * .5f
    val out = if (left) -1f else 1f
    drawRoundRect(fill, Offset(x - half, y), Size(2 * half, h), CornerRadius(half * .88f))
    drawRoundRect(fill, Offset(if (left) x - half * .25f else x - half, y),
        Size(half * 1.25f, h), CornerRadius(half * .25f))
    val tip = Offset(x + half * .27f * out, center.y)
    val back = x - half * .26f * out
    val stroke = minOf(half * .24f, 2.2.dp.toPx())
    drawLine(mark, Offset(back, center.y - half * .59f), tip, stroke, StrokeCap.Round)
    drawLine(mark, tip, Offset(back, center.y + half * .59f), stroke, StrokeCap.Round)
}
