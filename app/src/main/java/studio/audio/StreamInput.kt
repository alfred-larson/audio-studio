package studio.audio

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

internal class StreamInput(private val context: Context) {
    private val http by lazy {
        OkHttpClient.Builder()
            .followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val direct by lazy { http.newBuilder().followRedirects(false).build() }

    private suspend fun <T> interruptible(cancel: () -> Unit, action: suspend () -> T): T = coroutineScope {
        val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                runCatching { cancel() }
            }
        }
        try {
            action()
        } finally {
            watcher.cancel()
        }
    }

    suspend fun <T> read(
        uri: Uri,
        title: String?,
        privateSource: Boolean = false,
        authorization: AudioAuthorization? = null,
        consume: suspend (name: String, input: InputStream, bytes: Long, pipe: Boolean) -> T
    ): T {
        if (uri.scheme.equals("https", ignoreCase = true)) {
            val url = requireNotNull(audioLink(uri.toString())) { appText(R.string.ui_enter_a_direct_https_link_to_an) }
            return try {
                val connection = if (privateSource || authorization != null)
                    AudioTransfer(direct, "AudioStudio/${BuildConfig.VERSION_NAME}", authorization)
                    else AudioTransfer(http)
                connection.use { transfer ->
                    interruptible(transfer::cancel) {
                        val name = transfer.open(url, title)
                        consume(name, transfer, transfer.length, true)
                    }
                }
            } catch (_: SocketTimeoutException) {
                error(appText(R.string.ui_stream_input_the_server_took_too_long_to_respond))
            } catch (_: IOException) {
                currentCoroutineContext().ensureActive()
                error(appText(R.string.ui_couldnt_load_audio_check_your_connection_and))
            }
        }

        require(uri.scheme == "content" || uri.scheme == "file") { appText(R.string.ui_choose_an_audio_file) }
        val signal = CancellationSignal()
        val resolver = context.contentResolver
        return interruptible(signal::cancel) {
            val name = title ?: resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null, signal)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Audio"
            val file = resolver.openAssetFileDescriptor(uri, "r", signal) ?: error(appText(R.string.ui_couldnt_open_file))
            file.use {
                val length = it.length
                // A cloud document may have a known size and still fetch bytes on demand.
                val isPipe = it.parcelFileDescriptor.statSize < 0 || (uri.scheme == "content" &&
                    uri.authority !in setOf("media", "com.android.providers.media.documents",
                        "com.android.externalstorage.documents", "com.android.providers.downloads.documents"))
                it.createInputStream().use { input ->
                    interruptible(input::close) { consume(name, input, length, isPipe) }
                }
            }
        }
    }
}
