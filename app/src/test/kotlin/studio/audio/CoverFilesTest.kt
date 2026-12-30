package studio.audio

import java.io.File
import java.nio.file.Files
import org.json.JSONObject

fun main() {
    val root = Files.createTempDirectory("as-cover").toFile()
    try {
        val files = CoverFiles(root)
        val a = ByteArray(13781) { it.toByte() }.apply { this[0] = -1; this[1] = -40 }
        val b = a.copyOf().apply { this[457] = 9 }
        val original = files.store(a)
        val second = files.store(b)
        check(original != second && original.length == 64 && files.store(a) == original)
        check(root.listFiles()!!.size == 2 && files.read(original)!!.contentEquals(a))

        for (unsafe in listOf("", "A".repeat(64), "../" + original, original + "/x", "/tmp/file.jpg")) {
            check(files.read(unsafe) == null)
            val corrupt = TrackTags.read(JSONObject().put("art", true).put("cover", unsafe))!!
            check(!corrupt.includeCover && corrupt.coverKey == null)
        }
        check(runCatching { files.store(byteArrayOf(1, 2)) }.isFailure)
        check(runCatching { files.store(ByteArray(COVER_JPEG_LIMIT + 1)) }.isFailure)
        val tags = TrackTags("Обложка", coverKey = original)
        check(TrackTags.read(tags.json()) == tags)
        check(TrackTags.read(tags.copy(includeCover = false).json())!!.coverKey == null)
        check(!tags.arguments().toString().contains(original))
        val coverFile = File(root, "$original.jpg")
        coverFile.writeBytes(b)
        check(files.read(original) == null)
        check(files.store(a) == original && files.read(original)!!.contentEquals(a))

        File(root, "unrelated.jpg").writeBytes(b)
        File(root, "cover-interrupted.part").writeBytes(a)
        val now = System.currentTimeMillis()
        files.clean(emptySet(), now + 60_000L)
        check(root.listFiles()!!.size == 4)
        files.clean(setOf(original), now + 2 * 86400_000L)
        check(files.read(original)!!.contentEquals(a))
        check(files.read(second) == null && File(root, "unrelated.jpg").exists())
        check(root.listFiles()!!.size == 2)
        println("Covers: shared storage, checksums, bounds, damaged file repair, unreferenced cleanup and tag privacy OK")
    } finally {
        root.deleteRecursively()
    }
}
