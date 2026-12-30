package studio.audio

import android.content.Context
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.IOException

// Owned by the player. A screen rotation or a detour into the editor does not
// cancel a translation. Replacing the audio, words or target language does.
internal class TranslationSession(context: Context, private val scope: CoroutineScope) {
    private val store = TranslationStore(context)
    private var job: Job? = null
    var language by mutableStateOf(store.language)
        private set
    var lines by mutableStateOf(emptyList<SourceLine>())
        private set
    var values by mutableStateOf(emptyMap<Int, String>())
        private set
    var visible by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf("")
        private set

    fun reset() {
        job?.cancel()
        lines = emptyList()
        values = emptyMap()
        busy = false
        visible = false
        ready = false
        error = ""
    }

    fun select(target: String) {
        if (target == language) return
        val current = lines
        reset()
        language = target
        store.language = target
        open(current)
    }

    fun open(next: List<SourceLine>) {
        if (next == lines) return
        reset()
        lines = next
        if (next.isEmpty()) return
        job = scope.launch {
            values = store.load(next, language)
            visible = values.isNotEmpty() && store.showCached
            ready = true
        }
    }

    fun toggle(active: Int) {
        if (!ready) return
        if (busy) {
            job?.cancel()
            busy = false
            visible = false
            return
        }
        if (values.size == lines.size) {
            visible = !visible
            store.showCached = visible
            return
        }
        busy = true
        visible = true
        error = ""
        job = scope.launch {
            try {
                val result = TranslationClient.translate(lines, language, active, values) { values = it }
                store.showCached = true
                store.save(lines, language, result)
            } catch (e: CancellationException) { throw e }
            catch (e: TranslationIssue) { error = e.explanation }
            catch (_: IOException) {
                error = if (values.size == lines.size) appText(R.string.ui_couldnt_save_the_translation)
                    else appText(R.string.ui_check_your_connection_or_try_again_later)
            } catch (_: Exception) { error = appText(R.string.ui_couldnt_read_the_translation_response) }
            finally { if (isActive) busy = false }
        }
    }
}
