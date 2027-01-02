package studio.audio

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import kotlinx.coroutines.delay
import studio.audio.recognition.IdentifiedSong
import studio.audio.recognition.RecognitionIssue

internal fun recognitionTitle() = localText("Распознать трек", "Identify a song", "Розпізнати трек")

private fun RecognitionMode.label() = when (this) {
    RecognitionMode.MIC -> localText("Вокруг", "Nearby", "Поруч")
    RecognitionMode.DEVICE -> localText("В приложении", "App audio", "У застосунку")
    RecognitionMode.FILE -> localText("Файл", "File", "Файл")
}

private fun RecognitionIssue.hint(mode: RecognitionMode) = when (this) {
    RecognitionIssue.PERMISSION -> localText("Разрешите доступ к микрофону в настройках Android.",
        "Allow microphone access in Android settings.", "Дозвольте доступ до мікрофона в налаштуваннях Android.")
    RecognitionIssue.PROJECTION -> localText("Android остановил захват звука.",
        "Android stopped audio capture.", "Android зупинив запис звуку.")
    RecognitionIssue.INPUT -> localText("Нет доступа к звуку. Проверьте разрешения.",
        "Audio unavailable. Check permissions.", "Немає доступу до звуку. Перевірте дозволи.")
    RecognitionIssue.SILENT -> if (mode == RecognitionMode.DEVICE)
        localText("Звука нет. Плеер может запрещать захват.", "No sound. The player may block capture.",
            "Немає звуку. Плеєр може забороняти запис.")
    else localText("Не слышно музыки", "No music detected", "Не чути музики")
    RecognitionIssue.SHORT -> localText("Нужно хотя бы 3 секунды", "At least 3 seconds required", "Потрібно хоча б 3 секунди")
    RecognitionIssue.FILE -> localText("Не удалось прочитать трек", "Couldn’t read this track", "Не вдалося прочитати трек")
    RecognitionIssue.NETWORK -> localText("Проверьте подключение к интернету", "Check your internet connection", "Перевірте з’єднання з інтернетом")
    RecognitionIssue.SERVICE -> localText("Shazam сейчас недоступен", "Shazam is unavailable", "Shazam зараз недоступний")
    RecognitionIssue.LIMITED -> appText(R.string.ui_too_many_requests_try_again_later)
    RecognitionIssue.UNKNOWN -> localText("Нет совпадений", "No matches", "Немає збігів")
}

@Composable
internal fun RecognitionSheet(vm: StudioViewModel, search: (IdentifiedSong) -> Unit) {
    val model = vm.recognition
    val mode = model.mode
    val state = model.state
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val selected = if (mode == RecognitionMode.FILE) {
        model.selected ?: vm.source?.takeIf { !vm.loading && !vm.streaming }?.let {
            RecognitionFile.Editor(it, vm.artwork.title)
        }
    } else null
    var awaiting by rememberSaveable { mutableStateOf<RecognitionMode?>(null) }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        awaiting = null
        if (uri != null && model.visible && model.mode == RecognitionMode.FILE) {
            if (uri.scheme == "content") {
                model.fromDocument(uri)
            } else model.denied(RecognitionIssue.FILE)
        }
    }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        awaiting = null
        if (model.visible && model.mode == RecognitionMode.DEVICE) {
            val data = result.data
            if (result.resultCode == Activity.RESULT_OK && data != null) model.listen(data)
            else model.reset()
        }
    }
    fun listen() {
        when (mode) {
            RecognitionMode.MIC -> {
                awaiting = null
                if (vm.uiVisible) {
                    vm.requestPause()
                    model.listen()
                }
            }
            RecognitionMode.DEVICE -> {
                val request = context.getSystemService(MediaProjectionManager::class.java)?.createScreenCaptureIntent()
                if (request == null || runCatching { capture.launch(request) }.isFailure) {
                    awaiting = null
                    model.denied(RecognitionIssue.PROJECTION)
                }
            }
            RecognitionMode.FILE -> Unit
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (awaiting == mode && model.visible) {
            if (allowed) listen() else {
                awaiting = null
                model.denied(RecognitionIssue.PERMISSION)
            }
        }
    }
    fun start() {
        if (awaiting != null) return
        awaiting = mode
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
    fun browse() {
        awaiting = RecognitionMode.FILE
        try {
            choose.launch(arrayOf("audio/*", "application/ogg", "video/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            awaiting = null
            model.denied(RecognitionIssue.FILE)
        }
    }
    StudioSheet(onDismissRequest = model::close) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState())
            .padding(start = 18.dp, end = 18.dp, bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(recognitionTitle(), Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                StudioToolButton(model::close) { StudioIcon(Glyph.Close, appText(R.string.ui_cancel)) }
            }
            val modes = remember { RecognitionMode.entries.filter { it != RecognitionMode.DEVICE || Build.VERSION.SDK_INT >= 29 } }
            Box(Modifier.fillMaxWidth().selectableGroup().clip(MaterialTheme.shapes.medium)
                .studioFill(scheme.surfaceVariant, scheme.surface.copy(.33f)).padding(4.dp)) {
                StudioSegments(modes.map { if (it == RecognitionMode.DEVICE) 1.72f else 1f },
                    modes.indexOf(mode), Role.Tab, 42.dp, { model.choose(modes[it]) }, enabled = awaiting == null) { i, ink ->
                    Text(modes[i].label(), fontSize = 12.sp, lineHeight = 16.sp, color = ink,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                }
            }
            when (state) {
                is RecognitionState.Found -> {
                    val (choices, checked, issue) = state.matches
                    if (choices.size > 1) {
                        RecognitionNote(localText("Несколько совпадений", "Multiple matches", "Кілька збігів"))
                    } else if (checked > 1) {
                        val count = choices.first().votes
                        RecognitionNote(localText("Совпало фрагментов · $count из $checked",
                            "Matching clips · $count of $checked", "Збіглося фрагментів · $count з $checked"))
                    }
                    choices.forEach { item ->
                        key(item.song.id) { RecognitionResult(item.song, search) }
                    }
                    issue?.let { RecognitionNote(it.hint(mode)) }
                    TextButton(onClick = model::reset) {
                        Text(localText("Ещё раз", "Again", "Ще раз"))
                    }
                }
                is RecognitionState.Checking -> {
                    Spacer(Modifier.height(12.dp))
                    val counter = if (state.total > 1) "  ${state.index}/${state.total}" else ""
                    RecognitionNote(localText("Проверяю", "Checking", "Перевіряю") + counter)
                    StudioProgress(Modifier.fillMaxWidth())
                    TextButton(model::reset) { Text(appText(R.string.ui_cancel)) }
                }
                else -> {
                    val problem = (state as? RecognitionState.Failed)?.issue
                    if (mode == RecognitionMode.FILE) {
                        if (selected != null) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                StudioIcon(Glyph.AudioFile, null, Modifier.size(28.dp), scheme.primary)
                                SongTitle(selected.title, Modifier.weight(1f), fontSize = 14.sp)
                                StudioToolButton(::browse, enabled = awaiting == null) {
                                    StudioIcon(Glyph.FolderOpen, appText(R.string.ui_choose_an_audio_file))
                                }
                            }
                        }
                        StudioButton({
                            if (selected != null) model.fromFile(selected) else browse()
                        }, Modifier.fillMaxWidth(), enabled = awaiting == null) {
                            StudioIcon(if (selected == null) Glyph.FolderOpen else Glyph.GraphicEq, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (selected == null) appText(R.string.ui_choose_an_audio_file)
                                else localText("Распознать", "Identify", "Розпізнати"))
                        }
                    } else {
                        val recording = state as? RecognitionState.Recording
                        ListenButton(mode, recording, if (recording == null) ::start else model::reset)
                        if (problem == null) RecognitionNote(when {
                            recording != null && recording.progress > 0 -> localText("Слушаю…", "Listening…", "Слухаю…")
                            mode == RecognitionMode.DEVICE -> localText("Включите музыку в другом приложении",
                                "Play music in another app", "Увімкніть музику в іншому застосунку")
                            recording != null -> localText("Жду музыку…", "Waiting for music…", "Чекаю на музику…")
                            else -> localText("Нажмите, чтобы слушать", "Tap to listen", "Натисніть, щоб слухати")
                        })
                    }
                    if (problem != null) RecognitionNote(problem.hint(mode))
                    if (problem == RecognitionIssue.PERMISSION) {
                        TextButton(onClick = {
                            context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.fromParts("package", context.packageName, null)))
                        }) { Text(localText("Настройки", "Settings", "Налаштування")) }
                    }
                    Text(localText("Поиск через Shazam без отправки аудио", "Shazam lookup without uploading audio",
                        "Пошук через Shazam без надсилання аудіо"), color = scheme.onSurfaceVariant,
                        fontSize = 11.sp, lineHeight = 15.sp, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun RecognitionNote(text: String) {
    Text(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, textAlign = TextAlign.Center,
        fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
}

@Composable
private fun ListenButton(mode: RecognitionMode, recording: RecognitionState.Recording?, onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    val level = animateFloatAsState(recording?.level ?: 0f, label = "mic")
    val progress = animateFloatAsState(recording?.progress ?: 0f, label = "capture")
    Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(color.copy(.09f), r * (.86f + .14f * level.value))
            drawCircle(color.copy(.14f), r * (.75f + .12f * level.value))
            val inner = r * .87f
            drawArc(color, -90f, 360 * progress.value, false,
                topLeft = center - Offset(inner, inner), size = androidx.compose.ui.geometry.Size(2 * inner, 2 * inner),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
        }
        StudioActionButton(onClick = onClick, modifier = Modifier.size(94.dp), playing = recording != null) {
            if (recording != null) StudioIcon(Glyph.Close, appText(R.string.ui_cancel), Modifier.size(33.dp))
            else StudioIcon(if (mode == RecognitionMode.MIC) Glyph.Mic else Glyph.Phone, recognitionTitle(), Modifier.size(39.dp))
        }
    }
}

@Composable
private fun RecognitionResult(song: IdentifiedSong, search: (IdentifiedSong) -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf<String?>(null) }
    fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Audio Studio", text))
        copied = text
    }
    LaunchedEffect(copied) { if (copied != null) { delay(1_500); copied = null } }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(66.dp).clip(MaterialTheme.shapes.medium).background(scheme.primaryContainer),
            contentAlignment = Alignment.Center) {
            StudioIcon(Glyph.MusicNote, null, Modifier.size(30.dp), scheme.onPrimaryContainer)
            if (song.artwork != null) SubcomposeAsyncImage(song.artwork, null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Column(Modifier.weight(1f)) {
            Text(song.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 21.sp)
            Text(song.artist, fontSize = 13.sp, lineHeight = 18.sp, color = scheme.onSurfaceVariant)
        }
        val title = localText("Скопировать название", "Copy title", "Скопіювати назву")
        Box(Modifier.size(48.dp).clip(CircleShape).studioFill(scheme.primaryContainer, scheme.primary.copy(.16f))
            .combinedClickable(role = Role.Button, onClickLabel = title,
                onLongClickLabel = localText("Скопировать с исполнителем", "Copy with artist", "Скопіювати з виконавцем"),
                onClick = { copy(song.title) },
                onLongClick = { copy(if (song.artist.isBlank()) song.title else "${song.artist} - ${song.title}") }
            ), contentAlignment = Alignment.Center) {
            StudioIcon(if (copied == null) Glyph.Copy else Glyph.Check, title, Modifier.size(22.dp),
                if (LocalAppearance.current.liquidGlass) scheme.primary else scheme.onPrimaryContainer)
        }
    }
    StudioButton(onClick = { search(song) }, modifier = Modifier.fillMaxWidth()) {
        StudioIcon(Glyph.Search, null, Modifier.size(21.dp))
        Spacer(Modifier.width(8.dp))
        Text(localText("Найти в музыке", "Search music", "Знайти в музиці"))
    }
}
