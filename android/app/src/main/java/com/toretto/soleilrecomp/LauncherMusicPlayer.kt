package com.toretto.soleilrecomp

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import kotlin.math.abs

/**
 * Reproductor de música ambiental del Launcher («La Trinidad Dorada»)
 * basado en MediaExtractor + MediaCodec + AudioTrack (el mismo motor PCM probado
 * que las BSO remasterizadas, evitando fallos de MediaPlayer/NuPlayer en Android 14+ / MediaTek).
 */
class LauncherMusicPlayer(private val context: Context) {

    companion object {
        private const val PREFS_NAME = "soleil_recomp_prefs"
        private const val KEY_ENABLED = "launcher_music_enabled"
        private const val TARGET_VOLUME = 0.65f
        private const val FADE_IN_MS = 650L
        private const val FADE_OUT_MS = 350L
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val stateLock = Object()

    @Volatile
    var isEnabled: Boolean = prefs.getBoolean(KEY_ENABLED, true)
        private set

    @Volatile
    private var launcherActive: Boolean = false

    @Volatile
    private var appInForeground: Boolean = false

    @Volatile
    private var stopRequested: Boolean = false

    @Volatile
    private var wantPlaying: Boolean = false

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    private var workerThread: Thread? = null

    fun toggleEnabled(): Boolean {
        isEnabled = !isEnabled
        prefs.edit().putBoolean(KEY_ENABLED, isEnabled).apply()
        updatePlaybackState()
        return isEnabled
    }

    fun setLauncherVisible(visible: Boolean) {
        launcherActive = visible
        updatePlaybackState()
    }

    fun onAppResume() {
        appInForeground = true
        updatePlaybackState()
    }

    fun onAppPause() {
        appInForeground = false
        updatePlaybackState()
    }

    fun release() {
        val threadToInterrupt: Thread?
        synchronized(stateLock) {
            stopRequested = true
            wantPlaying = false
            threadToInterrupt = workerThread
            workerThread = null
            stateLock.notifyAll()
        }
        try {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
        } catch (_: Throwable) {
        }
        threadToInterrupt?.interrupt()
    }

    private fun updatePlaybackState() {
        val shouldPlay = isEnabled && launcherActive && appInForeground && !stopRequested
        synchronized(stateLock) {
            wantPlaying = shouldPlay
            if (shouldPlay && (workerThread == null || !workerThread!!.isAlive)) {
                val t = Thread({ runDecodeLoop() }, "LauncherMusicStream").apply {
                    isDaemon = true
                }
                workerThread = t
                t.start()
            }
            stateLock.notifyAll()
        }
    }

    private class ByteArrayMediaDataSource(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0L || position >= data.size) return -1
            val remaining = (data.size - position).toInt()
            val toRead = minOf(size, remaining)
            System.arraycopy(data, position.toInt(), buffer, offset, toRead)
            return toRead
        }

        override fun getSize(): Long = data.size.toLong()

        override fun close() {}
    }

    private fun runDecodeLoop() {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var audioTrack: AudioTrack? = null

        try {
            val mp3Bytes = context.resources.openRawResource(R.raw.launcher_theme).use { it.readBytes() }
            if (mp3Bytes.isEmpty() || stopRequested) return

            val ex = MediaExtractor()
            ex.setDataSource(ByteArrayMediaDataSource(mp3Bytes))
            extractor = ex

            var trackIdx = -1
            var format: MediaFormat? = null
            var mime: String? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) {
                    trackIdx = i
                    format = f
                    mime = m
                    break
                }
            }
            if (trackIdx < 0 || format == null || mime == null || stopRequested) return
            ex.selectTrack(trackIdx)

            val dec = MediaCodec.createDecoderByType(mime)
            dec.configure(format, null, null, 0)
            dec.start()
            codec = dec

            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }

            fun buildAudioTrack(sr: Int, ch: Int): AudioTrack {
                val chMask = if (ch <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val minBuf = AudioTrack.getMinBufferSize(sr, chMask, AudioFormat.ENCODING_PCM_16BIT)
                    .coerceAtLeast(4096)
                val bufBytes = maxOf(minBuf * 2, sr * ch * 2 / 5) // ~200 ms de colchón
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setSampleRate(sr)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(chMask)
                    .build()
                val t = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                t.setVolume(0f)
                return t
            }

            audioTrack = buildAudioTrack(sampleRate, channelCount)
            activeAudioTrack = audioTrack

            val bufInfo = MediaCodec.BufferInfo()
            var inputEos = false
            var pcmScratch = ByteArray(16384)
            var trackIsPlaying = false
            var currentVol = 0f
            var lastVolTickMs = SystemClock.uptimeMillis()

            while (!stopRequested) {
                val shouldPlayNow = wantPlaying

                if (!shouldPlayNow) {
                    if (trackIsPlaying) {
                        // Fundido rápido de salida si estaba sonando y la app sigue en primer plano
                        if (appInForeground && currentVol > 0.02f) {
                            val now = SystemClock.uptimeMillis()
                            val dt = (now - lastVolTickMs).coerceIn(1L, 100L)
                            lastVolTickMs = now
                            currentVol = (currentVol - (TARGET_VOLUME * dt / FADE_OUT_MS)).coerceAtLeast(0f)
                            try {
                                audioTrack?.setVolume(currentVol)
                            } catch (_: Throwable) {
                            }
                            if (currentVol > 0.01f) {
                                try {
                                    Thread.sleep(16L)
                                } catch (_: InterruptedException) {
                                    if (stopRequested) break
                                }
                                continue
                            }
                        }
                        try {
                            audioTrack?.pause()
                            audioTrack?.flush()
                        } catch (_: Throwable) {
                        }
                        trackIsPlaying = false
                        currentVol = 0f
                    }

                    synchronized(stateLock) {
                        while (!wantPlaying && !stopRequested) {
                            try {
                                stateLock.wait()
                            } catch (_: InterruptedException) {
                                if (stopRequested) break
                            }
                        }
                    }
                    if (stopRequested) break
                    lastVolTickMs = SystemClock.uptimeMillis()
                    continue
                }

                if (!trackIsPlaying) {
                    currentVol = 0f
                    lastVolTickMs = SystemClock.uptimeMillis()
                    try {
                        audioTrack?.setVolume(0f)
                        audioTrack?.play()
                        trackIsPlaying = true
                    } catch (_: Throwable) {
                        return
                    }
                }

                // Fundido suave de entrada hasta TARGET_VOLUME
                if (currentVol < TARGET_VOLUME) {
                    val now = SystemClock.uptimeMillis()
                    val dt = (now - lastVolTickMs).coerceIn(0L, 100L)
                    lastVolTickMs = now
                    val nextVol = (currentVol + (TARGET_VOLUME * dt / FADE_IN_MS)).coerceAtMost(TARGET_VOLUME)
                    if (abs(nextVol - currentVol) >= 0.005f || nextVol >= TARGET_VOLUME) {
                        currentVol = nextVol
                        try {
                            audioTrack?.setVolume(currentVol)
                        } catch (_: Throwable) {
                        }
                    }
                } else {
                    lastVolTickMs = SystemClock.uptimeMillis()
                }

                // Alimentar entrada al decodificador MP3
                if (!inputEos) {
                    val inIdx = dec.dequeueInputBuffer(5000L)
                    if (inIdx >= 0) {
                        val inBuf = dec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sampleSize = ex.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                dec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                            } else {
                                val pts = ex.sampleTime.coerceAtLeast(0L)
                                dec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                ex.advance()
                            }
                        }
                    }
                }

                // Drenar salida PCM al AudioTrack
                val outIdx = dec.dequeueOutputBuffer(bufInfo, 10000L)
                if (outIdx >= 0) {
                    val outBuf = dec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufInfo.size > 0 && !stopRequested && wantPlaying) {
                        val byteCount = bufInfo.size
                        if (pcmScratch.size < byteCount) {
                            pcmScratch = ByteArray(byteCount)
                        }
                        outBuf.position(bufInfo.offset)
                        outBuf.limit(bufInfo.offset + byteCount)
                        outBuf.get(pcmScratch, 0, byteCount)

                        var offset = 0
                        while (offset < byteCount && !stopRequested && wantPlaying) {
                            val written = audioTrack?.write(
                                pcmScratch,
                                offset,
                                byteCount - offset,
                                AudioTrack.WRITE_BLOCKING
                            ) ?: break
                            if (written <= 0) break
                            offset += written
                        }
                    }
                    val isEos = (bufInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    dec.releaseOutputBuffer(outIdx, false)
                    if (isEos) {
                        ex.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        dec.flush()
                        inputEos = false
                    }
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val newFmt = dec.outputFormat
                    val newSr = if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    } else {
                        sampleRate
                    }
                    val newCh = if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else {
                        channelCount
                    }
                    if (newSr != sampleRate || newCh != channelCount) {
                        sampleRate = newSr
                        channelCount = newCh
                        try {
                            audioTrack?.pause()
                            audioTrack?.flush()
                            audioTrack?.release()
                        } catch (_: Throwable) {
                        }
                        audioTrack = buildAudioTrack(sampleRate, channelCount)
                        activeAudioTrack = audioTrack
                        audioTrack?.setVolume(currentVol)
                        if (wantPlaying) {
                            audioTrack?.play()
                            trackIsPlaying = true
                        } else {
                            trackIsPlaying = false
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // Salir limpiamente si el dispositivo interrumpe el hilo o el códec
        } finally {
            activeAudioTrack = null
            try {
                audioTrack?.pause()
                audioTrack?.flush()
                audioTrack?.release()
            } catch (_: Throwable) {
            }
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Throwable) {
            }
            try {
                extractor?.release()
            } catch (_: Throwable) {
            }
        }
    }
}
