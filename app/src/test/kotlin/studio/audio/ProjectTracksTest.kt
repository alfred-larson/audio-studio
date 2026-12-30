package studio.audio

import java.util.UUID
import kotlin.random.Random

fun main() {
    val id = "46bf23ee-554c-4495-9341-9af984d5dd31"
    val n = 21L * SAMPLE_RATE
    val clip = SavedSession("Instrument.flac", "", "", 1L * SAMPLE_RATE, n, 8L * SAMPLE_RATE,
        defaultParams().apply { this[Param.SPEED] = 2.0 }, RepeatMode.TRACK, false, false, ExportOptions(),
        track = "", projectId = id, tags = TrackTags("Название", "Вера", "Демо"))
    fun item(title: String = "Ночь.mp3", state: SavedSession = clip) =
        StudioProject(state.projectId!!, title, 13, "e".repeat(64), 937, n, state, intArrayOf(2, 4))
    val project = item()
    val song = project.song()
    check(song.projectKey == id && song.title == project.title && song.seconds == 10)
    check(!song.remote && song.detail == "Проект · Вера · 0:10")
    check(listOf(song).matches("ночь вера демо") == listOf(song))
    check(!NextTrackPolicy.eligible(song, true))
    check(item(state = clip.copy(bypass = true)).song().seconds == 20)
    val motion = clip.params.copyOf().apply {
        this[Param.SWEEP] = 1.0
        this[Param.REVERB] = .8
        this[Param.REVERSE] = 1.0
    }
    val fx = item(state = clip.copy(params = motion, keepTail = true))
    check(fx.listeningFrames == motion.outputFrames(n - clip.start) + effectTail(motion))
    val editor = project.playback(n, null)
    check(editor.cursor == clip.cursor && editor.track == "" && editor.repeat == RepeatMode.TRACK)
    for (mode in RepeatMode.entries) {
        val play = project.playback(n, mode)
        check(play.cursor == clip.start && play.repeat == mode && play.track == song.uri)
        check(play.matchesProject(clip))
        check(!play.copy(bypass = true).matchesProject(clip))
        val newPadding = project.playback(n + 23, mode)
        check(newPadding.end == n + 23 && newPadding.projectId == id)
        check(item(state = clip.copy(end = n - 100)).playback(n + 100, mode).end == n - 100)
    }
    val dry = LibraryTrack("content://media/external/audio/media/9", clip.name)
    val other = item("Вторая версия", clip.copy(projectId = UUID.randomUUID().toString()))
    val mix = MusicBook().add(listOf(dry)).create("Готовые", listOf(song, dry)).toggleLike(song)
        .playFrom(ALL_MUSIC, dry.uri, shuffle = true).playNext(other.song(), dry.uri)
    val saved = encodeTracks(mix.tracks)
    check("Instrument" !in encodeTracks(listOf(song)) && !saved.contains(project.blob))
    val copy = MusicBook.read(decodeTracks(saved), mix.settings())
    check(copy == mix && copy.liked == setOf(song.uri))
    check(ListeningHistory().record(song.uri, copy.byId.keys).ids == listOf(song.uri))
    check(copy.refreshProjects(ProjectIndex(listOf(project, other), 0)) === copy)
    check(copy.refreshProjects(ProjectIndex(emptyList(), 1)) === copy)
    val renamed = item("Вечер", clip.copy(bypass = true))
    val updated = copy.refreshProjects(ProjectIndex(listOf(renamed, other), 0))
    check(updated.queue == mix.queue && updated.lists == mix.lists && updated.likes == mix.likes)
    check(updated.group(mix.lists.single().id).first() == renamed.song())
    check(renamed.song().seconds == 20 && renamed.song() in updated.lineup)
    val deleted = updated.refreshProjects(ProjectIndex(listOf(other), 1), song.uri)
    check(song.uri !in deleted.byId && deleted.likes.isEmpty() && deleted.lists.single().ids == listOf(dry.uri))
    check(deleted.lineup.toSet() == setOf(dry, other.song()))
    check(id !in deleted.settings() && other.id in deleted.settings())
    check(MusicBook.read(deleted.tracks, deleted.settings()) == deleted)
    check(deleted.refreshProjects(ProjectIndex(emptyList(), 0)).lineup == listOf(dry))
    for (suffix in listOf("", "http://file", "abc", "../$id", "$id/", "$id?foo", "$id%00", id.uppercase())) {
        val bad = song.copy(uri = PROJECT_REF + suffix)
        check(bad.projectKey == null && !NextTrackPolicy.eligible(bad, true))
        check(ListeningHistory().record(bad.uri, setOf(bad.uri)).ids.isEmpty())
    }

    val rng = Random(23)
    val versions = List(48) { i -> item("Тест $i", clip.copy(projectId = UUID(12L, i.toLong()).toString())) }
    val library = MusicBook().add(versions.map { it.song() } + dry)
    repeat(250) {
        val favorites = versions.shuffled(rng).take(7).map { it.song() }
        val book = library.add(favorites, FAVORITES).playFrom(FAVORITES, null, true, random = rng)
            .playNext(versions.random(rng).song(), null)
        val keep = versions.filter { rng.nextBoolean() }
        val keys = keep.mapTo(hashSetOf()) { it.libraryUri }
        val result = book.refreshProjects(ProjectIndex(keep, 0))
        check(result.lineup == book.lineup.filter { it.uri in keys })
        check(result.group(FAVORITES) == favorites.filter { it.uri in keys })
        check(result.tracks.last() == dry)
        check(result == MusicBook.read(decodeTracks(encodeTracks(result.tracks)), result.settings()))
    }
    println("Linked projects: playback and editor position, tails, repeat, malformed IDs, rename, delete, 250 queues OK")
}
