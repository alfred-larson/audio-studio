package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

private fun BeatGrid.label() = formatted(bpm, .01).trimEnd('0').trimEnd('.', ',')

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BeatTools(vm: StudioViewModel, sweep: SpeedSweep? = null) {
    val audio = vm.source ?: return
    if (vm.streaming) return
    val beats = vm.beats
    val grid = beats.grid
    val colors = MaterialTheme.colorScheme
    var editing by rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    if (editing) TempoDialog(vm, audio) { editing = false }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { editing = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
            StudioIcon(Glyph.GraphicEq, null, Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text(when {
                beats.running -> appText(R.string.ui_analyzing)
                grid != null -> grid.label() + " BPM"
                sweep != null -> appText(R.string.ui_snap_to_beat)
                else -> appText(R.string.ui_beat_grid)
            })
        }
        if (grid != null && sweep == null) {
            Row(
                Modifier.toggleable(beats.magnetic, role = Role.Switch, onValueChange = beats::align)
                    .heightIn(min = 48.dp).padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(appText(R.string.ui_snap), fontSize = 13.sp, color = colors.onSurfaceVariant)
                Spacer(Modifier.width(6.dp))
                StudioSwitch(beats.magnetic, beats::align)
            }
        }
    }
    if (grid == null) return
    Text(if (sweep == null) appText(R.string.ui_beats_from_cursor) else appText(R.string.ui_beats_per_loop),
        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        for (size in listOf(1, 2, 4, 8, 16, 32, 64)) {
            val fitted = sweep?.let { grid.fit(it, size) }
            val slice = if (sweep == null) grid.slice(vm.selection.source(vm.cursor, vm.reversed), size, audio.frames) else null
            val selected = when {
                fitted != null -> abs(fitted.seconds - sweep.seconds) < 1e-7
                slice != null -> abs(vm.selection.range.length - grid.period * size) <= 1
                else -> false
            }
            StudioChip(
                selected = selected, enabled = !vm.busy && (slice != null || fitted != null),
                onClick = {
                    if (fitted != null) vm.setSweep(fitted) else {
                        grid.slice(vm.selection.source(vm.playerPosition(), vm.reversed), size, audio.frames)?.let { (a, b) ->
                            vm.crop(a, b)
                            vm.seek(vm.start)
                        }
                    }
                },
                label = { Text(size.toString(), fontFamily = LocalNumericFont.current) }
            )
        }
    }
    if (sweep == null) {
        ToggleRow(appText(if (vm.selection.inside) R.string.ui_loop_kept else R.string.ui_loop_selection),
            vm.repeatMode == RepeatMode.TRACK, Glyph.RepeatOne, vm::loopSelection)
    }
}

@Composable
private fun TempoDialog(vm: StudioViewModel, audio: AudioSource, close: () -> Unit) {
    val editor = vm.beats
    val grid = editor.grid
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = rememberPixelHaptics()
    var input by remember(grid) { mutableStateOf(grid?.label().orEmpty()) }
    val value = input.replace(',', '.').toDoubleOrNull()?.takeIf { it in BeatGrid.MIN..BeatGrid.MAX }
    fun apply() {
        if (value == null) return
        keyboard?.hide()
        editor.set(BeatGrid(value, grid?.anchor ?: 0.0))
    }
    fun position(): Long {
        val at = vm.playerPosition().coerceIn(vm.start, vm.end - 1)
        return vm.selection.source(at, vm.reversed)
    }
    StudioDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_beat_grid)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(appText(R.string.ui_this_is_the_original_tempo_the_grid),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                StudioButton(onClick = { keyboard?.hide(); editor.detect(audio) },
                    enabled = !editor.running, modifier = Modifier.fillMaxWidth()) {
                    Text(if (editor.running) appText(R.string.ui_analyzing) else appText(R.string.ui_detect_tempo))
                }
                if (editor.running) StudioProgress(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    StudioTextField(
                        value = input, onValueChange = { text ->
                            if (text.length <= 7 && text.all { it.isDigit() || it in ".," }) input = text
                        },
                        modifier = Modifier.weight(1f),
                        label = { Text("BPM · 30–320") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { apply() }),
                        isError = input.isNotEmpty() && value == null,
                        shape = MaterialTheme.shapes.medium
                    )
                    IconButton(onClick = ::apply, enabled = value != null) {
                        StudioIcon(Glyph.Check, appText(R.string.ui_apply_tempo))
                    }
                }
                StudioButton(style = ButtonStyle.OUTLINE, onClick = {
                    keyboard?.hide()
                    haptics.click()
                    editor.tap(position(), vm.playing)
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)) {
                    Text(if (editor.taps > 0) appText(R.string.ui_tap, editor.taps) else appText(R.string.ui_tap_tempo),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                editor.message?.let { Text(it, color = colors.primary, fontSize = 13.sp) }
                if (grid != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (factor in listOf(.5, 2.0)) {
                            val next = grid.rescale(factor)
                            StudioButton(style = ButtonStyle.OUTLINE, enabled = next != null, onClick = { editor.set(next) },
                                modifier = Modifier.weight(1f)) {
                                Text(if (factor == .5) "÷ 2" else "× 2")
                            }
                        }
                    }
                    TextButton(onClick = { editor.set(BeatGrid(grid.bpm, position().toDouble())) }) {
                        StudioIcon(Glyph.AccessTime, null, Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(appText(R.string.ui_set_beat_at_cursor))
                    }
                    Text(appText(R.string.ui_grid_offset) + formatTime(grid.phase.toLong()),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (input.isNotEmpty() && input != grid?.label() && value != null) apply()
                close()
            }, enabled = input.isEmpty() || value != null) { Text(appText(R.string.ui_done)) }
        },
        dismissButton = {
            if (grid != null) TextButton(onClick = { editor.set(null); close() }) { Text(appText(R.string.ui_remove_grid)) }
        }
    )
}
