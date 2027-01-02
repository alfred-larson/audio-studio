package studio.audio.recognition

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import studio.audio.BuildConfig
import studio.audio.readLimited
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class RecognitionIssue {
    PERMISSION, PROJECTION, INPUT, SILENT, FILE, SHORT, NETWORK, SERVICE, LIMITED, UNKNOWN
}
internal class RecognitionError(val issue: RecognitionIssue) : Exception()

/** An anonymous lookup sends only the signature and request metadata. Never accept a
 * redirect to a new provider or forward the source URI, device location or filename. */
internal object RecognitionCatalog {
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(9, TimeUnit.SECONDS)
            .callTimeout(13, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }

    fun request(signature: SoundSignature, now: Long): Request {
        val body = JSONObject().put("timestamp", now).put("timezone", "UTC")
            .put("signature", JSONObject().put("samplems", signature.millis)
                .put("timestamp", now).put("uri", signature.uri))
        val tag = UUID.randomUUID().toString().uppercase()
        return Request.Builder()
            .url("https://amp.shazam.com/discovery/v5/en/US/web/-/tag/$tag/${UUID.randomUUID()}" +
                "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&video=v3")
            .header("User-Agent", "AudioStudio/${BuildConfig.VERSION_NAME} (Android)")
            .header("Content-Language", "en_US")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
    }

    private fun JSONObject.text(field: String): String =
        (opt(field) as? String).orEmpty().filterNot(Char::isISOControl).trim().take(300)

    fun parse(body: String): IdentifiedSong? {
        val result = JSONObject(body)
        val track = result.optJSONObject("track") ?: run {
            if (result.optJSONArray("matches")?.length() == 0) return null
            throw RecognitionError(RecognitionIssue.SERVICE)
        }
        val images = track.optJSONObject("images")
        val cover = images?.let {
            it.text("coverart").ifBlank { it.text("coverarthq") }.toHttpUrlOrNull()
        }?.takeIf { it.isHttps && it.host.endsWith(".mzstatic.com") && it.port == 443 &&
            it.username.isEmpty() && it.password.isEmpty() }?.toString()
        val id = track.text("key")
        val title = track.text("title")
        if (id.isEmpty() || title.isEmpty()) throw RecognitionError(RecognitionIssue.SERVICE)
        return IdentifiedSong(id, title, track.text("subtitle"), cover)
    }

    suspend fun identify(signature: SoundSignature): IdentifiedSong? =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request(signature, System.currentTimeMillis() / 1000L))
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(RecognitionError(RecognitionIssue.NETWORK)))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (it.code == 429) throw RecognitionError(RecognitionIssue.LIMITED)
                            if (!it.isSuccessful) throw RecognitionError(RecognitionIssue.SERVICE)
                            val body = it.body ?: throw RecognitionError(RecognitionIssue.SERVICE)
                            parse(body.byteStream().readLimited(512 * 1024).toString(Charsets.UTF_8))
                        }
                    })
                }
            })
        }
}
