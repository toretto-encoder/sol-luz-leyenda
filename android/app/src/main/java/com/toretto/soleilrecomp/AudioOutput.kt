package com.toretto.soleilrecomp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

class AudioOutput(sampleRateHz: Int = 44100) {

    private var track: AudioTrack? = null
    var muted: Boolean = false
        private set

    init {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        // ~100 ms de buffer estereo 16-bit estable para evitar microcortes en Android
        val bufferSize = maxOf(minBuf * 2, 735 * 4 * 6)

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRateHz)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()

        track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private val primeSilence = ShortArray(735 * 2)

    fun start() {
        track?.let { t ->
            if (t.state == AudioTrack.STATE_INITIALIZED && t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                t.play()
                t.write(primeSilence, 0, primeSilence.size, AudioTrack.WRITE_NON_BLOCKING)
            }
        }
    }

    fun pause() {
        track?.let { t ->
            if (t.state == AudioTrack.STATE_INITIALIZED && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                t.pause()
                t.flush()
            }
        }
    }

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
        if (muted) {
            track?.let { t ->
                if (t.state == AudioTrack.STATE_INITIALIZED) {
                    t.flush()
                }
            }
        }
    }

    fun writeSamples(samples: ShortArray, count: Int) {
        if (muted || count <= 0) {
            return
        }
        val t = track ?: return
        if (t.state == AudioTrack.STATE_INITIALIZED && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
            t.write(samples, 0, count, AudioTrack.WRITE_NON_BLOCKING)
        }
    }

    fun release() {
        track?.let { t ->
            if (t.state == AudioTrack.STATE_INITIALIZED) {
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    t.stop()
                }
            }
            t.release()
        }
        track = null
    }
}
