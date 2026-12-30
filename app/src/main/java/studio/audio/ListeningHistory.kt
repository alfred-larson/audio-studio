package studio.audio

import org.json.JSONArray
import org.json.JSONObject

/** A bounded list of IDs of saved library entries. No timestamps, play counts,
 * text searches, external shares or raw network addresses are recorded. */
internal data class ListeningHistory(
    val enabled: Boolean = true,
    val ids: List<String> = emptyList()
) {
    companion object {
        const val LIMIT = 40
        fun read(text: String?, saved: Set<String>): ListeningHistory {
            val root = text?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?: return ListeningHistory()
            if (!root.optBoolean("enabled", true)) return ListeningHistory(false)
            val array = root.optJSONArray("ids") ?: return ListeningHistory()
            val found = linkedSetOf<String>()
            for (i in 0 until array.length()) {
                val id = array.optString(i)
                if (id in saved && valid(id)) found.add(id)
                if (found.size == LIMIT) break
            }
            return ListeningHistory(ids = found.toList())
        }

        private fun valid(id: String) = id.length in 1..8192 && (
            (id.startsWith("content://") && id.none { it == '?' || it == '#' }) ||
            (id.startsWith(PROJECT_REF) && projectIdPattern.matches(id.substring(PROJECT_REF.length))) ||
            id.startsWith(ARCHIVE_REF) || id.startsWith(SERVER_REF) || id.startsWith(DAV_REF) || id.startsWith(LINK_REF))
    }

    fun record(id: String?, saved: Set<String>): ListeningHistory {
        if (!enabled || id == null || id !in saved || !valid(id) || id == ids.firstOrNull()) return this
        return copy(ids = (listOf(id) + (ids - id)).take(LIMIT))
    }

    fun forget(id: String) = if (id !in ids) this else copy(ids = ids - id)

    fun serialize(): String = JSONObject().put("enabled", enabled)
        .put("ids", JSONArray(if (enabled) ids else emptyList<String>())).toString()
}

private val mediaId = Regex("""content://media/[\w-]+/audio/media/[0-9]+""")

private val linkId = Regex("""studio:link/[a-zA-Z0-9_-]{43}""")

/** Resume a mixed queue without importing its unsaved entries. A direct
 * HTTPS link only works while its opaque key still has a library entry.
 * Never persist a temporary external share as part of a preview queue. */
internal fun resumablePreview(items: List<LibraryTrack>, saved: Set<String> = emptySet()): Boolean =
    items.isNotEmpty() && items.all { item ->
        val id = item.uri
        !item.shared && id.length in 1..8192 && when {
            // Archive identifiers include the original filename, which can
            // contain a literal # or ?. ArchiveIndex encodes each path part.
            id.startsWith(ARCHIVE_REF) -> true
            '?' in id || '#' in id -> false
            mediaId.matches(id) || item.projectKey != null -> true
            id.startsWith(SERVER_REF) || id.startsWith(DAV_REF) -> true
            id.startsWith("content://") || linkId.matches(id) -> id in saved
            else -> false
        }
    }
