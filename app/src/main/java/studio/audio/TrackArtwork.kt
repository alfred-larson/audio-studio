package studio.audio

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

import java.io.File

data class TrackArtwork(
    val bitmap: Bitmap? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val hue: Float? = null,
    val year: String? = null,
    val trackNumber: String? = null,
    val sampleRate: Int? = null,
    val sourceBits: Int? = null,
    val averageBitrate: Int? = null
)

object ArtworkReader {

    private inline fun <T> retrieve(block: (MediaMetadataRetriever) -> T): T? {
        val retriever = MediaMetadataRetriever()
        return try {
            block(retriever)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun read(file: File): TrackArtwork = withContext(Dispatchers.IO) {
        retrieve { retriever ->
            retriever.setDataSource(file.absolutePath)

            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            val year = releaseYear(file,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
            val track = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            val bytes = retriever.embeddedPicture
            val bitmap = bytes?.let { decodeScaled(it, 512) }

            val hue = hue(bitmap)
            TrackArtwork(bitmap = bitmap, title = title, artist = artist, album = album, hue = hue,
                year = year, trackNumber = track,
                sampleRate = if (Build.VERSION.SDK_INT >= 31) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()
                        ?.takeIf { it in 1..3_000_000 }
                } else null,
                sourceBits = if (Build.VERSION.SDK_INT >= 31) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()
                        ?.takeIf { it in 1..64 }
                } else null,
                averageBitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull()?.takeIf { it >= 1000 })
        } ?: TrackArtwork()
    }

    internal fun hue(bitmap: Bitmap?) = bitmap?.let { image ->
        runCatching {
            val width = minOf(image.width, 48)
            val height = minOf(image.height, 48)
            val swatch = Bitmap.createScaledBitmap(image, width, height, true)
            val pixels = IntArray(width * height)
            swatch.getPixels(pixels, 0, width, 0, 0, width, height)
            artworkHue(pixels)
        }.getOrNull()
    }

    // Called only on export, using the same immutable compressed original
    // after a fresh load, session restore or named project restore.
    internal fun exportCover(source: File, target: File): Boolean {
        val bytes = retrieve { reader ->
            reader.setDataSource(source.absolutePath)
            reader.embeddedPicture
        } ?: return false
        if (bytes.size !in 1..16 * 1024 * 1024) return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..8192 || bounds.outHeight !in 1..8192) return false
        if (bounds.outMimeType == "image/jpeg" || bounds.outMimeType == "image/png") {
            target.writeBytes(bytes)
            return true
        }
        val bitmap = decodeScaled(bytes, 1024) ?: return false
        return try {
            target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        } finally {
            bitmap.recycle()
        }
    }

    internal fun thumbnail(context: Context, uri: Uri): Bitmap? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT && uri.scheme != ContentResolver.SCHEME_FILE) return null
        val embedded = retrieve { retriever ->
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture?.let { decodeScaled(it, 192) }
        }
        if (embedded != null || Build.VERSION.SDK_INT < 29 || uri.scheme != ContentResolver.SCHEME_CONTENT) {
            return embedded
        }
        // Providers may supply album art separately from the audio stream.
        return try {
            context.contentResolver.loadThumbnail(uri, Size(192, 192), null).coverCrop()
        } catch (_: Exception) { null }
    }

    private fun decodeScaled(data: ByteArray, maximum: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }

        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)

        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1

        while (bounds.outWidth / sample > maximum || bounds.outHeight / sample > maximum) {
            sample *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val source = BitmapFactory.decodeByteArray(data, 0, data.size, options) ?: return null
        return source.coverCrop().also { if (it !== source) source.recycle() }
    }
}

internal class LibraryCovers(private val context: Context) {
    private class Entry(val bitmap: Bitmap?)
    private val workers = Dispatchers.IO.limitedParallelism(2)
    private val cache = object : LruCache<String, Entry>(8 * 1024 * 1024) {
        // Bound negative entries too, so albums without pictures are cheap to revisit.
        override fun sizeOf(key: String, value: Entry) = maxOf(8192, value.bitmap?.allocationByteCount ?: 0)
    }

    fun cached(uri: String): Bitmap? = cache.get(uri)?.bitmap

    // A remote item has no content provider thumbnail. Keep only a scaled
    // in-memory preview of embedded artwork already received during playback.
    suspend fun retain(uri: String, image: Bitmap) = withContext(workers) {
        val scale = minOf(1f, 192f / maxOf(image.width, image.height))
        val small = if (scale == 1f) image else Bitmap.createScaledBitmap(
            image, (image.width * scale).toInt().coerceAtLeast(1),
            (image.height * scale).toInt().coerceAtLeast(1), true
        )
        cache.put(uri, Entry(small))
        Unit
    }

    fun forget(uri: String) { cache.remove(uri) }

    suspend fun load(
        uri: String, read: suspend () -> Bitmap? = { ArtworkReader.thumbnail(context, Uri.parse(uri)) }
    ): Bitmap? {
        cache.get(uri)?.let { return it.bitmap }
        // A fast fling disposes most rows before they need any file I/O.
        delay(50)
        return withContext(workers) {
            cache.get(uri)?.let { return@withContext it.bitmap }
            val bitmap = read()
            cache.put(uri, Entry(bitmap))
            bitmap
        }
    }
}
