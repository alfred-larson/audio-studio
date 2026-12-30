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
    PIXELS(2, StudioLabel("Пиксельные звёзды", "Pixel stars", "Піксельні зорі"), 18, 0xffffff, 0xffffff),
    FIREFLIES(3, StudioLabel("Светлячки", "Fireflies", "Світлячки"), 26, 0x568411, 0xd7ff85),
    BUBBLES(4, StudioLabel("Пузырьки", "Bubbles", "Бульбашки"), 20, 0x266bb2, 0xb9edff),
    COMETS(5, StudioLabel("Кометы", "Comets", "Комети"), 10, 0x5e4abb, 0xc4e4ff);

    val title get() = caption.text
    internal fun rgb(isDark: Boolean) = if (isDark) dark else light
    internal val followsGravity get() = this == SNOW || this == BUBBLES
}

internal class BackgroundParticle(random: Random, index: Int) {
    var x = random.nextFloat()
    var y = random.nextFloat()
    val anchorX = x
    val anchorY = y
    val depth = random.nextFloat()
    var phase = random.nextFloat() * 6.283185f
    var sway = random.nextFloat() * 6.283185f
    var radius = .65f + depth * 1.35f
    var alpha = .31f + depth * .55f
    val crystal = index % 6 == 0
}

/** Positions are normalized, velocities are in dp/s. The shader and Canvas
 * fallback consume the same simulation, including the continuous star pulse. */
internal class ParticlePhysics(val style: ParticleStyle, private val random: Random = Random.Default) {
    @Volatile private var targetX = 0f
    @Volatile private var targetY = 1f
    private var directionX = 0f
    private var directionY = 1f

    val particles = Array(95) { BackgroundParticle(random, it) }

    fun updateDirection(x: Float, y: Float, rotation: Int) {
        val dx: Float
        val dy: Float
        when (rotation) {
            Surface.ROTATION_90 -> { dx = y; dy = x }
            Surface.ROTATION_180 -> { dx = x; dy = -y }
            Surface.ROTATION_270 -> { dx = -y; dy = -x }
            else -> { dx = -x; dy = y }
        }
        val length = sqrt(dx * dx + dy * dy)
        if (!length.isFinite() || length < 1.5f) {
            targetX = 0f
            targetY = .25f
        } else {
            targetX = dx / length
            targetY = dy / length
        }
    }

    fun count(densityPercent: Int) = (style.population * densityPercent * .01f)
        .roundToInt().coerceIn(1, particles.size)

    fun advance(seconds: Float, w: Float, h: Float, count: Int) {
        if (w <= 0f || h <= 0f) return
        val smoothing = 1f - exp(-seconds / .16f)
        directionX += (targetX - directionX) * smoothing
        directionY += (targetY - directionY) * smoothing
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
                    // The slow side-to-side swing and the pulse have independent phases.
                    // Anchor the orbit inside the viewport so a star never teleports.
                    val pulse = .5f - .5f * cos(p.phase)
                    p.radius = .95f + (4.4f + 4.1f * z) * pulse
                    p.alpha = .5f + .5f * pulse
                    p.sway = (p.sway + seconds * (.32f + .20f * z)) % 6.2831855f
                    val dx = min(.22f, (17f + 18f * z) / w)
                    val dy = min(.06f, (1.8f + 2.2f * z) / h)
                    val mx = min(.4f, dx + 8f / w)
                    val my = min(.4f, dy + 8f / h)
                    p.x = mx + p.anchorX * (1f - 2f * mx) + dx * sin(p.sway)
                    p.y = my + p.anchorY * (1f - 2f * my) + dy * sin(2f * p.sway + z * 3f)
                    continue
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
            val mx = (p.radius + 1f) / w
            val my = (p.radius + 1f) / h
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
