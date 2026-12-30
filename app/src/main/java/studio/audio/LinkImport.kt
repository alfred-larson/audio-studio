package studio.audio

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.util.Base64

internal const val PLAYLIST_BYTES = 2 * 1024 * 1024
private const val MAX_ENTRIES = 5000

internal fun playlistLink(raw: String): HttpUrl? {
    val text = raw.trim()
    if (text.length > 8192 || !text.startsWith("https://", true) || text.any { it.isISOControl() }) return null
    return text.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
            it.pathSegments.last().substringAfterLast('.', "").lowercase() in setOf("m3u", "m3u8")
    }
}

internal fun urlKey(url: HttpUrl): String {
    val key = MessageDigest.getInstance("SHA-256").digest(url.toString().toByteArray())
    return Base64.getUrlEncoder().withoutPadding().encodeToString(key)
}

// URLs can include expiring query tokens. Only the opaque key and an audio
// label are ever written to the music library, logs or playback session.
internal class StreamEntry private constructor(val url: HttpUrl, val track: LibraryTrack) {
    companion object {
        fun create(url: HttpUrl, label: String = "", seconds: Int = 0): StreamEntry {
            val clean = url.newBuilder().fragment(null).build()
            require(audioLink(clean.toString()) != null) { localText("Нужна прямая HTTPS-ссылка на аудио", "Enter a direct HTTPS link to an audio file", "Введіть пряме HTTPS-посилання на аудіофайл") }
            val ref = LINK_REF + urlKey(clean)
            val filename = clean.audioName(null)
            val title = label.mediaLabel().withoutAudioExtension()
            val name = if (title.isNotBlank()) {
                val suffix = filename.substringAfterLast('.', "").lowercase()
                if (suffix in audioExtensions) "$title.$suffix" else title
            } else if (filename == localText("Аудиопоток.audio", "Audio stream.audio", "Аудіопотік.audio")) localText("Аудиопоток", "Audio stream", "Аудіопотік") else filename
            return StreamEntry(clean, LibraryTrack(ref, name, folder = clean.host, seconds = seconds))
        }
    }
}

internal data class ImportedStreams(val entries: List<StreamEntry>, val skipped: Int, val duplicates: Int)

/** Static extended M3U only. No local paths, embedded credentials, playlist
 * recursion or adaptive segments. Parsing never contacts a media host. */
internal fun parseM3u(text: String, source: HttpUrl? = null): ImportedStreams {
    require(text.length <= PLAYLIST_BYTES) { localText("Плейлист больше 2 МБ", "Playlist exceeds 2 MB", "Розмір плейлиста перевищує 2 МБ") }
    val tracks = linkedMapOf<String, StreamEntry>()
    var label = ""
    var seconds = 0
    var skipped = 0
    var duplicates = 0
    for (raw in text.removePrefix("\uFEFF").lineSequence()) {
        val line = raw.trim()
        if (line.isBlank()) continue
        require(!line.startsWith("#EXT-X-", true)) { localText("Это трансляция HLS. Выберите M3U со ссылками на отдельные треки", "This is an HLS stream. Choose an M3U playlist with links to individual tracks", "Це потік HLS. Виберіть плейлист M3U з посиланнями на окремі треки") }
        if (line.startsWith("#EXTINF:", true)) {
            label = line.substringAfter(',', "").trim()
            seconds = line.substringAfter(':').substringBefore(',').substringBefore(' ')
                .toDoubleOrNull()?.takeIf { it.isFinite() && it in 1.0..864000.0 }?.toInt() ?: 0
            continue
        }
        if (line.startsWith('#')) continue
        val link = when {
            line.length > 8192 || line.any { it.isISOControl() } -> null
            line.startsWith("https://", true) -> audioLink(line)
            source != null && !line.startsWith("//") && ':' !in line && '\\' !in line ->
                source.resolve(line)?.takeIf { it.host == source.host && it.port == source.port }?.let { audioLink(it.toString()) }
            else -> null
        }
        if (link == null) {
            skipped++
        } else {
            val item = StreamEntry.create(link, label, seconds)
            if (tracks.putIfAbsent(item.track.uri, item) != null) duplicates++
            require(tracks.size <= MAX_ENTRIES) { localText("За один раз можно добавить до 5 000 треков", "You can add up to 5,000 tracks at a time", "За раз можна додати до 5000 треків") }
        }
        label = ""
        seconds = 0
    }
    require(tracks.isNotEmpty()) { localText("В плейлисте нет прямых HTTPS-ссылок на аудио", "The playlist has no direct HTTPS audio links", "У плейлисті немає прямих HTTPS-посилань на аудіо") }
    return ImportedStreams(tracks.values.toList(), skipped, duplicates)
}
