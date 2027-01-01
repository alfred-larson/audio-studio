package studio.audio

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal enum class CaptionFormat(private val caption: StudioLabel, val suffix: String) {
    LRC(StudioLabel("Таймкоды LRC", "LRC timestamps", "Часові мітки LRC"), ".lrc"), SRT(StudioLabel("Субтитры SRT", "SRT subtitles", "Субтитри SRT"), ".srt"), TXT(StudioLabel("Только текст TXT", "Plain text (TXT)", "Лише текст (TXT)"), ".txt");

    val label: String get() = caption.text
}

/** Snapshot before opening the document picker. The next song can start
 * while it is open. Never write the new song into the user's chosen file. */
internal class CaptionFiles(private val context: Context, private val scope: CoroutineScope) {
    class Document(val name: String, val contents: String) { var launched = false }
    var pending by mutableStateOf<Document?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    private fun tell(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    fun begin(vm: StudioViewModel, format: CaptionFormat, text: TimedText, correction: Int) {
        if (busy || vm.source == null || vm.streaming || vm.busy) return
        val base = vm.exportPlan().filename.substringBeforeLast('.')
        val edit = vm.currentConfig()
        val params = edit.params.copyOf()
        busy = true
        scope.launch {
            try {
                val content = withContext(Dispatchers.Default) {
                    if (format == CaptionFormat.TXT) text.lines.joinToString("\n") { it.text }.trim()
                    else {
                        val timed = text.rendered(edit.start, edit.end, params, correction, edit.cutAt, edit.cutFrames)
                        if (format == CaptionFormat.LRC) timed.toLrc() else timed.toSrt()
                    }
                }
                if (content.isEmpty()) tell(appText(R.string.ui_no_timed_lines_in_the_selection))
                else pending = Document(base + format.suffix, content)
            } catch (_: Exception) {
                ensureActive()
                tell(appText(R.string.ui_couldnt_prepare_the_lyrics))
            } finally {
                if (pending == null) busy = false
            }
        }
    }

    fun save(uri: Uri?) {
        val document = pending ?: return
        pending = null
        scope.launch {
            try {
                if (uri == null) return@launch
                withContext(Dispatchers.IO) {
                    context.writeDocument(uri) { it.write(document.contents.toByteArray()) }
                }
                tell(appText(R.string.ui_lyrics_saved))
            } catch (_: Exception) {
                ensureActive()
                tell(appText(R.string.ui_couldnt_save_lyrics))
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun CaptionDestination(vm: StudioViewModel) {
    val files = vm.captions
    val writer = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"), files::save
    )
    val file = files.pending ?: return
    LaunchedEffect(file) {
        if (!file.launched) {
            file.launched = true
            vm.pickDocument({ files.save(null) }) { writer.launch(file.name) }
        }
    }
}

@Composable
internal fun CaptionExportButton(vm: StudioViewModel, text: TimedText, correction: Int) {
    if (text.lines.isEmpty()) return
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }, enabled = !vm.captions.busy && !vm.busy) {
            StudioIcon(Glyph.Download, appText(R.string.ui_save_lyrics))
        }
        StudioMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (text.synced) {
                val reversed = !vm.bypass && vm.params[Param.REVERSE] > .5
                Text(
                    if (reversed) appText(R.string.ui_matches_the_trim_and_speed_settings_reversed)
                    else appText(R.string.ui_timestamps_match_the_exported_audio_including_trim),
                    Modifier.widthIn(max = 244.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for (f in CaptionFormat.entries) {
                if (!text.synced && f != CaptionFormat.TXT) continue
                DropdownMenuItem(text = { Text(f.label) }, onClick = {
                    menu = false
                    vm.captions.begin(vm, f, text, correction)
                })
            }
        }
    }
}
