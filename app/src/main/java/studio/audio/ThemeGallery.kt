package studio.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val StudioLook.caption: String?
    get() = when (this) {
        StudioLook.LAVENDER, StudioLook.PRISM, StudioLook.ONYX -> "Liquid Glass"
        StudioLook.BAD_TRIP -> "Liquid Glass + M3"
        StudioLook.AMOLED, StudioLook.IRIS -> "Material 3 Expressive"
        else -> null
    }

internal fun LazyListScope.themeGallery(a: Appearance, columns: Int, toggle: () -> Unit, update: (Appearance) -> Unit) {
    item("mode") { ThemeMode(a, toggle) }
    if (a.badTrip) item("trip-style") {
        val haptics = rememberPixelHaptics()
        val selected = if (a.liquidGlass) 0 else 1
        Surface(Modifier.fillMaxWidth().studioGlass(), color = studioPanelColor,
            shape = MaterialTheme.shapes.large, border = studioPanelBorder) {
            Box(Modifier.padding(5.dp).selectableGroup()) {
                StudioSegments(listOf(.4f, .6f), selected, Role.RadioButton, 44.dp, { index ->
                    if (index != selected) {
                        haptics.click()
                        update(a.copy(liquidGlass = index == 0))
                    }
                }) { index, ink ->
                    FittedLabel(if (index == 0) "Liquid Glass" else "Material 3 Expressive",
                        maximum = 14.sp, minimum = 10.sp,
                        style = MaterialTheme.typography.labelLarge.copy(color = ink, fontWeight = FontWeight.SemiBold))
                }
            }
        }
    }
    items(StudioLook.entries.chunked(columns), key = { "looks-" + it.first().name }, contentType = { "looks" }) { group ->
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val reserveCaption = group.any { it.caption != null }
            for (look in group) {
                val selected = a.palette.look == look
                val preview = remember(look, a.dark) { Appearance(dark = a.dark).withLook(look) }
                ThemeSample(Modifier.weight(1f), if (selected) a else preview, selected, reserveCaption) {
                    update(a.withLook(look))
                }
            }
            repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ThemeMode(a: Appearance, toggle: () -> Unit) {
    val haptics = rememberPixelHaptics()
    Surface(Modifier.fillMaxWidth().studioGlass(), color = studioPanelColor,
        shape = MaterialTheme.shapes.large, border = studioPanelBorder) {
        Box(Modifier.padding(5.dp).selectableGroup()) {
            val selected = if (a.dark) 1 else 0
            StudioSegments(listOf(1f, 1f), selected, Role.RadioButton, 46.dp, { index ->
                if (index != selected) {
                    haptics.click()
                    toggle()
                }
            }) { index, ink ->
                val night = index == 1
                StudioIcon(if (night) Glyph.DarkMode else Glyph.LightMode, null, Modifier.size(19.dp), tint = ink)
                Spacer(Modifier.width(6.dp))
                Text(if (night) appText(R.string.ui_dark) else appText(R.string.ui_light),
                    color = ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
internal fun VisualSwatch(style: VisualStyle, dark: Boolean, modifier: Modifier, tint: ColorFilter? = null) {
    val resource = style.thumbnail(dark)
    if (resource == null) TripSwatch(modifier, dark)
    else Image(painterResource(resource), null, modifier, colorFilter = tint, contentScale = ContentScale.Crop)
}

// Tint the preset thumbnails without starting another GL surface.
private fun tintPreview(from: Color, to: Color): ColorFilter {
    val matrix = ColorMatrix()
    fun channel(row: Int, low: Float, high: Float) {
        val span = high - low
        matrix[row, 0] = .2126f * span
        matrix[row, 1] = .7152f * span
        matrix[row, 2] = .0722f * span
        matrix[row, 4] = low * 255f
    }
    channel(0, from.red, to.red)
    channel(1, from.green, to.green)
    channel(2, from.blue, to.blue)
    return ColorFilter.colorMatrix(matrix)
}

@Composable
private fun ThemeSample(
    modifier: Modifier, preview: Appearance, selected: Boolean, reserveCaption: Boolean, choose: () -> Unit
) {
    val haptics = rememberPixelHaptics()
    val p = preview.palette
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(preview.radius.dp)
    val color = rgb(p.accent)
    val iris = if (preview.iris) remember(p) { p.scheme(expressive = true) } else null
    val panel = rgb(p.panel)
    val fade = remember(panel) { Brush.verticalGradient(listOf(Color.Transparent, panel.copy(.06f), panel)) }
    val tint = remember(p) {
        val glow = lerp(color, rgb(p.end), .15f)
        if (p.dark) tintPreview(rgb(p.start), glow) else tintPreview(glow, rgb(p.start))
    }
    Column(
        modifier.clip(shape).background(panel)
            .border(if (selected) 2.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant, shape)
            .selectable(selected, role = Role.RadioButton) {
                if (!selected) {
                    haptics.click()
                    choose()
                }
            }
    ) {
        Box(Modifier.fillMaxWidth().height(92.dp).background(remember(p) { p.backgroundBrush() })) {
            if (preview.visuals.enabled && preview.visuals.brightness > 0 && !LocalVisualMode.current.simple) {
                VisualSwatch(preview.visuals.style, p.dark, Modifier.matchParentSize(),
                    if (p.look.iridescent && !preview.visuals.matchTheme) null else tint)
            }
            Box(Modifier.matchParentSize().background(fade))
            Row(
                Modifier.align(Alignment.Center).fillMaxWidth(.8f)
                    .clip(CircleShape).background(iris?.surfaceVariant ?: panel.copy(.75f))
                    .border(.75.dp, rgb(p.text).copy(.12f), CircleShape)
                    .padding(start = 7.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (iris != null) {
                    Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                        IrisProgress(Modifier.matchParentSize(), iris, 30.dp, false, { .52f })
                        StudioIcon(Glyph.PlayArrow, null, Modifier.size(16.dp), iris.primary)
                    }
                } else {
                    Box(Modifier.size(30.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                        StudioIcon(Glyph.PlayArrow, null, Modifier.size(19.dp),
                            if (color.luminance() > .179f) Color.Black else Color.White)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Canvas(Modifier.weight(1f).height(25.dp)) {
                    val count = (size.width / 3.dp.toPx()).toInt().coerceIn(1, 60)
                    for (i in 0 until count) {
                        val t = (i + .5f) / count
                        val x = size.width * t
                        val peak = .10f + .86f * kotlin.math.abs(kotlin.math.sin(7.7f * t)) *
                            (.3f + .7f * kotlin.math.abs(kotlin.math.sin(34.1f * t)))
                        val half = size.height * peak * .5f
                        drawLine(if (t < .56f) color else color.copy(.42f),
                            Offset(x, center.y - half), Offset(x, center.y + half),
                            1.6.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
            if (selected) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(7.dp).size(20.dp)
                        .background(scheme.primary, CircleShape).border(1.dp, scheme.onPrimary.copy(.45f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    StudioIcon(Glyph.Check, null, Modifier.size(16.dp), scheme.onPrimary)
                }
            }
        }
        Column(Modifier.padding(start = 16.dp, top = 2.dp, end = 10.dp, bottom = if (reserveCaption) 11.dp else 14.dp)) {
            Box(Modifier.height(with(LocalDensity.current) { 20.sp.toDp() }), contentAlignment = Alignment.CenterStart) {
                FittedLabel(p.look.title, maximum = 14.sp, minimum = 10.sp,
                    style = TextStyle(color = color, fontFamily = preview.font.family, fontWeight = FontWeight.SemiBold))
            }
            if (reserveCaption) {
                Box(Modifier.height(with(LocalDensity.current) { 14.sp.toDp() }), contentAlignment = Alignment.CenterStart) {
                    p.look.caption?.let { caption ->
                        FittedLabel(caption, maximum = 10.sp, minimum = 7.5.sp,
                            style = TextStyle(color = rgb(p.text).copy(.78f), fontFamily = preview.font.family,
                                fontWeight = FontWeight.Medium))
                    }
                }
            }
        }
    }
}
