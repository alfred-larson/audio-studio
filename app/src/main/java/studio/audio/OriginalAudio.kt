package studio.audio

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Base64
import org.json.JSONObject

/** Keep lossless streams when offered. For lossy streams rank the audio itself,
 * before the container or transport. abr is the audio rate, not video+audio. */
internal const val AUDIO_FORMATS = "bestaudio[acodec=flac]/bestaudio[acodec=alac]/bestaudio/best[height<=360]"
internal const val AUDIO_ORDER = "lang,abr,quality,asr,acodec,proto"

internal data class OriginalAudio(val format: ExportFormat, val codec: String, val kbps: Int?) {
    val description get() = listOfNotNull(codec, kbps?.let { (when (StudioLanguage.current) { StudioLanguage.EN -> "${it} kbps"; StudioLanguage.UK -> "${it} кбіт/с"; StudioLanguage.RU -> "${it} кбит/с" }) }).joinToString(" · ")

    companion object {
        fun read(probe: String): OriginalAudio {
            val stream = JSONObject(probe).getJSONArray("streams").getJSONObject(0)
            val (format, label) = when (stream.getString("codec_name")) {
                "opus" -> ExportFormat.OPUS to "Opus"
                "vorbis" -> ExportFormat.OGG to "Vorbis"
                "aac" -> ExportFormat.M4A to "AAC"
                "alac" -> ExportFormat.ALAC to "ALAC"
                "mp3" -> ExportFormat.MP3 to "MP3"
                "flac" -> ExportFormat.FLAC to "FLAC"
                "pcm_u8", "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "pcm_f64le" -> ExportFormat.WAV to "PCM"
                "pcm_s8", "pcm_s16be", "pcm_s24be", "pcm_s32be" -> ExportFormat.AIFF to "PCM"
                else -> error(localText("Неизвестный аудиокодек. Сохранить исходное качество не удалось.", "Unknown audio codec. Couldn’t save at the original quality.", "Невідомий аудіокодек. Не вдалося зберегти у вихідній якості."))
            }
            return OriginalAudio(format, label, audioKbps(stream.optInt("bit_rate")))
        }
    }

    /** Repackage packets, even if the original file was a WebM or included video. */
    fun arguments(source: File, output: File, tags: TrackTags, cover: File?, picture: String?): List<String> = buildList {
        val embedded = cover?.takeIf { format.canEmbedCover }
        addAll(listOf("-hide_banner", "-loglevel", "error", "-nostdin", "-y",
            "-protocol_whitelist", "file", "-i", source.absolutePath))
        if (embedded != null) addAll(listOf("-protocol_whitelist", "file", "-i", embedded.absolutePath))
        addAll(listOf("-map", "0:a:0", "-map_metadata", "-1", "-map_chapters", "-1", "-c:a", "copy"))
        addAll(tags.arguments())
        if (embedded != null) {
            addAll(listOf("-map", "1:v:0", "-c:v", "copy", "-disposition:v", "attached_pic"))
        } else if (picture != null && (format == ExportFormat.OPUS || format == ExportFormat.OGG)) {
            addAll(listOf("-metadata:s:a:0", "METADATA_BLOCK_PICTURE=$picture"))
        }
        if (format.extension == "m4a") addAll(listOf("-movflags", "+faststart"))
        if (format == ExportFormat.MP3) addAll(listOf("-id3v2_version", "3"))
        add(output.absolutePath)
    }
}

internal fun audioKbps(bitsPerSecond: Int): Int? =
    bitsPerSecond.takeIf { it >= 1000 }?.let { ((it.toLong() + 500) / 1000).toInt() }

// Opus and Vorbis carry cover art in a base64-encoded FLAC picture block.
internal fun oggCover(jpeg: ByteArray, width: Int, height: Int): String? {
    if (jpeg.size !in 3..1_048_576 || width !in 1..8192 || height !in 1..8192 ||
        jpeg[0] != 0xff.toByte() || jpeg[1] != 0xd8.toByte()) return null
    val block = ByteArrayOutputStream(jpeg.size + 64)
    DataOutputStream(block).use { out ->
        out.writeInt(3) // front cover
        out.writeInt(10)
        out.writeBytes("image/jpeg")
        out.writeInt(0)
        out.writeInt(width)
        out.writeInt(height)
        out.writeInt(24)
        out.writeInt(0)
        out.writeInt(jpeg.size)
        out.write(jpeg)
    }
    return Base64.getEncoder().encodeToString(block.toByteArray())
}
