package studio.audio

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Test
import kotlin.random.Random

class GlassLayoutTest {
    @Test fun shortLandscapePlayerKeepsTransportClearOfDock() {
        val parts = StudioLayout.default.player()
        val wide = DpSize(936.dp, 416.dp)
        check(useWidePlayer(wide, parts))
        check(!useWidePlayer(DpSize(416.dp, 936.dp), parts))
        check(!useWidePlayer(DpSize(936.dp, 680.dp), parts))
        check(!useWidePlayer(DpSize(580.dp, 360.dp), parts))
        check(!useWidePlayer(wide, parts - "wave"))
        check(!useWidePlayer(wide, parts.take(3)))
        check(!useWidePlayer(wide, listOf("track", "transport", "wave", "clock", "meter")))
        check(useWidePlayer(wide, parts - "meter"))
    }

    @Test fun speedRailAcceleratesContinuously() {
        val samples = List(101) { speedFlow(it * .01f) }
        check(samples.zipWithNext().all { (a, b) -> b > a && b - a < .06f })
        check(samples.last() > samples.first() * 6f)
        check(speedFlow(-1f) == samples.first() && speedFlow(1.5f) == samples.last())
    }

    @Test fun onlyPaintTheVisibleDockPieces() {
        val offset = androidx.compose.ui.geometry.Offset(0f, 60f)
        val circle = DockOutline(Rect(12f, 740f, 76f, 804f)).local(offset)
        check(circle.left == 12f && circle.right == 76f && circle.top == 680f)
        check(circle.topLeftCornerRadius.x == 32f && circle.bottomRightCornerRadius.x == 32f)
        val middle = DockOutline(Rect(105f, 805f, 295f, 869f)).local(offset)
        check(middle.top == 745f && middle.bottom == 809f)
        check(middle.topLeftCornerRadius.x == 32f && middle.bottomRightCornerRadius.x == 32f)
    }

    @Test fun splitOnlyThePlaybackGroup() {
        val standard = StudioLayout.default.visible(LayoutZone.DOCK)
        val dock = checkNotNull(dockSections(standard))
        check(dock.left == listOf("library") && dock.right == listOf("open"))
        check(dock.playback == listOf("previous", "play", "next"))
        check(dockSections(standard - "play") == null)
        check(dockSections(listOf("previous", "like", "play", "next")) == null)
        check(dockSections(listOf("play")) == null)
        val random = Random(21)
        repeat(1_000) {
            val user = LayoutZone.DOCK.labels.keys.shuffled(random).take(random.nextInt(13))
            val parts = dockSections(user) ?: return@repeat
            check(parts.left + parts.playback + parts.right == user)
            check(parts.playback.all { it in dock.playback } && "play" in parts.playback)
        }
    }

    @Test fun labelsWithDifferentWidths() {
        val row = SegmentBounds(listOf(130f, 60f, 70f, 140f))
        check(row.index(-.5f) == 0 && row.index(.30f) == 0)
        check(row.index(.33f) == 1 && row.index(.51f) == 2)
        check(row.index(.67f) == 3 && row.index(1.1f) == 3)
        for (i in 0..3) {
            for (offset in listOf(-.49f, 0f, .49f)) {
                check(row.index(row.center(i) + row.width(i) * offset) == i)
            }
        }
    }

    @Test fun capsuleDoesNotResizeInStepsOrJumpWhenGrippedOffCentre() {
        val row = SegmentBounds(listOf(130f, 60f, 70f, 140f))
        val widths = (0..1000).map { row.widthAt(it / 1000f) }
        check(widths.zipWithNext().all { (a, b) -> kotlin.math.abs(a - b) < .002f })
        for (i in 0..3) {
            val x = row.center(i) + row.width(i) * .44f
            check(kotlin.math.abs(x - row.grip(x, i) - row.center(i)) < .00001f)
            check(kotlin.math.abs(row.widthAt(row.center(i)) - row.width(i)) < .00001f)
        }
        check(row.clamp(-.3f) == row.center(0) && row.clamp(1.2f) == row.center(3))
    }

    @Test fun lensesSitOverTheirParentAndKeepItsTiltPivot() {
        val scene = GlassPanes()
        val card = Rect(10f, 60f, 370f, 660f)
        scene.update(1, card, 380f, 800f)
        val button = Rect(24f, 212f, 80f, 254f)
        val lens = GlassPane(button, card, 21f, .55f, card)
        scene.control(2, lens, 380f, 800f)
        val packed = scene.publish()
        check(packed[4] == 52f && packed[8] == 190f)
        check(packed.slice(20..21) == listOf(21f, .55f))
        check(packed[24] == 190f && packed[25] == 360f && packed[26] > 1f)
        for (i in 3..103) scene.control(i, lens, 380f, 800f)
        val full = scene.publish()
        check(full.size == GLASS_HEADER + MAX_PANES * FLOATS_PER_PANE)
        check(full[GLASS_HEADER + 4 * (MAX_PANES - 1)] == 190f)
    }

    @Test fun libraryCornersStayBelowCameraAndControlsStayOverTheSheet() {
        val scene = GlassPanes()
        val sheet = Rect(0f, 62f, 400f, 536f)
        val query = Rect(16f, 154f, 384f, 210f)
        scene.sheet("library", sheet, 400f, 810f, 32f)
        scene.control("search", GlassPane(query, query, 24f, 0f), 400f, 810f)
        val layout = scene.publish()
        check(layout.slice(0..3) == listOf(400f, 810f, 0f, 0f))
        check(layout.slice(4..7) == listOf(200f, 182f, 184f, 28f))
        check(layout[9] - layout[11] == sheet.top)
        check(layout[9] + layout[11] == sheet.bottom + 32f)
        check(layout.slice(16..19) == listOf(0f, 62f, 400f, 536f))
        check(layout.slice(22..23) == listOf(32f, -1f))
        scene.sheet("library", sheet.translate(0f, 780f), 400f, 810f, 32f)
        check(scene.publish().size == GLASS_HEADER + FLOATS_PER_PANE)
        scene.control("search", null)
        check(scene.publish().size == GLASS_HEADER)
    }

    @Test fun stableLensGeometryAfterLayoutAndRemoval() {
        val glass = GlassPanes()
        val card = Rect(10f, 50f, 390f, 350f)
        val dock = Rect(12f, 704f, 76f, 768f)
        glass.update(1, card, 400f, 800f, 71f, 360f)
        glass.update(2, dock, 400f, 800f, 704f, 768f, 32f)
        val packed = glass.publish()
        check(packed.size == GLASS_HEADER + 2 * FLOATS_PER_PANE)
        check(packed.slice(12..19) == listOf(0f, 704f, 400f, 768f, 0f, 71f, 400f, 360f))
        check(packed[20] == 32f && packed[22] == -1f)
        check(packed[2] == 712f && packed[3] == 776f)
        glass.update(2, dock, 400f, 800f, 704f, 768f, 32f)
        check(packed === glass.publish())
        glass.update(2, null)
        check(glass.publish().slice(8..12) == listOf(0f, 71f, 400f, 360f, -1f))
        glass.update(1, null)
        check(glass.publish().size == GLASS_HEADER)
    }
}
