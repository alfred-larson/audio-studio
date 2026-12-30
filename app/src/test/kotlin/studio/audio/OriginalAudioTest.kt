package studio.audio

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.util.Base64

fun main() {
    check(audioKbps(0) == null && audioKbps(-1) == null)
    check(audioKbps(127_010) == 127 && audioKbps(127_999) == 128 && audioKbps(319_999) == 320)
    check("ext=m4a" !in AUDIO_FORMATS && "bestaudio" in AUDIO_FORMATS)
    check(AUDIO_ORDER.startsWith("lang,abr,"))

    fun stream(name: String, rate: String) = OriginalAudio.read(
        """{"streams":[{"codec_name":"$name","bit_rate":"$rate"}],"format":{"bit_rate":"9800000"}}"""
    )
    val jpeg = byteArrayOf(-1, -40, -1, -39)
    val cover = oggCover(jpeg, 128, 256) ?: error("No picture")
    DataInputStream(ByteArrayInputStream(Base64.getDecoder().decode(cover))).use { data ->
        check(data.readInt() == 3)
        check(String(ByteArray(data.readInt()).also(data::readFully)) == "image/jpeg")
        check(data.readInt() == 0 && data.readInt() == 128 && data.readInt() == 256)
        check(data.readInt() == 24 && data.readInt() == 0)
        check(ByteArray(data.readInt()).also(data::readFully).contentEquals(jpeg))
        check(data.read() == -1)
    }
    check(oggCover(jpeg, -1, 21) == null && oggCover(byteArrayOf(1, 2, 3), 9, 9) == null)
    check(stream("opus", "N/A").description == "Opus")
    check(stream("aac", "127999").description == "AAC · 128 кбит/с")
    for ((codec, format) in listOf(
        "aac" to ExportFormat.M4A, "opus" to ExportFormat.OPUS, "mp3" to ExportFormat.MP3,
        "alac" to ExportFormat.ALAC, "flac" to ExportFormat.FLAC, "vorbis" to ExportFormat.OGG
    )) {
        val audio = stream(codec, "320000")
        check(audio.format == format && audio.kbps == 320)
        val tags = TrackTags(title = "Sample", artist = "Studio")
        val src = File("staging input.bin")
        val dest = File("audio." + format.extension)
        val args = audio.arguments(src, dest, tags, File("cover.jpg"), cover)
        check(args.last() == dest.absolutePath && args[args.indexOf("-i") + 1] == src.absolutePath)
        check("0:a:0" in args && "title=Sample" in args && "artist=Studio" in args)
        check(args.windowed(2).contains(listOf("-c:a", "copy")))
        check(args.none { it in setOf("-b:a", "-q:a", "-ar", "-ac") })
        check(("attached_pic" in args) == format.canEmbedCover)
        check(("METADATA_BLOCK_PICTURE=$cover" in args) == !format.canEmbedCover)
        val plain = audio.arguments(src, dest, tags, null, null)
        check("attached_pic" !in plain && plain.none { it.startsWith("METADATA_BLOCK_PICTURE=") })
    }
    check(runCatching { stream("unknown", "128000") }.isFailure)
    check(runCatching { OriginalAudio.read("""{"streams":[]}""") }.isFailure)
    println("Original audio selection, metadata, stream copy and bitrate OK")
}
