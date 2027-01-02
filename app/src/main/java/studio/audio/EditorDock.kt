package studio.audio

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.UnplacedAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

internal const val DOCK_FADE_GAP = 8f
internal const val DOCK_BOTTOM_GAP = 8f

// Keep the main controls above the floating dock on short screens. Only group
// the standard rows so that the user's hidden or reordered controls stay put.
internal fun useWidePlayer(window: DpSize, parts: List<String>): Boolean =
    window.height < 510.dp && window.width >= 650.dp && parts.size >= 4 &&
        parts[0] == "track" && parts[1] == "wave" && parts[2] == "clock" && parts[3] == "transport"

internal data class DockSections(val left: List<String>, val playback: List<String>, val right: List<String>)

// Keep a hand-arranged strip intact if it interleaves other actions with playback.
internal fun dockSections(actions: List<String>): DockSections? {
    val play = actions.indexOf("play")
    if (play < 0) return null
    val buttons = setOf("previous", "play", "next")
    val first = actions.indexOfFirst { it in buttons }
    val last = actions.indexOfLast { it in buttons }
    val group = actions.subList(first, last + 1)
    if (group.any { it !in buttons } || group.size == actions.size) return null
    return DockSections(actions.take(first), group, actions.drop(last + 1))
}

internal val LocalEditorPlay = staticCompositionLocalOf<WatchPlay?> { null }

// Observe the button itself. Custom toolbars can scroll sideways and the
// player card can be reordered, collapsed to just the meters, or hidden.
internal data class WatchPlay(val visible: MutableState<Boolean>, val bottomInset: Float) : ModifierNodeElement<WatchPlayNode>() {
    override fun create() = WatchPlayNode(visible, bottomInset)
    override fun update(node: WatchPlayNode) {
        node.visible = visible
        node.bottomInset = bottomInset
    }
}

internal class WatchPlayNode(var visible: MutableState<Boolean>, var bottomInset: Float) :
    Modifier.Node(), GlobalPositionAwareModifierNode, UnplacedAwareModifierNode {
    override fun onUnplaced() { visible.value = false }
    override fun onDetach() = onUnplaced()
    override fun onReset() = onUnplaced()
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val bounds = coordinates.boundsInRoot()
        val threshold = if (visible.value) .43f else .65f
        val bottom = coordinates.findRootCoordinates().size.height - bottomInset
        visible.value = minOf(bounds.bottom, bottom) - bounds.top >= coordinates.size.height * threshold &&
            bounds.width >= coordinates.size.width * threshold
    }
}

@Composable
internal fun EditorDock(
    sections: DockSections, overlay: DockOverlay, mainVisible: State<Boolean>, drawButtons: @Composable (List<String>) -> Unit
) {
    val a = LocalAppearance.current
    val duration = a.duration(180)
    val density = LocalDensity.current
    val insets = WindowInsets.navigationBars
    val drop = insets.getBottom(density) + with(density) { DOCK_BOTTOM_GAP.dp.roundToPx() }
    // Reserve room only in the scroll range. Empty space between pieces
    // remains part of the editor, including the corners of the circles.
    Box(Modifier.fillMaxWidth().clipToBounds().windowInsetsPadding(insets)
        .padding(bottom = DOCK_BOTTOM_GAP.dp, start = 12.dp, end = 12.dp),
        contentAlignment = Alignment.Center) {
        // When there is enough room, put the two floating keys beside the
        // 720 dp editor, keeping the transport the same size while scrolling.
        val window = LocalWindowInfo.current.containerDpSize
        val spread = window.height < 510.dp && window.width >= 880.dp
        BoxWithConstraints(Modifier.widthIn(max = if (spread) 884.dp else 482.dp).fillMaxWidth()) {
            val diameter = if (a.iris) 52.dp else ((maxWidth - 166.dp) / 2f).coerceIn(54.dp, 64.dp)
            val span = (maxWidth - diameter * 2f - 16.dp).coerceAtLeast(0.dp)
            val fraction = if (a.iris) .48f else .55f
            val middle = ((if (spread) 482.dp else maxWidth) * fraction).coerceAtLeast(158.dp).coerceAtMost(span)
            @Composable
            fun Piece(actions: List<String>, index: Int) {
                if (actions.isEmpty()) return
                DisposableEffect(overlay, index) {
                    onDispose { overlay.parts[index].value = null }
                }
                val surface = Modifier.fillMaxSize().onGloballyPositioned {
                    overlay.parts[index].value = DockOutline(Rect(it.positionInRoot(), it.size.toSize()))
                }.clip(CircleShape).studioGlass(bar = true, dockRadius = diameter.value * .5f)
                Surface(surface, color = studioPanelColor, contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = CircleShape, border = studioPanelBorder) {
                    Box(contentAlignment = Alignment.Center) { drawButtons(actions) }
                }
            }
            Row(Modifier.fillMaxWidth().height(diameter), horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(diameter)) { Piece(sections.left, 0) }
                Box(Modifier.width(middle).fillMaxHeight()) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !mainVisible.value,
                        enter = slideInVertically(tween(duration)) { it + drop },
                        exit = slideOutVertically(tween(duration)) { it + drop }
                    ) { Piece(sections.playback, 1) }
                }
                Box(Modifier.size(diameter)) { Piece(sections.right, 2) }
            }
        }
    }
}
