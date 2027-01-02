package studio.audio

import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

@Composable
internal fun controlSpring(value: Float, stiffness: Float = 1100f, follow: Boolean = false): State<Float> {
    val a = LocalAppearance.current
    val speed = a.animationSpeed * .01f
    return animateFloatAsState(value,
        if (!a.animations || follow) snap() else spring(.79f, stiffness * speed * speed, .0005f),
        label = "Lens motion")
}

// Keep the Material button's touch target, ripple and semantics. Only the
// smaller circle inside it projects a lens onto the moving background.
@Composable
internal fun StudioToolButton(
    onClick: () -> Unit, enabled: Boolean = true, active: Boolean = false, content: @Composable () -> Unit
) {
    val a = LocalAppearance.current
    if (!a.iridescentGlass) {
        IconButton(onClick, enabled = enabled, content = content)
        return
    }
    val lens = rememberControlLens()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val lift = controlSpring(if (pressed) 1f else 0f)
    val color = MaterialTheme.colorScheme.primary.copy(when {
        !enabled -> .05f
        active -> .34f
        else -> .095f + .001f * a.glassTint
    })
    val trip = LocalTripPhase.current.takeIf { enabled }
    IconButton(onClick, enabled = enabled, interactionSource = source, content = content,
        modifier = Modifier.sceneLens(lens).drawBehind {
            val p = lift.value.coerceIn(0f, 1f)
            val diameter = min(size.minDimension, 40.dp.toPx()) * (1f - .06f * p)
            val tint = trip?.let { tripColor(it.floatValue, a.dark).copy(alpha = color.alpha) } ?: color
            lens.draw(this, tint, width = diameter, height = diameter, lift = p)
        })
}

@Composable
internal fun LiquidAction(
    onClick: () -> Unit, modifier: Modifier, enabled: Boolean, padding: PaddingValues,
    selected: Boolean? = null, style: ButtonStyle = LocalAppearance.current.buttonStyle,
    role: Role = if (selected == null) Role.Button else Role.RadioButton,
    phaseOffset: Float = if (selected == true) .11f else .32f,
    content: @Composable RowScope.() -> Unit
) {
    val a = LocalAppearance.current
    val colors = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val lift = controlSpring(if (pressed) 1f else 0f)
    val lens = rememberControlLens()
    val outlined = style == ButtonStyle.OUTLINE
    val tonal = style == ButtonStyle.TONAL
    val clear = a.iridescentGlass && style == ButtonStyle.FILLED && selected == null
    val trip = LocalTripPhase.current.takeIf { enabled && style == ButtonStyle.FILLED && selected != false }
    val tint = when {
        !enabled -> colors.onSurface.copy(.12f)
        trip != null -> colors.primary.copy(.11f)
        selected == false -> colors.primary.copy(.12f + .001f * a.glassTint)
        outlined -> colors.primary.copy(if (selected == true) .28f else .09f)
        tonal -> colors.primaryContainer.copy(.74f)
        clear -> colors.primary.copy(.14f + .001f * a.glassTint)
        else -> colors.primary.copy(a.actionTint)
    }
    val ink = when {
        !enabled -> colors.onSurface.copy(.45f)
        trip != null -> a.tripInk
        selected == false || clear -> colors.onSurface
        outlined -> colors.primary
        tonal -> colors.onPrimaryContainer
        else -> colors.onPrimary
    }
    val tap = if (selected == null) Modifier.clickable(source, null, enabled, role = role, onClick = onClick)
        else Modifier.selectable(selected, source, null, enabled, role, onClick)
    val glass = modifier
        .minimumInteractiveComponentSize()
        .sceneLens(lens)
        .graphicsLayer {
            val p = lift.value
            scaleX = 1f + .028f * p
            scaleY = 1f - .046f * p
        }
        .tripFill(trip, a.dark, studioButtonShape, phaseOffset, .94f)
        .drawBehind {
            val p = lift.value.coerceIn(0f, 1f)
            lens.draw(this, tint.copy(alpha = tint.alpha * (1f - .12f * p)),
                radius = a.buttonRadius.dp.toPx(), lift = p)
        }
        .clip(studioButtonShape)
        .then(tap)
        .heightIn(min = if (selected == null) 40.dp else 34.dp)
        .padding(padding)
    CompositionLocalProvider(LocalContentColor provides ink) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Row(glass, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                content = content)
        }
    }
}

private fun railColors(id: Int?, theme: Color, bed: Color, dark: Boolean): RailColors {
    val (from, to) = when (id) {
        Param.SPEED, Param.SWEEP_FROM, Param.SWEEP_TO -> Color(0xFF996BFF) to Color(0xFF46E6FF)
        Param.PITCH -> Color(0xFF846CFF) to Color(0xFFFF79CB)
        Param.VOLUME, Param.MAKEUP -> Color(0xFF37CEEF) to Color(0xFF84EE96)
        in Param.REVERB..Param.REVERB_CUT -> Color(0xFF4E91FF) to Color(0xFF4BF5D5)
        in Param.BASS..Param.SATURATION, Param.DRIVE, Param.BITCRUSH -> Color(0xFFFF6796) to Color(0xFFFFBB54)
        in Param.ORBIT..Param.LOW_PASS, Param.ORBIT_ARC, Param.ORBIT_HOLD -> Color(0xFF2DD4ED) to Color(0xFFCD76FF)
        in Param.COMPRESSOR..Param.FADE_OUT -> Color(0xFFFA879C) to Color(0xFFFFDF90)
        in Param.EQ until Param.EQ_END -> Color(0xFF3CCDDE) to Color(0xFFCC84FF)
        else -> theme to lerp(theme, if (dark) Color(0xFF7BD9FF) else Color(0xFF394FD6), .6f)
    }
    return RailColors(lerp(from, theme, .25f), lerp(to, theme, if (dark) .13f else .37f), bed, speed = id == Param.SPEED)
}

private val LocalRailMotion = staticCompositionLocalOf<State<Float>?> { null }

@Composable
private fun railMotion(duration: Int): State<Float> {
    val transition = rememberInfiniteTransition(label = "Rail")
    return transition.animateFloat(0f, 1f,
        infiniteRepeatable(tween(duration, easing = LinearEasing)), label = "Reflection")
}

/** One clock for a whole bank of sliders. The draw phase reads the time
 * directly, with a different phase offset for each frequency. */
@Composable
internal fun WithSharedRailMotion(content: @Composable () -> Unit) {
    val style = LocalAppearance.current
    if (!style.liquidGlass || !style.animations || LocalTripPhase.current != null) {
        content()
        return
    }
    var visible by remember { mutableStateOf(false) }
    val motion = if (visible) railMotion(style.duration(2300)) else remember { mutableFloatStateOf(0f) }
    Column(Modifier.onVisibilityChanged(minFractionVisible = 0f) { visible = it }) {
        CompositionLocalProvider(LocalRailMotion provides motion, content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudioSlider(
    value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float>, steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null, parameter: Int? = null
) {
    val a = LocalAppearance.current
    val colors = MaterialTheme.colorScheme
    val span = valueRange.endInclusive - valueRange.start
    val amount = if (span > 0) ((value - valueRange.start) / span).coerceIn(0f, 1f) else 0f
    val speed = parameter == Param.SPEED && !LocalVisualMode.current.simple
    val spectrum = LocalTripPhase.current
    val trip = spectrum.takeUnless { speed }
    val phaseOffset = ((parameter ?: 0) * .27f) % 1f
    // The effect or preset is the source of truth, including after an undo.
    val slider = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    slider.value = value
    val source = remember { MutableInteractionSource() }
    if (!a.liquidGlass) {
        val style = SliderDefaults.colors(activeTrackColor = if (speed || trip != null) Color.Transparent else colors.primary,
            inactiveTrackColor = when {
                a.expressive -> colors.outline.copy(.84f)
                parameter != null -> colors.outline
                else -> Color.Unspecified
            })
        val track = if (speed || trip != null) {
            Modifier.materialRail(amount, a, if (a.expressive) RailColors(colors.onSurfaceVariant,
                colors.primary, colors.surfaceVariant, speed = speed, trip = spectrum != null)
            else railColors(parameter, colors.primary, colors.surfaceVariant, a.dark), trip, phaseOffset)
        } else Modifier
        Slider(slider, onValueChange, modifier,
            onValueChangeFinished = onValueChangeFinished, colors = style, interactionSource = source,
            thumb = { SliderDefaults.Thumb(interactionSource = source, colors = style) },
            track = { state ->
                SliderDefaults.Track(sliderState = state,
                    modifier = track.height(if (a.expressive) 20.dp else 16.dp), colors = style,
                    thumbTrackGapSize = 6.dp, trackInsideCornerSize = if (a.expressive) 4.dp else 2.dp)
            })
        return
    }
    val pressed by source.collectIsPressedAsState()
    val dragged by source.collectIsDraggedAsState()
    val lift = controlSpring(if (dragged || pressed) 1f else 0f)
    val lens = rememberControlLens()
    val rail = remember(parameter, colors, a.dark, spectrum) {
        val base = railColors(parameter, colors.primary, colors.onSurface.copy(.18f), a.dark)
        if (spectrum == null) base else base.copy(trip = true)
    }
    val shared = LocalRailMotion.current
    var visible by remember { mutableStateOf(false) }
    val railArea = if (trip == null && (shared == null || rail.speed) && a.animations) {
        modifier.onVisibilityChanged(minFractionVisible = 0f) { visible = it }
    } else modifier
    val shimmer = if (trip != null) null else if (rail.speed) speedPhase(amount, a, visible) else if (a.animations && amount > 0f) {
        shared ?: if (visible) railMotion(a.duration(2300)) else null
    } else null
    // Keep Material's touch mapping, keyboard controls, TalkBack and discrete steps.
    // The invisible thumb sets the exact travel used by both hit testing and the lens.
    Slider(slider, onValueChange, railArea.sceneLens(lens).graphicsLayer().drawBehind {
        val edge = min(23.dp.toPx(), size.width * .5f)
        val x = edge + (size.width - 2f * edge) * amount
        val p = lift.value.coerceIn(0f, 1f)
        val phase = if (trip != null) trip.floatValue + phaseOffset else shimmer?.let {
            if (rail.speed) it.value else ((it.value + phaseOffset) % 1f) * (amount + .64f) - .32f
        } ?: -1f
        val thickness = (if (rail.speed) 10f + 4f * amount * amount else 10f) * density
        scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
            lens.draw(this, colors.surface.copy(.105f + .001f * a.glassTint), x = x,
                width = (42f + 6f * p) * density, height = (26f + 5f * p) * density, lift = p,
                track = rail, start = edge, thickness = thickness, fraction = amount, shimmer = phase)
        }
    }, onValueChangeFinished = onValueChangeFinished,
        interactionSource = source, thumb = { Spacer(Modifier.size(46.dp, 30.dp)) },
        track = { Spacer(Modifier.fillMaxWidth().height(10.dp)) })
}

// Taps and accessibility go to the enclosing toggleable/selectable. Only a
// horizontal drag takes ownership from it. A scroll or cancellation never commits.
internal class LensDrag {
    var pressed by mutableStateOf(false)
    var position by mutableStateOf<Float?>(null)
}

@Composable
internal fun Modifier.lensDrag(
    drag: LensDrag, grip: (Float) -> Float = { 0f }, commit: (Float) -> Unit
): Modifier {
    val latest by rememberUpdatedState(commit)
    val handle by rememberUpdatedState(grip)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return pointerInput(drag, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val width = size.width.coerceAtLeast(1)
            fun raw(x: Float): Float = if (rtl) 1f - x / width else x / width
            val offset = handle(raw(down.position.x))
            fun fraction(x: Float): Float = (raw(x) - offset).coerceIn(0f, 1f)
            drag.pressed = true
            try {
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    ?: return@awaitEachGesture
                drag.position = fraction(start.position.x)
                if (horizontalDrag(start.id) {
                        it.consume()
                        drag.position = fraction(it.position.x)
                    }) latest(checkNotNull(drag.position))
            } finally {
                drag.position = null
                drag.pressed = false
            }
        }
    }
}

@Composable
internal fun StudioSwitch(checked: Boolean, change: (Boolean) -> Unit) {
    val a = LocalAppearance.current
    val scheme = MaterialTheme.colorScheme
    val trip = LocalTripPhase.current.takeIf { checked }
    if (!a.liquidGlass) {
        Switch(checked = checked, onCheckedChange = null,
            modifier = Modifier.tripFill(trip, a.dark, androidx.compose.foundation.shape.CircleShape, .6f),
            thumbContent = if (a.expressive && checked) ({
                StudioIcon(Glyph.Check, null, Modifier.size(16.dp), scheme.primary)
            }) else null,
            colors = SwitchDefaults.colors(
            checkedTrackColor = if (trip == null) scheme.primary else Color.Transparent,
            checkedThumbColor = if (trip == null) scheme.onPrimary else a.tripInk,
            uncheckedTrackColor = scheme.surfaceVariant, uncheckedThumbColor = scheme.onSurfaceVariant,
            uncheckedBorderColor = scheme.outline))
        return
    }
    val lens = rememberControlLens()
    val drag = remember { LensDrag() }
    val lift = controlSpring(if (drag.pressed) 1f else 0f)
    val fixed = if (checked) 1f else 0f
    // Keep the entire row tappable. Only the artwork is smaller than the hit target.
    val travel = 16f / 64f
    val rest = controlSpring(drag.position?.let { (.5f + (it - .5f) / travel).coerceIn(0f, 1f) } ?: fixed,
        follow = drag.position != null)
    val on = scheme.primary
    val off = scheme.onSurface.copy(.26f)
    val glassColor = lerp(scheme.primary, Color.White, .60f)
    Spacer(Modifier.size(64.dp, 44.dp).sceneLens(lens).lensDrag(drag,
        grip = { (it - (.5f + (fixed - .5f) * travel)).coerceIn(-.25f, .25f) }) {
        if ((it >= .5f) != checked) change(!checked)
    }.drawBehind {
        val t = rest.value.coerceIn(0f, 1f)
        val p = maxOf(lift.value, 1f - abs(t * 2f - 1f)).coerceIn(0f, 1f)
        val x = center.x + size.width * (t - .5f) * travel
        val color = lerp(off, trip?.let { tripColor(it.floatValue + .6f, a.dark) } ?: on, t)
        scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
            lens.draw(this, glassColor.copy(.075f + .0009f * a.glassTint), x = x,
                width = (44f + 3f * p) * density, height = (30f + 4f * p) * density, lift = p,
                track = RailColors(color, color, color, toggle = true), start = 18.dp.toPx(),
                thickness = 22.dp.toPx())
        }
    })
}
