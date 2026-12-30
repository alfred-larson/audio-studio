package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
private fun TransitionPreview(seconds: Int) {
    val colors = MaterialTheme.colorScheme
    val flat = LocalVisualMode.current.simple
    Canvas(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 8.dp, vertical = 6.dp)) {
        val width = size.width
        val height = size.height
        val span = width * (.13f + seconds * .062f)
        val start = (width - span) / 2f
        val end = start + span
        fun envelope(outgoing: Boolean) {
            val ink = if (outgoing) colors.primary else colors.tertiary
            val top = if (outgoing) 0f else height
            val bottom = height - top
            val path = Path().apply {
                moveTo(0f, top)
                lineTo(start, top)
                cubicTo(start + span / 3, top, end - span / 3, bottom, end, bottom)
                lineTo(width, bottom)
            }
            drawPath(path, ink, style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round))
            if (!flat) {
                path.lineTo(width, height)
                path.lineTo(0f, height)
                path.close()
                drawPath(path, ink.copy(alpha = .14f))
            }
        }
        envelope(true)
        envelope(false)
        drawCircle(colors.onSurface, 3.dp.toPx(), Offset(width / 2, height / 2))
    }
}

@Composable
private fun TransitionDialog(vm: StudioViewModel, close: () -> Unit) {
    var mode by rememberSaveable { mutableStateOf(vm.transition) }
    var seconds by rememberSaveable { mutableIntStateOf(vm.crossfadeSeconds) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_track_transitions)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Column(Modifier.selectableGroup()) {
                    for (option in TrackTransition.entries) {
                        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                            .selectable(selected = option == mode, role = Role.RadioButton) { mode = option }
                            .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = option == mode, onClick = null)
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text(option.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Text(when (option) {
                                    TrackTransition.NORMAL -> appText(R.string.ui_each_track_starts_separately)
                                    TrackTransition.GAPLESS -> appText(R.string.ui_tracks_play_back_to_back_with_no)
                                    TrackTransition.CROSSFADE -> appText(R.string.ui_one_track_fades_smoothly_into_the_next)
                                }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (mode == TrackTransition.CROSSFADE) {
                    TransitionPreview(seconds)
                    Text(appText(R.string.ui_duration_s, seconds), fontWeight = FontWeight.SemiBold)
                    Slider(value = seconds.toFloat(), onValueChange = { seconds = it.roundToInt() },
                        valueRange = 1f..10f, steps = 8, modifier = Modifier.fillMaxWidth().semantics {
                            contentDescription = appText(R.string.ui_crossfade_duration_in_seconds)
                        })
                    Text(appText(R.string.ui_the_transition_shortens_for_short_tracks_effects),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                if (mode != TrackTransition.NORMAL) {
                    Spacer(Modifier.height(9.dp))
                    Text(appText(R.string.ui_works_in_playlists_when_the_next_track) +
                        appText(R.string.ui_projects_trimmed_tracks_and_power_saving_use),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    if (mode == TrackTransition.GAPLESS) Text(appText(R.string.ui_tracks_with_effect_tails_play_to_the),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            StudioButton(onClick = { vm.setCrossfade(seconds); vm.selectTransition(mode); close() }) { Text(appText(R.string.ui_done)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_cancel)) } }
    )
}

@Composable
internal fun TransitionControls(vm: StudioViewModel) {
    var show by rememberSaveable { mutableStateOf(false) }
    ToggleRow(appText(R.string.ui_preload_next_track), vm.prepareNext, Glyph.NextInQueue, vm::changePreparation)
    if (!vm.prepareNext) return
    if (show) TransitionDialog(vm) { show = false }
    val colors = MaterialTheme.colorScheme
    val detail = when {
        vm.powerSaving -> appText(R.string.ui_paused_while_power_saving_is_on)
        vm.transition == TrackTransition.CROSSFADE -> appText(R.string.ui_crossfade_s, vm.crossfadeSeconds)
        vm.transition == TrackTransition.GAPLESS -> appText(R.string.ui_gapless)
        else -> appText(R.string.ui_normal_device_tracks_and_offline_copies)
    }
    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { show = true }
        .padding(start = 4.dp, end = 12.dp, top = 5.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        StudioIcon(Glyph.Waves, null, Modifier.size(21.dp), colors.primary)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(appText(R.string.ui_track_transitions), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        StudioIcon(Glyph.Forward, null, Modifier.size(18.dp), colors.primary)
    }
}
