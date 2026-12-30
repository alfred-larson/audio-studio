package studio.audio

import org.json.JSONObject

/** Only these fields travel to a newly encoded file. Keep private source
 * addresses, provider IDs, comments and paths out of exported metadata. */
internal data class TrackTags(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val year: String = "",
    val number: String = "",
    val includeCover: Boolean = true,
    val coverKey: String? = null
) {
    companion object {
        const val MAX_TEXT = 180
        private val links = Regex("(?i)[a-z][a-z0-9+.-]{0,20}://\\S+")
        private val controls = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069\\s]+")
        private val date = Regex("[0-9]{4}")
        private val sequence = Regex("[0-9]{1,5}(/[0-9]{1,5})?")
        private fun text(raw: String): String = raw.take(2048).replace(links, "")
            .replace(controls, " ").trim().take(MAX_TEXT).trimEnd { it.isHighSurrogate() || it.isWhitespace() }

        fun validYear(value: String) = value.isEmpty() || (date.matches(value) && value != "0000")

        fun validNumber(value: String): Boolean {
            if (value.isEmpty()) return true
            if (!sequence.matches(value)) return false
            val track = value.substringBefore('/').toInt()
            val total = value.substringAfter('/', "65535").toInt()
            return track in 1..total && total <= 65535
        }

        fun read(data: JSONObject?) = data?.let {
            TrackTags(it.optString("title"), it.optString("artist"), it.optString("album"),
                it.optString("year"), it.optString("number"), it.optBoolean("art", true),
                if (it.has("cover")) it.optString("cover") else null).cleaned()
        }
    }

    fun cleaned() = TrackTags(text(title), text(artist), text(album),
        year.takeIf(::validYear).orEmpty(), number.takeIf(::validNumber).orEmpty(),
        includeCover && (coverKey == null || coverId(coverKey) != null),
        if (includeCover) coverId(coverKey) else null)

    fun json() = JSONObject().also {
        val tags = cleaned()
        it.put("title", tags.title)
        it.put("artist", tags.artist)
        it.put("album", tags.album)
        it.put("year", tags.year)
        it.put("number", tags.number)
        it.put("art", tags.includeCover)
        tags.coverKey?.let { key -> it.put("cover", key) }
    }

    fun arguments(): List<String> = buildList {
        val tags = cleaned()
        fun field(name: String, value: String) {
            if (value.isNotEmpty()) {
                add("-metadata")
                add("$name=$value")
            }
        }
        field("title", tags.title)
        field("artist", tags.artist)
        field("album", tags.album)
        field("date", tags.year)
        field("track", tags.number)
    }
}

internal val ExportFormat.canTag get() = when (this) {
    ExportFormat.MP3, ExportFormat.M4A, ExportFormat.FLAC, ExportFormat.ALAC,
    ExportFormat.OGG, ExportFormat.OPUS, ExportFormat.WAV -> true
    else -> false
}

internal val ExportFormat.canEmbedCover get() = when (this) {
    ExportFormat.MP3, ExportFormat.M4A, ExportFormat.FLAC, ExportFormat.ALAC -> true
    else -> false
}
