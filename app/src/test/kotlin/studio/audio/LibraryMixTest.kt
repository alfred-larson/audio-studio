package studio.audio

import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random

fun main() {
    fun song(i: Int, id: Int = i, artist: String = "Art $id") = LibraryTrack(
        uri = "content://media/external/audio/media/$i", name = "Test $i.wav", artist = artist)
    val favorites = List(48) { song(it) }
    val friends = List(48) { song(it + 48, it, if (it % 2 == 0) "ART · $it" else "Art $it") }
    val other = List(65) { song(it + 96) }
    val all = favorites + friends + other
    val likes = favorites.mapTo(hashSetOf()) { it.uri }
    val past = ListeningHistory(ids = other.take(15).map { it.uri })
    fun daily(seed: Long) = libraryMix(MixStyle.DAILY, all, likes, past, seed)
    check(daily(1) == daily(1) && daily(2) != daily(1))
    check(libraryMix(MixStyle.DAILY, emptyList(), emptySet(), past, 2).isEmpty())
    check(libraryMix(MixStyle.DAILY, listOf(all[0]), likes, past, 2) == all.take(1))
    check(libraryMix(MixStyle.DAILY, all, likes, past.copy(enabled = false), 61) ==
        libraryMix(MixStyle.DAILY, all, likes, ListeningHistory(), 61))
    val first = hashSetOf<String>()
    repeat(220) { seed ->
        val items = daily(seed.toLong())
        check(items.distinct().size == MIX_LENGTH)
        check(items.count { it in favorites } == 10 && items.count { it in friends } == 10)
        check(items.none { it.uri in past.ids })
        for (i in items.indices) check(items.subList(maxOf(0, i - 2), i)
            .none { searchKey(it.artist) == searchKey(items[i].artist) })
        first.add(items[0].uri)
        val rediscover = libraryMix(MixStyle.REDISCOVER, all, likes, past, seed.toLong())
        check(rediscover.size == MIX_LENGTH && rediscover.none { it.uri in past.ids || it.uri in likes })
    }
    check(first.size >= 38)
    val one = List(30) { song(it, 5) }
    check(libraryMix(MixStyle.DAILY, one + one, likes, past, 1).toSet() == one.toSet())
    val namesMissing = List(18) { song(it, artist = "") }
    val disabled = ListeningHistory(false)
    check(libraryMix(MixStyle.DAILY, namesMissing, emptySet(), disabled, 6).size == namesMissing.size)
    val recent = ListeningHistory(ids = namesMissing.map { it.uri })
    val older = libraryMix(MixStyle.REDISCOVER, namesMissing, emptySet(), recent, 6)
    check(older == namesMissing.reversed())
    val remote = song(3).copy(uri = SERVER_REF + "myserver/opaque")
    val offline = remote.copy(uri = ARCHIVE_REF + "album/track.flac")
    val project = song(2).copy(uri = PROJECT_REF + "13b5a860-3e09-4dab-b935-c37d47cf292c")
    val local = song(1).copy(uri = "content://com.android.externalstorage.documents/document/hello")
    val cloud = local.copy(uri = "content://cloud/token")
    val external = song(0).copy(shared = true)
    val mixed = listOf(remote, offline, project, local, cloud, external, song(8))
    val cached = setOf(offline.cacheKey)
    val phone = libraryMix(MixStyle.OFFLINE, mixed, likes, past, 1, cached)
    check(phone.toSet() == setOf(offline, project, local, song(8)))
    val book = MusicBook(tracks = mixed, queue = TrackQueue(OPEN_ALBUM, mix = MixStyle.OFFLINE), preview = phone)
    check(book.groupName(OPEN_ALBUM) == "Без сети")
    check(MusicBook.read(book.tracks, book.settings(true), decodeTracks(encodeTracks(phone))) == book)
    check(offline !in book.remove(ALL_MUSIC, offline.uri).lineup)
    check(book.playFrom(ALL_MUSIC, null).queue.mix == null)
    val rnd = Random(2)
    repeat(800) {
        val n = rnd.nextInt(0, 115)
        val library = List(n) { song(it, rnd.nextInt(25)) }
        val selection = libraryMix(MixStyle.entries.random(rnd), library, likes, past, rnd.nextLong())
        check(selection.distinct().size == minOf(MIX_LENGTH, n))
        check(selection.all { it in library })
    }
    val many = List(12_000) { song(it, it % 215) }
    var ticks = 0
    check(runCatching {
        libraryMix(MixStyle.DAILY, many, likes, past, 5) { if (++ticks > 120) throw CancellationException() }
    }.exceptionOrNull() is CancellationException)
    check(libraryMix(MixStyle.DAILY, many, likes, past, 123).size == MIX_LENGTH)
    println("Mixes: 220 daily rotations, artist spacing, favorites, rediscovery, device-only, queue recovery, 800 libraries, 12k picks and cancellation OK")
}
