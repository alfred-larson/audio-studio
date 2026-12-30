package studio.audio

import android.view.Surface
import kotlin.math.*
import kotlin.random.Random

enum class ParticleStyle(
    internal val code: Int, private val caption: StudioLabel, internal val population: Int,
    private val light: Int, private val dark: Int
) {
    SNOW(0, StudioLabel("Снег", "Snow", "Сніг"), 38, 0x506689, 0xffffff),
    STARS(1, StudioLabel("Звёзды", "Stars", "Зорі"), 28, 0x59449d, 0xffffff),
    PIXELS(2, StudioLabel("Пиксельные звёзды", "Pixel stars", "Піксельні зорі"), 10, 0xffffff, 0xffffff),
    FIREFLIES(3, StudioLabel("Светлячки", "Fireflies", "Світлячки"), 26, 0x568411, 0xd7ff85),
    BUBBLES(4, StudioLabel("Пузырьки", "Bubbles", "Бульбашки"), 20, 0x266bb2, 0xb9edff),
    COMETS(5, StudioLabel("Кометы", "Comets", "Комети"), 10, 0x5e4abb, 0xc4e4ff);

    val title get() = caption.text
    internal fun rgb(isDark: Boolean) = if (isDark) dark else light
    internal val followsGravity get() = this == SNOW || this == BUBBLES
}

/** Six original 9 x 9 silhouettes. Each row is mirrored about both axes.
 * Three bits store the number of lit cells from the centre to one edge.
 * Both the GL and Canvas paths read these masks at a fixed pixel pitch. */
internal object PixelStar {
    private fun rows(vararg cells: Int): Int =
        cells.foldIndexed(0) { i, bits, width -> bits or (width shl (i * 3)) }

    val frames = intArrayOf(
        rows(1), rows(2, 1), rows(3, 1, 1),
        rows(4, 1, 1, 1), rows(4, 2, 1, 1), rows(5, 2, 1, 1, 1)
    )
    fun row(frame: Int, y: Int) = (frames[frame] ushr (3 * abs(y))) and 7
}

internal class BackgroundParticle(random: Random, index: Int) {
    var x = random.nextFloat()
    var y = random.nextFloat()
    val flightX = if (index % 2 == 0) 1f else -1f
    val flightY = if (index % 3 == 0) 1f else -1f
    var starFrame = 0
    val depth = random.nextFloat()
    var phase = random.nextFloat() * 6.283185f
    var sway = random.nextFloat() * 6.283185f
    var radius = .65f + depth * 1.35f
    var alpha = .31f + depth * .55f
    val crystal = index % 6 == 0
}

/** One immutable sample in screen coordinates for both particles and glass.
 * The heading of the phone in the room never enters this calculation. */
internal class ScreenGravity private constructor(
    val downX: Float, val downY: Float, val side: Float, val pitch: Float
) {
    companion object {
        val Upright = ScreenGravity(0f, 1f, 0f, 0f)

        private fun ramp(value: Float, start: Float, end: Float): Float {
            val t = ((abs(value) - start) / (end - start)).coerceIn(0f, 1f)
            return sign(value) * t * t * (3f - 2f * t)
        }

        fun from(x: Float, y: Float, z: Float, rotation: Int): ScreenGravity {
            val length = sqrt(x * x + y * y + z * z)
            if (!length.isFinite() || length < 1.5f) return Upright
            val dx: Float
            val dy: Float
            when (rotation) {
                Surface.ROTATION_90 -> { dx = y; dy = x }
                Surface.ROTATION_180 -> { dx = x; dy = -y }
                Surface.ROTATION_270 -> { dx = -y; dy = -x }
                else -> { dx = -x; dy = y }
            }
            val plane = sqrt(dx * dx + dy * dy)
            // Below 4° of roll, leave the panel still. A nearly horizontal
            // phone has too little projected gravity for a reliable side.
            val side = ramp(dx / length, .06976f, .64279f) * ramp(plane, 1.5f, 3f)
            // Pitch is intentionally subtle, and only active at 65°–82°
            // from upright. The centre of the card stays at the same height.
            val pitch = -.4f * ramp(z / length, .90631f, .99027f)
            return if (plane < 1.5f) ScreenGravity(0f, .25f, 0f, pitch)
            else ScreenGravity(dx / plane, dy / plane, side, pitch)
        }
    }
}

/** Positions are normalized, velocities are in dp/s. The shader and Canvas
 * fallback consume the same simulation and star frames. */
internal class ParticlePhysics(val style: ParticleStyle, private val random: Random = Random.Default) {
    private var directionX = 0f
    private var directionY = 1f

    val particles = Array(95) { index ->
        BackgroundParticle(random, index).apply {
            if (style == ParticleStyle.PIXELS) radius = 4.5f * (.45f + depth * .59f)
        }
    }

    fun count(densityPercent: Int) = (style.population * densityPercent * .01f)
        .roundToInt().coerceIn(1, particles.size)

    fun advance(seconds: Float, w: Float, h: Float, count: Int, gravity: ScreenGravity = ScreenGravity.Upright) {
        if (w <= 0f || h <= 0f) return
        val smoothing = 1f - exp(-seconds / .16f)
        directionX += (gravity.downX - directionX) * smoothing
        directionY += (gravity.downY - directionY) * smoothing
        for (index in 0 until count) {
            val p = particles[index]
            val z = p.depth
            val rate = when (style) {
                ParticleStyle.STARS -> 1.3f + 1.45f * z
                ParticleStyle.PIXELS -> 1.05f + .64f * z
                ParticleStyle.FIREFLIES -> .64f + .62f * z
                else -> .76f + .36f * z
            }
            p.phase = (p.phase + seconds * rate) % 6.2831855f
            val wave = sin(p.phase)
            val vx: Float
            val vy: Float
            when (style) {
                ParticleStyle.SNOW -> {
                    val speed = 21f + z * 43f
                    val drift = wave * 6.5f
                    vx = speed * directionX + drift * directionY
                    vy = speed * directionY - drift * directionX
                }
                ParticleStyle.STARS -> {
                    val light = .5f + .5f * wave
                    val pulse = light * light * light
                    p.radius = (2.6f + z * 6.4f) * (.52f + .83f * pulse)
                    p.alpha = .19f + .77f * pulse
                    vx = .4f + 1.2f * z
                    vy = -.32f + wave * .6f
                }
                ParticleStyle.PIXELS -> {
                    // Flight and twinkling run on separate clocks. A star keeps
                    // its own pixel size and lights different cells on that grid.
                    val pulse = .5f - .5f * cos(p.phase)
                    p.starFrame = (pulse * PixelStar.frames.lastIndex).roundToInt()
                    p.alpha = .56f + .44f * pulse
                    p.sway = (p.sway + seconds * (.61f + .32f * z)) % 6.2831855f
                    vx = p.flightX * (11f + 9f * z) + (22f + 21f * z) * cos(p.sway)
                    vy = p.flightY * (6f + 9f * z) + (5f + 6f * z) * sin(p.sway * 2f + z * 4f)
                }
                ParticleStyle.FIREFLIES -> {
                    val glow = .5f + .5f * sin(2f * p.phase + z * 4f)
                    p.radius = 3.2f + 3.7f * z + 2.1f * glow
                    p.alpha = .21f + .76f * glow
                    vx = (9f + z * 14f) * (wave + .43f * sin(3f * p.phase))
                    vy = -3f + (7f + z * 9f) * cos(2f * p.phase + z)
                }
                ParticleStyle.BUBBLES -> {
                    val rise = 12f + 31f * z
                    p.radius = 3f + z * 6.6f + .35f * wave
                    p.alpha = .40f + z * .50f
                    vx = -rise * directionX + wave * 9f * directionY
                    vy = -rise * directionY - wave * 9f * directionX
                }
                ParticleStyle.COMETS -> {
                    val speed = 62f + 112f * z
                    p.radius = 7f + z * 9f
                    p.alpha = (.45f + z * .47f) * (.82f + wave * .18f)
                    vx = .6f * speed
                    vy = .8f * speed
                }
            }
            p.x += vx * seconds / w
            p.y += vy * seconds / h
            val margin = p.radius + if (style == ParticleStyle.PIXELS) 2.5f else 1f
            val mx = margin / w
            val my = margin / h
            if (style == ParticleStyle.PIXELS) {
                // Wrap off-screen, preserving the other axis, size and phase.
                if (p.x > 1f + mx) p.x -= 1f + 2f * mx
                if (p.x < -mx) p.x += 1f + 2f * mx
                if (p.y > 1f + my) p.y -= 1f + 2f * my
                if (p.y < -my) p.y += 1f + 2f * my
                continue
            }
            when {
                p.y > 1f + my || p.y < -my -> {
                    p.y = if (p.y > 1f) -my else 1f + my
                    p.x = random.nextFloat()
                }
                p.x > 1f + mx || p.x < -mx -> {
                    p.x = if (p.x > 1f) -mx else 1f + mx
                    p.y = random.nextFloat()
                }
            }
        }
    }
}
