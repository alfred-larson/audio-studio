package studio.audio

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal class SoundPreset(val name: String, val values: DoubleArray) {
    private fun json() = JSONObject().apply {
        put("name", name)
        put("params", JSONArray().also { a -> values.forEach { a.put(it) } })
    }

    /** Deliberately excludes track identity, playback position, trim and links. */
    fun export(): String {
        check(validParams(values))
        return json().put("format", FILE_FORMAT).put("version", 1).toString()
    }

    companion object {
        const val FILE_LIMIT = 32 * 1024
        const val NAME_LIMIT = 52
        private const val FILE_FORMAT = "studio.audio.preset"
        private val spaces = Regex("\\s+")
        private val hidden = Regex("[\\p{Cc}\\p{Cf}]")
        private val uniqueControls by lazy {
            with(Controls) {
                (listOf(speed, pitch, limiter, sweepFrom, sweepTo, sweepPeriod) +
                    main + reverb + bass + orbit + echo + stereo + color + filters + compressor + fades)
                    .associateBy { it.id }
            }
        }

        fun cleanName(input: String) = input.replace(spaces, " ").replace(hidden, "")
            .trim().take(NAME_LIMIT).trimEnd()

        fun validParams(values: DoubleArray): Boolean {
            if (values.size != Param.COUNT || !validPath(values) || !validOrbit(values)) return false
            return (0 until Param.PATH_ENABLED).all { id ->
                val v = values[id]
                val control = uniqueControls[id]
                v.isFinite() && when {
                    control != null -> v in control.min..control.max
                    id == Param.ALGORITHM -> v == 0.0 || v == 1.0 || v == 2.0
                    id == Param.DIRECTION -> v == 1.0 || v == -1.0
                    id in 48 until Param.EQ_END -> when ((id - 48) % 3) {
                        0 -> v in 20.0..22000.0
                        1 -> v in -18.0..18.0
                        else -> v in .1..12.0
                    }
                    else -> v == 0.0 || v == 1.0
                }
            }
        }

        private fun parse(name: String, array: JSONArray): SoundPreset {
            val label = cleanName(name)
            require(label.isNotBlank())
            val p = restoredParams(array.length()) { index ->
                val element = array.get(index)
                require(element is Number)
                element.toDouble()
            }
            require(validParams(p))
            return SoundPreset(label, p)
        }

        fun fromFile(text: String): SoundPreset {
            // Generated files are a flat object with a single array. Bound the
            // parser's recursion even for a hand-edited, deeply nested file.
            require(text.length <= FILE_LIMIT && text.count { it == '[' || it == '{' } <= NAME_LIMIT + 2)
            val root = JSONObject(text.removePrefix("\uFEFF"))
            require(root.opt("format") == FILE_FORMAT && root.opt("version") == 1)
            val name = root.opt("name")
            require(name is String && name.length <= NAME_LIMIT)
            return parse(name, root.getJSONArray("params"))
        }

        fun read(saved: String?, legacy: String?): List<SoundPreset> {
            if (saved == null) {
                return listOfNotNull(legacy?.let { runCatching { parse(localText("Мой пресет", "My preset", "Мій пресет"), JSONArray(it)) }.getOrNull() })
            }
            val array = runCatching { JSONArray(saved) }.getOrNull() ?: return emptyList()
            return buildList {
                val seen = hashSetOf<String>()
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val entry = runCatching { parse(item.getString("name"), item.getJSONArray("params")) }
                        .getOrNull() ?: continue
                    if (seen.add(entry.name.lowercase(Locale.ROOT))) add(entry)
                }
            }
        }

        fun save(items: List<SoundPreset>): String = JSONArray().apply {
            for (entry in items) put(entry.json())
        }.toString()
    }
}
