package studio.audio

import org.junit.Test

class PlaybackRequestTest {
    @Test fun preparingForEditingDoesNotCreateMediaControls() {
        val open = PlaybackRequest(autoStart = false, sleepGeneration = 0)
        check(!open.autoStart && !open.paused)
        check(!open.pause().paused)
        check(open.resume(0).pause().paused)
    }

    @Test fun pausingDuringBufferingKeepsControlsWithoutAutoplay() {
        val play = PlaybackRequest(autoStart = true, sleepGeneration = 3)
        val pending = play.pause().pause()
        check(pending.paused && !pending.autoStart)
        check(!pending.permitted(3) && !pending.permitted(4))
        val resume = pending.resume(4)
        check(!resume.paused && resume.autoStart)
        check(!resume.permitted(3) && resume.permitted(4))
    }
}
