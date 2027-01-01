package studio.audio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.EOFException
import java.io.File
import java.nio.file.Files
import javax.net.ssl.SSLHandshakeException

class MediaRetryTest {
    @Test fun resolveAndSaveRetryOnceForTransientErrorsAcrossAllCatalogues() = runBlocking {
        val folder = Files.createTempDirectory("audio-retry").toFile()
        try {
            for (provider in SearchSite.entries) for (directory in listOf(null, folder)) {
                for (detail in listOf("HTTP Error 502: Bad Gateway", "HTTP/1.1 503", "HTTP 408", "timeout",
                    "connection failed", "Connection reset by peer", "IncompleteRead", "Remote end closed connection")) {
                    var calls = 0
                    var retries = 0
                    val result = mediaTransfer(directory, { retries++ }, retryDelay = 0) {
                        if (calls++ == 0) error("${provider.label} $detail")
                        "ok"
                    }
                    check(result == "ok" && calls == 2 && retries == 1)
                }
            }
            var calls = 0
            val failed = runCatching { mediaTransfer(folder, retryDelay = 0) { calls++; throw EOFException() } }
            check(failed.isFailure && calls == 2)
        } finally { folder.deleteRecursively() }
    }

    @Test fun terminalErrorsAndAccessRestrictionsNeverRepeat() = runBlocking {
        val messages = listOf("HTTP Error 401", "HTTP Error 429", "HTTP 404", "HTTP Error 403",
            "HTTP 503 Retry-After: 120", "rate limited HTTP 429\nconnection reset", "private track timeout",
            "SoundCloud preview only", "Bandcamp track unavailable", "no space left", "metadata 50341289",
            "HTTP Error 500\nSign in to confirm your age", "HTTP Error 502\ncertificate verify failed")
        for (error in messages.map(::IllegalStateException) + SSLHandshakeException("connection failed")) {
            var calls = 0
            val failed = runCatching { mediaTransfer(retryDelay = 0) { calls++; throw error } }
            check(failed.exceptionOrNull() === error && calls == 1) { error.message.orEmpty() }
        }
    }

    @Test fun aFragmentManifestAloneIsNotAudioAndCancellationStopsASecondAttempt() = runBlocking {
        val directory = Files.createTempDirectory("media-attempt").toFile()
        try {
            val partial = File(directory, "raw.m4a.part")
            val manifest = File(directory, "raw.m4a.ytdl").apply { writeText("0") }
            var n = 0
            mediaTransfer(directory, retryDelay = 0) {
                if (n++ == 0) error("HTTP 502")
                check(!manifest.exists())
                partial.writeBytes(byteArrayOf(12))
            }
            val result = runCatching { mediaTransfer(directory, retryDelay = 0) { n++; error("HTTP 503") } }
            check(n == 3 && result.isFailure && partial.length() == 1L)
            val retry = CompletableDeferred<Unit>()
            val task = launch {
                mediaTransfer(renewing = { retry.complete(Unit) }, retryDelay = 30_000L) { n++; error("timeout") }
            }
            withTimeout(1_000L) { retry.await() }
            task.cancelAndJoin()
            check(n == 4 && task.isCancelled)
        } finally { directory.deleteRecursively() }
    }
}
