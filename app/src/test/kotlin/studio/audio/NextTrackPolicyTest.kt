package studio.audio

import kotlin.math.abs
import kotlin.random.Random

fun main() {
    val policy = NextTrackPolicy
    val current = LibraryTrack("content://media/external_primary/audio/media/2766", "Test")
    for (uri in listOf(
        current.uri, "content://media/7B-8AC/audio/media/5",
        "content://com.android.providers.media.documents/document/audio%3A4",
        "content://com.android.externalstorage.documents/document/primary%3AMusic%2Ftrack",
        "content://com.android.externalstorage.documents/tree/db%3Apublic/document/db%3Apublic%2F01"
    )) check(policy.eligible(current.copy(uri = uri), false))

    for (uri in listOf(
        "", "https://music.example/audio", "file:///sdcard/Music/a.mp3",
        "content://media/vol/video/media/1", "content://media/vol/audio/media/1?query",
        "content://media.example/external/audio/media/2", "content://cloud/doc/123",
        "content://com.android.providers.downloads.documents/document/file",
        "content://com.android.providers.media.documents/document/image%3A44",
        "content://com.android.externalstorage.documents.other/document/public",
        "content://com.android.externalstorage.documents/document/../../private"
    )) check(!policy.eligible(current.copy(uri = uri), true))
    check(!policy.eligible(current.copy(seconds = 721), true))
    check(!policy.eligible(current.copy(shared = true), true))
    for (ref in listOf(ARCHIVE_REF, LINK_REF, SERVER_REF, DAV_REF)) {
        val pinned = current.copy(uri = ref + "opaque")
        check(policy.eligible(pinned, true) && !policy.eligible(pinned, false))
    }

    val max = NextTrackPolicy.MAX_INPUT
    val needed = max + NextTrackPolicy.MAX_PCM + 512L * 1024 * 1024
    check(!policy.enoughSpace(-1, Long.MAX_VALUE) && !policy.enoughSpace(0, Long.MAX_VALUE))
    check(policy.enoughSpace(max, needed) && !policy.enoughSpace(max, needed - 1))
    check(!policy.enoughSpace(max + 1, Long.MAX_VALUE))
    val values = defaultParams()
    val rate = SAMPLE_RATE.toLong()
    check(policy.waitMillis(values, rate, -1, 15 * rate) == 2000L)
    check(policy.waitMillis(values, rate, 16 * rate, 15 * rate) == 0L)
    check(policy.waitMillis(values, rate, rate, 15 * rate) == 2000L)
    values[Param.SPEED] = 2.0
    check(policy.waitMillis(values, rate, 2 * rate, 26 * rate) == 0L)
    check(policy.waitMillis(values, rate, 2 * rate, 27 * rate) == 500L)
    values[Param.SPEED] = .25
    check(policy.waitMillis(values, rate, 2 * rate, 6 * rate) == 4000L)
    check(policy.waitMillis(values, rate, 2 * rate, 60 * rate) == 5000L)

    val r = Random(21)
    values[Param.SWEEP] = 1.0
    repeat(5_000) {
        values[Param.SWEEP_FROM] = r.nextDouble(.25, 2.0)
        values[Param.SWEEP_TO] = r.nextDouble(.25, 2.0)
        values[Param.SWEEP_PERIOD] = r.nextDouble(.5, 59.0)
        values[Param.SWEEP_HOLD] = if (it % 2 == 0) 1.0 else 0.0
        val sweep = SpeedSweep.active(values)!!
        val trim = r.nextLong(0L, 3_000_000L)
        val seconds = r.nextDouble(2.0, 1800.0)
        val remaining = r.nextDouble(0.0, minOf(20.0, seconds))
        val cursor = trim + sweep.sourceAt((seconds - remaining) * rate).toLong()
        val end = trim + sweep.sourceAt(seconds * rate).toLong()
        val expected = ((remaining - 12) * 1000).toLong().coerceIn(0, 5000)
        check(abs(policy.waitMillis(values, trim, cursor, end) - expected) <= 1)
    }
    println("Next track: only local files, memory and disk limits, 5,000 playback windows with variable speed OK")
}
