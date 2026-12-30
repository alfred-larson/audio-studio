package studio.audio

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val unsupportedExtensions = setOf("html", "htm", "m3u8", "m3u", "pls", "mpd")
internal val audioExtensions = setOf(
    "mp3", "mp2", "wav", "aiff", "aif", "flac", "m4a", "mp4", "aac", "ogg", "oga", "opus",
    "webm", "wma", "mka", "alac", "amr", "ape", "wv", "ac3", "eac3", "audio"
)

/** Links can contain credentials. Never use a URL as a track ID or an error message. */
internal fun audioLink(text: String): HttpUrl? {
    val clean = text.trim()
    if (clean.length > 8192 || !clean.startsWith("https://", ignoreCase = true) || clean.any { it.isISOControl() }) return null
    return clean.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
            (it.encodedPath != "/" || it.query != null) &&
            it.pathSegments.last().substringAfterLast('.', "").lowercase() !in unsupportedExtensions
    }
}

internal fun HttpUrl.audioName(subtype: String?): String {
    val filename = pathSegments.last().substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() || it in "?:*|\"<>" }.trim()
    if (filename.length in 3..180 && filename.substringAfterLast('.', "").lowercase() in audioExtensions &&
        filename.substringBeforeLast('.').isNotBlank()) return filename

    val ext = when (subtype) {
        "mpeg" -> "mp3"
        "mp4", "x-m4a" -> "m4a"
        "wav", "x-wav" -> "wav"
        "flac", "x-flac" -> "flac"
        "ogg", "opus", "webm", "aac" -> subtype
        else -> "audio"
    }
    return (when (StudioLanguage.current) { StudioLanguage.EN -> "Audio stream.${ext}"; StudioLanguage.UK -> "Аудіопотік.${ext}"; StudioLanguage.RU -> "Аудиопоток.${ext}" })
}
