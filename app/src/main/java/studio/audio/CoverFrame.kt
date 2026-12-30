package studio.audio

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal data class CoverFrame(val left: Int, val top: Int, val size: Int)

/**
 * The 4:3 thumbnail of a widescreen video can contain a letterboxed 16:9 frame.
 * The record sleeve is a square in the middle of that frame. Do not trim based
 * on darkness alone. A local photograph or a dark square may be the original.
 */
internal fun coverFrame(width: Int, height: Int, youtube: Boolean = false, pixel: (Int, Int) -> Int): CoverFrame {
    require(width > 0 && height > 0)
    val natural = min(width, height)
    val ordinary = CoverFrame((width - natural) / 2, (height - natural) / 2, natural)
    if (width < 96 || abs(width * 3 - height * 4) > 3) return ordinary
    val square = (width * (9.0 / 16)).roundToInt()
    val top = (height - square) / 2
    val bottom = top + square
    val margin = (height / 120).coerceIn(2, 6)
    // Samples across the whole image distinguish a black matte from dark
    // corners. Leave room for JPEG ringing and the decoder's downsampling.
    fun lit(row: Int): Int {
        var count = 0
        for (i in 0 until 48) {
            val p = pixel(((2 * i + 1) * width) / 96, row)
            if ((p shr 16 and 255) + (p shr 8 and 255) + (p and 255) > 54) count++
        }
        return count
    }
    for (row in intArrayOf(top / 3, 2 * top / 3, top - margin - 1)) {
        if (lit(row) > 1 || lit(height - 1 - row) > 1) return ordinary
    }
    if (!youtube && lit(top + margin) < 3 && lit(bottom - 1 - margin) < 3) return ordinary
    return CoverFrame((width - square) / 2, top, square)
}
