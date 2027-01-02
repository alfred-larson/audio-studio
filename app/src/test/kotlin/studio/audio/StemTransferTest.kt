package studio.audio

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import studio.audio.stems.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class StemTransferTest {
    private val origin = "fa".repeat(32)
    private val schema get() = JSONObject().put("named_endpoints", JSONObject().put("/${Demucs.method}",
        JSONObject().put("parameters", JSONArray().apply {
            listOf("audio_path", "run_htdemucs", "run_spleeter").forEach {
                put(JSONObject().put("parameter_name", it))
            }
        }).put("returns", JSONArray().apply {
            Demucs.stems.forEach { put(JSONObject().put("label", it)) }
        }))).toString()
    private fun result() = JSONArray().apply {
        Demucs.stems.forEach { name ->
            put(JSONObject().put("path", "/tmp/gradio/${name}_1790000000000.wav")
                .put("url", "${Demucs.api}/file=/tmp/gradio/$name.wav"))
        }
        put(JSONObject.NULL).put("OK")
    }
    private class Server {
        val uploads = AtomicInteger()
        val submits = AtomicInteger()
        val gets = Collections.synchronizedList(mutableListOf<String>())
        var invalidSchema = false
        var quota = false
        var breakOther = false
        var missing = false
        var dropAck = false
        var dropUploadReply = false
        var dropBeforeBody = false
        var offline = false
        var skew = false
        var broken = false
    }
    private fun fake(s: Server): StemSpace = StemSpace(OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        check(req.url.host == Demucs.host && req.url.isHttps)
        check(req.header("Authorization") == null && req.header("Cookie") == null)
        val path = req.url.encodedPath
        var status = 200
        val bytes = when {
            path.endsWith("/info") -> (if (s.invalidSchema) "{}" else schema).toByteArray()
            path.endsWith("/upload") -> {
                s.uploads.incrementAndGet()
                check(req.method == "POST" && req.body!!.isOneShot())
                if (s.dropBeforeBody) throw java.net.ConnectException()
                val buf = Buffer()
                req.body!!.writeTo(buf)
                if (s.dropUploadReply) throw java.net.SocketTimeoutException()
                val text = buf.readUtf8()
                check("name=\"files\"" in text && "track.mp3" in text && "personal" !in text)
                "[\"/tmp/gradio/fixture/track.mp3\"]".toByteArray()
            }
            path.endsWith(Demucs.method) -> {
                s.submits.incrementAndGet()
                val buf = Buffer()
                req.body!!.writeTo(buf)
                val data = JSONObject(buf.readUtf8()).getJSONArray("data")
                check(data.length() == 3 && data.getBoolean(1) && !data.getBoolean(2))
                check(data.getJSONObject(0).getJSONObject("meta").getString("_type") == "gradio.FileData")
                if (s.dropAck) throw IOException("dropped response")
                "{\"event_id\":\"job-id\"}".toByteArray()
            }
            path.endsWith("job-id") -> {
                if (s.quota) "event: error\ndata: \"quota\"\n\n".toByteArray()
                else "event: heartbeat\r\ndata: null\r\n\r\nevent: complete\ndata: ${result()}\n\n".toByteArray()
            }
            else -> {
                val name = path.substringAfterLast('/').substringBefore('.')
                check(name in Demucs.stems)
                s.gets.add(name)
                if (s.breakOther && name == "other") status = 502
                if (s.missing) status = 410
                if (s.broken && name == "bass") byteArrayOf(0,1,2)
                else splitWav(if (s.skew && name == "bass") 4411 else 4410, Demucs.stems.indexOf(name) + 1)
            }
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("reply").code(status)
            .body(bytes.toResponseBody()).build()
    }.build())

    private suspend fun run(
        s: Server, packs: StemPacks, progress: Progress = {}, resumeOnly: Boolean = false,
        length: Int = 3, log: Journal = {}
    ) = StemTransfer(fake(s), packs) { s.offline }.run(origin, 4800, { dir ->
        File(dir, "personal.mp3").apply { writeBytes(ByteArray(length) { 1 }) }
    }, progress, log, resumeOnly)

    private fun scenario(block: suspend (Server, StemPacks) -> Unit) = runBlocking {
        val dir = Files.createTempDirectory("studio-net").toFile()
        try {
            block(Server(), StemPacks(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun oneUploadExactMappingAndSafeDiagnostics() = scenario { server, packs ->
        val log = Collections.synchronizedList(mutableListOf<String>())
        val key = run(server, packs) { log.add(it) }
        check(server.uploads.get() == 1 && server.submits.get() == 1 && server.gets.size == 4)
        val ready = packs.verify(key, origin, 4800)
        for (stem in Stem.entries)
            check(ready.track(stem).readBytes().contentEquals(splitWav(code = Demucs.stems.indexOf(stem.id) + 1)))
        check("heartbeat" in log && log.none { "personal" in it || "http" in it || "job-id" in it || "/tmp" in it })
        check(!packs.pending(origin).exists())
    }

    @Test fun changedFormStopsBeforeSending() = scenario { server, packs ->
        server.invalidSchema = true
        check(runCatching { run(server, packs) }.exceptionOrNull() is BadResult)
        check(server.uploads.get() == 0)
    }

    @Test fun reportsActualUploadAndDownloadAndAcknowledgementsInOrder() = scenario { server, packs ->
        val events = Collections.synchronizedList(mutableListOf<SplitProgress>())
        val length = 120_555
        run(server, packs, { events.add(it) }, length = length)
        val upload = events.filter { it.step == SplitStep.UPLOAD }
        check(upload.first().bytes == 0L && upload.first().total == length.toLong())
        check(upload.any { it.bytes in 1L until length.toLong() })
        check(upload.last().bytes == length.toLong() && upload.last().confirming)
        check(events.indexOf(upload.last()) < events.indexOfFirst { it.step == SplitStep.SUBMIT })
        check(events.any { it.step == SplitStep.SEPARATE && it.heartbeats > 0 })
        val downloads = events.filter { it.step == SplitStep.DOWNLOAD }
        check(downloads.any { it.bytes > 0 && it.count == 0 })
        check(downloads.zipWithNext().all { (a, b) -> a.bytes <= b.bytes && a.count <= b.count })
        check(downloads.last().bytes == 4L * splitWav().size && downloads.last().percent == 100)
    }

    @Test fun connectionFailureBeforeAndAfterSendingAreDistinct() = scenario { server, packs ->
        val events = Collections.synchronizedList(mutableListOf<SplitProgress>())
        server.offline = true
        check(runCatching { run(server, packs, { events.add(it) }) }.exceptionOrNull() is NoConnection)
        check(events.single().step == SplitStep.CHECK && server.uploads.get() == 0)
        server.offline = false
        server.dropBeforeBody = true
        check(runCatching { run(server, packs, { events.add(it) }) }.exceptionOrNull() is java.net.ConnectException)
        check(events.last().step == SplitStep.UPLOAD && events.last().bytes == 0L && server.uploads.get() == 1)
        server.dropBeforeBody = false
        server.dropUploadReply = true
        check(runCatching { run(server, packs, { events.add(it) }) }.exceptionOrNull() is java.net.SocketTimeoutException)
        check(events.last().confirming && server.submits.get() == 0 && server.uploads.get() == 2)
        check(packs.pendingJob(origin) == null)
    }

    @Test fun expiredResumeNeverFallsBackToSendingAudio() = scenario { server, packs ->
        val dir = packs.pending(origin).apply { mkdirs() }
        File(dir, "event.json").apply {
            writeText(JSONObject().put("event", "expired").toString())
            check(setLastModified(System.currentTimeMillis() - JOB_TTL - 10_000))
        }
        check(runCatching { run(server, packs, resumeOnly = true) }.exceptionOrNull() is ExpiredJob)
        check(server.uploads.get() == 0 && server.submits.get() == 0 && server.gets.isEmpty())
    }

    @Test fun quotaIsTerminalAndNeverResubmits() = scenario { server, packs ->
        server.quota = true
        check(runCatching { run(server, packs) }.exceptionOrNull() is SpaceQuota)
        check(server.uploads.get() == 1 && server.submits.get() == 1 && server.gets.isEmpty())
        check(packs.find(origin) == null && !packs.pending(origin).exists())
    }

    @Test fun lostAcknowledgementDoesNotAutomaticallyResubmit() = scenario { server, packs ->
        server.dropAck = true
        check(runCatching { run(server, packs) }.isFailure)
        check(server.uploads.get() == 1 && server.submits.get() == 1)
        check(!File(packs.pending(origin), "personal.mp3").exists())
    }

    @Test fun failedDownloadCanResumeWithOnlyOneGet() = scenario { server, packs ->
        server.breakOther = true
        val events = Collections.synchronizedList(mutableListOf<SplitProgress>())
        check(runCatching { run(server, packs, { events.add(it) }) }.isFailure)
        check(server.gets.count { it == "other" } == 2 && server.gets.size == 5)
        check(events.any { it.retrying } && events.last().count == 3)
        check(packs.pendingJob(origin) != null)
        check(packs.find(origin) == null)
        server.breakOther = false
        events.clear()
        val key = run(server, packs, { events.add(it) }, resumeOnly = true)
        check(events.none { it.step == SplitStep.UPLOAD })
        check(server.gets.size == 6 && server.gets.last() == "other")
        check(server.uploads.get() == 1 && server.submits.get() == 1)
        check(packs.find(origin) == key)
    }

    @Test fun expiredLinksAreNotPlayed() = scenario { server, packs ->
        server.missing = true
        check(runCatching { run(server, packs) }.exceptionOrNull() is HttpFailure)
        check(server.uploads.get() == 1 && server.submits.get() == 1 && packs.find(origin) == null)
    }

    @Test fun mismatchedDurationsAndBrokenAudioAreNeverPublished() = scenario { server, packs ->
        server.skew = true
        check(runCatching { run(server, packs) }.exceptionOrNull() is BadResult)
        check(packs.find(origin) == null)
        server.skew = false
        server.broken = true
        check(runCatching { run(server, packs) }.exceptionOrNull() is BadResult)
        check(packs.find(origin) == null)
    }

    @Test fun linksAreBoundToTheVerifiedSpaceAndOutputOrder() {
        for (url in listOf("https://example.org/file=x", "http://${Demucs.host}/file=x",
            "https://${Demucs.host}:3435/file=x", "${Demucs.api}/upload", "file:///tmp/a",
            "https://name@${Demucs.host}/file=x")) {
            check(runCatching { Demucs.checkedUrl(url) }.isFailure)
        }
        val duplicate = result()
        duplicate.put(1, duplicate.get(0))
        check(runCatching { Demucs.outputs(duplicate) }.isFailure)
        check(runCatching { Demucs.outputs(JSONArray()) }.isFailure)
    }
}
