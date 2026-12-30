package studio.audio

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.random.Random

internal const val ALL_MUSIC = "all"
internal const val FAVORITES = "favorites"
internal const val UP_NEXT = "queue"
internal const val OPEN_ALBUM = "album"

internal const val PLAYLIST_NAME_LIMIT = 64
private val whitespace = Regex("\\s+")
internal fun playlistName(value: String) = value.replace(whitespace, " ").filterNot(Char::isISOControl)
    .trim().take(PLAYLIST_NAME_LIMIT).trimEnd()

internal data class UserPlaylist(
    val id: String, val name: String, val ids: List<String> = emptyList(), val feed: String? = null
)

/** The play order belongs to the player. Browsing, searching, and shuffling
 * never change a saved playlist. All saved references are opaque library IDs. */
internal data class TrackQueue(
    val source: String = ALL_MUSIC,
    val shuffle: Boolean = false,
    val order: List<String> = emptyList(),
    val extras: List<String> = emptyList(),
    val mix: MixStyle? = null
) {
    fun arranged(base: List<String>): List<String> {
        if (order.isEmpty() && extras.isEmpty()) return base
        val available = LinkedHashSet<String>(base.size + extras.size)
        available.addAll(base)
        available.addAll(extras)
        return buildList(available.size) {
            for (id in order) if (available.remove(id)) add(id)
            addAll(available)
        }
    }

    fun shuffle(ids: List<String>, first: String?, random: Random = Random.Default): TrackQueue {
        val shuffled = ids.filterNot { it == first }.shuffled(random)
        val arranged = if (first != null && first in ids) listOf(first) + shuffled else shuffled
        return copy(shuffle = true, order = arranged)
    }

    fun afterCurrent(ids: List<String>, first: String?, next: String): TrackQueue {
        if (first == next) return this
        val updated = ids.toMutableList()
        val known = updated.remove(next)
        updated.add(updated.indexOf(first) + 1, next)
        return copy(order = updated, extras = if (known) extras else extras + next)
    }
}

internal fun <T> List<T>.moveItem(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

internal fun List<LibraryTrack>.adjacent(current: String?, forward: Boolean, wrap: Boolean): LibraryTrack? {
    if (isEmpty()) return null
    val index = indexOfFirst { it.uri == current }
    if (index < 0) return if (forward) first() else null
    val target = index + if (forward) 1 else -1
    return getOrNull(target) ?: if (wrap) get(if (forward) 0 else lastIndex) else null
}

internal data class MusicBook(
    val tracks: List<LibraryTrack> = emptyList(),
    val likes: List<String> = emptyList(),
    val lists: List<UserPlaylist> = emptyList(),
    val queue: TrackQueue = TrackQueue(),
    // Album previews do not add tracks to the user's library.
    val preview: List<LibraryTrack> = emptyList()
) {
    companion object {
        private val idPattern = Regex("mix-[\\w-]{1,60}")

        fun read(tracks: List<LibraryTrack>, text: String?, resume: List<LibraryTrack> = emptyList()): MusicBook {
            val root = text?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?: return MusicBook(tracks)
            val known = tracks.mapTo(HashSet()) { it.uri }
            fun JSONObject.ids(key: String, allowed: Set<String> = known) = buildList {
                val data = optJSONArray(key) ?: return@buildList
                val seen = hashSetOf<String>()
                for (i in 0 until data.length()) {
                    val id = data.optString(i)
                    if (id in allowed && seen.add(id)) add(id)
                }
            }
            val mixes = buildList {
                val data = root.optJSONArray("lists") ?: return@buildList
                val feeds = hashSetOf<String>()
                val seen = hashSetOf<String>()
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val key = item.optString("id")
                    val name = playlistName(item.optString("name"))
                    if (name.isBlank() || !idPattern.matches(key) || !seen.add(key)) continue
                    val feed = feedKey(item.optString("feed"))?.takeIf(feeds::add)
                    add(UserPlaylist(key, name, item.ids("items"), feed))
                }
            }
            val source = root.optString("source", ALL_MUSIC)
            val preview = if (source == OPEN_ALBUM && resumablePreview(resume, known)) resume.distinctBy { it.uri }
                else emptyList()
            val queue = if (source == ALL_MUSIC || source == FAVORITES || preview.isNotEmpty() ||
                mixes.any { it.id == source }) {
                val valid = if (preview.isEmpty()) known else known + preview.map { it.uri }
                val mix = if (preview.isEmpty() || !root.has("mix")) null
                    else MixStyle.entries.find { it.name == root.optString("mix") }
                TrackQueue(source, root.optBoolean("shuffle", false), root.ids("order", valid),
                    root.ids("extras"), mix = mix)
            } else TrackQueue()
            return MusicBook(tracks, root.ids("likes"), mixes, queue, preview)
        }
    }

    val byId by lazy { tracks.associateBy { it.uri } }
    val previewById by lazy { preview.associateBy { it.uri } }
    val liked by lazy { likes.toSet() }
    val lineup by lazy {
        val base = group(queue.source)
        if (queue.order.isEmpty() && queue.extras.isEmpty()) base
        else {
            val available = if (queue.source == OPEN_ALBUM) byId + previewById else byId
            queue.arranged(base.map { it.uri }).mapNotNull(available::get)
        }
    }

    fun group(id: String): List<LibraryTrack> = when (id) {
        ALL_MUSIC -> tracks
        FAVORITES -> likes.mapNotNull(byId::get)
        UP_NEXT -> lineup
        OPEN_ALBUM -> preview
        else -> lists.firstOrNull { it.id == id }?.ids.orEmpty().mapNotNull(byId::get)
    }

    fun groupName(id: String): String = when (id) {
        ALL_MUSIC -> localText("Все треки", "All tracks", "Усі треки")
        FAVORITES -> localText("Любимые", "Favorites", "Улюблені")
        UP_NEXT -> localText("Очередь", "Queue", "Черга")
        OPEN_ALBUM -> queue.mix?.title ?: when {
            preview.isNotEmpty() && preview.all { it.uri.startsWith(PROJECT_REF) } -> localText("Проекты", "Projects", "Проєкти")
            preview.isNotEmpty() && preview.all { it.uri.startsWith("content://") } -> localText("На устройстве", "On device", "На пристрої")
            preview.isNotEmpty() && preview.all { it.album == preview.first().album } ->
                preview.first().album.ifBlank { localText("Подборка", "Mix", "Мікс") }
            else -> localText("Подборка", "Mix", "Мікс")
        }
        else -> lists.firstOrNull { it.id == id }?.name.orEmpty()
    }

    fun settings(savePreview: Boolean = false): String {
        val persisted = if (queue.source == OPEN_ALBUM && !savePreview) TrackQueue() else queue
        return JSONObject().apply {
            put("version", 1)
            put("likes", JSONArray(likes))
            put("lists", JSONArray().apply {
                for (list in lists) put(JSONObject().put("id", list.id).put("name", list.name)
                    .put("items", JSONArray(list.ids)).apply {
                        feedKey(list.feed)?.let { put("feed", it) }
                    })
            })
            put("source", persisted.source)
            put("shuffle", persisted.shuffle)
            persisted.mix?.let { put("mix", it.name) }
            put("order", JSONArray(persisted.order))
            put("extras", JSONArray(persisted.extras))
        }.toString()
    }

    fun add(incoming: List<LibraryTrack>, target: String = ALL_MUSIC): MusicBook {
        if (incoming.isEmpty()) return this
        val new = incoming.distinctBy { it.uri }.filterNot { it.uri in byId }
        val added = if (new.isEmpty()) this else copy(tracks = tracks + new)
        if (target == ALL_MUSIC) return added
        val ids = incoming.map { it.uri }
        if (target == FAVORITES) return added.copy(likes = (ids + likes).distinct())
        return added.updateList(target) { it.copy(ids = (it.ids + ids).distinct()) }
    }

    fun toggleLike(track: LibraryTrack) = if (track.uri in liked) {
        copy(likes = likes - track.uri)
    } else add(listOf(track), FAVORITES)

    fun validName(raw: String, editing: String? = null): Boolean {
        val name = playlistName(raw)
        return name.isNotEmpty() && lists.none { it.id != editing && it.name.equals(name, true) }
    }

    fun create(raw: String, incoming: List<LibraryTrack> = emptyList()): MusicBook {
        require(validName(raw)) { localText("Плейлист с таким названием уже есть", "A playlist with this name already exists", "Плейлист із такою назвою вже є") }
        val list = UserPlaylist("mix-" + UUID.randomUUID(), playlistName(raw))
        return copy(lists = listOf(list) + lists).add(incoming, list.id)
    }

    private fun updateList(id: String, transform: (UserPlaylist) -> UserPlaylist): MusicBook =
        copy(lists = lists.map { if (it.id == id) transform(it) else it })

    fun rename(id: String, raw: String): MusicBook {
        require(validName(raw, id)) { localText("Плейлист с таким названием уже есть", "A playlist with this name already exists", "Плейлист із такою назвою вже є") }
        return updateList(id) { it.copy(name = playlistName(raw)) }
    }

    fun delete(id: String) = copy(
        lists = lists.filterNot { it.id == id },
        queue = if (queue.source == id) TrackQueue() else queue
    )

    fun remove(id: String, uri: String): MusicBook = when (id) {
        ALL_MUSIC -> {
            // An expiring link will be forgotten from the vault after Undo.
            // A saved document may also be the only source of permission.
            val remaining = if (uri in previewById &&
                (queue.mix != null || uri.startsWith(LINK_REF) || uri.startsWith("content://")))
                preview.filterNot { it.uri == uri } else preview
            copy(
                tracks = tracks.filterNot { it.uri == uri },
                likes = likes - uri,
                lists = lists.map { it.copy(ids = it.ids - uri) },
                preview = remaining,
                queue = if (queue.source == OPEN_ALBUM && remaining.isEmpty()) TrackQueue()
                    else queue.copy(order = queue.order - uri, extras = queue.extras - uri)
            )
        }
        FAVORITES -> copy(likes = likes - uri)
        else -> updateList(id) { it.copy(ids = it.ids - uri) }
    }

    fun move(id: String, from: Int, to: Int): MusicBook = when (id) {
        UP_NEXT -> copy(queue = queue.copy(order = lineup.map { it.uri }.moveItem(from, to)))
        ALL_MUSIC -> copy(tracks = tracks.moveItem(from, to))
        FAVORITES -> copy(likes = likes.moveItem(from, to))
        else -> updateList(id) { it.copy(ids = it.ids.moveItem(from, to)) }
    }

    fun playFrom(
        id: String, first: String?, shuffle: Boolean = queue.shuffle,
        album: List<LibraryTrack> = emptyList(), random: Random = Random.Default
    ): MusicBook {
        if (id == UP_NEXT) return this
        val updated = copy(queue = TrackQueue(id), preview = if (id == OPEN_ALBUM) album else emptyList())
        if (!shuffle) return updated
        val ids = updated.group(id).map { it.uri }
        return updated.copy(queue = updated.queue.shuffle(ids, first, random))
    }

    fun shuffle(enabled: Boolean, first: String?, random: Random = Random.Default): MusicBook {
        val ordered = queue.copy(order = emptyList(), shuffle = false)
        val ids = ordered.arranged(group(queue.source).map { it.uri })
        return copy(queue = if (enabled) ordered.shuffle(ids, first, random) else ordered)
    }

    fun playNext(track: LibraryTrack, current: String?): MusicBook {
        if (track.uri == current) return this
        val updated = if (queue.source == OPEN_ALBUM && preview.any { it.uri == track.uri }) this else add(listOf(track))
        return updated.copy(queue = updated.queue.afterCurrent(lineup.map { it.uri }, current, track.uri))
    }
}
