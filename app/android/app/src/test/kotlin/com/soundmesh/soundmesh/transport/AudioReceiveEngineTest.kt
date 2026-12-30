package com.soundmesh.soundmesh.transport

import com.soundmesh.soundmesh.CaptureMetadata
import com.soundmesh.soundmesh.ReceiveStats
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioReceiveEngineTest {
    private val events = mutableListOf<String>()
    private var stats: ReceiveStats? = null
    private val receiver = AudioReceiveEngine(
        startOutput = { format, _ -> events += "start:${format.sessionId}" },
        stopOutput = { events += "stop" },
        notifyState = { state, s -> events += state; stats = s },
        clock = { 0L },
    )

    private fun format(session: String, generation: Long) =
        AudioReceiveEngine.Format(session, generation, 44_100, 2, 350)

    private fun packet(generation: Long, sequence: Int, sample: Int = 0) =
        AudioPacket(generation, sequence, 0, 44_100, 2, ByteArray(3528) { if (it % 2 == 0) sample.toByte() else (sample shr 8).toByte() })

    private fun begin(session: String, generation: Long) {
        receiver.onStreamInfo(format(session, generation))
        receiver.onStreamStart(generation)
    }

    private fun received(): Long {
        receiver.report()
        return stats?.packetsReceived ?: 0
    }

    @Test
    fun packetsBeforeAStreamAreIgnored() {
        receiver.onAudioPacket(packet(5, 0))
        assertEquals("IDLE", receiver.getState().state)
    }

    @Test
    fun onlyTheCurrentGenerationIsAccepted() {
        begin("s", 5)
        receiver.onAudioPacket(packet(4, 0))
        receiver.onAudioPacket(packet(6, 0))
        receiver.onAudioPacket(packet(5, 0))
        assertEquals(1L, received())
    }

    @Test
    fun aRestartedHostWithALowerGenerationStillPlays() {
        begin("before", 7)
        receiver.onStreamStop(7)
        begin("after", 1)
        receiver.onAudioPacket(packet(1, 0))
        assertEquals(1L, received())
        assertEquals(listOf("start:before", "stop", "start:after"), events.filter { it.startsWith("st") })
    }

    @Test
    fun reannouncingARunningStreamDoesNotInterruptIt() {
        begin("s", 1)
        begin("s", 1)
        assertEquals(1, events.count { it == "start:s" })
        assertFalse("stop" in events)
    }

    @Test
    fun joiningMidStreamIsNotCountedAsLoss() {
        begin("s", 1)
        receiver.onAudioPacket(packet(1, 5_000))
        receiver.onAudioPacket(packet(1, 5_003))
        assertEquals(2L, received())
        assertEquals(2L, stats!!.packetsLost)
        assertEquals(0L, stats!!.packetsOutOfOrder)
    }

    @Test
    fun negativeSamplesAreMeasuredCorrectly() {
        begin("s", 1)
        receiver.onAudioPacket(packet(1, 0, sample = -1_000))
        receiver.report()
        assertEquals(1_000L, stats!!.peakAmplitude)
        assertFalse(stats!!.isSilent)
    }

    // ---- Host side ----

    private val control = mutableListOf<String>()
    private val targeted = mutableListOf<String>()
    private val audio = mutableListOf<String>()
    private val local = mutableListOf<AudioPacket>()
    private val transport = AudioTransportEngine(
        broadcastControl = { control += JSONObject(it).optString("messageType", "") },
        broadcastAudio = { audio += it },
        sendTo = { id, raw -> targeted += id + ":" + JSONObject(raw).optString("messageType", "") },
        onPacket = { local += it },
        notifyState = { _, _ -> },
        clock = { 0L },
    )

    private fun capture(generation: Long) = CaptureMetadata("session$generation", generation, 44_100, 2, 0)

    @Test
    fun streamingWorksAgainAfterStopping() {
        for (generation in 1L..3L) {
            audio.clear()
            transport.start(capture(generation))
            transport.onPcmFrame(ByteArray(3528), 3528, 1_000_000_000)
            transport.stop()
            assertEquals(1, audio.size)
        }
        assertEquals(3, control.count { it == "AUDIO_STREAM_STOP" })
    }

    @Test
    fun lateJoinersAreToldAboutTheRunningStream() {
        transport.onParticipantConnected("early")
        transport.start(capture(1))
        transport.onParticipantConnected("late")
        assertEquals(listOf("late:AUDIO_STREAM_INFO", "late:AUDIO_STREAM_START"), targeted)
    }

    @Test
    fun packetsAreCutEvenlyWhateverTheReadSize() {
        transport.start(capture(1))
        repeat(10) { transport.onPcmFrame(ByteArray(5_000), 5_000, 1_000_000_000L + it * 28_344_671L) }
        assertEquals(50_000 / 3528, local.size)
        assertEquals((0 until local.size).toList(), local.map { it.sequenceNumber })
        local.zipWithNext { a, b ->
            val gapMs = (b.captureTimestampNanos - a.captureTimestampNanos) / 1e6
            assertTrue("gap was $gapMs ms", gapMs > 19.5 && gapMs < 20.5)
        }
    }

    @Test
    fun whatTheHostSendsIsWhatAParticipantPlays() {
        transport.start(capture(1))
        val pcm = ByteArray(3528) { it.toByte() }
        transport.onPcmFrame(pcm, pcm.size, 1_000_000_000)
        val payload = JSONObject(audio.single()).optJSONObject("payload")!!
        val decoded = AudioPacket.fromByteArray(java.util.Base64.getDecoder().decode(payload.optString("data", "")))!!
        assertEquals(1L, decoded.streamGeneration)
        assertTrue(decoded.payload.contentEquals(pcm))
    }
}
