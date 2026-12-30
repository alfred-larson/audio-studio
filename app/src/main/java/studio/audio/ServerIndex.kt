package studio.audio

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

internal const val SERVER_BATCH = 32

internal enum class ServerSection(private val caption: StudioLabel, val endpoint: String) {
    ALBUMS(StudioLabel("Альбомы", "Albums", "Альбоми"), "getAlbumList2"),
    PLAYLISTS(StudioLabel("Плейлисты", "Playlists", "Плейлисти"), "getPlaylists"),
    MIX(StudioLabel("Микс", "Mix", "Мікс"), "getRandomSongs"),
    TRACKS(StudioLabel("Треки", "Tracks", "Треки"), "search3");

    val title: String get() = caption.text
}

internal data class ServerCollection(
    val id: String,
    val name: String,
    val description: String,
    val playlist: Boolean
)

internal data class ServerQuery(
    val section: ServerSection,
    val term: String = "",
    val offset: Int = 0,
    val collection: ServerCollection? = null
)

internal data class ServerPage(
    val tracks: List<LibraryTrack> = emptyList(),
    val collections: List<ServerCollection> = emptyList(),
    val next: Int? = null
) {
    fun append(page: ServerPage): ServerPage {
        val added = (tracks + page.tracks).distinctBy { it.uri }
        val groups = (collections + page.collections).distinctBy { it.id }
        // Some servers ignore songOffset. Stop when they repeat the same page.
        val changed = added.size > tracks.size || groups.size > collections.size
        return ServerPage(added, groups, page.next.takeIf { changed })
    }
}

internal sealed interface PersonalServer {
    val host: String
    val address: String
    fun forVault(): JSONObject
    fun page(query: ServerQuery, text: String): ServerPage
}

internal fun serverAddress(value: String): HttpUrl {
    val text = value.trim()
    val url = text.toHttpUrlOrNull()
    require(url != null && text.length <= 1024 && text.startsWith("https://", ignoreCase = true) &&
        text.none { it.isISOControl() || it == '\\' || it.isWhitespace() } &&
        url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null &&
        url.pathSegments.none { part -> part.any { it.isISOControl() || it in "/\\" } }
    ) { localText("Укажите адрес сервера по HTTPS без логина и параметров", "Enter the HTTPS server address without login details or query parameters", "Введіть HTTPS-адресу сервера без облікових даних і параметрів запиту") }
    return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/') + "/").build()
}

/** Connection for the user's own OpenSubsonic collection. The secret never
 * becomes a Compose state key, a saved track identifier or a media label. */
internal class ServerAccess private constructor(private val base: HttpUrl, private val apiKey: String) : PersonalServer {
    override val host: String get() = base.host
    override val address: String get() = base.toString()
    private val prefix: String = SERVER_REF + encode(MessageDigest.getInstance("SHA-256")
        .digest(address.toByteArray()).copyOf(18)) + "/"

    override fun toString() = "ServerAccess(private)"

    override fun forVault(): JSONObject = JSONObject().put("url", address).put("key", apiKey)
    private fun endpoint(method: String) = base.newBuilder()
        .addPathSegment("rest").addPathSegment("$method.view")
        .addQueryParameter("v", "1.16.1").addQueryParameter("f", "json")
        .addQueryParameter("c", "AudioStudio").addQueryParameter("apiKey", apiKey)

    fun pingUrl(): HttpUrl = endpoint("ping").build()

    fun queryUrl(query: ServerQuery): HttpUrl {
        val collection = query.collection
        if (collection != null) {
            require(validId(collection.id))
            return endpoint(if (collection.playlist) "getPlaylist" else "getAlbum")
                .addQueryParameter("id", collection.id).build()
        }
        require(query.offset in 0..1_000_000)
        return endpoint(query.section.endpoint).apply {
            when (query.section) {
                ServerSection.ALBUMS -> {
                    addQueryParameter("type", "newest")
                    addQueryParameter("size", SERVER_BATCH.toString())
                    addQueryParameter("offset", query.offset.toString())
                }
                ServerSection.MIX -> addQueryParameter("size", SERVER_BATCH.toString())
                ServerSection.PLAYLISTS -> Unit
                ServerSection.TRACKS -> {
                    addQueryParameter("query", query.term.take(180))
                    addQueryParameter("artistCount", "0")
                    addQueryParameter("albumCount", "0")
                    addQueryParameter("songCount", SERVER_BATCH.toString())
                    addQueryParameter("songOffset", query.offset.toString())
                }
            }
        }.build()
    }

    fun streamUrl(ref: String): HttpUrl? {
        if (!ref.startsWith(prefix) || ref.length > 1800) return null
        val id = runCatching { Base64.getUrlDecoder().decode(ref.substring(prefix.length)).toString(Charsets.UTF_8) }
            .getOrNull()?.takeIf(::validId) ?: return null
        if (ref != trackRef(id)) return null
        return endpoint("stream").addQueryParameter("id", id).addQueryParameter("format", "raw").build()
    }

    private fun trackRef(id: String) = prefix + encode(id.toByteArray())
    private fun validId(id: String) = id.isNotBlank() && id.length <= 384 &&
        id.none { it.isISOControl() } && !id.contains("://") && !id.contains(apiKey)

    private fun song(data: JSONObject): LibraryTrack? {
        val id = data.field("id")
        if (!validId(id) || data.optBoolean("isDir") || data.optBoolean("isVideo") ||
            data.field("type") == "video") return null
        val title = data.field("title").mediaLabel(160).ifEmpty { return null }
        val format = data.field("suffix").lowercase(Locale.ROOT).takeIf { it in audioExtensions } ?: "audio"
        return LibraryTrack(
            uri = trackRef(id),
            name = "$title.$format",
            folder = localText("Мой сервер", "My server", "Мій сервер"),
            artist = data.field("artist").mediaLabel(120),
            album = data.field("album").mediaLabel(120),
            seconds = data.optInt("duration").coerceIn(0, 7 * 86400),
            number = data.optInt("track").coerceIn(0, 99_999)
        )
    }

    private fun group(data: JSONObject, playlist: Boolean): ServerCollection? {
        val id = data.field("id")
        if (!validId(id)) return null
        val title = data.field("name").mediaLabel(160).ifBlank { return null }
        val count = data.optInt("songCount").takeIf { it > 0 }?.let(::trackCountText)
        val artist = if (playlist) "" else data.field("artist").mediaLabel(100)
        val duration = durationLabel(data.optInt("duration"))
        val description = listOfNotNull(artist, count, duration).filter { it.isNotBlank() }.joinToString(" · ")
        return ServerCollection(id, title, description, playlist)
    }

    private fun JSONObject.field(key: String) = if (isNull(key)) "" else optString(key)
        .take(1024).takeIf { !it.contains(apiKey) }.orEmpty()

    fun checkResponse(text: String): JSONObject {
        val data = JSONObject(text).getJSONObject("subsonic-response")
        if (data.optString("status") == "ok") return data
        error(when (data.optJSONObject("error")?.optInt("code")) {
            10, 20, 30 -> localText("Проверьте версию сервера и поддержку OpenSubsonic", "Check the server version and OpenSubsonic support", "Перевірте версію сервера й підтримку OpenSubsonic")
            in 40..44 -> localText("Проверьте ключ API и поддержку входа по ключу на сервере", "Check the API key and make sure the server supports API key authentication", "Перевірте ключ API та підтримку входу за ключем на сервері")
            50, 60 -> localText("У аккаунта нет доступа к этой записи", "This account can’t access the track", "Цей обліковий запис не має доступу до треку")
            70 -> localText("Записи больше нет на сервере", "This track is no longer on the server", "Цього треку більше немає на сервері")
            else -> localText("Сервер отклонил запрос. Попробуйте ещё раз", "The server declined your request. Try again", "Сервер відхилив запит. Спробуйте ще раз")
        })
    }

    override fun page(query: ServerQuery, text: String): ServerPage {
        val result = checkResponse(text)
        val collection = query.collection
        val section = query.section
        val (root, key) = when {
            collection != null && collection.playlist -> "playlist" to "entry"
            collection != null -> "album" to "song"
            section == ServerSection.ALBUMS -> "albumList2" to "album"
            section == ServerSection.PLAYLISTS -> "playlists" to "playlist"
            section == ServerSection.MIX -> "randomSongs" to "song"
            else -> "searchResult3" to "song"
        }
        val array = result.optJSONObject(root)?.optJSONArray(key) ?: JSONArray()
        val count = array.length()
        val next = (query.offset + count).takeIf {
            collection == null && section in setOf(ServerSection.ALBUMS, ServerSection.TRACKS) &&
                count >= SERVER_BATCH && it <= 1_000_000
        }
        val records = (0 until count).mapNotNull { array.optJSONObject(it) }
        return if (key == "song" || key == "entry") {
            val tracks = records.mapNotNull(::song).distinctBy { it.uri }
            ServerPage(tracks = tracks, next = next)
        } else {
            val groups = records.mapNotNull { group(it, key == "playlist") }.distinctBy { it.id }
            ServerPage(collections = groups, next = next)
        }
    }

    companion object {
        private fun encode(data: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

        fun create(address: String, rawKey: String): ServerAccess {
            val text = address.trim()
            val key = rawKey.trim()
            val url = serverAddress(text)
            require(key.length in 6..512 && key.all { it.code in 33..126 } && !text.contains(key)) {
                localText("Скопируйте ключ API из настроек своего сервера", "Copy the API key from your server settings", "Скопіюйте ключ API з налаштувань сервера")
            }
            val path = url.encodedPath.trimEnd('/').removeSuffix("/rest").trimEnd('/') + "/"
            return ServerAccess(url.newBuilder().encodedPath(path).build(), key)
        }

        fun fromVault(obj: JSONObject): ServerAccess = create(obj.getString("url"), obj.getString("key"))
    }
}
