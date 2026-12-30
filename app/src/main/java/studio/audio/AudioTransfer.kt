package studio.audio

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Credentials are scoped to this exact resource, including when a partial
 * read has to be retried. Never forward a private request to a redirect. */
internal class AudioAuthorization(private val resource: HttpUrl, private val value: String) : okhttp3.Interceptor {
    // Keep the original application request and its diagnostics free of credentials.
    fun client(http: OkHttpClient) = http.newBuilder().followRedirects(false).addNetworkInterceptor(this).build()

    override fun intercept(chain: okhttp3.Interceptor.Chain) = chain.proceed(attach(chain.request()))

    fun attach(request: Request): Request {
        require(request.url == resource && resource.isHttps)
        return request.newBuilder().header("Authorization", value).build()
    }
}

/** Supplies a single continuous byte stream even if a connection closes early.
 * Never splice a new file into PCM that the editor has already published. */
internal class AudioTransfer(
    private val http: OkHttpClient,
    private val agent: String? = null,
    private val authorization: AudioAuthorization? = null
) : InputStream() {
    private val stopped = CountDownLatch(1)
    @Volatile private var current: Call? = null
    @Volatile private var indexCall: Call? = null
    private var response: Response? = null
    private var resumable: String? = null
    private var offset = 0L
    private var retries = 0
    private val single = ByteArray(1)

    var length = -1L
        private set

    private fun execute(request: Request): Response {
        val client = authorization?.client(http) ?: if (retries == 0) http else http.newBuilder().followRedirects(false).build()
        val identified = if (agent == null) request else request.newBuilder().header("User-Agent", agent).build()
        val call = client.newCall(identified)
        current = call
        if (stopped.count == 0L) throw IOException("Cancelled")
        val next = call.execute()
        response = next
        return next
    }

    fun open(url: HttpUrl, title: String?): String {
        check(current == null && url.isHttps)
        val first = execute(Request.Builder().url(url).header("Accept-Encoding", "identity").build())
        require(first.code == 200) {
            when (first.code) {
                in 300..399 -> localText("Укажите конечный адрес сервера без перенаправления", "Enter the final server address without redirects", "Введіть кінцеву адресу сервера без переспрямувань")
                401, 403 -> if (authorization != null) localText("Проверьте доступ к файлу в папке WebDAV", "Check file permissions in the WebDAV folder", "Перевірте права доступу до файлу в папці WebDAV")
                    else if (agent != null) localText("Проверьте ключ API и доступ к этому треку", "Check your API key and access to this track", "Перевірте ключ API та доступ до треку")
                    else (when (StudioLanguage.current) { StudioLanguage.EN -> "Audio access denied (HTTP ${first.code}). Check whether the link has expired"; StudioLanguage.UK -> "Немає доступу до аудіо (HTTP ${first.code}). Перевірте термін дії посилання"; StudioLanguage.RU -> "Нет доступа к аудио (HTTP ${first.code}). Проверьте срок действия ссылки" })
                404 -> localText("Файл по этой ссылке не найден", "File not found at this link", "За цим посиланням файл не знайдено")
                429 -> localText("Слишком много запросов. Попробуйте чуть позже", "Too many requests. Try again later", "Забагато запитів. Спробуйте пізніше")
                else -> (when (StudioLanguage.current) { StudioLanguage.EN -> "The server didn’t return a file (HTTP ${first.code})"; StudioLanguage.UK -> "Сервер не надав файл (HTTP ${first.code})"; StudioLanguage.RU -> "Сервер не отдал файл (HTTP ${first.code})" })
            }
        }
        val body = requireNotNull(first.body) { localText("Сервер вернул пустой ответ", "The server returned an empty response", "Сервер надіслав порожню відповідь") }
        val mime = body.contentType()
        require(mime?.type !in setOf("text", "image") &&
            mime?.subtype !in setOf("html", "json", "xml", "mpegurl", "vnd.apple.mpegurl")) {
            localText("По этой ссылке открывается страница. Нужна прямая ссылка на аудиофайл", "This link opens a webpage. Enter a direct link to an audio file", "Це посилання відкриває вебсторінку. Введіть пряме посилання на аудіофайл")
        }
        length = body.contentLength()
        resumable = first.header("ETag")?.takeIf {
            length > 0 && first.request.url.isHttps && it.length <= 512 && strongTag.matches(it) &&
                first.header("Accept-Ranges").equals("bytes", true) &&
                first.header("Content-Encoding", "identity").equals("identity", true)
        }
        val fallback = url.audioName(mime?.subtype)
        val label = title?.mediaLabel()?.takeIf { it.isNotBlank() } ?: return fallback
        return if (label.withoutAudioExtension() != label) label
               else label + "." + fallback.substringAfterLast('.', "audio")
    }

    override fun read(): Int =
        if (read(single, 0, 1) == -1) -1 else single[0].toInt() and 0xff

    override fun read(bytes: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || off > bytes.size - len) throw IndexOutOfBoundsException()
        if (len == 0) return 0
        if (stopped.count == 0L) throw IOException("Cancelled")
        if (offset == length) return -1
        while (true) {
            try {
                val input = response?.body?.byteStream() ?: throw IOException("Stream not open")
                val count = input.read(bytes, off, len)
                if (count < 0 && length >= 0 && offset < length) throw EOFException()
                if (count > 0) offset += count
                return count
            } catch (failure: IOException) {
                resume(failure)
            }
        }
    }

    private fun range(target: HttpUrl, from: Long, tag: String): Request = Request.Builder()
        .url(target)
        .header("Accept-Encoding", "identity")
        .header("Range", "bytes=$from-")
        .header("If-Range", tag)
        .build()

    private fun confirmed(part: Response, target: HttpUrl, from: Long, tag: String) =
        part.code == 206 && part.request.url == target && part.header("ETag") == tag &&
            part.header("Content-Encoding", "identity").equals("identity", true) &&
            part.header("Content-Range") == "bytes $from-${length - 1}/$length" &&
            part.body?.contentLength() == length - from

    /**
     * Optional bounded read for an M4A index at EOF. Never replace, close or
     * rewind the main request. Only use the very same HTTPS resource and
     * strong validator. An unsupported range just means ordinary playback.
     */
    fun readIndex(from: Long): ByteArray? {
        val tag = resumable ?: return null
        val target = response?.request?.url ?: return null
        if (from !in 1 until length || length - from > 512L * 1024 ||
            offset >= from || stopped.count == 0L) return null
        val client = (authorization?.client(http) ?: http).newBuilder()
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(2600, TimeUnit.MILLISECONDS)
            .build()
        val request = range(target, from, tag)
        val call = client.newCall(if (agent == null) request else request.newBuilder()
            .header("User-Agent", agent).build())
        indexCall = call
        return try {
            if (stopped.count == 0L) return null
            call.execute().use {
                if (!confirmed(it, target, from, tag)) return null
                val result = ByteArray((length - from).toInt())
                it.body!!.source().readFully(result)
                result
            }
        } catch (_: IOException) {
            null
        } finally {
            indexCall = null
        }
    }

    private fun resume(failure: IOException) {
        val tag = resumable ?: throw failure
        val old = response ?: throw failure
        if (offset !in 1 until length || retries >= MAX_RETRIES || stopped.count == 0L) throw failure
        old.close()
        response = null
        // Only the final resource can validate the original ETag.
        val target = old.request.url
        val request = range(target, offset, tag)
        while (true) {
            if (stopped.await(if (retries == 0) 180L else 650L, TimeUnit.MILLISECONDS)) throw failure
            retries++
            val next = try {
                execute(request)
            } catch (e: IOException) {
                if (retries < MAX_RETRIES && stopped.count != 0L) continue
                throw e
            }
            check(confirmed(next, target, offset, tag)) {
                localText("Сервер не подтвердил продолжение файла. Откройте трек заново", "The server couldn’t resume the transfer. Reopen the track", "Сервер не зміг відновити передавання. Відкрийте трек знову")
            }
            return
        }
    }

    fun cancel() {
        stopped.countDown()
        indexCall?.cancel()
        current?.cancel()
    }

    override fun close() {
        stopped.countDown()
        indexCall?.cancel()
        response?.close()
        response = null
    }

    private companion object {
        const val MAX_RETRIES = 2
        val strongTag = Regex("\"[!#-~]*\"")
    }
}
