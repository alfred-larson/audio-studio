package studio.audio

import android.content.Context
import android.graphics.BitmapFactory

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

import org.json.JSONObject

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class YoutubeStream(val url: String, val headers: Map<String, String>)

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

    private fun request(source: String): YoutubeDLRequest {
        return YoutubeDLRequest(source).apply {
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
        track: YoutubeTrack,
        progress: ((Int?) -> Unit)? = null,
        configure: YoutubeDLRequest.() -> Unit
    ): YoutubeDLResponse {
        initialize()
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

    // Load the bundled thumbnail-only search plugin exclusively on scsearch
    // requests. YouTube and the normal SoundCloud extractor stay untouched.
    private suspend fun searchPlugins(): File = initMutex.withLock {
        val root = File(context.noBackupFilesDir, "search-plugins")
        val module = File(root, "studio/yt_dlp_plugins/extractor/studio_sc.py")
        val code = context.resources.openRawResource(R.raw.studio_sc).use { it.readBytes() }
        if (module.length() != code.size.toLong() || !module.readBytes().contentEquals(code)) {
            val directory = checkNotNull(module.parentFile)
            check(directory.mkdirs() || directory.isDirectory)
            val temp = File(directory, "studio_sc.tmp")
            temp.writeBytes(code)
            check(temp.renameTo(module))
        }
        root
    }

    internal suspend fun searchSoundCloud(query: String, offset: Int): SitePage = withContext(Dispatchers.IO) {
        initialize()
        val plugins = searchPlugins()
        val end = offset + SOUNDCLOUD_PAGE_SIZE
        val request = request("scsearch$end:$query").apply {
            addOption("--no-plugin-dirs")
            addOption("--plugin-dirs", plugins.absolutePath)
            addOption("--playlist-items", "${offset + 1}:$end")
            addOption("--flat-playlist")
            addOption("--skip-download")
            addOption("--dump-single-json")
        }
        val result = execute(request)
        currentCoroutineContext().ensureActive()
        soundCloudPage(JSONObject(result.out), offset)
    }

    suspend fun stream(track: YoutubeTrack): YoutubeStream = withContext(Dispatchers.IO) {
        val response = awaitYoutube {
            audioRequest(track) {
                addOption("--skip-download")
                addOption("-f", "bestaudio[protocol=https]/best[protocol=https][height<=360]")
                addOption("-S", AUDIO_ORDER)
                addOption("--dump-single-json")
            }
        }
        val json = JSONObject(response.out)
        val url = json.optString("url", "")
        require(url.startsWith("https://") && !url.contains(".m3u8")) {
            appText(R.string.ui_no_audio_stream_available_for_this_track)
        }

        val headers = mutableMapOf<String, String>()
        val sourceHeaders = json.optJSONObject("http_headers")

        listOf("User-Agent", "Accept", "Accept-Language", "Referer").forEach { key ->
            val value = sourceHeaders?.optString(key)?.takeIf { it.isNotBlank() }
            if (value != null) headers[key] = value
        }

        YoutubeStream(url = url, headers = headers)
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

    internal data class Downloaded(val file: File, val audio: OriginalAudio)

    internal suspend fun download(
        track: YoutubeTrack,
        directory: File,
        progress: (String, Int?) -> Unit
    ): Downloaded = withContext(Dispatchers.IO) {
        directory.deleteRecursively()
        require(directory.mkdirs()) { appText(R.string.ui_couldnt_create_a_temporary_folder) }

        awaitYoutube(directory) {
            youtubeTransfer(directory, { progress(appText(R.string.ui_refreshing_link), null) }) {
                audioRequest(track, { progress(appText(R.string.ui_youtube_repository_downloading_audio), it) }) {
                    addOption("--no-mtime")
                    addOption("--fixup", "never")
                    addOption("--max-filesize", "512M")
                    addOption("--abort-on-unavailable-fragments")
                    addOption("--newline")
                    addOption("--progress-delta", "0.3")
                    addOption("-f", AUDIO_FORMATS)
                    addOption("-S", AUDIO_ORDER)
                    addOption("-o", File(directory, "raw.%(ext)s").absolutePath)
                }
            }
        }
        val source = directory.listFiles()?.firstOrNull {
            it.nameWithoutExtension == "raw" && it.length() > 0L &&
                it.extension.lowercase() in setOf("m4a", "webm", "opus", "ogg", "aac", "mp3", "mp4", "flac", "alac")
        } ?: error(appText(R.string.ui_couldnt_retrieve_audio_the_maximum_file_size))

        progress(appText(R.string.ui_downloading_artwork), null)
        val cover = fetchCover(track, directory)
        val result = saveOriginal(source, track, cover, progress)
        source.delete()
        cover?.delete()
        result
    }

    // Everything below this point is local. Inspect the audio stream rather
    // than guessing the codec from the extension (e.g. WebM can contain Vorbis).
    internal suspend fun saveOriginal(
        source: File, track: YoutubeTrack, cover: File?, progress: (String, Int?) -> Unit
    ): Downloaded = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val probe = FFprobeKit.executeWithArguments(arrayOf(
            "-hide_banner", "-v", "error", "-protocol_whitelist", "file",
            "-select_streams", "a:0", "-show_entries", "stream=codec_name,bit_rate",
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
        Downloaded(output, original)
    }
}
