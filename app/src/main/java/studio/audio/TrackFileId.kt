package studio.audio

import java.net.URI

/** Only Android's local audio rows and individual local documents. Never
 * turn a filename, a cache path, a directory or a cloud URI into a delete. */
@ConsistentCopyVisibility
internal data class TrackFileId private constructor(val provider: String, val id: String) {
    val media get() = provider == "media"

    companion object {
        private val audio = Regex(
            "/(external(?:_primary)?|[0-9a-f]{4}-[0-9a-f]{4}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})" +
                "/audio/media/([1-9][0-9]{0,18})", RegexOption.IGNORE_CASE)
        private val document = Regex("/(?:tree/[^/]+/)?document/([^/]+)")
        private val providers = setOf(
            "com.android.externalstorage.documents",
            "com.android.providers.media.documents",
            "com.android.providers.downloads.documents"
        )

        fun read(value: String): TrackFileId? {
            if (!value.startsWith("content://") || value.length > 8192 || '?' in value || '#' in value) return null
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            val authority = uri.rawAuthority ?: return null
            if (authority == "media") {
                val match = audio.matchEntire(uri.rawPath) ?: return null
                val id = match.groupValues[2].toLongOrNull() ?: return null
                return TrackFileId(authority, match.groupValues[1] + "/" + id)
            }
            if (authority !in providers || !document.matches(uri.rawPath)) return null
            // Folder imports and explicit single-file imports use different
            // URIs for the same provider document ID. Decode only that segment.
            val id = URI("/" + uri.rawPath.substringAfterLast('/')).path.drop(1)
            if (id.isBlank() || id.endsWith('/') || id.endsWith(':') || id.any(Char::isISOControl) ||
                id.contains('\uFFFD') || id.split('/').any { it == ".." || it == "." }) return null
            return TrackFileId(authority, id)
        }
    }
}

internal data class TrackFileStamp(
    val device: Long, val inode: Long, val bytes: Long, val modified: Long, val nanos: Long
)

internal fun matchesLocalAudio(name: String, mime: String): Boolean {
    if (name.isBlank()) return false
    val type = mime.lowercase()
    if (type.startsWith("audio/") || type == "application/ogg") return true
    return type in setOf("", "application/octet-stream", "video/webm", "video/mp4") &&
        name.substringAfterLast('.', "").lowercase() in audioExtensions
}

/** References to the same *proven* file can occur in an imported folder,
 * the library and a device queue. Identical titles are never proof. */
internal fun MusicBook.fileReferences(ids: Set<TrackFileId>): Set<String> = buildSet {
    for (row in tracks) if (TrackFileId.read(row.uri) in ids) add(row.uri)
    for (row in preview) if (TrackFileId.read(row.uri) in ids) add(row.uri)
}
