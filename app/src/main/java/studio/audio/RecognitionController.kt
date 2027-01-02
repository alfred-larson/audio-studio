package studio.audio

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import studio.audio.recognition.*

internal enum class RecognitionMode { MIC, DEVICE, FILE }

internal sealed interface RecognitionState {
    data object Ready : RecognitionState
    data class Recording(val progress: Float = 0f, val level: Float = 0f) : RecognitionState
    data class Checking(val index: Int, val total: Int) : RecognitionState
    data class Found(val matches: SongMatches) : RecognitionState
    data class Failed(val issue: RecognitionIssue) : RecognitionState
}

/** A single, explicitly started session, retained across rotations. */
internal class RecognitionController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val files: AudioFiles,
    private val library: MusicLibrary
) {
    var visible by mutableStateOf(false)
        private set
    var mode by mutableStateOf(RecognitionMode.MIC)
        private set
    var state by mutableStateOf<RecognitionState>(RecognitionState.Ready)
        private set
    var selected by mutableStateOf<RecognitionFile?>(null)
        private set
    private var work: Job? = null
    private var generation = 0L
    private var pendingProjection: CompletableDeferred<Unit>? = null

    fun open(file: RecognitionFile? = null) {
        reset()
        selected = file
        mode = if (file == null) RecognitionMode.MIC else RecognitionMode.FILE
        visible = true
    }

    fun choose(next: RecognitionMode) {
        if (next == mode) return
        reset()
        mode = next
    }

    fun reset() {
        generation++
        work?.cancel()
        work = null
        state = RecognitionState.Ready
    }

    fun close() {
        reset()
        visible = false
        selected = null
    }

    fun hideMicrophone() {
        if (mode == RecognitionMode.MIC && state is RecognitionState.Recording) reset()
    }

    fun denied(issue: RecognitionIssue) {
        reset()
        state = RecognitionState.Failed(issue)
    }

    fun fromDocument(uri: Uri) = startFile {
        val name = try {
            library.file(uri).name
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            localText("Выбранный файл", "Selected file", "Вибраний файл")
        }
        RecognitionFile.Document(uri, name)
    }

    fun fromFile(file: RecognitionFile) = startFile { file }

    private fun startFile(resolve: suspend () -> RecognitionFile) {
        if (!visible || mode != RecognitionMode.FILE) return
        start(RecognitionIssue.FILE) { session ->
            state = RecognitionState.Checking(0, 0)
            val file = resolve()
            currentCoroutineContext().ensureActive()
            selected = file
            val windows = withContext(Dispatchers.IO) { sampleWindows(file.duration(app)) }
            recognize(session, windows) { window ->
                withContext(Dispatchers.IO) { file.read(app, files, window) }
            }
        }
    }

    fun listen(grant: Intent? = null) {
        val requested = if (grant == null) RecognitionMode.MIC else RecognitionMode.DEVICE
        if (!visible || mode != requested) return
        start(RecognitionIssue.INPUT) { session ->
            state = RecognitionState.Recording()
            val pcm = when {
                grant == null -> record(session, null)
                Build.VERSION.SDK_INT >= 29 -> device(session, grant)
                else -> throw RecognitionError(RecognitionIssue.PROJECTION)
            }
            recognize(session, listOf(SampleWindow(0L, pcm.size / 16))) { pcm }
        }
    }

    private fun start(fallback: RecognitionIssue, operation: suspend (Long) -> Unit) {
        reset()
        val session = generation
        work = scope.launch {
            try {
                operation(session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == session) {
                    state = RecognitionState.Failed((e as? RecognitionError)?.issue ?: fallback)
                }
            }
        }
    }

    private suspend fun recognize(
        session: Long, windows: List<SampleWindow>, samples: suspend (SampleWindow) -> ShortArray
    ) {
        val result = matchWindows(windows, signature = { index, window ->
            state = RecognitionState.Checking(index + 1, windows.size)
            val pcm = samples(window)
            withContext(Dispatchers.Default) {
                if (pcm.size < SoundSignature.RATE) null else {
                    val peaks = checkNotNull(NativeAudio.musicPeaks(pcm))
                    SoundSignature.encode(peaks, pcm.size)
                }
            }
        })
        if (generation == session) state = RecognitionState.Found(result)
    }

    private suspend fun record(session: Long, projection: MediaProjection?): ShortArray =
        withContext(Dispatchers.IO) {
            SongCapture.read(projection) { fraction, volume ->
                withContext(Dispatchers.Main.immediate) {
                    if (generation == session) state = RecognitionState.Recording(fraction, volume)
                }
            }
        }

    // Android requires the mediaProjection service to be in the foreground before
    // getMediaProjection(). Its single-use grant never leaves the calling coroutine.
    @RequiresApi(29)
    private suspend fun device(session: Long, grant: Intent): ShortArray {
        val gate = CompletableDeferred<Unit>()
        pendingProjection = gate
        try {
            val intent = Intent(app, RecognitionService::class.java).putExtra("session", session)
            if (app.startForegroundService(intent) == null || withTimeoutOrNull(6_000) { gate.await() } == null)
                throw RecognitionError(RecognitionIssue.PROJECTION)
            val projection = app.getSystemService(MediaProjectionManager::class.java)
                ?.getMediaProjection(Activity.RESULT_OK, grant) ?: throw RecognitionError(RecognitionIssue.PROJECTION)
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    if (generation == session && state is RecognitionState.Recording)
                        denied(RecognitionIssue.PROJECTION)
                }
            }
            try {
                projection.registerCallback(callback, Handler(Looper.getMainLooper()))
                return record(session, projection)
            } finally {
                projection.unregisterCallback(callback)
                projection.stop()
            }
        } finally {
            if (pendingProjection === gate) {
                pendingProjection = null
                app.stopService(Intent(app, RecognitionService::class.java))
            }
        }
    }

    fun serviceReady(session: Long): Boolean =
        generation == session && pendingProjection?.complete(Unit) == true

    fun stopDevice(session: Long, failed: Boolean = false) {
        if (generation == session && pendingProjection != null) {
            if (failed) denied(RecognitionIssue.PROJECTION) else reset()
        }
    }
}
