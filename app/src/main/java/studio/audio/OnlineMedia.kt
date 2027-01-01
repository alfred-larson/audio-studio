package studio.audio

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/** All media URLs are short-lived. Keep them out of the library, error messages and saved UI state. */
internal class OnlineStream(
    val url: String, val headers: Map<String, String>, val hls: Boolean = false, val excerpt: Boolean = false
)

internal const val SITE_AUDIO = "bestaudio[format_id!*=preview][format_id!*=hls-aes]"
internal const val SITE_PREVIEW = "$SITE_AUDIO/bestaudio[format_id!*=hls-aes]"

internal fun selectedStream(track: OnlineTrack, info: JSONObject): OnlineStream {
    val url = info.optString("url").toHttpUrlOrNull()
    require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.port == 443)
    val protocol = info.optString("protocol")
    val hls = protocol == "m3u8" || protocol == "m3u8_native" || url.encodedPath.endsWith(".m3u8", true)
    val format = info.optString("format_id")
    require(!info.optBoolean("has_drm") && "hls-aes" !in format)
    fun hostedBy(domain: String) = url.host == domain || url.host.endsWith(".$domain")
    when (track) {
        is SiteTrack -> {
            require(info.optString("id") == track.id.toString())
            require(when (track.site) {
                SearchSite.SOUNDCLOUD -> hostedBy("sndcdn.com") || hostedBy("soundcloud.cloud") || hostedBy("soundcloud.com")
                SearchSite.BANDCAMP -> hostedBy("bcbits.com") || url.host == "bandcamp.com"
                else -> false
            })
        }
        is YoutubeTrack -> {
            require(info.optString("id") == track.id)
            require(hostedBy("googlevideo.com") || hostedBy("youtube.com"))
        }
    }
    val headers = mutableMapOf<String, String>()
    val raw = info.optJSONObject("http_headers")
    for (name in listOf("User-Agent", "Accept", "Accept-Language", "Referer")) {
        val value = raw?.opt(name) as? String ?: continue
        if (value.isNotBlank() && value.length <= 2048 && value.none(Char::isISOControl)) headers[name] = value
    }
    // Preserve the exact encoding and parameter order of the signed media URL.
    return OnlineStream(info.getString("url"), headers, hls, format.contains("preview", true))
}

/** A site error must not route a SoundCloud/Bandcamp ID to YouTube or show signed URL parameters. */
internal fun mediaErrorText(site: SearchSite, detail: String, fallback: String): String {
    if (site == SearchSite.YOUTUBE) return youtubeErrorText(detail, fallback)
    val reason = detail.lowercase()
    // Decimal track IDs often contain 401, 403 or 429.
    val code = Regex("""\b(?:http(?: error)?|response code)[: ]+(401|403|429)\b""")
        .find(reason)?.groupValues?.get(1)
    val message = when {
        "timed out" in reason || "timeout" in reason -> localText(
            "Сервис не ответил вовремя. Повторите попытку.", "The service timed out. Try again.",
            "Сервіс не відповів вчасно. Повторіть спробу.")
        code == "429" || "too many requests" in reason -> localText(
            "Слишком много запросов. Повторите позже.", "Too many requests. Try again later.",
            "Забагато запитів. Спробуйте пізніше.")
        code == "403" || code == "401" || listOf("sign in", "login required", "private track", "premium", "drm",
            "track unavailable", "not available", "not authorized", "geo restricted", "no video formats").any { it in reason } ->
            localText("Для этого трека нет открытого аудиопотока.", "No public audio is available for this track.",
                "Для цього треку немає відкритого аудіопотоку.")
        "preview only" in reason -> localText("Доступен только фрагмент. Файл не сохранён.",
            "Only a preview is available. No file was saved.", "Доступний лише уривок. Файл не збережено.")
        else -> fallback
    }
    return "${site.label} · $message"
}
