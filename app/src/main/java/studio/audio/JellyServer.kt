package studio.audio

import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.UUID

internal const val JELLY_REF = SERVER_REF + "jellyfin/"
private val bareId = Regex("[0-9a-fA-F]{32}")
private val dashedId = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private val credential = Regex("""[A-Za-z0-9._~+/\-=]{16,2048}""")
private val jsonBody = "application/json; charset=utf-8".toMediaType()

private fun jellyId(value: String): String? {
    if (!bareId.matches(value) && !dashedId.matches(value)) return null
    return value.replace("-", "").lowercase(Locale.ROOT).takeUnless { id -> id.all { it == '0' } }
}

/** Per-connection device ID, never a hardware ID. Credentials are attached
 * only when sending to this exact HTTPS URL, including resumed transfers. */
internal class JellyPortal private constructor(
    private val base: HttpUrl, private val version: String, internal val device: String
) {
    val address get() = base.toString()
    val host get() = base.host

    companion object {
        fun create(address: String, version: String, device: String = UUID.randomUUID().toString()): JellyPortal {
            val url = serverAddress(address)
            require(version.matches(Regex("[A-Za-z0-9._-]{1,48}")) && jellyId(device) != null)
            return JellyPortal(url, version, device)
        }
    }

    fun endpoint(path: String) = base.newBuilder().addPathSegments(path)

    fun authorization(url: HttpUrl, token: String? = null): AudioAuthorization {
        require(url.isHttps && url.host == base.host && url.port == base.port &&
            url.encodedPath.startsWith(base.encodedPath) && url.username.isEmpty() && url.password.isEmpty())
        val header = buildString {
            append("MediaBrowser Client=\"Audio%20Studio\", Device=\"Android\", ")
            append("DeviceId=\"$device\", Version=\"$version\"")
            if (token != null) {
                require(credential.matches(token))
                append(", Token=\"$token\"")
            }
        }
        return AudioAuthorization(url, header)
    }

    fun request(url: HttpUrl, token: String? = null, body: RequestBody? = null) =
        Request.Builder().url(url).header("Accept", "application/json")
            .tag(AudioAuthorization::class.java, authorization(url, token))
            .apply { if (body != null) post(body) }.build()

    fun start() = request(endpoint("QuickConnect/Initiate").build(), body = ByteArray(0).toRequestBody())

    fun challenge(json: String): JellyCode {
        val root = JSONObject(json)
        val code = root.getString("Code")
        val secret = root.getString("Secret")
        require(code.matches(Regex("[0-9]{6}")) && credential.matches(secret)) {
            localText("Сервер прислал неверный код подключения", "The server sent an invalid connection code", "Сервер надіслав неправильний код підключення")
        }
        return JellyCode(this, code, secret)
    }
}

/** Only the six displayed digits reach the UI. Do not persist the challenge,
 * poll from background, or put the secret into any URL. */
internal class JellyCode(
    private val portal: JellyPortal, val code: String, private val secret: String
) {
    val host get() = portal.host

    fun exchange() = portal.request(portal.endpoint("Users/AuthenticateWithQuickConnect").build(),
        body = JSONObject().put("Secret", secret).toString().toRequestBody(jsonBody))

    fun accept(json: String): JellyServer {
        val root = JSONObject(json)
        val user = root.getJSONObject("User")
        val policy = user.optJSONObject("Policy")
        check(policy?.optBoolean("IsDisabled") != true) { localText("Учётная запись Jellyfin отключена", "Jellyfin account disabled", "Обліковий запис Jellyfin вимкнено") }
        check(policy?.optBoolean("EnableMediaPlayback", true) != false &&
            policy?.optBoolean("EnableContentDownloading", true) != false) {
            localText("Для редактора нужен доступ к воспроизведению и загрузке оригиналов", "The editor needs permission to play and download original files", "Для редактора потрібен дозвіл на відтворення й завантаження оригінальних файлів")
        }
        return JellyServer(portal, root.getString("AccessToken"), user.getString("Id"))
    }
}

internal class JellyServer(
    private val portal: JellyPortal, private val token: String, user: String
) : PersonalServer {
    private val owner = requireNotNull(jellyId(user))
    override val host get() = portal.host
    override val address get() = portal.address
    private val prefix = JELLY_REF + Base64.getUrlEncoder().withoutPadding().encodeToString(
        MessageDigest.getInstance("SHA-256").digest("$address\n$owner".toByteArray()).copyOf(18)
    ) + "/"

    init {
        require(credential.matches(token) && token !in address && token != owner)
    }

    override fun forVault() = JSONObject().put("url", address).put("device", portal.device)
        .put("user", owner).put("token", token)

    companion object {
        fun fromVault(obj: JSONObject, version: String): JellyServer = JellyServer(
            JellyPortal.create(obj.getString("url"), version, obj.getString("device")),
            obj.getString("token"), obj.getString("user"))
    }

    fun logout() = portal.request(portal.endpoint("Sessions/Logout").build(), token, ByteArray(0).toRequestBody())

    fun request(query: ServerQuery): Request {
        require(query.offset in 0..1_000_000)
        val group = query.collection
        val id = group?.let { requireNotNull(jellyId(it.id)) }
        val list = group?.playlist == true
        val url = portal.endpoint(if (list) "Playlists/$id/Items" else "Items")
            .addQueryParameter("userId", owner)
            .addQueryParameter("startIndex", query.offset.toString())
            .addQueryParameter("limit", SERVER_BATCH.toString())
            .addQueryParameter("fields", "CanDownload,PlayAccess,ChildCount")
            .addQueryParameter("enableImages", "false")
            .addQueryParameter("enableUserData", "false")
        if (!list) {
            val kind = when {
                group != null -> "Audio"
                query.section == ServerSection.ALBUMS -> "MusicAlbum"
                query.section == ServerSection.PLAYLISTS -> "Playlist"
                else -> "Audio"
            }
            url.addQueryParameter("includeItemTypes", kind)
                .addQueryParameter("recursive", "true")
            when {
                id != null -> url.addQueryParameter("parentId", id)
                    .addQueryParameter("sortBy", "ParentIndexNumber,IndexNumber,SortName")
                query.section == ServerSection.MIX -> url.addQueryParameter("sortBy", "Random")
                query.section == ServerSection.TRACKS && query.term.isNotBlank() ->
                    url.addQueryParameter("searchTerm", query.term.take(180))
                query.section == ServerSection.ALBUMS -> url.addQueryParameter("sortBy", "DateCreated")
                    .addQueryParameter("sortOrder", "Descending")
                else -> url.addQueryParameter("sortBy", "SortName")
            }
        }
        return portal.request(url.build(), token)
    }

    /** Request the original from the server's permission-checked download
     * endpoint. The editor must never substitute a transcoded playback URL. */
    fun stream(ref: String): Pair<HttpUrl, AudioAuthorization>? {
        if (!ref.startsWith(prefix)) return null
        val id = jellyId(ref.removePrefix(prefix)) ?: return null
        if (ref != prefix + id) return null
        val url = portal.endpoint("Items/$id/Download").build()
        return url to portal.authorization(url, token)
    }

    private fun clean(value: String) = value.takeIf { token !in it && "://" !in it }?.mediaLabel(160).orEmpty()
    private fun JSONObject.label(field: String) = if (isNull(field)) "" else clean(optString(field))
    private fun JSONObject.seconds() =
        (optLong("RunTimeTicks") / 10_000_000L).coerceIn(0, 7L * 86400).toInt()

    private fun song(data: JSONObject): LibraryTrack? {
        if (data.optString("Type") != "Audio" || data.optBoolean("IsFolder") ||
            !data.optBoolean("CanDownload", false) || data.optString("PlayAccess") == "None") return null
        val id = jellyId(data.optString("Id"))?.takeUnless { it.equals(token, true) } ?: return null
        val title = data.label("Name").ifBlank { return null }
        val artists = data.optJSONArray("Artists")
        val artist = if (artists == null) "" else (0 until minOf(artists.length(), 8)).mapNotNull {
            if (artists.isNull(it)) null else clean(artists.optString(it)).ifBlank { null }
        }.distinct().joinToString(", ").take(180)
        val format = data.optString("Container").lowercase(Locale.ROOT).takeIf { it in audioExtensions } ?: "audio"
        val number = data.optInt("IndexNumber").coerceIn(0, 999)
        val disc = data.optInt("ParentIndexNumber").coerceIn(0, 99)
        return LibraryTrack(prefix + id, "$title.$format", "Jellyfin",
            artist = artist, album = data.label("Album"), seconds = data.seconds(),
            number = if (number == 0) 0 else maxOf(0, disc - 1) * 1000 + number)
    }

    private fun group(data: JSONObject, list: Boolean): ServerCollection? {
        if (data.optString("Type") != (if (list) "Playlist" else "MusicAlbum")) return null
        if (list && data.optString("MediaType") in listOf("Video", "Photo", "Book")) return null
        val id = jellyId(data.optString("Id"))?.takeUnless { it.equals(token, true) } ?: return null
        val label = data.label("Name").ifBlank { return null }
        val info = listOf(data.label("AlbumArtist"),
            data.optInt("ChildCount").takeIf { it > 0 }?.let(::trackCountText).orEmpty(),
            durationLabel(data.seconds())).filter(String::isNotBlank).joinToString(" · ")
        return ServerCollection(id, label, info, list)
    }

    override fun page(query: ServerQuery, text: String): ServerPage {
        val result = JSONObject(text)
        val data = result.getJSONArray("Items")
        val size = data.length()
        val offset = query.offset + size
        val more = offset.takeIf { size > 0 && it in 1..1_000_000 &&
            (query.collection != null || query.section != ServerSection.MIX) &&
            if (result.has("TotalRecordCount")) it < result.optInt("TotalRecordCount") else size >= SERVER_BATCH }
        val items = (0 until size).mapNotNull { data.optJSONObject(it) }
        return if (query.collection != null || query.section in setOf(ServerSection.TRACKS, ServerSection.MIX)) {
            ServerPage(tracks = items.mapNotNull(::song).distinctBy { it.uri }, next = more)
        } else {
            ServerPage(collections = items.mapNotNull { group(it, query.section == ServerSection.PLAYLISTS) }
                .distinctBy { it.id }, next = more)
        }
    }
}
