package studio.audio

import org.json.JSONArray
import org.json.JSONObject

enum class ExportFormat(private val caption: StudioLabel, val extension: String) {
    AUTO(StudioLabel("Автоматически", "Automatic", "Автоматично"), "wav"),
    MP3(StudioLabel("MP3"), "mp3"),
    AAC(StudioLabel("AAC"), "aac"),
    M4A(StudioLabel("M4A AAC"), "m4a"),
    FLAC(StudioLabel("FLAC"), "flac"),
    WAV(StudioLabel("WAV"), "wav"),
    OGG(StudioLabel("OGG Vorbis"), "ogg"),
    OPUS(StudioLabel("Opus"), "opus"),
    ALAC(StudioLabel("ALAC"), "m4a"),
    AIFF(StudioLabel("AIFF"), "aiff");

    val title: String get() = caption.text
}

enum class RenderPolicy(private val caption: StudioLabel) {
    FLOAT_RAW(StudioLabel("Свободный Float32", "Unrestricted Float32", "Float32 без обмежень")),
    TRANSPARENT(StudioLabel("Без искажений", "Prevent clipping", "Захист від кліпінгу")),
    RAW(StudioLabel("Без коррекции", "No adjustment", "Без корекції"));

    val title: String get() = caption.text
}

data class ExportOptions(
    val format: ExportFormat = ExportFormat.AUTO,
    val bitrate: Int = 320,
    val bits: Int = 24,
    val rate: Int = 48000,
    val quality: Int = 8,
    val compression: Int = 8,
    val renderPolicy: RenderPolicy = RenderPolicy.TRANSPARENT
)

internal fun JSONArray.readDspParams() = restoredParams(length(), ::getDouble)

enum class RepeatMode(private val caption: StudioLabel) {
    OFF(StudioLabel("Остановить в конце", "Stop at end", "Зупинити в кінці")), TRACK(StudioLabel("Повтор трека", "Repeat track", "Повтор треку")), PLAYLIST(StudioLabel("Плейлист по кругу", "Repeat playlist", "Повтор плейлиста"));

    val title: String get() = caption.text

    companion object {
        fun restore(name: String?, legacyLoop: Boolean): RepeatMode =
            if (name == "SELECTION") PLAYLIST else entries.firstOrNull { it.name == name } ?: if (legacyLoop) TRACK else OFF
    }
}

internal data class SavedSession(
    val name: String,
    val original: String,
    val pcm: String,
    val start: Long,
    val end: Long,
    val cursor: Long,
    val params: DoubleArray,
    val repeat: RepeatMode,
    val bypass: Boolean,
    val keepTail: Boolean,
    val options: ExportOptions,
    val bpm: Double = 0.0,
    val anchor: Double = 0.0,
    val magnetic: Boolean = false,
    val notes: ClipNotes = ClipNotes(),
    val track: String? = null,
    val projectId: String? = null,
    val tags: TrackTags? = null,
    val removeInside: Boolean = false,
    val stems: StemMix? = null
)

/** Wire format shared by the last open editor and named local projects. */
internal fun encodeSession(session: SavedSession): JSONObject {
    val parameters = JSONArray()
    session.params.forEach { parameters.put(it) }

    return JSONObject().apply {
        put("version", 2)
        session.stems?.let { put("stems", it.json()) }
        session.tags?.let { put("export_tags", it.json()) }
        session.notes.json()?.let { put("notes", it) }
        session.track?.let { put("track", it) }
        session.projectId?.let { put("project_id", it) }
        if (session.bpm > 0.0) {
            put("bpm", session.bpm)
            put("beat_origin", session.anchor)
            put("snap", session.magnetic)
        }
        put("name", session.name)
        put("original", session.original)
        put("pcm", session.pcm)
        put("start", session.start)
        put("end", session.end)
        if (session.removeInside) put("remove_inside", true)
        put("cursor", session.cursor)
        put("params", parameters)
        put("loop", session.repeat == RepeatMode.TRACK)
        put("repeat", session.repeat.name)
        put("bypass", session.bypass)
        put("tail", session.keepTail)
        put("format", session.options.format.name)
        put("bitrate", session.options.bitrate)
        put("bits", session.options.bits)
        put("rate", session.options.rate)
        put("quality", session.options.quality)
        put("compression", session.options.compression)
        put("render_policy", session.options.renderPolicy.name)
    }
}

internal fun decodeSession(json: JSONObject, frames: Long): SavedSession {
    require(json.getInt("version") == 2 && frames > 0L)
    val params = json.getJSONArray("params").readDspParams()
    val inside = json.optBoolean("remove_inside")
    val start = json.getLong("start").coerceIn(0L, if (inside) frames else frames - 1)
    val end = json.getLong("end").coerceIn(if (inside) start else start + 1, frames)
    val selection = TrimSelection(frames, start, end, inside && end - start < frames)
    val repeat = RepeatMode.restore(json.optString("repeat"), json.optBoolean("loop", false))

    return SavedSession(
        name = json.getString("name"),
        projectId = json.optString("project_id").takeIf { it.isNotBlank() },
        tags = TrackTags.read(json.optJSONObject("export_tags")),
        stems = StemMix.read(json.optJSONObject("stems"), frames),
        notes = ClipNotes.read(json.optJSONObject("notes"), frames),
        track = if (json.has("track")) json.optString("track") else null,
        original = json.optString("original"),
        pcm = json.optString("pcm"),
        start = start,
        end = end,
        removeInside = selection.inside,
        // Older sessions in track repeat mode could point outside the saved selection.
        cursor = json.getLong("cursor").takeIf { it in selection.start..selection.end } ?: selection.start,
        params = params,
        repeat = repeat,
        bypass = json.optBoolean("bypass", false),
        keepTail = json.optBoolean("tail", true),
        bpm = json.optDouble("bpm", 0.0),
        anchor = json.optDouble("beat_origin", 0.0),
        magnetic = json.optBoolean("snap", false),
        options = ExportOptions(
            format = ExportFormat.valueOf(json.optString("format", "AUTO")),
            bitrate = json.optInt("bitrate", 320),
            bits = json.optInt("bits", 24),
            rate = json.optInt("rate", 48000),
            quality = json.optInt("quality", 8),
            compression = json.optInt("compression", 8),
            renderPolicy = RenderPolicy.valueOf(json.optString("render_policy", "TRANSPARENT"))
        )
    )
}

/** Match the millisecond precision of the numeric trim controls. */
fun formatTime(frames: Long): String {
    val safe = frames.coerceAtLeast(0L)
    val ms = safe / SAMPLE_RATE * 1000L + (safe % SAMPLE_RATE * 1000L + SAMPLE_RATE / 2) / SAMPLE_RATE
    val minutes = ms / 60000L
    val seconds = ms / 1000L % 60L
    val milliseconds = ms % 1000L

    return buildString(12) {
        append(minutes)
        append(':')
        if (seconds < 10) append('0')
        append(seconds)
        append('.')
        if (milliseconds < 100) append('0')
        if (milliseconds < 10) append('0')
        append(milliseconds)
    }
}
