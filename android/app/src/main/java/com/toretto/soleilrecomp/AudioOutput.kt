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
    private var totalWrittenFrames: Long = 0L
    private var lastRawHead: Long = 0L
    private var totalPlayedFrames: Long = 0L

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

    private fun resetTrackingLocked() {
        totalWrittenFrames = 0L
        lastRawHead = 0L
        totalPlayedFrames = 0L
    }

    private fun startTrackLocked(t: AudioTrack) {
        if (t.state != AudioTrack.STATE_INITIALIZED || t.playState == AudioTrack.PLAYSTATE_PLAYING) {
            return
        }
        t.flush()
        resetTrackingLocked()
        val written = t.write(primeSilence, 0, primeSilence.size, AudioTrack.WRITE_NON_BLOCKING)
        if (written > 0) {
            totalWrittenFrames += (written / 2).toLong()
        }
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
            resetTrackingLocked()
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
                resetTrackingLocked()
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
                val written = t.write(samples, 0, count, AudioTrack.WRITE_NON_BLOCKING)
                if (written > 0) {
                    totalWrittenFrames += (written / 2).toLong()
                }
            }
        }
    }

    // Devuelve cuantas tramas estereo estan actualmente en cola en AudioTrack (-1 si no aplica)
    fun getBufferedFrames(): Long {
        if (muted) {
            return -1L
        }
        synchronized(lock) {
            if (muted || !isStarted) {
                return -1L
            }
            val t = track ?: return -1L
            if (t.state != AudioTrack.STATE_INITIALIZED || t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                return -1L
            }
            val rawHead = t.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
            val delta = (rawHead - lastRawHead) and 0xFFFF_FFFFL
            if (delta < 0x8000_0000L) {
                totalPlayedFrames += delta
            }
            lastRawHead = rawHead
            if (totalPlayedFrames == 0L) {
                return -1L
            }
            return (totalWrittenFrames - totalPlayedFrames).coerceAtLeast(0L)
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
