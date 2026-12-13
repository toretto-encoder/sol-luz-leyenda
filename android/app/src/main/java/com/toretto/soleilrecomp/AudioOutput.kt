package com.toretto.soleilrecomp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

class AudioOutput(sampleRateHz: Int = 44100) {

    private val lock = Any()
    private var track: AudioTrack? = null
    private var isStarted: Boolean = false

    @Volatile
    var muted: Boolean = false
        private set

    // ~50 ms de colchon inicial (3 frames de 735 muestras estereo a 44100 Hz)
    private val primeSilence = ShortArray(735 * 2 * 3)

    init {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        // ~133 ms de capacidad total en el buffer del AudioTrack para absorber jitter sin cortes
        val bufferSize = maxOf(minBuf * 2, 735 * 4 * 8)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRateHz)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()

        track = try {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (_: Throwable) {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(bufferSize)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }
    }

    private fun startTrackLocked(t: AudioTrack) {
        if (t.state != AudioTrack.STATE_INITIALIZED || t.playState == AudioTrack.PLAYSTATE_PLAYING) {
            return
        }
        t.flush()
        t.write(primeSilence, 0, primeSilence.size, AudioTrack.WRITE_NON_BLOCKING)
        t.play()
    }

    fun start() {
        synchronized(lock) {
            isStarted = true
            if (muted) {
                return
            }
            track?.let { startTrackLocked(it) }
        }
    }

    fun pause() {
        synchronized(lock) {
            isStarted = false
            track?.let { t ->
                if (t.state == AudioTrack.STATE_INITIALIZED) {
                    if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        t.pause()
                    }
                    t.flush()
                }
            }
        }
    }

    fun setMuted(isMuted: Boolean) {
        synchronized(lock) {
            muted = isMuted
            val t = track ?: return
            if (t.state != AudioTrack.STATE_INITIALIZED) {
                return
            }
            if (muted) {
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    t.pause()
                }
                t.flush()
            } else if (isStarted) {
                startTrackLocked(t)
            }
        }
    }

    fun writeSamples(samples: ShortArray, count: Int) {
        if (muted || count <= 0) {
            return
        }
        synchronized(lock) {
            if (muted || !isStarted) {
                return
            }
            val t = track ?: return
            if (t.state == AudioTrack.STATE_INITIALIZED && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                t.write(samples, 0, count, AudioTrack.WRITE_NON_BLOCKING)
            }
        }
    }

    fun release() {
        synchronized(lock) {
            isStarted = false
            track?.let { t ->
                if (t.state == AudioTrack.STATE_INITIALIZED) {
                    if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        t.stop()
                    }
                }
                t.release()
            }
            track = null
            resetTrackingLocked()
        }
    }
}
