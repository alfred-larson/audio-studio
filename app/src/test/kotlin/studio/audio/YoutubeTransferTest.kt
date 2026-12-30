package studio.audio

import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*

private suspend fun transferErrors(directory: File) {
    val denied = "ERROR: unable to download video data: HTTP Error 403: Forbidden"
    val guidance = " Use --cookies-from-browser or --cookies. See https://github.com/yt-dlp/yt-dlp/wiki/" +
        "FAQ#how-do-i-pass-cookies-to-yt-dlp ".repeat(12)
    val auth = "Sign in to confirm your age." + guidance
    check(youtubeIssue(auth)?.message?.contains("возраста") == true)
    check(youtubeIssue("Content warning: viewer discretion is advised" + guidance)?.openVideo == true)
    check(youtubeIssue("Sign in to confirm you're not a bot" + guidance)?.renewTransfer == false)
    check(youtubeIssue("Sign in to view this video" + guidance)?.message?.contains("подтверждения") == true)
    check(youtubeIssue(guidance.substringAfter("See "))?.openVideo == true)
    check(youtubeErrorText("ERROR: Unexpected https://url.invalid?token=secret", "error") == "error")
    check(youtubeIssue("Media response code: 403")?.openVideo == true)
    check(youtubeIssue("id-403-suffix") == null)

    val raw = File(directory, "raw.m4a.part")
    var attempts = 0
    var renewals = 0
    val result = youtubeTransfer(directory, { renewals++ }, 1) {
        if (++attempts == 1) { raw.createNewFile(); error(denied) }
        check(!raw.exists())
        "complete"
    }
    check(result == "complete" && attempts == 2 && renewals == 1)
    suspend fun fails(reason: String, expected: Int) {
        var calls = 0
        val failed = runCatching {
            youtubeTransfer(directory, {}, 1) { calls++; error(reason) }
        }
        check(failed.isFailure && calls == expected) { "Unexpected requests $calls for $reason" }
    }
    fails(denied, 2)
    fails("Unable to download API page: HTTP Error 403: Forbidden", 1)
    fails("HTTP Error 429: Too many requests", 1)
    fails("HTTP Error 403", 1)
    fails("$denied\n$auth", 1)
    fails(auth, 1)
    fails("This video is private" + guidance, 1)
    raw.writeText("some bytes")
    fails(denied, 1)
    check(raw.readText() == "some bytes")
    raw.delete()
    val cancellation = runCatching {
        youtubeTransfer(directory, { error("unexpected retry") }, 1) { throw CancellationException(denied) }
    }
    check(cancellation.exceptionOrNull() is CancellationException)
}

fun main() = runBlocking {
    val directory = Files.createTempDirectory("studio-output").toFile()
    try {
        transferErrors(directory)
        val raw = File(directory, "raw.webm.part")
        val interrupted = AtomicBoolean()
        val failure = runCatching {
            withTimeout(5_000) {
                withContext(Dispatchers.IO) {
                    awaitYoutube(directory, waitMs = 280, pollMs = 25) {
                        runInterruptible {
                            try {
                                repeat(500) {
                                    // Retries/fragment state churn with no bytes delivered.
                                    File(directory, "raw.webm.ytdl").appendText("retry")
                                    Thread.sleep(25)
                                }
                            } finally {
                                interrupted.set(true)
                            }
                        }
                    }
                }
            }
        }.exceptionOrNull()
        check(failure is IllegalStateException && failure.message.orEmpty().contains("не начал")) { "$failure" }
        check(interrupted.get())
        val ok = awaitYoutube(directory, waitMs = 410, pollMs = 25) {
            repeat(8) { raw.appendText("data"); delay(94) }
            7
        }
        check(ok == 7)
        val stalled = runCatching {
            withTimeout(4_000) {
                awaitYoutube(directory, waitMs = 200, pollMs = 25) { delay(3_000) }
            }
        }.exceptionOrNull()
        check(stalled is IllegalStateException && stalled.message.orEmpty().contains("прервалась")) { "$stalled" }
        val cancelled = launch {
            awaitYoutube(directory, waitMs = 1000, pollMs = 50) { awaitCancellation() }
        }
        delay(30)
        cancelled.cancelAndJoin()
        check(cancelled.isCancelled)
        check(awaitYoutube(waitMs = 900) { "done" } == "done")
        println("YouTube stalled startup, real byte progress, stall, cancellation and retry OK")
    } finally {
        directory.deleteRecursively()
    }
}
