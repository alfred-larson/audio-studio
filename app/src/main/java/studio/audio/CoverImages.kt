package studio.audio

import android.content.Context
import android.graphics.*
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Import just the chosen image. The picker URI is never saved. Re-encoding
 * pixels applies orientation, removes EXIF and bounds the size in projects.
 */
internal class CoverImages(private val context: Context) {
    private val files = CoverFiles(File(context.noBackupFilesDir, "tag-covers"))

    fun clean(keep: Set<String>) = files.clean(keep)

    fun backup(key: String) = files.read(key) ?: error(appText(R.string.ui_couldnt_read_the_project_artwork))

    /** Accept only an actual, small JPEG, never a project-supplied filename. */
    fun restore(bytes: ByteArray): String {
        require(bytes.size in 4..COVER_JPEG_LIMIT)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outMimeType == "image/jpeg" && bounds.outWidth in 1..1290 && bounds.outHeight in 1..1290)
        val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error(appText(R.string.ui_project_artwork_is_damaged))
        image.recycle()
        return files.store(bytes)
    }

    fun write(key: String, destination: File) {
        val jpeg = files.read(key) ?: error(appText(R.string.ui_select_the_artwork_again))
        destination.writeBytes(jpeg)
    }

    suspend fun preview(key: String): Bitmap? = withContext(Dispatchers.IO) {
        val bytes = files.read(key) ?: return@withContext null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = 4 })
    }

    suspend fun importPhoto(uri: Uri): String = withContext(Dispatchers.IO) {
        require(uri.scheme == "content" && uri.authority?.startsWith("studio.audio") == false)
        val scratch = File.createTempFile("photo-", ".import", context.cacheDir)
        try {
            val stream = context.contentResolver.openInputStream(uri) ?: error(appText(R.string.ui_cant_access_this_photo))
            stream.use { input ->
                scratch.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        total += size
                        require(size > 0 && total <= 24 * 1024 * 1024) { appText(R.string.ui_choose_an_image_up_to_24_mb) }
                        output.write(buffer, 0, size)
                    }
                }
            }
            ensureActive()
            val jpeg = normalize(scratch)
            ensureActive()
            files.store(jpeg)
        } finally {
            scratch.delete()
        }
    }

    private fun normalize(photo: File): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photo.absolutePath, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        require(width in 1..24000 && height in 1..24000 && width.toLong() * height <= 120_000_000L)
        var sample = 1
        while (maxOf(width, height) / sample > 1280) sample *= 2
        val bitmap = BitmapFactory.decodeFile(photo.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: error(appText(R.string.ui_couldnt_open_this_photo))
        try {
            val orientation = runCatching {
                ExifInterface(photo.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
            }.getOrDefault(1)
            val transform = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
                }
            }
            val rect = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
            transform.mapRect(rect)
            transform.postTranslate(-rect.left, -rect.top)
            val canvas = Bitmap.createBitmap(rect.width().toInt(), rect.height().toInt(), Bitmap.Config.ARGB_8888)
            try {
                Canvas(canvas).apply {
                    drawColor(Color.rgb(27, 24, 33))
                    drawBitmap(bitmap, transform, Paint(Paint.FILTER_BITMAP_FLAG))
                }
                val result = ByteArrayOutputStream()
                check(canvas.compress(Bitmap.CompressFormat.JPEG, 92, result))
                return result.toByteArray()
            } finally {
                canvas.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }
}
