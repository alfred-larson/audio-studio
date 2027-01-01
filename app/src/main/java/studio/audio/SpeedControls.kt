package studio.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
internal fun BasicSpeed(vm: StudioViewModel, edit: () -> Unit) {
    // When the project already uses a curve, a fixed rate slider would
    // change a dormant parameter. Point to the active editor instead.
    if (vm.params[Param.SWEEP] > .5) {
        TextButton(onClick = edit, contentPadding = PaddingValues(horizontal = 4.dp)) {
            StudioIcon(Glyph.ShowChart, null, Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(appText(R.string.ui_edit_speed_curve))
        }
        if (vm.params[Param.INDEPENDENT] > .5) ParamSlider(vm, Controls.pitch)
    } else {
        ParamSlider(vm, Controls.speed)
        ParamSlider(vm, Controls.pitch)
    }
    ParamToggle(vm, Param.INDEPENDENT, appText(R.string.ui_independent_pitch))
}

@Composable
internal fun SpeedAutomation(vm: StudioViewModel) {
    val p = vm.params
    val curve = remember(p) { SpeedSweep.active(p) }
    val independent = p[Param.INDEPENDENT] > .5
    ToggleRow(appText(R.string.ui_speed_sweep), curve != null) { vm.toggle(Param.SWEEP, it) }
    if (curve == null) return

    val scheme = MaterialTheme.colorScheme
    var selection by rememberSaveable(vm.source?.pcm?.name) { mutableIntStateOf(0) }
    val selected = selection.coerceIn(0, curve.points.lastIndex.coerceAtLeast(0))
    val modes = listOf(appText(R.string.ui_two_points), appText(R.string.ui_custom_curve))
    ChoiceRow(modes, modes[if (curve.drawn) 1 else 0]) { mode ->
        if (mode == modes.first()) vm.setSweep(curve.copy(points = emptyList()))
        else if (!curve.drawn) {
            val saved = p.savedPath()
            vm.setSweep(if (saved.isEmpty()) curve.samplePath(8) else curve.copy(points = saved))
        }
    }
    SweepTrace(vm, curve, selected) { selection = it }
    if (curve.drawn) {
        DrawingControls(vm, curve, selected) { selection = it }
    } else {
        ChoiceRow(sweepPresets.keys.toList()) { vm.setSweep(sweepPresets.getValue(it)) }
        ParamSlider(vm, Controls.sweepFrom)
        ParamSlider(vm, Controls.sweepTo)
    }
    ParamSlider(vm, Controls.sweepPeriod)
    if (!curve.drawn) Text(
        when {
            curve.from == curve.to -> appText(R.string.ui_both_points_have_the_same_speed_choose)
            else -> appText(R.string.ui_to_the_second_point_and_back_one) + formatted(curve.seconds / 2, .01) + appText(R.string.ui_speed_controls_s)
        },
        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant
    )
    ChoiceRow(
        listOf(appText(R.string.ui_speed_controls_smooth), appText(R.string.ui_with_a_hold)),
        selected = if (curve.held) appText(R.string.ui_with_a_hold) else appText(R.string.ui_speed_controls_smooth)
    ) { vm.toggle(Param.SWEEP_HOLD, it == appText(R.string.ui_with_a_hold)) }

    if (!vm.streaming && vm.source != null) {
        BeatTools(vm, curve)
        curve.fit(vm.end - vm.start)?.let { (cycles, exact) ->
            val fits = abs(exact.seconds - curve.seconds) < 1e-8
            TextButton(
                enabled = !fits,
                onClick = { vm.setSweep(exact) },
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                StudioIcon(if (fits) Glyph.Check else Glyph.Repeat, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text((if (fits) appText(R.string.ui_cycles_in_selection) else appText(R.string.ui_fit_to_selection)) + " · $cycles")
            }
        }
    }
    ParamToggle(vm, Param.INDEPENDENT, appText(R.string.ui_independent_pitch))
    if (independent) {
        ParamSlider(vm, Controls.pitch)
    } else {
        Text(appText(R.string.ui_pitch_changes_with_speed), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
    }
}

// Read the position the hardware has actually played. Buffering and pausing
// freeze the marker; changing the UI frame rate has no effect on the sound.
@Composable
private fun SweepTrace(vm: StudioViewModel, curve: SpeedSweep, selected: Int, select: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val start = vm.start
    val running = vm.playing && !vm.bypass
    val phase = remember(curve, start, vm.cursor, running) {
        mutableDoubleStateOf(curve.phaseAt(vm.playerPosition() - start))
    }
    LaunchedEffect(lifecycle, phase, running) {
        if (!running) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var last = Long.MIN_VALUE
            while (true) {
                withFrameNanos {
                    val current = vm.playerPosition()
                    if (current != last) {
                        phase.doubleValue = curve.phaseAt(current - start)
                        last = current
                    }
                }
            }
        }
    }
    val accent = if (vm.bypass) scheme.onSurfaceVariant else scheme.primary
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).studioFill(scheme.surfaceVariant)
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    vm.bypass -> appText(R.string.ui_original)
                    curve.drawn -> appText(R.string.ui_point, selected + 1) + formatted(curve.points[selected], .01) + "×"
                    else -> appText(R.string.ui_speed)
                },
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f)
            )
            CurrentRate(phase, curve, vm.bypass)
        }
        Spacer(Modifier.height(6.dp))
        if (curve.drawn) DrawingPad(vm, curve, phase, selected, select)
        else Box(Modifier.fillMaxWidth().height(70.dp).drawWithCache {
            val inset = 6.dp.toPx()
            val w = size.width - 2 * inset
            val h = size.height - 2 * inset
            val mid = .5 * (curve.from + curve.to)
            val extent = max(.01, abs(curve.from - curve.to) * .5)
            fun x(fraction: Double) = inset + w * fraction.toFloat()
            fun y(fraction: Double) = size.height * .5f - h * .5f * ((curve.rateAt(fraction) - mid) / extent).toFloat()
            val line = Path().apply {
                moveTo(x(0.0), y(0.0))
                for (i in 1..160) lineTo(x(i / 160.0), y(i / 160.0))
            }
            val fill = Path().apply {
                addPath(line)
                lineTo(x(1.0), size.height)
                lineTo(x(0.0), size.height)
                close()
            }
            val brush = Brush.verticalGradient(listOf(accent.copy(.22f), accent.copy(0f)))
            val stroke = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
            val grid = accent.copy(.16f)
            onDrawBehind {
                for (i in 0..4) {
                    val px = x(.25 * i)
                    drawLine(grid, Offset(px, 0f), Offset(px, size.height), 1.dp.toPx())
                }
                drawPath(fill, brush)
                drawPath(line, accent, style = stroke)
                val where = phase.doubleValue
                val point = Offset(x(where), y(where))
                drawLine(accent.copy(.52f), Offset(point.x, 0f), Offset(point.x, size.height), 1.dp.toPx())
                drawCircle(accent, inset, point)
                drawCircle(scheme.surface, inset * .57f, point)
            }
        })
    }
}

@Composable
private fun CurrentRate(phase: DoubleState, curve: SpeedSweep, bypass: Boolean) {
    val rate by remember(phase, curve, bypass) {
        derivedStateOf { if (bypass) 100 else (curve.rateAt(phase.doubleValue) * 100).roundToInt() }
    }
    Text(
        text = remember(rate) { formatted(rate / 100.0, .01) + " ×" },
        color = MaterialTheme.colorScheme.primary, fontFamily = LocalNumericFont.current,
        fontWeight = FontWeight.Bold, fontSize = 16.sp
    )
}
