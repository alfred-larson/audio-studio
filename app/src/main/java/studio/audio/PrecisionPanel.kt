package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
internal fun PrecisionButton(vm: StudioViewModel, audio: AudioSource) {
    var open by rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    val ready = !vm.busy && !vm.streaming
    OutlinedButton(enabled = ready, onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        StudioIcon(Glyph.ShowChart, null, Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Text(appText(R.string.ui_precise_trim))
    }
    if (open && ready) key(audio.pcm.name) { PrecisionPanel(vm, audio) { open = false } }
}

private enum class Step(private val caption: StudioLabel, val frames: Long, val span: Int) {
    SAMPLE(StudioLabel("1 сэмпл", "1 sample", "1 семпл"), 1, 192),
    ONE(StudioLabel("1 мс", "1 ms", "1 мс"), 48, 1920),
    TEN(StudioLabel("10 мс", "10 ms", "10 мс"), 480, 19200),
    HUNDRED(StudioLabel("100 мс", "100 ms", "100 мс"), 4800, 96000);

    val title: String get() = caption.text
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrecisionPanel(vm: StudioViewModel, audio: AudioSource, close: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val original = remember { CutRange(vm.start, vm.end) }
    var a by rememberSaveable { mutableLongStateOf(original.start) }
    var b by rememberSaveable { mutableLongStateOf(original.end) }
    val bounds = CutRange(a, b)
    var left by rememberSaveable { mutableStateOf(true) }
    var step by rememberSaveable { mutableStateOf(Step.ONE) }
    var threshold by rememberSaveable { mutableIntStateOf(-48) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    var adjusting by remember { mutableStateOf<EdgeAction?>(null) }
    val free = adjusting == null
    val haptics = rememberPixelHaptics()
    val edge = bounds.edge(left)

    fun set(next: CutRange) {
        note = null
        a = next.start
        b = next.end
    }
    fun shift(delta: Long) {
        haptics.click()
        set(bounds.at(left, edge + delta, audio.frames))
    }

    LaunchedEffect(adjusting) {
        val action = adjusting ?: return@LaunchedEffect
        val before = bounds
        try {
            val result = withContext(Dispatchers.IO) {
                PrecisionCut(audio.pcm, audio.frames).use { scan ->
                    scan.adjust(before, action, threshold) { ensureActive() }
                }
            }
            if (result != null) set(result)
            note = when {
                result == null -> appText(R.string.ui_the_entire_clip_is_below_the_threshold)
                result == before -> appText(R.string.ui_trim_points_already_match)
                else -> appText(R.string.ui_trimmed_from_the_edges) + formatTime(before.length - result.length)
            }
        } catch (_: Exception) {
            ensureActive()
            note = appText(R.string.ui_couldnt_analyze_the_audio_trim_points_are)
        } finally {
            adjusting = null
        }
    }

    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ListeningSheetBars()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_precise_trim), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_without_changes)) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (side in listOf(true, false)) {
                        val active = left == side
                        Surface(
                            onClick = { left = side }, enabled = free, modifier = Modifier.weight(1f),
                            shape = MaterialTheme.shapes.medium,
                            color = if (active) scheme.primaryContainer else scheme.surfaceVariant,
                            contentColor = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (side) appText(R.string.ui_start) else appText(R.string.ui_end), Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelLarge)
                                    if (active) StudioIcon(Glyph.Check, appText(R.string.ui_selected), Modifier.size(17.dp))
                                }
                                Text(formatTime(bounds.edge(side)), fontFamily = LocalNumericFont.current,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                            }
                        }
                    }
                }
                EdgeWave(audio, bounds, left, step.span, free) { pos ->
                    set(bounds.at(left, pos, audio.frames))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalIconButton(onClick = { shift(-step.frames) },
                        enabled = free && bounds.at(left, edge - step.frames, audio.frames) != bounds) {
                        StudioIcon(Glyph.Remove, appText(R.string.ui_move_back_by) + step.title)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(appText(R.string.ui_sample, edge), fontFamily = LocalNumericFont.current, style = MaterialTheme.typography.bodyMedium)
                        Text(appText(R.string.ui_length) + formatTime(bounds.length), style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant)
                    }
                    FilledTonalIconButton(onClick = { shift(step.frames) },
                        enabled = free && bounds.at(left, edge + step.frames, audio.frames) != bounds) {
                        StudioIcon(Glyph.Add, appText(R.string.ui_move_forward_by) + step.title)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (value in Step.entries) FilterChip(selected = step == value, onClick = { step = value },
                        label = { Text(value.title) }, enabled = free)
                }
                HorizontalDivider()
                Text(appText(R.string.ui_leading_and_trailing_silence), style = MaterialTheme.typography.titleMedium)
                Text(appText(R.string.ui_checks_both_channels_and_leaves_16_ms),
                    color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (db in listOf(-60, -48, -36)) FilterChip(
                        selected = threshold == db, onClick = { threshold = db },
                        label = { Text(appText(R.string.ui_live_spectrum_db, db)) }, enabled = free
                    )
                }
                FilledTonalButton(onClick = { adjusting = EdgeAction.TRIM }, enabled = free, modifier = Modifier.fillMaxWidth()) {
                    StudioIcon(Glyph.ContentCut, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(appText(R.string.ui_trim_silence))
                }
                Text(appText(R.string.ui_edit_points), style = MaterialTheme.typography.titleMedium)
                Text(appText(R.string.ui_quiet_edges_trims_up_to_5_ms),
                    color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { adjusting = EdgeAction.QUIET }, enabled = free, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(8.dp)) { Text(appText(R.string.ui_quiet_edges)) }
                    OutlinedButton(onClick = { adjusting = EdgeAction.JOIN }, enabled = free, modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(8.dp)) { Text(appText(R.string.ui_loop_seam)) }
                }
                Spacer(Modifier.height(2.dp))
            }
            if (!free) LinearProgressIndicator(Modifier.fillMaxWidth())
            else note?.let { Text(it, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { set(original) }, enabled = free && bounds != original) { Text(appText(R.string.ui_undo)) }
                StudioButton(onClick = {
                    vm.finishEdit()
                    vm.crop(a, b)
                    close()
                }, modifier = Modifier.weight(1f), enabled = free && bounds != original) { Text(appText(R.string.ui_apply)) }
            }
        }
    }
}

@Composable
private fun EdgeWave(
    audio: AudioSource, range: CutRange, left: Boolean, span: Int, enabled: Boolean, move: (Long) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val edge = range.edge(left)
    var held by remember { mutableStateOf(false) }
    var center by remember { mutableLongStateOf(edge) }
    LaunchedEffect(edge, held) {
        if (!held) center = edge
    }
    val wave by produceState<StereoWindow?>(null, center, span) {
        value = withContext(Dispatchers.IO) {
            try {
                PrecisionCut(audio.pcm, audio.frames).use { it.window(center, span) }
            } catch (_: Exception) { currentCoroutineContext().ensureActive(); null }
        }
    }
    val data = wave
    val target by rememberUpdatedState(move)
    val desc = if (left) appText(R.string.ui_selection_start) else appText(R.string.ui_selection_end)
    val box = Modifier.fillMaxWidth().height(126.dp).clip(MaterialTheme.shapes.medium)
        .background(colors.surfaceVariant).semantics { contentDescription = desc }
    if (data == null) {
        Box(box)
        return
    }
    val input = if (!enabled) Modifier else Modifier
        .pointerInput(data, left) {
            detectTapGestures { point -> target(data.frame(point.x / size.width.toDouble())) }
        }
        .pointerInput(data, left) {
            detectHorizontalDragGestures(
                onDragStart = { held = true },
                onDragEnd = { held = false },
                onDragCancel = { held = false }
            ) { change, _ ->
                change.consume()
                target(data.frame(change.position.x / size.width.toDouble()))
            }
        }
    val latest by rememberUpdatedState(range)
    Box(box.then(input).drawWithCache {
        val columns = minOf(data.count, maxOf(1, size.width.roundToInt()))
        val step = size.width / columns
        val paths = List(2) { channel ->
            val base = size.height * (.25f + channel * .5f)
            val factor = size.height * .232f * data.scale
            Path().apply {
                for (i in 0 until columns) {
                    var lo = 16f
                    var hi = -16f
                    for (k in i * data.count / columns until (i + 1) * data.count / columns) {
                        val sample = data.pcm[2 * k + channel]
                        lo = min(lo, sample)
                        hi = max(hi, sample)
                    }
                    val x = (i + .5f) * step
                    if (i == 0) moveTo(x, base - hi * factor) else lineTo(x, base - hi * factor)
                    if (lo < hi) lineTo(x, base - lo * factor)
                }
            }
        }
        val stroke = Stroke(width = 1.25.dp.toPx())
        onDrawBehind {
            fun x(frame: Long) = ((frame - data.start).toFloat() / data.count).coerceIn(0f, 1f) * size.width
            val start = x(latest.start)
            val end = x(latest.end)
            drawRect(colors.primaryContainer, Offset(start, 0f), Size(end - start, size.height))
            for (i in 0..1) {
                val y = size.height * (.25f + i * .5f)
                drawLine(colors.onSurfaceVariant.copy(.32f), Offset(0f, y), Offset(size.width, y), 1f)
                drawPath(paths[i], colors.primary, style = stroke)
            }
            val pointer = x(latest.edge(left)).coerceIn(1f, size.width.coerceAtLeast(2f) - 1f)
            drawLine(colors.onSurface, Offset(pointer, 0f), Offset(pointer, size.height), 2.dp.toPx())
        }
    })
}
