package studio.audio

fun main() {
    val old = StudioLanguage.current
    try {
        check(StudioLanguage.from("uk") == StudioLanguage.UK)
        check(StudioLanguage.from("en") == StudioLanguage.EN)
        check(StudioLanguage.from("ru") == StudioLanguage.RU)
        var checks = 0
        val first = StudioLanguage.atLaunch(null, null) { checks++; "uk" }
        check(first == StudioLanguage.UK && checks == 1)
        repeat(5) {
            check(StudioLanguage.atLaunch(null, first.tag) { checks++; "en" } == first)
        }
        check(StudioLanguage.atLaunch("ru", "uk") { checks++; "en" } == StudioLanguage.RU)
        check(StudioLanguage.atLaunch(null, "en") { checks++; "ru" } == StudioLanguage.EN)
        check(checks == 1)
        val state = StudioLayout.decode(null).toggle(LayoutZone.EDITOR, "orbit")
        val stored = state.encode()
        val speed = Controls.speed
        val player = LayoutZone.PLAYER
        val lyrics = LayoutZone.PAGES.labels.getValue("WORDS")
        val counts = listOf(0, 1, 2, 5, 11, 12, 21, 22)
        StudioLanguage.current = StudioLanguage.RU
        check(speed.title == "Скорость" && player.title == "Плеер")
        check(counts.map(::trackCountText) ==
            listOf("0 треков", "1 трек", "2 трека", "5 треков", "11 треков", "12 треков", "21 трек", "22 трека"))
        StudioLanguage.current = StudioLanguage.EN
        check(speed.title == "Speed" && player.title == "Player")
        check(lyrics.text == "Lyrics" && Controls.pitch.title == "Pitch")
        check(counts.map(::trackCountText) == counts.map { if (it == 1) "1 track" else "$it tracks" })
        check(StudioLayout.decode(stored) == state)
        StudioLanguage.current = StudioLanguage.UK
        check(speed.title == "Швидкість" && player.title == "Плеєр")
        check(Controls.pitch.title == "Висота тону")
        check(counts.map(::trackCountText) ==
            listOf("0 треків", "1 трек", "2 треки", "5 треків", "11 треків", "12 треків", "21 трек", "22 треки"))
        check(StudioLayout.decode(stored) == state)
        StudioLanguage.current = StudioLanguage.RU
        check(speed.title == "Скорость" && lyrics.text == "Текст" && state.encode() == stored)
    } finally {
        StudioLanguage.current = old
    }
}
