package studio.audio

import org.junit.Test

class ArtworkSwipeTests {
    private val songs = listOf("c", "a", "b").map { LibraryTrack(it, it) }

    @Test fun physicalTiltOnlyPreviewsAvailableCoversAndDoesNotTriggerAStep() {
        for (dir in listOf(-1f, 1f)) {
            val peek = coverPeek(0f, dir, true, true)
            check(peek * dir > 0f && coverStep(peek, true) == 0)
            check(coverPeek(dir, -dir, true, true) == dir)
            check(coverPeek(0f, dir, dir < 0f, dir > 0f) == 0f)
            check(coverPeek(.4f * dir, 0f, true, true) == .4f * dir)
        }
    }

    @Test fun transportChangesDirectionWithoutReplayingACompletedSwipe() {
        check(coverEntrance(null, "a", "c", "b", null) == 0f)
        check(coverEntrance("a", "a", "c", "b", null) == 0f)
        check(coverEntrance("c", "a", "c", "b", null) == 1f)
        check(coverEntrance("b", "a", "c", "b", null) == -1f)
        check(coverEntrance("c", "a", "c", "b", "a") == 0f)
        check(coverEntrance("b", "a", "c", "b", "a") == 0f)
        check(coverEntrance("b", "c", "b", "a", null) == 1f)
        check(coverEntrance("c", "b", "a", "c", null) == -1f)
    }

    @Test fun incomingCoverUsesQueueOrderAndDirectionOfPlayback() {
        for (wrap in listOf(false, true)) {
            val left = songs.adjacent("a", forward = false, wrap = wrap)
            val right = songs.adjacent("a", forward = true, wrap = wrap)
            check(left?.uri == "c" && right?.uri == "b")
            check(coverStep(-.2f, hasNext = true) == -1)
            check(coverStep(.2f, hasNext = true) == 1)
            check(coverTravel(-.42f, true, true) == -.42f)
            check(coverTravel(.42f, true, true) == .42f)
        }
    }

    @Test fun aShortOrReversedGestureCanSettleWithoutChangingSongs() {
        for (drag in listOf(-.17f, 0f, .17f)) check(coverStep(drag, true) == 0)
        check(coverTravel(-4f, true, true) == -1f)
        check(coverTravel(4f, true, true) == 1f)
    }

    @Test fun noEmptySleeveAtAnEdgeAndPreviousStillRestartsFirstTrack() {
        check(songs.adjacent("b", forward = true, wrap = false) == null)
        check(coverStep(-.8f, false) == 0)
        check(coverTravel(-1f, true, false) > -COVER_THRESHOLD)
        check(songs.adjacent("c", forward = false, wrap = false) == null)
        check(coverStep(.8f, false) == 1)
        check(coverTravel(1f, false, true) < COVER_THRESHOLD)
        check(songs.adjacent("b", forward = true, wrap = true)?.uri == "c")
        check(songs.adjacent("c", forward = false, wrap = true)?.uri == "b")
    }
}
