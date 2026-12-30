package studio.audio

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

internal fun InputStream.readLimited(limit: Int): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(16384)
    while (true) {
        val n = read(buffer)
        if (n < 0) break
        require(result.size() + n <= limit) { appText(R.string.ui_file_too_large) }
        result.write(buffer, 0, n)
    }
    return result.toByteArray()
}

internal class CatalogClient {
    private val http = OkHttpClient.Builder()
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(29, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    // An authenticated request must never follow a redirect to another origin.
    private val direct = http.newBuilder().followRedirects(false).build()

    private suspend fun text(
        url: HttpUrl, limit: Int, playlist: Boolean = false, privateSource: Boolean = false,
        custom: Request? = null
    ): Pair<HttpUrl, String> =
        suspendCancellableCoroutine { continuation ->
            val builder = custom?.newBuilder() ?: Request.Builder().url(url)
                .header("Accept", if (playlist) "audio/x-mpegurl, application/vnd.apple.mpegurl, text/plain, */*" else "application/json")
            val request = builder.header("User-Agent", "AudioStudio/${BuildConfig.VERSION_NAME} (Android)").build()
            val auth = custom?.tag(AudioAuthorization::class.java)
            val client = auth?.client(direct) ?: if (privateSource || custom != null) direct else http
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (custom != null && custom.method != "PROPFIND" && !it.isSuccessful) {
                                val endpoint = custom.url.pathSegments.last()
                                error(when {
                                    it.code == 429 -> appText(R.string.ui_too_many_requests_try_again_later)
                                    it.code in 300..399 -> appText(R.string.ui_enter_the_final_jellyfin_https_address)
                                    endpoint == "Initiate" && it.code == 401 -> appText(R.string.ui_enable_quick_connect_on_your_jellyfin_server)
                                    endpoint == "AuthenticateWithQuickConnect" && it.code in 400..404 ->
                                        appText(R.string.ui_confirm_the_code_in_jellyfin_get_a)
                                    it.code == 401 -> appText(R.string.ui_your_jellyfin_session_has_expired_connect_again)
                                    it.code == 403 -> appText(R.string.ui_you_dont_have_access_to_this_item)
                                    it.code == 404 -> appText(R.string.ui_check_the_jellyfin_address_and_make_sure)
                                    else -> appText(R.string.ui_jellyfin_is_unavailable_http, it.code)
                                })
                            }
                            if (custom?.method == "PROPFIND") when (it.code) {
                                in 300..399 -> throw WebFolderUnavailable(appText(R.string.ui_enter_the_final_https_address_of_the))
                                403 -> throw WebFolderUnavailable(appText(R.string.ui_you_dont_have_access_to_this_webdav))
                                404, 410 -> throw WebFolderUnavailable(appText(R.string.ui_folder_not_found_check_the_webdav_address))
                            }
                            check(it.isSuccessful) {
                                when (it.code) {
                                    in 300..399 -> appText(R.string.ui_enter_the_final_https_address_of_the)
                                    401, 403 -> if (custom != null) appText(R.string.ui_check_your_webdav_username_and_app_password)
                                        else if (privateSource) appText(R.string.ui_check_your_api_key_and_server_access)
                                        else appText(R.string.ui_access_denied_check_the_link_and_file)
                                    404 -> appText(R.string.ui_track_not_found)
                                    405 -> if (custom != null) appText(R.string.ui_no_webdav_service_at_this_address) else appText(R.string.ui_action_unavailable)
                                    429 -> appText(R.string.ui_too_many_requests_try_again_later)
                                    else -> appText(R.string.ui_service_unavailable_http, it.code)
                                }
                            }
                            val body = checkNotNull(it.body) { appText(R.string.ui_the_server_sent_an_empty_response) }
                            require(body.contentLength() <= limit) { appText(R.string.ui_file_too_large) }
                            require(body.contentType()?.subtype != "html") { appText(R.string.ui_the_server_returned_a_webpage_instead_of) }
                            it.request.url to body.byteStream().readLimited(limit).toString(Charsets.UTF_8)
                        }
                    })
                }
            })
        }

    suspend fun web(folder: WebFolders, path: List<String>) = withContext(Dispatchers.IO) {
        val request = try { folder.request(path) } catch (_: IllegalArgumentException) {
            throw WebFolderUnavailable(appText(R.string.ui_the_webdav_folder_path_is_too_long))
        }
        val (_, xml) = text(request.url, WebFolders.MAX_XML, custom = request)
        try {
            folder.page(path, xml)
        } catch (_: IllegalArgumentException) {
            throw WebFolderUnavailable(appText(R.string.ui_couldnt_read_this_webdav_folder))
        } catch (_: IllegalStateException) {
            throw WebFolderUnavailable(appText(R.string.ui_couldnt_read_this_webdav_folder))
        }
    }

    suspend fun ping(access: ServerAccess) = withContext(Dispatchers.IO) {
        val (_, json) = text(access.pingUrl(), 256 * 1024, privateSource = true)
        access.checkResponse(json)
        Unit
    }

    private suspend fun jelly(request: Request, limit: Int = 256 * 1024) =
        text(request.url, limit, privateSource = true, custom = request).second

    suspend fun initiate(portal: JellyPortal) = withContext(Dispatchers.IO) {
        portal.challenge(jelly(portal.start()))
    }

    suspend fun authenticate(code: JellyCode) = withContext(Dispatchers.IO) {
        code.accept(jelly(code.exchange()))
    }

    suspend fun logout(access: JellyServer) { jelly(access.logout()) }

    suspend fun browse(access: PersonalServer, query: ServerQuery) = withContext(Dispatchers.IO) {
        val limit = 6 * 1024 * 1024
        val json = when (access) {
            is ServerAccess -> text(access.queryUrl(query), limit, privateSource = true).second
            is JellyServer -> jelly(access.request(query), limit)
        }
        access.page(query, json)
    }

    suspend fun playlist(url: HttpUrl) = withContext(Dispatchers.IO) {
        val (final, manifest) = text(url, PLAYLIST_BYTES, playlist = true)
        parseM3u(manifest, final)
    }

    suspend fun playlist(context: Context, uri: Uri) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { appText(R.string.ui_choose_an_m3u_file) }
        StreamInput(context).read(uri, "playlist.m3u") { _, input, bytes, _ ->
            require(bytes <= PLAYLIST_BYTES) { appText(R.string.ui_playlist_exceeds_2_mb) }
            parseM3u(input.readLimited(PLAYLIST_BYTES).toString(Charsets.UTF_8))
        }
    }
}

internal fun catalogError(error: Exception): String = when (error) {
    is CancellationException -> throw error
    is InterruptedIOException -> appText(R.string.ui_the_server_took_too_long_to_respond)
    is IOException -> appText(R.string.ui_cant_reach_the_server_check_your_connection)
    is JSONException -> appText(R.string.ui_couldnt_read_the_catalog_response)
    is IllegalArgumentException, is IllegalStateException ->
        error.message?.takeIf { it.length <= 130 && "://" !in it && it.any { ch -> ch in 'А'..'я' } }
            ?: appText(R.string.ui_couldnt_open_this_source)
    else -> appText(R.string.ui_couldnt_open_this_source)
}
