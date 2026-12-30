package studio.audio

import kotlin.random.Random

fun main() {
    val complex = parseLyrics(
        "[offset:125]\n[00:02.000][00:12.000]<00:02.000>Первый <00:02.500>второй <00:03.025>третий<00:03.500>"
    )
    val a = complex.lines[0]
    val b = complex.lines[1]
    check(a.text == "Первый второй третий")
    check(a.words == listOf(WordMark(1875, 0), WordMark(2375, 7), WordMark(2900, 14), WordMark(3375, 20)))
    check(b.text == a.text && b.words == a.words.map { it.copy(ms = it.ms + 10000) })
    check(a.wordAt(1874) == -1 && a.wordAt(1875) == 0 && a.wordAt(2374) == 0 && a.wordAt(2375) == 1)
    check(a.wordAt(3374) == 2 && a.wordAt(3375) == -1)
    check(a.timeAt(0) == 1875L && a.timeAt(10) == 2375L && a.timeAt(999) == 2900L)
    check(timedCue(250, "Крас<00:00.500>ный").words.last() == WordMark(500, 4))
    check(timedCue(250, "💜 <00:00.500>цвет").words.last() == WordMark(500, 3))
    check(timedCue(250, "A <00:00.100>B") == Cue(250, "A B"))
    check(timedCue(250, "<00:01.200>A <00:01.100>B") == Cue(250, "A B"))
    check(timedCue(250, "A <00:00.250>B").words.isEmpty())
    check(timedCue(250, "<00:00.500>A").wordAt(499) == -1)
    check(timedCue(250, "A <3 B").text == "A <3 B")

    val vtt = parseLyrics("\uFEFFWEBVTT\n\nNOTE clock\n00:01.000 --> 00:01.200\nignored\n\n" +
        "cue-test\n00:01:00.050 --> 00:01:01.750 align:start\n<v Test>Раз <00:01:00.750><b>два</b>\nтри\n\n" +
        "01:03.000 --> 01:04.000\n<c.fit>Финиш &amp; пауза</c>")
    check(vtt.lines.size == 4 && vtt.synced)
    check(vtt.lines.first().text == "Раз два три" && vtt.lines.first().timeAt(5) == 60750L)
    check(vtt.lines.first().wordAt(60699) == 0)
    check(vtt.indexAt(59999) == -1 && vtt.indexAt(61749) == 0 && vtt.indexAt(61750) == 1)
    check(vtt.lines[2].text == "Финиш & пауза" && vtt.lines[3] == Cue(64000, ""))
    val srt = parseLyrics("1\r\n00:00:02,002 --> 00:00:04,700\r\n<i>Первый</i>\r\n\r\n" +
        "2\r\n00:00:04,700 --> 00:00:07,009\r\nВторой")
    check(srt.lines == listOf(Cue(2002, "Первый"), Cue(4700, "Второй"), Cue(7009, "")))
    check(!parseLyrics("alpha --> beta").synced)
    check(parseLyrics("[00:01]a\n[00:02]b").lines.all { it.words.isEmpty() })
    check(!hasLyricsText("[00:00.100]".repeat(9000) + "tag"))
    check(!hasLyricsText(("A\n").repeat(5001)))
    val random = Random(4001)
    repeat(15000) {
        val n = random.nextInt(0, 5000).toLong()
        val ms = if (random.nextBoolean()) n else 5000L - n
        val expected = when (ms) {
            in 1875L..2374L -> 0
            in 2375L..2899L -> 1
            in 2900L..3374L -> 2
            else -> -1
        }
        check(a.wordAt(ms) == expected)
    }
    println("Enhanced LRC, SYLT marks, duplicate offsets, WebVTT cues, SRT silences and 15000 forward/reverse jumps OK")
}
