package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun cuePalette(): List<Color> {
    val primary = MaterialTheme.colorScheme.primary
    val dark = LocalAppearance.current.dark
    return remember(dark, primary) {
        if (dark) listOf(primary, Color(0xfff99ab9), Color(0xffffb073), Color(0xff88dda7),
            Color(0xff78d3fc), Color(0xffffe490))
        else listOf(primary, Color(0xffa52552), Color(0xffa44417), Color(0xff16704b),
            Color(0xff006298), Color(0xff725802))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CueSheet(vm: StudioViewModel, audio: AudioSource, close: () -> Unit) {
    val cues = vm.cues
    val palette = cuePalette()
    val scheme = MaterialTheme.colorScheme
    val haptics = rememberPixelHaptics()
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var edit by rememberSaveable { mutableStateOf<Long?>(null) }
    var outside by rememberSaveable { mutableStateOf<Long?>(null) }
    var feedback by rememberSaveable { mutableStateOf<String?>(null) }

    fun add() {
        val frame = vm.addCue(vm.playerPosition())
        if (frame == null) {
            feedback = if (cues.entries.size == CueList.LIMIT) appText(R.string.ui_this_recording_already_has_markers, CueList.LIMIT)
                else appText(R.string.ui_theres_already_a_marker_here)
            return
        }
        haptics.click()
        feedback = appText(R.string.ui_added) + formatTime(frame)
        val index = vm.cues.entries.indexOfFirst { it.frame == frame }
        if (index >= 0) scope.launch { list.animateScrollToItem(index + 1) }
    }

    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ListeningSheetBars()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_markers), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_markers)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StudioActionButton(!vm.busy, vm::togglePlay, Modifier.size(48.dp)) {
                    StudioIcon(if (vm.playing) Glyph.Pause else Glyph.PlayArrow,
                        if (vm.playing) appText(R.string.ui_pause) else appText(R.string.ui_cue_sheet_play))
                }
                StudioButton(onClick = ::add, enabled = !vm.busy && cues.entries.size < CueList.LIMIT,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    StudioIcon(Glyph.Add, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.ui_mark_cursor_position))
                }
            }
            LazyColumn(state = list, modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(bottom = 16.dp)) {
                item("help") {
                    Text(
                        feedback ?: when {
                            cues.entries.isEmpty() -> appText(R.string.ui_touch_and_hold_the_waveform_or_add)
                            vm.reversed -> appText(R.string.ui_times_refer_to_the_original_recording_markers)
                            else -> appText(R.string.ui_tap_a_marker_to_jump_to_it)
                        },
                        modifier = Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall,
                        color = if (feedback == null) scheme.onSurfaceVariant else scheme.primary
                    )
                }
                itemsIndexed(cues.entries, key = { _, mark -> mark.frame }) { index, mark ->
                    val frame = mark.frame
                    val inside = frame in vm.start until vm.end
                    val range = cues.slice(frame, audio.frames)
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .clickable(enabled = !vm.busy) {
                            if (!inside) outside = frame
                            else { vm.toCue(frame); close() }
                        }.heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                        StudioIcon(Glyph.Bookmark, null, Modifier.size(22.dp), palette[mark.color])
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(mark.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(formatTime(frame) + if (inside) "" else appText(R.string.ui_outside_selection), fontSize = 12.sp,
                                color = scheme.onSurfaceVariant)
                        }
                        IconButton(enabled = !vm.busy && range != null, onClick = {
                            range ?: return@IconButton
                            vm.crop(range.first, range.second)
                            vm.seek(range.first)
                            close()
                        }) {
                            StudioIcon(Glyph.ContentCut, if (index == cues.entries.lastIndex)
                                appText(R.string.ui_select_to_end) else appText(R.string.ui_select_to_next_marker), Modifier.size(21.dp))
                        }
                        IconButton(onClick = { edit = frame }) {
                            StudioIcon(Glyph.Edit, appText(R.string.ui_edit_marker) + mark.label, Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        edit?.let(cues::at)?.let { cue ->
            EditCue(cue, close = { edit = null }, change = { name, color ->
                vm.replaceCues(cues.change(cue.frame, name, color))
                edit = null
                feedback = null
            }, remove = {
                vm.replaceCues(cues.remove(cue.frame))
                edit = null
                feedback = null
            })
        }
        outside?.let(cues::at)?.let { mark ->
            AlertDialog(onDismissRequest = { outside = null }, title = { Text(appText(R.string.ui_marker_outside_selection)) },
                text = { Text(appText(R.string.ui_clear_the_trim_and_jump_to_you, mark.label)) },
                dismissButton = { TextButton(onClick = { outside = null }) { Text(appText(R.string.ui_cancel)) } },
                confirmButton = { TextButton(onClick = {
                    vm.resetCrop()
                    vm.toCue(mark.frame)
                    close()
                }) { Text(appText(R.string.ui_clear_and_jump)) } })
        }
    }
}

@Composable
private fun EditCue(mark: CuePoint, close: () -> Unit, change: (String, Int) -> Unit, remove: () -> Unit) {
    var name by rememberSaveable(mark.frame) { mutableStateOf(mark.label) }
    var color by rememberSaveable(mark.frame) { mutableIntStateOf(mark.color) }
    val palette = cuePalette()
    val names = listOf(appText(R.string.ui_theme_color), appText(R.string.ui_pink), appText(R.string.ui_orange), appText(R.string.ui_green), appText(R.string.ui_light_blue), appText(R.string.ui_gold))
    AlertDialog(
        onDismissRequest = close, title = { Text(appText(R.string.ui_marker) + formatTime(mark.frame)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(CueList.NAME_LIMIT) },
                    label = { Text(appText(R.string.ui_marker_name)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()) {
                    for (i in palette.indices) {
                        val active = i == color
                        Box(Modifier.size(46.dp).clip(CircleShape).semantics { contentDescription = names[i] }
                            .selectable(active, role = Role.RadioButton) { color = i },
                            contentAlignment = Alignment.Center) {
                            Box(Modifier.size(32.dp).background(palette[i], CircleShape), contentAlignment = Alignment.Center) {
                                if (active) StudioIcon(Glyph.Check, null, Modifier.size(21.dp),
                                    if (i == 0) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface)
                            }
                        }
                    }
                }
                TextButton(onClick = remove) { Text(appText(R.string.ui_delete_marker), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = CueList.title(name).isNotBlank(), onClick = { change(name, color) }) {
            Text(appText(R.string.ui_save))
        } },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_cancel)) } }
    )
}
