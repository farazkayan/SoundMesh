package com.soundmesh.soundmesh.transport

import android.annotation.SuppressLint
import com.soundmesh.soundmesh.CaptureMetadata
import com.soundmesh.soundmesh.StreamingMetadata
import com.soundmesh.soundmesh.StreamingState
import com.soundmesh.soundmesh.network.protocolMessage
import com.soundmesh.soundmesh.playback.StreamTimeline
import org.json.JSONObject
import java.util.Base64

/**
 * Host side: cuts captured audio into 20 ms packets, stamps each with the host
 * clock time it was captured, and sends it to every participant.
 */
class AudioTransportEngine(
    private val broadcastControl: (String) -> Unit,
    private val broadcastAudio: (String) -> Unit,
    private val sendTo: (participantId: String, String) -> Unit,
    /** Receives every packet for playback on this device. */
    private val onPacket: (AudioPacket) -> Unit,
    private val notifyState: (state: String, metadata: StreamingMetadata?) -> Unit,
    private val clock: () -> Long,
) {
    companion object {
        const val PACKETS_PER_SECOND = 50

        /**
         * Time from capture to sound on every device. It has to cover network
         * jitter plus the slowest phone's audio latency.
         */
        const val PLAYOUT_DELAY_MS = 350L
    }

    private class Stream(val metadata: StreamingMetadata) {
        val sampleRate = metadata.sampleRate.toInt()
        val channels = metadata.channelCount.toInt()
        val packetFrames = sampleRate / PACKETS_PER_SECOND
        val timeline = StreamTimeline(sampleRate)
        var pending = ByteArray(packetFrames * channels * 2)
        var pendingBytes = 0
        var sequence = 0
    }

    @Volatile private var stream: Stream? = null

    fun start(capture: CaptureMetadata) {
        synchronized(this) {
            if (stream != null) return
            stream = Stream(
                StreamingMetadata(
                    sessionId = capture.sessionId,
                    generation = capture.generation,
                    sampleRate = capture.sampleRate,
                    channelCount = capture.channelCount,
                    startedAtNanos = clock(),
                ),
            )
        }
        val current = stream ?: return
        announcement(current).forEach(broadcastControl)
        notifyState("STREAMING", current.metadata)
    }

    fun stop() {
        val ended = synchronized(this) { stream.also { stream = null } } ?: return
        broadcastControl(message("AUDIO_STREAM_STOP", ended, JSONObject()))
        notifyState("STOPPED", null)
    }

    /** Someone joined or reconnected: tell them about a stream already in progress. */
    fun onParticipantConnected(participantId: String) {
        val current = stream ?: return
        announcement(current).forEach { sendTo(participantId, it) }
    }

    /** Called on the capture thread as soon as each read completes. */
    fun onPcmFrame(data: ByteArray, byteCount: Int, readCompletedNanos: Long) {
        val current = stream ?: return
        var offset = 0
        while (offset < byteCount) {
            val count = minOf(current.pending.size - current.pendingBytes, byteCount - offset)
            System.arraycopy(data, offset, current.pending, current.pendingBytes, count)
            current.pendingBytes += count
            offset += count
            if (current.pendingBytes < current.pending.size) return

            val framesAfterThis = (byteCount - offset) / (current.channels * 2)
            val completed = readCompletedNanos - framesAfterThis * 1_000_000_000L / current.sampleRate
            val packet = AudioPacket(
                streamGeneration = current.metadata.generation,
                sequenceNumber = current.sequence++,
                captureTimestampNanos = current.timeline.stamp(completed, current.packetFrames),
                sampleRate = current.sampleRate,
                channelCount = current.channels,
                payload = current.pending,
            )
            current.pending = ByteArray(current.pending.size)
            current.pendingBytes = 0
            onPacket(packet)
            broadcastAudio(encode(current, packet))
        }
    }

    fun getState(): StreamingState {
        val current = stream
        return StreamingState(state = if (current == null) "IDLE" else "STREAMING", metadata = current?.metadata)
    }

    private fun announcement(current: Stream) = listOf(
        message(
            "AUDIO_STREAM_INFO", current,
            JSONObject()
                .put("sampleRate", current.sampleRate)
                .put("channelCount", current.channels)
                .put("startedAtNanos", current.metadata.startedAtNanos)
                .put("playoutDelayMs", PLAYOUT_DELAY_MS),
        ),
        message("AUDIO_STREAM_START", current, JSONObject()),
    )

    // java.util.Base64 needs API 26; only hosts get here, and capture needs API 29.
    @SuppressLint("NewApi")
    private fun encode(current: Stream, packet: AudioPacket) = message(
        "AUDIO_PACKET", current,
        JSONObject()
            .put("data", Base64.getEncoder().encodeToString(AudioPacket.toByteArray(packet)))
            .put("sequence", packet.sequenceNumber)
            .put("captureTimestamp", packet.captureTimestampNanos),
    )

    private fun message(type: String, current: Stream, payload: JSONObject) =
        protocolMessage(type, "host", payload, current.metadata.sessionId, current.metadata.generation)
}
