package studio.audio

import kotlin.math.*

/** Zero-lag L/R correlation and a 45°-rotated display of the outgoing PCM.
 * A mono signal is vertical, inverted channels are horizontal. Work only
 * with centered samples so that a DC offset does not look like a mono mix. */
internal class StereoField {
    val points = FloatArray(2 * 4800)
    var count = 0
        private set
    var correlation = Float.NaN
        private set
    var sideEnergy = Float.NaN
        private set
    private var l2 = 0.0
    private var r2 = 0.0
    private var lr = 0.0
    private var envelope = 0.0

    fun reset() {
        l2 = 0.0
        r2 = 0.0
        lr = 0.0
        count = 0
        envelope = 0.0
        correlation = Float.NaN
        sideEnergy = Float.NaN
    }

    /** Ignore the trigger lead-in. Only the current oscilloscope window
     * contributes to the meter, with a time-based display release. */
    fun update(pcm: FloatArray, frames: Int, dt: Float) {
        if (frames !in 2..minOf(4800, pcm.size / 2) || !dt.isFinite()) return reset()
        val offset = pcm.size - 2 * frames
        var left = 0.0
        var right = 0.0
        for (i in offset until pcm.size step 2) {
            left += pcm[i]
            right += pcm[i + 1]
        }
        if (!left.isFinite() || !right.isFinite()) return reset()
        left /= frames
        right /= frames
        var a = 0.0
        var b = 0.0
        var c = 0.0
        var peak = 0.0
        for (i in 0 until frames) {
            val j = i * 2
            val l = pcm[offset + j] - left
            val r = pcm[offset + j + 1] - right
            a += l * l
            b += r * r
            c += l * r
            val x = .5 * (r - l)
            val y = -.5 * (r + l)
            points[j] = x.toFloat()
            points[j + 1] = y.toFloat()
            peak = max(peak, x * x + y * y)
        }
        val step = dt.toDouble().coerceIn(.001, .2)
        val f = if (l2 + r2 == 0.0) 1.0 else 1.0 - exp(-step / .085)
        l2 += f * (a / frames - l2)
        r2 += f * (b / frames - r2)
        lr += f * (c / frames - lr)
        val power = l2 + r2
        // Do not suggest a useful correlation when one channel is silent.
        correlation = if (minOf(l2, r2) < 1e-8 || minOf(a, b) < frames * 1e-8) Float.NaN
            else (lr / sqrt(l2 * r2)).coerceIn(-1.0, 1.0).toFloat()
        sideEnergy = if (power < 1e-8 || a + b < frames * 1e-8) Float.NaN
            else (.5 - lr / power).coerceIn(0.0, 1.0).toFloat()
        envelope = max(sqrt(peak), envelope * exp(-2.2 * step))
        count = if (peak < 1e-8) 0 else frames * 2
        val scale = .94 / max(.06, envelope)
        for (i in 0 until count) points[i] = (points[i] * scale).toFloat()
    }
}
