package studio.audio.recognition

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Independent sections of the original file, in the order we ask the catalog. */
internal data class SampleWindow(val startMs: Long, val lengthMs: Int)

internal fun sampleWindows(durationMs: Long): List<SampleWindow> {
    if (durationMs < 3_000) return emptyList()
    val count = (durationMs / 4_000).coerceIn(1L, 3L).toInt()
    val length = minOf(12_000L, durationMs / count).toInt()
    if (count == 1) return listOf(SampleWindow(0, length))
    val center = (durationMs - length) / 2
    val margin = (durationMs - count * length) / 2
    val first = minOf(6_000L, (durationMs * .045).toLong(), margin)
    val last = durationMs - length - minOf(6_000L, (durationMs * .06).toLong(), margin)
    return buildList {
        add(SampleWindow(first, length))
        add(SampleWindow(last, length))
        if (count == 3) add(SampleWindow(center, length))
    }
}

internal data class IdentifiedSong(
    val id: String, val title: String, val artist: String, val artwork: String? = null
) {
    val query get() = "$artist $title".trim()
}

internal data class VotedSong(val song: IdentifiedSong, val votes: Int)

internal data class SongMatches(val choices: List<VotedSong>, val checked: Int, val issue: RecognitionIssue? = null)

/** Don't let a damaged seek near the end erase an earlier match. A catalog error
 * ends the whole attempt, including after the first successful match. */
internal suspend fun matchWindows(
    windows: List<SampleWindow>,
    signature: suspend (Int, SampleWindow) -> SoundSignature?,
    identify: suspend (SoundSignature) -> IdentifiedSong? = RecognitionCatalog::identify
): SongMatches {
    if (windows.isEmpty()) throw RecognitionError(RecognitionIssue.SHORT)
    val votes = SongVotes(windows.size)
    var checked = 0
    var failedRead = false
    for ((index, window) in windows.withIndex()) {
        currentCoroutineContext().ensureActive()
        val sound = try {
            signature(index, window)
        } catch (e: RecognitionError) {
            if (e.issue != RecognitionIssue.FILE) throw e
            failedRead = true
            null
        }
        currentCoroutineContext().ensureActive()
        val result = if (sound == null) null else try {
            identify(sound).also { checked++ }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val issue = (e as? RecognitionError)?.issue ?: RecognitionIssue.SERVICE
            if (votes.leaders.isEmpty()) throw RecognitionError(issue)
            return SongMatches(votes.leaders, checked, issue)
        }
        if (votes.add(window, result)) break
    }
    if (votes.leaders.isEmpty()) throw RecognitionError(when {
        checked > 0 -> RecognitionIssue.UNKNOWN
        failedRead -> RecognitionIssue.FILE
        else -> RecognitionIssue.SILENT
    })
    return SongMatches(votes.leaders, checked)
}

/** One vote per distinct window. An empty match cannot vote, even when repeated.
 * End early only when no remaining window can change the winner or force a tie. */
internal class SongVotes(private val total: Int) {
    private val answers = mutableMapOf<SampleWindow, IdentifiedSong?>()

    val ranked: List<VotedSong>
        get() = answers.values.filterNotNull().groupBy { it.id }.values
            .map { group -> VotedSong(group.firstOrNull { it.artwork != null } ?: group.first(), group.size) }
            .sortedByDescending { it.votes }

    val leaders: List<VotedSong>
        get() {
            val songs = ranked
            return songs.takeWhile { it.votes == songs.first().votes }
        }

    fun add(window: SampleWindow, song: IdentifiedSong?): Boolean {
        if (window !in answers) answers[window] = song
        val scores = ranked
        val lead = (scores.firstOrNull()?.votes ?: 0) - (scores.getOrNull(1)?.votes ?: 0)
        return answers.size >= total || lead > total - answers.size
    }
}
