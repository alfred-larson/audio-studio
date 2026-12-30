package studio.audio

import org.json.JSONArray
import org.json.JSONObject

fun main() {
    val all = presets.map { SoundPreset(it.key, it.value) }
    val raw = SoundPreset.save(all)
    val read = SoundPreset.read(raw, null)
    check(read.size == all.size)
    for ((i, original) in all.withIndex()) {
        val decoded = SoundPreset.fromFile(original.export())
        check(read[i].values.contentEquals(original.values))
        check(decoded.name == original.name && decoded.values.contentEquals(original.values))
        check("uri" !in original.export() && "pcm" !in original.export() && "track" !in original.export())
    }
    val legacy = JSONArray().apply { defaultParams().take(78).forEach { put(it) } }.toString()
    check(SoundPreset.read(null, legacy).single().values.contentEquals(defaultParams()))
    val orbit = presets.getValue("8D Space")
    check(Param.ORBIT_MODE == 105 && Param.COUNT == 108)
    check(orbit[Param.ORBIT_MODE] == OrbitMode.CIRCLE.ordinal.toDouble())
    for (length in listOf(78, 82, 87, 105)) {
        val old = JSONArray().apply { orbit.take(length).forEach { put(it) } }
        val migrated = SoundPreset.read(null, old.toString()).single().values
        check(migrated.take(length) == orbit.take(length))
        check(migrated[Param.ORBIT_MODE] == OrbitMode.CLASSIC.ordinal.toDouble())
    }
    for (mode in OrbitMode.entries) {
        val motion = orbit.copyOf().apply {
            this[Param.ORBIT_MODE] = mode.ordinal.toDouble()
            this[Param.ORBIT_ARC] = 360.0
            this[Param.ORBIT_HOLD] = 1.25
            this[Param.PATH_COUNT] = 16.0
            this[Param.PATH_END - 1] = .66
        }
        val copy = SoundPreset.fromFile(SoundPreset(mode.title, motion).export())
        check(copy.values.contentEquals(motion))
    }
    for ((id, invalid) in listOf(
        Param.ORBIT_MODE to -.5, Param.ORBIT_MODE to 1.5, Param.ORBIT_MODE to 4.0,
        Param.ORBIT_ARC to 14.99, Param.ORBIT_ARC to 360.1,
        Param.ORBIT_HOLD to -.01, Param.ORBIT_HOLD to 5.01
    )) {
        val p = orbit.copyOf().apply { this[id] = invalid }
        check(!SoundPreset.validParams(p))
        check(runCatching { restoredParams(p.size) { p[it] } }.isFailure)
    }
    check(SoundPreset.read("[]", legacy).isEmpty())
    check(SoundPreset.read("[{},null,0]", legacy).isEmpty())
    check(SoundPreset.cleanName("  Новое  \n имя\u202e   ") == "Новое имя")
    for (i in 0 until Param.COUNT) {
        val params = defaultParams()
        params[i] = Double.NaN
        check(!SoundPreset.validParams(params))
        params[i] = 9000000.0
        check(!SoundPreset.validParams(params))
    }
    val valid = all.first().export()
    for (invalid in listOf(
        "{}","{".repeat(22000),"[".repeat(31000),valid + " ".repeat(33000),valid.replace("studio.audio.preset","not-mine"),
        JSONObject(valid).put("name","").toString(),JSONObject(valid).put("version", 2).toString(),
        JSONObject(valid).apply { getJSONArray("params").put(Param.VOLUME, 300.1) }.toString(),
        JSONObject(valid).apply { getJSONArray("params").put(Param.EQ, "1") }.toString(),
        JSONObject(valid).apply { getJSONArray("params").put(Param.frequency(8), -3) }.toString()
    )) check(runCatching { SoundPreset.fromFile(invalid) }.isFailure)
    println("Sound presets OK: all built-ins, legacy 8D migration, orbit modes, DSP bounds and malformed preset files")
}
