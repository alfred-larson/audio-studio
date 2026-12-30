package studio.audio

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import coil.imageLoader
import coil.request.ImageRequest

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLResponse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

import org.json.JSONObject

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class YoutubeRepository(private val context: Context) {

    private val engine = YoutubeDL.getInstance()
    private val initMutex = Mutex()
    private val catalog by lazy { YoutubeMusicMetadata() }
    internal val dates by lazy { YoutubeDates { catalog.publishedOn(it) } }

    private var initialized = false

    private suspend fun initialize() {
        initMutex.withLock {
            if (initialized) return
            // A shutdown during extraction can leave an empty or truncated executable.
            val prefs = context.getSharedPreferences("ytdlp", Context.MODE_PRIVATE)
            val binary = File(context.noBackupFilesDir, "youtubedl-android/yt-dlp/yt-dlp")
            val size = context.resources.openRawResource(R.raw.ytdlp).use { it.available().toLong() }
            if (prefs.getInt("bundled_for", 0) != BuildConfig.VERSION_CODE || binary.length() != size) {
                check(!binary.exists() || binary.delete()) { appText(R.string.ui_couldnt_update_yt_dlp) }
            }
            engine.init(context)
            check(binary.length() == size && size > 0) { appText(R.string.ui_couldnt_unpack_yt_dlp) }
            prefs.edit().putInt("bundled_for", BuildConfig.VERSION_CODE).apply()
            initialized = true
        }
    }

    private fun request(source: String) = request(listOf(source))

    private fun request(sources: List<String>): YoutubeDLRequest {
        return YoutubeDLRequest(sources).apply {
            addOption("--ignore-config")
            addOption("--no-warnings")
            addOption("--cache-dir", File(context.cacheDir, "yt-dlp").absolutePath)
            addOption("--socket-timeout", "8")
            addOption("--retries", "1")
            addOption("--extractor-retries", "1")
            addOption("--fragment-retries", "1")
        }
    }

    private suspend fun execute(
        request: YoutubeDLRequest,
        progress: ((Int?) -> Unit)? = null
    ): YoutubeDLResponse = runInterruptible(Dispatchers.IO) {
        // The bundled executor destroys its process on an interrupt.
        if (progress == null) engine.execute(request)
        else engine.execute(request, null) { percent, _, line ->
            if (line.startsWith("[download]")) {
                progress(percent.takeIf { it in 0f..100f }?.toInt())
            }
        }
    }

    private suspend fun audioRequest(
        track: OnlineTrack,
        preview: Boolean,
        progress: ((Int?) -> Unit)? = null,
        configure: YoutubeDLRequest.() -> Unit
    ): YoutubeDLResponse {
        initialize()
        if (track is SiteTrack) {
            val plugins = catalogPlugins()
            val source = request(track.extractorSource()).apply {
                addOption("--no-plugin-dirs")
                addOption("--plugin-dirs", plugins.absolutePath)
                addOption("--no-playlist")
                addOption("-f", if (preview) SITE_PREVIEW else SITE_AUDIO)
                addOption("-S", "quality,abr,asr,acodec,proto")
                if (!preview) {
                    addOption("--downloader", "native")
                    addOption("--concurrent-fragments", "4")
                }
                configure()
            }
            return execute(source, progress)
        }
        require(track is YoutubeTrack)
        require(track.id.matches(discoveryVideoId))
        // A second WEB/TV extraction can use up the entire startup budget
        // in QuickJS before the first byte. Keep preview and save on the
        // same direct path. Only look at manifests if a format is missing.
        fun options(direct: Boolean) = request("https://www.youtube.com/watch?v=${track.id}").apply {
            addOption("-4")
            addOption("--no-playlist")
            addOption("--extractor-args", if (direct) "youtube:player_client=visionos;skip=hls,dash"
                else "youtube:player_client=visionos")
            configure()
        }
        return try {
            execute(options(true), progress)
        } catch (error: YoutubeDLException) {
            val reason = error.message.orEmpty()
            if (!reason.contains("format is not available", true) &&
                !reason.contains("no video formats", true)) throw error
            currentCoroutineContext().ensureActive()
            execute(options(false), progress)
        }
    }

    internal suspend fun search(query: String, key: YoutubePageKey? = null): YoutubePage = withContext(Dispatchers.IO) {
        val clean = query.filterNot(Char::isISOControl).trim().take(180)
        require(clean.isNotEmpty())
        awaitYoutube(waitMs = 23_000L) {
            catalog.searchCatalog(clean, key) { offset -> flatSearch(clean, offset) }
        }
    }

    private suspend fun flatSearch(clean: String, offset: Int): YoutubePage {
        initialize()
        val end = offset + 20
        val request = request("ytsearch$end:$clean").apply {
            addOption("-4")
            addOption("--playlist-items", "${offset + 1}:$end")
            addOption("--flat-playlist")
            addOption("--dump-single-json")
            addOption("--skip-download")
        }

        val response = execute(request)

        currentCoroutineContext().ensureActive()

        check(response.out.isNotBlank()) { appText(R.string.ui_youtube_didnt_return_results_search_again) }
        return videoPage(JSONObject(response.out), offset, end - offset)
    }

    // Both modules are shipped in the signed APK and loaded only for the two
    // sites they handle. They never enter a YouTube request.
    private suspend fun catalogPlugins(): File = initMutex.withLock {
        val root = File(context.noBackupFilesDir, "search-plugins")
        val directory = File(root, "studio/yt_dlp_plugins/extractor")
        check(directory.mkdirs() || directory.isDirectory)
        for ((name, res) in listOf("studio_sc" to R.raw.studio_sc, "studio_bc" to R.raw.studio_bc)) {
            val module = File(directory, "$name.py")
            val code = context.resources.openRawResource(res).use { it.readBytes() }
            if (module.length() == code.size.toLong() && module.readBytes().contentEquals(code)) continue
            val temp = File(directory, "$name.tmp")
            temp.writeBytes(code)
            check(temp.renameTo(module))
        }
        root
    }

    internal suspend fun searchSoundCloud(query: String, offset: Int): SitePage {
        val end = offset + SOUNDCLOUD_PAGE_SIZE
        val result = soundCloudMetadata(listOf("scsearch$end:$query"), "${offset + 1}:$end").single()
        return soundCloudPage(result, offset)
    }

    internal suspend fun matchSoundCloud(queries: List<String>): Map<String, List<SiteTrack>> {
        val results = soundCloudMetadata(queries.map { "scsearch$SOUNDCLOUD_PAGE_SIZE:$it" })
        return results.associate { it.getString("id") to soundCloudPage(it, 0).tracks }
            .also { check(it.keys == queries.toSet()) }
    }

    internal suspend fun relatedSoundCloud(ids: List<Long>): Map<Long, List<SiteTrack>> {
        require(ids.all { it > 0 })
        val results = soundCloudMetadata(ids.map { "studio-sc-radio:$it" })
        val now = System.currentTimeMillis()
        return results.associate { it.getLong("id") to soundCloudRelated(it, now) }
            .also { check(it.keys == ids.toSet()) }
    }

    private suspend fun soundCloudMetadata(sources: List<String>, range: String? = null) = withContext(Dispatchers.IO) {
        require(sources.size in 1..4)
        initialize()
        val plugins = catalogPlugins()
        val request = request(sources).apply {
            addOption("--no-plugin-dirs")
            addOption("--plugin-dirs", plugins.absolutePath)
            if (range != null) addOption("--playlist-items", range)
            if (sources.size > 1) {
                addOption("--abort-on-error")
                addOption("--extractor-args", "studio:batch=1")
            }
            addOption("--flat-playlist")
            addOption("--skip-download")
            addOption("--dump-single-json")
        }
        val result = execute(request)
        currentCoroutineContext().ensureActive()
        result.out.lineSequence().filter { it.isNotBlank() }.map { JSONObject(it) }.toList()
            .also { check(it.size == sources.size) }
    }

    internal suspend fun stream(track: OnlineTrack): OnlineStream = withContext(Dispatchers.IO) {
        val response = awaitYoutube(waitMs = if (track is SiteTrack) 38_000L else 24_000L, site = track.site) {
            audioRequest(track, preview = true) {
                addOption("--skip-download")
                if (track is YoutubeTrack) {
                    addOption("-f", "bestaudio[protocol=https]/best[protocol=https][height<=360]")
                    addOption("-S", AUDIO_ORDER)
                }
                addOption("--dump-single-json")
            }
        }
        selectedStream(track, JSONObject(response.out))
    }

    private suspend fun siteCover(track: SiteTrack, directory: File): File? {
        val url = track.thumbnail ?: return null
        // Reuse the artwork already displayed in search. These covers are
        // square and don't need YouTube's letterbox detection or video IDs.
        return withTimeoutOrNull(5_000L) {
            try {
                val request = ImageRequest.Builder(context).data(url).size(600).allowHardware(false).build()
                val bitmap = (context.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
                    ?: return@withTimeoutOrNull null
                val cover = File(directory, "cover.jpg")
                val ok = cover.outputStream().buffered().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }
                cover.takeIf { ok && it.length() in 1..1_048_576 }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun fetchCover(track: YoutubeTrack, directory: File): File? {
        val cover = File(directory, "cover.jpg")

        val candidates = buildList {
            add("https://i.ytimg.com/vi/${track.id}/maxresdefault.jpg")
            add("https://i.ytimg.com/vi/${track.id}/hqdefault.jpg")
            add("https://i.ytimg.com/vi/${track.id}/mqdefault.jpg")
        }

        for (url in candidates) {
            currentCoroutineContext().ensureActive()
            val connection = try {
                (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 2500
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
                }
            } catch (_: Exception) {
                continue
            }

            try {
                if (connection.responseCode !in 200..299) continue

                if (connection.contentLengthLong > 1_048_576) continue
                connection.inputStream.use { input ->
                    cover.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var size = 0
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            size += n
                            require(size <= 1_048_576)
                            output.write(buffer, 0, n)
                        }
                    }
                }

                if (cover.length() > 1500) {
                    val magic = cover.inputStream().use { stream ->
                        ByteArray(2).also { bytes -> stream.read(bytes) }
                    }

                    if (magic[0] == 0xFF.toByte() && magic[1] == 0xD8.toByte() &&
                        prepareYoutubeCover(cover)) return cover
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // пробуем следующий адрес
            } finally {
                connection.disconnect()
            }
        }

        cover.delete()
        return null
    }

    private suspend fun ffmpeg(arguments: List<String>) {
        currentCoroutineContext().ensureActive()

        val done = CountDownLatch(1)

        val session = FFmpegKit.executeWithArgumentsAsync(arguments.toTypedArray()) {
            done.countDown()
        }

        try {
            while (!done.await(100, TimeUnit.MILLISECONDS)) {
                currentCoroutineContext().ensureActive()
            }
            currentCoroutineContext().ensureActive()
        } catch (cancelled: CancellationException) {
            FFmpegKit.cancel(session.sessionId)

            withContext(NonCancellable + Dispatchers.IO) { done.await() }

            throw cancelled
        }

        if (!ReturnCode.isSuccess(session.returnCode)) {
            throw IllegalStateException(
                session.allLogsAsString.takeLast(800).ifBlank { appText(R.string.ui_ffmpeg_error) }
            )
        }
    }

    internal data class Downloaded(val file: File, val audio: OriginalAudio, val seconds: Int)

    internal suspend fun download(
        track: OnlineTrack,
        directory: File,
        progress: (String, Int?) -> Unit
    ): Downloaded = withContext(Dispatchers.IO) {
        directory.deleteRecursively()
        require(directory.mkdirs()) { appText(R.string.ui_couldnt_create_a_temporary_folder) }

        awaitYoutube(directory, waitMs = if (track is SiteTrack) 45_000L else 24_000L, site = track.site) {
            val transfer: suspend () -> Unit = {
                audioRequest(track, preview = false, progress = { progress(appText(R.string.ui_youtube_repository_downloading_audio), it) }) {
                    addOption("--no-mtime")
                    addOption("--fixup", "never")
                    addOption("--max-filesize", "512M")
                    addOption("--abort-on-unavailable-fragments")
                    addOption("--newline")
                    addOption("--progress-delta", "0.3")
                    if (track is YoutubeTrack) {
                        addOption("-f", AUDIO_FORMATS)
                        addOption("-S", AUDIO_ORDER)
                    }
                    addOption("-o", File(directory, "raw.%(ext)s").absolutePath)
                }
            }
            if (track is YoutubeTrack) youtubeTransfer(directory, {
                progress(appText(R.string.ui_refreshing_link), null)
            }, run = transfer) else transfer()
        }
        val source = directory.listFiles()?.firstOrNull {
            it.nameWithoutExtension == "raw" && it.length() in 1..536_870_912L &&
                it.extension.lowercase() in setOf("m4a", "webm", "opus", "ogg", "aac", "mp3", "mp4", "flac", "alac", "wav", "aiff", "aif")
        } ?: error(appText(R.string.ui_couldnt_retrieve_audio_the_maximum_file_size))

        progress(appText(R.string.ui_downloading_artwork), null)
        val cover = when (track) {
            is YoutubeTrack -> fetchCover(track, directory)
            is SiteTrack -> siteCover(track, directory)
        }
        val result = saveOriginal(source, track, cover, progress)
        source.delete()
        cover?.delete()
        result
    }

    // Everything below this point is local. Inspect the audio stream rather
    // than guessing the codec from the extension (e.g. WebM can contain Vorbis).
    internal suspend fun saveOriginal(
        source: File, track: OnlineTrack, cover: File?, progress: (String, Int?) -> Unit
    ): Downloaded = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val probe = FFprobeKit.executeWithArguments(arrayOf(
            "-hide_banner", "-v", "error", "-protocol_whitelist", "file",
            "-select_streams", "a:0", "-show_entries", "stream=codec_name,bit_rate:format=duration",
            "-of", "json", "-i", source.absolutePath
        ))
        currentCoroutineContext().ensureActive()
        check(ReturnCode.isSuccess(probe.returnCode)) { appText(R.string.ui_couldnt_read_the_audio_stream) }
        val original = OriginalAudio.read(probe.output)
        val output = File(source.parentFile, "audio.${original.format.extension}")
        check(output != source)
        progress(appText(R.string.ui_no_re_encoding, original.description), null)
        val tags = TrackTags(title = track.title, artist = track.artist)
        val picture = if (cover != null && !original.format.canEmbedCover) runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(cover.absolutePath, bounds)
            oggCover(cover.readBytes(), bounds.outWidth, bounds.outHeight)
        }.getOrNull() else null
        try {
            ffmpeg(original.arguments(source, output, tags, cover, picture))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: IllegalStateException) {
            // A damaged cover should not cost the user the original audio.
            if (cover == null) throw error
            ffmpeg(original.arguments(source, output, tags, null, null))
        }
        check(output.length() > 0) { appText(R.string.ui_youtube_repository_couldnt_save_audio) }
        val seconds = JSONObject(probe.output).optJSONObject("format")?.optDouble("duration")
            ?.takeIf { it.isFinite() && it > 0 }?.let { (it + 0.5).toInt() } ?: track.duration
        Downloaded(output, original, seconds)
    }
}
