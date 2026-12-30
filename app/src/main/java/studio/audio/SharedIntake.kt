package studio.audio

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import kotlinx.coroutines.*

internal fun incomingShare(intent: Intent): SharedContent? {
    val type = intent.type
    return try {
        when (intent.action) {
            Intent.ACTION_VIEW -> sharedDocuments(type ?: "audio/*", listOfNotNull(intent.data?.toString()))
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> {
                if (intent.action == Intent.ACTION_SEND && type?.substringBefore(';') == "text/plain") {
                    return sharedText(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
                }
                val documents = if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                val content = if (documents.isNotEmpty()) documents else buildList<Uri> {
                    intent.clipData?.let { clip ->
                        for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { add(it) }
                    }
                }
                sharedDocuments(type, content.map(Uri::toString))
            }
            else -> null
        }
    } catch (_: RuntimeException) {
        SharedContent.Unsupported
    }
}

@Composable
internal fun SharedIntake(
    item: SharedContent,
    vm: StudioViewModel,
    dismiss: () -> Unit,
    editor: () -> Unit,
    library: () -> Unit,
    search: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    val app = LocalContext.current.applicationContext
    val enabled = !vm.exporting && !vm.restoring && !vm.imports.working
    var pending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun listen(documents: List<String>) {
        if (pending) return
        pending = true
        error = null
        scope.launch {
            try {
                val songs = withContext(Dispatchers.IO) {
                    val files = MusicLibrary(app)
                    documents.map { value ->
                        ensureActive()
                        val file = files.file(Uri.parse(value))
                        file.copy(name = file.name.mediaLabel().ifBlank { appText(R.string.ui_audio_recording) }, shared = true)
                    }
                }
                currentCoroutineContext().ensureActive()
                val request = vm.music.playAll(OPEN_ALBUM, false, songs) ?: error("No audio")
                if (vm.exporting || vm.restoring) return@launch
                editor()
                vm.playTrack(request.copy(cycle = songs.size > 1))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                error = appText(R.string.ui_couldnt_open_this_audio_check_file_access)
            } finally { pending = false }
        }
    }

    if (item is SharedContent.Link) {
        AudioLinkDialog(
            initial = item.url, initialName = item.label, close = dismiss, file = null,
            enabled = enabled,
            open = { url -> editor(); vm.openLink(url) },
            add = { url, title, linked -> library(); vm.imports.addUrl(url, title, linked) }
        )
        return
    }

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(when (item) {
            is SharedContent.Playlist -> appText(R.string.ui_import_m3u)
            is SharedContent.Audio -> if (item.entries.size == 1) appText(R.string.ui_shared_intake_open_audio) else trackCountText(item.entries.size)
            is SharedContent.Query -> appText(R.string.ui_find_music)
            else -> appText(R.string.ui_couldnt_open)
        }) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(when (item) {
                    is SharedContent.Playlist ->
                        appText(R.string.ui_the_playlist_will_contain_direct_https_links)
                    is SharedContent.Query -> "«${item.text}»"
                    is SharedContent.Audio -> {
                        val origin = Uri.parse(item.entries.first()).authority.orEmpty()
                        val effect = if (item.entries.size > 1) appText(R.string.ui_the_selected_tracks_will_open_in_the)
                            else appText(R.string.ui_this_track_will_open_in_the_editor)
                        appText(R.string.ui_you_can_also_add_it_to_your, effect, origin)
                    }
                    else -> appText(R.string.ui_choose_an_audio_file_m3u_playlist_direct)
                }, maxLines = 12, overflow = TextOverflow.Ellipsis)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (pending || vm.restoring) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (vm.exporting) Text(appText(R.string.ui_wait_for_the_export_to_finish), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            when (item) {
                is SharedContent.Audio -> {
                    TextButton(onClick = {
                        library()
                        vm.addFiles(item.entries.map(Uri::parse), shared = true)
                    }, enabled = enabled && !pending) { Text(appText(R.string.ui_add_to_my_music)) }
                    TextButton(onClick = { listen(item.entries) }, enabled = enabled && !pending) {
                        Text(if (item.entries.size == 1) appText(R.string.ui_open_and_play) else appText(R.string.ui_play_all))
                    }
                }
                is SharedContent.Playlist -> TextButton(onClick = {
                    library()
                    vm.imports.importFile(Uri.parse(item.entry))
                }, enabled = enabled) { Text(appText(R.string.ui_import)) }
                is SharedContent.Query -> TextButton(onClick = { search(item.text) }) { Text(appText(R.string.ui_open_search)) }
                else -> TextButton(onClick = dismiss) { Text(appText(R.string.ui_close)) }
            }
        },
        dismissButton = {
            if (item !== SharedContent.Unsupported) TextButton(onClick = dismiss) { Text(appText(R.string.ui_cancel)) }
        }
    )
}
