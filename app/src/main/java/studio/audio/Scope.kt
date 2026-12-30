package studio.audio

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.isActive
import kotlin.math.*

internal enum class MonitorMode(private val caption: StudioLabel) {
    BOTH(StudioLabel("Вместе", "Combined", "Разом")), WAVE(StudioLabel("Волна", "Waveform", "Хвиля")), SPECTRUM(StudioLabel("Спектр", "Spectrum", "Спектр")), FIELD(StudioLabel("Стерео", "Stereo", "Стерео")), OFF(StudioLabel("Скрыть", "Hide", "Приховати"));

    val title: String get() = caption.text
}

internal data class MonitorOptions(
    val mode: MonitorMode = MonitorMode.BOTH,
    val millis: Int = 24,
    val stereo: Boolean = true,
    val bars: Boolean = true,
    val peaks: Boolean = true
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MonitorSheet(vm: StudioViewModel, close: () -> Unit) {
    val options = vm.monitorOptions
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ListeningSheetBars()
        Column(Modifier.fillMaxWidth().nestedScroll(LibraryScrollBoundary)
            .draggable(rememberDraggableState { }, Orientation.Vertical)
            .navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 22.dp, end = 22.dp, bottom = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_visualizer), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = vm::togglePlay, enabled = !vm.busy) {
                    StudioIcon(if (vm.playing) Glyph.Pause else Glyph.PlayArrow,
                        if (vm.playing) appText(R.string.ui_pause) else appText(R.string.ui_play))
                }
                TextButton(onClick = close) { Text(appText(R.string.ui_done)) }
            }
            ChoiceRow(MonitorMode.entries.map { it.title }, options.mode.title) { label ->
                vm.changeMonitor(options.copy(mode = MonitorMode.entries.first { it.title == label }))
            }
            if (options.mode == MonitorMode.OFF) return@Column
            val field = options.mode == MonitorMode.FIELD
            OutputMonitor(vm.playing, options, vm::togglePlay, Modifier.fillMaxWidth().height(188.dp), large = true)
            Spacer(Modifier.height(12.dp))
            if (field) {
                Text(appText(R.string.ui_channel_correlation), style = MaterialTheme.typography.titleSmall)
                Text(
                    appText(R.string.ui_near_1_the_channels_sound_alike_at) +
                        appText(R.string.ui_side_shows_the_proportion_of_energy_in),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
            }
            if (options.mode != MonitorMode.SPECTRUM) {
                Text(if (field) appText(R.string.ui_vectorscope_window) else appText(R.string.ui_oscilloscope_window), style = MaterialTheme.typography.titleSmall)
                ChoiceRow(listOf(12, 24, 50, 100).map { appText(R.string.ui_ms, it) }, appText(R.string.ui_ms, options.millis)) {
                    vm.changeMonitor(options.copy(millis = it.substringBefore(' ').toInt()))
                }
                if (!field) ToggleRow(appText(R.string.ui_separate_l_r_traces), options.stereo) { vm.changeMonitor(options.copy(stereo = it)) }
            }
            if (options.mode != MonitorMode.WAVE && !field) {
                ToggleRow(appText(R.string.ui_frequency_bands), options.bars) { vm.changeMonitor(options.copy(bars = it)) }
            }
            ToggleRow(appText(R.string.ui_peak_hold), options.peaks) { vm.changeMonitor(options.copy(peaks = it)) }
        }
    }
}

@Composable
internal fun OutputMonitor(
    playing: Boolean, options: MonitorOptions, open: () -> Unit, modifier: Modifier, large: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val spectrum = remember(options.peaks) { SpectrumSettings().apply { peaks = options.peaks } }
    val wave = options.mode != MonitorMode.SPECTRUM
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val signal = remember(options.millis) { MonitorSignal(options.millis) }
    val revision = remember { mutableIntStateOf(0) }
    val field = if (options.mode == MonitorMode.FIELD) remember(signal) { StereoField() } else null
    // Audio meters are playback tools. Only the backdrop follows the thermal theme.
    LaunchedEffect(signal, playing, lifecycle, field) {
        if (!playing) {
            signal.reset()
            field?.reset()
            revision.intValue++
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            OutputCapture.collect {
                var previous = 0L
                while (isActive) {
                    val now = withFrameNanos { it }
                    if (!NativeAudio.readScope(signal.pcm)) continue
                    val dt = if (previous == 0L) 1f / 120f else ((now - previous) * 1e-9f).coerceIn(.001f, .1f)
                    signal.update(dt)
                    field?.update(signal.pcm, signal.frames, dt)
                    previous = now
                    revision.intValue++
                }
            }
        }
    }

    val action = if (!large) appText(R.string.ui_visualizer_mode) else if (playing) appText(R.string.ui_pause) else appText(R.string.ui_play)
    Surface(onClick = open, modifier = modifier.studioGlass().semantics { contentDescription = action },
        shape = MaterialTheme.shapes.large, color = studioPanelColor, border = studioPanelBorder) {
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (field != null) {
                StereoPlot(field, revision, large, Modifier.weight(if (large) 1.15f else .42f).fillMaxHeight())
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    CorrelationBar(field, revision, large, Modifier.fillMaxWidth().weight(1f))
                    Spacer(Modifier.height(if (large) 8.dp else 3.dp))
                    PeakMeter(signal, revision, options.peaks, large)
                }
                return@Row
            }
            if (wave) {
                Trace(signal, revision, options.stereo, Modifier.fillMaxHeight().weight(1.75f))
                Spacer(Modifier.padding(horizontal = 12.dp).width(1.dp).fillMaxHeight(.82f).background(colors.onSurface.copy(.13f)))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                if (options.mode != MonitorMode.WAVE) {
                    LiveSpectrum(playing = playing, settings = spectrum,
                        modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(), bars = options.bars, compact = true)
                    Spacer(Modifier.height(6.dp))
                }
                PeakMeter(signal, revision, options.peaks, options.mode == MonitorMode.WAVE)
            }
        }
    }
}

@Composable
private fun Trace(signal: MonitorSignal, revision: IntState, stereo: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND } }
    Canvas(modifier.clipToBounds()) {
        revision.intValue
        val w = size.width
        val h = size.height
        drawLine(colors.onSurface.copy(.16f), Offset(0f, h / 2), Offset(w, h / 2))
        for (i in 1..7) {
            val x = i * w / 8
            drawLine(colors.onSurface.copy(.14f), Offset(x, h / 2 - 3.dp.toPx()), Offset(x, h / 2 + 3.dp.toPx()))
        }
        val count = signal.trace(w, h, stereo)
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            paint.strokeWidth = 1.15.dp.toPx()
            if (stereo) {
                paint.color = colors.tertiary.copy(alpha = .80f).toArgb()
                canvas.drawLines(signal.right, 0, count, paint)
            }
            paint.color = colors.primary.toArgb()
            canvas.drawLines(signal.left, 0, count, paint)
        }
    }
}

@Composable
private fun PeakMeter(signal: MonitorSignal, revision: IntState, peaks: Boolean, large: Boolean) {
    val colors = MaterialTheme.colorScheme
    val gradient = remember(colors) {
        Brush.horizontalGradient(0f to colors.primary, .74f to colors.primary,
            .89f to colors.tertiary, 1f to colors.error)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (large) Column(Modifier.padding(end = 6.dp)) {
            for (name in listOf("L", "R")) Text(name, fontSize = 10.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.Bold, color = colors.onSurfaceVariant)
        }
        Canvas(Modifier.weight(1f).height(if (large) 32.dp else 10.dp)) {
            revision.intValue
            val h = size.height / 2
            val margin = if (large) 3.dp.toPx() else 1.dp.toPx()
            val extent = Size(size.width, h - 2 * margin)
            for (ch in 0..1) {
                val y = ch * h + margin
                val fill = size.width * signal.levels[ch]
                drawRect(colors.onSurface.copy(.12f), Offset(0f, y), extent)
                clipRect(right = fill) { drawRect(gradient, Offset(0f, y), extent) }
                if (peaks && signal.held[ch] > 0) {
                    val x = min(size.width - 1f, size.width * signal.held[ch])
                    drawLine(colors.onSurface, Offset(x, y), Offset(x, y + extent.height), 1.dp.toPx())
                }
            }
        }
    }
}
