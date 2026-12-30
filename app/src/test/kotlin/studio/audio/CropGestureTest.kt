package studio.audio

import kotlin.math.*
import kotlin.random.Random

fun main() {
    check(strokeDirection(0f, 0f, 10f) == StrokeDirection.WAIT)
    for (delta in listOf(14f, 63f, -21f, -670f)) {
        check(strokeDirection(5f, delta, 10f) == StrokeDirection.VERTICAL)
        check(strokeDirection(delta, 5f, 10f) == StrokeDirection.HORIZONTAL)
        check(strokeDirection(delta, delta, 10f) == StrokeDirection.VERTICAL)
    }
    fun hit(x: Float) = CropGesture(CutRange(1000, 9000), 10000, x, 500f, 20f)
    check(hit(250f).grab == CropGrab.CLIP)
    check(hit(250f).drag(270f) == CutRange(1400, 9400))
    check(hit(250f).drag(270f) { 1500L } == CutRange(1500, 9500))
    check(hit(250f).drag(270f) { 3500L } == CutRange(2000, 10000))
    check(hit(250f).drag(-200f) == CutRange(0, 8000))
    check(hit(250f).outsideTap() == hit(250f).selection)
    check(hit(45f).grab == CropGrab.START && hit(45f).drag(65f) == CutRange(1400, 9000))
    check(hit(445f).grab == CropGrab.END && hit(445f).drag(430f) == CutRange(1000, 8700))
    check(hit(60f).drag(590f) == CutRange(8760, 9000))
    check(hit(455f).drag(1f) == CutRange(1000, 1240))
    check(hit(45f).outsideTap() == hit(45f).selection)
    check(hit(23f).outsideTap() == CutRange(460, 9000))
    check(hit(480f).outsideTap() == CutRange(1000, 9600))
    check(CropGesture(CutRange(0, 1), 1, 200f, 500f, 20f).drag(0f) == CutRange(0, 1))

    val random = Random(35)
    repeat(40_000) {
        val n = random.nextLong(240, 536_870_912)
        val a = random.nextLong(n - 239)
        val b = random.nextLong(a + 240, n + 1)
        val gesture = CropGesture(CutRange(a, b), n, random.nextFloat() * 1110, 1110f, 35f)
        val x = random.nextFloat() * 1550f - 170f
        val changed = gesture.drag(x)
        val tapped = gesture.outsideTap()
        for (next in listOf(changed, tapped)) {
            check(next.start in 0..n && next.end in 0..n && next.length >= MIN_CUT_FRAMES)
            when (gesture.grab) {
                CropGrab.START -> check(next.end == b)
                CropGrab.END -> check(next.start == a)
                CropGrab.CLIP -> check(next.length == b - a)
            }
        }
        check(gesture.frame(x) in 0..n)
    }
    println("Trim gestures: vertical axis, taps, grip offsets, beat snapping and 40,000 ranges with exact opposite edge OK")
}
