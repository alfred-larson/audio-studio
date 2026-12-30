package studio.audio

import kotlinx.coroutines.*
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

fun main() = runBlocking {
    val root = Files.createTempDirectory("audio-offline").toFile()
    try {
        val dir = File(root, "songs")
        val key = offlineKey("studio:server/fake/../../not-a-path")
        val other = offlineKey("studio:link/current")
        val bytes = Random(2135).nextBytes(2_734_417)
        val store = OfflineFiles(dir)
        check(store.scan().isEmpty())
        check(other != key && key.matches(Regex("[a-f0-9]{64}")))
        for (invalid in listOf("", "abc", "/root", "../$key", "0".repeat(65), key.uppercase())) {
            check(runCatching { store.remove(invalid) }.isFailure)
            check(runCatching { store.save(invalid, null) { error("invalid key reached network") } }
                .exceptionOrNull() is IllegalArgumentException)
        }
        var progress = 0L
        val expected = bytes.size.toLong()
        val written = store.save(key, null) { file ->
            store.receive(file, bytes.inputStream(), expected) { read, total ->
                check(read in (progress + 1)..expected && total == expected)
                progress = read
                check(store.find(key, expected) == null)
            }
        }
        check(written == expected && progress == expected)
        fun intact() {
            check(store.find(key, expected)!!.readBytes().contentEquals(bytes))
            check(dir.listFiles()!!.none { it.extension == "part" })
        }
        intact()
        check(store.find(key, expected - 1) == null)
        for ((length, data) in listOf(expected + 1 to bytes, expected - 10 to bytes,
            0L to byteArrayOf(), -1L to byteArrayOf())) {
            val result = runCatching {
                store.save(key, null) { tmp -> store.receive(tmp, data.inputStream(), length) { _, _ -> } }
            }
            check(result.isFailure)
            intact()
        }
        var hits = 0
        val full = OfflineFiles(dir) { if (++hits <= 2) OFFLINE_RESERVE + 1_500_000L else OFFLINE_RESERVE }
        check(runCatching {
            full.save(key, null) { tmp -> full.receive(tmp, bytes.inputStream(), -1L) { _, _ -> } }
        }.isFailure)
        check(hits == 3)
        intact()
        check(runCatching {
            store.save(key, null) { tmp ->
                tmp.writeBytes(bytes)
                error("failed verification")
            }
        }.isFailure)
        intact()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            store.save(key, null) { tmp ->
                store.receive(tmp, bytes.inputStream(), -1L) { read, _ ->
                    if (read > expected / 3) awaitCancellation()
                }
            }
        }
        check(job.isActive)
        job.cancelAndJoin()
        intact()
        val current = File(root, "original.input")
        current.writeBytes(bytes)
        check(store.save(other, current) { error("unexpected second request") } == expected)
        val same = checkNotNull(store.find(other, expected))
        check(Files.isSameFile(current.toPath(), same.toPath()))
        check(current.delete())
        check(same.readBytes().contentEquals(bytes))
        val partial = File(dir, "$key.997.part").apply { writeText("interrupted") }
        val foreign = File(dir, "keep.part").apply { writeText("unrelated") }
        val empty = File(dir, offlineKey("empty") + ".audio").apply { createNewFile() }
        val reopened = OfflineFiles(dir)
        check(reopened.scan() == mapOf(key to expected, other to expected))
        check(!partial.exists() && !empty.exists() && foreign.exists())
        check(reopened.remove(key) && reopened.remove(key))
        check(reopened.find(key, expected) == null)
        val newSize = reopened.save(key, null) { file ->
            reopened.receive(file, ByteArrayInputStream(bytes), -1L) { _, _ -> }
        }
        check(newSize == expected)
        check(reopened.remove(other))
        check(reopened.scan() == mapOf(key to expected))
        println("Offline: atomic save, links after project deletion, size, cancellation, full disk, restart and cleanup OK")
    } finally { root.deleteRecursively() }
}
