package studio.audio

import androidx.compose.ui.unit.IntOffset
import org.junit.Test
import kotlin.math.abs

class PanelEntryTest {
    @Test fun everyCurveStartsAndFinishesExactlyOnTheAnchors() {
        for (curve in PanelCurve.entries) {
            check(curve.transform(-.5f) == 0f && curve.transform(0f) == 0f)
            check(curve.transform(1f) == 1f && curve.transform(1.3f) == 1f)
            val samples = List(1001) { curve.transform(it / 1000f) }
            check(samples.all { it in 0f..1.3f }) { curve.name }
            check(samples.zipWithNext().all { (a, b) -> abs(b - a) < .02f })
        }
    }

    @Test fun noAnimationQueueAfterAFlingOrReversal() {
        val sequence = EntrySequence()
        check(sequence.delay(50, false, 1000, 60) == 0)
        check(sequence.delay(51, false, 1020, 60) == 40)
        for (i in 52..100) check(sequence.delay(i, false, 1020, 60) <= 120)
        check(sequence.delay(99, true, 1040, 60) == 0)
        check(sequence.delay(98, true, 1300, 60) == 0)
        check(sequence.delay(10, true, 1300, 60) == 0)
        check(sequence.delay(9, true, 1300, 0) == 0)
    }

    @Test fun directionsUseCardIndexAndScrollDirection() {
        check(PanelEntry().direction == PanelDirection.SCROLL)
        check(PanelDirection.ALTERNATE.axis(0, false) == IntOffset(-1, 0))
        check(PanelDirection.ALTERNATE.axis(1, false) == IntOffset(1, 0))
        check(PanelDirection.SCROLL.axis(0, false) == IntOffset(0, 1))
        check(PanelDirection.SCROLL.axis(1, true) == IntOffset(0, -1))
    }

    @Test fun aNewEdgeWinsOverThePreviousSwipeEvenWithContentPadding() {
        check(entersFromTop(-120, 10, -24, 680, false))
        check(!entersFromTop(645, 815, -24, 680, true))
        for (direction in listOf(true, false)) {
            check(entersFromTop(70, 190, -24, 680, direction) == direction)
            check(entersFromTop(-300, 1280, -24, 680, direction) == direction)
        }
    }

    @Test fun verticalMotionCannotOpenLargeGapsOrOverlapSettledNeighbours() {
        val distance = verticalEntryDistance(12)
        check(distance * .4f == 12f)
        for (curve in PanelCurve.entries) for (i in 0..1000) {
            val px = distance * (1f - curve.transform(i / 1000f))
            check(px in -9f..30f)
        }
    }

    @Test fun aFlingCompletesTheEntryByTheFirstThirdOfTheViewport() {
        check(remainingEntryMotion(0f, 0f) == 0f)
        check(remainingEntryMotion(-20f, 720f) == 1f)
        check(remainingEntryMotion(120f, 720f) == .5f)
        check(remainingEntryMotion(240f, 720f) == 0f)
        check(remainingEntryMotion(7000f, 720f) == 0f)
        val values = (0..720).map { remainingEntryMotion(it.toFloat(), 720f) }
        check(values.zipWithNext().all { (a, b) -> a >= b && a - b < .01f })
    }
}
