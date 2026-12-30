package studio.audio

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.IOException

fun main() {
    runBlocking {
        fun song(name: String) = LibraryTrack(DAV_REF + name, "$name.ogg")
        fun page(path: List<String>, children: List<String>, audio: List<String>) =
            WebPage(path, children.map { WebFolder(it, it) }, audio.map(::song))
        val root = page(listOf("Music"), listOf("A", "B", "B", ".", ".private", "../", "C", "D"),
            listOf("Intro", "Intro", "★★★"))
        check(root.filter("~~~").tracks.isEmpty() && root.filter("★").tracks.single().title == "★★★")
        val pending = WebCollection.start(root)
        check(pending.hasMore && pending.tracks.size == 2 && pending.visited == 0)
        val requests = arrayListOf<List<String>>()
        var index = pending
        val error = runCatching {
            index.more({ path ->
                requests.add(path)
                when (path.last()) {
                    "A" -> page(path, listOf("Subfolder"), listOf("Intro", "Take 1"))
                    "B" -> throw WebFolderUnavailable("Недоступно")
                    "C" -> throw IOException("offline")
                    else -> error("Excess request")
                }
            }) { index = it }
        }.exceptionOrNull()
        check(error is IOException && index.visited == 2 && index.skipped == 1)
        check(index.tracks.map { it.title } == listOf("Intro", "★★★", "Take 1"))
        check(pending.visited == 0 && pending.tracks.size == 2)
        val snapshot = index
        check(runCatching {
            index.more({ throw CancellationException() }) { error("cancelled request published") }
        }.exceptionOrNull() is CancellationException && index === snapshot)
        check(runCatching {
            index.more({ page(listOf("Sibling"), emptyList(), emptyList()) }) { error("foreign path published") }
        }.exceptionOrNull() is IllegalArgumentException && index === snapshot)
        index.more({ path ->
            requests.add(path)
            page(path, emptyList(), listOf("Take " + path.last()))
        }) { index = it }
        check(!index.hasMore && index.visited == 5 && index.skipped == 1)
        check(requests == listOf("Music/A", "Music/B", "Music/C", "Music/C", "Music/D", "Music/A/Subfolder")
            .map { it.split('/') })
        check(index.page.filter("Subfolder").tracks.single().name == "Take Subfolder.ogg")
        index.more({ error("read after completion") }) { error("update after completion") }
        var n = 0
        var deep = WebCollection.start(page(emptyList(), listOf("folder"), emptyList()))
        while (deep.hasMore) {
            val begin = n
            deep.more({ path ->
                n++
                page(path, listOf("folder"), listOf("Depth $n"))
            }) { deep = it }
            check(n - begin in 1..WEB_BATCH)
            if (n == WEB_BATCH) check(deep.hasMore)
        }
        check(deep.limited && n == 95 && deep.tracks.size == n)
        val broad = WEB_FOLDER_LIMIT + 500
        var wide = WebCollection.start(page(emptyList(), List(broad) { it.toString() }, emptyList()))
        while (wide.hasMore) {
            wide.more({ path -> page(path, emptyList(), listOf("Track " + path.last())) }) { wide = it }
        }
        check(wide.visited == WEB_FOLDER_LIMIT && wide.limited && wide.tracks.size == WEB_FOLDER_LIMIT)
        val giant = WebCollection.start(page(emptyList(), listOf("overflow"), List(WEB_TRACK_LIMIT + 200) { it.toString() }))
        check(giant.limited && !giant.hasMore && giant.tracks.size == WEB_TRACK_LIMIT)
        check(giant.page.filter("11999").tracks.single().title == "11999")
        val ids = List(750) { "A".repeat(6100) + it }
        val bounded = WebCollection.start(WebPage(emptyList(), emptyList(), ids.map { LibraryTrack(DAV_REF + it, "Clip") }))
        check(bounded.limited && bounded.tracks.size < ids.size)
        println("WebDAV subfolders: Depth 1, batches of 12, 95 levels, 512 folders, 12k files, cancellation, skip, ordered retry and size guard OK")
    }
}
