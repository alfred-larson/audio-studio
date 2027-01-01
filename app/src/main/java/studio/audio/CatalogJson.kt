package studio.audio

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun catalogHttp() = OkHttpClient.Builder()
    .connectTimeout(6, TimeUnit.SECONDS).readTimeout(9, TimeUnit.SECONDS).callTimeout(13, TimeUnit.SECONDS)
    .followRedirects(false).followSslRedirects(false).build()

internal suspend fun OkHttpClient.catalogJson(
    request: Request,
    failure: (Response) -> IOException = { IOException("HTTP ${it.code}") }
): JSONObject = catalogMetadata(request, 512 * 1024, failure) { JSONObject(it) }

internal suspend fun <T> OkHttpClient.catalogMetadata(
    request: Request, limit: Int, failure: (Response) -> IOException, parse: (String) -> T
): T = boundedResponse(request, limit, failure) { parse(it.string()) }

internal suspend fun <T> OkHttpClient.boundedResponse(
    request: Request, limit: Int, failure: (Response) -> IOException = { IOException("HTTP ${it.code}") },
    parse: (ResponseBody) -> T
): T = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }

        override fun onResponse(call: Call, response: Response) {
            val parsed = try {
                response.use {
                    if (!it.isSuccessful) throw failure(it)
                    val body = it.body ?: throw IOException("Empty response")
                    if (body.source().request(limit + 1L)) throw IOException("Metadata too large")
                    parse(body)
                }
            } catch (e: Exception) {
                continuation.resumeWithException(e)
                return
            }
            continuation.resume(parsed)
        }
    })
}
