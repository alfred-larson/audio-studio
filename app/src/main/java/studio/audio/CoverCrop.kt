package studio.audio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Existing files are corrected in memory. A new YouTube import writes
 * the square into the audio tags so other players get the same artwork.
 */
internal fun Bitmap.coverCrop(square: Boolean = false): Bitmap {
    if (config == Bitmap.Config.HARDWARE || width == height || (!square && width * 3 != height * 4)) return this
    val crop = coverFrame(width, height, square, ::getPixel)
    if (!square && crop.size == minOf(width, height)) return this
    return Bitmap.createBitmap(this, crop.left, crop.top, crop.size, crop.size)
}

internal fun prepareYoutubeCover(source: File): Boolean {
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(source.path, size)
    if (size.outMimeType != "image/jpeg" || size.outWidth !in 160..2048 ||
        size.outHeight !in 128..2048) return false
    val original = BitmapFactory.decodeFile(source.path) ?: return false
    try {
        val crop = original.coverCrop(square = true)
        if (crop === original) return true
        try {
            return source.outputStream().buffered().use { crop.compress(Bitmap.CompressFormat.JPEG, 96, it) }
        } finally {
            crop.recycle()
        }
    } finally {
        original.recycle()
    }
}
