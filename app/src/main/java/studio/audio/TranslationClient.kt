package studio.audio

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal class TranslationIssue(val explanation: String) : IOException(explanation)

internal class TranslationStore(context: Context) {
    private val folder = File(context.filesDir, "lyrics/translations")
    private val prefs = context.getSharedPreferences("lyrics", Context.MODE_PRIVATE)
    var showCached: Boolean
        get() = prefs.getBoolean("showCached", true)
        set(value) { prefs.edit().putBoolean("showCached", value).apply() }

    var language: String
        get() = prefs.getString("target", null)?.takeIf { it in translationLanguages } ?: StudioLanguage.current.tag
        set(value) { prefs.edit().putString("target", value).apply() }

    // Only completed translations persist. An interrupted or malformed response
    // must not replace good data, or trigger a network request on next open.
    suspend fun load(lines: List<SourceLine>, language: String) = withContext(Dispatchers.IO) {
        val file = AtomicFile(File(folder, translationKey(lines, language)))
        try {
            val rows = JSONArray(file.openRead().bufferedReader().use { it.readText() })
            if (rows.length() != lines.size) return@withContext emptyMap()
            lines.mapIndexed { i, line ->
                line.index to rows.getString(i).also { require(it.isNotBlank()) }
            }.toMap()
        } catch (_: Exception) { emptyMap<Int, String>() }
    }

    suspend fun save(lines: List<SourceLine>, language: String, result: Map<Int, String>) = withContext(Dispatchers.IO) {
        val rows = JSONArray()
        lines.forEach { rows.put(result.getValue(it.index)) }
        val file = AtomicFile(File(folder, translationKey(lines, language)))
        val out = file.startWrite()
        try {
            out.write(rows.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}

internal object TranslationClient {
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(24, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS).followRedirects(false).retryOnConnectionFailure(false).build()
    }

    // No audio, file names, account, track metadata or timestamps are sent.
    // Use the documented free Index Translate endpoint and consume SSE directly.
    private fun request(part: TranslationPart, language: String, model: String) = callbackFlow<Pair<Int, String>> {
        val message = JSONObject().put("role", "user").put("content", part.prompt(language))
        val data = JSONObject().put("model", "Index-Translate-$model")
            .put("messages", JSONArray().put(message))
            .put("temperature", 0).put("max_tokens", 4096).put("stream", true)
            .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
        val call = http.newCall(Request.Builder()
            .url("https://index-translate.bilibili.com/v1/chat/completions")
            .header("User-Agent", "Index-Translate-Client/1.0")
            .header("Accept", "text/event-stream")
            .post(data.toString().toRequestBody("application/json".toMediaType()))
            .build())
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(e) }

            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (it.code == 429) throw TranslationIssue(appText(R.string.ui_translation_client_too_many_requests_try_again_later))
                        if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
                        val source = it.body?.source() ?: throw IOException("Missing response")
                        val stream = TranslationStream(part) { id, text -> trySend(id to text) }
                        var events = 0
                        while (!call.isCanceled() && !source.exhausted()) {
                            val row = source.readUtf8LineStrict(65536)
                            if (!row.startsWith("data:")) continue
                            val event = row.substring(5).trim()
                            if (event == "[DONE]") break
                            if (++events > 4200) throw IOException("Oversized response")
                            val choice = JSONObject(event).optJSONArray("choices")?.optJSONObject(0) ?: continue
                            val delta = choice.optJSONObject("delta")
                            if (delta != null && !delta.isNull("content")) stream.append(delta.getString("content"))
                            if (choice.optString("finish_reason") == "stop") {
                                stream.flush()
                                break
                            }
                        }
                    }
                    close()
                } catch (e: Exception) { close(e) }
            }
        })
        awaitClose { call.cancel() }
    }.buffer(64).flowOn(Dispatchers.IO)

    suspend fun translate(
        lines: List<SourceLine>, language: String, startAt: Int,
        previous: Map<Int, String>, update: (Map<Int, String>) -> Unit
    ): Map<Int, String> {
        if (lines.any { it.text.length > 3600 }) throw TranslationIssue(appText(R.string.ui_split_the_long_line_in_the_lyrics))
        var result = previous
        val ids = lines.mapTo(mutableSetOf()) { it.index }
        // Retry only gaps, retaining nearby context. A smaller model from the
        // same service can also finish a request if the main model times out.
        for (attempt in 0..1) {
            val missing = ids - result.keys
            if (missing.isEmpty()) break
            val parts = translationParts(lines, missing, startAt, if (attempt == 0) 48 else 18)
            for (part in parts) {
                try {
                    request(part, language, if (attempt == 0) "35B-A3B" else "9B").collect { (id, value) ->
                        result = result + (id to value)
                        update(result)
                    }
                } catch (e: TranslationIssue) { throw e }
                catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (e is java.net.UnknownHostException || attempt == 1) throw e
                    break
                }
            }
        }
        if (result.size != lines.size) throw TranslationIssue(appText(R.string.ui_some_lines_are_missing_try_translating_again))
        return result
    }
}
