package studio.audio

import org.junit.Test
import studio.audio.stems.*
import java.io.File

class StemProgressTest {
    private val track = File("track")
    private fun task(progress: SplitProgress) = SplitTask(track, 100, 240, progress, signalAt = 1)

    @Test fun uploadCountsRealBytesAndDoesNotClaimServerAcceptance() {
        var now = 0L
        val sent = mutableListOf<SplitProgress>()
        val meter = StemMeter(SplitStep.UPLOAD, { sent += it }, {}) { now }
        meter.bytes(0, 8_000, 4_000_000)
        check(sent.single().bytes == 8_000L)
        repeat(100) { i ->
            now += 10
            meter.bytes(0, (i + 2) * 8_000L, 4_000_000)
        }
        check(sent.size in 3..5 && sent.last().perSecond > 0)
        check(task(sent.last()).detail(1).contains("/"))
        check(task(sent.last()).warning(5) == null)
        check(task(sent.last()).warning(6) != null)
        check(task(sent.last()).remaining(6) == null)
        meter.bytes(0, 4_000_000, 4_000_000)
        val waiting = sent.last()
        check(waiting.confirming && waiting.percent == 100)
        check(task(waiting).label != task(SplitProgress(SplitStep.SUBMIT)).label)
        check(task(waiting).warning(6) != task(sent.first()).warning(6))
    }

    @Test fun partialDownloadIsVisibleBeforeFirstStemIsFinished() {
        var now = 0L
        val snapshots = mutableListOf<SplitProgress>()
        val meter = StemMeter(SplitStep.DOWNLOAD, { snapshots += it }, {}) { now }
        meter.bytes(0, 500, 1_000)
        meter.bytes(1, 250, 1_000)
        check(snapshots.last().bytes == 750L && snapshots.last().count == 0)
        check(snapshots.last().percent == 18)
        meter.retry(0)
        check(snapshots.last().retrying && snapshots.last().bytes == 250L)
        now += 500
        meter.bytes(0, 250, 1_000)
        check(!snapshots.last().retrying && snapshots.last().bytes == 500L)
        meter.saved(0, 1_000)
        meter.saved(1, 1_000)
        meter.saved(2, 1_000)
        check(snapshots.last().percent == 75)
        meter.bytes(3, 1_000, 1_000)
        check(snapshots.last().percent == 99)
        meter.saved(3, 1_000)
        val complete = snapshots.last()
        check(complete.percent == 100 && complete.count == 4 && complete.bytes == 4_000L)
    }

    @Test fun chunkedDownloadsOnlyShowKnownValues() {
        val p = mutableListOf<SplitProgress>()
        val meter = StemMeter(SplitStep.DOWNLOAD, { p += it }, {})
        meter.bytes(0, 8192, -1)
        check(p.single().percent == null && p.single().bytes == 8192L)
        meter.saved(0, 12000)
        check(p.last().percent == 25)
    }

    @Test fun heartbeatDoesNotPretendToMeasureModelProgress() {
        val processing = task(SplitProgress(SplitStep.SEPARATE, heartbeats = 2))
        check(processing.fraction == null)
        check(processing.warning(30) == null && processing.warning(31) != null)
        check(processing.copy(signalAt = 31).warning(31) == null)
        check(processing.copy(offline = true).warning(2) != null)
        check(processing.copy(estimate = 0).remaining(1) == null)
        check(processing.copy(signalAt = 239).remaining(240) == null)
    }

    @Test fun distinctMessagesForNoUploadPartialUnacknowledgedAndAccepted() {
        val stages = listOf(
            SplitProgress(SplitStep.CHECK),
            SplitProgress(SplitStep.UPLOAD, total = 1000),
            SplitProgress(SplitStep.UPLOAD, bytes = 500, total = 1000),
            SplitProgress(SplitStep.UPLOAD, bytes = 1000, total = 1000),
            SplitProgress(SplitStep.SUBMIT),
            SplitProgress(SplitStep.SEPARATE),
            SplitProgress(SplitStep.DOWNLOAD, count = 2)
        )
        val language = StudioLanguage.current
        try {
            for (loc in StudioLanguage.entries) {
                StudioLanguage.current = loc
                val messages = stages.map { SplitFailure(track, SplitIssue.NETWORK, it).text }
                check(messages.distinct().size == stages.size)
                check("500" in messages[2] && "2/4" in messages.last())
                check(stages.all { task(it).label.isNotBlank() && task(it).detail(3).isNotBlank() })
                check("4 " in splitApprox(splitEstimate(119L * 48000)))
                check("120" !in splitApprox(splitEstimate(0)))
            }
        } finally { StudioLanguage.current = language }
    }
}
