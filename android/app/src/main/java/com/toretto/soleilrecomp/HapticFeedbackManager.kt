package com.toretto.soleilrecomp

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.InputDevice
import java.util.concurrent.Executors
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
        description = "Impulsos suaves en daño, magia y controles táctiles",
        scale = 0.55f
    ),
    MEDIUM(
        id = "medium",
        shortLabel = "Media",
        title = "Media (Recomendada)",
        description = "Equilibrada para impactos, K.O., magia y táctil",
        scale = 0.80f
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
            values().firstOrNull { it.id == id } ?: MEDIUM
    }
}

class HapticFeedbackManager(context: Context) {

    private val appContext = context.applicationContext
    private val systemVibrator: Vibrator? = resolveSystemVibrator(appContext)

    private val gameAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val vibrationAttributesApi33: VibrationAttributes? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_MEDIA)
                .build()
        } else {
            null
        }

    // Hilo ligero para despachar IPC de vibracion fuera de GLThread y UI
    private val hapticExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SoleilHaptics").apply { isDaemon = true }
    }
    @Volatile
    private var cachedVibrators: List<Vibrator> = emptyList()
    @Volatile
    private var cachedVibratorsMs: Long = 0L

    @Volatile
    var intensity: HapticIntensity = HapticIntensity.MEDIUM

    private var lastHp = -1
    private var lastMaxHp = -1
    private var lastSp = -1
    private var lastSpiritActive = false
    private var lastEnemyHitSeq = -1
    private var lastGodDmgSeq = -1
    private var lastAuxSeq = -1
    private var lastSoleilChargeSeq = -1
    private var lastRoomId = Int.MIN_VALUE
    private var suppressUntilMs = 0L
    private var lastDamagePulseMs = 0L
    private var lastEnemyHitPulseMs = 0L
    private var lastMagicPulseMs = 0L
    private var lastChargePulseMs = 0L
    private var lastLightPulseMs = 0L
    private var lastSoftPulseMs = 0L
    private var lastTouchPulseMs = 0L

    fun isHardwareSupported(): Boolean = collectTargetVibrators().isNotEmpty()

    fun resetContext(suppressMs: Long = 450L) {
        lastHp = -1
        lastMaxHp = -1
        lastSp = -1
        lastSpiritActive = false
        lastEnemyHitSeq = -1
        lastGodDmgSeq = -1
        lastAuxSeq = -1
        lastSoleilChargeSeq = -1
        lastRoomId = Int.MIN_VALUE
        suppressUntilMs = SystemClock.uptimeMillis() + suppressMs
    }

    fun onTelemetrySample(telemetry: Long, roomId: Int, fastForward: Boolean) {
        if (intensity == HapticIntensity.OFF || fastForward) {
            lastHp = -1
            lastMaxHp = -1
            lastSp = -1
            lastSpiritActive = false
            lastEnemyHitSeq = -1
            lastGodDmgSeq = -1
            lastAuxSeq = -1
            lastSoleilChargeSeq = -1
            return
        }

        val isValid = ((telemetry ushr 48) and 1L) != 0L
        if (!isValid) {
            lastHp = -1
            lastMaxHp = -1
            lastSp = -1
            lastSpiritActive = false
            lastEnemyHitSeq = -1
            lastGodDmgSeq = -1
            lastAuxSeq = -1
            lastSoleilChargeSeq = -1
            return
        }

        val curHp = (telemetry and 0xFFFFL).toInt()
        val maxHp = ((telemetry ushr 16) and 0xFFFFL).toInt()
        val rawSp = ((telemetry ushr 32) and 0xFFFFL).toInt()
        val spiritActive = (rawSp and 0x8000) != 0
        val curSp = rawSp and 0x7FFF
        val enemyHitSeq = ((telemetry ushr 49) and 0x1FL).toInt()
        val godDmgSeq = ((telemetry ushr 54) and 0x0FL).toInt()
        val auxSeq = ((telemetry ushr 58) and 0x07L).toInt()
        val soleilChargeSeq = ((telemetry ushr 61) and 0x07L).toInt()
        val now = SystemClock.uptimeMillis()

        if (roomId != lastRoomId || now < suppressUntilMs || lastHp < 0 || lastMaxHp != maxHp) {
            lastRoomId = roomId
            lastHp = curHp
            lastMaxHp = maxHp
            lastSp = curSp
            lastSpiritActive = spiritActive
            lastEnemyHitSeq = enemyHitSeq
            lastGodDmgSeq = godDmgSeq
            lastAuxSeq = auxSeq
            lastSoleilChargeSeq = soleilChargeSeq
            return
        }

        val isSoleil = (maxHp <= 64)
        if (curHp == 0 && lastHp > 0) {
            triggerDeath()
        } else if (curHp < lastHp || (lastGodDmgSeq >= 0 && godDmgSeq != lastGodDmgSeq)) {
            triggerDamage()
        } else if (lastEnemyHitSeq >= 0 && enemyHitSeq != lastEnemyHitSeq) {
            triggerEnemyHit()
        } else if (spiritActive && !lastSpiritActive) {
            // Invocacion inicial de espiritu en Story of Thor
            triggerMagic()
        } else if (spiritActive && lastSp >= 0 && (lastSp - curSp) >= 3) {
            // Accion/hechizo del espiritu en Story of Thor (ignora drenaje pasivo de 1 SP)
            triggerMagic()
        } else if (!spiritActive && lastSp >= 0 && curSp < lastSp) {
            // Lanzamiento de magia en Light Crusader (o accion directa sin espiritu)
            triggerMagic()
        } else if (lastSoleilChargeSeq >= 0 && soleilChargeSeq != lastSoleilChargeSeq) {
            triggerSwordChargeGentle()
        } else if (lastAuxSeq >= 0 && auxSeq != lastAuxSeq) {
            if (isSoleil) {
                triggerLightCut()
            } else {
                triggerMagic()
            }
        } else if (curHp > lastHp) {
            triggerHealOrMagic()
        }

        lastHp = curHp
        lastMaxHp = maxHp
        lastSp = curSp
        lastSpiritActive = spiritActive
        lastEnemyHitSeq = enemyHitSeq
        lastGodDmgSeq = godDmgSeq
        lastAuxSeq = auxSeq
        lastSoleilChargeSeq = soleilChargeSeq
    }

    fun triggerTouchPress() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTouchPulseMs < 35L) return
        lastTouchPulseMs = now
        val durMs = when (level) {
            HapticIntensity.LIGHT -> 18L
            HapticIntensity.MEDIUM -> 26L
            HapticIntensity.STRONG -> 34L
            HapticIntensity.OFF -> return
        }
        vibrateOneShot(durMs, (150f * level.scale).roundToInt().coerceIn(70, 210))
    }

    fun triggerPreviewPulse() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val durMs = (55f + 45f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (240f * level.scale).roundToInt().coerceIn(110, 255))
    }

    private fun triggerDamage() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val now = SystemClock.uptimeMillis()
        if (now - lastDamagePulseMs < 150L) return
        lastDamagePulseMs = now
        val durMs = (52f + 44f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (245f * level.scale).roundToInt().coerceIn(115, 255))
    }

    private fun triggerEnemyHit() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val now = SystemClock.uptimeMillis()
        if (now - lastEnemyHitPulseMs < 95L || now - lastDamagePulseMs < 110L) return
        lastEnemyHitPulseMs = now
        val durMs = (54f + 28f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (235f * level.scale).roundToInt().coerceIn(115, 255))
    }

    private fun triggerMagic() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val now = SystemClock.uptimeMillis()
        if (now - lastMagicPulseMs < 130L) return
        lastMagicPulseMs = now
        val durMs = (50f + 26f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (210f * level.scale).roundToInt().coerceIn(100, 240))
    }

    private fun triggerSwordChargeGentle() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val now = SystemClock.uptimeMillis()
        // Calibrado para motores LRA (Retroid Pocket Classic) y ERM: perceptible y suave
        if (now - lastChargePulseMs < 175L) return
        lastChargePulseMs = now
        val durMs = (32f + 16f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (150f * level.scale).roundToInt().coerceIn(78, 195))
    }

    private fun triggerLightCut() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val now = SystemClock.uptimeMillis()
        if (now - lastLightPulseMs < 95L || now - lastDamagePulseMs < 110L) return
        lastLightPulseMs = now
        val durMs = (42f + 16f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (178f * level.scale).roundToInt().coerceIn(95, 220))
    }

    private fun triggerHealOrMagic() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        val now = SystemClock.uptimeMillis()
        if (now - lastSoftPulseMs < 180L) return
        lastSoftPulseMs = now
        val durMs = (28f + 22f * level.scale).roundToInt().toLong()
        vibrateOneShot(durMs, (175f * level.scale).roundToInt().coerceIn(85, 225))
    }

    private fun triggerDeath() {
        val level = intensity
        if (level == HapticIntensity.OFF) return
        lastDamagePulseMs = SystemClock.uptimeMillis()
        val amp1 = (230f * level.scale).roundToInt().coerceIn(110, 255)
        val amp2 = (255f * level.scale).roundToInt().coerceIn(135, 255)
        val timings = longArrayOf(0L, 75L, 55L, 145L)
        val amps = intArrayOf(0, amp1, 0, amp2)
        hapticExecutor.execute {
            for (vib in getCachedTargetVibrators()) {
                try {
                    val hasAmp = try { vib.hasAmplitudeControl() } catch (_: Throwable) { false }
                    val effect = if (hasAmp) {
                        VibrationEffect.createWaveform(timings, amps, -1)
                    } else {
                        VibrationEffect.createWaveform(timings, -1)
                    }
                    dispatchVibration(vib, effect)
                } catch (_: Throwable) {
                    // Continuar con el siguiente motor disponible
                }
            }
        }
    }

    private fun vibrateOneShot(durationMs: Long, amplitude: Int) {
        val safeDur = durationMs.coerceAtLeast(16L)
        val safeAmp = amplitude.coerceIn(1, 255)
        hapticExecutor.execute {
            for (vib in getCachedTargetVibrators()) {
                try {
                    val hasAmp = try { vib.hasAmplitudeControl() } catch (_: Throwable) { false }
                    val effect = VibrationEffect.createOneShot(
                        safeDur,
                        if (hasAmp) safeAmp else VibrationEffect.DEFAULT_AMPLITUDE
                    )
                    dispatchVibration(vib, effect)
                } catch (_: Throwable) {
                    // Continuar con el siguiente motor disponible
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun dispatchVibration(vib: Vibrator, effect: VibrationEffect) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && vibrationAttributesApi33 != null) {
            vib.vibrate(effect, vibrationAttributesApi33)
        } else {
            vib.vibrate(effect, gameAudioAttributes)
        }
    }

    private fun getCachedTargetVibrators(): List<Vibrator> {
        val now = SystemClock.uptimeMillis()
        if (now - cachedVibratorsMs > 5000L || cachedVibrators.isEmpty()) {
            cachedVibrators = collectTargetVibrators()
            cachedVibratorsMs = now
        }
        return cachedVibrators
    }

    @Suppress("DEPRECATION")
    private fun collectTargetVibrators(): List<Vibrator> {
        val result = ArrayList<Vibrator>(3)
        // 1) Motores de mandos fisicos/integrados (Retroid, Anbernic, Bluetooth)
        try {
            for (deviceId in InputDevice.getDeviceIds()) {
                val dev = InputDevice.getDevice(deviceId) ?: continue
                val sources = dev.sources
                val isGamepad = (sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                if (!isGamepad) continue

                val devVib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vm = dev.vibratorManager
                    if (vm.vibratorIds.isNotEmpty()) vm.defaultVibrator else null
                } else {
                    dev.vibrator
                }
                if (devVib != null && safeHasVibrator(devVib) && result.none { it === devVib }) {
                    result.add(devVib)
                }
            }
        } catch (_: Throwable) {
            // Ignorar si el sistema no permite consultar InputDevice
        }

        // 2) Motor vibrador principal del dispositivo Android
        val sysVib = systemVibrator
        if (sysVib != null && safeHasVibrator(sysVib) && result.none { it === sysVib }) {
            result.add(sysVib)
        }
        return result
    }

    private fun safeHasVibrator(vib: Vibrator): Boolean {
        return try {
            vib.hasVibrator()
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        @Suppress("DEPRECATION")
        private fun resolveSystemVibrator(context: Context): Vibrator? {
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
