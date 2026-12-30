package studio.audio

/** Parsing never visits a URL, queries a provider or adds to the library. */
internal sealed class SharedContent {
    class Audio(val entries: List<String>) : SharedContent()
    class Playlist(val entry: String) : SharedContent()
    class Link(val url: String, val label: String) : SharedContent()
    class Query(val text: String) : SharedContent()
    data object Unsupported : SharedContent()
}

private val playlistTypes = setOf(
    "application/x-mpegurl", "application/vnd.apple.mpegurl", "audio/x-mpegurl", "audio/mpegurl"
)
private val linkPattern = Regex("""(?i)\bhttps?://[^\s<>"\p{Cc}]+""")
private val customScheme = Regex("""(?i)\b[a-z][a-z0-9+.-]*://""")
private val authorityPattern = Regex("[A-Za-z0-9_][A-Za-z0-9._-]{0,253}")

/** Only documents exposed by other apps are eligible for incoming Android intents. */
internal fun sharedDocuments(type: String?, entries: List<String>): SharedContent {
    val mime = type.orEmpty().substringBefore(';').trim().lowercase()
    if (entries.isEmpty() || entries.size > 5000) return SharedContent.Unsupported
    if (!mime.startsWith("audio/") && mime !in playlistTypes && mime != "application/ogg") {
        return SharedContent.Unsupported
    }
    val distinct = entries.distinct()
    for (entry in distinct) {
        if (!entry.startsWith("content://") || entry.length > 8192 ||
            entry.any { it.isISOControl() || it == '\\' }) return SharedContent.Unsupported
        val authority = entry.removePrefix("content://").substringBefore('/')
        if (!authorityPattern.matches(authority) || authority == "studio.audio" ||
            authority.startsWith("studio.audio.") || entry.length <= authority.length + 11) {
            return SharedContent.Unsupported
        }
    }
    fun manifest(uri: String): Boolean {
        val path = uri.substringBefore('?').substringBefore('#')
        return path.endsWith(".m3u8", true) || path.endsWith(".m3u", true)
    }
    if (mime in playlistTypes || distinct.any(::manifest)) {
        return if (distinct.size == 1) SharedContent.Playlist(distinct.single()) else SharedContent.Unsupported
    }
    return SharedContent.Audio(distinct)
}

internal fun sharedText(text: String): SharedContent {
    if (text.isBlank() || text.length > 12_288) return SharedContent.Unsupported
    val clean = text.trim()
    val urls = linkPattern.findAll(clean).take(2).toList()
    if (urls.isEmpty()) {
        if (customScheme.containsMatchIn(clean)) return SharedContent.Unsupported
        val query = clean.mediaLabel(180)
        return if (query.isBlank()) SharedContent.Unsupported else SharedContent.Query(query)
    }
    if (urls.size > 1) return SharedContent.Unsupported
    val match = urls.single()
    val raw = match.value
    if (raw.length > 8192 || !raw.startsWith("https://", true)) return SharedContent.Unsupported
    if (audioLink(raw) == null && playlistLink(raw) == null) return SharedContent.Unsupported
    val description = clean.removeRange(match.range).trim().trim('—', '-', '·', ':', ' ').mediaLabel(160)
    return SharedContent.Link(raw, description)
}
