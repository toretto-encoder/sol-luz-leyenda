package com.toretto.soleilrecomp

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Reproductor de música ambiental del Launcher («La Trinidad Dorada»)
 * con bucle infinito y fundido suave (fade-in / fade-out) al entrar y salir de los juegos.
 */
class LauncherMusicPlayer(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "soleil_recomp_prefs"
        private const val KEY_ENABLED = "launcher_music_enabled"
        private const val TARGET_VOLUME = 0.65f
        private const val FADE_IN_MS = 650L
        private const val FADE_OUT_MS = 400L
        private const val FADE_TICK_MS = 25L
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())

    var isEnabled: Boolean = prefs.getBoolean(KEY_ENABLED, true)
        private set

    private var player: MediaPlayer? = null
    private var currentVolume: Float = 0f
    private var launcherActive: Boolean = false
    private var appInForeground: Boolean = false
    private var fadeRunnable: Runnable? = null

    fun toggleEnabled(): Boolean {
        isEnabled = !isEnabled
        prefs.edit().putBoolean(KEY_ENABLED, isEnabled).apply()
        if (isEnabled && launcherActive && appInForeground) {
            fadeIn()
        } else {
            fadeOutAndPause()
        }
        return isEnabled
    }

    fun setLauncherVisible(visible: Boolean) {
        launcherActive = visible
        if (visible && appInForeground && isEnabled) {
            fadeIn()
        } else {
            fadeOutAndPause()
        }
    }

    fun onAppResume() {
        appInForeground = true
        if (launcherActive && isEnabled) {
            fadeIn()
        }
    }

    fun onAppPause() {
        appInForeground = false
        cancelFade()
        try {
            val mp = player
            if (mp != null && mp.isPlaying) {
                mp.pause()
            }
        } catch (_: Throwable) {
        }
        currentVolume = 0f
    }

    fun release() {
        cancelFade()
        try {
            player?.stop()
        } catch (_: Throwable) {
        }
        try {
            player?.release()
        } catch (_: Throwable) {
        }
        player = null
        currentVolume = 0f
    }

    private fun ensurePlayer(): MediaPlayer? {
        val existing = player
        if (existing != null) return existing
        var mp: MediaPlayer? = null
        return try {
            val afd = context.resources.openRawResourceFd(R.raw.launcher_theme) ?: return null
            mp = MediaPlayer()
            try {
                // Configurar AudioAttributes ANTES de setDataSource/prepare (obligatorio en Android 13/14+ como RG 477M)
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            } finally {
                try {
                    afd.close()
                } catch (_: Throwable) {
                }
            }
            mp.isLooping = true
            mp.setOnErrorListener { failed, _, _ ->
                if (player === failed) {
                    player = null
                    currentVolume = 0f
                }
                try {
                    failed.release()
                } catch (_: Throwable) {
                }
                true
            }
            mp.prepare()
            mp.setVolume(0f, 0f)
            player = mp
            mp
        } catch (_: Throwable) {
            try {
                mp?.release()
            } catch (_: Throwable) {
            }
            null
        }
    }

    private fun cancelFade() {
        fadeRunnable?.let { mainHandler.removeCallbacks(it) }
        fadeRunnable = null
    }

    private fun fadeIn() {
        cancelFade()
        var mp = ensurePlayer() ?: return
        try {
            if (!mp.isPlaying) {
                currentVolume = 0f
                mp.setVolume(0f, 0f)
                mp.start()
            }
        } catch (_: Throwable) {
            release()
            mp = ensurePlayer() ?: return
            try {
                currentVolume = 0f
                mp.setVolume(0f, 0f)
                mp.start()
            } catch (_: Throwable) {
                return
            }
        }
        val startVol = currentVolume
        val startMs = SystemClock.uptimeMillis()
        val task = object : Runnable {
            override fun run() {
                val p = player ?: return
                if (!launcherActive || !appInForeground || !isEnabled) return
                val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
                val t = (elapsed.toFloat() / FADE_IN_MS.toFloat()).coerceIn(0f, 1f)
                val vol = startVol + (TARGET_VOLUME - startVol) * t
                currentVolume = vol
                try {
                    p.setVolume(vol, vol)
                } catch (_: Throwable) {
                    return
                }
                if (t < 1f) {
                    mainHandler.postDelayed(this, FADE_TICK_MS)
                } else {
                    fadeRunnable = null
                }
            }
        }
        fadeRunnable = task
        mainHandler.post(task)
    }

    private fun fadeOutAndPause() {
        cancelFade()
        val mp = player ?: return
        val playing = try {
            mp.isPlaying
        } catch (_: Throwable) {
            false
        }
        if (!playing) {
            currentVolume = 0f
            return
        }
        val startVol = currentVolume.coerceAtLeast(0.05f)
        val startMs = SystemClock.uptimeMillis()
        val task = object : Runnable {
            override fun run() {
                val p = player ?: return
                val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
                val t = (elapsed.toFloat() / FADE_OUT_MS.toFloat()).coerceIn(0f, 1f)
                val vol = startVol * (1f - t)
                currentVolume = vol
                try {
                    p.setVolume(vol, vol)
                    if (t >= 1f) {
                        if (p.isPlaying) p.pause()
                        fadeRunnable = null
                        return
                    }
                } catch (_: Throwable) {
                    fadeRunnable = null
                    return
                }
                mainHandler.postDelayed(this, FADE_TICK_MS)
            }
        }
        fadeRunnable = task
        mainHandler.post(task)
    }
}
