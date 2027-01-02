package studio.audio.stems

import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import studio.audio.Stem
import studio.audio.stemKey
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.abs

internal class MissingStems : IOException("Incomplete stem pack")
internal class StemSpaceLow : IOException("Storage")
internal class StemTooLong : IOException("Upload size")
internal class ExpiredJob : IOException("No active separation")

/** Immutable packs are shared by the last session, projects and A/B takes.
 * A public Space can expire a result at any time. Nothing here needs it again. */
internal class StemPacks(val root: File) {
    private val packs = File(root, "packs")
    private val jobs = File(root, "pending")
    private val pcm = File(root, "decoded")

    fun wav(key: String): File {
        require(stemKey.matches(key))
        return File(packs, key)
    }

    fun decoded(key: String): File {
        require(stemKey.matches(key))
        return File(pcm, key)
    }

    fun pending(source: String): File {
        require(stemKey.matches(source))
        return File(jobs, source)
    }

    fun pendingJob(source: String, now: Long = System.currentTimeMillis()): JSONObject? {
        val file = File(pending(source), "event.json")
        if (!file.isFile || now - file.lastModified() !in 0..JOB_TTL) return null
        return runCatching { JSONObject(file.readText()).takeIf { it.has("event") } }.getOrNull()
    }

    fun temporary(decoded: Boolean = false): File {
        val parent = if (decoded) pcm else packs
        return File(parent, ".tmp-" + UUID.randomUUID()).also { check(it.mkdirs()) }
    }

    fun find(source: String): String? = packs.listFiles()?.asSequence()
        ?.filter { stemKey.matches(it.name) && it.isDirectory && origin(it) == source }
        ?.maxByOrNull { it.lastModified() }?.name

    private fun origin(dir: File): String? =
        File(dir, "source.sha256").takeIf { it.length() == 64L }?.readText()

    /** Lookups from projects are always bound to this exact original and all
     * four checksums. No imported manifest can bind an unrelated local file. */
    fun verify(key: String, source: String, frames: Long): File {
        val dir = wav(key)
        if (origin(dir) != source || keyFor(dir, source, frames) != key) throw MissingStems()
        dir.setLastModified(System.currentTimeMillis())
        return dir
    }

    fun keyFor(dir: File, source: String, frames: Long): String {
        require(stemKey.matches(source))
        val lengths = Stem.entries.map { dir.track(it).wavFrames() }
        if (lengths.distinct().size != 1 || abs(lengths[0] * 160L - frames * 147L) > 4410L * 160L)
            throw BadResult("Misaligned tracks")
        val manifest = buildString {
            append("htdemucs-1\n").append(source).append('\n')
            Stem.entries.forEach { append(it.id).append(' ').append(dir.track(it).sha256()).append('\n') }
        }
        return manifest.encodeUtf8().sha256().hex()
    }

    @Synchronized
    fun publish(dir: File, source: String, frames: Long, expected: String? = null): String {
        val key = keyFor(dir, source, frames)
        if (expected != null && key != expected) throw MissingStems()
        val target = wav(key)
        if (target.exists()) {
            if (runCatching { verify(key, source, frames) }.isSuccess) {
                dir.deleteRecursively()
                return key
            }
            // Replacing a corrupt pack must not invalidate a live mapped reader.
            val old = File(packs, ".bad-" + UUID.randomUUID())
            target.publish(old)
            old.deleteRecursively()
        }
        File(dir, "source.sha256").writeAtomic(source)
        check(packs.isDirectory || packs.mkdirs() || packs.isDirectory)
        dir.publish(target)
        return key
    }

    /** Keep a compact cache of unused downloads. Never age out a saved take.
     * Called while idle. Only the current editor needs decoded PCM files. */
    @Synchronized
    fun tidy(keep: Set<String>, active: Set<String>, now: Long = System.currentTimeMillis()) {
        val day = 86_400_000L
        fun abandoned(dir: File) = dir.name.startsWith(".") && now - dir.lastModified() > day
        pcm.listFiles()?.forEach {
            if (abandoned(it) || (stemKey.matches(it.name) && it.name !in active)) it.deleteRecursively()
        }
        jobs.listFiles()?.forEach { if (now - it.lastModified() > JOB_TTL) it.deleteRecursively() }
        var spare = 768L * 1024 * 1024
        packs.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { dir ->
            if (abandoned(dir)) dir.deleteRecursively()
            if (stemKey.matches(dir.name) && dir.name !in keep && dir.name !in active) {
                spare -= Stem.entries.sumOf { dir.track(it).length() }
                if (spare < 0L || now - dir.lastModified() > 7 * day) dir.deleteRecursively()
            }
        }
    }
}

internal const val JOB_TTL = 60L * 60_000
internal fun File.track(stem: Stem) = File(this, "${stem.id}.wav")
internal fun File.channel(stem: Stem) = File(this, "${stem.ordinal}.f32")
