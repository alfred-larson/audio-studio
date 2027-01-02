package studio.audio

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFprobeKit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import studio.audio.recognition.RecognitionError
import studio.audio.recognition.RecognitionIssue
import studio.audio.recognition.SampleWindow
import studio.audio.recognition.SoundSignature
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Read only the original PCM or the selected local document. The open project,
 * playhead, effects and the user's library are independent of this selection. */
internal sealed class RecognitionFile(val title: String) {
    abstract fun duration(context: Context): Long
    protected abstract fun input(context: Context): List<String>

    class Editor(audio: AudioSource, title: String?) :
        RecognitionFile(title?.takeIf { it.isNotBlank() } ?: audio.name.withoutAudioExtension()) {
        private val pcm = audio.pcm
        private val frames = audio.frames
        override fun duration(context: Context) = frames / 48L
        override fun input(context: Context) =
            listOf("-f", "f32le", "-ar", "48000", "-ac", "2", "-i", pcm.absolutePath)
    }

    class Document(private val uri: Uri, name: String) : RecognitionFile(name.withoutAudioExtension()) {
        init { require(uri.scheme == ContentResolver.SCHEME_CONTENT) }

        override fun input(context: Context) = networkFormats +
            listOf("-i", FFmpegKitConfig.getSafParameterForRead(context, uri))

        override fun duration(context: Context): Long {
            val reader = MediaMetadataRetriever()
            val duration = try {
                reader.setDataSource(context, uri)
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } catch (_: RuntimeException) { null } finally { runCatching { reader.release() } }
            if (duration != null && duration > 0) return duration
            val probe = FFprobeKit.executeWithArguments((listOf(
                "-v", "error", "-protocol_whitelist", "saf,file",
                "-show_entries", "format=duration", "-of", "default=nw=1:nk=1"
            ) + input(context)).toTypedArray())
            val seconds = checkNotNull(probe.output?.trim()?.toDoubleOrNull())
            check(seconds.isFinite() && seconds > 0)
            return (seconds * 1000).toLong()
        }
    }

    suspend fun read(context: Context, files: AudioFiles, window: SampleWindow): ShortArray {
        val tmp = File.createTempFile("identify-", ".raw", context.cacheDir)
        try {
            fun seconds(ms: Long) = String.format(Locale.ROOT, "%.3f", ms / 1000.0)
            files.ffmpeg(listOf("-hide_banner", "-v", "error", "-nostdin", "-y",
                "-protocol_whitelist", "file,saf", "-ss", seconds(window.startMs)) +
                input(context) + listOf("-t", seconds(window.lengthMs.toLong()), "-map", "0:a:0",
                    "-vn", "-sn", "-dn", "-ac", "1", "-ar", SoundSignature.RATE.toString(),
                    "-f", "s16le", tmp.absolutePath))
            currentCoroutineContext().ensureActive()
            check(tmp.length() in 1..(SoundSignature.MAX_SAMPLES * 2L))
            val buffer = ByteBuffer.wrap(tmp.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            return ShortArray(buffer.remaining()).also { buffer.get(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            throw RecognitionError(RecognitionIssue.FILE)
        } finally {
            tmp.delete()
        }
    }
}
