package studio.audio

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal class EditorMessage(val text: String)

internal class EffectLibrary(private val app: Context, private val scope: CoroutineScope) {
    var items by mutableStateOf(emptyList<SoundPreset>())
        private set
    var ready by mutableStateOf(false)
        private set
    var notice by mutableStateOf<EditorMessage?>(null)
        private set
    var incoming by mutableStateOf<SoundPreset?>(null)
        private set
    private val writes = Channel<List<SoundPreset>>(Channel.CONFLATED)

    init {
        scope.launch {
            val preferences = app.getSharedPreferences("audio-studio", Context.MODE_PRIVATE)
            items = withContext(Dispatchers.IO) {
                SoundPreset.read(preferences.getString(KEY, null), preferences.getString("preset-v2", null))
            }
            ready = true
            for (list in writes) {
                val saved = withContext(Dispatchers.IO) {
                    preferences.edit().putString(KEY, SoundPreset.save(list)).commit()
                }
                if (!saved) message(appText(R.string.ui_couldnt_save_presets_check_available_storage))
            }
        }
    }

    fun message(text: String) { notice = EditorMessage(text) }

    fun dismiss(event: EditorMessage) {
        if (event === notice) notice = null
    }

    fun cancelImport() { incoming = null }

    fun duplicate(name: String): SoundPreset? {
        val label = SoundPreset.cleanName(name)
        return items.firstOrNull { it.name.equals(label, ignoreCase = true) }
    }

    fun save(name: String, parameters: DoubleArray, replacing: SoundPreset? = null): Boolean {
        val label = SoundPreset.cleanName(name)
        if (!ready || label.isEmpty() || !SoundPreset.validParams(parameters)) return false
        if (duplicate(label)?.let { it !== replacing } == true) return false
        val next = SoundPreset(label, parameters.copyOf())
        items = listOf(next) + items.filterNot { it === replacing }
        writes.trySend(items)
        message(appText(R.string.ui_saved, label))
        return true
    }

    fun delete(entry: SoundPreset) {
        items = items - entry
        writes.trySend(items)
        message(appText(R.string.ui_preset_deleted))
    }

    fun readFile(uri: Uri) {
        scope.launch {
            try {
                incoming = withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    StreamInput(app).read(uri, "preset.json") { _, input, bytes, _ ->
                        require(bytes <= SoundPreset.FILE_LIMIT)
                        SoundPreset.fromFile(input.readLimited(SoundPreset.FILE_LIMIT).toString(Charsets.UTF_8))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message(appText(R.string.ui_couldnt_read_this_preset_choose_a_json))
            }
        }
    }

    fun writeFile(uri: Uri, text: String) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SoundPreset.fromFile(text)
                    app.writeDocument(uri) { it.write(text.toByteArray()) }
                }
                message(appText(R.string.ui_preset_saved_to_file))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message(appText(R.string.ui_couldnt_save_the_preset_file))
            }
        }
    }

    private companion object {
        const val KEY = "sound-presets-v1"
    }
}
