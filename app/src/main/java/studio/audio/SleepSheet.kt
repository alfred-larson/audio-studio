package studio.audio

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
internal fun SleepButton(timer: SleepTimer) {
    var open by rememberSaveable { mutableStateOf(false) }
    val rule = timer.rule
    val scheme = MaterialTheme.colorScheme
    IconButton(onClick = { open = true }) {
        Box(contentAlignment = Alignment.Center) {
            StudioIcon(Glyph.AccessTime, if (rule == null) appText(R.string.ui_sleep_timer) else appText(R.string.ui_sleep_timer_on),
                tint = if (rule == null) LocalContentColor.current else scheme.primary)
            if (rule != null) {
                Box(Modifier.align(Alignment.BottomEnd).size(9.dp).background(scheme.primary, CircleShape)
                    .border(1.dp, scheme.surface, CircleShape))
            }
        }
    }
    if (open) SleepSheet(timer) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepSheet(timer: SleepTimer, close: () -> Unit) {
    val rule = timer.rule
    val scheme = MaterialTheme.colorScheme
    var duration by rememberSaveable { mutableIntStateOf(30) }
    var fade by rememberSaveable { mutableStateOf((rule as? SleepRule.Deadline)?.fade ?: true) }
    ModalBottomSheet(onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ListeningSheetBars()
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_sleep_timer), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_timer)) }
            }
            if (rule != null) Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                    .background(scheme.primaryContainer).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val label = when (rule) {
                    SleepRule.TrackEnd -> appText(R.string.ui_until_track_ends)
                    is SleepRule.Deadline -> {
                        val left by produceState(rule.remaining(SystemClock.elapsedRealtime()), rule) {
                            while (value > 0) {
                                delay(minOf(1000L, value))
                                value = rule.remaining(SystemClock.elapsedRealtime())
                            }
                        }
                        appText(R.string.ui_time_left) + timerText(left)
                    }
                }
                Text(label, Modifier.weight(1f), color = scheme.onPrimaryContainer, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { timer.cancel(); close() }) { Text(appText(R.string.ui_turn_off)) }
            }
            OutlinedButton(onClick = { timer.endOfTrack(); close() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                StudioIcon(Glyph.MusicNote, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(appText(R.string.ui_at_end_of_track))
            }
            Text(appText(R.string.ui_works_with_repeat_on_trimmed_tracks_stop),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                for (minutes in listOf(5, 15, 30, 45, 60, 90, 120)) {
                    FilterChip(selected = duration == minutes, onClick = { duration = minutes },
                        label = { Text(minutes.toString(), fontFamily = LocalNumericFont.current) })
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { duration-- }, enabled = duration > 1) {
                    StudioIcon(Glyph.Remove, appText(R.string.ui_subtract_a_minute))
                }
                Text(appText(R.string.ui_min, duration), fontSize = 25.sp, fontWeight = FontWeight.Bold,
                    fontFamily = LocalNumericFont.current)
                IconButton(onClick = { duration++ }, enabled = duration < 120) {
                    StudioIcon(Glyph.Add, appText(R.string.ui_add_a_minute))
                }
            }
            Slider(duration.toFloat(), { duration = it.roundToInt().coerceIn(1, 120) }, valueRange = 1f..120f)
            ToggleRow(appText(R.string.ui_fade_out_over_8_seconds), fade) { fade = it }
            StudioButton(onClick = { timer.after(duration, fade); close() },
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
                Text(appText(R.string.ui_stop_in_min, duration))
            }
        }
    }
}
