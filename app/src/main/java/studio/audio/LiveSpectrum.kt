package studio.audio

import android.os.Build
import android.os.SystemClock

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures

import androidx.compose.foundation.layout.*

import androidx.compose.material3.*

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

import java.util.Locale
import kotlin.math.*

private const val SPECTRUM_POINTS = 384
internal const val FOLLOW_DISPLAY = 0

// Called on Main. The spectrum and scope can overlap, or one can disappear
// while the other is still drawing. Keep one subscription to the output.
internal object OutputCapture {
    private var users = 0

    suspend fun collect(block: suspend () -> Unit) {
        if (++users == 1) NativeAudio.enableSpectrum(true)
        try {
            block()
        } finally {
            if (--users == 0) NativeAudio.enableSpectrum(false)
        }
    }
}

@Stable
class SpectrumSettings {
    var enabled by mutableStateOf(true)
    var peaks by mutableStateOf(true)
    var heatmap by mutableStateOf(false)
    var fps by mutableIntStateOf(FOLLOW_DISPLAY)
    var range by mutableIntStateOf(90)
    var release by mutableIntStateOf(105)
    var weight by mutableStateOf("4.5")
}

// Two vertices per frequency bin. Interpolate the opacity across the strip
// in one draw instead of submitting hundreds of overlapping rectangles.
private class HeatmapStrip {
    private val xy = FloatArray(SPECTRUM_POINTS * 4)
    private val colors = IntArray(SPECTRUM_POINTS * 2)
    private val paint = android.graphics.Paint()

    fun column(i: Int, x: Float, height: Float, argb: Int) {
        xy[4 * i] = x
        xy[4 * i + 2] = x
        xy[4 * i + 3] = height
        colors[2 * i] = argb
        colors[2 * i + 1] = argb
    }

    fun draw(canvas: android.graphics.Canvas) {
        canvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLE_STRIP, xy.size, xy, 0,
            null, 0, colors, 0, null, 0, 0, paint)
    }
}

private class SpectrumBuffers {
    val raw = FloatArray(SPECTRUM_POINTS) { -155f }
    val display = FloatArray(SPECTRUM_POINTS) { -155f }
    val peaks = FloatArray(SPECTRUM_POINTS) { -155f }
    val timers = FloatArray(SPECTRUM_POINTS)
    val weighting = FloatArray(SPECTRUM_POINTS)
    val frequencies = FloatArray(SPECTRUM_POINTS) { index ->
        (20.0 * 1000.0.pow(index.toDouble() / (SPECTRUM_POINTS - 1))).toFloat()
    }
    val curve = Path()
    val fill = Path()
    val peakPath = Path()
    val heatmap by lazy(LazyThreadSafetyMode.NONE) { HeatmapStrip() }
    val bars = FloatArray(48 * 4)
    val markers = FloatArray(48 * 4)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    fun reset() {
        raw.fill(-155f)
        display.fill(-155f)
        peaks.fill(-155f)
        timers.fill(0f)
    }

    fun updateWeighting(mode: String) {
        val slope = mode.toDoubleOrNull() ?: 0.0
        for (i in frequencies.indices) {
            val f = frequencies[i].toDouble()

            weighting[i] = if (mode == "A") {
                val f2 = f * f
                val numerator = 12194.0.pow(2) * f2 * f2
                val denominator = (f2 + 20.6.pow(2)) *
                    sqrt((f2 + 107.7.pow(2)) * (f2 + 737.9.pow(2))) *
                    (f2 + 12194.0.pow(2))

                (20.0 * log10(numerator / denominator) + 2.0).toFloat()
            } else {
                (slope * log2(f / 1000.0)).toFloat()
            }
        }
    }

    fun update(dt: Float, settings: SpectrumSettings) {
        val floor = -settings.range.toFloat()
        val release = settings.release * dt
        val attack = 1f - exp(-dt / 0.006f)

        for (i in display.indices) {
            val target = max(floor - 10f, raw[i] + weighting[i])
            var value = max(floor - 10f, display[i])

            value = if (target > value) {
                value + (target - value) * attack
            } else {
                max(target, value - release)
            }

            display[i] = value

            if (value >= peaks[i]) {
                peaks[i] = value
                timers[i] = 0.24f
            } else if (timers[i] > 0f) {
                timers[i] -= dt
            } else {
                peaks[i] = max(value, peaks[i] - 31f * dt)
            }
        }
    }
}

@Composable
fun LiveSpectrum(playing: Boolean, settings: SpectrumSettings, modifier: Modifier = Modifier, bars: Boolean = false, compact: Boolean = false) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val colors = MaterialTheme.colorScheme

    val buffers = remember { SpectrumBuffers() }
    val scratch = remember { FloatArray(SPECTRUM_POINTS) }
    val revision = remember { mutableIntStateOf(0) }

    var actuallyVisible by remember { mutableStateOf(false) }
    var actualFps by remember { mutableIntStateOf(0) }
    var cursor by remember { mutableFloatStateOf(-1f) }

    val gradient = remember(colors.primary) {
        Brush.verticalGradient(
            listOf(
                colors.primary.copy(alpha = 0.38f),
                colors.primary.copy(alpha = 0.17f),
                colors.primary.copy(alpha = 0.025f)
            )
        )
    }

    LaunchedEffect(settings.weight) {
        buffers.updateWeighting(settings.weight)
    }

    val active = playing && settings.enabled && actuallyVisible
    val targetFps = if (compact) FOLLOW_DISPLAY else settings.fps
    LaunchedEffect(active, lifecycle, targetFps) {
        if (!active) {
            buffers.reset()
            revision.intValue++
            actualFps = 0
            return@LaunchedEffect
        }

        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {

            var previous = 0L
            val interval = if (targetFps > 0) 1_000_000_000L / targetFps else 0L
            var nextFrame = 0L
            var fpsStart = SystemClock.elapsedRealtimeNanos()
            var frameCount = 0

            OutputCapture.collect {
                while (isActive) {
                    val now = withFrameNanos { it }
                    // Only an explicit user choice in the editor can skip a frame.
                    if (interval > 0L) {
                        if (now + 350_000L < nextFrame) continue
                        nextFrame = if (nextFrame == 0L || now - nextFrame > interval * 2L) {
                            now + interval
                        } else {
                            nextFrame + interval
                        }
                    }

                    val success = withContext(Dispatchers.Default) {
                        NativeAudio.readSpectrum(scratch)
                    }

                    if (!success) continue

                    scratch.copyInto(buffers.raw)

                    val dt = if (previous == 0L) {
                        1f / 60f
                    } else {
                        ((now - previous) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
                    }

                    previous = now
                    buffers.update(dt, settings)
                    revision.intValue++
                    frameCount++

                    val elapsed = SystemClock.elapsedRealtimeNanos() - fpsStart

                    if (elapsed >= 800_000_000L) {
                        actualFps = (frameCount * 1_000_000_000.0 / elapsed).roundToInt()
                        frameCount = 0
                        fpsStart = SystemClock.elapsedRealtimeNanos()
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .onVisibilityChanged(minFractionVisible = 0f) { actuallyVisible = it }
            .then(if (compact) Modifier else Modifier.pointerInput(Unit) {
                detectTapGestures(
                    onTap = { point ->
                        cursor = (point.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDoubleTap = { cursor = -1f }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { point ->
                        cursor = (point.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        cursor = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    }
                )
            })
    ) {
        Canvas(modifier = Modifier.fillMaxSize().graphicsLayer()) {
            revision.intValue

            if (!settings.enabled || !playing) return@Canvas

            val w = size.width
            val h = size.height
            val n = SPECTRUM_POINTS
            val range = settings.range.toFloat()

            if (bars) {
                val count = if (compact && w < 160.dp.toPx()) 24 else 48
                val width = w / count
                val levels = buffers.bars
                val markers = buffers.markers
                var used = 0
                val showPeaks = settings.peaks
                for (band in 0 until count) {
                    var level = -155f
                    var peak = -155f
                    for (i in band * n / count until (band + 1) * n / count) {
                        level = max(level, buffers.display[i])
                        peak = max(peak, buffers.peaks[i])
                    }
                    val top = h * (-level / range).coerceIn(0f, 1f)
                    val x = width * (band + .5f)
                    val slot = band * 4
                    levels[slot] = x
                    levels[slot + 1] = top
                    levels[slot + 2] = x
                    levels[slot + 3] = h
                    val y = h * (-peak / range).coerceIn(0f, 1f)
                    if (showPeaks && y < h) {
                        markers[used++] = x - width * .37f
                        markers[used++] = y
                        markers[used++] = x + width * .37f
                        markers[used++] = y
                    }
                }
                // The bars never overlap. Submit each colour in a single draw.
                val canvas = drawContext.canvas.nativeCanvas
                val paint = buffers.paint
                paint.color = colors.primary.toArgb()
                paint.strokeWidth = width * .73f
                canvas.drawLines(levels, 0, count * 4, paint)
                if (used > 0) {
                    paint.color = colors.tertiary.toArgb()
                    paint.strokeWidth = 1.5.dp.toPx()
                    canvas.drawLines(markers, 0, used, paint)
                }
                return@Canvas
            }

            val line = buffers.curve
            val fill = buffers.fill
            val peaks = buffers.peakPath

            line.reset()
            fill.reset()
            peaks.reset()

            fill.moveTo(0f, h)

            val step = w / (n - 1)
            val heat = settings.heatmap
            val strip = if (heat && Build.VERSION.SDK_INT >= 29) buffers.heatmap else null
            val peaksEnabled = settings.peaks

            for (i in 0 until n) {
                val x = i * step
                val level = ((buffers.display[i] + range) / range).coerceIn(0f, 1f)
                val peak = ((buffers.peaks[i] + range) / range).coerceIn(0f, 1f)
                val y = h - level * h
                val peakY = h - peak * h

                if (heat) {
                    val tint = colors.primary.copy(alpha = level * level * 0.19f)
                    if (strip != null) strip.column(i, x, h, tint.toArgb())
                    else drawRect(tint, Offset(x, 0f), Size(step + 0.5f, h))
                }

                if (i == 0) {
                    line.moveTo(x, y)
                    if (peaksEnabled) peaks.moveTo(x, peakY)
                } else {
                    line.lineTo(x, y)
                    if (peaksEnabled) peaks.lineTo(x, peakY)
                }

                fill.lineTo(x, y)
            }

            fill.lineTo(w, h)
            fill.close()

            strip?.draw(drawContext.canvas.nativeCanvas)
            drawPath(fill, gradient)
            drawPath(line, colors.primary.copy(alpha = 0.76f), style = Stroke(1.1.dp.toPx()))

            if (peaksEnabled) {
                drawPath(peaks, colors.primary.copy(alpha = 0.34f), style = Stroke(0.8.dp.toPx()))
            }

            if (cursor >= 0f) {
                val x = cursor * w
                drawLine(
                    color = colors.primary.copy(alpha = 0.48f),
                    start = Offset(x, 0f),
                    end = Offset(x, h),
                    strokeWidth = 1.dp.toPx()
                )
            }
        }

        if (!compact && !bars && playing && settings.enabled && actualFps > 0) {
            Text(
                text = "$actualFps FPS",
                fontSize = 10.sp,
                fontFamily = LocalNumericFont.current,
                color = colors.onSurfaceVariant,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
            )
        }

        if (!compact && cursor >= 0f && active && actualFps > 0) {
            SpectrumTooltip(cursor, buffers.raw, buffers.frequencies)
        }
    }
}

@Composable
private fun SpectrumTooltip(cursor: Float, raw: FloatArray, frequencies: FloatArray) {
    val latestCursor by rememberUpdatedState(cursor)
    var text by remember { mutableStateOf("") }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val index = (latestCursor * (raw.size - 1)).roundToInt().coerceIn(raw.indices)
                text = String.format(Locale.US, appText(R.string.ui_1f_hz_1f_db), frequencies[index], raw[index])
                delay(50)
            }
        }
    }

    val colors = MaterialTheme.colorScheme
    val a = LocalAppearance.current
    Surface(
        color = if (a.liquidGlass) androidx.compose.ui.graphics.Color.Transparent else colors.surface.copy(.94f),
        contentColor = colors.onSurface,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.padding(6.dp).insetGlass(colors.surface.copy(.72f), (a.radius * .55f).dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontFamily = LocalNumericFont.current,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
        )
    }
}

@Composable
fun SpectrumControls(settings: SpectrumSettings) {
    ToggleRow(appText(R.string.ui_live_spectrum), settings.enabled) { settings.enabled = it }

    if (!settings.enabled) return

    ToggleRow(appText(R.string.ui_peak_hold), settings.peaks) { settings.peaks = it }
    ToggleRow(appText(R.string.ui_heatmap), settings.heatmap) { settings.heatmap = it }

    Selection(
        title = appText(R.string.ui_compensation),
        value = settings.weight,
        choices = listOf("0", "1.5", "3", "4.5", "6", "A"),
        onSelect = { settings.weight = it }
    )

    Selection(
        title = appText(R.string.ui_range),
        value = appText(R.string.ui_live_spectrum_db, settings.range),
        choices = listOf(appText(R.string.ui_60_db), appText(R.string.ui_90_db), appText(R.string.ui_120_db)),
        onSelect = { settings.range = it.substringBefore(" ").toInt() }
    )

    Selection(
        title = appText(R.string.ui_decay),
        value = when (settings.release) {
            180 -> appText(R.string.ui_instant)
            105 -> appText(R.string.ui_fast)
            55 -> appText(R.string.ui_normal)
            else -> appText(R.string.ui_smooth)
        },
        choices = listOf(appText(R.string.ui_instant), appText(R.string.ui_fast), appText(R.string.ui_normal), appText(R.string.ui_smooth)),
        onSelect = {
            settings.release = when (it) {
                appText(R.string.ui_instant) -> 180
                appText(R.string.ui_fast) -> 105
                appText(R.string.ui_normal) -> 55
                else -> 25
            }
        }
    )

    val automatic = localText("Частота экрана", "Display refresh rate", "Частота екрана")
    Selection(
        title = appText(R.string.ui_frame_rate),
        value = if (settings.fps == FOLLOW_DISPLAY) automatic else "${settings.fps} FPS",
        choices = listOf(automatic, "30 FPS", "60 FPS", "90 FPS", "120 FPS", "144 FPS", "165 FPS", "240 FPS"),
        onSelect = { settings.fps = it.substringBefore(" ").toIntOrNull() ?: FOLLOW_DISPLAY }
    )
}
