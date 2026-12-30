package studio.audio

import java.util.Locale

internal enum class DeviceTab(private val caption: StudioLabel) {
    TRACKS(StudioLabel("Треки", "Tracks", "Треки")), ALBUMS(StudioLabel("Альбомы", "Albums", "Альбоми")), ARTISTS(StudioLabel("Артисты", "Artists", "Виконавці")), FOLDERS(StudioLabel("Папки", "Folders", "Папки"));

    val label: String get() = caption.text
}

internal enum class DeviceSort(private val caption: StudioLabel) {
    RECENT(StudioLabel("Сначала новые", "Newest first", "Спочатку нові")), NAME(StudioLabel("По названию", "By name", "За назвою")), ARTIST(StudioLabel("По артисту", "By artist", "За виконавцем")), LENGTH(StudioLabel("Сначала длинные", "Longest first", "Спочатку найдовші"));

    val label: String get() = caption.text
}

/** A MediaStore row, read without opening the audio file. The filename stays
 * searchable even if tags completely replace it in the on-screen title. */
internal class DeviceSong(
    val track: LibraryTrack,
    internal val filename: String,
    val date: Long,
    val albumId: Long,
    val trackNo: Int,
    val music: Boolean,
    val directory: String
) {
    val titleKey by lazy { searchKey(track.title) }
    val artistKey by lazy { searchKey(track.artist) }
    private val filenameKey by lazy { searchKey(filename) }

    fun match(query: LibraryQueryText) = query.score(track, filenameKey)

    companion object {
        private fun String?.tag() = this?.trim()?.takeUnless { it.equals("<unknown>", true) }
            ?.mediaLabel(160).orEmpty()

        fun read(
            uri: String, rawName: String?, title: String?, artist: String?, album: String?,
            path: String?, millis: Long, date: Long, albumId: Long, trackNo: Int, music: Boolean
        ): DeviceSong {
            val name = rawName.tag()
            val suffix = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                .takeIf { it in audioExtensions } ?: "audio"
            val display = title.tag().ifEmpty { name.withoutAudioExtension() }.ifEmpty { localText("Аудиозапись", "Audio recording", "Аудіозапис") }
            val folder = path.orEmpty().trim('/').split('/').filter { it.isNotBlank() }
                .map { it.mediaLabel(100) }.filter { it.isNotBlank() }.joinToString("/").takeLast(384)
            val item = LibraryTrack(
                uri = uri, name = "$display.$suffix", artist = artist.tag(), album = album.tag(),
                seconds = (millis / 1000).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
                folder = folder.ifEmpty { localText("На устройстве", "On device", "На пристрої") }, number = trackNo.coerceIn(0, 99_999)
            )
            return DeviceSong(item, name, date, albumId, trackNo, music, folder)
        }
    }
}

internal data class DeviceGroup(
    val id: String,
    val title: String,
    val detail: String,
    val cover: String
)

internal class DevicePage(
    val tracks: List<LibraryTrack> = emptyList(),
    val groups: List<DeviceGroup> = emptyList(),
    val group: DeviceGroup? = null
)

/** Sorting and grouping are done off the UI thread. Opening a group
 * reuses the per-section index and preserves album track numbers. */
internal class DeviceIndex(data: List<DeviceSong>) {
    private val all = data.distinctBy { it.track.uri }
    internal val music by lazy { all.filter { it.music } }
    internal val musicByUri by lazy { music.associateBy { it.track.uri } }
    val count get() = all.size
    val hasOther by lazy { music.size < all.size }
    private val title = compareBy<DeviceSong> { it.titleKey }.thenBy { it.track.uri }
    private val recent = compareByDescending<DeviceSong> { it.date }.then(title)
    private val artist = compareBy<DeviceSong> { it.artistKey.isBlank() }.thenBy { it.artistKey }.then(title)
    private val length = compareByDescending<DeviceSong> { it.track.seconds }.then(title)
    private val album = compareBy<DeviceSong> { it.trackNo.takeIf { n -> n > 0 } ?: Int.MAX_VALUE }.then(title)

    private class Category(val group: DeviceGroup, val songs: List<DeviceSong>) {
        val key by lazy { searchKey(group.title + " " + group.detail) }
    }

    private fun categories(tab: DeviceTab, source: List<DeviceSong>): Map<String, Category> {
        val grouped = source.groupBy { song ->
            val t = song.track
            when (tab) {
                DeviceTab.ALBUMS -> when {
                    t.album.isBlank() -> "unnamed/" + song.directory
                    song.albumId > 0L -> "id/" + song.albumId
                    else -> "name/" + t.album.lowercase(Locale.ROOT) + "/" + t.artist.lowercase(Locale.ROOT)
                }
                DeviceTab.ARTISTS -> t.artist.lowercase(Locale.ROOT)
                DeviceTab.FOLDERS -> song.directory
                DeviceTab.TRACKS -> error("Tracks have no groups")
            }
        }
        val sections = grouped.map { (id, entries) ->
            val first = entries.first().track
            val name = when (tab) {
                DeviceTab.ALBUMS -> first.album.ifBlank { localText("Без альбома", "Unknown album", "Невідомий альбом") }
                DeviceTab.ARTISTS -> first.artist.ifBlank { localText("Без исполнителя", "Unknown artist", "Невідомий виконавець") }
                else -> first.folder.substringAfterLast('/')
            }
            val context = when (tab) {
                DeviceTab.ALBUMS -> when {
                    first.album.isBlank() -> first.folder
                    entries.any { it.track.artist != first.artist } -> localText("Разные исполнители", "Various artists", "Різні виконавці")
                    else -> first.artist
                }
                DeviceTab.FOLDERS -> first.folder.substringBeforeLast('/', "")
                else -> ""
            }
            val detail = listOf(context, trackCountText(entries.size)).filter { it.isNotEmpty() }.joinToString(" · ")
            Category(DeviceGroup(id, name, detail, first.uri), entries)
        }
        return sections.sortedBy { it.key }.associateBy { it.group.id }
    }

    private val albums by lazy { categories(DeviceTab.ALBUMS, music) }
    private val artists by lazy { categories(DeviceTab.ARTISTS, music) }
    private val folders by lazy { categories(DeviceTab.FOLDERS, music) }
    private val allAlbums by lazy { categories(DeviceTab.ALBUMS, all) }
    private val allArtists by lazy { categories(DeviceTab.ARTISTS, all) }
    private val allFolders by lazy { categories(DeviceTab.FOLDERS, all) }

    fun view(
        tab: DeviceTab, includeOther: Boolean, query: String, order: DeviceSort,
        selected: String? = null
    ): DevicePage {
        val search = LibraryQueryText(query)
        val words = searchKey(query).split(' ').filter(String::isNotEmpty).take(16)
        val sort = when (order) {
            DeviceSort.NAME -> title
            DeviceSort.RECENT -> recent
            DeviceSort.ARTIST -> artist
            DeviceSort.LENGTH -> length
        }
        if (tab == DeviceTab.TRACKS) {
            val entries = if (includeOther) all else music
            return DevicePage(tracks = search.filter(entries) { it.match(search) }.sortedWith(sort).map { it.track })
        }
        val buckets = when (tab) {
            DeviceTab.ALBUMS -> if (includeOther) allAlbums else albums
            DeviceTab.ARTISTS -> if (includeOther) allArtists else artists
            else -> if (includeOther) allFolders else folders
        }
        val group = selected?.let(buckets::get)
        if (group != null) {
            val comparator = if (tab == DeviceTab.ALBUMS) album else sort
            return DevicePage(
                tracks = search.filter(group.songs) { it.match(search) }.sortedWith(comparator).map { it.track },
                group = group.group
            )
        }
        return DevicePage(groups = search.filter(buckets.values.toList()) { category ->
            if (words.isNotEmpty() && words.all { it in category.key }) 1 else {
                var best = -1
                for (song in category.songs) {
                    best = maxOf(best, song.match(search).let { if (it in 0..8) 10 else it })
                    if (best == 10) break
                }
                best
            }
        }.map { it.group })
    }
}
