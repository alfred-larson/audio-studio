package studio.audio.stems

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import studio.audio.Stem
import java.io.File
import java.io.IOException

internal fun errorCode(e: Throwable): String = when (e) {
    is HttpFailure -> "HTTP_${e.status}"
    is SpaceQuota -> "quota"
    is SpaceUnavailable -> "HTTP_503"
    is StemSpaceLow -> "storage"
    is StemTooLong -> "size"
    is MissingStems -> "missing"
    is BadResult -> "invalid_result"
    is TimeoutCancellationException -> "timeout"
    is CancellationException -> "cancelled"
    else -> e.javaClass.simpleName.take(48)
}

/** Explicit submission only. Persist the event before observing it and links
 * before downloading. A lost connection must never silently resubmit a song. */
internal class StemTransfer(
    private val api: StemSpace,
    private val packs: StemPacks,
    private val offline: () -> Boolean = { false }
) {
    private fun requireNetwork() {
        if (offline()) throw NoConnection()
    }

    suspend fun run(
        source: String, frames: Long, prepareAudio: suspend (File) -> File,
        progress: Progress, log: Journal, resumeOnly: Boolean = false
    ): String {
        val dir = packs.pending(source)
        val pending = File(dir, "event.json")
        val previous = packs.pendingJob(source)
        if (previous == null) {
            // A resume tap never grants permission to start another upload,
            // even if the saved job expires while the panel is open.
            if (resumeOnly) throw ExpiredJob()
            dir.deleteRecursively()
            check(dir.mkdirs())
        }
        // All four outputs in this directory have one common job. Failure
        // before obtaining the server handle leaves no playable channel.
        val parts = File(dir, "tracks").apply { mkdirs() }
        val state = previous ?: run {
            progress(SplitProgress(SplitStep.CHECK))
            retryGet("schema", log, { progress(SplitProgress(SplitStep.CHECK, retrying = true)) }) {
                api.prepare()
            }
            log("service ready")
            progress(SplitProgress(SplitStep.PREPARE))
            val input = prepareAudio(dir)
            val remote = try {
                val size = input.length()
                if (size !in 1..MAX_BYTES) throw StemTooLong()
                currentCoroutineContext().ensureActive()
                val meter = StemMeter(SplitStep.UPLOAD, progress, log)
                progress(SplitProgress(SplitStep.UPLOAD, total = size, fraction = 0f))
                requireNetwork()
                log("send ${input.extension} bytes=$size")
                try {
                    api.upload(input) { meter.bytes(0, it, size) }
                } catch (e: IOException) {
                    meter.failed(0)
                    throw e
                }
            } finally {
                input.delete()
            }
            currentCoroutineContext().ensureActive()
            log("upload acknowledged")
            progress(SplitProgress(SplitStep.SUBMIT))
            requireNetwork()
            JSONObject().put("event", api.submit(remote)).also { pending.writeAtomic(it.toString()) }
        }
        log(if (previous != null) "resume job" else "job acknowledged")
        try {
            val links = state.optJSONObject("links") ?: run {
                var beats = 0
                progress(SplitProgress(SplitStep.SEPARATE))
                val result = retryGet("status", log, {
                    progress(SplitProgress(SplitStep.SEPARATE, retrying = true, heartbeats = beats))
                }) {
                    api.receive(state.getString("event")) {
                        progress(SplitProgress(SplitStep.SEPARATE, heartbeats = ++beats))
                        log("heartbeat")
                    }
                }
                JSONObject(result).also {
                    state.put("links", it)
                    pending.writeAtomic(state.toString())
                }
            }
            val meter = StemMeter(SplitStep.DOWNLOAD, progress, log)
            progress(SplitProgress(SplitStep.DOWNLOAD, fraction = 0f))
            val slots = Semaphore(2)
            val limit = minOf(MAX_BYTES, frames * 147L / 160L * 4 + 1024 * 1024)
            val results = supervisorScope {
                Stem.entries.map { stem ->
                    async {
                        try {
                            slots.withPermit {
                                val file = parts.track(stem)
                                if (!file.exists()) retryGet(stem.id, log, { meter.retry(stem.ordinal) }) {
                                    download(links.getString(stem.id), limit, file) { written, size ->
                                        meter.bytes(stem.ordinal, written, size)
                                    }
                                } else log("resume ${stem.id}")
                                log("received ${stem.id} bytes=${file.length()}")
                                meter.saved(stem.ordinal, file.length())
                            }
                            null
                        } catch (e: IOException) {
                            meter.failed(stem.ordinal)
                            log("failed ${stem.id} ${errorCode(e)}")
                            e
                        }
                    }
                }.awaitAll()
            }
            results.filterNotNull().firstOrNull()?.let { throw it }
            currentCoroutineContext().ensureActive()
            progress(SplitProgress(SplitStep.VERIFY))
            val key = packs.publish(parts, source, frames)
            dir.deleteRecursively()
            return key
        } catch (e: Exception) {
            if (e is SpaceQuota || e is BadResult || e is org.json.JSONException ||
                (e is HttpFailure && e.status in listOf(401, 403, 404, 410))) dir.deleteRecursively()
            throw e
        }
    }

    private suspend fun download(url: String, limit: Long, file: File, received: (Long, Long) -> Unit) {
        val temp = File.createTempFile("audio-", ".part", file.parentFile!!.parentFile)
        try {
            api.download(url) { src, size ->
                copyLimited(src, size, temp, limit) { received(it, size) }
            }
            currentCoroutineContext().ensureActive()
            temp.wavFrames()
            temp.publish(file)
        } finally {
            temp.delete()
        }
    }

    private suspend fun <T> retryGet(stage: String, log: Journal, retry: () -> Unit, block: suspend () -> T): T {
        requireNetwork()
        return try {
            block()
        } catch (e: IOException) {
            if (e is BadResult || e is SpaceQuota || e is HttpFailure && e.status !in setOf(408, 500, 502, 504))
                throw e
            currentCoroutineContext().ensureActive()
            retry()
            log("retry GET $stage ${errorCode(e)}")
            delay(if (e is SpaceUnavailable) 3500 else 850)
            requireNetwork()
            block()
        }
    }
}
