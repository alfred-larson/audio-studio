package studio.audio

import android.content.Context
import android.net.Uri

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode

import kotlinx.coroutines.*

import java.io.File
import java.io.InputStream
import java.io.OutputStream

import java.nio.ByteBuffer
import java.nio.ByteOrder

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

import kotlin.math.max

data class AudioSource(
    val name: String,
    val original: File,
    val pcm: File,
    val frames: Long,
    val waveform: FloatArray
) {
    fun delete() {
        original.delete()
        pcm.delete()
    }
}

data class ExportResult(
    val frames: Long,
    val bytes: Long,
    val peak: Double?,
    val pieces: Int = 1
)

class AudioFiles(private val context: Context) {
    internal val stemPacks = studio.audio.stems.StemPacks(File(context.noBackupFilesDir, "stem-bank"))

    private val directory = File(context.noBackupFilesDir, "audio-work").apply {
        mkdirs()
    }

    private fun temporary(extension: String): File {
        return File(directory, "${UUID.randomUUID()}.$extension")
    }

    fun clearOldFiles(starting: Boolean = false) {
        val expiration = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        val protected = SessionStore(context).protectedFiles()

        directory.listFiles()?.forEach { file ->
            if (file.isFile &&
                file.name !in protected &&
                (file.lastModified() < expiration || (starting && file.name.startsWith("pre-")))) {
                file.delete()
            }
        }
    }

    private val streams = StreamInput(context)
    internal val covers = CoverImages(context)

    private suspend fun copyStream(
        input: InputStream,
        output: OutputStream
    ): Long {
        val buffer = ByteArray(256 * 1024)
        var bytes = 0L

        while (true) {
            currentCoroutineContext().ensureActive()

            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue

            output.write(buffer, 0, count)
            bytes += count
        }

        output.flush()
        return bytes
    }

    internal suspend fun ffmpeg(arguments: List<String>) {
        currentCoroutineContext().ensureActive()

        val done = CountDownLatch(1)

        val session = FFmpegKit.executeWithArgumentsAsync(
            arguments.toTypedArray()
        ) {
            done.countDown()
        }

        try {
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                currentCoroutineContext().ensureActive()
            }
            currentCoroutineContext().ensureActive()
        } catch (cancelled: CancellationException) {
            FFmpegKit.cancel(session.sessionId)

            withContext(NonCancellable + Dispatchers.IO) {
                done.await()
            }

            throw cancelled
        }

        if (!ReturnCode.isSuccess(session.returnCode)) {
            throw IllegalStateException(
                session.allLogsAsString
                    .takeLast(1000)
                    .ifBlank { appText(R.string.ui_ffmpeg_error) }
            )
        }
    }

    /** Decode a short sample before publishing a completed offline download.
     * A 200 response may still be an HTML login page or a non-audio object. */
    internal suspend fun verifyOffline(file: File) {
        val probe = temporary("sample")
        try {
            ffmpeg(listOf(
                "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                "-protocol_whitelist", "file", *networkFormats.toTypedArray(),
                "-i", file.absolutePath, "-map", "0:a:0", "-vn",
                "-t", "0.08", "-ac", "1", "-ar", "8000", "-f", "s16le", probe.absolutePath
            ))
            check(probe.length() > 0)
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            error(appText(R.string.ui_couldnt_read_this_audio_file))
        } finally {
            probe.delete()
        }
    }

    internal suspend fun decode(
        uri: Uri,
        title: String?,
        progressive: Boolean,
        privateSource: Boolean = false,
        authorization: AudioAuthorization? = null,
        fromNetwork: Boolean = false,
        preparing: Boolean = false,
        publish: suspend (LoadProgress) -> Unit
    ): AudioSource {
        val id = (if (preparing) "pre-" else "") + UUID.randomUUID()
        val original = File(directory, "$id.input")
        val pcm = File(directory, "$id.f32")
        try {
            return withContext(Dispatchers.IO) {
                if (!preparing) clearOldFiles()
                val inputOptions = if (fromNetwork || uri.scheme.equals("https", true)) networkFormats else emptyList()
                val name = streams.read(uri, title, privateSource, authorization) { filename, input, length, pipe ->
                    if (preparing) require(!pipe && length in 1..NextTrackPolicy.MAX_INPUT)
                    StreamingDecoder(filename, original, pcm, length, progressive, inputOptions, preparing, publish)
                        .decode(input, pipe, ::ffmpeg)
                    filename
                }
                currentCoroutineContext().ensureActive()

                val handle = NativeAudio.open(pcm.absolutePath)

                val waveform = try {
                    NativeAudio.waveform(handle, 4096)
                } finally {
                    NativeAudio.close(handle)
                }

                currentCoroutineContext().ensureActive()
                AudioSource(
                    name = name,
                    original = original,
                    pcm = pcm,
                    frames = pcm.length() / 8,
                    waveform = waveform
                )
            }
        } catch (error: Throwable) {
            // Include cancellation while withContext dispatches a finished
            // result to Main. Nobody else has taken ownership at this point.
            withContext(NonCancellable + Dispatchers.IO) {
                original.delete()
                pcm.delete()
            }
            throw error
        }
    }

    private fun codecArguments(options: ExportOptions): List<String> {
        val bitrate = options.bitrate.coerceIn(32, 510)

        val rate = when {
            options.format == ExportFormat.OPUS -> 48000
            options.format == ExportFormat.MP3 -> options.rate.coerceAtMost(48000)
            else -> options.rate
        }

        val bits = options.bits

        return when (options.format) {
            ExportFormat.MP3 -> listOf(
                "-c:a", "libmp3lame",
                "-b:a", "${bitrate.coerceAtMost(320)}k",
                "-ar", "$rate",
                "-write_xing", "1"
            )

            ExportFormat.AAC -> listOf(
                "-c:a", "aac",
                "-b:a", "${bitrate.coerceAtMost(320)}k",
                "-ar", "$rate",
                "-f", "adts"
            )

            ExportFormat.M4A -> listOf(
                "-c:a", "aac",
                "-b:a", "${bitrate.coerceAtMost(320)}k",
                "-ar", "$rate",
                "-movflags", "+faststart"
            )

            ExportFormat.FLAC -> listOf(
                "-c:a", "flac",
                "-compression_level", options.compression.coerceIn(0, 12).toString(),
                "-sample_fmt", if (bits == 16) "s16" else "s32",
                "-bits_per_raw_sample", if (bits == 16) "16" else "24",
                "-ar", "$rate"
            )

            ExportFormat.WAV,
            ExportFormat.AUTO -> listOf(
                "-c:a",
                when (bits) {
                    16 -> "pcm_s16le"
                    24 -> "pcm_s24le"
                    else -> "pcm_f32le"
                },
                "-ar", "$rate",
                "-rf64", "auto"
            )

            ExportFormat.OGG -> listOf(
                "-c:a", "libvorbis",
                "-q:a", options.quality.coerceIn(-1, 10).toString(),
                "-ar", "$rate"
            )

            ExportFormat.OPUS -> listOf(
                "-c:a", "libopus",
                "-b:a", "${bitrate}k",
                "-vbr", "on",
                "-compression_level", "10",
                "-application", "audio",
                "-ar", "48000"
            )

            ExportFormat.ALAC -> listOf(
                "-c:a", "alac",
                "-sample_fmt", if (bits == 16) "s16p" else "s32p",
                "-ar", "$rate"
            )

            ExportFormat.AIFF -> listOf(
                "-c:a", if (bits == 16) "pcm_s16be" else "pcm_s24be",
                "-ar", "$rate"
            )
        }
    }

    private suspend fun publish(file: File, destination: Uri): Long {
        currentCoroutineContext().ensureActive()
        return file.inputStream().use { input ->
            context.writeDocument(destination) { out -> copyStream(input, out) }
        }
    }

    /** Retagging and encoding deliberately share stream selection. Never
     * copy chapters, input comments or the video's non-audio tracks. */
    private suspend fun encode(
        source: AudioSource,
        input: File,
        plan: ExportPlan,
        tags: TrackTags,
        filters: List<String>,
        destination: Uri,
        progress: (Float, String) -> Unit
    ): Long {
        val tagsOnly = plan.method == ExportMethod.TAGS
        val encoded = temporary(plan.format.extension)
        val cover = temporary("jpg")
        try {
            val embed = when {
                !plan.format.canEmbedCover || !tags.includeCover -> false
                tags.coverKey != null -> {
                    covers.write(tags.coverKey, cover)
                    true
                }
                else -> ArtworkReader.exportCover(source.original, cover)
            }
            currentCoroutineContext().ensureActive()
            ffmpeg(buildList {
                addAll(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                    "-protocol_whitelist", "file"))
                if (tagsOnly) addAll(networkFormats)
                else addAll(listOf("-f", "f32le", "-ar", SAMPLE_RATE.toString(), "-ac", "2"))
                addAll(listOf("-i", input.absolutePath))
                if (embed) addAll(listOf("-protocol_whitelist", "file", "-i", cover.absolutePath))
                addAll(listOf("-map", "0:a:0"))
                if (embed) addAll(listOf("-map", "1:v:0", "-c:v", "copy", "-disposition:v", "attached_pic"))
                addAll(listOf("-map_metadata", "-1", "-map_metadata:s", "-1", "-map_chapters", "-1"))
                if (plan.hasTags) addAll(tags.arguments())
                if (tagsOnly) {
                    addAll(listOf("-c:a", "copy"))
                    if (plan.format == ExportFormat.M4A) addAll(listOf("-movflags", "+faststart"))
                } else {
                    addAll(filters)
                    addAll(codecArguments(plan.options))
                }
                add(encoded.absolutePath)
            })
            require(encoded.length() > 0) { appText(R.string.ui_the_encoder_created_an_empty_file) }
            progress(.96f, appText(R.string.ui_saving_file))
            return publish(encoded, destination)
        } finally {
            encoded.delete()
            cover.delete()
        }
    }

    internal suspend fun export(
        source: AudioSource,
        destination: Uri,
        config: EngineConfig,
        plan: ExportPlan,
        tags: TrackTags,
        sections: CueList? = null,
        progress: (Float, String) -> Unit
    ): ExportResult = withContext(Dispatchers.IO) {
        if (sections == null && plan.method != ExportMethod.RENDER) {
            val bytes = if (plan.method == ExportMethod.ORIGINAL) {
                progress(.5f, appText(R.string.ui_copying_original))
                publish(source.original, destination)
            } else {
                progress(.2f, appText(R.string.ui_updating_tags_without_re_encoding))
                require(source.original.length() + OFFLINE_RESERVE < directory.usableSpace) {
                    appText(R.string.ui_not_enough_space_for_a_copy)
                }
                encode(source, source.original, plan, tags, emptyList(), destination, progress)
            }
            progress(1f, appText(R.string.ui_done))
            return@withContext ExportResult(source.frames, bytes, null)
        }

        val settings = plan.options
        val expectedFrames = config.outputFrames

        val required = expectedFrames * 8L

        require(required + 128L * 1024L * 1024L < directory.usableSpace) {
            appText(R.string.ui_not_enough_space_to_render)
        }

        val rendered = temporary("f32")

        var handle = 0L

        try {
            handle = NativeAudio.open(source.pcm.absolutePath)

            config.copy(loop = false).applyTo(handle, immediate = true)
            NativeAudio.seek(handle, config.start)

            val blockFrames = 16384
            val buffer = ByteBuffer
                .allocateDirect(blockFrames * 8)
                .order(ByteOrder.nativeOrder())

            var framesWritten = 0L
            var peak = 0.0
            var lastProgress = -1

            rendered.outputStream().channel.use { channel ->
                while (true) {
                    currentCoroutineContext().ensureActive()

                    buffer.clear()
                    val frames = NativeAudio.process(handle, buffer, blockFrames)

                    if (frames <= 0) break

                    buffer.position(0)
                    buffer.limit(frames * 8)

                    while (buffer.hasRemaining()) channel.write(buffer)

                    framesWritten += frames
                    peak = max(peak, NativeAudio.peak(handle))

                    val percent = (
                        framesWritten * 100 /
                            expectedFrames.coerceAtLeast(1)
                        ).toInt().coerceIn(0, 100)

                    if (percent != lastProgress) {
                        lastProgress = percent
                        progress(
                            percent / 100f * 0.8f,
                            appText(R.string.ui_processing, percent)
                        )
                    }
                }
            }

            NativeAudio.close(handle)
            handle = 0L

            currentCoroutineContext().ensureActive()

            if (sections != null) {
                val parts = wavePieces(sections.retained(config.cutAt, config.cutFrames),
                    config.start, config.end, config.params, framesWritten)
                require(parts.size > 1) { appText(R.string.ui_audio_files_add_a_marker_inside_the_selection_to) }
                require(parts.all { it.fitsRiff }) { appText(R.string.ui_audio_files_add_more_markers_to_split_clips_larger) }
                val bytes = rendered.inputStream().use { input ->
                    context.writeDocument(destination) { output ->
                        writeWaveArchive(input, output, parts) { fraction, index ->
                            progress(.8f + fraction * .2f, appText(R.string.ui_saving_wav_of, index, parts.size))
                        }
                    }
                }
                return@withContext ExportResult(framesWritten, bytes, peak, parts.size)
            }

            val floatOutput = settings.format == ExportFormat.WAV && settings.bits == 32

            val transparentGain = when {
                floatOutput -> 1.0
                settings.renderPolicy != RenderPolicy.TRANSPARENT -> 1.0
                peak <= 1.0 -> 1.0
                else -> {
                    val headroomDb = when (settings.format) {
                        ExportFormat.MP3,
                        ExportFormat.AAC,
                        ExportFormat.M4A,
                        ExportFormat.OPUS,
                        ExportFormat.OGG -> -1.0
                        else -> -0.1
                    }

                    Math.pow(10.0, headroomDb / 20.0) / peak
                }
            }

            val outputFilters = buildList<String> {
                if (transparentGain < 1.0) {
                    add("-af")
                    add(
                        "volume=" + String.format(java.util.Locale.US, "%.12f", transparentGain) +
                            ":precision=double"
                    )
                }
            }

            progress(0.83f, appText(R.string.ui_encoding, settings.format.title))

            val bytes = encode(source, rendered, plan, tags, outputFilters, destination, progress)
            progress(1f, appText(R.string.ui_done))

            ExportResult(framesWritten, bytes, peak)
        } finally {
            if (handle != 0L) NativeAudio.close(handle)
            rendered.delete()
        }
    }
}
