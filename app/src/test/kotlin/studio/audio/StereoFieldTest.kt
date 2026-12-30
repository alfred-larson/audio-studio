package studio.audio

import kotlin.math.*
import kotlin.random.Random

fun main() {
    val field = StereoField()
    val data = FloatArray(5040 * 2)
    fun phase(angle: Double, gain: Double, fps: Int = 120, left: Double = .4, right: Double = .4) {
        for (i in 0 until 4800) {
            val p = (i + 240) * 2
            val theta = i * 2 * PI / 75.0
            data[p] = (.11 + left * sin(theta)).toFloat()
            data[p + 1] = (-.13 + right * gain * sin(theta + angle)).toFloat()
        }
        field.update(data, 4800, 1f / fps)
    }
    for (degrees in 0..360 step 2) {
        field.reset()
        val angle = degrees / 180.0 * PI
        phase(angle, 1.0)
        check(abs(field.correlation - cos(angle)) < 1e-5)
        check(abs(field.sideEnergy - (.5 - .5 * cos(angle))) < 1e-5)
        check(field.count == 9600)
        for (i in 0 until field.count step 2) {
            val x = field.points[i]
            val y = field.points[i + 1]
            check(x * x + y * y <= .884f)
            if (degrees == 0) check(abs(x) < 1e-6f)
            if (degrees == 180) check(abs(y) < 1e-6f)
        }
    }
    field.reset()
    phase(0.0, 0.0)
    check(field.correlation.isNaN() && abs(field.sideEnergy - .5f) < 1e-5)
    phase(PI, 0.0, left = 0.0)
    check(field.correlation.isNaN() && field.sideEnergy.isNaN() && field.count == 0)
    val motion = (listOf(30, 60, 90, 120)).map { fps ->
        field.reset()
        phase(0.0, 1.0, fps)
        repeat(fps / 10) { phase(PI, 1.0, fps) }
        field.correlation
    }
    check(motion.max() - motion.min() < 1e-5)
    field.reset()
    data.fill(Float.NaN, 0, 480)
    phase(0.0, 1.0)
    check(field.correlation == 1f)
    data[data.lastIndex] = Float.POSITIVE_INFINITY
    field.update(data, 4800, .01f)
    check(field.correlation.isNaN() && field.count == 0)
    val random = Random(21)
    for (length in listOf(576, 1152, 2400, 4800)) {
        repeat(30) {
            for (i in data.indices) data[i] = (random.nextFloat() - .5f) * 2f
            field.update(data, length, .02f)
            check(field.count == length * 2 && abs(field.correlation) <= 1f)
            check(field.sideEnergy in 0f..1f)
        }
    }
    field.reset()
    check(field.count == 0 && field.correlation.isNaN())
    println("Stereo phase: 181 angles, DC offsets, single channel, silence, invalid samples, 4 frame rates and trace bounds OK")
}
