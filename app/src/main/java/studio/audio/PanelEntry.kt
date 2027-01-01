package studio.audio

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.*
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.UnplacedAwareModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.*

enum class PanelDirection(private val caption: StudioLabel) {
    SCROLL(StudioLabel("Сверху/снизу", "Top/bottom", "Згори/знизу")),
    ALTERNATE(StudioLabel("Поочерёдно", "Alternate", "Почергово")),
    LEFT(StudioLabel("Слева", "From left", "Зліва")),
    RIGHT(StudioLabel("Справа", "From right", "Справа"));

    val title get() = caption.text

    internal fun axis(index: Int, backwards: Boolean): IntOffset = when (this) {
        LEFT -> IntOffset(-1, 0)
        RIGHT -> IntOffset(1, 0)
        ALTERNATE -> IntOffset(if (index % 2 == 0) -1 else 1, 0)
        SCROLL -> IntOffset(0, if (backwards) -1 else 1)
    }
}

enum class PanelCurve(private val caption: StudioLabel) : Easing {
    SOFT(StudioLabel("Плавно", "Smooth", "Плавно")),
    LINEAR(StudioLabel("Линейно", "Linear", "Лінійно")),
    EASE_OUT(StudioLabel("Замедление", "Ease out", "Уповільнення")),
    BACK(StudioLabel("Перелёт", "Overshoot", "Переліт")),
    SPRING(StudioLabel("Пружина", "Spring", "Пружина")),
    BOUNCE(StudioLabel("Отскок", "Bounce", "Відскок"));

    val title get() = caption.text

    override fun transform(fraction: Float): Float {
        if (fraction <= 0f) return 0f
        if (fraction >= 1f) return 1f
        val t = fraction
        val rest = 1f - t
        return when (this) {
            SOFT -> t * t * (3f - 2f * t)
            LINEAR -> t
            EASE_OUT -> 1f - rest * rest * rest
            BACK -> 1f + rest * rest * (1.45f - 2.45f * rest)
            SPRING -> 1f - rest * rest * exp(-3.5f * t) * (cos(12f * t) + .46f * sin(12f * t))
            BOUNCE -> when {
                t < .55f -> (t / .55f).let { it * it }
                t < .85f -> 1f - .17f * sin((t - .55f) * PI.toFloat() / .30f)
                else -> 1f - .04f * sin((t - .85f) * PI.toFloat() / .15f)
            }
        }
    }
}

@Immutable
data class PanelEntry(
    val enabled: Boolean = false,
    val direction: PanelDirection = PanelDirection.SCROLL,
    val curve: PanelCurve = PanelCurve.EASE_OUT,
    val durationMs: Int = 320,
    val travel: Int = 40,
    val staggerMs: Int = 35
)

// On the first frame after a reversal, lastScrolledBackward can still refer
// to the preceding drag. The actual incoming edge already has the right sign.
internal fun entersFromTop(top: Int, bottom: Int, start: Int, end: Int, backwards: Boolean): Boolean =
    when {
        top <= start && bottom < end -> true
        bottom >= end && top > start -> false
        else -> backwards
    }

// The list already moves the card in from the screen edge. Add a little
// extra travel relative to the spacing, regardless of the card's height.
internal fun verticalEntryDistance(spacing: Int) = spacing.coerceAtLeast(0) * 2.5f

// A fast fling can move a new row well into view before the timer expires.
// Ease the displacement away near the edge instead of leaving empty slots.
internal fun remainingEntryMotion(depth: Float, viewport: Float): Float {
    if (viewport <= 0f) return 0f
    val p = (depth * 3f / viewport).coerceIn(0f, 1f)
    return (1f - p) * (1f - p) * (1f + 2f * p)
}

// Only group cards entering together. A long fling must never build up a
// queue of delayed animations or leave the next screen waiting for a card.
internal class EntrySequence {
    private var lastStart = 0L
    private var previous = -1
    private var reverse = false

    fun delay(index: Int, backwards: Boolean, now: Long, gap: Int): Int {
        val adjacent = previous >= 0 && reverse == backwards && abs(index - previous) == 1
        val wait = if (adjacent) (lastStart + gap - now).coerceIn(0L, gap * 2L) else 0L
        previous = index
        lastStart = now + wait
        reverse = backwards
        return wait.toInt()
    }
}

/** Limit entry motion to the three card lists. Controls, transport and
 * music rows inside a card move with their parent, never independently. */
@Composable
internal fun PanelColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues,
    verticalArrangement: Arrangement.Vertical,
    content: LazyListScope.() -> Unit
) {
    val a = LocalAppearance.current
    val sequence = remember(state) { EntrySequence() }
    val dock = LocalEditorPlay.current?.bottomInset ?: 0f
    val entry = a.panelEntry.takeIf { it.enabled && a.animations && !LocalVisualMode.current.simple }
    val tracking = if (a.particles && a.particleStyle == ParticleStyle.SNOW && a.animations) {
        val scene = LocalGlassPanes.current
        val dp = LocalDensity.current.density
        modifier.nestedScroll(remember(scene, dp) {
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    scene.scrollDp += consumed.y / dp
                    return Offset.Zero
                }
            }
        })
    } else modifier
    // These are short, heterogeneous screens. Retain the last few cards on
    // direction changes and let Compose prepare the next ones between frames.
    val cache = remember { LazyLayoutCacheWindow(aheadFraction = 1.5f, behindFraction = 1.5f) }
    LazyColumn(tracking, state = state, cacheWindow = cache, contentPadding = contentPadding,
        verticalArrangement = verticalArrangement) {
        content(PanelItems(this, state, sequence, entry, dock))
    }
}

private class PanelItems(
    private val source: LazyListScope,
    private val state: LazyListState,
    private val sequence: EntrySequence,
    private val entry: PanelEntry?,
    private val dock: Float
) : LazyListScope by source {
    private var count = 0

    @Composable
    private fun RowContent(index: Int, body: @Composable () -> Unit) {
        val movement = if (entry == null) Modifier else EntryElement(state, sequence, entry, index, dock)
        Column(movement) { body() }
    }

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        val index = count++
        source.item(key, contentType) { this@PanelItems.RowContent(index) { content() } }
    }

    override fun items(count: Int, key: ((Int) -> Any)?, contentType: (Int) -> Any?,
        itemContent: @Composable LazyItemScope.(Int) -> Unit) {
        val first = this.count
        this.count += count
        source.items(count, key, contentType) { i -> this@PanelItems.RowContent(first + i) { itemContent(i) } }
    }
}

private data class EntryElement(
    val state: LazyListState, val sequence: EntrySequence, val entry: PanelEntry, val index: Int,
    val dock: Float
) : ModifierNodeElement<EntryNode>() {
    override fun create() = EntryNode(this)
    override fun update(node: EntryNode) {
        node.stop()
        node.options = this
    }
}

// Use placement to move the actual card, hit area and glass bounds together.
// Arm when a row leaves the viewport, never on a slider recomposition.
private class EntryNode(var options: EntryElement) :
    Modifier.Node(), LayoutModifierNode, LayoutAwareModifierNode, UnplacedAwareModifierNode {
    private var pending = true
    private var motion: Job? = null
    private var origin = Offset.Zero
    private var amount by mutableFloatStateOf(0f)

    override fun onPlaced(coordinates: LayoutCoordinates) {
        if (!pending) return
        pending = false
        val (list, sequence, entry, index, dock) = options
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val backwards = Snapshot.withoutReadObservation {
            if (!list.isScrollInProgress) return@withoutReadObservation null
            val viewport = list.layoutInfo
            val row = viewport.visibleItemsInfo.firstOrNull { it.index == index }
                ?: return@withoutReadObservation null
            val fromTop = entersFromTop(row.offset, row.offset + row.size, viewport.viewportStartOffset,
                viewport.viewportEndOffset, list.lastScrolledBackward)
            val axis = entry.direction.axis(index, fromTop)
            origin = Offset(axis.x * coordinates.size.width.toFloat(),
                axis.y * verticalEntryDistance(viewport.mainAxisItemSpacing))
            fromTop
        } ?: return
        amount = 1f
        motion = coroutineScope.launch {
            // The editor continues behind the transparent dock. Don't spend
            // the entire entrance animation under its buttons on a slow drag.
            if (!backwards && dock > 0f) {
                snapshotFlow {
                    val viewport = list.layoutInfo
                    val top = viewport.visibleItemsInfo.firstOrNull { it.index == index }?.offset
                    top == null || top <= viewport.viewportEndOffset - dock * .66f ||
                        !list.isScrollInProgress || list.lastScrolledBackward
                }.first { it }
            }
            val wait = sequence.delay(index, backwards, SystemClock.uptimeMillis(), entry.staggerMs)
            var remaining = 1f
            animate(1f, 0f, animationSpec = tween(entry.durationMs, wait, entry.curve)) { value, _ ->
                val viewport = list.layoutInfo
                val row = viewport.visibleItemsInfo.firstOrNull { it.index == index }
                if (row == null) {
                    remaining = 0f
                } else {
                    val depth = if (backwards) (row.offset + row.size - viewport.viewportStartOffset).toFloat()
                        else viewport.viewportEndOffset - dock * .66f - row.offset
                    // Reversing mid-slide must never pull a visible row back out.
                    remaining = minOf(remaining, remainingEntryMotion(depth, viewport.viewportSize.height - dock))
                }
                amount = value * remaining
            }
            amount = 0f
        }
    }

    fun stop() {
        motion?.cancel()
        motion = null
        amount = 0f
    }

    override fun onUnplaced() { stop(); pending = true }
    override fun onReset() = onUnplaced()
    override fun onDetach() = onUnplaced()

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val child = measurable.measure(constraints)
        return layout(child.width, child.height) {
            val t = amount * options.entry.travel * .01f
            // Keep the row's layout origin stable when it re-enters the cache.
            // Applying travel as a layer transform keeps hit and glass bounds
            // in the same coordinate space as the visible child.
            if (t == 0f) child.place(0, 0) else child.placeWithLayer(0, 0) {
                translationX = origin.x * t
                translationY = origin.y * t
            }
        }
    }
}
