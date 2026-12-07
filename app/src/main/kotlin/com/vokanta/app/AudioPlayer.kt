package com.vokanta.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Streams a rendered buffer through AudioTrack on its own thread. Reports the playback position in
 * timeline milliseconds so the piano roll playhead stays synchronized with what is heard.
 */
class AudioPlayer {
    @Volatile private var track: AudioTrack? = null
    @Volatile private var thread: Thread? = null
    @Volatile private var stopFlag = false
    @Volatile var playing = false
        private set
    private var startMs = 0.0
    private var startFrame = 0
    var volume = 1f
    var onFinished: (() -> Unit)? = null

    /** Plays [samples] (44.1 kHz mono; sample 0 = [bufferStartMs] on the timeline) starting at [fromMs]. */
    fun play(samples: FloatArray, bufferStartMs: Double, fromMs: Double) {
        stop()
        val first = Math.round((fromMs - bufferStartMs) * 44.1).toInt().coerceIn(0, maxOf(0, samples.size))
        if (first >= samples.size) return
        startMs = bufferStartMs + first / 44.1
        startFrame = first
        val minBuf = AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(minBuf, 44100 * 4 / 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.setVolume(volume)
        track = t
        stopFlag = false
        playing = true
        t.play()
        val th = Thread({
            var pos = first
            val chunk = 2048
            try {
                while (!stopFlag && pos < samples.size) {
                    val n = minOf(chunk, samples.size - pos)
                    val w = t.write(samples, pos, n, AudioTrack.WRITE_BLOCKING)
                    if (w < 0) break
                    pos += w
                }
                if (!stopFlag) {
                    // wait for the tail to be played
                    val total = samples.size - first
                    var guard = 0
                    while (!stopFlag && t.playbackHeadPosition < total && guard < 400) { Thread.sleep(10); guard++ }
                }
            } catch (e: Exception) {
            } finally {
                val natural = !stopFlag
                try { t.stop() } catch (e: Exception) {}
                try { t.release() } catch (e: Exception) {}
                if (track === t) track = null
                playing = false
                if (natural) onFinished?.invoke()
            }
        }, "vokanta-audio")
        thread = th
        th.start()
    }

    /** Current timeline position in ms, or null when not playing. */
    fun positionMs(): Double? {
        val t = track ?: return null
        return try { startMs + t.playbackHeadPosition / 44.1 } catch (e: Exception) { null }
    }

    fun setTrackVolume(v: Float) { volume = v; try { track?.setVolume(v) } catch (e: Exception) {} }

    fun stop() {
        stopFlag = true
        val t = track
        if (t != null) try { t.pause(); t.flush() } catch (e: Exception) {}
        thread?.join(500)
        thread = null
        playing = false
    }
}
