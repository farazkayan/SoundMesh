package com.soundmesh.soundmesh.playback

import com.soundmesh.soundmesh.sync.ClockSync
import com.soundmesh.soundmesh.transport.AudioPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

/**
 * Simulates whole devices, each with its own clock, crystal error, network
 * jitter and speaker latency, and compares what they are playing at the same
 * instant of real time.
 */
class PlayoutEngineTest {
    private val rate = 44_100
    private val frames = 882
    private val delayNs = 350_000_000L

    /**
     * The left channel is a repeating ramp, so its value says which part of the
     * stream it is. The right channel is constant, which exposes faded samples:
     * their left value has been scaled and says nothing about position.
     */
    private val ramp = 30_000
    private val reference = 20_000

    private fun packet(sequence: Int, hostClockAtZero: Long): AudioPacket {
        val payload = ByteArray(frames * 4)
        for (i in 0 until frames) {
            val value = (sequence * frames + i) % ramp + 1
            payload[i * 4] = value.toByte()
            payload[i * 4 + 1] = (value shr 8).toByte()
            payload[i * 4 + 2] = reference.toByte()
            payload[i * 4 + 3] = (reference shr 8).toByte()
        }
        val captured = hostClockAtZero + sequence.toLong() * frames * 1_000_000_000L / rate
        return AudioPacket(1, sequence, captured, rate, 2, payload)
    }

    private inner class Device(
        val clockAtZero: Long,
        val clockPpm: Double,
        val speakerPpm: Double,
        val latencyNs: Long,
        val startNs: Long = 0,
        seed: Long,
        val jitterMs: Int = 25,
        val lost: (Int) -> Boolean = { false },
        val synchronised: Boolean = true,
        val hostClockAtZero: Long,
    ) : AudioSink {
        private val random = Random(seed)
        var trueNs = startNs
        private var written = 0L
        private val hardwareFrames = rate * 80 / 1000

        /** heard[k] = content value at k-th 10 ms tick of real time (0 = silence). */
        val heard = IntArray(20_000)

        private fun speakerRate() = rate * (1 + speakerPpm / 1e6)
        fun local(t: Long) = clockAtZero + (t * (1 + clockPpm / 1e6)).toLong()
        private fun heardAt(frame: Long) = startNs + (frame / speakerRate() * 1e9).toLong() + latencyNs

        override fun nextFramePresentationNs(): Long? {
            if (written < rate / 20) return null
            return local(heardAt(written)) + random.nextInt(400_000) - 200_000
        }

        override fun write(data: ByteArray, offset: Int, length: Int): Int {
            val count = length / 4
            for (i in 0 until count) {
                val at = heardAt(written + i)
                val tick = (at / 10_000_000L).toInt()
                val tickStart = tick * 10_000_000L
                if (at - tickStart < 1e9 / speakerRate() && tick < heard.size) {
                    val p = offset + i * 4
                    val right = (data[p + 3].toInt() shl 8) or (data[p + 2].toInt() and 0xFF)
                    if (right == 0 || right == reference) {
                        heard[tick] = (data[p + 1].toInt() shl 8) or (data[p].toInt() and 0xFF)
                    }
                }
            }
            written += count
            val room = startNs + ((written - hardwareFrames) / speakerRate() * 1e9).toLong()
            trueNs = maxOf(trueNs, room)
            return length
        }

        lateinit var engine: PlayoutEngine

        fun run(untilNs: Long) {
            val buffer = JitterBuffer()
            val sync = ClockSync()
            engine = PlayoutEngine(buffer, this, rate, 2, delayNs) {
                if (synchronised) sync.estimate(local(trueNs))?.takeIf { it.sampleCount >= 5 }?.offsetNs else null
            }
            var next = (startNs * rate / frames / 1_000_000_000L).toInt()
            var lastArrival = 0L
            var nextExchange = startNs
            while (trueNs < untilNs) {
                while (nextExchange <= trueNs) {
                    val up = 1_000_000L + random.nextInt(4_000_000)
                    val down = 1_000_000L + random.nextInt(4_000_000)
                    val hostNow = hostClockAtZero + nextExchange + up
                    sync.addSample(local(nextExchange), hostNow, hostNow, local(nextExchange + up + down))
                    nextExchange += if (nextExchange - startNs < 500_000_000L) 40_000_000L else 500_000_000L
                }
                while (true) {
                    val sent = (next + 1L) * frames * 1_000_000_000L / rate
                    if (sent > trueNs) break
                    val arrival = maxOf(lastArrival, sent + 2_000_000L + random.nextInt(jitterMs) * 1_000_000L)
                    if (arrival > trueNs) break
                    lastArrival = arrival
                    if (!lost(next)) buffer.offer(packet(next, hostClockAtZero))
                    next++
                }
                assertTrue(engine.step())
            }
        }
    }

    /** Largest difference in milliseconds between two devices, plus how many instants were compared. */
    private fun compare(a: Device, b: Device, fromTick: Int, toTick: Int): Pair<Double, Int> {
        var worst = 0.0
        var compared = 0
        for (k in fromTick until toTick) {
            val x = a.heard[k]
            val y = b.heard[k]
            // Skip silence and the ramp's wrap-around, where position is ambiguous.
            if (x < 500 || y < 500 || x > ramp - 500 || y > ramp - 500) continue
            compared++
            worst = maxOf(worst, abs(x - y) * 1000.0 / rate)
        }
        return worst to compared
    }

    private val hostZero = 9_000_000_000_000L

    private fun host() = Device(hostZero, 0.0, 18.0, 45_000_000L, seed = 1, jitterMs = 1, hostClockAtZero = hostZero)

    @Test
    fun devicesWithDifferentClocksAndSpeakersPlayTogether() {
        val devices = listOf(
            host(),
            Device(12_345_000_000L, 40.0, -45.0, 30_000_000L, seed = 2, hostClockAtZero = hostZero),
            Device(777_000_000_000_000L, -40.0, 50.0, 160_000_000L, seed = 3, hostClockAtZero = hostZero),
        )
        devices.forEach { it.run(100_000_000_000L) }
        for (d in devices.drop(1)) {
            val (worst, compared) = compare(devices[0], d, 200, 9_900)
            println("alignment with host: worst %.2f ms over %d instants".format(worst, compared))
            assertTrue("compared only $compared", compared > 8_000)
            assertTrue("worst was $worst ms", worst < 5.0)
        }
    }

    @Test
    fun lateJoinerLandsOnTheSameTimeline() {
        val first = host()
        val late = Device(5_000L, 20.0, 20.0, 90_000_000L, startNs = 20_000_000_000L, seed = 4, hostClockAtZero = hostZero)
        first.run(40_000_000_000L)
        late.run(40_000_000_000L)
        val (worst, compared) = compare(first, late, 2_150, 3_950)
        assertTrue("compared only $compared", compared > 1_400)
        assertTrue("worst was $worst ms", worst < 5.0)
    }

    @Test
    fun recoversAfterDropoutsInsteadOfFallingBehind() {
        val first = host()
        val lossy = Device(
            1_000L, 0.0, 0.0, 60_000_000L, seed = 5, hostClockAtZero = hostZero,
            lost = { it % 97 == 0 || it in 500..560 },
        )
        first.run(30_000_000_000L)
        lossy.run(30_000_000_000L)
        val (worst, compared) = compare(first, lossy, 1_250, 2_950)
        assertTrue("compared only $compared", compared > 1_400)
        assertTrue("worst was $worst ms", worst < 5.0)
    }

    @Test
    fun staysSilentUntilTheClockIsKnown() {
        val device = Device(0, 0.0, 0.0, 50_000_000L, seed = 6, hostClockAtZero = hostZero, synchronised = false)
        device.run(3_000_000_000L)
        assertFalse(device.engine.locked)
        assertTrue(device.heard.all { it == 0 })
    }

    @Test
    fun stopsWhenTheSinkFails() {
        val broken = object : AudioSink {
            override fun write(data: ByteArray, offset: Int, length: Int) = -1
            override fun nextFramePresentationNs(): Long? = null
        }
        assertFalse(PlayoutEngine(JitterBuffer(), broken, rate, 2, delayNs) { 0L }.step())
    }

    @Test
    fun jitterBufferOrdersAndDiscards() {
        val buffer = JitterBuffer(capacity = 3)
        assertTrue(buffer.offer(packet(5, 0)))
        assertTrue(buffer.offer(packet(4, 0)))
        assertFalse(buffer.offer(packet(4, 0)))
        assertEquals(4, buffer.poll()!!.sequenceNumber)
        assertFalse(buffer.offer(packet(3, 0)))
        for (s in 6..8) buffer.offer(packet(s, 0))
        assertEquals(3, buffer.size())
        assertEquals(6, buffer.peek()!!.sequenceNumber)
        assertEquals(1L, buffer.overflowed)
    }

    @Test
    fun timelineSmoothsReadJitter() {
        val timeline = StreamTimeline(rate)
        val random = Random(3)
        var worst = 0.0
        for (i in 0 until 3_000) {
            val captured = i.toLong() * frames * 1_000_000_000L / rate
            val stamp = timeline.stamp(captured + 20_000_000L + random.nextInt(10_000_000), frames)
            if (i > 500) worst = maxOf(worst, abs(stamp - captured - 5_000_000L) / 1e6)
        }
        assertTrue("worst was $worst ms", worst < 1.5)
    }
}
