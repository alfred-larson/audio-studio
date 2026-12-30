package studio.audio

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.Locale

/** Resolve existing saved tracks from 6.23. Never used for new searches. */
internal object ArchiveIndex {
    private val base = "https://archive.org/".toHttpUrl()
    private val idPattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,255}")
    private val audio = listOf("mp3", "ogg", "opus", "m4a", "aac", "flac", "wav", "aiff")

    private fun validPath(file: String): Boolean {
        return file.length in 3..1024 && file.none { it.isISOControl() || it == '\\' } &&
            file.split('/').none { it.isBlank() || it == "." || it == ".." } &&
            file.substringAfterLast('.', "").lowercase(Locale.ROOT) in audio
    }

    fun streamUrl(key: String): HttpUrl? {
        if (!key.startsWith(ARCHIVE_REF)) return null
        val path = key.removePrefix(ARCHIVE_REF)
        val id = path.substringBefore('/')
        val file = path.substringAfter('/', "")
        if (!idPattern.matches(id) || !validPath(file)) return null
        return base.newBuilder().addPathSegment("download").addPathSegment(id).apply {
            for (part in file.split('/')) addPathSegment(part)
        }.build()
    }
}
