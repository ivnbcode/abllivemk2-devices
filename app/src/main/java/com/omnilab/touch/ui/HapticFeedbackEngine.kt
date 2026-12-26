package com.omnilab.touch.ui

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * Tactile Haptic Feedback Engine for OMNI-TOUCH MkII (API 21–35).
 *
 * Provides distinct, realistic physical sensations:
 * - Sonic Strings glissando: velocity-sensitive, bass-to-treble textured micro-pulses with smart throttling
 * - Chord Matrix / Quick Pads: crisp mechanical Omnichord switch click
 * - UI Toggles: subtle tactile tick
 * - Heavy actions (STOP / Panic / Record): firm double-weight confirmation pulse
 */
class HapticFeedbackEngine(context: Context) {

    companion object {
        const val LEVEL_OFF = 0
        const val LEVEL_SOFT = 1
        const val LEVEL_MEDIUM = 2
        const val LEVEL_STRONG = 3

        val LEVEL_NAMES = arrayOf("OFF", "SUAVE", "MEDIO", "FUERTE")
        private const val MIN_STRUM_INTERVAL_MS = 13L
    }

    @Volatile var level: Int = LEVEL_MEDIUM

    private val vibrator: Vibrator?
    private val hasAmplitudeControl: Boolean
    private var lastStrumHapticMs: Long = 0L

    init {
        val vib: Vibrator? = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Exception) {
            null
        }

        vibrator = if (vib != null && vib.hasVibrator()) vib else null
        hasAmplitudeControl = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && vibrator != null) {
            try {
                vibrator.hasAmplitudeControl()
            } catch (_: Exception) {
                false
            }
        } else {
            false
        }
    }

    /**
     * Textured string-pluck pulse scaled by strum velocity and string register (bass warmer, treble crisper).
     */
    fun pluckString(view: View, stringIdx: Int, velocity: Float) {
        if (level == LEVEL_OFF) return
        val now = SystemClock.uptimeMillis()
        if (now - lastStrumHapticMs < MIN_STRUM_INTERVAL_MS) return
        lastStrumHapticMs = now

        val vel = velocity.coerceIn(0.3f, 1.0f)
        // Lower strings (0..5) feel slightly fuller; upper strings (10..15) feel crisper/shorter
        val registerNorm = (stringIdx.coerceIn(0, 15) / 15f)
        val baseDur = when (level) {
            LEVEL_SOFT -> 7L
            LEVEL_STRONG -> 13L
            else -> 10L
        }
        val durationMs = (baseDur + ((1f - registerNorm) * 4f).toLong()).coerceIn(6L, 18L)
        val baseAmp = when (level) {
            LEVEL_SOFT -> 55
            LEVEL_STRONG -> 165
            else -> 105
        }
        val amplitude = (baseAmp * (0.65f + vel * 0.45f)).toInt().coerceIn(24, 255)

        firePulse(view, durationMs, amplitude, predefinedEffect = VibrationEffect.EFFECT_TICK)
    }

    /**
     * Crisp hardware-style click when pressing a chord in the Matrix or Memory Pads.
     */
    fun chordPress(view: View) {
        if (level == LEVEL_OFF) return
        val durationMs = when (level) {
            LEVEL_SOFT -> 11L
            LEVEL_STRONG -> 22L
            else -> 16L
        }
        val amplitude = when (level) {
            LEVEL_SOFT -> 75
            LEVEL_STRONG -> 215
            else -> 145
        }
        firePulse(view, durationMs, amplitude, predefinedEffect = VibrationEffect.EFFECT_CLICK)
    }

    /**
     * Light tactile click for toolbar & drawer controls.
     */
    fun buttonTap(view: View) {
        if (level == LEVEL_OFF) return
        val durationMs = when (level) {
            LEVEL_SOFT -> 8L
            LEVEL_STRONG -> 15L
            else -> 11L
        }
        val amplitude = when (level) {
            LEVEL_SOFT -> 55
            LEVEL_STRONG -> 160
            else -> 105
        }
        firePulse(view, durationMs, amplitude, predefinedEffect = VibrationEffect.EFFECT_TICK)
    }

    /**
     * Firm confirmation pulse for STOP, MIDI Panic, Record toggle, or Progression load.
     */
    fun heavyAction(view: View) {
        if (level == LEVEL_OFF) return
        val durationMs = when (level) {
            LEVEL_SOFT -> 18L
            LEVEL_STRONG -> 34L
            else -> 25L
        }
        val amplitude = when (level) {
            LEVEL_SOFT -> 105
            LEVEL_STRONG -> 255
            else -> 185
        }
        firePulse(view, durationMs, amplitude, predefinedEffect = VibrationEffect.EFFECT_HEAVY_CLICK)
    }

    private fun firePulse(view: View, durationMs: Long, amplitude: Int, predefinedEffect: Int) {
        val vib = vibrator
        if (vib == null) {
            fallbackViewHaptic(view)
            return
        }

        try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && hasAmplitudeControl -> {
                    vib.vibrate(VibrationEffect.createOneShot(durationMs, amplitude))
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    vib.vibrate(VibrationEffect.createPredefined(predefinedEffect))
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                    vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                }
                else -> {
                    @Suppress("DEPRECATION")
                    vib.vibrate(durationMs)
                }
            }
        } catch (_: Exception) {
            fallbackViewHaptic(view)
        }
    }

    private fun fallbackViewHaptic(view: View) {
        val constant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            HapticFeedbackConstants.KEYBOARD_TAP
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        view.performHapticFeedback(constant)
    }
}
