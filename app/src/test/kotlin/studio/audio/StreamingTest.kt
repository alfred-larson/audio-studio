package studio.audio

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

private fun testEnvelope() {
    val pcm = File.createTempFile("growing", ".pcm")
    try {
        pcm.outputStream().use { out ->
            val block = ByteBuffer.allocate(2048 * 8).order(ByteOrder.LITTLE_ENDIAN)
            repeat(2048) { block.putFloat(.75f).putFloat(-.25f) }
            repeat(280) { out.write(block.array()) }
        }
        val wave = StreamWaveform()
        for (frames in listOf(1L, 7L, 32L, 63L, 1111L, 131072L, 131073L, 270004L, 533117L)) {
            val result = wave.read(pcm, frames) {}
            check(result.size in 3..4096 * 3 && result.size % 3 == 0)
            for (i in result.indices step 3) {
                check(result[i] == .75f && result[i + 1] == -.25f)
                check(abs(result[i + 2] - sqrt(.3125f)) < .000001f)
            }
        }
    } finally {
        pcm.delete()
    }
}

private fun testMetadata() {
    // ID3, MPEG-1 stereo, Info frame count and size, encoder delay and padding.
    val header = ByteBuffer.allocate(640)
        .put("ID3".toByteArray()).put(byteArrayOf(4, 0, 0, 0, 0, 0, 36))
        .apply { position(46) }.putInt(0xfffb9400.toInt()).apply { position(82) }
        .put("Info".toByteArray()).putInt(15).putInt(1876).putInt(1081152)
        .apply { position(202) }.put("Lavc".toByteArray()).apply { position(223) }
        .put(byteArrayOf(0x24, 0x02, 0x40)).array()
    fun probe(bytes: ByteArray, length: Long): Long? {
        val input = ByteArrayInputStream(bytes).buffered(16)
        val count = mp3Samples(input, length)
        check(input.readBytes().contentEquals(bytes))
        return count
    }
    check(probe(header, 1081198) == 2160000L)
    check(probe(header, -1) == 2160000L)
    check(probe(header, 2081198) == null)
    for (n in 0..225) check(probe(header.copyOf(n), -1) == null)
    check(probe(ByteArray(1024), -1) == null)
    header[6] = 127
    check(probe(header, -1) == null)
}

private fun testLinksAndErrors() {
    val link = checkNotNull(audioLink(" https://test.example/audio/test%20one.mp3?key=private#token "))
    check(link.audioName("mpeg") == "test one.mp3")
    check(audioLink("https://test.example/read?k=v")?.audioName("flac") == "Аудиопоток.flac")
    for (invalid in listOf("https://", "ftp://test.example/test.mp3", "http://test.example/test.mp3",
        "https://user:pass@test.example/test.mp3", "https://test.example/playlist.M3U8?t=1",
        "file:///test.wav", "https://test.example/page.html", "https://test.example/\nsecond")) {
        check(audioLink(invalid) == null)
    }
    val transfer = youtubeRefusal("ERROR: unable to download video data: HTTP Error 403: Forbidden")!!
    val details = youtubeRefusal("Unable to download API page: HTTP Error 403: Forbidden")!!
    check(transfer.contains("передаче файла") && details.contains("данных о записи"))
    check(youtubeRefusal("Response code: 403")!!.contains("отклонил запрос"))
    check(youtubeRefusal("HTTP Error 404") == null)
    check(youtubeRefusal("id_403") == null)
}

fun main() {
    testEnvelope()
    testMetadata()
    testLinksAndErrors()
    println("Streaming envelope, MP3 padding, links and HTTP errors OK")
}
