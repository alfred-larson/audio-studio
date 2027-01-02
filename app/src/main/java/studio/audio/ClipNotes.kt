package studio.audio

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor

internal data class CuePoint(val frame: Long, val label: String, val color: Int)

/** Markers are attached to a sample of the original recording. The same
 * transform converts source to display frames and display to source frames. */
internal fun cuePosition(frame: Long, start: Long, end: Long, reverse: Boolean): Long =
    if (reverse && frame >= start && frame < end) start + (end - 1 - frame) else frame

internal class CueList private constructor(val entries: List<CuePoint>) {
    companion object {
        const val LIMIT = 256
        const val COLORS = 6
        const val NAME_LIMIT = 48
        val EMPTY = CueList(emptyList())
        private val whitespace = Regex("\\s+")
        private val hidden = Regex("[\\p{Cc}\\p{Cf}]")
        fun title(raw: String) = raw.replace(whitespace, " ").replace(hidden, "").trim()
            .take(NAME_LIMIT).trimEnd { it.isWhitespace() || it.isHighSurrogate() }

        fun read(array: JSONArray?, frames: Long): CueList {
            if (array == null || frames <= 0L) return EMPTY
            val used = hashSetOf<Long>()
            val marks = buildList {
                for (i in 0 until array.length()) {
                    if (size >= LIMIT) break
                    val item = array.optJSONObject(i) ?: continue
                    val frame = item.optLong("frame", -1)
                    if (frame !in 0 until frames || !used.add(frame)) continue
                    val name = title(item.optString("label")).ifBlank { localText("Метка ", "Marker ", "Мітка ") + (size + 1) }
                    val color = item.optInt("color", 0).coerceIn(0, COLORS - 1)
                    add(CuePoint(frame, name, color))
                }
            }
            return if (marks.isEmpty()) EMPTY else CueList(marks.sortedBy(CuePoint::frame))
        }
    }

    fun json() = JSONArray().apply {
        for (mark in entries) put(JSONObject().put("frame", mark.frame)
            .put("label", mark.label).put("color", mark.color))
    }

    fun at(frame: Long): CuePoint? = entries.getOrNull(entries.binarySearchBy(frame) { it.frame })

    /** Keep saved markers on the original timeline. Only a rendered copy
     * skips markers in the gap and moves the remaining ones up to the join. */
    fun retained(cutAt: Long, cutFrames: Long): CueList {
        if (cutFrames == 0L || entries.isEmpty()) return this
        return CueList(entries.mapNotNull { mark ->
            when {
                mark.frame < cutAt -> mark
                mark.frame >= cutAt + cutFrames -> mark.copy(frame = mark.frame - cutFrames)
                else -> null
            }
        })
    }

    fun add(frame: Long, frames: Long): CueList {
        if (entries.size >= LIMIT || frame !in 0 until frames) return this
        val slot = entries.binarySearchBy(frame) { it.frame }
        if (slot >= 0) return this
        val existing = entries.mapTo(hashSetOf()) { it.label }
        var n = entries.size + 1
        while ((when (StudioLanguage.current) { StudioLanguage.EN -> "Marker ${n}"; StudioLanguage.UK -> "Мітка ${n}"; StudioLanguage.RU -> "Метка ${n}" }) in existing) n++
        val mark = CuePoint(frame, (when (StudioLanguage.current) { StudioLanguage.EN -> "Marker ${n}"; StudioLanguage.UK -> "Мітка ${n}"; StudioLanguage.RU -> "Метка ${n}" }), (n - 1) % COLORS)
        return CueList(entries.toMutableList().apply { add(-slot - 1, mark) })
    }

    fun change(frame: Long, raw: String, color: Int): CueList {
        val label = title(raw)
        if (label.isBlank() || color !in 0 until COLORS || at(frame) == null) return this
        return CueList(entries.map { if (it.frame == frame) it.copy(label = label, color = color) else it })
    }

    fun remove(frame: Long): CueList = if (at(frame) == null) this else CueList(entries.filterNot { it.frame == frame })

    fun slice(frame: Long, frames: Long): Pair<Long, Long>? {
        val index = entries.binarySearchBy(frame) { it.frame }
        if (index < 0 || frames < 1L || frame !in 0 until frames) return null
        val end = minOf(frames, entries.getOrNull(index + 1)?.frame ?: frames)
        return if (end - frame >= minOf(240L, frames)) frame to end else null
    }

    fun nearest(target: Long, radius: Long, start: Long, end: Long): Long? {
        if (target !in start until end || entries.isEmpty()) return null
        val i = entries.binarySearchBy(target) { it.frame }
        if (i >= 0) return target
        val before = entries.getOrNull(-i - 2)?.frame?.takeIf { it >= start }
        val after = entries.getOrNull(-i - 1)?.frame?.takeIf { it < end }
        val best = when {
            before == null -> after
            after == null || target - before <= after - target -> before
            else -> after
        }
        return best?.takeIf { abs(it - target) <= radius }
    }
}

/** A/B alternatives survive a restart, undo stacks only live during the
 * editing session. A damaged optional take must never discard the active one. */
internal class ClipNotes(
    val cues: CueList = CueList.EMPTY,
    val alternate: EditPoint? = null,
    val second: Boolean = false
) {
    fun json(): JSONObject? {
        if (cues.entries.isEmpty() && alternate == null) return null
        return JSONObject().apply {
            if (cues.entries.isNotEmpty()) put("cues", cues.json())
            alternate?.let { take ->
                put("second", second)
                put("alternate", JSONObject().apply {
                    put("start", take.start)
                    take.end?.let { put("end", it) }
                    if (take.removeInside) put("remove_inside", true)
                    take.stems?.let { put("stems", it.json()) }
                    put("bypass", take.bypass)
                    put("tail", take.keepTail)
                    put("values", JSONArray().also { a -> take.values.forEach { a.put(it) } })
                })
            }
        }
    }

    companion object {
        fun read(root: JSONObject?, frames: Long): ClipNotes {
            if (root == null || frames <= 0L) return ClipNotes()
            val cues = CueList.read(root.optJSONArray("cues"), frames)
            val alternate = runCatching {
                val obj = root.getJSONObject("alternate")
                val array = obj.getJSONArray("values")
                val params = restoredParams(array.length(), array::getDouble)
                require(SoundPreset.validParams(params))
                val a = obj.getLong("start")
                val b = if (obj.has("end")) obj.getLong("end") else null
                val inside = obj.optBoolean("remove_inside")
                TrimSelection(frames, a, b ?: frames, inside)
                EditPoint(params, a, b, obj.optBoolean("bypass", false), obj.optBoolean("tail", true), inside,
                    StemMix.read(obj.optJSONObject("stems"), frames))
            }.getOrNull()
            return ClipNotes(cues, alternate, alternate != null && root.optBoolean("second", false))
        }
    }
}

/** A scrolling zoom view uses the cached pair of neighbouring windows.
 * Only crossing a whole window requires rebuilding the paths. */
internal fun waveCacheStart(viewStart: Float, span: Float): Float = floor(viewStart / span) * span
