package studio.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun StudioMark(modifier: Modifier) {
    val a = LocalAppearance.current
    val brand = if (a.iris) MaterialTheme.colorScheme.primary else if (a.dark) Color.White else Color.Black
    val ink = if (a.iris) MaterialTheme.colorScheme.onPrimary else if (a.dark) Color.Black else Color.White
    Box(modifier.clip(RoundedCornerShape(33)).drawWithCache {
        val heights = floatArrayOf(.16f, .34f, .53f, .25f, .44f, .17f)
        onDrawBehind {
            drawRect(brand)
            for (i in heights.indices) {
                val x = size.width * (.205f + i * .118f)
                val half = size.height * heights[i] / 2
                drawLine(ink, Offset(x, center.y - half), Offset(x, center.y + half), size.width * .062f, StrokeCap.Round)
            }
        }
    })
}

// A stable, per-track sleeve for files that have no embedded artwork. Its paths
// and shaders are rebuilt only when the seed or bounds change.
@Composable
internal fun GeneratedCover(seed: String, modifier: Modifier) {
    val hash = remember(seed) { coverHash(seed) }
    val hue = coverHue(hash)
    if (LocalVisualMode.current.simple) {
        // A flat vinyl sleeve. Its geometry scales from a list thumbnail to
        // the full listening page without shaders, motion or network access.
        val dark = LocalAppearance.current.dark
        val shade = remember(hash, dark) {
            Color.hsl(hue, .45f, if (dark) .20f else .91f) to
                Color.hsl(hue, .64f, if (dark) .81f else .30f)
        }
        Box(modifier.drawWithCache {
            val r = size.minDimension * .36f
            val detailed = r > 38.dp.toPx()
            val groove = lerp(shade.second, shade.first, .24f)
            onDrawBehind {
                drawRect(shade.first)
                drawCircle(shade.second, r)
                if (detailed) {
                    drawCircle(groove, r * .82f, style = Stroke(r * .012f))
                    drawCircle(groove, r * .72f, style = Stroke(r * .012f))
                    drawCircle(groove, r * .62f, style = Stroke(r * .012f))
                }
                drawCircle(shade.first, r * .39f)
                drawCircle(shade.second, r * .10f)
            }
        })
        return
    }
    Box(modifier.drawWithCache {
        val second = (hue + 36f + (hash.ushr(12) % 115)) % 360f
        val dark = Color.hsl(hue, .59f, .18f)
        val ink = Color.hsl(hue, .77f, .52f)
        val glow = Color.hsl(second, .87f, .79f)
        val base = Brush.linearGradient(listOf(dark, ink, glow))
        val r = size.minDimension * .5f
        val focus = Offset(size.width * .5f + r * .33f, size.height * .5f - r * .26f)
        val orb = Brush.radialGradient(listOf(glow, ink, dark), focus - Offset(r * .38f, r * .3f), 1.15f * r)
        val gleam = Brush.linearGradient(listOf(Color.White.copy(.65f), glow.copy(.62f), Color.White.copy(.04f)))
        val turn = hash.ushr(9) % 360f
        val variant = hash.ushr(24) % 4
        onDrawBehind {
            drawRect(base)
            rotate(turn) {
                when (variant) {
                    0 -> {
                        drawCircle(orb, r * .94f, focus)
                        repeat(6) { drawCircle(gleam, (.5f + it * .14f) * r, focus, style = Stroke(r * .018f)) }
                        drawCircle(glow, r * .18f, focus)
                        drawCircle(dark, r * .049f, focus)
                    }
                    1 -> {
                        for (i in 0..6) {
                            val x = (i - 3) * .32f * r
                            val y = cos(i * .83f) * r * .57f
                            drawLine(gleam, center + Offset(x, -r * 1.6f), center + Offset(x, y), r * .254f, StrokeCap.Round)
                            drawLine(dark.copy(.51f), center + Offset(x, y + .34f * r), center + Offset(x, 1.6f * r), r * .254f, StrokeCap.Round)
                        }
                    }
                    2 -> {
                        for (i in 0..7) {
                            rotate(i * 45f) {
                                drawCircle(gleam, r * .48f, focus, style = Stroke(.076f * r))
                            }
                        }
                        drawCircle(orb, r * .42f)
                    }
                    else -> {
                        drawCircle(glow, r * .47f, focus)
                        for (i in 0..6) {
                            val point = center + Offset(r * (i * .23f - .8f), r * (i % 3 + 2.4f) * .22f)
                            drawCircle(lerp(dark, ink, i / 7f), r * (.93f - i * .031f), point)
                            drawCircle(gleam, r * (.93f - i * .031f), point, style = Stroke(r * .012f))
                        }
                    }
                }
            }
        }
    })
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MaterialRecord(modifier: Modifier) {
    val ink = MaterialTheme.colorScheme.primary
    val paper = MaterialTheme.colorScheme.surface
    val disc = MaterialShapes.Cookie12Sided.toShape()
    Box(modifier.drawWithCache {
        val diameter = minOf(size.height * .86f, size.width * .42f)
        val center = Offset(size.width * .72f, size.height * .51f)
        val outline = disc.createOutline(Size(diameter, diameter), layoutDirection, this)
        val groove = Stroke(width = 1.5.dp.toPx())
        val count = (size.width / 11.dp.toPx()).toInt().coerceAtLeast(1)
        val step = size.width / count
        val wave = Path()
        val echo = Path()
        for (i in 0 until count) {
            val x = (i + .5f) * step
            val t = x / size.width
            val swell = sin(t * 3.8 * PI - .75).toFloat()
            val mid = size.height * (.52f - .11f * swell)
            val h = size.height * (.025f + .19f * swell * swell + .08f * cos(39f * t) * cos(39f * t))
            val path = if (t in 0.07f..0.43f) wave else echo
            path.moveTo(x, mid - h)
            path.lineTo(x, mid + h)
        }
        val cap = Stroke(width = step * .7f, cap = StrokeCap.Round)
        onDrawBehind {
            drawPath(echo, ink.copy(alpha = .28f), style = cap)
            drawPath(wave, ink.copy(alpha = .76f), style = cap)
            drawCircle(paper, diameter * .52f, center)
            translate(center.x - diameter / 2f, center.y - diameter / 2f) {
                drawOutline(outline, ink)
            }
            drawCircle(paper, diameter * .36f, center)
            for (i in 0..2) drawCircle(ink.copy(alpha = .48f), diameter * (.224f + i * .048f), center, style = groove)
            drawCircle(ink, diameter * .15f, center)
            drawCircle(paper, diameter * .038f, center)
        }
    })
}

// A record with iridescent grooves and a wave cut into the same coloured sleeve.
@Composable
internal fun RecordIllustration(modifier: Modifier) {
    if (LocalAppearance.current.expressive) {
        MaterialRecord(modifier)
        return
    }
    val primary = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    val dark = LocalAppearance.current.dark
    val vinyl = lerp(primary, Color(0xff100c23), if (dark) .81f else .62f)
    val sheen = lerp(primary, Color.White, if (dark) .06f else .44f)
    Box(modifier.drawWithCache {
        val radius = size.height * .414f
        val c = Offset(size.width * .72f, size.height * .51f)
        val accent = lerp(primary, surface, .34f)
        val halo = Brush.radialGradient(listOf(accent.copy(.55f), primary.copy(.28f), primary.copy(0f)), c, 1.18f * radius)
        val body = Brush.sweepGradient(
            0f to vinyl, .12f to lerp(vinyl, primary, .5f), .22f to vinyl,
            .35f to vinyl, .43f to lerp(vinyl, sheen, .66f), .49f to vinyl, .57f to vinyl,
            .64f to lerp(vinyl, primary, .5f), .78f to vinyl, .85f to vinyl,
            .92f to lerp(vinyl, sheen, .56f), 1f to vinyl, center = c
        )
        val label = Brush.linearGradient(listOf(sheen, primary), c - Offset(radius * .32f, radius * .32f), c + Offset(radius * .3f, radius * .3f))
        val waves = List(19) { band ->
            Path().apply {
                for (i in 0..96) {
                    val x = i / 96f
                    val k = band / 18f
                    val y = .49f + .28f * sin((x * 3.2f + k * .44f) * PI).toFloat() +
                        .06f * sin((x * 5f - k) * PI).toFloat() + (k - .5f) * .16f
                    if (i == 0) moveTo(0f, size.height * y) else lineTo(size.width * x, size.height * y)
                }
            }
        }
        val stroke = Stroke(width = .78.dp.toPx())
        onDrawBehind {
            drawRect(halo)
            for ((i, path) in waves.withIndex()) {
                drawPath(path, primary.copy(.2f + .34f * (i / 18f)), style = stroke)
            }
            drawCircle(vinyl.copy(.09f), radius * 1.02f, c + Offset(0f, radius * .047f))
            drawCircle(body, radius, c)
            drawCircle(sheen.copy(.65f), radius * .988f, c, style = stroke)
            repeat(17) {
                drawCircle(sheen.copy(if (it % 5 == 0) .35f else .15f), radius * (.39f + it * .033f), c, style = stroke)
            }
            drawCircle(label, radius * .335f, c)
            drawCircle(Color.White.copy(.54f), radius * .28f, c, style = stroke)
            drawCircle(vinyl, radius * .063f, c)
            drawCircle(surface, radius * .039f, c)
        }
    })
}
