package studio.audio

import kotlin.random.Random

fun main() {
    val defaults = StudioLayout.default
    check(StudioLayout.decode(null) == defaults)
    check(StudioLayout.decode("obsolete;a=5;TOP=missing;EDITOR=;HOME") == defaults)
    check(defaults.player() == listOf("track", "wave", "clock", "transport", "meter"))
    check(defaults.visible(LayoutZone.DOCK) == listOf("library", "previous", "play", "next", "open"))
    check(defaults.visible(LayoutZone.TRANSPORT) == listOf("start", "rewind", "play", "forward", "repeat"))
    check("crop" !in defaults.editor(false))
    val restored = StudioLayout.decode("EDITOR=eq-header,-crop,echo,echo,removed,player;PLAYER=-wave,wave")
    check(restored.editor(true).take(3) == listOf("eq-header", "echo", "player"))
    check("crop" !in restored.editor(true) && "wave" !in restored.player())
    check(restored[LayoutZone.PLAYER].size == LayoutZone.PLAYER.labels.size)
    check(restored.editor(true).editorIndex("player", true) == 14)
    check(restored.editor(true).editorIndex("player", false) == 2)
    check(restored.editor(true).editorIndex("crop", true) == -1)
    check(restored.toggle(LayoutZone.EDITOR, "eq-header").editor(true).editorIndex("player", true) == 1)

    fun StudioLayout.none(zone: LayoutZone) = visible(zone).fold(this) { current, id -> current.toggle(zone, id) }
    check("pages" !in defaults.none(LayoutZone.PAGES).listening())
    check("transport" !in defaults.none(LayoutZone.ROOM_BUTTONS).listening())
    check(defaults.listening() == listOf("monitor", "pages", "seek", "transport"))
    check(defaults.visible(LayoutZone.ROOM_BUTTONS) == listOf("library", "previous", "play", "next", "repeat"))
    val empty = defaults.none(LayoutZone.PLAYER).none(LayoutZone.EFFECTS)
    check("main" !in empty.editor(false) && "player" !in empty.editor(true))
    check("transport" !in defaults.none(LayoutZone.TRANSPORT).player())
    check(empty.none(LayoutZone.EDITOR).editor(true).isEmpty())
    check(restored.move(LayoutZone.PLAYER, "removed", -1) == restored)
    val random = Random(624)
    var layout = restored
    repeat(10_000) {
        val zone = LayoutZone.entries.random(random)
        val before = layout[zone]
        val id = before.random(random).id
        if (random.nextBoolean()) {
            val to = random.nextInt(-2, before.size + 2)
            layout = layout.move(zone, id, to)
            check(layout[zone][to.coerceIn(before.indices)].id == id)
            check(layout[zone].filterNot { it.id == id } == before.filterNot { it.id == id })
        } else {
            val modified = layout.toggle(zone, id)
            check(modified.toggle(zone, id) == layout)
            layout = modified
        }
        check(layout[zone].map { it.id }.toSet() == zone.labels.keys)
        check(layout[zone].size == zone.labels.size)
        if (it % 10 == 0) check(StudioLayout.decode(layout.encode()) == layout)
        val visible = layout.editor(random.nextBoolean())
        val expanded = visible.flatMap { name ->
            if (name == "eq-header") listOf(name, "options") + (0 until 10).map(Int::toString) + "reset" else listOf(name)
        }
        for (key in LayoutZone.EDITOR.labels.keys) check(visible.editorIndex(key, true) == expanded.indexOf(key))
    }
    for (zone in LayoutZone.entries) layout = layout.reset(zone)
    check(layout == defaults)
    println("StudioLayoutTest passed")
}
