package studio.audio

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.random.Random

private fun number(n: Int, safe: Boolean): ByteArray = ByteArray(4) { i ->
    ((n ushr ((3 - i) * if (safe) 7 else 8)) and if (safe) 127 else 255).toByte()
}

private fun field(name: String, payload: ByteArray, version: Int = 4, flags: Int = 0) =
    name.toByteArray() + number(payload.size, version == 4) + byteArrayOf(0, flags.toByte()) + payload

private fun tag(payload: ByteArray, version: Int = 4, flags: Int = 0): ByteArray =
    "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, flags.toByte()) +
        number(payload.size, true) + payload + byteArrayOf(0, 0, 0, 0, 0)

private fun sync(vararg rows: Pair<Int, String>, format: Int = 2, type: Int = 1): ByteArray {
    val result = ByteArrayOutputStream()
    val data = DataOutputStream(result)
    data.write(byteArrayOf(3, 'r'.code.toByte(), 'u'.code.toByte(), 's'.code.toByte(),
        format.toByte(), type.toByte(), 0))
    rows.forEach { (ms, row) ->
        data.write(row.toByteArray())
        data.writeByte(0)
        data.writeInt(ms)
    }
    return field("SYLT", result.toByteArray())
}

fun main() {
    val file = File.createTempFile("timed-words", ".input")
    try {
        val plain = field("USLT", byteArrayOf(3) + "rusdemo\u0000Проверка 1\r\nПроверка 2".toByteArray())
        val date = field("TDRC", byteArrayOf(3) + "2026-03-07T21:32\u0000".toByteArray())
        val picture = field("APIC", ByteArray(320_009))
        file.writeBytes(tag(picture + plain + date))
        check(Id3Text.year(file) == "2026")
        check(Id3Text.lyrics(file) == "Проверка 1\nПроверка 2")
        val version3 = field("TYER", byteArrayOf(1) + "2025".toByteArray(Charsets.UTF_16), 3)
        val wide = field("USLT", byteArrayOf(1) + "rus".toByteArray() +
            "\uFEFFописание\u0000Один\nДва".toByteArray(Charsets.UTF_16LE), 3)
        val ext3 = number(6, false) + ByteArray(6)
        file.writeBytes(tag(ext3 + field("TALB", ByteArray(501), 3) + version3 + wide, 3, 0x40))
        check(Id3Text.year(file) == "2025")
        check(Id3Text.lyrics(file) == "Один\nДва")
        val extended4 = number(6, true) + byteArrayOf(1, 0)
        val syllables = sync(350 to "Тест", 800 to " один", 1540 to "\nТест", 1700 to " два")
        file.writeBytes(tag(extended4 + plain + syllables + date, 4, 0x40))
        check(Id3Text.year(file) == "2026")
        val parsed = parseLyrics(checkNotNull(Id3Text.lyrics(file)))
        check(parsed.lines == listOf(
            Cue(350, "Тест один", listOf(WordMark(350, 0), WordMark(800, 5))),
            Cue(1540, "Тест два", listOf(WordMark(1540, 0), WordMark(1700, 5)))
        ))
        check(parsed.synced && parsed.indexAt(1400) == 0 && parsed.indexAt(1540) == 1)
        file.writeBytes(tag(sync(2501 to "Test-A", 4511 to "Test-B") + date))
        check(Id3Text.lyrics(file) == "[00:02.501]Test-A\n[00:04.511]Test-B")
        file.writeBytes(tag(field("TXXX", byteArrayOf(3) + "LYRICS\u0000[01:23.1]Test".toByteArray())))
        check(Id3Text.lyrics(file) == "[01:23.1]Test")
        file.writeBytes(tag(plain + sync(700 to "bad", 50 to "order")))
        check(Id3Text.lyrics(file) == "Проверка 1\nПроверка 2")
        val invalid = listOf(
            tag(plain + date, flags = 0x80), tag(plain + date, version = 5), tag(plain + date).copyOf(22),
            tag(sync(0 to "skip", format = 1)), tag(sync(0 to "skip", type = 7)),
            tag(sync(-1 to "negative")), tag(sync(1 to "Test").dropLast(1).toByteArray()),
            tag(field("USLT", byteArrayOf(3, 0, 0))), tag(field("USLT", ByteArray(690_000))),
            tag(field("TYER", byteArrayOf(0) + "0000".toByteArray())),
            tag(field("TDRC", byteArrayOf(0) + "2026".toByteArray(), flags = 8)),
            tag(field("TXXX", byteArrayOf(3) + "COMMENT\u0000ignore".toByteArray())),
            tag(field("USLT", byteArrayOf(3) + "eng\u0000instrumental".toByteArray())),
            tag(field("APIC", plain + date)), ByteArray(64)
        )
        invalid.forEach { bytes ->
            file.writeBytes(bytes)
            check(Id3Text.year(file) == null && Id3Text.lyrics(file) == null)
        }
        check(usableLyrics("x".repeat(4097)) == null)
        check(usableLyrics("x\n".repeat(5002)) == null)
        check(usableLyrics("\u0000\uFEFFHello\rWorld\u0000") == "Hello\nWorld")
        val random = Random(1977)
        repeat(750) {
            val payload = random.nextBytes(random.nextInt(1, 900))
            payload[0] = random.nextInt(5).toByte()
            file.writeBytes(tag(field(listOf("TDRC","TXXX","SYLT","USLT").random(random), payload)))
            Id3Text.year(file)
            Id3Text.lyrics(file)
        }
        println("ID3v2.3/4 dates, artwork skip, SYLT and USLT in UTF-8/16, line stamps, malformed and 750 random tags OK")
    } finally { file.delete() }
}
