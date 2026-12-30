package studio.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

import kotlin.math.abs
import kotlin.math.max

@Suppress("DEPRECATION")
class PixelHaptics(
    private val view: View,
    private val platform: HapticFeedback,
    private val appEnabled: () -> Boolean
) : HapticFeedback {

    private val context = view.context

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val available = vibrator?.hasVibrator() == true

    private val rich = if (Build.VERSION.SDK_INT >= 31 && available) {
        vibrator?.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
            VibrationEffect.Composition.PRIMITIVE_TICK,
            VibrationEffect.Composition.PRIMITIVE_CLICK
        ) == true
    } else {
        false
    }

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val lightTicks = if (rich && Build.VERSION.SDK_INT >= 31) {
        Array(8) { index ->
            VibrationEffect.startComposition()
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    (0.65f + index * 0.05f).coerceAtMost(1f)
                )
                .compose()
        }
    } else {
        emptyArray()
    }

    private val middleEffects = if (rich && Build.VERSION.SDK_INT >= 31) {
        Array(8) { index ->
            VibrationEffect.startComposition()
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    (0.55f + index * 0.06f).coerceAtMost(1f)
                )
                .compose()
        }
    } else {
        emptyArray()
    }

    private val edgeEffects = if (rich && Build.VERSION.SDK_INT >= 31) {
        Array(8) { index ->
            val strength = (0.32f + index * 0.085f).coerceAtMost(1f)

            VibrationEffect.startComposition()
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_CLICK,
                    strength
                )
                .addPrimitive(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    strength * 0.7f,
                    18
                )
                .compose()
        }
    } else {
        emptyArray()
    }

    private var systemEnabled = true
    private var lastSettingsCheck = -1000L

    private fun allowed(): Boolean {
        if (!appEnabled() || !available || !view.isHapticFeedbackEnabled || !view.isAttachedToWindow) {
            return false
        }

        val now = SystemClock.uptimeMillis()

        if (now - lastSettingsCheck > 1000L) {
            lastSettingsCheck = now
            systemEnabled = try {
                Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
            } catch (_: SecurityException) {
                false
            }
        }

        return systemEnabled
    }

    // Compose also requests feedback on long presses and text selection.
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
        if (allowed()) platform.performHapticFeedback(hapticFeedbackType)
    }

    private fun emit(effect: VibrationEffect?, fallback: Int) {
        if (!allowed()) return

        if (effect == null) {
            feedback(fallback)
            return
        }

        try {
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator?.vibrate(
                    effect,
                    VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_TOUCH)
                        .build()
                )
            } else {
                vibrator?.vibrate(effect, attributes)
            }
        } catch (_: RuntimeException) {
            feedback(fallback)
        }
    }

    private fun feedback(type: Int) {
        if (allowed()) runCatching { view.performHapticFeedback(type) }
    }

    fun frequentTick() {
        if (Build.VERSION.SDK_INT >= 34) {
            feedback(
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            )
            return
        }

        emit(
            lightTicks.getOrNull(2),
            HapticFeedbackConstants.CLOCK_TICK
        )
    }

    fun tick(strength: Float = 0.3f) {
        val index = (strength.coerceIn(0f, 1f) * 7).toInt()

        val fallback = if (Build.VERSION.SDK_INT >= 34) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }

        emit(lightTicks.getOrNull(index), fallback)
    }

    fun middle(strength: Float = 0.5f) {
        val index = (strength.coerceIn(0f, 1f) * 7).toInt()

        val fallback = if (Build.VERSION.SDK_INT >= 34) {
            HapticFeedbackConstants.SEGMENT_TICK
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }

        emit(middleEffects.getOrNull(index), fallback)
    }

    fun edge(strength: Float = 0.5f) {
        val index = (strength.coerceIn(0f, 1f) * 7).toInt()

        emit(edgeEffects.getOrNull(index), HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun click() {
        feedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun success() {
        if (Build.VERSION.SDK_INT >= 30) {
            feedback(HapticFeedbackConstants.CONFIRM)
        } else {
            click()
        }
    }

    fun error() {
        if (Build.VERSION.SDK_INT >= 30) {
            feedback(HapticFeedbackConstants.REJECT)
        } else {
            edge()
        }
    }
}

val LocalPixelHaptics = staticCompositionLocalOf<PixelHaptics> {
    error(appText(R.string.ui_pixelhaptics_is_not_initialized))
}

@Composable
fun rememberPixelHaptics(): PixelHaptics {
    return LocalPixelHaptics.current
}

class SliderHaptics(
    private val haptics: PixelHaptics,
    private val min: Double,
    private val max: Double,
    neutral: Double? = null
) {
    private val range = (max - min).coerceAtLeast(0.000001)

    private val anchors = buildList {
        add(0.5)

        if (neutral != null) {
            val normalized = (neutral - min) / range

            if (normalized > 0.025 && normalized < 0.975 &&
                abs(normalized - 0.5) > 0.025) {
                add(normalized)
            }
        }
    }.toDoubleArray()

    private var previous = Double.NaN
    private var lastTime = 0L
    private var lastContinuous = -1000L
    private var lastSpecialTime = -1000L
    private var edge = 0
    private var anchorLock = -1
    private var speed = 0.0

    private fun normalize(value: Double): Double {
        return ((value - min) / range).coerceIn(0.0, 1.0)
    }

    fun move(oldValue: Double, newValue: Double) {
        val position = normalize(newValue)
        val now = SystemClock.uptimeMillis()

        if (previous.isNaN()) {
            previous = normalize(oldValue)
            lastTime = now - 16
            edge = when {
                previous <= 0.0001 -> -1
                previous >= 0.9999 -> 1
                else -> 0
            }
        }

        val delta = abs(position - previous)

        if (delta < 0.0000001) return

        val dt = max(1L, now - lastTime)
        val instantSpeed = delta * 1000.0 / dt
        speed += (instantSpeed - speed) * 0.35

        val newEdge = when {
            position <= 0.0001 -> -1
            position >= 0.9999 -> 1
            else -> 0
        }

        if (newEdge != 0 && newEdge != edge) {
            val strength = (speed / 1.7).coerceIn(0.08, 1.0).toFloat()

            haptics.edge(strength)

            edge = newEdge
            lastSpecialTime = now
            lastContinuous = now
            previous = position
            lastTime = now
            return
        }

        if (position > 0.02 && position < 0.98) {
            edge = 0
        }

        if (anchorLock >= 0 && abs(position - anchors[anchorLock]) > 0.028) {
            anchorLock = -1
        }

        for (i in anchors.indices) {
            val anchor = anchors[i]

            val crossed = (previous < anchor && position >= anchor) ||
                (previous > anchor && position <= anchor)

            val entered = abs(position - anchor) < 0.004 &&
                abs(previous - anchor) >= 0.004

            if ((crossed || entered) && anchorLock != i && now - lastSpecialTime >= 55) {
                val strength = (speed / 1.6).coerceIn(0.25, 1.0).toFloat()

                haptics.middle(strength)

                anchorLock = i
                lastSpecialTime = now
                lastContinuous = now
                previous = position
                lastTime = now
                return
            }
        }

        if (newEdge == 0 && now - lastContinuous >= 8) {
            haptics.frequentTick()
            lastContinuous = now
        }

        previous = position
        lastTime = now
    }

    fun finish() {
        previous = Double.NaN
        anchorLock = -1
        edge = 0
        speed = 0.0
    }
}
