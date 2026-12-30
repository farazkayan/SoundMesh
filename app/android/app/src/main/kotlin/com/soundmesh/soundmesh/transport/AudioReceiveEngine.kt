package com.soundmesh.soundmesh.transport

import com.soundmesh.soundmesh.ReceiveState
import com.soundmesh.soundmesh.ReceiveStats
import com.soundmesh.soundmesh.playback.JitterBuffer

/**
 * Participant side: follows the host's stream announcements, validates packets
 * and queues them for playback.
 */
class AudioReceiveEngine(
    private val startOutput: (Format, JitterBuffer) -> Unit,
    private val stopOutput: () -> Unit,
    private val notifyState: (state: String, stats: ReceiveStats?) -> Unit,
    private val clock: () -> Long,
) {
    data class Format(
        val sessionId: String,
        val generation: Long,
        val sampleRate: Int,
        val channelCount: Int,
        val playoutDelayMs: Long,
    )

    private val buffer = JitterBuffer()
    private var format: Format? = null
    private var receiving = false
    private var received = 0L
    private var lost = 0L
    private var outOfOrder = 0L
    private var highestSequence = -1
    private var peak = 0

    @Synchronized
    fun onStreamInfo(info: Format) {
        // The host re-announces a running stream after a reconnect.
        if (info == format) return
        endStream()
        if (info.sampleRate !in 8_000..192_000 || info.channelCount !in 1..2) return
        format = info
    }

    @Synchronized
    fun onStreamStart(generation: Long) {
        val current = format ?: return
        if (receiving || current.generation != generation) return
        receiving = true
        buffer.clear()
        received = 0
        lost = 0
        outOfOrder = 0
        highestSequence = -1
        peak = 0
        startOutput(current, buffer)
        notifyState("STREAMING", stats())
    }

    @Synchronized
    fun onStreamStop(generation: Long) {
        if (format?.generation == generation) endStream()
    }

    @Synchronized
    fun onAudioPacket(packet: AudioPacket) {
        val current = format ?: return
        if (!receiving || packet.streamGeneration != current.generation) return
        val bytesPerFrame = current.channelCount * 2
        if (packet.payload.isEmpty() || packet.payload.size % bytesPerFrame != 0) return

        received++
        val sequence = packet.sequenceNumber
        if (sequence > highestSequence) {
            // Joining mid-stream starts at a high sequence; that is not loss.
            if (highestSequence >= 0) lost += sequence - highestSequence - 1
            highestSequence = sequence
        } else {
            outOfOrder++
        }
        peak = maxOf(peak, peakOf(packet.payload))
        buffer.offer(packet)
    }

    /** Leaving the room or losing the host. */
    @Synchronized
    fun stop() = endStream()

    private fun endStream() {
        format = null
        if (!receiving) return
        receiving = false
        stopOutput()
        buffer.clear()
        notifyState("STOPPED", null)
    }

    /** Periodic progress for the UI. No-op unless a stream is playing. */
    @Synchronized
    fun report() {
        if (!receiving) return
        notifyState(if (buffer.size() > 0) "STREAMING" else "RECOVERING", stats())
        peak = 0
    }

    @Synchronized
    fun getState(): ReceiveState = when {
        !receiving -> ReceiveState(state = "IDLE", stats = null)
        buffer.size() > 0 -> ReceiveState(state = "STREAMING", stats = stats())
        else -> ReceiveState(state = "RECOVERING", stats = stats())
    }

    private fun stats() = ReceiveStats(
        packetsReceived = received,
        packetsLost = lost,
        packetsOutOfOrder = outOfOrder,
        bufferDepthMs = buffer.size() * 1_000L / AudioTransportEngine.PACKETS_PER_SECOND,
        lossRate = if (received + lost > 0) lost.toDouble() / (received + lost) else 0.0,
        timestampNanos = clock(),
        isHealthy = buffer.size() > 0,
        peakAmplitude = peak.toLong(),
        isSilent = peak < SILENCE_PEAK,
    )

    internal companion object {
        const val SILENCE_PEAK = 32

        fun peakOf(pcm: ByteArray, length: Int = pcm.size): Int {
            var peak = 0
            var i = 0
            while (i + 1 < length) {
                val sample = (pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)
                peak = maxOf(peak, if (sample < 0) -sample else sample)
                i += 2
            }
            return peak
        }
    }
}
