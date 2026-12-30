package studio.audio

import kotlin.random.Random

private fun verifyBook(book: MusicBook) {
    val ids = book.tracks.map { it.uri }
    val valid = ids.toSet()
    check(ids.size == valid.size)
    val selections = listOf(book.likes) + book.lists.map { it.ids }
    for (selected in selections) {
        check(selected.all { it in valid })
        check(selected.distinct() == selected)
    }
    val queued = book.lineup.map { it.uri }
    check(queued.distinct() == queued)
    val expected = book.group(book.queue.source).map { it.uri } + book.queue.extras
    check(queued.toSet() == expected.toSet())
    if (book.queue.source != OPEN_ALBUM) {
        check(book == MusicBook.read(book.tracks, book.settings()))
        check(queued.all { it in valid })
    }
}

fun main() {
    val tracks = List(48) { LibraryTrack("content://files/id$it", "Track $it.wav") }
    val all = MusicBook(tracks).create("Музыка  для\nучёбы", tracks.take(6))
    val mix = all.lists.single().id
    check(all.groupName(mix) == "Музыка для учёбы")
    check(!all.validName("музыка для УЧЁБЫ   "))
    check(!all.validName("\n\t"))
    check(all.group(mix) == tracks.take(6))
    check(all.add(tracks.take(4), mix) == all)
    check(all.delete(mix).tracks == tracks)
    check(all.delete(mix).lists.isEmpty())
    check(all.move(mix, 0, 5).group(mix).last() == tracks.first())
    val playing = all.playFrom(mix, null)
    val first = tracks[0].uri
    val last = tracks[5].uri
    check(playing.lineup.adjacent(last, true, true) == tracks[0])
    check(playing.lineup.adjacent(last, true, false) == null)
    check(playing.lineup.adjacent(first, false, true) == tracks[5])
    check(playing.lineup.adjacent(first, false, false) == null)
    check(playing.lineup.adjacent(null, true, false) == tracks[0])
    check(playing.lineup.adjacent(null, false, true) == null)
    val shuffled = playing.shuffle(true, last, Random(5))
    check(shuffled.lineup.first() == tracks[5])
    check(shuffled.lineup != playing.lineup)
    check(shuffled.group(mix) == tracks.take(6))
    check(shuffled.shuffle(false, last) == playing)
    val next = shuffled.playNext(tracks[42], last)
    check(next.lineup[1] == tracks[42] && next.lineup.size == 7)
    check(next.group(mix) == tracks.take(6))
    check(next.remove(ALL_MUSIC, tracks[42].uri).lineup == shuffled.lineup)
    check(next.playNext(tracks[42], last) == next)
    check(next.playNext(tracks[2], last).lineup[2] == tracks[42])
    val liked = next.toggleLike(tracks.first()).playFrom(FAVORITES, first)
    check(liked.lineup.single() == tracks.first())
    check(liked.lineup.adjacent(first, true, true) == tracks.first())
    check(liked.toggleLike(tracks.first()).lineup.isEmpty())
    val missing = """{"likes":["bad","$first","$first"],"source":"bad","order":["$last"],"lists":[{"id":"all","name":"wrong"}]}"""
    check(MusicBook.read(tracks, missing) == MusicBook(tracks, likes = listOf(first)))
    check(MusicBook.read(tracks, "bad") == MusicBook(tracks))
    val album = MusicBook().playFrom(OPEN_ALBUM, first, album = tracks)
    check(album.tracks.isEmpty() && album.lineup == tracks)
    check(MusicBook.read(emptyList(), album.settings()) == MusicBook())
    val random = Random(829)
    var state = next
    repeat(2200) {
        val entry = tracks.random(random)
        val current = state.lineup.randomOrNull(random)?.uri
        val target = (state.lists.map { it.id } + listOf(ALL_MUSIC, FAVORITES)).random(random)
        state = when (random.nextInt(13)) {
            0 -> state.toggleLike(entry)
            1 -> state.remove(ALL_MUSIC, entry.uri)
            2 -> state.remove(target, entry.uri)
            3 -> state.playNext(entry, current)
            4 -> state.move(target, random.nextInt(50), random.nextInt(50))
            5 -> state.playFrom(target, current, random.nextBoolean(), random = random)
            6 -> state.shuffle(random.nextBoolean(), current, random)
            7 -> state.add(listOf(entry), target)
            8 -> state.move(UP_NEXT, random.nextInt(40), random.nextInt(40))
            9 -> if (state.lists.size < 6) state.create("Новый $it", listOf(entry)) else state
            10 -> if (target.startsWith("mix-")) state.delete(target) else state
            11 -> state.rename(target, "Переименован $it")
            else -> state.add(tracks.shuffled(random).take(7), target)
        }
        verifyBook(state)
    }
    val bulk = MusicBook().create("Большой", List(5000) { LibraryTrack("content://music/$it", "$it.wav") })
    verifyBook(bulk.playFrom(bulk.lists.first().id, null, true))
    println("Playlists OK: 2200 randomized edits, wrap, favorites, queue, album preview, shuffle and 5000 tracks")
}
