package studio.audio

import kotlin.random.Random

fun main() {
    val items = List(48) { LibraryTrack("content://media/external/audio/media/${it + 1}", "$it.flac") }
    val start = items.first().uri
    check(QueueAdvance.start(emptyList(), start) == null)
    check(QueueAdvance.start(items, null) == null && QueueAdvance.start(items, "missing") == null)
    val single = QueueAdvance.start(items.take(1), start)!!
    check(single.track == items.first() && single.afterFailure(items.take(1)) == null)
    val current = QueueAdvance.start(items, items.last().uri)!!
    check(current.track == items.first() && current.afterFailure(items)?.track == items[1])
    check(current.afterFailure(items.reversed()) == null)
    check(current.afterFailure(items.dropLast(1)) == null)
    val random = Random(2471)
    repeat(20_000) {
        val songs = items.take(random.nextInt(2, 49)).shuffled(random)
        val index = random.nextInt(songs.size)
        val first = songs[index]
        var transition = QueueAdvance.start(songs, first.uri)
        val seen = hashSetOf(first.uri)
        while (transition != null) {
            check(seen.add(transition.track.uri))
            check(transition.track == songs[(index + 1 + transition.skipped) % songs.size])
            transition = transition.afterFailure(songs)
        }
        check(seen.size == minOf(songs.size, QueueAdvance.MAX_ATTEMPTS + 1))
    }
    val play = PlaybackRequest(true, 0)
    check(play.permitted(0) && !play.permitted(1))
    check(!play.pause().permitted(0))
    check(play.pause().resume(1).permitted(1))
    check(!PlaybackRequest(false, 0).permitted(0))
    println("Queue: 20,000 bounded skips, wrap, single, canceled, reordered, sleep and pending playback OK")
}
