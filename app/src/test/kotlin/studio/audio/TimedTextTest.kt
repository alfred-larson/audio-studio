package studio.audio

// Standalone JVM regression test, compiled with TimedText.kt.
fun main() {
    val parsed = parseLyrics("[ar:Artist]\n[offset:100]\n[00:02.30][00:03.4]B\n[00:01.100]A\n[00:05.001]")
    check(parsed.synced)
    check(parsed.lines.map { it.ms } == listOf(1000L, 2200L, 3300L, 4901L))
    check(parsed.indexAt(999) == -1)
    check(parsed.indexAt(1000) == 0)
    check(parsed.indexAt(3299) == 1)
    check(parsed.indexAt(3300) == 2)
    check(parsed.indexAt(5000) == 3)
    check(!parseLyrics("A\nB").synced)
    check(parseLyrics(timedRow(123456, "Test")).lines.single() == Cue(123456, "Test"))
    check(cleanSongName("pr1smfl0w_-_pr1sm013_(mp3.mn)") == "pr1smfl0w - pr1sm013")
    check(cleanSongName("pr1smfl0w — pr1sm015 (www.lightaudio.ru)") == "pr1smfl0w — pr1sm015")
    println("LRC times, offsets, multiline stamps, seek boundaries, plain text, filenames OK")
}
