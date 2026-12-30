package studio.audio

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.FilterOutputStream
import java.io.OutputStream

/** Only for destinations returned by the system's Create Document picker.
 * Keep the descriptor open through the writer's last integrity check, even
 * when ZipOutputStream closes its stream. Tell pipe providers about failures. */
internal suspend fun <T> Context.writeDocument(uri: Uri, writer: suspend (OutputStream) -> T): T {
    val authority = uri.authority.orEmpty()
    require(uri.scheme == "content" && authority.isNotBlank() &&
        authority != packageName && !authority.startsWith("$packageName."))
    currentCoroutineContext().ensureActive()
    val asset = contentResolver.openAssetFileDescriptor(uri, "wt") ?: error(appText(R.string.ui_couldnt_create_the_file))
    return asset.use { descriptor ->
        descriptor.createOutputStream().use { output ->
            val stream = object : FilterOutputStream(output) {
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun close() = flush()
            }
            try {
                val result = writer(stream)
                currentCoroutineContext().ensureActive()
                stream.flush()
                result
            } catch (failure: Throwable) {
                runCatching { descriptor.parcelFileDescriptor.closeWithError("Write interrupted") }
                throw failure
            }
        }
    }
}
