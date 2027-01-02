package studio.audio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.UnplacedAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize

private val darkColors = darkColorScheme(
    primary = Color(0xFFF5F5F5),
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF101010),
    onPrimaryContainer = Color(0xFFF0F0F0),
    background = Color.Black,
    onBackground = Color(0xFFF2F2F2),
    surface = Color.Black,
    onSurface = Color(0xFFEEEEEE),
    surfaceVariant = Color(0xFF070707),
    onSurfaceVariant = Color(0xFF969696),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF030303),
    surfaceContainer = Color(0xFF050505),
    surfaceContainerHigh = Color(0xFF090909),
    surfaceContainerHighest = Color(0xFF101010),
    surfaceBright = Color(0xFF111111),
    surfaceDim = Color.Black,
    surfaceTint = Color.Transparent,
    outline = Color(0xFF242424),
    outlineVariant = Color(0xFF171717),
    secondary = Color(0xFFC6C6C6),
    onSecondary = Color.Black,
    error = Color(0xFFFF7777)
)

private val lightColors = lightColorScheme(
    primary = Color(0xFF161618),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEAEAEC),
    onPrimaryContainer = Color(0xFF161618),
    background = Color(0xFFF7F7F9),
    onBackground = Color(0xFF171719),
    surface = Color.White,
    onSurface = Color(0xFF202023),
    surfaceVariant = Color(0xFFF0F0F3),
    onSurfaceVariant = Color(0xFF68686F),
    outline = Color(0xFFD5D5DA),
    outlineVariant = Color(0xFFE4E4E8),
    secondary = Color(0xFF48484E),
    onSecondary = Color.White
)

private val studioTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        letterSpacing = (-0.8).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        letterSpacing = (-0.2).sp
    ),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp)
)

fun rgb(value: Int) = Color(value or 0xff000000.toInt())

private fun Color.towards(other: Color, amount: Float) = other.copy(alpha = amount).compositeOver(this)

// Limit custom colors only when necessary for text contrast. The palette editor
// still stores the exact RGB values, including when switching between modes.
internal fun Color.contrasting(dark: Boolean, darkMax: Float, lightMin: Float): Color {
    val target = if (dark) Color.Black else Color.White
    for (i in 0..20) {
        val candidate = towards(target, i / 20f)
        if (if (dark) candidate.luminance() <= darkMax else candidate.luminance() >= lightMin) {
            return candidate
        }
    }
    return target
}

// The light Iris poster uses a deeper violet with near-black type.
private fun Palette.backdrop(value: Int) =
    rgb(value).contrasting(dark, .10f, if (look == StudioLook.IRIS) .34f else .60f)

fun Palette.backgroundBrush(alpha: Float = 1f): Brush {
    val colors = listOf(start, if (gradient == GradientMode.SOLID) start else end).map {
        backdrop(it).copy(alpha = alpha)
    }
    return when (gradient) {
        GradientMode.RADIAL -> Brush.radialGradient(colors)
        GradientMode.DIAGONAL -> Brush.linearGradient(colors)
        else -> Brush.verticalGradient(colors)
    }
}

internal fun Palette.scheme(expressive: Boolean = false): ColorScheme {
    val iris = expressive && look == StudioLook.IRIS
    val panelColor = rgb(panel).contrasting(dark, .042f, if (iris) .42f else .78f)
    val fg = rgb(text).contrasting(!dark, .035f, .82f)
    val primary = rgb(accent).contrasting(!dark, .095f, if (iris) .40f else .51f)
    val supporting = panelColor.towards(fg, when {
        look.iridescent -> .90f
        dark -> .76f
        else -> .77f
    })
    val secondary = rgb(icons).contrasting(!dark, .095f, .51f)
    val tonal = if (look == StudioLook.BAD_TRIP) secondary else primary
    val control = panelColor.towards(tonal, if (expressive) .20f else .16f)
    val base = if (dark) darkColors else lightColors
    val colors = base.copy(
        primary = primary,
        onPrimary = if (primary.luminance() > .179f) Color.Black else Color.White,
        primaryContainer = control,
        onPrimaryContainer = fg,
        secondary = secondary,
        secondaryContainer = if (expressive) panelColor.towards(primary, .26f) else control,
        onSecondaryContainer = fg,
        tertiary = if (expressive) secondary else base.tertiary,
        onTertiary = if (expressive) base.onSecondary else base.onTertiary,
        tertiaryContainer = if (expressive) control else base.tertiaryContainer,
        onTertiaryContainer = if (expressive) fg else base.onTertiaryContainer,
        background = backdrop(start),
        onBackground = fg,
        surface = panelColor,
        onSurface = fg,
        surfaceVariant = panelColor.towards(tonal, if (expressive) .14f else .085f),
        onSurfaceVariant = supporting,
        surfaceContainerLowest = panelColor,
        surfaceContainerLow = panelColor.towards(primary, .04f),
        surfaceContainer = panelColor.towards(tonal, .07f),
        surfaceContainerHigh = panelColor.towards(primary, if (expressive) .135f else .10f),
        surfaceContainerHighest = control,
        surfaceTint = Color.Transparent,
        outline = panelColor.towards(fg, if (expressive) .48f else .32f),
        outlineVariant = fg.copy(alpha = .16f)
    )
    if (!iris) return colors

    // Flat, tonal groups on the night canvas, paper-white chips on the poster.
    val paper = if (dark) panelColor.towards(primary, .155f) else panelColor.towards(Color.White, .88f)
    val selected = if (dark) panelColor.towards(primary, .24f) else panelColor.towards(Color.White, .58f)
    return colors.copy(
        onPrimary = if (dark) Color(0xff280634) else Color.White,
        primaryContainer = paper,
        onSecondary = if (dark) Color(0xff260431) else Color.White,
        secondaryContainer = selected,
        tertiary = primary, onTertiary = colors.onPrimary,
        tertiaryContainer = selected, onTertiaryContainer = fg,
        surfaceContainer = panelColor,
        surfaceVariant = if (dark) panelColor.towards(Color.Black, .33f) else panelColor.towards(primary, .14f),
        surfaceContainerLow = panelColor.towards(secondary, .045f),
        surfaceContainerHigh = if (dark) panelColor.towards(secondary, .10f) else panelColor.towards(Color.White, .36f),
        surfaceContainerHighest = paper
    )
}

private fun Typography.withFont(font: FontFamily) = copy(
    displayLarge = displayLarge.copy(fontFamily = font),
    displayMedium = displayMedium.copy(fontFamily = font),
    displaySmall = displaySmall.copy(fontFamily = font),
    headlineLarge = headlineLarge.copy(fontFamily = font),
    headlineMedium = headlineMedium.copy(fontFamily = font),
    headlineSmall = headlineSmall.copy(fontFamily = font),
    titleLarge = titleLarge.copy(fontFamily = font),
    titleMedium = titleMedium.copy(fontFamily = font),
    titleSmall = titleSmall.copy(fontFamily = font),
    bodyLarge = bodyLarge.copy(fontFamily = font),
    bodyMedium = bodyMedium.copy(fontFamily = font),
    bodySmall = bodySmall.copy(fontFamily = font),
    labelLarge = labelLarge.copy(fontFamily = font),
    labelMedium = labelMedium.copy(fontFamily = font),
    labelSmall = labelSmall.copy(fontFamily = font)
)

// View size and the editor fade interval, then rect, clip, lens and pivot arrays.
internal const val GLASS_HEADER = 4
internal const val FLOATS_PER_PANE = 13
internal const val MAX_PANES = 40

internal data class GlassPane(
    val rect: Rect, val clip: Rect, val radius: Float, val lift: Float = -1f, val pivot: Rect? = null,
    val dock: Boolean = false
)

internal class GlassPanes(val owner: android.view.View? = null) {
    private val panes = mutableMapOf<Any, GlassPane>()
    private val lenses = mutableMapOf<Any, GlassPane>()
    private var widthDp = 0f
    private var heightDp = 0f
    private var changed = false
    @Volatile var bounds = FloatArray(0)
        private set
    var onBoundsChanged: (() -> Unit)? = null
    @Volatile var particles: ParticlePhysics? = null
    val tripPhase = mutableFloatStateOf(0f)
    @Volatile var gravity = ScreenGravity.Upright
    @Volatile var scrollDp = 0f
    var onPoseChanged: (() -> Unit)? = null
    var pose by mutableStateOf(PanelPose.Flat)
        private set

    fun move(next: PanelPose) {
        if (pose === next) return
        pose = next
        onPoseChanged?.invoke()
    }

    fun update(key: Any, rect: Rect?, width: Float = 0f, height: Float = 0f, top: Float = 0f,
        bottom: Float = height, fixedRadius: Float = -1f) {
        val pane = if (rect == null || top >= bottom || rect.isEmpty) null
            else GlassPane(rect, Rect(0f, top, width, bottom), fixedRadius, dock = fixedRadius >= 0f)
        store(panes, key, pane, width, height)
    }

    // The full-height library is the only sheet displayed directly over the
    // background. Extend the lower corners behind the screen (or keyboard).
    // Its rounded top must never enable the editor dock's fade mask.
    fun sheet(key: Any, rect: Rect?, width: Float = 0f, height: Float = 0f, radius: Float = 0f) {
        val pane = rect?.takeUnless { it.isEmpty || it.top >= height }?.let {
            GlassPane(it.copy(bottom = it.bottom + radius), it.intersect(Rect(0f, 0f, width, height)), radius)
        }
        store(panes, key, pane, width, height)
    }

    fun control(key: Any, lens: GlassPane?, width: Float = 0f, height: Float = 0f) {
        store(lenses, key, lens, width, height)
    }

    private fun store(map: MutableMap<Any, GlassPane>, key: Any, pane: GlassPane?, width: Float, height: Float) {
        if (pane == null) {
            if (map.remove(key) == null) return
        } else {
            if (map.put(key, pane) == pane && widthDp == width && heightDp == height) return
            widthDp = width
            heightDp = height
        }
        changed = true
        onBoundsChanged?.invoke()
    }

    // One immutable snapshot per layout pass, even if every card moves.
    // Called on the UI thread. The GLES fallback only reads published arrays.
    fun publish(): FloatArray {
        if (!changed) return bounds
        changed = false
        val cards = minOf(panes.size, MAX_PANES)
        val count = minOf(cards + lenses.size, MAX_PANES)
        val next = FloatArray(GLASS_HEADER + count * FLOATS_PER_PANE)
        next[0] = widthDp
        next[1] = heightDp
        var rect = GLASS_HEADER
        var clip = rect + count * 4
        var optics = clip + count * 4
        var anchor = optics + count * 2
        fun append(entries: Collection<GlassPane>, until: Int, dock: Boolean? = null) {
            for (p in entries) {
                if (rect >= until) return
                if (dock != null && dock != p.dock) continue
                if (dock == true && (next[2] == 0f || p.rect.top + DOCK_FADE_GAP < next[2])) {
                    next[2] = p.rect.top + DOCK_FADE_GAP
                    next[3] = p.rect.bottom + DOCK_BOTTOM_GAP
                }
                next[rect++] = p.rect.center.x
                next[rect++] = p.rect.center.y
                next[rect++] = p.rect.width * .5f
                next[rect++] = p.rect.height * .5f
                next[clip++] = p.clip.left
                next[clip++] = p.clip.top
                next[clip++] = p.clip.right
                next[clip++] = p.clip.bottom
                next[optics++] = p.radius
                next[optics++] = p.lift
                val pivot = p.pivot
                if (pivot != null) {
                    next[anchor] = pivot.center.x
                    next[anchor + 1] = pivot.center.y
                    next[anchor + 2] = maxOf(1f, pivot.maxDimension / 380f)
                }
                anchor += 3
            }
        }
        // The GL pass draws back to front. The static shader accepts the
        // first exact hit. A button can therefore bend its own panel.
        append(panes.values, clip, dock = true)
        append(lenses.values, rect + (count - cards) * 4)
        append(panes.values, GLASS_HEADER + count * 4, dock = false)
        bounds = next
        return next
    }
}

// Lazy lists keep nearby items attached and measured even after they stop
// placing them. The background must not retain an unplaced item's footprint.
private data class GlassElement(val scene: GlassPanes, val density: Float, val fixed: Float? = null,
    val pivot: CardPivot? = null) :
    ModifierNodeElement<GlassNode>() {
    override fun create() = GlassNode(scene, density, fixed, pivot)
    override fun update(node: GlassNode) {
        if (node.scene !== scene) node.scene.update(node, null)
        node.scene = scene
        node.density = density
        node.fixed = fixed
        node.pivot = pivot
    }
}

private class GlassNode(var scene: GlassPanes, var density: Float, var fixed: Float?, var pivot: CardPivot?) :
    Modifier.Node(), GlobalPositionAwareModifierNode, UnplacedAwareModifierNode {
    override fun onUnplaced() {
        scene.update(this, null)
        pivot?.rect = Rect.Zero
        pivot?.clip = Rect.Zero
    }
    override fun onDetach() = onUnplaced()
    override fun onReset() = onUnplaced()

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val root = coordinates.findRootCoordinates().size
        val rect = Rect(coordinates.positionInRoot() / density, coordinates.size.toSize() / density)
        val visible = coordinates.boundsInRoot()
        pivot?.let {
            it.rect = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
            it.clip = visible
        }
        fixed?.let { radius ->
            scene.update(this, rect, root.width / density, root.height / density,
                visible.top / density, visible.bottom / density, radius)
            return
        }
        val top = visible.top / density
        val bottom = visible.bottom / density
        // Only a viewport boundary should cut the projected glass. A panel
        // that is fully inside its parent can extend past its layout rect.
        if (top >= bottom) scene.update(this, null) else
            scene.update(this, rect, root.width / density, root.height / density,
                if (top > rect.top + .01f) top else top - 12f,
                if (bottom < rect.bottom - .01f) bottom else bottom + 12f)
    }
}

internal val LocalGlassPanes = staticCompositionLocalOf { GlassPanes() }

@Composable
internal fun Modifier.studioGlass(bar: Boolean = false, dockRadius: Float? = null): Modifier {
    val a = LocalAppearance.current
    val scene = LocalGlassPanes.current
    // The logical bounds must stay outside the moving layer. The vertex
    // shader applies the same tilt once, independently of layout and scrolling.
    val tilt = !bar && a.tiltActive
    val pivot = if (tilt && a.liquidGlass) remember { CardPivot() } else null
    val fixed = if (a.panelEffects && LocalView.current === scene.owner)
        then(GlassElement(scene, LocalDensity.current.density, fixed = dockRadius, pivot = pivot)) else this
    val positioned = if (tilt) fixed.panelMotion(scene).then(if (pivot != null) InnerCard(pivot) else Modifier) else fixed
    val motion = positioned.tripRim(LocalTripPhase.current, a, bar, dockRadius != null)
    if (!a.liquidGlass) return motion
    val accent = MaterialTheme.colorScheme.primary
    val sheen = remember(a.glassHighlights, accent) {
        val strength = a.glassHighlights / 100f
        Brush.linearGradient(listOf(accent.copy(.09f * strength), Color.Transparent, accent.copy(.035f * strength)))
    }
    return motion.background(sheen, if (bar) RectangleShape else MaterialTheme.shapes.large)
}

// Maintain contrast under filled actions. Only the narrow lens rim reveals
// the full backdrop, even on a dark or highly detailed wallpaper.
internal val Appearance.actionTint get() = .87f + .001f * glassTint

val studioPanelColor: Color
    @Composable get() {
        val a = LocalAppearance.current
        val opacity = a.palette.opacity / 100f
        val alpha = if (a.liquidGlass) .24f + opacity * .51f * (a.glassTint / 100f) else opacity
        val colors = MaterialTheme.colorScheme
        val surface = if (a.expressive) colors.surfaceContainer else colors.surface
        return surface.copy(alpha = alpha)
    }

val studioPanelBorder: BorderStroke?
    @Composable get() {
        val a = LocalAppearance.current
        if (!a.borders || LocalTripPhase.current != null) return null
        val edge = MaterialTheme.colorScheme.outlineVariant
        val accent = MaterialTheme.colorScheme.primary
        return if (a.iridescentGlass) remember(accent) {
            BorderStroke(1.dp, Brush.linearGradient(
                0f to accent.copy(.62f), .36f to accent.copy(.17f),
                .66f to accent.copy(.12f), 1f to accent.copy(.56f)))
        } else if (a.liquidGlass) remember(accent) {
            BorderStroke(Dp.Hairline, Brush.linearGradient(
                0f to accent.copy(.32f), .38f to accent.copy(.085f),
                .65f to accent.copy(.05f), 1f to accent.copy(.27f)))
        } else if (a.expressive) BorderStroke(Dp.Hairline, edge.copy(.085f))
        else BorderStroke(.85.dp, edge)
    }

val studioButtonShape: RoundedCornerShape
    @Composable get() = RoundedCornerShape(LocalAppearance.current.buttonRadius.dp)

// Digits, units and tab labels repeat across recycled panels. Measure them once
// per window, using the density *after* applying the user's text scale.
internal val LocalStudioMeasurer = staticCompositionLocalOf<TextMeasurer> {
    error("Text measurement requires StudioTheme")
}

@Composable
fun StudioTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val palette = appearance.palette
    val expressive = appearance.expressive
    val colors = remember(palette, expressive) { palette.scheme(expressive) }
    val font = appearance.font.family
    val typography = remember(font, expressive) {
        val type = studioTypography.withFont(font)
        if (!expressive) type else type.copy(
            titleLarge = type.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-.5).sp),
            titleMedium = type.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-.35).sp),
            labelLarge = type.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
            headlineSmall = type.headlineSmall.copy(fontSize = 21.sp, lineHeight = 27.sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-.45).sp)
        )
    }
    val motion = remember(expressive, appearance.animations, appearance.animationSpeed) {
        studioMotion(expressive, appearance.animations, appearance.animationSpeed)
    }
    val radius = appearance.radius.dp
    val shapes = remember(radius) {
        Shapes(
            extraSmall = RoundedCornerShape(radius * .35f),
            small = RoundedCornerShape(radius * .55f),
            medium = RoundedCornerShape(radius * .75f),
            large = RoundedCornerShape(radius),
            extraLarge = RoundedCornerShape(radius * 1.3f)
        )
    }
    val system = LocalDensity.current
    val density = remember(system, appearance.typeScale) {
        Density(system.density, system.fontScale * appearance.typeScale)
    }
    val owner = LocalView.current
    val panes = remember(owner) { GlassPanes(owner) }
    val trip = if (appearance.badTrip && appearance.visuals.enabled) {
        if (appearance.animations && android.animation.ValueAnimator.areAnimatorsEnabled())
            panes.tripPhase else remember { mutableFloatStateOf(0f) }
    } else null
    CompositionLocalProvider(
        LocalAppearance provides appearance,
        LocalTripPhase provides trip,
        LocalLensProgram provides rememberLensProgram(appearance.liquidGlass),
        LocalGlassPanes provides panes,
        LocalNumericFont provides if (appearance.font == StudioFont.SYSTEM) FontFamily.Monospace else font,
        LocalDensity provides density,
        LocalContentColor provides colors.onSurface
    ) {
        CompositionLocalProvider(LocalStudioMeasurer provides rememberTextMeasurer(cacheSize = 64)) {
            // Keep one composition root when changing looks, including while a sheet is open.
            MaterialTheme(colorScheme = colors, motionScheme = motion, typography = typography,
                shapes = shapes, content = content)
        }
    }
}
