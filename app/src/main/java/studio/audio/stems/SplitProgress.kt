package studio.audio.stems

import java.io.IOException

internal enum class SplitAction { UPLOAD, RESUME, OPEN }
internal enum class SplitStep { LOCAL, CHECK, PREPARE, UPLOAD, SUBMIT, SEPARATE, DOWNLOAD, VERIFY, DECODE, READY }
internal class NoConnection : IOException("Offline")

internal data class SplitProgress(
    val step: SplitStep,
    val count: Int = 0,
    val bytes: Long = 0,
    val total: Long = -1,
    val fraction: Float? = null,
    val perSecond: Long = 0,
    val retrying: Boolean = false,
    val heartbeats: Int = 0
) {
    val confirming get() = step == SplitStep.UPLOAD && total > 0 && bytes == total
    val percent get() = fraction?.let { if (it >= 1f) 100 else (it * 100).toInt().coerceIn(0, 99) }
    val network get() = when (step) {
        SplitStep.CHECK, SplitStep.UPLOAD, SplitStep.SUBMIT, SplitStep.SEPARATE, SplitStep.DOWNLOAD -> true
        else -> false
    }
}

internal typealias Progress = (SplitProgress) -> Unit
internal typealias Journal = (String) -> Unit

/** One HTTP upload, or four equally weighted WAVs with two simultaneous reads.
 * The UI gets the first bytes immediately. Coalesce the rest before touching
 * Compose or a notification. Never count a failed attempt twice. */
internal class StemMeter(
    private val step: SplitStep,
    private val progress: Progress,
    private val log: Journal,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private val slots = if (step == SplitStep.UPLOAD) 1 else 4
    private val sizes = LongArray(slots) { -1 }
    private val received = LongArray(slots)
    private val completed = BooleanArray(slots)
    private val retry = BooleanArray(slots)
    private var networkBytes = 0L
    private var rateBytes = 0L
    private var rateTime = now()
    private var rate = 0L
    private var lastUpdate = rateTime
    private var lastLog = rateTime

    @Synchronized
    fun bytes(index: Int, written: Long, size: Long) {
        val first = received[index] == 0L
        networkBytes += written - received[index]
        received[index] = written
        sizes[index] = size
        retry[index] = false
        val t = now()
        if (first || t - lastUpdate >= 300 || written == size) {
            publish(t, first || written == size)
        }
    }

    @Synchronized
    fun retry(index: Int) {
        received[index] = 0
        sizes[index] = -1
        retry[index] = true
        publish(now(), true)
    }

    @Synchronized
    fun saved(index: Int, size: Long) {
        received[index] = size
        sizes[index] = size
        completed[index] = true
        retry[index] = false
        publish(now(), true)
    }

    @Synchronized
    fun failed(index: Int) {
        retry[index] = false
        publish(now(), true)
    }

    private fun publish(t: Long, milestone: Boolean) {
        if (t - rateTime >= 750) {
            rate = (networkBytes - rateBytes) * 1000 / (t - rateTime)
            rateTime = t
            rateBytes = networkBytes
        }
        lastUpdate = t
        val count = completed.count { it }
        // Never guess missing Content-Length. With a chunked response we can
        // still report the accumulated bytes and number of verified tracks.
        val total = if (sizes.all { it > 0 }) sizes.sum() else -1L
        var fraction = 0.0
        var known = true
        for (i in sizes.indices) when {
            completed[i] -> fraction++
            received[i] == 0L -> Unit
            sizes[i] <= 0L -> known = false
            else -> fraction += received[i].toDouble() / sizes[i]
        }
        val amount = received.sum()
        val finished = if (step == SplitStep.UPLOAD) amount == total else count == slots
        val value = if (!known) null else (fraction / slots).toFloat().coerceIn(0f, if (finished) 1f else .9999f)
        progress(SplitProgress(step, count, amount, total, value, rate, retry.any { it }))
        if (milestone || t - lastLog >= 5000) {
            lastLog = t
            log("$step bytes=$amount total=$total rate=$rate saved=$count")
        }
    }
}
