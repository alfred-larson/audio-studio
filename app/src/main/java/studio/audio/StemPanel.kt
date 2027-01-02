package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import studio.audio.stems.SplitAction
import kotlin.math.max

@Composable
internal fun StemPanel(vm: StudioViewModel, audio: AudioSource, effects: (() -> Unit)?) {
    val state = vm.separation
    val task = state.task
    val mix = vm.stemMix
    val expanded = rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    val title = localText("Стемы (бета)", "Stems (beta)", "Стеми (бета)")
    val detail = when {
        task != null -> task.label
        mix != null -> mix.track.title
        else -> state.issue?.takeIf { it.source == audio.pcm }?.title
    }
    ExpandableSection(if (detail == null) title else "$title · $detail", Glyph.GraphicEq, expanded = expanded) {
        if (task != null) SeparationStatus(state, task, task.source == audio.pcm)
        if (mix != null) {
            StemMixer(vm, audio, mix, effects)
            TextButton(onClick = vm::closeStems, enabled = !vm.busy, modifier = Modifier.align(Alignment.End)) {
                Text(localText("Закрыть микшер", "Close mixer", "Закрити мікшер"), fontSize = 12.sp)
            }
        } else if (task == null) {
            SplitIntro(vm, audio)
        }
    }
}

@Composable
private fun Stem.ink(): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = LocalAppearance.current.dark
    return when (this) {
        Stem.VOCALS -> scheme.primary
        Stem.DRUMS -> lerp(scheme.primary, scheme.error, .8f)
        Stem.BASS -> lerp(scheme.primary, if (dark) Color(0xFF64E5C2) else Color(0xFF007360), .83f)
        Stem.OTHER -> lerp(scheme.primary, if (dark) Color(0xFF8CCCFF) else Color(0xFF1265A6), .8f)
    }
}

@Composable
private fun StemLegend() {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth / LocalDensity.current.fontScale >= 288.dp) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (group in Stem.entries.chunked(columns)) {
                Row(Modifier.fillMaxWidth()) {
                    for (stem in group) {
                        val icon = when (stem) {
                            Stem.VOCALS -> Glyph.Mic
                            Stem.DRUMS -> Glyph.Equalizer
                            Stem.BASS -> Glyph.Speaker
                            Stem.OTHER -> Glyph.MusicNote
                        }
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            StudioIcon(icon, null, Modifier.size(24.dp), tint = stem.ink())
                            Spacer(Modifier.height(4.dp))
                            Text(stem.title, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SplitIntro(vm: StudioViewModel, audio: AudioSource) {
    val state = vm.separation
    if (vm.loadProgress != null) {
        Hint(localText("Трек загружается…", "Loading track…", "Трек завантажується…"))
        return
    }
    val failure = state.issue?.takeIf { it.source == audio.pcm }
    val action by produceState<SplitAction?>(null, audio.pcm, failure) {
        value = null
        value = state.inspect(audio)
    }
    val next = action
    if (next == null) {
        Hint(localText("Проверка дорожек…", "Checking tracks…", "Перевірка доріжок…"))
        return
    }
    StemLegend()
    Spacer(Modifier.height(12.dp))
    when (next) {
        SplitAction.OPEN -> Hint(localText("Дорожки на устройстве", "Saved on this device", "Доріжки на пристрої"))
        SplitAction.RESUME -> Hint(localText("Трек уже на сервере", "Already uploaded", "Трек уже на сервері"))
        SplitAction.UPLOAD -> {
            var details by rememberSaveable { mutableStateOf(false) }
            Hint(localText("Некоторые звуки могут пропасть или попасть в другую дорожку.",
                "Some sounds may be missing or end up in another stem.",
                "Деякі звуки можуть зникнути або потрапити на іншу доріжку."))
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(localText("Публичный Space на Hugging Face получит весь трек без тегов.",
                    "The public Hugging Face Space receives the full track without tags.",
                    "Публічний Space на Hugging Face отримає весь трек без тегів."),
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                StudioToolButton(onClick = { details = !details }, active = details) {
                    StudioIcon(Glyph.Info, localText("Об обработке", "Processing details", "Про обробку"),
                        Modifier.size(20.dp))
                }
            }
            SectionReveal(details) { Hint("Eziamachukwu · HT-Demucs") }
        }
    }
    if (failure != null) {
        Spacer(Modifier.height(6.dp))
        Text(failure.text, style = MaterialTheme.typography.bodyMedium,
            color = if (failure.issue == SplitIssue.CANCELLED) MaterialTheme.colorScheme.onSurfaceVariant
            else MaterialTheme.colorScheme.error)
    }
    Spacer(Modifier.height(8.dp))
    StudioButton(onClick = { vm.splitStems(audio, next) }, modifier = Modifier.fillMaxWidth(),
        enabled = !vm.busy) {
        StudioIcon(if (next == SplitAction.OPEN) Glyph.GraphicEq else Glyph.Cloud, null, Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        val label = when (next) {
            SplitAction.OPEN -> localText("Открыть микшер", "Open mixer", "Відкрити мікшер")
            SplitAction.RESUME -> localText("Продолжить", "Resume", "Продовжити")
            SplitAction.UPLOAD -> localText("Разделить", "Separate", "Розділити")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(label)
            if (next == SplitAction.UPLOAD) Text(splitApprox(state.estimate(audio)), fontSize = 13.sp,
                fontFamily = LocalNumericFont.current)
        }
    }
}

@Composable
private fun SeparationStatus(state: StemController, task: SplitTask, here: Boolean) {
    if (!here) Hint(localText("Разделяется предыдущий трек", "Separating the previous track",
        "Розділяється попередній трек"))
    val elapsed = state.elapsed
    val warning = task.warning(elapsed)
    if (warning != null) {
        Text(warning, style = MaterialTheme.typography.bodyMedium,
            color = if (task.offline) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
    } else if (task.progress.network && !task.cancelling) {
        Text(task.detail(elapsed), style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(Modifier.height(8.dp))
    val fraction = task.fraction
    StudioProgress(Modifier.fillMaxWidth(), progress = fraction?.let { { it } })
    Spacer(Modifier.height(8.dp))
    val time = splitDuration(elapsed)
    val passed = localText("Прошло $time", "Elapsed $time", "Минуло $time")
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Hint(passed)
        task.remaining(elapsed)?.let { Hint(it) }
    }
    if (!task.foreground) Hint(localText("Оставьте приложение открытым.", "Keep the app open.", "Залиште застосунок відкритим."))
    StudioButton(state::cancel, Modifier.fillMaxWidth().padding(top = 10.dp),
        enabled = !task.cancelling, style = ButtonStyle.TONAL) {
        Text(localText("Отменить", "Cancel", "Скасувати"))
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StemMixer(vm: StudioViewModel, audio: AudioSource, mix: StemMix, effects: (() -> Unit)?) {
    val position = remember(audio.pcm) { mutableLongStateOf(0L) }
    var visible by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(vm.playing, visible, owner, position) {
        if (vm.playing && visible) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) withFrameNanos { position.longValue = vm.selection.display(vm.playerPosition()) }
        }
    }
    val density = LocalDensity.current
    val compact = LocalWindowInfo.current.containerDpSize.width / density.fontScale < 350.dp
    val actionSize = if (compact) 12.sp else 13.sp
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp)) {
            StudioChip(mix.mask == 15 && !vm.bypass, { vm.allStems(false) },
                { Text(localText("Все", "All", "Усі"), fontSize = actionSize) })
            val backing = mix.mask == 14 && !vm.bypass
            StudioChip(backing, { vm.allStems(!backing) },
                { Text(localText("Без вокала", "No vocals", "Без вокалу"), fontSize = actionSize) })
        }
        TextButton(onClick = vm::resetStemLevels, enabled = mix.hasLevelEdits,
            contentPadding = PaddingValues(horizontal = if (compact) 0.dp else 4.dp)) {
            Text(localText("Сбросить", "Reset", "Скинути"), fontSize = actionSize)
        }
    }
    Spacer(Modifier.height(6.dp))
    val measurer = LocalStudioMeasurer.current
    val nameStyle = LocalTextStyle.current.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    val labelWidth = remember(measurer, density, nameStyle, StudioLanguage.current) {
        val width = Stem.entries.maxOf { measurer.measure(it.title, nameStyle, softWrap = false).size.width }
        with(density) { (width + 1).toDp() }
    }
    Column(Modifier.fillMaxWidth().selectableGroup().onVisibilityChanged(minFractionVisible = 0f) { visible = it },
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (stem in Stem.entries) key(stem) {
            StemStrip(vm, mix, stem, audio.frames, position, labelWidth)
        }
    }
    if (vm.bypass) {
        Hint(localText("Сейчас звучит оригинал", "Playing the original", "Зараз лунає оригінал"))
    } else if (mix.mask == 0) {
        Hint(localText("Все дорожки выключены", "All tracks muted", "Усі доріжки вимкнено"))
    }
    Spacer(Modifier.height(10.dp))
    val channel = mix.track
    key(channel) {
        var trim by rememberSaveable { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioButton({ trim = !trim }, Modifier.weight(1f), style = ButtonStyle.TONAL) {
                StudioIcon(Glyph.ContentCut, null, Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(localText("Обрезка", "Trim", "Обрізка"), fontSize = 13.sp)
            }
            if (effects != null) StudioButton(effects, Modifier.weight(1f)) {
                StudioIcon(Glyph.Tune, null, Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(localText("Эффекты", "Effects", "Ефекти"), fontSize = 13.sp)
            }
        }
        SectionReveal(trim) { LaneTrim(vm, audio, channel) }
    }
    AudioSlider(Control(Param.VOLUME, localText("Микс", "Mix", "Мікс"), 0.0, 300.0, .1, "%"),
        mix.master, vm::finishEdit) { vm.setMaster(it, dragging = true) }
    ToggleRow(localText("Слушать оригинал", "Play original", "Слухати оригінал"), vm.bypass,
        onChange = vm::setBypassEnabled)
}

@Composable
private fun LaneTrim(vm: StudioViewModel, audio: AudioSource, stem: Stem) {
    val wave = vm.stemWave(stem) ?: return
    val clip = vm.laneSelection()
    val lane = remember(wave, audio) { audio.copy(waveform = wave) }
    ToggleRow(appText(R.string.ui_remove_inside), clip.inside, onChange = { vm.stemWindow(clip.toggle()) })
    Text("${formatTime(clip.a)} · ${formatTime(clip.b)}", fontFamily = LocalNumericFont.current, fontSize = 14.sp)
    CropTrack(vm, lane, stem)
    Hint(localText("На месте выреза останется тишина.", "Cut sections stay silent.",
        "На місці вирізу залишиться тиша."))
    TextButton(onClick = { vm.stemWindow(TrimSelection(audio.frames)) }) {
        Text(localText("Сбросить обрезку", "Reset trim", "Скинути обрізку"))
    }
}

@Composable
private fun StemStrip(vm: StudioViewModel, mix: StemMix, stem: Stem, frames: Long, position: LongState, labelWidth: Dp) {
    val scheme = MaterialTheme.colorScheme
    val lane = mix.lanes[stem.ordinal]
    val selected = mix.track == stem
    val audible = mix.mask and (1 shl stem.ordinal) != 0
    val color = stem.ink()
    val shape = MaterialTheme.shapes.medium
    val border = if (selected) Modifier.border(1.dp, color.copy(.8f), shape) else Modifier
    val tint = color.copy(if (selected) .13f else .055f)
    val surface = if (LocalAppearance.current.liquidGlass) tint.compositeOver(scheme.surface.copy(.34f)) else tint
    val wave = vm.stemWave(stem)
    val bars = remember(wave) { if (wave == null) IntArray(0) else stemEnvelope(wave) }
    val gate = remember(lane.from, lane.to, lane.inside, frames) { lane.selection(frames) }
    Column(Modifier.fillMaxWidth().then(border).background(surface, shape)
        .padding(bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth().padding(end = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clip(shape).selectable(selected, role = Role.RadioButton,
                onClick = { vm.selectStem(stem) }).heightIn(min = 48.dp).padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stem.title, Modifier.width(labelWidth), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = if (selected) color else scheme.onSurface)
                Spacer(Modifier.width(9.dp))
                Canvas(Modifier.weight(1f).height(27.dp)) {
                    if (bars.isEmpty() || size.width <= 0f) return@Canvas
                    val spacing = size.width / bars.size
                    val time = if (vm.playing) position.longValue else vm.selection.display(vm.cursor)
                    val fraction = time.toFloat() / frames
                    val clip = vm.selection
                    val silent = !audible || vm.bypass
                    val muted = scheme.onSurfaceVariant.copy(.44f)
                    val cut = color.copy(.14f)
                    val upcoming = color.copy(.79f)
                    for (i in bars.indices) {
                        val x = (i + .5f) * spacing
                        val f = (i + .5f) / bars.size
                        val source = (frames * f).toLong()
                        val ink = when {
                            !gate.keeps(source) || !clip.keeps(source) -> cut
                            silent -> muted
                            f > fraction -> upcoming
                            else -> color
                        }
                        val h = max(.65f, bars[i] * size.height * .0047f)
                        drawLine(ink, Offset(x, center.y - h), Offset(x, center.y + h), spacing * .68f, StrokeCap.Round)
                    }
                    val x = size.width * fraction.coerceIn(0f, 1f)
                    drawLine(scheme.onSurface, Offset(x, 0f), Offset(x, size.height), 1.4.dp.toPx())
                }
            }
            StemSwitch("M", localText("Выключить", "Mute", "Вимкнути") + " " + stem.title, lane.muted) { vm.stemMute(stem) }
            StemSwitch("S", localText("Соло", "Solo", "Соло") + " " + stem.title, lane.solo) { vm.stemSolo(stem) }
        }
        Box(Modifier.padding(horizontal = 10.dp)) {
            AudioSlider(Control(Param.VOLUME, stem.title, 0.0, 300.0, .1, "%"),
                lane.values[Param.VOLUME], vm::finishEdit, inlineValue = true) {
                vm.selectStem(stem)
                vm.stemVolume(stem, it)
            }
        }
    }
}

@Composable
private fun StemSwitch(letter: String, label: String, on: Boolean, change: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    StudioToolButton(onClick = change, active = on) {
        Box(Modifier.size(32.dp).background(if (on) scheme.primary else Color.Transparent, MaterialTheme.shapes.small)
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = if (on) localText("Включено", "On", "Увімкнено")
                    else localText("Выключено", "Off", "Вимкнено")
            }, contentAlignment = Alignment.Center) {
            Text(letter, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                color = if (on) scheme.onPrimary else scheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun StemFocus(vm: StudioViewModel) {
    val mix = vm.stemMix ?: return
    Spacer(Modifier.height(8.dp))
    ChoiceRow(Stem.entries.map { it.title }, mix.track.title, scrollable = true) { title ->
        vm.selectStem(Stem.entries.first { it.title == title })
    }
    Hint(localText("Скорость общая для всех дорожек.", "All tracks share one speed.",
        "Швидкість спільна для всіх доріжок."))
}

@Composable
internal fun StemExport(vm: StudioViewModel) {
    if (vm.bypass) {
        Hint(localText("Для экспорта стемов отключите «Слушать оригинал».",
            "Turn off Play original to export stems.", "Для експорту стемів вимкніть «Слухати оригінал»."))
        return
    }
    val mix = localText("Микс", "Mix", "Мікс")
    Selection(localText("Дорожка", "Track", "Доріжка"), vm.exportStem?.title ?: mix,
        listOf(mix) + Stem.entries.map { it.title }) { title ->
        vm.chooseStemExport(Stem.entries.firstOrNull { it.title == title })
    }
    if (vm.exportStem != null) Hint(localText("С эффектами, без учёта M и S.",
        "Includes effects and ignores M and S.", "З ефектами, без урахування M і S."))
}
