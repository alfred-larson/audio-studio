package studio.audio

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

fun main() {
    val server = ServerAccess.create("https://open.example", "TEST_ONLY_SERVER")
    val portal = JellyPortal.create("https://jelly.example", "6.23")
    val jelly = JellyServer(portal, "TEST_ONLY_JELLY_SERVER", "0123456789abcdef0123456789abcdef")
    val openAccess = SearchAccess(server, true)
    val both = listOf(openAccess, SearchAccess(jelly, true))
    val disabled = listOf(SearchAccess(server, false), SearchAccess(jelly, false))
    val calls = mutableListOf<Pair<String, ServerQuery>>()
    var rejected = true
    val delay = CompletableDeferred<Unit>()
    runBlocking {
        val finder = ServerLookup(this, { target, query ->
            calls.add(target.host to query)
            if (query.term == "stop") delay.await()
            if (target === jelly && rejected) error("test")
            ServerPage(tracks = listOf(LibraryTrack("studio:server/fake", query.term)))
        }, { "Ошибка сервера" })
        for (term in listOf("", " ", "https://music.example?token=hidden", "unsafe\nquery", "file:///test"))
            check(finder.submit(term, both).isEmpty())
        check(finder.submit("valid", disabled).isEmpty())
        yield()
        check(calls.isEmpty())
        val first = finder.submit("  Одна волна  ", both + openAccess)
        check(first.size == 2)
        yield()
        check(calls.size == 2 && calls.map { it.first }.toSet() == setOf("open.example", "jelly.example"))
        check(calls.all { it.second == ServerQuery(ServerSection.TRACKS, "Одна волна") })
        check(first.first().result.value.page?.tracks?.single()?.name == "Одна волна")
        check(first.last().result.value.error == "Ошибка сервера")
        rejected = false
        first.last().load()
        first.last().load()
        first.first().load()
        yield()
        check(calls.size == 3 && first.all { it.result.value.page != null })
        val second = finder.submit("stop", both)
        yield()
        check(calls.size == 5 && second.all { it.result.value.loading })
        val last = finder.submit("x".repeat(300), listOf(openAccess))
        delay.complete(Unit)
        second.last().load()
        yield()
        check(calls.size == 6 && calls.last().second.term.length == 180)
        check(second.none { it.result.value.page != null } && last.single().result.value.page != null)
        finder.clear()
        second.first().load()
        yield()
        check(calls.size == 6)
    }
    println("Combined search: explicit opt-in, no URL submission, independent errors, retry, cancellation and stale results OK")
}
