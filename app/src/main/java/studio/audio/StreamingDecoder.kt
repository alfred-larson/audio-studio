package studio.audio

import android.os.ParcelFileDescriptor
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.io.InputStream

// Limit untrusted network input to single-file audio containers. FFmpeg never gets the URL.
internal val networkFormats = listOf(
    "-format_whitelist",
    "mp3,flac,wav,ogg,aac,mov,mp4,m4a,3gp,3g2,mj2,matroska,webm,asf,amr,aiff,ape,wv,ac3,eac3"
)

internal data class LoadProgress(val stage: String, val fraction: Float?, val prefix: AudioSource? = null)

/**
 * The editor maps an append-only PCM file. Once a sample has been exposed to
 * playback we must never truncate or rewrite it, including on decode failure.
 */
internal class StreamingDecoder(
    private val name: String,
    private val original: File,
    private val pcm: File,
    private val expected: Long,
    private val progressive: Boolean,
    private val inputOptions: List<String>,
    private val preparing: Boolean,
    private val publish: suspend (LoadProgress) -> Unit
) {
    private val space = (original.parentFile!!.usableSpace - 128L * 1024 * 1024).coerceAtLeast(0)
    private val limit = minOf(
        if (preparing) NextTrackPolicy.MAX_PCM + 8L else 4L * 1024 * 1024 * 1024,
        space - expected.coerceAtLeast(0)
    )
    @Volatile private var received = 0L
    @Volatile private var published = false

    private fun arguments(source: String, pipe: Boolean, samples: Long? = null, aacFrames: Long? = null) = buildList {
        addAll(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y"))
        addAll(inputOptions)
        if (pipe) addAll(listOf("-probesize", "65536", "-analyzeduration", "150000"))
        addAll(listOf(
            "-protocol_whitelist", if (pipe) "pipe" else "file",
            "-i", source, "-map", "0:a:0", "-vn", "-sn", "-dn"
        ))
        // The bundled AAC decoder can return padding at the end of the last
        // complete packet. Limit output before any frame is exposed to mmap.
        val end = if (pipe) aacFrames else Mp4Audio.endFrame(original)
        if (samples != null) addAll(listOf("-af", "atrim=end_sample=$samples"))
        else if (end != null) addAll(listOf("-af", "aresample=$SAMPLE_RATE,atrim=end_sample=$end"))
        addAll(listOf(
            "-ac", "2", "-ar", SAMPLE_RATE.toString(), "-c:a", "pcm_f32le",
            "-f", "f32le", "-flush_packets", "1", "-fs", limit.toString(), pcm.absolutePath
        ))
    }

    private suspend fun copy(
        input: InputStream, pipe: ParcelFileDescriptor.AutoCloseOutputStream?, view: Mp4Stream? = null
    ) {
        val buffer = ByteArray(if (pipe == null) 256 * 1024 else 32 * 1024)
        var forwarding = pipe != null
        original.outputStream().use { out ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                require(received + count + pcm.length() < space) { appText(R.string.ui_not_enough_free_space) }
                if (preparing) require(received + count <= expected)
                val offset = received
                view?.verify(offset, buffer, count)
                out.write(buffer, 0, count)
                received += count
                if (forwarding) {
                    try {
                        if (view == null) pipe!!.write(buffer, 0, count)
                        else view.write(pipe!!, offset, buffer, count)
                    } catch (_: IOException) {
                        // Some containers need a seekable input. Keep the original for a local retry.
                        forwarding = false
                    }
                }
            }
        }
        require(received > 0) { appText(R.string.ui_empty_audio_file) }
        require(expected <= 0 || received == expected) { appText(R.string.ui_incomplete_download) }
    }

    private suspend fun pipe(input: InputStream): Boolean {
        val buffered = input.buffered(32 * 1024)
        val samples = mp3Samples(buffered, expected)
        val view = if (input is AudioTransfer && samples == null)
            Mp4Stream.probe(buffered, expected, input::readIndex) else null
        val aacFrames = view?.endFrame ?: if (samples == null) Mp4Audio.endFrame(buffered, expected) else null
        val (read, write) = ParcelFileDescriptor.createPipe()
        val done = CompletableDeferred<Boolean>()
        read.use {
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { writer ->
                val session = FFmpegKit.executeWithArgumentsAsync(
                    arguments("pipe:${read.fd}", true, samples, aacFrames).toTypedArray()
                ) { session ->
                    // If the demuxer exits early this also unblocks a pending write.
                    runCatching { read.close() }
                    done.complete(ReturnCode.isSuccess(session.returnCode))
                }
                try {
                    copy(buffered, writer, view)
                    writer.close()
                    return done.await()
                } finally {
                    if (!done.isCompleted) {
                        runCatching { writer.close() }
                        FFmpegKit.cancel(session.sessionId)
                        withContext(NonCancellable) { done.await() }
                    }
                }
            }
        }
    }

    private suspend fun monitor() {
        val waveform = StreamWaveform()
        var lastFrames = 0L
        var lastBytes = -1L
        val context = currentCoroutineContext()
        while (true) {
            delay(if (published) 175L else 45L)
            val frames = pcm.length() / 8
            val bytes = received
            require(frames * 8 < limit && bytes + frames * 8 < space) { appText(R.string.ui_audio_file_too_large) }
            val source = if (progressive && frames >= SAMPLE_RATE * 3 / 5 && frames > lastFrames) {
                val wave = waveform.read(pcm, frames) { context.ensureActive() }
                lastFrames = frames
                published = true
                AudioSource(name, original, pcm, frames, wave)
            } else null
            if (source != null || lastBytes != bytes) {
                val fraction = if (expected > 0) (bytes.toFloat() / expected).coerceIn(0f, 1f) else null
                val stage = when {
                    published -> appText(R.string.ui_stream)
                    fraction == 1f -> appText(R.string.ui_preparing_audio)
                    else -> appText(R.string.ui_downloading_audio)
                }
                publish(LoadProgress(stage, fraction, source))
                lastBytes = bytes
            }
        }
    }

    suspend fun decode(input: InputStream, usePipe: Boolean, runLocal: suspend (List<String>) -> Unit) =
        coroutineScope {
            require(limit > 1024 * 1024) { appText(R.string.ui_not_enough_free_space) }
            val monitor = if (preparing) null else launch { monitor() }
            val decoded = try {
                if (progressive && usePipe) pipe(input)
                else {
                    copy(input, null)
                    runLocal(arguments(original.absolutePath, false))
                    true
                }
            } finally {
                monitor?.cancelAndJoin()
            }
            if (!decoded || pcm.length() == 0L) {
                // In particular, M4A with its index at the end needs random access.
                check(!published) { appText(R.string.ui_couldnt_finish_reading_the_audio) }
                publish(LoadProgress(appText(R.string.ui_preparing_audio), 1f))
                runLocal(arguments(original.absolutePath, false))
            }
            require(pcm.length() > 0 && pcm.length() % 8 == 0L) { appText(R.string.ui_invalid_pcm) }
            require(pcm.length() < limit && received + pcm.length() < space) { appText(R.string.ui_audio_file_too_large) }
        }
}
