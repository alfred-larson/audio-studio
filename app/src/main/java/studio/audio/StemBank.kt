package studio.audio

import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import studio.audio.stems.*
import java.io.File
import java.io.IOException

internal fun SavedSession.stemKeys() = listOfNotNull(stems?.key, notes.alternate?.stems?.key).toSet()

internal data class PreparedStems(
    val key: String,
    val waves: List<FloatArray>,
    val cached: Boolean
)

/** Only UPLOAD can submit a recording. Resuming an existing job can only
 * read its status and results. OPEN and all editing are offline. */
internal class StemBank(private val files: AudioFiles, private val offline: () -> Boolean = { false }) {
    val packs get() = files.stemPacks
    private val transfer by lazy { StemTransfer(StemSpace(), packs, offline) }
    private val decodeLock = Mutex()

    suspend fun inspect(audio: AudioSource, skipCache: Boolean): SplitAction = withContext(Dispatchers.IO) {
        if (!packs.root.isDirectory) return@withContext SplitAction.UPLOAD
        val source = audio.original.sha256()
        when {
            !skipCache && packs.find(source) != null -> SplitAction.OPEN
            packs.pendingJob(source) != null -> SplitAction.RESUME
            else -> SplitAction.UPLOAD
        }
    }

    private fun space(bytes: Long) {
        if (packs.root.usableSpace < bytes + OFFLINE_RESERVE) throw StemSpaceLow()
    }

    // Preserve MP3 audio packets where possible. Strip filenames, tags, covers
    // and chapters. Other input types use only the unedited stereo PCM stream.
    private suspend fun uploadCopy(audio: AudioSource, dir: File): File {
        val probe = FFprobeKit.executeWithArguments(arrayOf(
            "-hide_banner", "-v", "error", "-protocol_whitelist", "file", *networkFormats.toTypedArray(),
            "-select_streams", "a:0", "-show_entries", "stream=codec_name,channels,sample_rate",
            "-of", "json", "-i", audio.original.path
        ))
        currentCoroutineContext().ensureActive()
        val stream = if (ReturnCode.isSuccess(probe.returnCode))
            runCatching { JSONObject(probe.output).getJSONArray("streams").getJSONObject(0) }.getOrNull() else null
        val copy = stream?.optString("codec_name") == "mp3" && stream.optInt("sample_rate") == 44100 &&
            stream.optInt("channels") == 2
        val output = File(dir, if (copy) "track.mp3" else "track.flac")
        val args = buildList {
            addAll(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-protocol_whitelist", "file"))
            if (copy) addAll(networkFormats + listOf("-i", audio.original.path))
            else addAll(listOf("-f", "f32le", "-ar", "48000", "-ac", "2", "-i", audio.pcm.path))
            addAll(listOf("-map", "0:a:0", "-vn", "-sn", "-dn", "-map_metadata", "-1", "-map_chapters", "-1"))
            if (copy) addAll(listOf("-c:a", "copy", "-id3v2_version", "0", "-write_id3v1", "0"))
            else addAll(listOf("-ar", "44100", "-c:a", "flac", "-sample_fmt", "s32", "-compression_level", "2"))
            add(output.path)
        }
        try {
            files.ffmpeg(args)
            return output
        } catch (error: Throwable) {
            output.delete()
            throw error
        }
    }

    suspend fun split(
        audio: AudioSource, action: SplitAction, progress: Progress, log: Journal
    ): PreparedStems = withContext(Dispatchers.IO) {
        check(audio.frames > 0 && audio.pcm.length() == audio.frames * 8L)
        val source = audio.original.sha256()
        currentCoroutineContext().ensureActive()
        val existing = packs.find(source)
        if (existing != null) {
            progress(SplitProgress(SplitStep.VERIFY))
            try {
                packs.verify(existing, source, audio.frames)
                log("cache verified")
                return@withContext decode(existing, audio.frames, true, progress)
            } catch (e: IOException) {
                if (e is StemSpaceLow) throw e
                log("cache invalid ${errorCode(e)}")
                if (action == SplitAction.OPEN) throw MissingStems()
            }
        }
        if (action == SplitAction.OPEN) throw MissingStems()
        if (audio.frames * 147L / 160L * 4 + 44 > MAX_BYTES) throw StemTooLong()
        check(packs.root.isDirectory || packs.root.mkdirs() || packs.root.isDirectory)
        // Four stereo WAVs and four mapped float32 streams. The upload
        // scratch file is deleted before any results arrive.
        space(audio.frames * 47L + 4 * 1024 * 1024)
        val key = transfer.run(source, audio.frames, { uploadCopy(audio, it) }, progress, log,
            resumeOnly = action == SplitAction.RESUME)
        decode(key, audio.frames, false, progress)
    }

    suspend fun restore(audio: AudioSource, saved: SavedSession): Map<String, List<FloatArray>> {
        val keys = saved.stemKeys()
        if (keys.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) {
            val digest = audio.original.sha256()
            keys.associateWith { key ->
                packs.verify(key, digest, audio.frames)
                decode(key, audio.frames, true) {}.waves
            }
        }
    }

    private suspend fun decode(key: String, frames: Long, cached: Boolean, progress: Progress): PreparedStems =
        decodeLock.withLock {
            val target = packs.decoded(key)
            val bytes = frames * 8L
            progress(SplitProgress(SplitStep.DECODE))
            if (Stem.entries.any { target.channel(it).length() != bytes }) {
                val tmp = packs.temporary(decoded = true)
                try {
                    space(bytes * 4L)
                    for (stem in Stem.entries) {
                        currentCoroutineContext().ensureActive()
                        val path = tmp.channel(stem)
                        files.ffmpeg(listOf(
                            "-hide_banner", "-loglevel", "error", "-nostdin", "-y",
                            "-protocol_whitelist", "file", "-f", "wav", "-i", packs.wav(key).track(stem).path,
                            "-map", "0:a:0", "-vn", "-af", "aresample=48000,apad,atrim=end_sample=$frames",
                            "-ac", "2", "-ar", "48000", "-f", "f32le", "-c:a", "pcm_f32le", path.path
                        ))
                        if (path.length() != bytes) throw BadResult("PCM size")
                        progress(SplitProgress(SplitStep.DECODE, stem.ordinal + 1))
                    }
                    currentCoroutineContext().ensureActive()
                    // Unlinking an old mapping never truncates a live audio reader.
                    if (target.exists()) target.deleteRecursively()
                    tmp.publish(target)
                } finally {
                    tmp.deleteRecursively()
                }
            }
            val waves = Stem.entries.map { stem ->
                currentCoroutineContext().ensureActive()
                val handle = NativeAudio.open(target.channel(stem).absolutePath)
                check(handle != 0L)
                try {
                    NativeAudio.waveform(handle, 4096)
                } finally {
                    NativeAudio.close(handle)
                }
            }
            PreparedStems(key, waves, cached)
        }

    suspend fun tidy(keep: Set<String>, active: Set<String>) = withContext(Dispatchers.IO) {
        decodeLock.withLock { packs.tidy(keep, active) }
    }
}
