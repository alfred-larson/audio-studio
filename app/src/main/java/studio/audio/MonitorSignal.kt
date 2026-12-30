package studio.audio

import kotlin.math.*

// Last output samples, not the pre-rendered source. The leading 5 ms let us
// align to a rising zero crossing without holding audio back.
internal class MonitorSignal(val millis: Int) {
    companion object {
        const val LEAD = SAMPLE_RATE / 200
        const val MAX_POINTS = 1440
    }

    val frames = millis * (SAMPLE_RATE / 1000)
    val pcm = FloatArray((frames + LEAD) * 2)
    val levels = FloatArray(2)
    val held = FloatArray(2)
    private val hold = FloatArray(2)
    private var envelope = 0f
    private var start = LEAD
    private var gain = 1f
    val left = FloatArray(4 * (MAX_POINTS - 1))
    val right = FloatArray(left.size)

    fun reset() {
        pcm.fill(0f)
        levels.fill(0f)
        held.fill(0f)
        hold.fill(0f)
        envelope = 0f
        gain = 1f
        start = LEAD
    }

    fun update(dt: Float) {
        var loudest = 0f
        var trigger = 0
        for (ch in 0..1) {
            var peak = 0f
            for (i in ch until pcm.size step 2) peak = max(peak, abs(pcm[i]))
            if (peak > loudest) {
                loudest = peak
                trigger = ch
            }
            // Level meters always show the true signal, before visual gain.
            val target = (1f + 20f * log10(peak.coerceAtLeast(.001f)) / 54f).coerceIn(0f, 1f)
            levels[ch] = max(target, levels[ch] - dt * .9f)
            if (target >= held[ch]) {
                held[ch] = target
                hold[ch] = .28f
            } else if (hold[ch] > 0) {
                hold[ch] -= dt
            } else {
                held[ch] = max(levels[ch], held[ch] - dt * .6f)
            }
        }
        // Fast attack and a slow return keep the trace legible on quiet masters.
        envelope = max(loudest, envelope * exp(-dt * 2.4f))
        gain = .91f / envelope.coerceAtLeast(.08f)
        start = LEAD
        for (i in LEAD downTo 1) {
            val p = i * 2 + trigger
            if (pcm[p - 2] <= 0f && pcm[p] > 0f) {
                start = i
                break
            }
        }
    }

    // Reuse a pair of line buffers. Average adjacent samples when a long
    // window has more detail than the available horizontal pixels.
    fun trace(width: Float, height: Float, stereo: Boolean): Int {
        val points = minOf(frames, MAX_POINTS, width.roundToInt().coerceAtLeast(2))
        val center = height * .5f
        val scale = center * gain
        var x = 0f
        var l = center
        var r = center
        var index = start * 2
        val dx = width / (points - 1)
        for (i in 0 until points) {
            val end = 2 * (start + (i + 1) * frames / points)
            val factor = scale * 2 / (end - index)
            var a = 0f
            var b = 0f
            while (index < end) {
                a += pcm[index++]
                b += pcm[index++]
            }
            val nextX = i * dx
            val nextL = center - (if (stereo) a else (a + b) * .5f) * factor
            val nextR = center - b * factor
            if (i > 0) {
                val k = 4 * (i - 1)
                left[k] = x
                left[k + 1] = l
                left[k + 2] = nextX
                left[k + 3] = nextL
                if (stereo) {
                    right[k] = x
                    right[k + 1] = r
                    right[k + 2] = nextX
                    right[k + 3] = nextR
                }
            }
            x = nextX
            l = nextL
            r = nextR
        }
        return (points - 1) * 4
    }
}
