package studio.audio

import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants

/** Recheck the file behind a content URI after user interaction. Never
 * delete by title, a filesystem path, or a ContentResolver selection. */
internal data class DeviceTrackFile(
    val uri: Uri,
    val name: String,
    val folder: String,
    val stamp: TrackFileStamp,
    val identities: Set<TrackFileId>,
    val writableDocument: Boolean,
    val media: Uri?
) {
    val needsPicker get() = !writableDocument && (media == null || Build.VERSION.SDK_INT < 29)
    fun sameFile(other: DeviceTrackFile) = name == other.name && stamp == other.stamp
}

/** All calls run on Dispatchers.IO. Only read an individual descriptor and
 * its metadata. The player decodes a different, private working file. */
internal class DeviceTrackFiles(private val context: Context) {
    private val resolver = context.contentResolver

    private fun stamp(uri: Uri): TrackFileStamp {
        return checkNotNull(resolver.openFileDescriptor(uri, "r")).use { file ->
            val stat = Os.fstat(file.fileDescriptor)
            check(OsConstants.S_ISREG(stat.st_mode) && stat.st_ino != 0L)
            if (Build.VERSION.SDK_INT >= 27)
                TrackFileStamp(stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtim.tv_sec, stat.st_mtim.tv_nsec)
            else @Suppress("DEPRECATION")
                TrackFileStamp(stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime, 0)
        }
    }

    private fun writable(uri: Uri) = context.checkUriPermission(
        uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    ) == PackageManager.PERMISSION_GRANTED

    private fun mediaRow(uri: Uri, original: TrackFileStamp): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        return runCatching {
            val equivalent = MediaStore.getMediaUri(context, uri) ?: return null
            check(equivalent.authority == MediaStore.AUTHORITY)
            val id = ContentUris.parseId(equivalent)
            val volume = equivalent.pathSegments.first()
            val row = ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume), id)
            // Some document providers give a generic /file/ URI. Only
            // accept its audio row if it really opens the same file.
            row.takeIf { TrackFileId.read(it.toString())?.media == true && stamp(it) == original }
        }.getOrNull()
    }

    fun inspect(uri: Uri): DeviceTrackFile {
        val key = checkNotNull(TrackFileId.read(uri.toString()))
        check(key.media || DocumentsContract.isDocumentUri(context, uri))
        val projection = buildList {
            add(OpenableColumns.DISPLAY_NAME)
            add(Document.COLUMN_MIME_TYPE)
            if (key.media) {
                add(MediaStore.Audio.Media._ID)
                if (Build.VERSION.SDK_INT >= 29) add(MediaStore.Audio.Media.RELATIVE_PATH)
            } else {
                add(Document.COLUMN_DOCUMENT_ID)
                add(Document.COLUMN_FLAGS)
            }
        }
        return checkNotNull(resolver.query(uri, projection.toTypedArray(), null, null, null)).use { rows ->
            check(rows.count == 1 && rows.moveToFirst())
            val name = checkNotNull(rows.getString(0))
            check(matchesLocalAudio(name, rows.getString(1).orEmpty()))
            if (key.media) check(rows.getLong(2) == ContentUris.parseId(uri))
            else check(rows.getString(2) == key.id && DocumentsContract.getDocumentId(uri) == key.id)
            val folder = when {
                key.media && Build.VERSION.SDK_INT >= 29 -> rows.getString(3).orEmpty().trim('/')
                key.provider == "com.android.externalstorage.documents" ->
                    key.id.substringAfter(':').substringBeforeLast('/', "")
                key.provider == "com.android.providers.downloads.documents" ->
                    if (key.id.startsWith("raw:")) key.id.removePrefix("raw:").substringBeforeLast('/', appText(R.string.ui_downloads))
                    else appText(R.string.ui_downloads)
                else -> ""
            }
            val direct = !key.media && rows.getInt(3) and Document.FLAG_SUPPORTS_DELETE != 0 && writable(uri)
            val original = stamp(uri)
            val media = if (key.media) uri else mediaRow(uri, original)
            val identities = mutableSetOf(key)
            if (media != null) {
                TrackFileId.read(media.toString())?.let(identities::add)
                if (Build.VERSION.SDK_INT >= 29) {
                    // DeviceBrowser uses the aggregate external collection.
                    val shared = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        ContentUris.parseId(media))
                    if (shared != media && runCatching { stamp(shared) == original }.getOrDefault(false))
                        TrackFileId.read(shared.toString())?.let(identities::add)
                }
                runCatching { MediaStore.getDocumentUri(context, media) }.getOrNull()?.let { document ->
                    TrackFileId.read(document.toString())?.let(identities::add)
                }
            }
            DeviceTrackFile(uri, name, folder, original, identities, direct, media)
        }
    }

    /** Returns null only on a completed deletion. A sender on Android 10
     * requests write permission. On Android 11+ Android deletes the row. */
    fun delete(file: DeviceTrackFile, retry: Boolean = false): IntentSender? {
        val checked = inspect(file.uri)
        check(file.sameFile(checked) && checked.folder == file.folder)
        if (file.writableDocument) {
            check(checked.writableDocument && DocumentsContract.deleteDocument(resolver, checked.uri))
            return null
        }
        val row = checkNotNull(file.media)
        check(row == checked.media)
        if (Build.VERSION.SDK_INT >= 30) return MediaStore.createDeleteRequest(resolver, listOf(row)).intentSender
        if (Build.VERSION.SDK_INT < 29) error("A writable document is required")
        try {
            check(resolver.delete(row, null, null) == 1)
            return null
        } catch (failure: SecurityException) {
            if (!retry && failure is RecoverableSecurityException) return failure.userAction.actionIntent.intentSender
            throw failure
        }
    }

    fun approved(file: DeviceTrackFile) {
        if (Build.VERSION.SDK_INT == 29) {
            check(delete(file, retry = true) == null)
        } else {
            // createDeleteRequest already performed the deletion. Do not
            // issue a second delete, even if the storage row is reused.
            val row = checkNotNull(file.media)
            val present = runCatching { stamp(row) == file.stamp }.getOrDefault(false)
            check(!present)
        }
    }
}
