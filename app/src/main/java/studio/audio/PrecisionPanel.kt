package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*
import kotlin.math.*

@Composable
internal fun PrecisionButton(vm: StudioViewModel, audio: AudioSource) {
    var open by rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    val ready = !vm.busy && !vm.streaming
    StudioButton(style = ButtonStyle.OUTLINE, enabled = ready, onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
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
    val original = remember { vm.selection.range }
    val inside = vm.selection.inside
    var a by rememberSaveable { mutableLongStateOf(original.start) }
    var b by rememberSaveable { mutableLongStateOf(original.end) }
    val bounds = CutRange(a, b)
    var left by rememberSaveable { mutableStateOf(true) }
    var step by rememberSaveable { mutableStateOf(Step.ONE) }
    var threshold by rememberSaveable { mutableIntStateOf(-48) }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    var adjusting by remember { mutableStateOf<EdgeAction?>(null) }
    val free = adjusting == null
    val canAnalyze = free && (inside || bounds.length >= minOf(MIN_CUT_FRAMES, audio.frames))
    val haptics = rememberPixelHaptics()
    val edge = bounds.edge(left)

    fun set(next: CutRange) {
        note = null
        a = next.start
        b = next.end
    }
    fun shift(delta: Long) {
        haptics.click()
        set(bounds.at(left, edge + delta, audio.frames, inside))
    }

    LaunchedEffect(adjusting) {
        val action = adjusting ?: return@LaunchedEffect
        val before = bounds
        try {
            val result = withContext(Dispatchers.IO) {
                PrecisionCut(audio.pcm, audio.frames).use { scan ->
                    scan.adjust(before, action, threshold, inside = inside) { ensureActive() }
                }
            }
            if (result != null) set(result)
            note = when {
                result == null -> appText(R.string.ui_the_entire_clip_is_below_the_threshold)
                result == before -> appText(R.string.ui_trim_points_already_match)
                inside -> appText(R.string.ui_remove_inside_times, formatTime(result.length),
                    formatTime(audio.frames - result.length))
                else -> appText(R.string.ui_trimmed_from_the_edges) + formatTime(before.length - result.length)
            }
        } catch (_: Exception) {
            ensureActive()
            note = appText(R.string.ui_couldnt_analyze_the_audio_trim_points_are)
        } finally {
            adjusting = null
        }
    }

    StudioSheet(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_precise_trim), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_without_changes)) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                @Composable
                fun EdgeLabel(side: Boolean, ink: androidx.compose.ui.graphics.Color) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (side) appText(R.string.ui_start) else appText(R.string.ui_end),
                                Modifier.weight(1f), color = ink, style = MaterialTheme.typography.labelLarge)
                            if (left == side) StudioIcon(Glyph.Check, appText(R.string.ui_selected), Modifier.size(17.dp), ink)
                        }
                        Text(formatTime(bounds.edge(side)), color = ink, fontFamily = LocalNumericFont.current,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                    }
                }
                val style = LocalAppearance.current
                if (style.liquidGlass || style.expressive) {
                    Box(Modifier.fillMaxWidth().selectableGroup()) {
                        StudioSegments(listOf(1f, 1f), if (left) 0 else 1, androidx.compose.ui.semantics.Role.Tab,
                            60.dp, { left = it == 0 }, enabled = free) { i, ink -> EdgeLabel(i == 0, ink) }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (side in listOf(true, false)) {
                            val active = left == side
                            Surface(
                                onClick = { left = side }, enabled = free, modifier = Modifier.weight(1f),
                                shape = MaterialTheme.shapes.medium,
                                color = if (active) scheme.primaryContainer else scheme.surfaceVariant
                            ) { EdgeLabel(side, if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant) }
                        }
                    }
                }
                EdgeWave(audio, bounds, left, step.span, free, inside) { pos ->
                    set(bounds.at(left, pos, audio.frames, inside))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioActionButton(style = ButtonStyle.TONAL, onClick = { shift(-step.frames) },
                        enabled = free && bounds.at(left, edge - step.frames, audio.frames, inside) != bounds) {
                        StudioIcon(Glyph.Remove, appText(R.string.ui_move_back_by) + step.title)
                    }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(appText(R.string.ui_sample, edge), fontFamily = LocalNumericFont.current, style = MaterialTheme.typography.bodyMedium)
                        Text(appText(if (inside) R.string.ui_gap_duration else R.string.ui_length) + formatTime(bounds.length),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant)
                    }
                    StudioActionButton(style = ButtonStyle.TONAL, onClick = { shift(step.frames) },
                        enabled = free && bounds.at(left, edge + step.frames, audio.frames, inside) != bounds) {
                        StudioIcon(Glyph.Add, appText(R.string.ui_move_forward_by) + step.title)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (value in Step.entries) StudioChip(selected = step == value, onClick = { step = value },
                        label = { Text(value.title) }, enabled = free)
                }
                HorizontalDivider()
                Text(appText(if (inside) R.string.ui_gap_silence else R.string.ui_leading_and_trailing_silence),
                    style = MaterialTheme.typography.titleMedium)
                Text(appText(R.string.ui_checks_both_channels_and_leaves_16_ms),
                    color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (db in listOf(-60, -48, -36)) StudioChip(
                        selected = threshold == db, onClick = { threshold = db },
                        label = { Text(appText(R.string.ui_live_spectrum_db, db)) }, enabled = free
                    )
                }
                StudioButton(style = ButtonStyle.TONAL, onClick = { adjusting = EdgeAction.TRIM }, enabled = canAnalyze, modifier = Modifier.fillMaxWidth()) {
                    StudioIcon(Glyph.ContentCut, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(appText(R.string.ui_trim_silence))
                }
                Text(appText(R.string.ui_edit_points), style = MaterialTheme.typography.titleMedium)
                Text(appText(if (inside) R.string.ui_splice_help else R.string.ui_quiet_edges_trims_up_to_5_ms),
                    color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StudioButton(style = ButtonStyle.OUTLINE, onClick = { adjusting = EdgeAction.QUIET },
                        enabled = canAnalyze && bounds.length > 0, modifier = Modifier.weight(1f).fillMaxHeight(),
                        contentPadding = PaddingValues(8.dp)) { Text(appText(R.string.ui_quiet_edges), textAlign = TextAlign.Center) }
                    StudioButton(style = ButtonStyle.OUTLINE, onClick = { adjusting = EdgeAction.JOIN },
                        enabled = canAnalyze && (!inside || (bounds.length > 0 && a > 2 && b < audio.frames - 2)),
                        modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(8.dp)) {
                        Text(appText(if (inside) R.string.ui_match_splice else R.string.ui_loop_seam), textAlign = TextAlign.Center)
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
            if (!free) StudioProgress(Modifier.fillMaxWidth())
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
    audio: AudioSource, range: CutRange, left: Boolean, span: Int, enabled: Boolean, inside: Boolean, move: (Long) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val edge = range.edge(left)
    var held by remember(audio.pcm, left) { mutableStateOf(false) }
    var center by remember(audio.pcm, left) { mutableLongStateOf(edge) }
    LaunchedEffect(edge, held) {
        if (!held) center = edge
    }
    var window by remember(audio.pcm, left) { mutableStateOf<StereoWindow?>(null) }
    LaunchedEffect(audio.pcm, audio.frames, center, span) {
        val frame = center
        window = withContext(Dispatchers.IO) {
            try {
                PrecisionCut(audio.pcm, audio.frames).use { it.window(frame, span) }
            } catch (_: Exception) { currentCoroutineContext().ensureActive(); null }
        }
    }
    val data = window
    val target by rememberUpdatedState(move)
    val desc = if (left) appText(R.string.ui_selection_start) else appText(R.string.ui_selection_end)
    val box = Modifier.fillMaxWidth().height(126.dp).clip(MaterialTheme.shapes.medium)
        .studioFill(colors.surfaceVariant).semantics { contentDescription = desc }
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
            if (inside) {
                drawRect(colors.primaryContainer, size = Size(start, size.height))
                drawRect(colors.error.copy(alpha = .14f), Offset(start, 0f), Size(end - start, size.height))
                drawRect(colors.primaryContainer, Offset(end, 0f), Size(size.width - end, size.height))
            } else drawRect(colors.primaryContainer, Offset(start, 0f), Size(end - start, size.height))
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
