package studio.audio

import kotlin.random.Random

fun main() {
    val tracks = List(12_000) { LibraryTrack("content://tests/$it", "Item $it.flac") }
    val slice = tracks.slice(120..270).asReversed()
    val empty = TrackSelection()
    val range = empty.toggle(slice[130].uri).range(slice, 101).range(slice, 143)
    check(range.chosen(slice) == slice.slice(101..143))
    val smaller = range.toggle(slice[118].uri).chosen(slice.take(125))
    check(smaller == slice.slice(101..124) - slice[118])
    check(range.all(slice).chosen(tracks) == slice.asReversed())
    check(range.all(tracks).chosen(tracks) == tracks)
    check(range.range(slice, -1) === range)
    val missingAnchor = range.range(tracks.take(10), 4)
    check(missingAnchor.chosen(tracks.take(10)) == listOf(tracks[4]))
    // A real playlist need not have the same ordering as the library.
    val book = MusicBook(tracks).create("Суббота", slice).add(slice, FAVORITES)
    val id = book.lists.single().id
    val current = slice[100].uri
    val active = book.playFrom(id, current, false)
    val targets = tracks.take(122) + active.lineup.takeLast(105) + slice[120]
    val queued = active.enqueueBlock(targets, current)
    val expected = targets.distinct().filterNot { it.uri == current }
    check(queued.lineup.dropWhile { it.uri != current }.drop(1).take(expected.size) == expected)
    check(queued.group(id) == slice && queued.likes == book.likes)
    check(queued.lineup.distinct() == queued.lineup)
    check(queued.enqueueBlock(targets, current) === queued)
    val restored = MusicBook.read(tracks, queued.settings())
    check(restored.lineup == queued.lineup)
    val trimmed = queued.removeMembers(id, targets)
    check(trimmed.tracks === tracks && trimmed.group(id) == slice - targets.toSet())
    check(trimmed.group(FAVORITES) == slice)
    check(trimmed.removeMembers(FAVORITES, targets).group(FAVORITES) == trimmed.group(id))
    check(trimmed.removeMembers(UP_NEXT, targets) === trimmed)
    check(trimmed.removeMembers(ALL_MUSIC, targets) === trimmed)
    check(trimmed.removeMembers("gone", targets) === trimmed)
    val unknown = LibraryTrack("content://missing", "no access.flac")
    check(trimmed.enqueueBlock(listOf(unknown), current) === trimmed)
    val local = tracks.take(90)
    val preview = tracks.takeLast(25)
    val base = MusicBook(local).playFrom(OPEN_ALBUM, null, false, preview)
    val random = Random(87)
    var now = base
    repeat(2000) {
        val anchor = now.lineup.random(random)
        val rows = (local + preview).shuffled(random).take(random.nextInt(42))
        val next = now.enqueueBlock(rows, anchor.uri)
        check(next.lineup.toSet() == (now.lineup + rows).toSet())
        check(next.lineup.size == next.lineup.distinct().size)
        val chosen = rows - anchor
        check(next.lineup.drop(next.lineup.indexOf(anchor) + 1).take(chosen.size) == chosen)
        check(next.preview === base.preview && next.tracks === base.tracks)
        now = next
    }
    println("Selection: both range directions, 12k, durable order, safe membership, 2000 mixed preview queues OK")
}
