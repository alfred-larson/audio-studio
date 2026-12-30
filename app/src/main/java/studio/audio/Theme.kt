package studio.audio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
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

fun Palette.backgroundBrush(alpha: Float = 1f): Brush {
    val colors = listOf(start, if (gradient == GradientMode.SOLID) start else end).map {
        rgb(it).contrasting(dark, .10f, .60f).copy(alpha = alpha)
    }
    return when (gradient) {
        GradientMode.RADIAL -> Brush.radialGradient(colors)
        GradientMode.DIAGONAL -> Brush.linearGradient(colors)
        else -> Brush.verticalGradient(colors)
    }
}

private fun Palette.scheme(): ColorScheme {
    val panelColor = rgb(panel).contrasting(dark, .042f, .78f)
    val fg = rgb(text).contrasting(!dark, .035f, .82f)
    val primary = rgb(accent).contrasting(!dark, .095f, .51f)
    val supporting = panelColor.towards(fg, if (dark) .76f else .77f)
    val control = panelColor.towards(primary, .16f)
    return (if (dark) darkColors else lightColors).copy(
        primary = primary,
        onPrimary = if (primary.luminance() > .179f) Color.Black else Color.White,
        primaryContainer = control,
        onPrimaryContainer = fg,
        secondary = rgb(icons).contrasting(!dark, .095f, .51f),
        secondaryContainer = control,
        onSecondaryContainer = fg,
        background = rgb(start).contrasting(dark, .10f, .60f),
        onBackground = fg,
        surface = panelColor,
        onSurface = fg,
        surfaceVariant = panelColor.towards(primary, .085f),
        onSurfaceVariant = supporting,
        surfaceContainerLowest = panelColor,
        surfaceContainerLow = panelColor.towards(primary, .04f),
        surfaceContainer = panelColor.towards(primary, .07f),
        surfaceContainerHigh = panelColor.towards(primary, .10f),
        surfaceContainerHighest = control,
        surfaceTint = Color.Transparent,
        outline = panelColor.towards(fg, .32f),
        outlineVariant = fg.copy(alpha = .16f)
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

internal class GlassPanes {
    private data class Pane(val rect: Rect, val top: Float, val bottom: Float)
    private val panes = mutableMapOf<Any, Pane>()
    private var widthDp = 0f
    private var heightDp = 0f
    private var changed = false
    @Volatile var bounds = FloatArray(0)
        private set
    var onBoundsChanged: (() -> Unit)? = null
    @Volatile var particles: ParticlePhysics? = null
    @Volatile var gravity = ScreenGravity.Upright
    var onPoseChanged: (() -> Unit)? = null
    var pose by mutableStateOf(PanelPose.Flat)
        private set

    fun move(next: PanelPose) {
        if (pose === next) return
        pose = next
        onPoseChanged?.invoke()
    }

    fun update(key: Any, rect: Rect?, width: Float = 0f, height: Float = 0f, top: Float = 0f, bottom: Float = height) {
        if (rect == null || top >= bottom || rect.width <= 0f || rect.height <= 0f) {
            if (panes.remove(key) == null) return
        } else {
            val pane = Pane(rect, top, bottom)
            if (panes.put(key, pane) == pane && widthDp == width && heightDp == height) return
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
        val count = minOf(panes.size, 16)
        val next = FloatArray(2 + count * 6)
        next[0] = widthDp
        next[1] = heightDp
        var i = 2
        var clip = 2 + count * 4
        for ((pane, start, end) in panes.values) {
            if (clip == next.size) break
            next[i++] = pane.center.x
            next[i++] = pane.center.y
            next[i++] = pane.width * .5f
            next[i++] = pane.height * .5f
            next[clip++] = start
            next[clip++] = end
        }
        bounds = next
        return next
    }
}

// A recycled LazyColumn item can detach well before its composition is
// actually disposed. Remove its old lens as soon as its layout node leaves.
private data class GlassElement(val scene: GlassPanes, val density: Float) : ModifierNodeElement<GlassNode>() {
    override fun create() = GlassNode(scene, density)
    override fun update(node: GlassNode) {
        if (node.scene !== scene) node.scene.update(node, null)
        node.scene = scene
        node.density = density
    }
}

private class GlassNode(var scene: GlassPanes, var density: Float) :
    Modifier.Node(), GlobalPositionAwareModifierNode {
    override fun onDetach() = scene.update(this, null)
    override fun onReset() = scene.update(this, null)

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val root = coordinates.findRootCoordinates().size
        val rect = Rect(coordinates.positionInRoot() / density, coordinates.size.toSize() / density)
        val visible = coordinates.boundsInRoot()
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
internal fun Modifier.studioGlass(bar: Boolean = false): Modifier {
    val a = LocalAppearance.current
    val scene = LocalGlassPanes.current
    // The logical bounds must stay outside the moving layer. The vertex
    // shader applies the same tilt once, independently of layout and scrolling.
    val fixed = if (a.panelEffects) then(GlassElement(scene, LocalDensity.current.density)) else this
    val motion = if (!bar && a.tiltActive) fixed.panelMotion(scene) else fixed
    if (!a.liquidGlass) return motion
    val sheen = remember(a.glassHighlights) {
        val strength = a.glassHighlights / 100f
        Brush.linearGradient(listOf(Color.White.copy(.22f * strength), Color.Transparent, Color.White.copy(.06f * strength)))
    }
    return motion.background(sheen, if (bar) RectangleShape else MaterialTheme.shapes.large)
}

val studioPanelColor: Color
    @Composable get() {
        val a = LocalAppearance.current
        val opacity = a.palette.opacity / 100f
        val alpha = if (a.liquidGlass) .24f + opacity * .51f * (a.glassTint / 100f) else opacity
        return MaterialTheme.colorScheme.surface.copy(alpha = alpha)
    }

val studioBarColor: Color
    @Composable get() {
        val a = LocalAppearance.current
        return MaterialTheme.colorScheme.surface.copy(alpha = (if (a.liquidGlass) .32f else .54f) + .0046f * a.palette.opacity)
    }

val studioPanelBorder: BorderStroke?
    @Composable get() {
        val a = LocalAppearance.current
        if (!a.borders) return null
        val edge = MaterialTheme.colorScheme.outlineVariant
        return if (a.liquidGlass) remember(edge) {
            BorderStroke(1.dp, Brush.linearGradient(listOf(Color.White.copy(.62f), edge, Color.White.copy(.36f))))
        } else BorderStroke(.85.dp, edge)
    }

val studioButtonShape: RoundedCornerShape
    @Composable get() = RoundedCornerShape(LocalAppearance.current.buttonRadius.dp)

@Composable
fun StudioTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val palette = appearance.palette
    val colors = remember(palette) { palette.scheme() }
    val font = appearance.font.family
    val typography = remember(font) { studioTypography.withFont(font) }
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
    val density = remember(system, appearance.textScale) {
        Density(system.density, system.fontScale * appearance.textScale / 100f)
    }
    CompositionLocalProvider(
        LocalAppearance provides appearance,
        LocalGlassPanes provides remember { GlassPanes() },
        LocalNumericFont provides if (appearance.font == StudioFont.SYSTEM) FontFamily.Monospace else font,
        LocalDensity provides density,
        LocalContentColor provides colors.onSurface
    ) {
        MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
    }
}
