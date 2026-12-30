package studio.audio

import org.json.JSONObject

fun main() {
    val preferences = ExportOptions()
    val unedited = planExport("Проверка 01.MP3", preferences, true, false)
    check(unedited.method == ExportMethod.ORIGINAL && unedited.filename == "Проверка 01.MP3")
    for (ext in listOf("mp3", "m4a", "flac", "wav", "opus", "ogg")) {
        val tags = planExport("Проверка 01.$ext", preferences, true, true)
        check(tags.method == ExportMethod.TAGS && tags.hasTags)
        check(tags.filename.endsWith(" - edited.$ext"))
        for (changes in listOf(true, false)) {
            val processed = planExport("Input.$ext", preferences, false, changes)
            check(processed.method == ExportMethod.RENDER && processed.format == ExportFormat.WAV)
            check(processed.options.bits == 32 && processed.options.rate == 48000)
            check(processed.filename.endsWith(".wav"))
        }
        val raw = planExport("Трек.$ext", preferences.copy(
            bits = 16, rate = 96000, renderPolicy = RenderPolicy.FLOAT_RAW
        ), true, false)
        check(raw.method == ExportMethod.RENDER && raw.format == ExportFormat.WAV)
        check(raw.options.rate == 48000 && raw.options.bits == 32 && raw.filename.endsWith(".wav"))
    }
    for (format in ExportFormat.entries.filter { it != ExportFormat.AUTO }) {
        val plan = planExport("Clear.aac", preferences.copy(format = format), true, false)
        check(plan.method == ExportMethod.RENDER && plan.filename.endsWith("." + format.extension))
        check(fallbackAudioMime(format.extension).startsWith("audio/"))
        check(plan.hasTags == (format !in setOf(ExportFormat.AAC, ExportFormat.AIFF)))
        if (plan.format.canEmbedCover) check(plan.hasTags)
    }
    check(planExport("source.xyz", preferences, true, false).method == ExportMethod.ORIGINAL)
    check(planExport("unknown", preferences, true, true).method == ExportMethod.RENDER)
    for (base in listOf("🌙".repeat(90), "Test.🌗.🌝".repeat(80), "é錄音".repeat(140), "я".repeat(1000))) {
        for (untouched in listOf(true, false)) {
            val name = planExport("../$base.mp3", preferences, untouched, false).filename
            check(name.toByteArray().size < 235 && !name.startsWith('.') && "/" !in name && "�" !in name)
            check(name.endsWith(if (untouched) ".mp3" else ".wav"))
        }
    }
    val specimen = TrackTags("  紙 + звук \n 1\tHTTPs://site.example/SECRET?q=9  ",
        "-new key=art; -map 1", "T\u202Eest", "2016", "3/12", false)
    val clean = specimen.cleaned()
    check(clean.title == "紙 + звук 1" && clean.album == "T est")
    check(clean == TrackTags.read(JSONObject(specimen.json().toString())))
    check("SECRET" !in clean.arguments().toString())
    check(clean.arguments()[3] == "artist=-new key=art; -map 1")
    check(clean.arguments().chunked(2).all { it.size == 2 && it[0] == "-metadata" })
    check(TrackTags().arguments().isEmpty())
    check(TrackTags.read(null) == null)
    for (n in listOf("1", "01", "65535/65535", "1/2", "02/22", "")) check(TrackTags.validNumber(n))
    for (n in listOf("0", "12/5", "-1", "65536", "1/66666", "/1", "1/2/3")) check(!TrackTags.validNumber(n))
    val session = SavedSession("1.mp3", "1.input", "1.pcm", 0, 75601, 450,
        defaultParams(), RepeatMode.TRACK, false, true, preferences)
    val marked = session.copy(tags = specimen)
    val text = encodeSession(marked)
    check("SECRET" !in text.toString())
    val restored = decodeSession(text, 75601)
    check(restored.tags == clean && !session.matchesProject(restored))
    check(decodeSession(encodeSession(session), 75601).tags == null)
    println("Export plans: original/remux/render, clean tags, 9 formats, Unicode filenames and project recovery OK")
}
