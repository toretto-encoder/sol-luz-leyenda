package com.toretto.soleilrecomp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Sintetizador ligero offline de timbre cristalino de trofeo (estilo PlayStation)
 * sin dependencias externas ni archivos de audio con copyright.
 */
object AchievementSoundPlayer {

    private const val SAMPLE_RATE = 44100
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "AchievementChime").apply { isDaemon = true }
    }

    @Volatile
    private var cachedPcm: ShortArray? = null

    fun playTrophyChime() {
        executor.execute {
            try {
                val pcm = cachedPcm ?: buildTrophyChimePcm().also { cachedPcm = it }
                val byteCount = pcm.size * 2
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(byteCount)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(minBuf)
                    .build()

                try {
                    track.write(pcm, 0, pcm.size)
                    track.play()
                    val durationMs = (pcm.size * 1000L) / SAMPLE_RATE + 80L
                    Thread.sleep(durationMs)
                } finally {
                    try {
                        track.stop()
                    } catch (_: Throwable) {
                    }
                    track.release()
                }
            } catch (_: Throwable) {
                // Nunca interrumpir el juego si el dispositivo rechaza un AudioTrack simultáneo
            }
        }
    }

    /**
     * Genera un acorde cristalino de 0,78 s tipo trofeo:
     * - Toque 1 (0,00 s): campana limpia Mi5 (659,25 Hz) + armónico Mi6
     * - Toque 2 (0,12 s): tríada brillante ascendente Si5 (987,77 Hz) + Mi6 (1318,51 Hz) + Sol#6 (1661,22 Hz)
     */
    private fun buildTrophyChimePcm(): ShortArray {
        val totalSamples = (SAMPLE_RATE * 0.78).toInt()
        val out = ShortArray(totalSamples)
        val twoPi = 2.0 * PI

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / SAMPLE_RATE.toDouble()
            var sample = 0.0

            // Nota 1: campana inicial suave (Mi5 + octava)
            if (t < 0.36) {
                val attack1 = (t / 0.006).coerceAtMost(1.0)
                val decay1 = exp(-t * 11.0)
                val env1 = attack1 * decay1
                sample += env1 * (
                    0.55 * sin(twoPi * 659.25 * t) +
                    0.28 * sin(twoPi * 1318.51 * t) +
                    0.12 * sin(twoPi * 1975.53 * t)
                )
            }

            // Nota 2: acorde de trofeo cristalino (0,115 s en adelante)
            val t2 = t - 0.115
            if (t2 >= 0.0) {
                val attack2 = (t2 / 0.008).coerceAtMost(1.0)
                val decay2 = exp(-t2 * 5.2)
                val shimmer = 1.0 + 0.05 * sin(twoPi * 14.0 * t2)
                val env2 = attack2 * decay2 * shimmer
                sample += env2 * (
                    0.42 * sin(twoPi * 987.77 * t2) +   // Si5
                    0.38 * sin(twoPi * 1318.51 * t2) +  // Mi6
                    0.26 * sin(twoPi * 1661.22 * t2) +  // Sol#6
                    0.12 * sin(twoPi * 2637.02 * t2)    // brillo agudo Mi7
                )
            }

            // Fade-out final suave en los últimos 30 ms
            val tail = (totalSamples - 1 - i).toDouble() / (SAMPLE_RATE * 0.03)
            if (tail < 1.0) {
                sample *= tail.coerceAtLeast(0.0)
            }

            val scaled = (sample * 13500.0).toInt().coerceIn(-32767, 32767)
            out[i] = scaled.toShort()
        }
        return out
    }
}
