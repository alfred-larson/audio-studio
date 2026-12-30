package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun ActionStrip(content: @Composable RowScope.() -> Unit) {
    // At small widths or with lots of custom shortcuts, preserve 48 dp touch targets.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = width),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EditorTools(vm: StudioViewModel) {
    val scheme = MaterialTheme.colorScheme
    val enabled = !vm.busy
    val edit = vm.edits
    val haptics = rememberPixelHaptics()
    ActionStrip {
        EditKey("undo", vm)
        EditKey("redo", vm)
        Row(Modifier.clip(CircleShape).background(scheme.primary.copy(alpha = .09f)).selectableGroup()) {
            for (second in listOf(false, true)) {
                val letter = if (second) "B" else "A"
                val chosen = second == edit.second
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .then(if (chosen) Modifier.background(scheme.primary) else Modifier)
                        .semantics { selected = chosen; contentDescription = appText(R.string.ui_version, letter) }
                        .combinedClickable(
                            enabled = enabled, role = Role.Tab,
                            hapticFeedbackEnabled = false,
                            onLongClickLabel = appText(R.string.ui_copy_to_the_other_version),
                            onLongClick = { haptics.click(); vm.copyTake() },
                            onClick = {
                                if (!chosen) { haptics.click(); vm.compareTake() }
                                else vm.savedEffects.message(appText(R.string.ui_touch_and_hold_to_copy_settings))
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(letter, color = if (chosen) scheme.onPrimary else scheme.primary,
                        fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
        EditKey("bypass", vm)
    }
}

@Composable
private fun EditKey(id: String, vm: StudioViewModel) {
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    when (id) {
        "undo" -> IconButton(onClick = { haptics.click(); vm.undo() }, enabled = vm.edits.undo && !vm.busy) {
            StudioIcon(Glyph.Undo, appText(R.string.ui_undo_edit))
        }
        "redo" -> IconButton(onClick = { haptics.click(); vm.redo() }, enabled = vm.edits.redo && !vm.busy) {
            StudioIcon(Glyph.Redo, appText(R.string.ui_redo_edit))
        }
        "bypass" -> IconToggleButton(checked = vm.bypass, enabled = !vm.busy, onCheckedChange = {
            haptics.click()
            vm.setBypassEnabled(it)
            vm.savedEffects.message(if (it) appText(R.string.ui_playing_the_original_without_effects) else appText(R.string.ui_effects_on))
        }) {
            StudioIcon(if (vm.bypass) Glyph.Bypass else Glyph.Tune,
                if (vm.bypass) appText(R.string.ui_enable_effects) else appText(R.string.ui_play_original),
                tint = if (vm.bypass) scheme.error else scheme.primary)
        }
    }
}

private val StudioViewModel.canSaveProject
    get() = source != null && !busy && !streaming && !projects.busy

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorMenu(vm: StudioViewModel, listen: () -> Unit, export: (() -> Unit)?, layout: () -> Unit) {
    val audio = vm.source ?: return
    var menu by rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    var cues by rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    if (cues) CueSheet(vm, audio) { cues = false }
    IconButton(onClick = { menu = true }) { StudioIcon(Glyph.More, appText(R.string.ui_track_options)) }
    if (!menu) return
    ModalBottomSheet(onDismissRequest = { menu = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large.copy(bottomStart = androidx.compose.foundation.shape.CornerSize(0.dp),
            bottomEnd = androidx.compose.foundation.shape.CornerSize(0.dp))) {
        ListeningSheetBars()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_track), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                vm.currentTrack?.let { LikeButton(vm.music, it) }
                IconButton(onClick = { menu = false }) { StudioIcon(Glyph.Close, appText(R.string.ui_close_menu)) }
            }
            ActionItem(appText(R.string.ui_lyrics_and_player), Glyph.Lyrics, !vm.loading) { menu = false; listen() }
            ActionItem(appText(R.string.ui_markers), Glyph.Bookmark, !vm.busy) { menu = false; cues = true }
            ActionItem(appText(R.string.ui_save_project), Glyph.Save, vm.canSaveProject) {
                menu = false
                vm.projects.show(ProjectPage.SAVE)
            }
            if (export != null) ActionItem(appText(R.string.ui_go_to_audio_export), Glyph.Download) { menu = false; export() }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            EditorTools(vm)
            ActionItem(appText(R.string.ui_customize_layout), Glyph.Drag) { menu = false; layout() }
        }
    }
}

@Composable
internal fun PlayerButtons(
    vm: StudioViewModel, zone: LayoutZone, open: (() -> Unit)? = null, library: () -> Unit,
    listen: (() -> Unit)? = null, compact: Boolean = false
) {
    val dock = zone == LayoutZone.DOCK
    val room = zone == LayoutZone.ROOM_BUTTONS
    val playSize = when {
        dock || compact -> 54.dp
        room -> 64.dp
        else -> 60.dp
    }
    val enabled = vm.source != null && !vm.busy
    val canSwitch = vm.lineup.isNotEmpty() && !vm.busy
    val haptics = rememberPixelHaptics()
    var marks by rememberSaveable(vm.source?.pcm?.name) { mutableStateOf(false) }
    if (marks) vm.source?.let { CueSheet(vm, it) { marks = false } }
    ActionStrip {
        for (id in vm.layout.visible(zone)) key(id) {
            when (id) {
                "play" -> StudioActionButton(!vm.busy || vm.loading, {
                    haptics.click()
                    if (vm.source == null) open?.invoke() else vm.togglePlay()
                }, Modifier.size(playSize)) {
                    val (icon, label) = when {
                        vm.source == null -> Glyph.Add to appText(R.string.ui_choose_file)
                        vm.shouldPlay -> Glyph.Pause to appText(R.string.ui_pause)
                        else -> Glyph.PlayArrow to appText(R.string.ui_cue_sheet_play)
                    }
                    StudioIcon(icon, label, Modifier.size(if (room) 36.dp else if (dock) 30.dp else 34.dp))
                }
                "start" -> IconButton(enabled = enabled, onClick = { vm.seek(vm.start) }) {
                    StudioIcon(Glyph.SkipPrevious, appText(R.string.ui_go_to_start))
                }
                "rewind" -> IconButton(enabled = enabled, onClick = { vm.move(-5) }) {
                    StudioIcon(Glyph.Replay5, appText(R.string.ui_back_5_seconds))
                }
                "forward" -> IconButton(enabled = enabled, onClick = { vm.move(5) }) {
                    StudioIcon(Glyph.Forward5, appText(R.string.ui_forward_5_seconds))
                }
                "repeat" -> IconButton(enabled = enabled, onClick = vm::cycleRepeat) {
                    StudioIcon(if (vm.repeatMode == RepeatMode.TRACK) Glyph.RepeatOne else Glyph.Repeat,
                        vm.repeatMode.title, tint = if (vm.repeatMode != RepeatMode.OFF)
                            MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                "previous" -> IconButton(enabled = canSwitch, onClick = { haptics.click(); vm.previousTrack() }) {
                    StudioIcon(Glyph.SkipPrevious, appText(R.string.ui_previous_track), Modifier.size(if (room) 32.dp else 24.dp))
                }
                "next" -> IconButton(enabled = canSwitch && vm.nextAvailable, onClick = { haptics.click(); vm.nextTrack() }) {
                    StudioIcon(Glyph.SkipNext, appText(R.string.ui_next_track), Modifier.size(if (room) 32.dp else 24.dp))
                }
                "library" -> IconButton(onClick = { haptics.click(); library() }) {
                    StudioIcon(Glyph.QueueMusic, appText(R.string.ui_playlist), Modifier.size(27.dp))
                }
                "open" -> if (open != null) IconButton(enabled = !vm.busy, onClick = { haptics.click(); open() }) {
                    StudioIcon(Glyph.FolderOpen, appText(R.string.ui_open_audio), Modifier.size(27.dp))
                }
                "like" -> vm.currentTrack?.let { LikeButton(vm.music, it) }
                "listen" -> if (listen != null) IconButton(enabled = !vm.loading, onClick = listen) {
                    StudioIcon(Glyph.Lyrics, appText(R.string.ui_lyrics_and_player))
                }
                "cues" -> IconButton(enabled = enabled, onClick = { marks = true }) {
                    StudioIcon(Glyph.Bookmark, appText(R.string.ui_markers))
                }
                "project" -> IconButton(enabled = vm.canSaveProject, onClick = { vm.projects.show(ProjectPage.SAVE) }) {
                    StudioIcon(Glyph.Save, appText(R.string.ui_save_project))
                }
                "takes" -> IconButton(enabled = enabled, onClick = { haptics.click(); vm.compareTake() }) {
                    val label = if (vm.edits.second) "B" else "A"
                    Text(label, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { contentDescription = appText(R.string.ui_version_switch_a_b, label) })
                }
                else -> EditKey(id, vm)
            }
        }
    }
}
