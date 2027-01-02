package studio.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ripple
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/** The labels have different widths in each locale. Hit regions and the
 * moving glass use the same normalized boundaries as the weighted Row. */
internal class SegmentBounds(weights: List<Float>) {
    private val edges = FloatArray(weights.size + 1)
    init {
        val total = weights.sum()
        for (i in weights.indices) edges[i + 1] = edges[i] + weights[i] / total
        edges[weights.size] = 1f
    }
    fun center(i: Int) = (edges[i] + edges[i + 1]) * .5f
    fun width(i: Int) = edges[i + 1] - edges[i]
    fun index(x: Float): Int {
        for (i in 1 until edges.lastIndex) if (x < edges[i]) return i - 1
        return edges.lastIndex - 1
    }
    // Interpolate widths between measured centres. Crossing a label boundary
    // must not abruptly resize the glass under the finger.
    fun widthAt(position: Float): Float {
        if (position <= center(0)) return width(0)
        for (i in 1 until edges.lastIndex) {
            if (position <= center(i)) {
                val u = (position - center(i - 1)) / (center(i) - center(i - 1))
                return width(i - 1) + (width(i) - width(i - 1)) * (u * u * (3f - 2f * u))
            }
        }
        return width(edges.lastIndex - 1)
    }

    fun grip(x: Float, selected: Int): Float =
        if (selected >= 0 && index(x) == selected) x - center(selected) else 0f

    fun clamp(x: Float) = x.coerceIn(center(0), center(edges.lastIndex - 1))
}

@Composable
private fun Modifier.slidingLens(
    a: Appearance, bounds: SegmentBounds, center: State<Float>, follow: State<Float>,
    lift: State<Float>, tint: Color, strength: State<Float>
): Modifier {
    val lens = rememberControlLens()
    val trip = LocalTripPhase.current
    return sceneLens(lens).graphicsLayer().drawBehind {
        val x = bounds.clamp(center.value)
        val base = bounds.widthAt(x) * size.width
        val lean = (follow.value - x) * size.width
        val press = lift.value.coerceIn(0f, 1f)
        val stretch = minOf(abs(lean) * .24f, base * .12f, 11f * density)
        val w = min(size.width, base + stretch + 3f * press * density)
        val h = min(size.height, size.height - (2f - 2f * press) * density)
        val middle = (x * size.width + sign(lean) * stretch * .33f)
            .coerceIn(w * .5f, size.width - w * .5f)
        val radius = minOf(w * .5f, h * .5f, a.buttonRadius * density)
        val dye = trip?.let { tripColor(it.floatValue + x * .6f, a.dark) } ?: tint
        val glass = dye.copy(alpha = .21f + (a.actionTint - .21f) * strength.value)
        scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
            lens.draw(this, glass, middle, w, h, radius, maxOf(press, 1f - strength.value))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StudioSegments(
    weights: List<Float>, selected: Int, role: Role, height: Dp, onSelect: (Int) -> Unit,
    enabled: Boolean = true, longPressLabel: String? = null, longPress: (() -> Unit)? = null,
    descriptions: List<String>? = null,
    label: @Composable RowScope.(Int, Color) -> Unit
) {
    val a = LocalAppearance.current
    val scheme = MaterialTheme.colorScheme
    val activeInk = if (LocalTripPhase.current != null) a.tripInk else scheme.onPrimary
    val bounds = remember(weights) { SegmentBounds(weights) }
    val drag = remember(bounds, a.liquidGlass, a.expressive, enabled) { LensDrag() }
    val position = drag.position
    val active = position?.let(bounds::index) ?: selected
    val move = if ((a.liquidGlass || a.expressive) && enabled) {
        Modifier.lensDrag(drag, grip = { bounds.grip(it, selected) }) { onSelect(bounds.index(it)) }
    } else Modifier
    val underlay: Modifier
    val strength: State<Float>?
    if (a.liquidGlass && active >= 0) {
        val target = bounds.clamp(position ?: bounds.center(active))
        val center = controlSpring(target, stiffness = 1750f, follow = position != null)
        val follow = controlSpring(target, stiffness = 960f)
        val lift = controlSpring(if (drag.pressed) 1f else 0f, stiffness = 1950f)
        val width = bounds.width(active)
        // The entire label keeps one ink colour. A clear moving lens lets
        // every intermediate word remain legible until it settles.
        strength = remember(target, width) {
            derivedStateOf {
                val gap = maxOf(abs(target - center.value), abs(target - follow.value))
                1f - maxOf(lift.value, 3.8f * gap / width).coerceIn(0f, 1f)
            }
        }
        underlay = Modifier.slidingLens(a, bounds, center, follow, lift, scheme.primary, strength)
    } else {
        strength = null
        underlay = Modifier
    }
    Row(Modifier.fillMaxWidth().then(move).then(underlay)) {
        for (i in weights.indices) {
            val selectedItem = i == selected
            val fill = if (!a.liquidGlass && selectedItem) scheme.primary else Color.Transparent
            val source = remember { MutableInteractionSource() }
            val action = if (longPress == null) {
                Modifier.selectable(selectedItem, source, if (a.liquidGlass) null else ripple(),
                    enabled, role) { onSelect(i) }
            } else {
                Modifier.semantics {
                    this.selected = selectedItem
                    if (descriptions != null) contentDescription = descriptions[i]
                }.combinedClickable(interactionSource = source, indication = ripple(),
                    enabled = enabled, role = role, hapticFeedbackEnabled = false,
                    onLongClickLabel = longPressLabel, onLongClick = longPress, onClick = { onSelect(i) })
            }
            if (a.expressive) {
                val pressed by source.collectIsPressedAsState()
                MaterialSegment(i, weights.size, weights[i], i == active, pressed || position != null && i == active,
                    action, height, label)
                continue
            }
            Row(
                Modifier.weight(weights[i]).clip(MaterialTheme.shapes.medium).background(fill).then(action)
                    .heightIn(min = height).padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
            ) {
                val ink = when {
                    i != active -> scheme.onSurface
                    strength == null -> activeInk
                    else -> lerp(scheme.onSurface, activeInk,
                        ((strength.value - .30f) * 3f).coerceIn(0f, 1f))
                }
                label(i, ink)
            }
        }
    }
}
