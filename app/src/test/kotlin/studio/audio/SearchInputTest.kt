package studio.audio

import kotlin.random.Random

fun main() {
    val blank = SearchInput()
    check(blank.submit().submitted == null)
    for (url in listOf("https://example.com/song", " WWW.Example.com ", "content://local/42", "file:///data/music")) {
        check(blank.edit(url).submit().submitted == null)
    }
    val first = blank.edit("  Shade of Sunrise  ")
    check(first.submitted == null)
    val submitted = first.submit()
    check(submitted.submitted == "Shade of Sunrise")
    check(submitted.edit("Shade of Sunrise").submitted == submitted.submitted)
    check(submitted.reset().submitted == null && submitted.reset().term == submitted.term)
    check(submitted.edit("Eldin").edit(first.text).submitted == null)
    check(blank.edit("x".repeat(9000)).text.length == 180)
    val rand = Random(624)
    var state = blank
    repeat(6000) {
        val text = "Звук № " + rand.nextInt(512) + " 🎚"
        val prev = state
        state = state.edit(text)
        if (state.term != prev.term) check(state.submitted == null)
        if (rand.nextBoolean()) {
            state = state.submit()
            check(state.submitted == text)
        }
    }
    println("Explicit submit, changed query, source reset, 6000 edits, links kept out of search OK")
}
