package studio.audio

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

fun main() {
    val address = "https://example.org/mixes/old.m3u8?auth=TEST_ONLY_FEED_SECRET"
    val feed = PlaylistFeed.create((address + "#highlight").toHttpUrl())
    check(feedKey(feed.key) == feed.key && feed.address.toString() == address)
    check(feed.key == PlaylistFeed.create(address.toHttpUrl()).key)
    check(feed.key != PlaylistFeed.create((address + "2").toHttpUrl()).key)
    for (bad in listOf("http://x.org/a.m3u", "https://x.org/a.mp3", "https://u@x.org/a.m3u")) {
        check(runCatching { PlaylistFeed.create(bad.toHttpUrl()) }.isFailure)
    }
    check(runCatching { parseM3u("#EXT-X-TARGETDURATION:10\nsegment.mp3", feed.address) }.isFailure)
    val first = parseM3u("#EXTM3U\na.flac\nb.wav\nc.mp3\na.flac#here\n", feed.address)
    val songs = first.entries.map { it.track }
    val ids = songs.map { it.uri }
    check(songs.size == 3 && first.duplicates == 1)
    val maxName = "Я".repeat(PLAYLIST_NAME_LIMIT)
    val saved = MusicBook().create(maxName, songs).toggleLike(songs.first()).importFeed(feed, maxName, songs)
    val list = saved.lists.first()
    check(list.name.endsWith(" 2") && list.name.length == PLAYLIST_NAME_LIMIT)
    check(list.feed == feed.key && list.ids == ids)
    check(runCatching { saved.importFeed(feed, "", songs) }.isFailure)
    val json = saved.settings()
    check("TEST_ONLY" !in json && "example" !in json && "https" !in json)
    check(MusicBook.read(saved.tracks, json) == saved)
    val forged = JSONObject(json).apply {
        getJSONArray("lists").getJSONObject(1).put("feed", feed.key)
    }
    check(MusicBook.read(saved.tracks, forged.toString()) == saved)
    forged.getJSONArray("lists").getJSONObject(0).put("feed", address)
    check(MusicBook.read(saved.tracks, forged.toString()).lists.first().feed == null)
    val same = PlaylistChange(list, feed.address.host, first)
    check(!same.changed && same.applyTo(saved, true) === saved)
    val other = parseM3u("c.mp3\nd.mp3\nb.wav\nd.mp3\nhttp://example.org/x.wav\n", feed.address)
    val update = PlaylistChange(list, feed.address.host, other)
    check(update.count == 3 && update.changed && update.missing == 1 && update.newEntries.size == 1)
    check(other.duplicates == 1 && other.skipped == 1)
    val queued = saved.playFrom(list.id, ids[1]).move(UP_NEXT, 0, 1)
    val appended = update.applyTo(queued, false)
    check(appended.lists.first().ids == ids + other.entries[1].track.uri)
    check(appended.queue == queued.queue && appended.lineup.size == 4)
    check(!update.available(appended) && runCatching { update.applyTo(appended, true) }.isFailure)
    val exact = update.applyTo(queued, true)
    check(exact.lineup.map { it.uri } == other.entries.map { it.track.uri })
    check(exact.likes == saved.likes && exact.lists.last() == saved.lists.last())
    check(exact.tracks == appended.tracks && exact.tracks.first() == songs.first())
    val shuffled = update.applyTo(queued.shuffle(true, ids[1]), true)
    check(shuffled.queue.shuffle && shuffled.lineup.first() == songs[1])
    check(shuffled.lineup.toSet() == exact.lineup.toSet())
    val reversed = PlaylistChange(list, feed.address.host, first.copy(entries = first.entries.reversed()))
    check(reversed.changed && reversed.newEntries.isEmpty() && reversed.missing == 0)
    check(reversed.applyTo(saved, false) === saved)
    check(reversed.applyTo(queued, true).lineup == songs.reversed())
    val disconnected = saved.disconnectFeed(list.id)
    check(disconnected.lists.first().feed == null && disconnected.group(list.id) == songs)
    check(!update.available(disconnected) && !update.available(saved.delete(list.id)))
    check(!update.available(saved.rename(list.id, "Другое")))
    check(runCatching { PlaylistChange(list, "", ImportedStreams(emptyList(), 0, 0)) }.isFailure)
    val large = parseM3u((1..5000).joinToString("\n") { "$it.mp3" }, feed.address)
    val expanded = PlaylistChange(list, feed.address.host, large).applyTo(saved, true)
    check(expanded.group(list.id).size == 5000 && expanded.tracks.size == 5003)
    check(MusicBook.read(expanded.tracks, expanded.settings()) == expanded)
    println("M3U source: opaque identity, private URL, duplicates, append/exact, stale review, offline library, queue and 5000 items OK")
}
