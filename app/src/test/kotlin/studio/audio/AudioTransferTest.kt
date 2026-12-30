package studio.audio

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.Buffer
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private val bytes = ByteArray(217003) { (it * 127 + it / 4096).toByte() }
private val original = "https://example.invalid/path/test.mp3?private=not-a-title".toHttpUrl()
private const val tag = "\"original-1\""

private fun body(part: ByteArray, expected: Long) = object : ResponseBody() {
    private val source = Buffer().write(part)
    override fun contentType() = "audio/mpeg".toMediaType()
    override fun contentLength() = expected
    override fun source() = source
}

private fun verify(mode: String, requests: Int, good: Boolean = false) {
    var count = 0
    var nextOffset = 0
    val latch = CountDownLatch(1)
    val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val attempt = count++
        check(request.url == original)
        check(request.header("Accept-Encoding") == "identity")
        val resume = attempt > 0
        check(request.header("If-Range") == if (resume) tag else null)
        check(request.header("Range") == if (resume) "bytes=$nextOffset-" else null)
        if (attempt == 1 && mode == "offline") throw IOException()
        val start = nextOffset
        val end = when {
            mode == "ok" || mode == "unknown" || (resume && mode != "limit") -> bytes.size
            else -> start + 31043
        }
        nextOffset = end
        val length = (bytes.size - start).toLong()
        val response = Response.Builder().request(request)
            .protocol(Protocol.HTTP_1_1)
            .message("test")
            .code(when {
                mode == "forbidden" -> 403
                !resume || mode == "ignored" -> 200
                else -> 206
            })
            .body(body(bytes.copyOfRange(start, end), when {
                mode == "unknown" -> -1
                mode == "size" && resume -> length + 4
                else -> length
            }))
            .header("Accept-Ranges", if (mode == "no") "none" else "bytes")
            .header("ETag", when {
                mode == "weak" -> "W/$tag"
                mode == "change" && resume -> "\"other\""
                else -> tag
            })
        if (resume) {
            val from = if (mode == "gap") start + 10 else start
            response.header("Content-Range", "bytes $from-${bytes.lastIndex}/${bytes.size}")
            if (mode == "compressed") response.header("Content-Encoding", "gzip")
        }
        latch.countDown()
        response.build()
    }.build()
    AudioTransfer(client).use { audio ->
        val killer = if (mode == "cancel") thread {
            check(latch.await(2, TimeUnit.SECONDS))
            Thread.sleep(25)
            audio.cancel()
        } else null
        val result = runCatching {
            val name = audio.open(original, "Название")
            check(name == "Название.mp3")
            check(audio.read() == bytes[0].toInt())
            byteArrayOf(bytes[0]) + audio.readBytes()
        }
        killer?.join()
        if (good) check(result.getOrThrow().contentEquals(bytes))
        else {
            val error = result.exceptionOrNull() ?: error("Expected failure for $mode")
            check(error is IOException || error is IllegalArgumentException || error is IllegalStateException)
            check("not-a-title" !in error.message.orEmpty())
        }
        check(count == requests) { "$mode expected $requests requests but got $count" }
    }
}

private fun indexLookup(mode: String) {
    var count = 0
    val start = bytes.size - 2508
    val wanted = bytes.copyOfRange(start, bytes.size)
    val noRange = mode in listOf("small", "weak", "not-advertised")
    val client = OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.request()
        check(r.url == original && r.header("User-Agent") == "AudioStudio-Test")
        check(r.header("Accept-Encoding") == "identity")
        val response = Response.Builder().request(r)
            .protocol(Protocol.HTTP_1_1).message("test").header("ETag", tag)
        if (++count == 1) {
            check(r.header("Range") == null)
            if (mode == "weak") response.header("ETag", "W/$tag")
            if (mode != "not-advertised") response.header("Accept-Ranges", "bytes")
            response.code(200).body(body(bytes, bytes.size.toLong())).build()
        } else {
            check(!noRange && count == 2)
            check(r.header("Range") == "bytes=$start-" && r.header("If-Range") == tag)
            if (mode == "io") throw IOException()
            if (mode == "changed") response.header("ETag", "\"three\"")
            if (mode == "compressed") response.header("Content-Encoding", "gzip")
            val offset = if (mode == "range") start - 1 else start
            val n = wanted.size.toLong()
            val data = if (mode == "short") wanted.copyOf(107) else wanted
            response.header("Content-Range", "bytes $offset-${bytes.lastIndex}/${bytes.size}")
                .code(if (mode == "whole") 200 else 206)
                .body(body(data, if (mode == "length") n - 1 else n)).build()
        }
    }.build()
    AudioTransfer(client, "AudioStudio-Test").use { audio ->
        audio.open(original, null)
        check(audio.read() == bytes[0].toInt())
        check(audio.readIndex(-1) == null && audio.readIndex(audio.length) == null)
        val result = audio.readIndex(if (mode == "small") 1L else start.toLong())
        if (mode == "ok") check(wanted.contentEquals(result)) else check(result == null)
        check(audio.readBytes().contentEquals(bytes.copyOfRange(1, bytes.size)))
        check(count == if (noRange) 1 else 2)
    }
}

fun main() {
    verify("ok", 1, true)
    verify("unknown", 1, true)
    verify("resume", 2, true)
    verify("offline", 3, true)
    for (mode in listOf("forbidden", "weak", "no", "cancel")) verify(mode, 1)
    for (mode in listOf("change", "gap", "ignored", "compressed", "size")) verify(mode, 2)
    verify("limit", 3)
    for (mode in listOf("ok", "weak", "small", "not-advertised", "io", "whole", "compressed",
        "changed", "range", "short", "length")) indexLookup(mode)
    println("AudioTransfer: 14 resume and 11 index cases, byte-perfect main transfer even on range rejection")
}
