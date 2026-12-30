package studio.audio

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import kotlinx.coroutines.*

/** A single-use handoff between the playlist and the normal load path.
 * Both callers own the slot on Main. On cancellation exactly one of them
 * owns the scratch files. The app never saves a speculative session. */
internal class NextTrackPreparation(
    private val app: Context,
    private val files: AudioFiles,
    private val offline: OfflineAudio
) {
    private val power = app.getSystemService(PowerManager::class.java)
    private data class Stamp(
        val device: Long, val inode: Long, val bytes: Long, val seconds: Long, val nanos: Long,
        val changeSeconds: Long, val changeNanos: Long
    )
    private class Ready(val track: LibraryTrack, val stamp: Stamp, val audio: AudioSource)
    private var ready: Ready? = null

    private suspend fun input(track: LibraryTrack): Uri? {
        if (Build.VERSION.SDK_INT < 27 || offline.busy(track) ||
            !NextTrackPolicy.eligible(track, offline.saved(track))) return null
        return if (track.remote) offline.local(track) else Uri.parse(track.uri)
    }

    private suspend fun inspect(input: Uri, preparing: Boolean): Stamp? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 27 || power.isPowerSaveMode ||
            (Build.VERSION.SDK_INT >= 29 && power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE)) {
            return@withContext null
        }
        // Re-opening at handoff also rechecks permission. A provider returning
        // a pipe, a range, or a zero-length stream gets the ordinary load path.
        app.contentResolver.openAssetFileDescriptor(input, "r")?.use { descriptor ->
            val stat = Os.fstat(descriptor.fileDescriptor)
            if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_size != descriptor.length ||
                descriptor.startOffset != 0L || stat.st_size !in 1..NextTrackPolicy.MAX_INPUT ||
                (preparing && !NextTrackPolicy.enoughSpace(stat.st_size, app.noBackupFilesDir.usableSpace))) null
            else Stamp(stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtim.tv_sec, stat.st_mtim.tv_nsec,
                stat.st_ctim.tv_sec, stat.st_ctim.tv_nsec)
        }
    }

    private suspend fun discard(audio: AudioSource) = withContext(Dispatchers.IO + NonCancellable) {
        audio.delete()
    }

    suspend fun prepare(track: LibraryTrack, offeredToPlayer: suspend (AudioSource) -> Unit) {
        try {
            val file = input(track) ?: return
            val before = inspect(file, preparing = true) ?: return
            val audio = files.decode(file, track.name, progressive = false,
                fromNetwork = true, preparing = true) {}
            var offered = false
            try {
                if (before != inspect(file, preparing = false)) return
                ready = Ready(track, before, audio)
                offered = true
                offeredToPlayer(audio)
                awaitCancellation()
            } finally {
                if (!offered || ready?.audio === audio) {
                    ready = null
                    discard(audio)
                }
            }
        } catch (_: Exception) {
            // A speculative failure must not interrupt playback or skip a track.
            currentCoroutineContext().ensureActive()
        }
    }

    /** Re-check source and permissions after waiting for the end of the track.
     * A manual Next may claim the same offer during either suspension. */
    suspend fun commit(track: LibraryTrack, audio: AudioSource, accept: () -> Boolean): Boolean {
        val item = ready?.takeIf { it.track == track && it.audio === audio } ?: return false
        val file = input(track) ?: return false
        val stamp = inspect(file, preparing = false)
        currentCoroutineContext().ensureActive()
        if (stamp != item.stamp || ready !== item || !accept()) return false
        ready = null
        return true
    }

    suspend fun take(track: LibraryTrack): AudioSource? {
        val item = ready?.takeIf { it.track == track } ?: return null
        ready = null
        var claimed = false
        try {
            val file = input(track) ?: return null
            if (item.stamp != inspect(file, preparing = false)) return null
            currentCoroutineContext().ensureActive()
            claimed = true
            return item.audio
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return null
        } finally {
            if (!claimed) discard(item.audio)
        }
    }
}
