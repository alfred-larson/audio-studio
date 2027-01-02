package studio.audio.stems

import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSink
import okio.BufferedSource
import okio.source
import org.json.JSONArray
import org.json.JSONObject

internal class BadResult(message: String) : IOException(message)
internal class SpaceQuota : IOException("У сервиса исчерпана квота. Задание повторно не отправлено.")
internal class SpaceUnavailable : IOException("Сервис временно недоступен.")

// Gradio returns the four HT-Demucs WAVs first, in model order. Its Spleeter
// outputs always stay disabled. Names in the editor have their own display order.
internal object Demucs {
    const val host = "eziamachukwu-spleeter-ht-demucs-stem-separation-2025.hf.space"
    const val method = "separate_selected_models"
    val stems = listOf("drums", "bass", "other", "vocals")
    val api get() = "https://$host/gradio_api"

    fun input(remotePath: String): JSONObject {
        val data = JSONArray().put(JSONObject().put("path", remotePath)
            .put("meta", JSONObject().put("_type","gradio.FileData")))
        data.put(true).put(false)
        return JSONObject().put("data", data)
    }

    fun checkedUrl(raw: String): String {
        val url = raw.toHttpUrlOrNull() ?: throw BadResult("Некорректная ссылка на дорожку.")
        if (!url.isHttps || url.port != 443 || url.host != host ||
            url.username.isNotEmpty() || url.password.isNotEmpty() ||
            !url.encodedPath.startsWith("/gradio_api/file=") && !url.encodedPath.startsWith("/file="))
            throw BadResult("Дорожка находится за пределами выбранного сервиса.")
        return url.toString()
    }

    // Never infer the name of a local file from a remote path. Skip the unused
    // slots and status message at the end of the response.
    fun outputs(data: JSONArray): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val broken = BadResult("Сервис не вернул полный набор дорожек.")
        for ((index, expected) in stems.withIndex()) {
            val slot = data.optJSONObject(index) ?: throw broken
            val file = slot.optJSONObject("value") ?: slot
            val name = slot.optString("label", "").lowercase().substringAfterLast(' ').ifBlank { expected }
            if (name != expected || name in result) throw broken
            val path = file.optString("path", file.optString("orig_name", "")).substringAfterLast('/').substringBeforeLast('.')
                .lowercase().replace(Regex("_\\d{10,}$"), "")
            val hint = stems.firstOrNull { path == it || path.endsWith("_$it") }
            if (hint != null && hint != name) throw broken
            val url = checkedUrl(file.optString("url"))
            if (url in result.values) throw broken
            result[name] = url
        }
        return result
    }
}

internal fun serverError(details: String): IOException {
    val text = details.lowercase()
    return if ("quota" in text || "exceeded" in text && ("gpu" in text || "limit" in text))
        SpaceQuota() else BadResult("Сервис сообщил об ошибке разделения.")
}

// A heartbeat confirms connectivity, not an inference percentage. Stop on
// the terminal event instead of waiting for the server to close the socket.
internal fun readEvents(source: BufferedSource, heartbeat: () -> Unit): JSONArray {
    var event = ""
    val data = StringBuilder()
    fun finish(): JSONArray? {
        val payload = data.toString()
        when (event) {
            "complete" -> return JSONArray(payload)
            "error" -> throw serverError(payload)
            "heartbeat" -> heartbeat()
        }
        event = ""
        data.setLength(0)
        return null
    }
    while (!source.exhausted()) {
        val line = source.readUtf8LineStrict(256L * 1024)
        if (line.isEmpty()) {
            finish()?.let { return it }
        } else when (line.substringBefore(':')) {
            "event" -> event = line.substringAfter(':', "").trim()
            "data" -> {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.substringAfter(':', "").removePrefix(" "))
                if (data.length > 256 * 1024) throw BadResult("Ответ сервиса слишком большой.")
            }
        }
    }
    return finish() ?: throw IOException("Сервер прервал выдачу статуса.")
}

internal class HttpFailure(val status: Int) : IOException("Сервис вернул HTTP $status.")

private fun RequestBody.once() = object : RequestBody() {
    override fun contentType() = this@once.contentType()
    override fun contentLength() = this@once.contentLength()
    override fun writeTo(sink: BufferedSink) = this@once.writeTo(sink)
    override fun isOneShot() = true
}

internal class StemSpace(http: OkHttpClient = OkHttpClient()) {
    private val client = http.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .build()

    private suspend fun <T> request(
        url: String, body: RequestBody? = null,
        method: String = if (body == null) "GET" else "POST", read: (ResponseBody) -> T
    ): T = suspendCancellableCoroutine { wait ->
        val req = Request.Builder().url(url).header("User-Agent","AudioStudio/Android")
            .method(method, body?.once())
        val call = client.newCall(req.build())
        wait.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = wait.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                val value = try {
                    response.use {
                        val responseBody = it.body ?: throw BadResult("Пустой ответ.")
                        when (it.code) {
                            200 -> read(responseBody)
                            429 -> throw SpaceQuota()
                            503 -> throw SpaceUnavailable()
                            else -> throw HttpFailure(it.code)
                        }
                    }
                } catch (e: Exception) {
                    wait.resumeWithException(e)
                    return
                }
                wait.resume(value)
            }
        })
    }

    private fun ResponseBody.json(): String {
        if (source().request(128L * 1024 + 1)) throw BadResult("Ответ сервиса слишком большой.")
        return source().readUtf8()
    }

    private val endpoint = "${Demucs.api}/call/${Demucs.method}"

    suspend fun prepare() {
        // Refuse a changed public form before sharing the recording.
        val meta = request("${Demucs.api}/info") {
            try { JSONObject(it.json()) } catch (_: org.json.JSONException) { null }
        }
        val fn = meta?.optJSONObject("named_endpoints")?.optJSONObject("/${Demucs.method}")
        val inputs = fn?.optJSONArray("parameters")
        val outputs = fn?.optJSONArray("returns")
        val expected = listOf("audio_path", "run_htdemucs", "run_spleeter")
        if (inputs == null || outputs == null || inputs.length() != expected.size ||
            expected.indices.any { inputs.optJSONObject(it)?.optString("parameter_name") != expected[it] } ||
            Demucs.stems.withIndex().any { (i, name) ->
                outputs.optJSONObject(i)?.optString("label")?.lowercase()?.contains(name) != true
            }) throw BadResult("Форма Space изменилась. Запись не отправлена.")
    }

    suspend fun upload(input: File, sent: (Long) -> Unit): String {
        val ext = input.extension.lowercase()
        val mime = when (ext) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            else -> throw BadResult("Неподдерживаемый аудиоформат.")
        }
        // Count only audio passed to the HTTP sink. The multipart envelope isn't
        // audio and writing the last byte isn't confirmation from the server.
        val audio = object : RequestBody() {
            private val size = input.length()
            override fun contentType() = mime.toMediaType()
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) {
                input.source().use { source ->
                    var written = 0L
                    while (written < size) {
                        val n = source.read(sink.buffer, minOf(32 * 1024L, size - written))
                        if (n < 0) throw java.io.EOFException()
                        sink.emit()
                        written += n
                        sent(written)
                    }
                }
            }
        }
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("files", "track.$ext", audio).build()
        return request("${Demucs.api}/upload?upload_id=${UUID.randomUUID()}", form) {
            val path = JSONArray(it.json()).getString(0)
            if (!path.startsWith("/tmp/gradio/") || ".." in path || path.length > 1024)
                throw BadResult("Сервис не принял файл.")
            path
        }
    }

    suspend fun submit(remotePath: String): String {
        val body = Demucs.input(remotePath).toString().toRequestBody("application/json".toMediaType())
        return request(endpoint, body) { checkedEvent(JSONObject(it.json()).getString("event_id")) }
    }

    private fun checkedEvent(raw: String): String {
        if (!raw.matches(Regex("[a-zA-Z0-9_-]{1,128}"))) throw BadResult("Неверный номер задания.")
        return raw
    }

    suspend fun receive(id: String, heartbeat: () -> Unit) = request("$endpoint/${checkedEvent(id)}") {
        Demucs.outputs(readEvents(it.source(), heartbeat))
    }

    suspend fun download(link: String, consume: (BufferedSource, Long) -> Unit) =
        request(Demucs.checkedUrl(link)) { consume(it.source(), it.contentLength()) }
}
