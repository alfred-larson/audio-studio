package studio.audio

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Test
import kotlin.math.abs

class ExpressiveThemeTests {
    @Test fun libraryDurationCanBePlacedSeparatelyWithoutLosingMetadata() {
        val track = LibraryTrack("local", "Example.flac", artist = "A · B", seconds = 170)
        check(track.description == "A · B · FLAC")
        check(track.detail == "${track.description} · 2:50")
        check(track.copy(seconds = 0).detail == track.description)
        val bare = track.copy(name = "Unknown", artist = "")
        check(bare.description.isEmpty() && bare.detail == "2:50")
        check(bare.copy(seconds = 0).detail.isEmpty())
    }

    private val amoled = Appearance.defaults().withLook(StudioLook.AMOLED)
    private val iris = Appearance.defaults().withLook(StudioLook.IRIS)
    private val profiles = listOf(amoled, amoled.toggleMode(), iris, iris.toggleMode())

    @Test fun changingLooksAndTurningGlassOnDoNotMixStyles() {
        for (profile in profiles) {
            check(profile.expressive)
            check(profile.copy(buttonRadius = 0, animations = false).expressive)
            check(!profile.copy(liquidGlass = true).expressive)
            for (look in StudioLook.entries) {
                val next = profile.withLook(look)
                check(next.expressive == (look == StudioLook.AMOLED || look == StudioLook.IRIS))
                check(!next.copy(liquidGlass = true).expressive)
            }
        }
    }

    @Test fun bothModesHaveReadableActiveAndInactiveRows() {
        fun contrast(ink: Color, fill: Color) {
            val a = ink.luminance()
            val b = fill.luminance()
            val ratio = (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
            check(ratio >= 4.5f) { "contrast $ratio for $ink on $fill" }
        }
        val trip = Appearance.defaults().withLook(StudioLook.BAD_TRIP).copy(liquidGlass = false)
        for (profile in profiles + listOf(trip, trip.toggleMode())) {
            with(profile.palette.scheme(profile.expressive)) {
                contrast(onPrimary, primary)
                contrast(onPrimaryContainer, primaryContainer)
                contrast(onSecondaryContainer, secondaryContainer)
                if (profile.iris) {
                    contrast(primary, surfaceVariant)
                    contrast(primary, primaryContainer)
                    contrast(onSurface, background)
                    contrast(onTertiary, tertiary)
                    contrast(onTertiaryContainer, tertiaryContainer)
                    contrast(secondary, surfaceContainerHigh)
                }
                for (fill in listOf(surface, surfaceContainerHigh, primaryContainer, secondaryContainer)) {
                    contrast(onSurface, fill)
                    contrast(onSurfaceVariant, fill)
                }
                check(surfaceContainerHigh != secondaryContainer)
                check(primary != primaryContainer)
            }
        }
    }

    @Test fun badTripUsesOneSeamlessPhaseAndReadableTextThroughoutTheCycle() {
        val period = 12.0 * Math.PI / VisualStyle.BAD_TRIP.presets.first().speed
        for (i in 0..256) {
            val phase = tripPhase(period * i / 256.0, .4f, .2f)
            val again = tripPhase(period * (1.0 + i / 256.0), .4f, .2f)
            val difference = abs(again - phase)
            check(minOf(difference, abs(1f - difference)) < .00001f)
            check((tripColor(phase, true).luminance() + .05f) / .05f >= 4.5f)
            check(1.05f / (tripColor(phase, false).luminance() + .05f) >= 4.5f)
        }
    }

    @Test fun irisKeepsTheTwoPosterColorsAndHonorsCustomAccents() {
        val day = iris.toggleMode()
        val nightColors = iris.palette.scheme(true)
        val dayColors = day.palette.scheme(true)
        check(nightColors.background == rgb(0x2a0c36))
        check(dayColors.background == rgb(0xc482ff))
        check(nightColors.primary == rgb(0xcb98ff))
        for (profile in listOf(iris, day)) {
            val custom = profile.palette.copy(accent = 0xd72a62, icons = 0x20aadb).scheme(true)
            check(custom.primary != profile.palette.scheme(true).primary)
            check(custom.secondary != profile.palette.scheme(true).secondary)
        }
    }

    @Test fun motionSpeedChangesSpringPeriodAndOffSnapsToTarget() {
        val standard = studioMotion(true, true, 100).defaultSpatialSpec<Float>() as SpringSpec
        for (speed in listOf(50, 125, 200)) {
            val adjusted = studioMotion(true, true, speed).defaultSpatialSpec<Float>() as SpringSpec
            check(standard.dampingRatio == adjusted.dampingRatio)
            val scale = speed / 100f
            check(abs(adjusted.stiffness / standard.stiffness - scale * scale) < .001f)
        }
        val off = studioMotion(true, false, 100)
        check(off.defaultSpatialSpec<Float>() is SnapSpec)
        check(off.fastEffectsSpec<Float>() is SnapSpec)
        check(off.slowEffectsSpec<Float>() is SnapSpec)
    }
}
