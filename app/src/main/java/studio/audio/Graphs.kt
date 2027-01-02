package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.offset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.*

@Composable
fun Waveform(vm: StudioViewModel, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val audio = vm.source
    if (audio != null) {
        key(audio.pcm.name) { TrackWaveform(vm, audio, modifier) }
    } else {
        val colors = MaterialTheme.colorScheme
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(colors.surfaceVariant.copy(alpha = .38f))
                .clickable(enabled = !vm.busy, onClick = onOpen),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(appText(R.string.ui_open_audio), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text("MP3 · WAV · FLAC · AAC · OGG", color = colors.onSurfaceVariant, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun TrackWaveform(vm: StudioViewModel, audio: AudioSource, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val appearance = LocalAppearance.current
    val trip = LocalTripPhase.current
    val foreground = colors.primary
    val background = when {
        appearance.badTrip -> colors.surface.copy(alpha = .60f)
        appearance.iris -> colors.surfaceVariant
        appearance.iridescentGlass -> colors.surfaceVariant.copy(alpha = .45f)
        else -> colors.surfaceVariant.copy(alpha = .64f)
    }
    val muted = colors.onSurfaceVariant

    val position = remember { mutableLongStateOf(vm.selection.display(vm.cursor)) }
    var visible by remember { mutableStateOf(false) }
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(vm.playing, lifecycleOwner, visible) {
        if (!vm.playing || !visible) return@LaunchedEffect

        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val current = vm.selection.display(vm.playerPosition())

                if (position.longValue != current) {
                    position.longValue = current
                }

                withFrameNanos { }
            }
        }
    }

    val values = audio.waveform
    val total = audio.frames
    val reverse = vm.reversed
    val mirror = if (reverse) vm.selection else null
    val haptics = rememberPixelHaptics()
    val cueColors = cuePalette()

    val viewSpan = (total / zoom).coerceAtLeast(2f)
    fun cursorFrame() = if (vm.playing) position.longValue else vm.selection.display(vm.cursor)

    // At 1x the window never moves. Read the changing cursor only at draw time.
    fun windowStart() = if (zoom == 1f) 0f else (
        cursorFrame() - viewSpan / 2f
        ).coerceIn(0f, (total - viewSpan).coerceAtLeast(0f))
    val origin by remember(total, zoom) { derivedStateOf { waveCacheStart(windowStart(), viewSpan) } }
    // Keep an active drag anchored even when more audio arrives under the finger.
    val latestSpan by rememberUpdatedState(viewSpan)
    val latestWindow by rememberUpdatedState(::windowStart)
    val inset = 17.dp
    val gutter = with(LocalDensity.current) { inset.roundToPx().toFloat() }
    val half = with(LocalDensity.current) { 7.5.dp.toPx() }
    val hitRadius = with(LocalDensity.current) { 24.dp.toPx() }
    val touch = remember(audio.pcm) { object {
        var x = 0f
        var width = 1f
        var grab: CropGrab? = null
        var onGrip = false
        var window = 0f
        var span = 0f
        var startFrame = 0L
        var endFrame = 0L
    } }

    Box(
        modifier = modifier
            .onVisibilityChanged(minFractionVisible = 0f) {
                if (it && vm.playing) position.longValue = vm.selection.display(vm.playerPosition())
                visible = it
            }
            .fillMaxWidth()
            .height(148.dp)
            // Borrow 12 of the card's 16 dp of padding on each side. Both
            // the pointer node and the drawing include the outward grips.
            .layout { measurable, constraints ->
                val side = 12.dp.roundToPx()
                val child = measurable.measure(constraints.offset(horizontal = 2 * side))
                layout(child.width - 2 * side, child.height) { child.place(-side, 0) }
            }
            // Android's Back gesture can otherwise steal a drag at either
            // end. Only reserve the 48 dp high band through the grip centres.
            .systemGestureExclusion { coordinates ->
                val y = coordinates.size.height * .5f
                Rect(0f, y - hitRadius, coordinates.size.width.toFloat(), y + hitRadius)
            }
            .pointerInput(audio.pcm, gutter, half) {
                awaitEachGesture {
                    // Drag recognition happens after touch slop, possibly several
                    // network updates later. Hit-test the original finger position.
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
                    touch.x = down.x - gutter
                    touch.width = (size.width - 2 * gutter).coerceAtLeast(1f)
                    touch.window = latestWindow()
                    touch.span = latestSpan
                    touch.startFrame = vm.selection.a
                    touch.endFrame = vm.selection.b
                    val a = (touch.startFrame - touch.window) / touch.span * touch.width
                    val b = (touch.endFrame - touch.window) / touch.span * touch.width
                    val grips = WaveGrips(a, b, touch.width, half)
                    val dy = abs(down.y - size.height * .5f)
                    touch.onGrip = dy <= 19.dp.toPx() && grips.hit(touch.x, half) != null
                    touch.grab = grips.hit(touch.x, if (dy <= hitRadius) hitRadius else half * 1.8f)
                    do {
                        val event = awaitPointerEvent()

                        if (event.changes.size >= 2) {
                            val zoomChange = event.calculateZoom()

                            if (zoomChange != 1f) {
                                zoom = (zoom * zoomChange).coerceIn(1f, 12f)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(audio.pcm, zoom, gutter) {
                detectTapGestures(onLongPress = {
                    if (touch.onGrip || touch.x !in 0f..touch.width) return@detectTapGestures
                    val frame = (touch.window + touch.x / touch.width * touch.span).toLong()
                    val region = vm.selection
                    if (!region.keeps(frame)) {
                        vm.savedEffects.message(appText(R.string.ui_add_a_marker_inside_the_selection))
                        return@detectTapGestures
                    }
                    vm.addCue(region.time(frame))?.let { added ->
                        haptics.click()
                        vm.savedEffects.message(appText(R.string.ui_marker) + formatTime(added))
                    }
                }) tap@{ point ->
                    if (touch.onGrip || touch.x !in 0f..touch.width) return@tap
                    val fraction = ((point.x - gutter) / touch.width).coerceIn(0f, 1f)
                    val frame = (touch.window + fraction * touch.span).toLong()
                    val region = vm.selection
                    val at = if (vm.reversed) region.mirror(frame) else frame
                    val radius = minOf(SAMPLE_RATE / 3L, (8.dp.toPx() * touch.span / touch.width).toLong())
                    val marker = if (region.keeps(at)) vm.cues.nearest(at, radius, 0, region.frames)
                        ?.takeIf(region::keeps) else null
                    if (marker == null) vm.seekDisplay(frame) else vm.toCue(marker)
                }
            }
            .pointerInput(audio.pcm, zoom, gutter) {
                detectHorizontalDragGestures(
                    onDragEnd = vm::finishEdit,
                    onDragCancel = vm::finishEdit,
                    onHorizontalDrag = { change, _ ->
                        change.consume()

                        val x = change.position.x - gutter
                        val fraction = (x / touch.width).coerceIn(0f, 1f)
                        val delta = ((x - touch.x).toDouble() / touch.width * touch.span).roundToLong()
                        when (touch.grab) {
                            CropGrab.START -> vm.trim(touch.startFrame + delta, vm.selection.b)
                            CropGrab.END -> vm.trim(vm.selection.a, touch.endFrame + delta)
                            else -> vm.seekDisplay((touch.window + fraction * touch.span).toLong())
                        }
                    }
                )
            }
            .drawWithContent {
                drawContent()
                val width = size.width - 2 * gutter
                val window = windowStart()
                val a = (vm.selection.a - window) / viewSpan * width
                val b = (vm.selection.b - window) / viewSpan * width
                val grips = WaveGrips(a, b, width, half)
                fun handle(cx: Float, left: Boolean) {
                    if (cx.isFinite()) drawTrimGrip(gutter + cx, half, 38.dp.toPx(), left,
                        foreground, colors.onPrimary)
                }
                handle(grips.left, true)
                handle(grips.right, false)
            }
            .padding(horizontal = inset)
            .clip(MaterialTheme.shapes.medium)
            .background(background)
            .drawWithCache {
                val width = size.width
                val height = size.height
                val center = height * 0.5f
                val scale = height * 0.36f
                val gradient = trip?.let { TripGradient(width * 1.18f, appearance.dark) }
                val peaksPath = Path()
                val rmsPath = Path()
                val count = values.size / 3
                val viewStart = origin
                val cachedSpan = (total - viewStart).coerceIn(viewSpan, 2f * viewSpan)
                val cachedWidth = width * cachedSpan / viewSpan
                val columns = minOf(count, cachedWidth.roundToInt().coerceAtLeast(1))
                val columnWidth = cachedWidth / columns

                for (x in 0 until columns) {
                    val beginFrame = viewStart + x.toFloat() / columns * cachedSpan
                    val endFrame = viewStart + (x + 1).toFloat() / columns * cachedSpan

                    val from = (beginFrame / total * count).toInt().coerceIn(0, count - 1)
                    val to = maxOf(from + 1, (endFrame / total * count).toInt().coerceIn(from + 1, count))
                    var positive = 0f
                    var negative = 0f
                    var energy = 0f

                    for (index in from until minOf(to, count)) {
                        val frame = (index + .5) * total / count
                        val shown = if (mirror != null) {
                            ((mirror.mirror(frame.toLong()) + .5) / total * count).toInt().coerceIn(0, count - 1)
                        } else index
                        val sample = shown * 3
                        positive = maxOf(positive, values[sample])
                        negative = minOf(negative, values[sample + 1])
                        val rms = values[sample + 2]
                        energy += rms * rms
                    }

                    val rms = sqrt(energy / (to - from).coerceAtLeast(1))
                    val px = (x + 0.5f) * columnWidth
                    val top = center - positive.coerceIn(0f, 1.3f) * scale
                    val bottom = center - negative.coerceIn(-1.3f, 0f) * scale

                    peaksPath.moveTo(px, top)
                    peaksPath.lineTo(px, bottom)

                    rmsPath.moveTo(px, center - minOf(rms, positive) * scale)
                    rmsPath.lineTo(px, center + minOf(rms, -negative) * scale)
                }

                val stroke = Stroke(width = columnWidth.coerceAtLeast(1f))
                val beatLines = vm.beats.grid?.let { grid ->
                    val bars = Path()
                    val ticks = Path()
                    val px = grid.period * width / viewSpan
                    var stride = 1L
                    while (stride * px < 10.dp.toPx() && stride < 65536) stride *= 2L
                    val base = grid.phase
                    val first = ceil(((if (reverse) 0f else viewStart) - base) / (stride * grid.period)).toLong()
                    val last = floor(((if (reverse) total.toFloat() else viewStart + cachedSpan) - base) /
                        (stride * grid.period)).toLong()
                    if (width > 0) for (i in first..last) {
                        val raw = base + (i * stride) * grid.period
                        val frame = mirror?.mirror(raw.roundToLong())?.toDouble() ?: raw
                        if (frame < viewStart || frame > viewStart + cachedSpan) continue
                        val x = ((frame - viewStart) / viewSpan * width).toFloat()
                        val path = if (i % 4 == 0L) bars else ticks
                        path.moveTo(x, 0f)
                        path.lineTo(x, height)
                    }
                    bars to ticks
                }


                // Place flags in source coordinates. Reversing only mirrors
                // the selected part. Dense groups use just one flag per 5 dp.
                val marks = vm.cues.entries.map { point ->
                    val frame = mirror?.mirror(point.frame) ?: point.frame
                    (frame - viewStart) / viewSpan * width to cueColors[point.color]
                }.filter { it.first in 0f..cachedWidth }.sortedBy { it.first }
                val top = 7.dp.toPx()
                val base = 4.dp.toPx()
                val flag = Path().apply {
                    moveTo(-base, 0f)
                    lineTo(base, 0f)
                    lineTo(base, top)
                    lineTo(0f, top + base)
                    lineTo(-base, top)
                    close()
                }
                val barStroke = Stroke(width = 1.dp.toPx())
                val tickStroke = Stroke(width = 1f)
                onDrawBehind {
                    val dx = (windowStart() - viewStart) / viewSpan * width
                    translate(left = -dx) {
                        val region = vm.selection
                        val a = (region.a - viewStart) / viewSpan * width
                        val b = (region.b - viewStart) / viewSpan * width
                        val cursor = ((cursorFrame() - viewStart) / viewSpan * width).toFloat()

                        drawLine(
                            color = muted.copy(alpha = 0.18f),
                            start = Offset(0f, center),
                            end = Offset(cachedWidth, center),
                            strokeWidth = 1f
                        )

                        if (beatLines != null) {
                            drawPath(beatLines.first, foreground.copy(.36f), style = barStroke)
                            drawPath(beatLines.second, foreground.copy(.17f), style = tickStroke)
                        }
                        drawPath(peaksPath, foreground.copy(alpha = 0.09f), style = stroke)
                        val ribbon = gradient?.at(trip.floatValue - dx / (width * 1.18f).coerceAtLeast(1f))

                        fun audible(from: Float, to: Float) {
                            if (to <= from || to <= dx || from >= dx + width) return
                            if (ribbon != null) clipRect(left = from, right = to) {
                                drawPath(peaksPath, ribbon, alpha = .46f, style = stroke)
                                drawPath(rmsPath, ribbon, alpha = .70f, style = stroke)
                            } else clipRect(left = from, right = to) {
                                drawPath(peaksPath, foreground.copy(alpha = 0.32f), style = stroke)
                                drawPath(rmsPath, foreground.copy(alpha = 0.52f), style = stroke)
                            }
                            if (cursor > from) clipRect(left = from, right = minOf(cursor, to)) {
                                if (ribbon != null) {
                                    drawPath(peaksPath, ribbon, style = stroke)
                                    drawPath(rmsPath, colors.onSurface.copy(.38f), style = stroke)
                                } else {
                                    drawPath(peaksPath, foreground.copy(alpha = 0.65f), style = stroke)
                                    drawPath(rmsPath, foreground, style = stroke)
                                }
                            }
                        }
                        if (region.inside) {
                            audible(0f, a)
                            audible(b, cachedWidth)
                            if (b > a) drawRect(colors.error.copy(alpha = .10f), Offset(a, 0f), Size(b - a, height))
                        } else audible(a, b)
                        var previous = -Float.MAX_VALUE
                        for ((x, tint) in marks) {
                            if (x - previous < 5.dp.toPx()) continue
                            previous = x
                            val color = if ((x >= a && x < b) != region.inside) tint else tint.copy(.48f)
                            drawLine(color.copy(alpha = color.alpha * .65f), Offset(x, top), Offset(x, height), 1.dp.toPx())
                            translate(left = x) { drawPath(flag, color) }
                        }
                        drawLine(foreground, Offset(cursor, 0f), Offset(cursor, height), 1.dp.toPx())
                        val rail = 3.dp.toPx()
                        fun edge(at: Float) {
                            drawLine(foreground, Offset(at, 0f), Offset(at, height), rail)
                        }
                        edge(a - rail * .5f)
                        edge(b + rail * .5f)
                    }
                }
            }
    )
}

@Composable
fun LevelMeter(vm: StudioViewModel) {
    val colors = MaterialTheme.colorScheme
    val trip = LocalTripPhase.current
    val dark = LocalAppearance.current.dark
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var visible by remember { mutableStateOf(false) }

    val display = remember { mutableFloatStateOf(-48f) }
    val heldPeak = remember { mutableFloatStateOf(-48f) }
    var text by remember { mutableStateOf(appText(R.string.ui_db)) }

    LaunchedEffect(vm.playing, lifecycle, visible) {
        if (!visible) return@LaunchedEffect
        if (!vm.playing) {
            display.floatValue = -48f
            heldPeak.floatValue = -48f
            text = appText(R.string.ui_db)
            return@LaunchedEffect
        }

        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var previous = 0L
            var lastText = 0L
            var peakHold = 0f
            var smoothedEnergy = 0f

            while (true) {
                val now = withFrameNanos { it }
                val dt = if (previous == 0L) {
                    1f / 60f
                } else {
                    ((now - previous) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
                }

                previous = now

                val rms = vm.player.rms
                val peak = vm.player.peak
                val energy = rms * rms

                val coefficient = 1f - exp(-dt / if (energy > smoothedEnergy) 0.075f else 0.33f)
                smoothedEnergy += (energy - smoothedEnergy) * coefficient

                val db = (10f * log10(smoothedEnergy.coerceAtLeast(0.00000001f))).coerceIn(-48f, 12f)
                display.floatValue = db

                val peakDb = (20f * log10(peak.coerceAtLeast(0.000001f))).coerceIn(-48f, 12f)

                if (peakDb >= heldPeak.floatValue) {
                    heldPeak.floatValue = peakDb
                    peakHold = 0.45f
                } else if (peakHold > 0f) {
                    peakHold -= dt
                } else {
                    heldPeak.floatValue = max(peakDb, heldPeak.floatValue - 19f * dt)
                }

                if (now - lastText >= 100_000_000L) {
                    lastText = now
                    text = if (db <= -47.9f) appText(R.string.ui_db) else String.format(Locale.US, appText(R.string.ui_1f_db_rms), db)
                }
            }
        }
    }

    Column(Modifier.onVisibilityChanged(minFractionVisible = 0f) { visible = it }) {
        Canvas(modifier = Modifier.fillMaxWidth().height(7.dp)) {
            val width = size.width
            val height = size.height
            val level = ((display.floatValue + 48f) / 60f).coerceIn(0f, 1f)
            val peak = ((heldPeak.floatValue + 48f) / 60f).coerceIn(0f, 1f)

            drawRoundRect(color = colors.outlineVariant, cornerRadius = CornerRadius(height / 2))
            drawRoundRect(
                color = trip?.let { tripColor(it.floatValue + .4f, dark) } ?: colors.primary.copy(alpha = 0.84f),
                size = Size(width * level, height),
                cornerRadius = CornerRadius(height / 2)
            )

            val zeroDbX = width * 48f / 60f
            drawLine(colors.background, Offset(zeroDbX, 0f), Offset(zeroDbX, height), 1.dp.toPx())

            if (peak > 0.01f) {
                val x = width * peak
                drawLine(colors.primary, Offset(x, 0f), Offset(x, height), 1.5.dp.toPx())
            }
        }

        Spacer(Modifier.height(7.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(appText(R.string.ui_48_khz_stereo), fontSize = 11.sp, color = colors.onSurfaceVariant)
            Text(text, fontSize = 11.sp, fontFamily = LocalNumericFont.current, color = colors.onSurfaceVariant,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"))
        }
    }
}

@Composable
fun EqGraph(vm: StudioViewModel, settings: SpectrumSettings) {
    val params = vm.params
    val enabled = params[Param.EQ] > 0.5 && !vm.bypass
    val colors = MaterialTheme.colorScheme

    var curve by remember { mutableStateOf(FloatArray(384)) }

    val signature = remember(params) {
        params.copyOfRange(48, Param.EQ_END).contentHashCode()
    }

    LaunchedEffect(signature) {
        delay(12)
        val current = vm.params

        curve = withContext(Dispatchers.Default) {
            NativeAudio.eqCurve(current, 384)
        }
    }

    Column {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(196.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(colors.surfaceVariant)
        ) {
            var dragBand by remember { mutableIntStateOf(-1) }

            LiveSpectrum(
                playing = vm.playing,
                settings = settings,
                modifier = Modifier.fillMaxSize()
            )

            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .pointerInput(vm.playing) {
                        var width = 1f
                        var height = 1f

                        fun xFor(frequency: Double): Float {
                            return (ln(frequency.coerceIn(20.0, 20000.0) / 20.0) / ln(1000.0) * width).toFloat()
                        }

                        fun frequencyFor(fraction: Float): Double {
                            return 20.0 * 1000.0.pow(fraction.coerceIn(0f, 1f).toDouble())
                        }

                        fun gainFor(fraction: Float): Double {
                            return ((0.5f - fraction.coerceIn(0f, 1f)) * 48.0)
                                .coerceIn(-18.0, 18.0)
                        }

                        detectDragGestures(
                            onDragStart = { point ->
                                width = size.width.toFloat().coerceAtLeast(1f)
                                height = size.height.toFloat().coerceAtLeast(1f)

                                var nearest = -1
                                var distance = 34.dp.toPx()

                                for (i in 0 until 10) {
                                    val dx = abs(point.x - xFor(vm.params[Param.frequency(i)]))

                                    if (dx < distance) {
                                        distance = dx
                                        nearest = i
                                    }
                                }

                                dragBand = nearest
                            },
                            onDrag = { change, _ ->
                                change.consume()

                                val band = dragBand

                                if (band >= 0) {
                                    val x = (change.position.x / width).coerceIn(0f, 1f)
                                    val y = (change.position.y / height).coerceIn(0f, 1f)

                                    vm.drag(Param.frequency(band), frequencyFor(x))
                                    vm.drag(Param.gain(band), gainFor(y))
                                }
                            },
                            onDragEnd = { dragBand = -1; vm.finishEdit() },
                            onDragCancel = { dragBand = -1; vm.finishEdit() }
                        )
                    }
            ) {
                val w = size.width
                val h = size.height
                val center = h * 0.5f

                fun xAt(frequency: Double): Float {
                    return (ln(frequency / 20.0) / ln(1000.0) * w).toFloat()
                }

                fun yAt(gain: Double): Float {
                    return center - gain.coerceIn(-24.0, 24.0).toFloat() * h / 48f
                }

                for (i in -4..4) {
                    val y = yAt(i * 6.0)
                    drawLine(
                        color = colors.primary.copy(alpha = if (i == 0) 0.24f else 0.08f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1f
                    )
                }

                for (frequency in frequencies) {
                    val x = xAt(frequency.toDouble())
                    drawLine(
                        color = colors.primary.copy(alpha = 0.10f),
                        start = Offset(x, 0f),
                        end = Offset(x, h),
                        strokeWidth = 1f
                    )
                }

                if (curve.size >= 2) {
                    val path = Path()

                    curve.forEachIndexed { index, db ->
                        val x = w * index / (curve.size - 1)
                        val y = yAt(db.toDouble())

                        if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }

                    drawPath(
                        path = path,
                        color = if (enabled) colors.primary else colors.onSurfaceVariant,
                        style = Stroke(width = 1.8.dp.toPx())
                    )
                }

                for (i in 0 until 10) {
                    val f = params[Param.frequency(i)]
                    if (f > 20000.0) continue

                    val gain = params[Param.gain(i)]
                    val point = Offset(xAt(f), yAt(gain))

                    drawCircle(colors.primary, 4.dp.toPx(), point)
                    drawCircle(colors.surface, 2.5.dp.toPx(), point)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("20", "100", "500", "1k", "5k", "20k").forEach {
                Text(it, fontSize = 10.sp, color = colors.onSurfaceVariant)
            }
        }
    }
}
