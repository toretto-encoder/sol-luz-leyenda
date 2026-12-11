package com.toretto.soleilrecomp

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.roundToInt

enum class HapticIntensity(
    val id: String,
    val shortLabel: String,
    val title: String,
    val description: String,
    val scale: Float
) {
    OFF(
        id = "off",
        shortLabel = "Off",
        title = "Desactivada",
        description = "Sin vibración háptica",
        scale = 0f
    ),
    LIGHT(
        id = "light",
        shortLabel = "Suave",
        title = "Suave",
        description = "Impulsos ligeros en daño, magia y controles táctiles",
        scale = 0.45f
    ),
    MEDIUM(
        id = "medium",
        shortLabel = "Media",
        title = "Media (Recomendada)",
        description = "Equilibrada para impactos, K.O., magia y táctil",
        scale = 0.75f
    ),
    STRONG(
        id = "strong",
        shortLabel = "Fuerte",
        title = "Fuerte",
        description = "Respuesta háptica intensa en impactos y K.O.",
        scale = 1.0f
    );

    companion object {
        fun fromId(id: String?): HapticIntensity =
            values().firstOrNull { it.id == id } ?: OFF
    }
}

class HapticFeedbackManager(context: Context) {

    private val vibrator: Vibrator? = resolveVibrator(context.applicationContext)
    private val hasHardwareVibrator: Boolean = try {
        vibrator?.hasVibrator() == true
    } catch (_: Throwable) {
        false
    }
    private val hasAmplitudeControl: Boolean = try {
        hasHardwareVibrator && vibrator?.hasAmplitudeControl() == true
    } catch (_: Throwable) {
        false
    }

    @Volatile
    var intensity: HapticIntensity = HapticIntensity.OFF

    private var lastHp = -1
    private var lastMaxHp = -1
    private var lastSp = -1
    private var lastRoomId = Int.MIN_VALUE
    private var suppressUntilMs = 0L
    private var lastDamagePulseMs = 0L
    private var lastSoftPulseMs = 0L
    private var lastTouchPulseMs = 0L

    fun isHardwareSupported(): Boolean = hasHardwareVibrator

    fun resetContext(suppressMs: Long = 450L) {
        lastHp = -1
        lastMaxHp = -1
        lastSp = -1
        lastRoomId = Int.MIN_VALUE
        suppressUntilMs = SystemClock.uptimeMillis() + suppressMs
    }

    fun onTelemetrySample(telemetry: Long, roomId: Int, fastForward: Boolean) {
        if (intensity == HapticIntensity.OFF || !hasHardwareVibrator || fastForward) {
            lastHp = -1
            lastMaxHp = -1
            lastSp = -1
            return
        }

        val isValid = ((telemetry ushr 48) and 1L) != 0L
        if (!isValid) {
            lastHp = -1
            lastMaxHp = -1
            lastSp = -1
            return
        }

        val curHp = (telemetry and 0xFFFFL).toInt()
        val maxHp = ((telemetry ushr 16) and 0xFFFFL).toInt()
        val curSp = ((telemetry ushr 32) and 0xFFFFL).toInt()
        val now = SystemClock.uptimeMillis()

        if (roomId != lastRoomId || now < suppressUntilMs || lastHp < 0 || lastMaxHp != maxHp) {
            lastRoomId = roomId
            lastHp = curHp
            lastMaxHp = maxHp
            lastSp = curSp
            return
        }

        if (curHp == 0 && lastHp > 0) {
            triggerDeath()
        } else if (curHp < lastHp) {
            triggerDamage()
        } else if (curHp > lastHp) {
            triggerHealOrMagic()
        } else if (lastSp >= 0 && curSp < lastSp && (lastSp - curSp) >= 2) {
            triggerHealOrMagic()
        }

        lastHp = curHp
        lastMaxHp = maxHp
        lastSp = curSp
    }

    fun triggerTouchPress() {
        val level = intensity
        if (level == HapticIntensity.OFF || !hasHardwareVibrator) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTouchPulseMs < 28L) return
        lastTouchPulseMs = now
        val durMs = when (level) {
            HapticIntensity.LIGHT -> 9L
            HapticIntensity.MEDIUM -> 12L
            HapticIntensity.STRONG -> 15L
            HapticIntensity.OFF -> return
        }
        vibrateOneShot(durMs, (95f * level.scale).roundToInt().coerceIn(28, 130))
    }

    fun triggerPreviewPulse() {
        val level = intensity
        if (level == HapticIntensity.OFF || !hasHardwareVibrator) return
        val durMs = (24f + 14f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (210f * level.scale).roundToInt().coerceIn(60, 255))
    }

    private fun triggerDamage() {
        val level = intensity
        if (level == HapticIntensity.OFF || !hasHardwareVibrator) return
        val now = SystemClock.uptimeMillis()
        if (now - lastDamagePulseMs < 140L) return
        lastDamagePulseMs = now
        val durMs = (26f + 16f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (220f * level.scale).roundToInt().coerceIn(70, 255))
    }

    private fun triggerHealOrMagic() {
        val level = intensity
        if (level == HapticIntensity.OFF || !hasHardwareVibrator) return
        val now = SystemClock.uptimeMillis()
        if (now - lastSoftPulseMs < 180L) return
        lastSoftPulseMs = now
        val durMs = (14f + 8f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (135f * level.scale).roundToInt().coerceIn(45, 190))
    }

    private fun triggerDeath() {
        val level = intensity
        if (level == HapticIntensity.OFF || !hasHardwareVibrator) return
        val now = SystemClock.uptimeMillis()
        lastDamagePulseMs = now
        val amp1 = (210f * level.scale).roundToInt().coerceIn(75, 255)
        val amp2 = (255f * level.scale).roundToInt().coerceIn(95, 255)
        try {
            val vib = vibrator ?: return
            val effect = if (hasAmplitudeControl) {
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 48L, 45L, 90L),
                    intArrayOf(0, amp1, 0, amp2),
                    -1
                )
            } else {
                VibrationEffect.createWaveform(longArrayOf(0L, 48L, 45L, 90L), -1)
            }
            vib.vibrate(effect)
        } catch (_: Throwable) {
            // Ignorar si el dispositivo restringe vibracion en modo ahorro
        }
    }

    private fun vibrateOneShot(durationMs: Long, amplitude: Int) {
        val vib = vibrator ?: return
        try {
            val amp = if (hasAmplitudeControl) amplitude.coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE
            vib.vibrate(VibrationEffect.createOneShot(durationMs.coerceAtLeast(6L), amp))
        } catch (_: Throwable) {
            // Ignorar si el dispositivo restringe vibracion
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        private fun resolveVibrator(context: Context): Vibrator? {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    manager?.defaultVibrator
                } else {
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
            } catch (_: Throwable) {
                null
            }
        }
    }
}
