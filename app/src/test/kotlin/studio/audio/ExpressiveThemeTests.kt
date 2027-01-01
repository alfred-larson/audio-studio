package studio.audio

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Test
import kotlin.math.abs

class ExpressiveThemeTests {
    private val amoled = Appearance.defaults().withLook(StudioLook.AMOLED)

    @Test fun changingLooksAndTurningGlassOnDoNotMixStyles() {
        for (profile in listOf(amoled, amoled.toggleMode())) {
            check(profile.expressive)
            check(profile.copy(buttonRadius = 0, animations = false).expressive)
            check(!profile.copy(liquidGlass = true).expressive)
            for (look in StudioLook.entries) {
                val next = profile.withLook(look)
                check(next.expressive == (look == StudioLook.AMOLED))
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
        for (profile in listOf(amoled, amoled.toggleMode())) {
            with(profile.palette.scheme(profile.expressive)) {
                contrast(onPrimary, primary)
                contrast(onPrimaryContainer, primaryContainer)
                contrast(onSecondaryContainer, secondaryContainer)
                for (fill in listOf(surface, surfaceContainerHigh, primaryContainer, secondaryContainer)) {
                    contrast(onSurface, fill)
                    contrast(onSurfaceVariant, fill)
                }
                check(surfaceContainerHigh != secondaryContainer)
                check(primary != primaryContainer)
            }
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
