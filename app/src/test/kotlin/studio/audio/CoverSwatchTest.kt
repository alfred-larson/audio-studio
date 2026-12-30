package studio.audio

import kotlin.random.Random

fun main() {
    val size = 48 * 48
    fun sample(color: Long, count: Int = size, other: Long = 0xff111111L) =
        IntArray(size) { if (it < count) color.toInt() else other.toInt() }
    check(artworkHue(intArrayOf()) == null)
    for (color in listOf(0x0000ff00L, 0x7fff0040L, 0xff000000L, 0xffffffffL, 0xfff0f3f5L, 0xff787975L, 0xff000822L)) {
        check(artworkHue(sample(color)) == null)
    }
    for ((color, hue) in listOf(0xffff0000L to 0f, 0xff00ff00L to 120f, 0xff0000ffL to 240f,
        0xffff00ffL to 300f, 0xff00ffffL to 180f, 0xffffff00L to 60f)) {
        check(artworkHue(sample(color)) == hue)
        check(artworkHue(sample(color, size / 8)) == hue)
        check(artworkHue(sample(color, size / 64)) == null)
    }
    val seam = requireNotNull(artworkHue(sample(0xffff0030L, size / 2, 0xffff3000L)))
    check(seam < 12f || seam > 348f)
    val opposed = sample(0xffff0020L, size / 3, 0xff00fff0L)
    check(requireNotNull(artworkHue(opposed)) in 170f..190f)
    val random = Random(74)
    repeat(640) { n ->
        val pixels = IntArray(size) { random.nextInt() }
        val chosen = artworkHue(pixels)
        check(chosen == null || chosen in 0f..<360f)
        pixels.shuffle(random)
        check(chosen == artworkHue(pixels))
        val id = "artist - track $n"
        check(coverHue(coverHash(id)) in 0f..<360f)
    }
    check((1..240).map { coverHue(coverHash("File $it")) }.distinct().size > 150)
    println("Cover palette: transparent, monochrome, complementary, hue seam, tiny logo and 640 random artworks OK")
}
