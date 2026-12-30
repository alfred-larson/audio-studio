package studio.audio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.FileNotFoundException

internal sealed interface RemovalStep {
    class Confirm(val file: DeviceTrackFile) : RemovalStep {
        val answer = CompletableDeferred<Boolean>()
    }
    class Picker(val original: Uri) : RemovalStep {
        val answer = CompletableDeferred<Uri?>()
        var launched = false
    }
    class System(val intent: IntentSender) : RemovalStep {
        val answer = CompletableDeferred<Boolean>()
        var launched = false
    }
    class Error(val message: String) : RemovalStep
    data object Working : RemovalStep
}

/** Owned by the app, not by the lazy row. A rotation or dismissing the
 * library while Android is handling consent cannot restart a deletion. */
internal class TrackFileRemoval(
    app: Context, private val scope: CoroutineScope, private val shelf: LibraryShelf,
    private val deleted: (Set<String>) -> Unit
) {
    private val files = DeviceTrackFiles(app)
    var step by mutableStateOf<RemovalStep?>(null)
        private set

    fun dismissError() {
        if (step is RemovalStep.Error) step = null
    }

    private suspend fun confirmed(file: DeviceTrackFile): Boolean {
        val question = RemovalStep.Confirm(file)
        step = question
        val ok = question.answer.await()
        step = RemovalStep.Working
        return ok
    }

    private suspend fun choose(original: DeviceTrackFile): DeviceTrackFile? {
        if (!confirmed(original)) return null
        val picker = RemovalStep.Picker(original.uri)
        step = picker
        val selected = picker.answer.await() ?: return null
        step = RemovalStep.Working
        val file = withContext(Dispatchers.IO) { files.inspect(selected) }
        if (!original.sameFile(file)) {
            step = RemovalStep.Error(appText(R.string.ui_you_selected_a_different_file_both_files))
            return null
        }
        if (file.needsPicker) {
            step = RemovalStep.Error(appText(R.string.ui_android_opened_this_file_as_read_only))
            return null
        }
        return file
    }

    fun start(track: LibraryTrack) {
        if (step != null || track.uri !in shelf.book.byId) return
        step = RemovalStep.Working
        scope.launch {
            try {
                val original = withContext(Dispatchers.IO) { files.inspect(Uri.parse(track.uri)) }
                val target = if (original.needsPicker) choose(original) ?: return@launch else original
                if (!confirmed(target) || track.uri !in shelf.book.byId) return@launch
                val book = shelf.book
                val uris = withContext(Dispatchers.Default) {
                    book.fileReferences(original.identities + target.identities) + track.uri
                }
                val sender = withContext(Dispatchers.IO) {
                    if (original.uri != target.uri) check(original.sameFile(files.inspect(original.uri)))
                    files.delete(target)
                }
                if (sender != null) {
                    val system = RemovalStep.System(sender)
                    step = system
                    if (!system.answer.await()) return@launch
                    step = RemovalStep.Working
                    withContext(Dispatchers.IO) { files.approved(target) }
                }
                shelf.fileDeleted(uris)
                deleted(uris)
            } catch (failure: Exception) {
                ensureActive()
                step = RemovalStep.Error(when (failure) {
                    is FileNotFoundException -> appText(R.string.ui_file_not_found_it_may_have_been)
                    is SecurityException -> appText(R.string.ui_android_didnt_allow_deletion_check_access_in)
                    else -> appText(R.string.ui_check_the_file_location_and_whether_you)
                })
            } finally {
                if (step !is RemovalStep.Error) step = null
            }
        }
    }
}

@Composable
internal fun TrackFileRemovalDialog(vm: StudioViewModel) {
    val owner = vm.fileRemoval
    // Keep launchers registered even while the parent list is off-screen.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        (owner.step as? RemovalStep.Picker)?.answer?.complete(
            result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK })
    }
    val system = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val answer = (owner.step as? RemovalStep.System)?.answer
        if (result.data?.hasExtra(ActivityResultContracts.StartIntentSenderForResult.EXTRA_SEND_INTENT_EXCEPTION) == true)
            answer?.completeExceptionally(IntentSender.SendIntentException())
        else answer?.complete(result.resultCode == Activity.RESULT_OK)
    }
    when (val step = owner.step) {
        null -> Unit
        is RemovalStep.Picker -> LaunchedEffect(step) {
            if (!step.launched) {
                step.launched = true
                try {
                    picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                        putExtra(DocumentsContract.EXTRA_INITIAL_URI, step.original)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    })
                } catch (failure: Exception) { step.answer.completeExceptionally(failure) }
            }
        }
        is RemovalStep.System -> LaunchedEffect(step) {
            if (!step.launched) {
                step.launched = true
                try { system.launch(IntentSenderRequest.Builder(step.intent).build()) }
                catch (failure: Exception) { step.answer.completeExceptionally(failure) }
            }
        }
        is RemovalStep.Error -> AlertDialog(
            onDismissRequest = owner::dismissError,
            title = { Text(appText(R.string.ui_couldnt_delete_the_file)) },
            text = { Text(step.message + appText(R.string.ui_the_track_is_still_in_your_library), Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton(onClick = owner::dismissError) { Text(appText(R.string.ui_got_it)) } }
        )
        RemovalStep.Working -> {
            var show by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { delay(400); show = true }
            if (show) AlertDialog(
                onDismissRequest = {},
                text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
                confirmButton = {}
            )
        }
        is RemovalStep.Confirm -> {
            val file = step.file
            val grant = file.needsPicker
            val current = vm.currentTrackUri?.let { TrackFileId.read(it) } in file.identities
            val scheme = MaterialTheme.colorScheme
            val tint = if (grant) scheme.primary else scheme.error
            fun cancel() { step.answer.complete(false) }
            AlertDialog(
                onDismissRequest = ::cancel,
                title = { Text(if (grant) appText(R.string.ui_allow_access) else appText(R.string.ui_delete_from_this_device)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(file.name.visibleFileName(), style = MaterialTheme.typography.titleMedium)
                        Text(listOf(file.folder.visibleFileName(), Formatter.formatShortFileSize(LocalContext.current, file.stamp.bytes))
                            .filter(String::isNotBlank).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        if (grant) Text(appText(R.string.ui_select_the_same_file_in_the_system))
                        else {
                            Text(appText(R.string.ui_this_permanently_deletes_the_file_and_removes))
                            if (current) Text(appText(R.string.ui_playback_will_stop_the_working_copy_will))
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { step.answer.complete(true) }, enabled = !vm.busy && !vm.streaming && !vm.scanning,
                        colors = ButtonDefaults.textButtonColors(contentColor = tint)) {
                        Text(if (grant) appText(R.string.ui_choose_file) else appText(R.string.ui_delete))
                    }
                },
                dismissButton = { TextButton(onClick = ::cancel) { Text(appText(R.string.ui_cancel)) } }
            )
        }
    }
}

private fun String.visibleFileName() = filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }
