package com.soundmesh.soundmesh.output

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.soundmesh.soundmesh.playback.AudioSink
import com.soundmesh.soundmesh.playback.JitterBuffer
import com.soundmesh.soundmesh.playback.PlayoutEngine

/** Renders a stream on this device's speaker, aligned to the shared timeline. */
class AudioOutputEngine(
    /** Called when playback could not be started or kept running. */
    private val onError: (message: String) -> Unit,
) {
    class Config(
        val sampleRate: Int,
        val channelCount: Int,
        val playoutDelayMs: Long,
        /** An AudioAttributes.USAGE_* value. */
        val usage: Int,
        val clockOffsetNs: () -> Long?,
    )

    private inner class Session(val config: Config, val buffer: JitterBuffer) {
        @Volatile var running = true
        @Volatile var track: AudioTrack? = null
        @Volatile var engine: PlayoutEngine? = null
        val thread = Thread(::run, "soundmesh-playout")

        private fun run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var failures = 0
            while (running) {
                val startedAt = SystemClock.elapsedRealtime()
                try {
                    play()
                } catch (e: Exception) {
                    Log.e(TAG, "Playback failed", e)
                }
                if (!running) return
                // The output can die when the audio route changes; reopen it.
                if (SystemClock.elapsedRealtime() - startedAt > 10_000) failures = 0
                if (++failures > MAX_FAILURES) {
                    running = false
                    onError("This phone could not play audio")
                    return
                }
                SystemClock.sleep(200)
            }
        }

        private fun play() {
            val opened = openTrack(config)
            track = opened
            try {
                opened.play()
                val sink = TrackSink(opened, config, isRunning = { running })
                val playout = PlayoutEngine(
                    buffer, sink, config.sampleRate, config.channelCount,
                    config.playoutDelayMs * 1_000_000, config.clockOffsetNs,
                )
                engine = playout
                while (running && playout.step()) Unit
            } finally {
                engine = null
                track = null
                opened.release()
            }
        }

        fun stop() {
            running = false
            // Unblocks a write in progress; the thread releases the track.
            runCatching {
                track?.pause()
                track?.flush()
            }
        }
    }

    private var session: Session? = null

    @Synchronized
    fun start(config: Config, buffer: JitterBuffer) {
        stop()
        session = Session(config, buffer).also { it.thread.start() }
    }

    @Synchronized
    fun stop() {
        session?.stop()
        session = null
    }

    @get:Synchronized
    val isRunning get() = session?.running == true

    /** Alignment error in milliseconds, or null while not aligned. */
    @Synchronized
    fun alignmentErrorMs(): Double? =
        session?.engine?.takeIf { it.locked }?.let { it.errorNs / 1e6 }

    private companion object {
        const val TAG = "AudioOutputEngine"
        const val MAX_FAILURES = 5
        const val BUFFER_MS = 80

        fun openTrack(config: Config): AudioTrack {
            val mask = if (config.channelCount == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val minimum = AudioTrack.getMinBufferSize(config.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
            val wanted = config.sampleRate * BUFFER_MS / 1000 * config.channelCount * 2
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(config.usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(config.sampleRate)
                        .setChannelMask(mask)
                        .build(),
                )
                .setBufferSizeInBytes(maxOf(minimum, wanted))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                throw IllegalStateException("AudioTrack did not initialise")
            }
            return track
        }
    }

    /** Knows when each written frame will be heard, using the hardware's own timestamps. */
    private class TrackSink(
        private val track: AudioTrack,
        config: Config,
        private val isRunning: () -> Boolean,
    ) : AudioSink {
        private val sampleRate = config.sampleRate
        private val bytesPerFrame = config.channelCount * 2
        private val timestamp = AudioTimestamp()
        private val openedNs = System.nanoTime()
        private var written = 0L
        private var haveTimestamp = false
        private var checkedNs = 0L

        override fun write(data: ByteArray, offset: Int, length: Int): Int {
            if (!isRunning()) return -1
            val count = track.write(data, offset, length, AudioTrack.WRITE_BLOCKING)
            if (count > 0) written += count / bytesPerFrame
            return count
        }

        override fun nextFramePresentationNs(): Long? {
            // AudioTimestamp uses the monotonic clock, which unlike
            // elapsedRealtimeNanos stops during sleep; convert between them.
            val nowNs = System.nanoTime()
            val toElapsedRealtime = SystemClock.elapsedRealtimeNanos() - nowNs
            val settled = nowNs - openedNs > SETTLE_NS
            if (!settled || nowNs - checkedNs > CHECK_INTERVAL_NS) {
                checkedNs = nowNs
                haveTimestamp = track.getTimestamp(timestamp) && timestamp.framePosition > 0
            }
            if (haveTimestamp) {
                return timestamp.nanoTime + toElapsedRealtime + framesToNs(written - timestamp.framePosition)
            }
            // Rare devices never report timestamps; estimate rather than stay silent.
            if (!settled) return null
            val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            return nowNs + toElapsedRealtime + framesToNs(written - head) + ASSUMED_HARDWARE_LATENCY_NS
        }

        private fun framesToNs(frames: Long) = frames * 1_000_000_000L / sampleRate

        private companion object {
            const val SETTLE_NS = 2_000_000_000L
            const val CHECK_INTERVAL_NS = 100_000_000L
            const val ASSUMED_HARDWARE_LATENCY_NS = 40_000_000L
        }
    }
}
