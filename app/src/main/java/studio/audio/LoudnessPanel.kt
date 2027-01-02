package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import java.util.Locale
import kotlin.math.*

@Composable
internal fun LoudnessButton(vm: StudioViewModel, audio: AudioSource) {
    var open by remember(audio.pcm) { mutableStateOf(false) }
    val ready = !vm.busy && !vm.streaming && vm.loadProgress == null
    StudioButton(style = ButtonStyle.OUTLINE, onClick = { open = true }, enabled = ready, modifier = Modifier.fillMaxWidth()) {
        StudioIcon(Glyph.Equalizer, null, Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Text(appText(R.string.ui_check_loudness))
    }
    if (!ready && open) LaunchedEffect(audio.pcm) { open = false }
    if (open && ready) key(audio.pcm) { LoudnessPanel(vm, audio) { open = false } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LoudnessPanel(vm: StudioViewModel, audio: AudioSource, close: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val config = remember { vm.currentConfig().let { it.copy(params = it.params.copyOf()) } }
    val bypass = remember { vm.bypass }
    var percent by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<LoudnessReport?>(null) }
    var failed by remember { mutableStateOf(false) }
    var target by rememberSaveable { mutableIntStateOf(-14) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    fun current(): Boolean {
        val now = vm.currentConfig()
        return vm.source?.pcm == audio.pcm && vm.bypass == bypass && !vm.busy && !vm.streaming &&
            vm.loadProgress == null && config.start == now.start && config.end == now.end &&
            config.cutAt == now.cutAt && config.cutFrames == now.cutFrames &&
            config.keepTail == now.keepTail && config.params.contentEquals(now.params) &&
            (config.stems?.same(now.stems) ?: (now.stems == null))
    }

    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (report != null || failed) return@repeatOnLifecycle
            percent = 0
            try {
                report = RenderAnalysis.measure(audio.pcm, config) { n ->
                    withContext(Dispatchers.Main.immediate) { percent = n }
                }
            } catch (_: Exception) {
                ensureActive()
                failed = true
            }
        }
    }

    StudioSheet(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_loudness_and_peaks), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_analysis)) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val stats = report
                when {
                    !current() -> Text(appText(R.string.ui_settings_changed_reopen_the_analysis))
                    failed -> Text(appText(R.string.ui_couldnt_measure_loudness_check_the_original_file), color = scheme.error)
                    stats == null -> {
                        MeasurementProgress(percent)
                        StudioProgress(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                        Text(appText(R.string.ui_audio_is_processed_on_this_device_you),
                            style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                        StudioButton(style = ButtonStyle.OUTLINE, onClick = close, modifier = Modifier.fillMaxWidth()) { Text(appText(R.string.ui_loudness_panel_cancel)) }
                    }
                    else -> {
                        MeterOverview(stats, target)
                        val message = when {
                            stats.overFrames > 0 -> appText(R.string.ui_clipping_detected_stereo_frames_exceed_0_dbfs, stats.overFrames)
                            (stats.truePeak ?: -100.0) > 0 -> appText(R.string.ui_inter_sample_peaks_exceed_0_db)
                            stats.frames < 19200 -> appText(R.string.ui_lufs_measurement_needs_at_least_400_ms)
                            stats.integrated == null -> appText(R.string.ui_the_signal_is_too_quiet_to_measure)
                            else -> null
                        }
                        if (message != null) Text(message,
                            color = if ((stats.truePeak ?: -100.0) > 0) scheme.error else scheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium)

                        val problem = when {
                            bypass -> appText(R.string.ui_enable_effects_to_match_loudness)
                            config.params[Param.LIMITER] != 0.0 -> appText(R.string.ui_turn_off_the_limiter_and_analyze_again)
                            else -> null
                        }
                        if (problem != null) Text(problem, color = scheme.onSurfaceVariant)
                        else if (stats.integrated != null) {
                            Text(appText(R.string.ui_target_loudness_lufs), style = MaterialTheme.typography.titleSmall)
                            Row(Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (level in listOf(-14, -16, -18, -23)) {
                                    StudioChip(selected = level == target, onClick = { target = level },
                                        label = { Text("−${abs(level)}", fontFamily = LocalNumericFont.current) })
                                }
                            }
                            val gain = stats.suggest(config.params, target, bypass)
                            if (gain != null) {
                                val bound = when (gain.bound) {
                                    GainBound.TARGET -> appText(R.string.ui_at_least_1_db_of_headroom)
                                    GainBound.PEAK -> appText(R.string.ui_peaks_limit_the_available_gain)
                                    GainBound.VOLUME -> appText(R.string.ui_reached_the_300_limit)
                                }
                                Text(appText(R.string.ui_estimate_lufs_dbtp, decimal(gain.predictedLufs), decimal(gain.predictedPeak), bound),
                                    style = MaterialTheme.typography.bodyMedium)
                                val changed = abs(gain.volume - config.params[Param.VOLUME]) >= .005
                                StudioButton(enabled = changed, onClick = {
                                    if (current()) vm.setMaster(gain.volume)
                                    close()
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (changed) appText(R.string.ui_loudness_panel_apply, decimal(gain.volume)) else appText(R.string.ui_already_set))
                                }
                            } else Text(appText(R.string.ui_adjust_volume_manually_and_analyze_again))
                        }
                        HorizontalDivider(color = scheme.outlineVariant)
                        MeterLine(appText(R.string.ui_sample_peak), "${decimal(stats.samplePeak)} dBFS")
                        MeterLine(appText(R.string.ui_maximum_over_400_ms), "${decimal(stats.momentaryMax)} LUFS")
                        MeterLine(appText(R.string.ui_maximum_over_3_s), "${decimal(stats.shortMax)} LUFS")
                        MeterLine("RMS · L / R", appText(R.string.ui_loudness_panel_db, decimal(stats.rmsLeft), decimal(stats.rmsRight)))
                        MeterLine(appText(R.string.ui_l_r_correlation), decimal(stats.correlation))
                        if ((stats.correlation ?: 0.0) < -.2) {
                            Text(appText(R.string.ui_the_channels_are_out_of_phase_some),
                                color = scheme.error, style = MaterialTheme.typography.bodyMedium)
                        }
                        stats.peakPosition(config.params, config.start, config.end)?.let { frame ->
                            StudioButton(style = ButtonStyle.OUTLINE, modifier = Modifier.fillMaxWidth(), onClick = {
                                if (current()) vm.seek(frame)
                                close()
                            }) { Text(appText(R.string.ui_jump_to_sample_peak, formatTime(frame))) }
                        }
                        Text(appText(R.string.ui_measured_before_encoding_at_48_khz_with),
                            color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun MeasurementProgress(percent: Int) {
    val style = MaterialTheme.typography.titleSmall.copy(
        fontFamily = LocalNumericFont.current, fontFeatureSettings = "tnum"
    )
    // Not all installed typefaces have tabular digits. Reserve the entire
    // counter even at 0% so neither the label nor the sheet changes height.
    val measurer = LocalStudioMeasurer.current
    val density = LocalDensity.current
    val width = remember(measurer, style, density) {
        fun widthOf(s: String) = measurer.measure(s, style, softWrap = false).size.width
        val digit = ('0'..'9').maxOf { widthOf(it.toString()) }
        with(density) { (3 * digit + widthOf("%") + 2).toDp() }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(appText(R.string.ui_measuring_selection), Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium)
        Text("${percent.coerceIn(0, 100)}%", Modifier.width(width), maxLines = 1, softWrap = false,
            textAlign = TextAlign.End, color = MaterialTheme.colorScheme.primary, style = style)
    }
}

private fun decimal(value: Double?): String =
    value?.let { String.format(Locale.US, "%.2f", if (abs(it) < .005) 0.0 else it).replace('-', '−') } ?: "—"

@Composable
private fun MeterLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontFamily = LocalNumericFont.current, fontSize = 13.sp)
    }
}

@Composable
private fun MeterOverview(r: LoudnessReport, target: Int) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).studioFill(c.surfaceContainerHigh).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(appText(R.string.ui_entire_selection), style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                Text(decimal(r.integrated), fontFamily = LocalNumericFont.current, fontSize = 25.sp, color = c.primary)
                Text("LUFS", style = MaterialTheme.typography.labelMedium)
            }
            Column(Modifier.weight(1f)) {
                Text("True Peak", style = MaterialTheme.typography.labelMedium, color = c.onSurfaceVariant)
                Text(decimal(r.truePeak), fontFamily = LocalNumericFont.current, fontSize = 25.sp,
                    color = if ((r.truePeak ?: -100.0) > 0) c.error else c.onSurface)
                Text("dBTP", style = MaterialTheme.typography.labelMedium)
            }
        }
        if (r.trend.any { it != null }) {
            val label = appText(R.string.ui_loudness_over_dashed_line_lufs, formatTime(r.frames), target)
            Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = label }) {
                val step = size.width / r.trend.size
                val width = min(step, max(1f, step * .78f))
                fun y(db: Double) = size.height * (1f - ((db + 48) / 54).coerceIn(0.0, 1.0).toFloat())
                r.trend.forEachIndexed { index, value ->
                    if (value != null) {
                        val top = y(value)
                        drawRect(if (value > target) c.tertiary else c.primary.copy(.7f),
                            Offset(index * step + (step - width) / 2f, top), Size(width, size.height - top))
                    }
                }
                val line = y(target.toDouble())
                drawLine(c.onSurface, Offset(0f, line), Offset(size.width, line), 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(appText(R.string.ui_target_lufs, abs(target)), style = MaterialTheme.typography.labelSmall,
                    color = c.onSurfaceVariant)
                Text(formatTime(r.frames), fontFamily = LocalNumericFont.current, fontSize = 12.sp)
            }
        }
    }
}
