package studio.audio

import kotlin.math.PI
import kotlin.math.exp

/** Two travelling currents for Prism and Onyx. Audio drives velocity, so a
 * decaying note cannot pull a fold back to its pre-beat position. */
internal class LiquidMotion {
    private var bass = 0f
    private var shine = 0f
    private var tide = 0.0
    private var light = 0.0

    // The two angles wrap independently. The shaders only use them inside sin/cos.
    val values = FloatArray(4)

    fun advance(dt: Float, speed: Float, audio: FloatArray) {
        if (dt <= 0f) return
        // The renderer has already applied the user's 0..200% response.
        val low = .48f * audio[0] + .40f * audio[6] + .12f * audio[3]
        val high = .42f * audio[1] + .46f * audio[2] + .12f * audio[3]
        val attack = 1f - exp(-dt / .085f)
        val release = 1f - exp(-dt / .29f)
        bass += (low - bass) * if (low > bass) attack else release
        shine += (high - shine) * if (high > shine) attack else release
        // Keep the travel responsive but vary the shape more gradually.
        val ease = 1f - exp(-dt / .16f)
        values[2] += (bass - values[2]) * ease
        values[3] += (shine - values[3]) * ease
        val step = dt * speed
        tide = (tide + step * (2.25f * bass + .32f * shine)) % (2 * PI)
        light = (light + step * (1.80f * shine + .45f * bass)) % (2 * PI)
        values[0] = tide.toFloat()
        values[1] = light.toFloat()
    }
}
