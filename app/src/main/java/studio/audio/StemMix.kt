package studio.audio

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// Indices are also used by the renderer and saved projects. The service
// returns a different order, so all network results are resolved by name.
internal enum class Stem(val id: String, private val label: StudioLabel) {
    VOCALS("vocals", StudioLabel("Вокал", "Vocals", "Вокал")),
    DRUMS("drums", StudioLabel("Ударные", "Drums", "Ударні")),
    BASS("bass", StudioLabel("Бас", "Bass", "Бас")),
    OTHER("other", StudioLabel("Музыка", "Music", "Музика"));

    val title: String get() = label.text
}

internal val stemKey = Regex("[a-f0-9]{64}")

/** Model values and history are copy-on-write. No PCM, URI or server handle
 * belongs in a saved edit. A lane cut mutes its interval on the source clock. */
internal data class StemLane(
    val values: DoubleArray,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val from: Long = 0,
    val to: Long = 0,
    val inside: Boolean = false
) {
    fun same(other: StemLane): Boolean = muted == other.muted && solo == other.solo &&
        from == other.from && to == other.to && inside == other.inside && values.contentEquals(other.values)

    fun selection(frames: Long): TrimSelection = if (from == to && !inside) TrimSelection(frames)
        else TrimSelection(frames, from, to, inside)

    fun window(next: TrimSelection): StemLane =
        if (next.a == 0L && next.b == next.frames && !next.inside) copy(from = 0, to = 0, inside = false)
        else copy(from = next.a, to = next.b, inside = next.inside)
}

internal fun Int.changesSpeed() = this == Param.SPEED || this in Param.SWEEP until Param.PATH_END

private fun DoubleArray.followSpeed(clock: DoubleArray) {
    this[Param.SPEED] = clock[Param.SPEED]
    clock.copyInto(this, Param.SWEEP, Param.SWEEP, Param.PATH_END)
    if (this[Param.INDEPENDENT] < .5) this[Param.PITCH] = speedToPitch(this[Param.SPEED])
}

/** Exactly one clock. A lane preset may change its pitch, never the tempo
 * of neighbouring tracks. Only explicit speed edits move the shared clock. */
internal data class StemMix(
    val key: String,
    val lanes: List<StemLane>,
    val selected: Int = 0,
    val master: Double = 100.0
) {
    init {
        require(stemKey.matches(key) && lanes.size == Stem.entries.size && selected in lanes.indices)
        require(master in 0.0..300.0)
    }
    val focus: StemLane get() = lanes[selected]
    val track: Stem get() = Stem.entries[selected]
    val hasLevelEdits: Boolean get() = master != 100.0 || lanes.any { it.values[Param.VOLUME] != 100.0 }

    fun resetLevels(): StemMix {
        if (!hasLevelEdits) return this
        return copy(master = 100.0, lanes = lanes.map { lane ->
            if (lane.values[Param.VOLUME] == 100.0) lane
            else lane.copy(values = lane.values.copyOf().apply { this[Param.VOLUME] = 100.0 })
        })
    }

    val mask: Int get() {
        val solos = lanes.any { it.solo && !it.muted }
        return lanes.indices.fold(0) { mask, i ->
            val lane = lanes[i]
            if (!lane.muted && (!solos || lane.solo)) mask or (1 shl i) else mask
        }
    }

    fun same(other: StemMix?): Boolean = other != null && key == other.key &&
        master == other.master && lanes.indices.all { lanes[it].same(other.lanes[it]) }

    fun edit(index: Int, transform: (StemLane) -> StemLane): StemMix {
        val next = transform(lanes[index])
        if (lanes[index].same(next)) return this
        return copy(lanes = lanes.toMutableList().apply { set(index, next) })
    }

    fun effects(next: DoubleArray, speed: Boolean = false): StemMix {
        if (!speed) {
            val values = next.copyOf().apply { followSpeed(focus.values) }
            return edit(selected) { it.copy(values = values) }
        }
        return copy(lanes = lanes.map { lane ->
            lane.copy(values = lane.values.copyOf().apply { followSpeed(next) })
        })
    }

    fun clock(): DoubleArray = defaultParams().apply {
        followSpeed(focus.values)
        this[Param.VOLUME] = master
    }

    fun render(directory: File, only: Stem? = null): StemRender {
        val active = if (only == null) mask else 1 shl only.ordinal
        val all = DoubleArray(Param.COUNT * lanes.size)
        val bounds = LongArray(lanes.size * 3)
        var tail = 0L
        for ((index, lane) in lanes.withIndex()) {
            lane.values.copyInto(all, index * Param.COUNT)
            if ((active and (1 shl index)) != 0 && lane.values[Param.VOLUME] > 0.0)
                tail = maxOf(tail, effectTail(lane.values))
            bounds[index * 3] = lane.from
            bounds[index * 3 + 1] = lane.to
            bounds[index * 3 + 2] = if (lane.inside) 1 else 0
        }
        return StemRender(directory.absolutePath, all, bounds, active, tail)
    }

    fun json() = JSONObject().apply {
        put("model", "htdemucs")
        put("key", key)
        put("selected", track.id)
        put("master", master)
        Stem.entries.forEachIndexed { i, name ->
            val lane = lanes[i]
            put(name.id, JSONObject().apply {
                put("params", JSONArray().apply { lane.values.forEach { put(it) } })
                put("mute", lane.muted)
                put("solo", lane.solo)
                put("a", lane.from)
                put("b", lane.to)
                put("inside", lane.inside)
            })
        }
    }

    companion object {
        fun create(key: String, parameters: DoubleArray) = StemMix(key, List(Stem.entries.size) {
            StemLane(parameters.copyOf())
        })

        fun read(obj: JSONObject?, frames: Long): StemMix? {
            if (obj == null) return null
            require(obj.getString("model") == "htdemucs")
            val rows = Stem.entries.map { name ->
                val row = obj.getJSONObject(name.id)
                val values = row.getJSONArray("params").readDspParams()
                require(SoundPreset.validParams(values))
                val lane = StemLane(values, row.optBoolean("mute"), row.optBoolean("solo"),
                    row.getLong("a"), row.getLong("b"), row.optBoolean("inside"))
                require(lane.from in 0..lane.to && lane.to <= frames && !(lane.solo && lane.muted))
                lane.selection(frames)
                lane
            }
            val selected = Stem.entries.indexOfFirst { it.id == obj.optString("selected") }
            val clock = rows.first().values
            require(rows.all { row -> clock.indices.all { !it.changesSpeed() || row.values[it] == clock[it] } })
            return StemMix(obj.getString("key"), rows, selected, obj.getDouble("master"))
        }
    }
}

internal fun StemMix?.matches(other: StemMix?): Boolean = if (this == null) other == null else same(other)

/** Immutable, flat JNI snapshot for a single render or live update. */
class StemRender internal constructor(
    internal val folder: String,
    internal val effects: DoubleArray,
    internal val windows: LongArray,
    internal val audible: Int,
    internal val tail: Long
) {
    internal fun same(other: StemRender?): Boolean = other != null &&
        folder == other.folder && audible == other.audible && effects.contentEquals(other.effects) &&
        windows.contentEquals(other.windows)
}

// Sustained energy carries more information than an isolated peak when a
// whole song is condensed into one small row. Scale each lane independently.
internal fun stemEnvelope(wave: FloatArray): IntArray {
    val count = wave.size / 3
    val levels = FloatArray(minOf(count, 84))
    var maximum = .012f
    for (i in levels.indices) {
        val from = i * count / levels.size
        val to = (i + 1) * count / levels.size
        var sum = 0f
        var peak = 0f
        for (k in from until to) {
            val value = wave[k * 3 + 2]
            if (value.isFinite()) {
                sum += value
                peak = maxOf(peak, value)
            }
        }
        val level = .78f * sum / (to - from) + .22f * peak
        levels[i] = level
        maximum = maxOf(maximum, level)
    }
    return IntArray(levels.size) { (100 * levels[it] / maximum).toInt().coerceIn(0, 100) }
}
