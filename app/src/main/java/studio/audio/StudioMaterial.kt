package studio.audio

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val Appearance.expressive get() = palette.look.expressive && !liquidGlass

internal fun studioMotion(expressive: Boolean, enabled: Boolean, speed: Int): MotionScheme {
    if (!expressive) return MotionScheme.standard()
    val base = MotionScheme.expressive()
    if (enabled && speed == 100) return base
    // Scale the spring period without changing the amount of overshoot.
    val ratio = speed.coerceAtLeast(1) * .01f
    return object : MotionScheme {
        private fun <T> FiniteAnimationSpec<T>.scaled(): FiniteAnimationSpec<T> = when {
            !enabled -> snap()
            this is SpringSpec<T> -> spring(dampingRatio, stiffness * ratio * ratio, visibilityThreshold)
            else -> this
        }
        override fun <T> defaultSpatialSpec() = base.defaultSpatialSpec<T>().scaled()
        override fun <T> fastSpatialSpec() = base.fastSpatialSpec<T>().scaled()
        override fun <T> slowSpatialSpec() = base.slowSpatialSpec<T>().scaled()
        override fun <T> defaultEffectsSpec() = base.defaultEffectsSpec<T>().scaled()
        override fun <T> fastEffectsSpec() = base.fastEffectsSpec<T>().scaled()
        override fun <T> slowEffectsSpec() = base.slowEffectsSpec<T>().scaled()
    }
}

// Keep the outer ends round and the joins short. The selected button
// rounds both ends, while a press briefly flattens the exposed corners.
@Composable
private fun groupShape(first: Boolean, last: Boolean, active: Float, pressed: Float): RoundedCornerShape {
    val radius = LocalAppearance.current.buttonRadius.toFloat()
    val outer = (radius * (1f - .65f * pressed)).dp
    val inner = minOf(radius, 6f + (radius - 6f) * active + 3f * pressed).dp
    val leading = if (first) outer else inner
    val trailing = if (last) outer else inner
    return RoundedCornerShape(leading, trailing, trailing, leading)
}

@Composable
internal fun RowScope.MaterialSegment(
    index: Int, count: Int, weight: Float, selected: Boolean, pressed: Boolean,
    modifier: Modifier, height: Dp, label: @Composable RowScope.(Int, Color) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val strength = controlSpring(if (selected) 1f else 0f, 690f).value.coerceIn(0f, 1f)
    val press = controlSpring(if (pressed) 1f else 0f, 890f).value.coerceIn(0f, 1f)
    val shape = groupShape(index == 0, index == count - 1, strength, press)
    val fill = lerp(colors.primaryContainer, colors.primary, strength)
    val ink = if ((fill.luminance() > .179f) == (colors.primary.luminance() > .179f))
        colors.onPrimary else colors.onPrimaryContainer
    val appearance = LocalAppearance.current
    val trip = LocalTripPhase.current.takeIf { selected }
    val inset = if (appearance.iris && height >= 42.dp) 4.dp else 1.dp
    Row(Modifier.weight(weight).padding(horizontal = 1.dp, vertical = inset).clip(shape).background(fill)
        .tripFill(trip, appearance.dark, shape, index * .19f, strength).then(modifier)
        .heightIn(min = height - inset * 2).padding(horizontal = 1.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) { label(index, if (trip != null && strength > .55f) appearance.tripInk else ink) }
}

@Composable
internal fun ExpansionIndicator(open: Boolean) {
    val a = LocalAppearance.current
    val colors = MaterialTheme.colorScheme
    val label = if (open) appText(R.string.ui_collapse) else appText(R.string.ui_expand)
    if (!a.expressive) {
        StudioIcon(if (open) Glyph.Remove else Glyph.Add, label, Modifier.size(20.dp), colors.secondary)
        return
    }
    val progress by controlSpring(if (open) 1f else 0f, 630f)
    val amount = progress.coerceIn(0f, 1f)
    val shape = RoundedCornerShape((minOf(a.buttonRadius, 16) * (1f - .5f * amount)).dp)
    val fill = lerp(colors.primaryContainer, colors.primary, amount)
    Box(Modifier.size(if (a.iris) 28.dp else 32.dp).background(fill, shape), contentAlignment = Alignment.Center) {
        StudioIcon(Glyph.ExpandMore, label, Modifier.size(22.dp).rotate(180f * progress),
            if (fill.luminance() > .179f) Color.Black else Color.White)
    }
}

internal val transportKeys = setOf("start", "rewind", "forward", "repeat", "previous", "next")

enum class ButtonJoin { START, MIDDLE, END }

@Composable
internal fun TransportKey(
    items: List<String>, index: Int, width: Dp?, enabled: Boolean, onClick: () -> Unit,
    active: Boolean = false, content: @Composable () -> Unit
) {
    if (width == null) {
        StudioToolButton(onClick, enabled = enabled, active = active, content = content)
        return
    }
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val press = controlSpring(if (down) 1f else 0f, 790f).value.coerceIn(0f, 1f)
    val selected = controlSpring(if (active) 1f else 0f, 690f).value.coerceIn(0f, 1f)
    val shape = groupShape(items.getOrNull(index - 1) !in transportKeys,
        items.getOrNull(index + 1) !in transportKeys, selected, press)
    val colors = MaterialTheme.colorScheme
    FilledTonalIconButton(
        onClick, Modifier.size(width, if (LocalAppearance.current.iris) 40.dp else 48.dp),
        enabled = enabled, shape = shape, interactionSource = source,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = if (active) colors.primary else colors.primaryContainer,
            contentColor = if (active) colors.onPrimary else colors.onPrimaryContainer),
        content = content
    )
}

// Morph the silhouette, leaving both the icon and the touch target in place.
@Composable
internal fun studioPressShape(
    source: MutableInteractionSource, playing: Boolean = false, join: ButtonJoin? = null
): RoundedCornerShape {
    val a = LocalAppearance.current
    if (!a.expressive) return studioButtonShape
    val down by source.collectIsPressedAsState()
    if (join != null) {
        val press by controlSpring(if (down) 1f else 0f, 840f)
        return groupShape(join == ButtonJoin.START, join == ButtonJoin.END, 0f, press.coerceIn(0f, 1f))
    }
    val scale by controlSpring(when {
        down -> .33f
        playing -> .55f
        else -> 1f
    }, stiffness = 840f)
    return RoundedCornerShape((a.buttonRadius * scale).coerceIn(0f, a.buttonRadius.toFloat()).dp)
}

@Composable
internal fun StudioChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, leadingIcon: (@Composable () -> Unit)? = null
) {
    val a = LocalAppearance.current
    if (a.liquidGlass) {
        LiquidAction(onClick, modifier, enabled, PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            selected = selected) {
            if (leadingIcon != null) {
                leadingIcon()
                Spacer(Modifier.width(6.dp))
            }
            label()
        }
    } else if (a.expressive) {
        val source = remember { MutableInteractionSource() }
        val scheme = MaterialTheme.colorScheme
        val outline = a.buttonStyle == ButtonStyle.OUTLINE
        FilterChip(selected, onClick, label, modifier, enabled,
            shape = studioPressShape(source, playing = selected), interactionSource = source,
            leadingIcon = leadingIcon,
            border = if (outline) FilterChipDefaults.filterChipBorder(enabled, selected) else null,
            colors = FilterChipDefaults.filterChipColors(
                containerColor = if (outline) Color.Transparent else scheme.surfaceContainerHigh,
                labelColor = scheme.onSurface, iconColor = scheme.onSurfaceVariant,
                selectedContainerColor = scheme.primary, selectedLabelColor = scheme.onPrimary,
                selectedLeadingIconColor = scheme.onPrimary
            ))
    } else {
        val source = remember { MutableInteractionSource() }
        FilterChip(selected, onClick, label, modifier, enabled,
            shape = studioPressShape(source), leadingIcon = leadingIcon, interactionSource = source)
    }
}

// Keep labels, marquee, long presses and secondary actions in the original
// row. Only the container joins its neighbours in the expressive theme.
@Composable
internal fun Modifier.trackSurface(first: Boolean, last: Boolean, selected: Boolean): Modifier {
    if (!LocalAppearance.current.expressive) return this
    val c = MaterialTheme.colorScheme
    val outer = MaterialTheme.shapes.medium.topStart
    val inner = androidx.compose.foundation.shape.CornerSize(minOf(4, LocalAppearance.current.radius).dp)
    val top = if (first || selected) outer else inner
    val bottom = if (last || selected) outer else inner
    val shape = remember(top, bottom) { RoundedCornerShape(top, top, bottom, bottom) }
    return padding(vertical = ListItemDefaults.SegmentedGap / 2)
        .clip(shape).background(if (selected) c.secondaryContainer else c.surfaceContainerHigh)
}

@Composable
internal fun Modifier.trackInset(): Modifier =
    if (LocalAppearance.current.expressive) padding(start = 10.dp, end = 4.dp) else this

@Composable
internal fun MaterialSong(
    vm: StudioViewModel, track: LibraryTrack, index: Int, count: Int,
    current: Boolean, enabled: Boolean, open: () -> Unit
) {
    val c = MaterialTheme.colorScheme
    SegmentedListItem(
        selected = current, enabled = enabled, onClick = open,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = Modifier.fillMaxWidth().padding(vertical = ListItemDefaults.SegmentedGap / 2),
        colors = ListItemDefaults.segmentedColors(containerColor = c.surfaceContainerHigh,
            selectedContainerColor = c.secondaryContainer),
        contentPadding = PaddingValues(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        leadingContent = { LibraryCover(vm, track.uri, current) },
        trailingContent = { LikeButton(vm.music, track) }
    ) {
        TrackLabels(Modifier.fillMaxWidth(), track.title, track.detail, current, scrollTitle = true)
    }
}

// Use one quiet shape accent for an empty section, never a new animation
// loop for each row in the library.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MaterialEmblem(
    icon: Glyph, size: Dp = 64.dp, fill: Color = MaterialTheme.colorScheme.primaryContainer,
    ink: Color = MaterialTheme.colorScheme.primary
) {
    val shape = when (icon) {
        Glyph.Favorite -> MaterialShapes.Cookie7Sided
        Glyph.Album -> MaterialShapes.Clover4Leaf
        Glyph.AutoAwesome -> MaterialShapes.VerySunny
        Glyph.QueueMusic -> MaterialShapes.SoftBurst
        else -> MaterialShapes.Cookie9Sided
    }.toShape()
    Box(Modifier.size(size).background(fill, shape), contentAlignment = Alignment.Center) {
        StudioIcon(icon, null, Modifier.size(size * .5f), ink)
    }
}

@Composable
internal fun StudioProgress(modifier: Modifier = Modifier, progress: (() -> Float)? = null) {
    val a = LocalAppearance.current
    if (a.expressive && a.animations && !LocalVisualMode.current.simple) {
        val track = MaterialTheme.colorScheme.outline.copy(.55f)
        if (progress == null) LinearWavyProgressIndicator(modifier, trackColor = track)
        else LinearWavyProgressIndicator(progress, modifier, trackColor = track)
    } else if (progress == null) LinearProgressIndicator(modifier)
    else LinearProgressIndicator(progress, modifier)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StudioSpinner(size: Dp) {
    val a = LocalAppearance.current
    if (a.expressive && a.animations && !LocalVisualMode.current.simple) {
        LoadingIndicator(Modifier.size(size))
    } else CircularProgressIndicator(Modifier.size(size), strokeWidth = 2.dp)
}
