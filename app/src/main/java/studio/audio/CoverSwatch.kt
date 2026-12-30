package studio.audio

import kotlin.math.abs
import kotlin.math.roundToInt

internal fun coverHash(seed: String): Int {
    var value = seed.hashCode()
    value = (value xor (value ushr 16)) * 0x45d9f3b
    return (value xor (value ushr 16)) * 0x45d9f3b
}

internal fun coverHue(hash: Int) = (hash.ushr(1) % 360).toFloat()

/** Pick a prominent, well-represented hue. A simple mean would turn artwork
 * with complementary colors into grey. Ignore letterboxing and small logos.
 * The bitmap reader supplies no more than 48 × 48 pixels, only once per file. */
internal fun artworkHue(pixels: IntArray): Float? {
    val bins = 36
    val weights = IntArray(bins)
    val population = IntArray(bins)
    var visible = 0
    var colors = 0
    for (argb in pixels) {
        if (argb ushr 24 < 128) continue
        visible++
        val red = argb ushr 16 and 255
        val green = argb ushr 8 and 255
        val blue = argb and 255
        val hi = maxOf(red, green, blue)
        val lo = minOf(red, green, blue)
        val chroma = hi - lo
        if (hi < 40 || lo > 222 || chroma < 24) continue
        val hue = when (hi) {
            red -> (green - blue).toFloat() / chroma
            green -> 2f + (blue - red).toFloat() / chroma
            else -> 4f + (red - green).toFloat() / chroma
        }
        val slot = ((hue * 6f).roundToInt() + bins) % bins
        val weight = 24 + chroma.coerceAtMost(144)
        weights[slot] += weight
        population[slot]++
        colors++
    }
    if (colors < 4 || colors * 20 < visible) return null
    var best = -1
    var bestScore = 0
    for (i in 0 until bins) {
        val left = (i + bins - 1) % bins
        val right = (i + 1) % bins
        val score = weights[i] * 2 + weights[left] + weights[right]
        if (score > bestScore) {
            bestScore = score
            best = i
        }
    }
    if (best < 0) return null
    var count = 0
    var total = 0L
    var shift = 0L
    for (offset in -2..2) {
        val index = (best + offset + bins) % bins
        count += population[index]
        val weight = weights[index].toLong() * (3 - abs(offset))
        shift += offset * weight
        total += weight
    }
    if (count * 25 < visible) return null
    return ((best + shift.toFloat() / total) * 10f + 360f) % 360f
}
