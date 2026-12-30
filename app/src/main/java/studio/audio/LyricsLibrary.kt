package studio.audio

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

internal fun songInfo(audio: AudioSource, artwork: TrackArtwork): SongInfo =
    identifySong(audio.name, artwork.title, artwork.artist, audio.frames.toDouble() / SAMPLE_RATE)

internal class LyricsLibrary(context: Context, identity: String) {
    private val id = UUID.nameUUIDFromBytes(identity.toByteArray()).toString()
    private val file = AtomicFile(File(context.filesDir, "lyrics/$id.txt"))
    private val prefs = context.getSharedPreferences("lyrics", Context.MODE_PRIVATE)
    var reversed: Boolean
        get() = prefs.getBoolean("reverse_$id", false)
        set(value) { prefs.edit().putBoolean("reverse_$id", value).apply() }
    var automatic: Boolean
        get() = prefs.getBoolean("automatic", true)
        set(value) { prefs.edit().putBoolean("automatic", value).apply() }
    var correction: Int
        get() = prefs.getInt(id, 0)
        set(value) { prefs.edit().putInt(id, value).apply() }

    suspend fun cached() = withContext(Dispatchers.IO) {
        try { file.openRead().bufferedReader().use { it.readText() }.takeIf(::hasLyricsText) }
        catch (_: java.io.FileNotFoundException) { null }
    }

    suspend fun save(text: String) = withContext(Dispatchers.IO) {
        val stream = file.startWrite()
        try {
            stream.write(text.toByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    suspend fun automaticSearch(song: SongInfo, album: String?) = findAutomaticLyrics(song, ::text,
        byTitle = { title ->
            val field = "track_name=" + Uri.encode(title.take(200))
            val inAlbum = if (album.isNullOrBlank()) emptyList()
                else records(field + "&album_name=" + Uri.encode(album.trim().take(200)))
            inAlbum.ifEmpty { records(field) }
        }
    ) { title, artist -> candidates("$artist $title".trim()) }

    suspend fun search(query: String, duration: Double) = manualLyricsChoices(query, candidates(query), duration)

    // During disambiguation only ask for metadata, then fetch the chosen record.
    private suspend fun candidates(term: String) = records("q=" + Uri.encode(term.take(200)))

    private suspend fun records(query: String) = withContext(Dispatchers.IO) {
        val rows = JSONArray(request("v2/search?$query"))
        buildList {
            for (i in 0 until rows.length()) {
                val item = rows.getJSONObject(i)
                val synced = item.optBoolean("hasSyncedLyrics")
                val instrumental = !synced && !item.optBoolean("hasPlainLyrics")
                if (instrumental && !item.optBoolean("instrumental")) continue
                add(LyricsChoice(SongInfo(item.field("trackName"), item.field("artistName"),
                    item.optDouble("duration", 0.0)), item.field("albumName"), item.getLong("id"), synced, instrumental))
            }
        }
    }

    suspend fun text(choice: LyricsChoice) = withContext(Dispatchers.IO) {
        val item = JSONObject(request("get/${choice.id}"))
        check(item.getLong("id") == choice.id)
        item.field("syncedLyrics").takeIf(::hasLyricsText) ?: item.field("plainLyrics")
    }

    private fun JSONObject.field(key: String) = if (isNull(key)) "" else optString(key).trim()

    private fun request(path: String): String {
        val connection = URL("https://lrclib.net/api/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 7000
            connection.readTimeout = 9000
            connection.setRequestProperty("User-Agent", "AudioStudio/" + BuildConfig.VERSION_NAME + " (Android)")
            check(connection.responseCode == 200)
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }
}
