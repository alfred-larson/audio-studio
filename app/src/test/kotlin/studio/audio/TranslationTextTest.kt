package studio.audio

// Host JVM tests. All examples are made up and never require a network request.
fun main() {
    val raw = "[00:01]Are you there?\n[00:02]♪\n[00:03]\n[00:04][00:09]It's me\n[00:10][Outro]"
    val rows = parseLyrics(raw).translatable()
    check(rows.map { it.index } == listOf(0, 3, 4))
    check(parseLyrics("Инструментальная композиция").translatable().isEmpty())
    check(parseLyrics("[Chorus]\n[Verse 2]\n(instrumental)\n[hello]").translatable().single().text == "[hello]")
    val part = translationParts(rows, rows.map { it.index }.toSet(), 0).single()
    check("俄语" in part.prompt("ru") && "英语" in part.prompt("en"))
    check(translationLanguages.all { languageLabel(it).isNotBlank() })
    check("[3] It's me" in part.prompt("ru"))
    val received = mutableMapOf<Int, String>()
    val stream = TranslationStream(part) { id, text -> received[id] = text }
    stream.append("intro\n[1] Ты")
    check(received.isEmpty())
    stream.append(" здесь?\r\n[3] Это я\n[3] ошибка\n[73] нет\n［2］ Это я")
    check(received == mapOf(0 to "Ты здесь?", 4 to "Это я"))
    stream.flush()
    check(received[3] == "Это я")
    check(translationKey(rows, "ru") != translationKey(rows, "fr"))
    check(translationKey(rows, "ru") != translationKey(rows.drop(1), "ru"))
    check(translationKey(rows, "ru") == translationKey(parseLyrics("[offset:123]\n$raw").translatable(), "ru"))
    val many = (0..122).map { SourceLine(it, "Line $it") }
    val parts = translationParts(many, many.indices.toSet(), 85)
    check(parts.first().targets.first() == 85 && parts.first().rows.first().index == 82)
    check(parts.flatMap { it.targets }.sorted() == many.indices.toList())
    val retry = translationParts(many, setOf(42), 0).single()
    check(retry.rows.size == 7)
    received.clear()
    val retryStream = TranslationStream(retry) { id, text -> received[id] = text }
    retryStream.append("[1] лишнее\n[4] верно\n[5] пропустить\n")
    check(received == mapOf(42 to "верно"))
    val normal = parseLyrics("I was twelve when I met you\nTwelve roses by the door").translatable()
    check("cops" !in translationSource(normal) && slangHints(normal, "ru").isEmpty())
    val slang = parseLyrics("My day one heard the sirens\nTwelve at my door\nI was twelve at the time").translatable()
    check("the cops at my door" in translationSource(slang))
    check("I was twelve at the time" in translationSource(slang))
    check(slang[1].text.startsWith("Twelve"))
    check("day one" in slangHints(slang, "ru") && slangHints(slang, "es").isEmpty())
    println("Translation ids, SSE chunks, gaps, retry context, language cache and idioms OK")
}
