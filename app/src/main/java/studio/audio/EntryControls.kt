package studio.audio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun EntryControls(entry: PanelEntry, update: (PanelEntry) -> Unit) {
    StudioCard {
        ToggleRow(localText("Движение при прокрутке", "Scroll animations", "Рух під час прокручування"),
            entry.enabled) { update(entry.copy(enabled = it)) }
        if (entry.enabled) {
            EntryPreview(entry)
            Selection(localText("Появление", "Enter from", "Поява"), entry.direction.title,
                PanelDirection.entries.map { it.title }) { title ->
                update(entry.copy(direction = PanelDirection.entries.first { it.title == title }))
            }
            Selection(localText("Кривая", "Easing", "Крива"), entry.curve.title,
                PanelCurve.entries.map { it.title }) { title ->
                update(entry.copy(curve = PanelCurve.entries.first { it.title == title }))
            }
            val ms = localText(" мс", " ms", " мс")
            SettingSlider(localText("Длительность", "Duration", "Тривалість"), entry.durationMs, 100..1000, ms) {
                update(entry.copy(durationMs = it))
            }
            SettingSlider(localText("Расстояние", "Distance", "Відстань"), entry.travel, 5..100) {
                update(entry.copy(travel = it))
            }
            SettingSlider(localText("Интервал", "Stagger", "Інтервал"), entry.staggerMs, 0..150, ms) {
                update(entry.copy(staggerMs = it))
            }
        }
    }
}

@Composable
private fun EntryPreview(entry: PanelEntry) {
    val color = MaterialTheme.colorScheme.primary
    val phase = remember { Animatable(1f) }
    var replay by remember { mutableIntStateOf(0) }
    val total = entry.durationMs + 2 * entry.staggerMs
    LaunchedEffect(entry, replay) {
        delay(130)
        phase.snapTo(0f)
        phase.animateTo(1f, tween(total, easing = LinearEasing))
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f).height(66.dp).drawWithCache {
            val width = size.width * .39f
            val h = size.height
            val path = Path().apply {
                for (i in 0..64) {
                    val x = i / 64f
                    val y = .90f - entry.curve.transform(x) * .70f
                    if (i == 0) moveTo(0f, y * h) else lineTo(x * width, y * h)
                }
            }
            val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            onDrawBehind {
                val elapsed = phase.value * total
                val t = (elapsed / entry.durationMs).coerceIn(0f, 1f)
                drawLine(color.copy(.22f), Offset(0f, h * .9f), Offset(width, h * .9f), density)
                drawLine(color.copy(.22f), Offset(0f, h * .2f), Offset(width, h * .2f), density)
                drawPath(path, color, style = stroke)
                drawCircle(color, 3.5.dp.toPx(), Offset(t * width, (.9f - .7f * entry.curve.transform(t)) * h))
                val left = size.width * .51f
                val cardW = size.width * .435f
                val cardH = h * .235f
                clipRect(left = width + 6.dp.toPx()) {
                    repeat(3) { i ->
                        val axis = entry.direction.axis(i, replay % 2 == 1)
                        val order = if (axis.y < 0) 2 - i else i
                        val step = ((elapsed - order * entry.staggerMs) / entry.durationMs).coerceIn(0f, 1f)
                        val shift = (1f - entry.curve.transform(step)) * entry.travel * .01f
                        val at = Offset(left + cardW * axis.x * shift,
                            h * (.06f + .32f * i) + verticalEntryDistance((h * .085f).toInt()) * axis.y * shift)
                        drawRoundRect(color.copy(.16f), at, Size(cardW, cardH), CornerRadius(cardH * .5f))
                        val dot = at + Offset(cardH * .52f, cardH * .50f)
                        drawCircle(color, cardH * .18f, dot)
                        drawLine(color.copy(.78f), dot + Offset(cardH * .52f, 0f),
                            dot + Offset(cardW * (.46f + i * .085f), 0f), 2.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        })
        IconButton(onClick = { replay++ }) {
            StudioIcon(Glyph.Refresh, localText("Повторить анимацию", "Replay animation", "Повторити анімацію"))
        }
    }
}
