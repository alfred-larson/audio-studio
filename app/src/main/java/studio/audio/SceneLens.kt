package studio.audio

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.UnplacedAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.node.requireLayoutCoordinates

// When a parent card is tilted, control coordinates have to be relative to
// the same (unprojected) pivot. The vertex shader can then move the entire
// group without another layout or another callback from the sensor.
internal class CardPivot {
    var rect = Rect.Zero
    var clip = Rect.Zero
}

internal data class InnerCard(val pivot: CardPivot) : ModifierNodeElement<InnerCardNode>() {
    override fun create() = InnerCardNode(pivot)
    override fun update(node: InnerCardNode) { node.pivot = pivot }
}

internal class InnerCardNode(var pivot: CardPivot) : Modifier.Node(), TraversableNode {
    override val traverseKey get() = InnerCardNode::class
}

internal data class ControlPosition(val origin: Offset, val clip: Rect, val pivot: Rect?)

private data class LensElement(val slot: SceneLens) : ModifierNodeElement<ControlNode>() {
    override fun create() = ControlNode(slot)
    override fun update(node: ControlNode) {
        if (node.slot !== slot) {
            node.slot.place(null)
            node.slot = slot
            if (node.isAttached && node.placed) node.onGloballyPositioned(node.requireLayoutCoordinates())
        }
    }
}

private class ControlNode(var slot: SceneLens) :
    Modifier.Node(), GlobalPositionAwareModifierNode, UnplacedAwareModifierNode {
    var placed = false
        private set
    override fun onUnplaced() {
        placed = false
        slot.place(null)
    }
    override fun onDetach() = onUnplaced()
    override fun onReset() = onUnplaced()
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        placed = true
        val inner = findNearestAncestor(InnerCardNode::class) as? InnerCardNode
        val pivot = inner?.pivot
        val position = if (inner != null && pivot != null && !pivot.rect.isEmpty) {
            val parent = inner.requireLayoutCoordinates()
            val topLeft = pivot.rect.topLeft
            val local = parent.localPositionOf(coordinates, Offset.Zero)
            val bounds = parent.localBoundingBoxOf(coordinates).translate(topLeft)
            ControlPosition(topLeft + local, bounds.intersect(pivot.clip), pivot.rect)
        } else {
            ControlPosition(coordinates.positionInRoot(), coordinates.boundsInRoot(), null)
        }
        val root = coordinates.findRootCoordinates().size
        slot.place(position.takeUnless { it.clip.isEmpty }, root.width, root.height)
    }
}

/** Placement changes on scroll. The local outline changes on press/drag.
 * Neither is invalidated by a new frame of the colour animation. */
internal class SceneLens(private val scene: GlassPanes, private val dp: Float) {
    private var position: ControlPosition? = null
    private var viewWidth = 0f
    private var viewHeight = 0f
    private var x = 0f
    private var y = 0f
    private var w = 0f
    private var h = 0f
    private var radius = 0f
    private var lift = 0f

    fun place(next: ControlPosition?, width: Int = 0, height: Int = 0) {
        if (position == next && viewWidth == width / dp && viewHeight == height / dp) return
        position = next
        viewWidth = width / dp
        viewHeight = height / dp
        publish()
    }

    fun shape(x: Float, y: Float, w: Float, h: Float, radius: Float, lift: Float) {
        if (this.x == x && this.y == y && this.w == w && this.h == h && this.radius == radius &&
            this.lift == lift) return
        this.x = x
        this.y = y
        this.w = w
        this.h = h
        this.radius = radius
        this.lift = lift
        publish()
    }

    private fun Rect.inDp() = Rect(left / dp, top / dp, right / dp, bottom / dp)

    private fun publish() {
        val at = position
        if (at == null || w <= 0f || h <= 0f) {
            scene.control(this, null)
            return
        }
        val center = at.origin + Offset(x, y)
        val rect = Rect(center.x - w * .5f, center.y - h * .5f, center.x + w * .5f, center.y + h * .5f)
        scene.control(this, GlassPane(rect.inDp(), at.clip.inDp(), radius / dp, lift, at.pivot?.inDp()), viewWidth, viewHeight)
    }
}

internal fun Modifier.sceneLens(lens: ControlLens) = lens.slot?.let { then(LensElement(it)) } ?: this
