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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun ActionStrip(connected: Boolean = false, content: @Composable RowScope.(Dp) -> Unit) {
    // At small widths or with lots of custom shortcuts, preserve 48 dp touch targets.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth
        Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = width),
            horizontalArrangement = if (connected) Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)
                else Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically) { content(width) }
    }
}

@Composable
internal fun EditorTools(vm: StudioViewModel) {
    val scheme = MaterialTheme.colorScheme
    val enabled = !vm.busy
    val edit = vm.edits
    val haptics = rememberPixelHaptics()
    ActionStrip {
        EditKey("undo", vm)
        EditKey("redo", vm)
        Box(Modifier.width(96.dp).clip(CircleShape).background(scheme.primary.copy(alpha = .09f)).selectableGroup()) {
            val current = if (edit.second) 1 else 0
            StudioSegments(listOf(1f, 1f), current, Role.Tab, 48.dp, onSelect = { index ->
                if (index != current) { haptics.click(); vm.compareTake() }
                else vm.savedEffects.message(appText(R.string.ui_touch_and_hold_to_copy_settings))
            }, enabled = enabled, longPressLabel = appText(R.string.ui_copy_to_the_other_version),
                longPress = { haptics.click(); vm.copyTake() },
                descriptions = listOf(appText(R.string.ui_version, "A"), appText(R.string.ui_version, "B"))
            ) { index, ink ->
                Text(if (index == 0) "A" else "B", color = ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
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
    StudioToolButton(onClick = { menu = true }) { StudioIcon(Glyph.More, appText(R.string.ui_track_options)) }
    if (!menu) return
    StudioSheet(onDismissRequest = { menu = false }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_track), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                vm.currentTrack?.let { LikeButton(vm.music, it) }
                IconButton(onClick = { menu = false }) { StudioIcon(Glyph.Close, appText(R.string.ui_close_menu)) }
            }
            ActionItem(appText(R.string.ui_lyrics_and_player), Glyph.Lyrics, !vm.loading) { menu = false; listen() }
            ActionItem(recognitionTitle(), Glyph.GraphicEq, !vm.loading && !vm.streaming) {
                menu = false
                vm.recognition.open(RecognitionFile.Editor(audio, vm.artwork.title))
            }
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
    listen: (() -> Unit)? = null, compact: Boolean = false,
    actions: List<String> = vm.layout.visible(zone)
) {
    val dock = zone == LayoutZone.DOCK
    val watch = if (zone == LayoutZone.TRANSPORT) LocalEditorPlay.current else null
    val room = zone == LayoutZone.ROOM_BUTTONS
    val appearance = LocalAppearance.current
    val preferredSize = when {
        appearance.iris && (dock || compact) -> 48.dp
        dock || compact -> 54.dp
        appearance.iris -> if (room) 60.dp else 56.dp
        room -> 64.dp
        else -> 60.dp
    }
    val enabled = vm.source != null && !vm.busy
    val canSwitch = vm.lineup.isNotEmpty() && !vm.busy
    val haptics = rememberPixelHaptics()
    var marks by rememberSaveable(vm.source?.pcm?.name) { mutableStateOf(false) }
    if (marks) vm.source?.let { CueSheet(vm, it) { marks = false } }
    val connected = !dock && !compact && appearance.expressive
    ActionStrip(connected) { width ->
        val keys = actions.count { it in transportKeys }
        val hasPlay = "play" in actions
        val available = width - 2.dp * (actions.size - 1).coerceAtLeast(0)
        // Fit the wider ring before the strip has to scroll. Never shrink a
        // neighbouring key below its 48 dp touch target.
        val playSize = if (appearance.iris && connected && hasPlay)
            (available - 48.dp * (actions.size - 1)).coerceIn(48.dp, preferredSize) else preferredSize
        val free = available -
            48.dp * (actions.size - keys - if (hasPlay) 1 else 0) - if (hasPlay) playSize else 0.dp
        val gap = if (connected && hasPlay) ((free - 48.dp * keys) / 2f).coerceIn(0.dp, 6.dp) else 0.dp
        val keyWidth = if (connected) ((free - gap * 2f) / keys.coerceAtLeast(1))
            .coerceIn(48.dp, if (appearance.iris) 54.dp else 66.dp) else null
        for ((index, id) in actions.withIndex()) key(id) {
            when (id) {
                "play" -> PlaybackButton(vm, !vm.busy || vm.loading, {
                    haptics.click()
                    if (vm.source == null) open?.invoke() else vm.togglePlay()
                }, Modifier.padding(horizontal = gap).size(playSize).then(watch ?: Modifier), playSize) {
                    val (icon, label) = when {
                        vm.source == null -> Glyph.Add to appText(R.string.ui_choose_file)
                        vm.shouldPlay -> Glyph.Pause to appText(R.string.ui_pause)
                        else -> Glyph.PlayArrow to appText(R.string.ui_cue_sheet_play)
                    }
                    val iconSize = if (room) 36.dp else if (dock) 30.dp else 34.dp
                    StudioIcon(icon, label, Modifier.size(if (appearance.iris) minOf(iconSize, playSize * .54f) else iconSize))
                }
                "start" -> TransportKey(actions, index, keyWidth, enabled, { vm.seek(vm.start) }) {
                    StudioIcon(Glyph.SkipPrevious, appText(R.string.ui_go_to_start))
                }
                "rewind" -> TransportKey(actions, index, keyWidth, enabled, { vm.move(-5) }) {
                    StudioIcon(Glyph.Replay5, appText(R.string.ui_back_5_seconds), Modifier.size(if (room) 32.dp else 31.dp))
                }
                "forward" -> TransportKey(actions, index, keyWidth, enabled, { vm.move(5) }) {
                    StudioIcon(Glyph.Forward5, appText(R.string.ui_forward_5_seconds), Modifier.size(if (room) 32.dp else 31.dp))
                }
                "repeat" -> TransportKey(actions, index, keyWidth, enabled, vm::cycleRepeat,
                    active = vm.repeatMode != RepeatMode.OFF) {
                    StudioIcon(if (vm.repeatMode == RepeatMode.TRACK) Glyph.RepeatOne else Glyph.Repeat,
                        vm.repeatMode.title, tint = when {
                            connected -> LocalContentColor.current
                            vm.repeatMode != RepeatMode.OFF -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        })
                }
                "previous" -> TransportKey(actions, index, keyWidth, canSwitch, { haptics.click(); vm.previousTrack() }) {
                    StudioIcon(Glyph.SkipPrevious, appText(R.string.ui_previous_track), Modifier.size(if (room) 32.dp else 24.dp))
                }
                "next" -> TransportKey(actions, index, keyWidth, canSwitch && vm.nextAvailable, { haptics.click(); vm.nextTrack() }) {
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
