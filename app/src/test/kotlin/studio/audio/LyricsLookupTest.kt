package studio.audio

import kotlinx.coroutines.runBlocking

// Verify the order of the actual requests (including *not* searching by artist
// as if it were the title). The synthetic server deliberately returns decoys.
fun main() = runBlocking {
    val target = SongInfo("After Dark", "Low Tide", 120.0)
    fun parse(name: String, title: String? = null, artist: String? = null) =
        identifySong(name, title, artist, 120.0)
    check(parse("Low_Tide_-_After_Dark_(mp3.mn).mp3") == target.copy(inferredOrder = true))
    check(parse("After Dark — Low Tide.FLAC", artist = "Low Tide") == target)
    check(parse("After Dark – Low Tide.mp3", title = "After Dark") == target)
    check(parse("Low Tide - After Dark.opus", title = "After Dark") == target)
    check(parse("audio.mp3", "After Dark - Low Tide", "Low Tide") == target)
    check(parse("audio.mp3", "Low Tide - After Dark", "Low Tide") == target)
    check(parse("random.m4a", "After Dark - Live", "Low Tide").title == "After Dark - Live")
    check(parse("Moon-rise.flac", artist = "<unknown>").title == "Moon-rise")
    check(parse("04. Low Tide—After Dark (320 kbps).flac") == target.copy(inferredOrder = true))
    check(parse("11 - Low Tide - After Dark [Official Video].mp3") == target.copy(inferredOrder = true))
    check(parse("file.mp3", "After Dark (feat. Guest)", "Low Tide - Topic") == target)
    check(parse("100 dots - Track.flac").artist == "100 dots")
    check(parse("6 - Song.mp3").artist == "6")
    check(parse("pr1smfl0w_-_pr1sm013_(mp3.mn).mp3").title == "pr1sm013")
    check(parse("Echo - Copper.mp3").artist == "Echo")
    val calls = mutableListOf<Pair<String, String>>()
    val correct = LyricsChoice(target, "", 1, true, false)
    val swapped = correct.copy(info = target.reversed(), id = 2)
    val first = correct.copy(info = SongInfo("AFTER DARK", "Different artist", 121.0), id = 3, synced = false)
    val second = correct.copy(info = target.copy(artist = "Another artist"), id = 4)
    val preferred = findAutomaticLyrics(target) { title, artist ->
        calls += title to artist
        listOf(swapped, first, correct)
    }
    check(preferred.selected == correct && calls == listOf("After Dark" to "Low Tide"))
    calls.clear()
    val fallback = findAutomaticLyrics(target) { title, artist ->
        calls += title to artist
        if (artist.isEmpty()) listOf(swapped, first, second) else listOf(swapped)
    }
    check(fallback.selected == first && !fallback.reversed)
    check(calls == listOf("After Dark" to "Low Tide", "After Dark" to ""))
    val far = first.copy(info = first.info.copy(duration = 255.0))
    check(findAutomaticLyrics(target) { _, _ -> listOf(far, first, second) }.selected == first)
    check(findAutomaticLyrics(target) { _, _ -> listOf(far) }.selected == null)
    val multi = correct.copy(info = target.copy(artist = "Low Tide (Отлив)"))
    check(findAutomaticLyrics(target.copy(artist = "Отлив")) { _, artist ->
        check(artist == "Отлив")
        listOf(multi)
    }.selected == multi)
    calls.clear()
    val noArtist = findAutomaticLyrics(parse("After Dark.mp3")) { title, artist ->
        calls += title to artist
        listOf(swapped, first, second)
    }
    check(noArtist.selected == first && calls == listOf("After Dark" to ""))
    calls.clear()
    val reversed = findAutomaticLyrics(parse("After Dark - Low Tide.mp3")) { title, artist ->
        calls += title to artist
        listOf(correct)
    }
    check(reversed.selected == correct && reversed.reversed)
    check(calls == listOf("Low Tide" to "After Dark"))
    val unrelated = correct.copy(info = SongInfo("Eldin", "Another songwriter", 185.0))
    val shade = correct.copy(info = SongInfo("shade of a sunrise", "c0ncertt", 140.0))
    val painted = correct.copy(info = SongInfo("Paint My Sail White", "Coral Signal", 122.0))
    suspend fun find(name: String, seconds: Double) = findAutomaticLyrics(
        identifySong(name, null, null, seconds)
    ) { title, artist ->
        if (artist.isNotEmpty()) emptyList() else when (title) {
            "eldin" -> listOf(unrelated)
            "shade of sunrise" -> listOf(shade, shade.copy(info = shade.info.copy(artist = "Coral Signal")))
            "paint my" -> listOf(painted)
            else -> emptyList()
        }
    }
    check(find("shade of sunrise - eldin.mp3", 140.1).let { it.selected == shade && it.reversed })
    check(find("paint my blue sail - eldin.mp3", 122.0).let { it.selected == painted && it.reversed })
    check(find("eldin - paint my blue sail", 122.8).let { it.selected == painted && !it.reversed })
    check(find("paint my blue sail", 345.0).selected == null)
    check(findAutomaticLyrics(target) { _, _ -> listOf(swapped) }.selected == null)
    check(findAutomaticLyrics(target) { _, _ -> emptyList() }.choices.isEmpty())

    val placeholder = correct.copy(synced = false, instrumental = true)
    calls.clear()
    val withText = findAutomaticLyrics(target) { title, artist ->
        calls += title to artist
        if (artist.isEmpty()) listOf(placeholder, far, first, second) else listOf(placeholder)
    }
    check(withText.selected == first && !withText.missingText)
    check(calls == listOf("After Dark" to "Low Tide", "After Dark" to ""))
    check(placeholder !in withText.choices)

    // Stale flags can claim a synced text exists even when /get is empty.
    val downloads = mutableListOf<Long>()
    val stale = findAutomaticLyrics(target, read = {
        downloads += it.id
        if (it.id == correct.id) "[00:00.00][Instrumental]" else "A usable line"
    }) { _, _ -> listOf(correct, first, second) }
    check(stale.selected == first && stale.text == "A usable line")
    check(downloads == listOf(correct.id, first.id))
    check(correct !in stale.choices)

    val port = identifySong("fog in my port - eldin.mp3", null, null, 125.4)
    val empty = placeholder.copy(info = SongInfo("fog in my port", "c0ncertt", 126.0))
    val albumHit = correct.copy(info = SongInfo("Around My Port", "Silver Beacon", 218.0))
    val lookalike = correct.copy(info = SongInfo("fog in my ports", "Other", 125.4))
    val result = findAutomaticLyrics(port, read = { error("Unexpected download") }) { title, artist ->
        check(title == "eldin" || title == "fog in my port")
        if (artist.isBlank() && title == "fog in my port") listOf(albumHit, empty, lookalike) else emptyList()
    }
    check(result.missingText && result.reversed && result.selected == null && result.choices.isEmpty())
    val manual = manualLyricsChoices("fog in my port", listOf(albumHit, empty, lookalike), 125.4)
    check(manual.missingText && manual.choices.isEmpty())
    check(manualLyricsChoices("After Dark", listOf(placeholder, first, far), 120.0).choices == listOf(first, far))
    val crowded = findAutomaticLyrics(target, byTitle = { title ->
        check(title == "After Dark")
        listOf(far, first, second)
    }) { _, artist -> if (artist.isEmpty()) List(20) { albumHit } else emptyList() }
    check(crowded.selected == first)
    val shortPage = findAutomaticLyrics(target, byTitle = { error("Unnecessary lookup") }) { _, _ ->
        listOf(far, albumHit)
    }
    check(shortPage.selected == null)
    val emptyExact = findAutomaticLyrics(target, byTitle = { error("An empty match already identifies this track") }) { _, artist ->
        if (artist.isEmpty()) List(20) { albumHit } else listOf(placeholder)
    }
    check(emptyExact.selected == null && emptyExact.missingText)
    val artistPage = List(20) { correct.copy(info = SongInfo("Another Track", "Low Tide", 120.0)) }
    val homonym = findAutomaticLyrics(parse("Low Tide - After Dark.mp3"),
        byTitle = { error("Do not search an artist-only result page for a song with the artist's name") }
    ) { title, artist -> if (artist.isEmpty() && title == "Low Tide") artistPage else emptyList() }
    check(homonym.selected == null)
    check(!hasLyricsText("Инструментальная композиция"))
    check(!hasLyricsText("[ar:Artist]\n[00:04.20]\n[00:17.2](instrumental)"))
    check(hasLyricsText("[Instrumental]\nA real verse"))
    check(hasLyricsText("[00:00.00]Instrumental\n[00:05.00]詞"))
    println("Lyrics lookup OK: filename order, length, aliases, empty records, stale links and cache")
}
