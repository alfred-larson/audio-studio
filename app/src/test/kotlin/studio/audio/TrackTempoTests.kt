package studio.audio

import java.io.File
import org.junit.Test

class TrackTempoTests {
    @Test fun labelUsesSourceSpeedWithoutChangingGrid() {
        val grid = BeatGrid(200.0, 300.0)
        for ((speed, expected) in listOf(
            .25 to "50.0", .75 to "150.0", .825 to "165.0",
            1.0 to "200.0", 1.25 to "250.0", 2.0 to "400.0"
        )) {
            check(bpmNumber(bpmTenths(grid.bpm, speed)!!) == expected)
        }
        check(grid.bpm == 200.0 && grid.anchor == 300.0)
        check(bpmNumber(bpmTenths(123.5, 1.0)!!) == "123.5")
        check(bpmNumber(bpmTenths(320.0, 2.0)!!) == "640.0")
        check(bpmTenths(null, 1.0) == null)
        check(bpmTenths(Double.NaN, 1.0) == null)
        check(bpmTenths(0.0, 1.0) == null)
        val curve = SpeedSweep(.75, 1.25, 4.0, false)
        val values = listOf(0L, 2L, 4L).map {
            bpmTenths(grid.bpm, curve.rateAt(curve.phaseAt(it * SAMPLE_RATE)))
        }
        check(values == listOf(1500, 2500, 1500))
    }

    @Test fun repeatedDecoderProgressDoesNotRestartAnalysis() {
        fun stage(s: Long, growing: Boolean) = tempoStage(s * SAMPLE_RATE, growing)
        check(stage(3, false) == 0)
        check(stage(4, false) == Int.MAX_VALUE)
        check(stage(7, true) == 0)
        check(stage(8, true) > 0)
        check((0L..300L).map { stage(it, true) }.distinct().size == 4)
        check(stage(12, false) != stage(12, true))
    }

    @Test fun sameMusicSharesTempoBetweenImportsButNotNamesakes() {
        val original = AudioSource("name", File("A"), File("A.f32"), 1440000L, floatArrayOf(.1f, -.3f, .8f))
        val copy = original.copy(name = "copy", pcm = File("B.f32"), waveform = original.waveform.copyOf())
        check(original.tempoKey() == copy.tempoKey())
        check(original.tempoKey() != original.copy(frames = original.frames + 1L).tempoKey())
        check(original.tempoKey() != original.copy(waveform = floatArrayOf(.1f, -.4f, .8f)).tempoKey())
    }
}
