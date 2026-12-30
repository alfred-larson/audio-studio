package studio.audio

import android.content.Context

import org.json.JSONObject

import java.io.File

internal class SessionStore(context: Context) {

    private val preferences = context.getSharedPreferences(
        "audio-studio-session",
        Context.MODE_PRIVATE
    )

    private val directory = File(context.noBackupFilesDir, "audio-work")

    fun save(session: SavedSession) {
        preferences.edit().putString("project", encodeSession(session).toString()).apply()
    }

    fun read(): SavedSession? {
        return runCatching {
            val text = preferences.getString("project", null) ?: return null
            val json = JSONObject(text)
            val original = File(directory, json.getString("original")).canonicalFile
            val pcm = File(directory, json.getString("pcm")).canonicalFile

            require(original.parentFile == directory.canonicalFile)
            require(pcm.parentFile == directory.canonicalFile)
            require(original.isFile && pcm.isFile && pcm.length() > 0L && pcm.length() % 8L == 0L)

            val frames = pcm.length() / 8L
            decodeSession(json, frames).copy(original = original.name, pcm = pcm.name)
        }.getOrNull()
    }

    fun restoreAudio(saved: SavedSession): AudioSource {
        val original = File(directory, saved.original)
        val pcm = File(directory, saved.pcm)

        val handle = NativeAudio.open(pcm.absolutePath)

        val wave = try {
            NativeAudio.waveform(handle, 4096)
        } finally {
            NativeAudio.close(handle)
        }

        return AudioSource(
            name = saved.name,
            original = original,
            pcm = pcm,
            frames = pcm.length() / 8L,
            waveform = wave
        )
    }

    fun protectedFiles(): Set<String> {
        val saved = read() ?: return emptySet()
        return setOf(saved.original, saved.pcm)
    }

    fun clear() {
        preferences.edit().remove("project").apply()
    }
}
