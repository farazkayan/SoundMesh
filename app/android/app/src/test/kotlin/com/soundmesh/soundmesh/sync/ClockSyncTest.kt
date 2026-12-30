package com.soundmesh.soundmesh.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Random
import kotlin.math.abs

class ClockSyncTest {
    private val ms = 1_000_000L

    private fun ClockSync.exchange(at: Long, offset: Long, up: Long, down: Long) =
        addSample(at, at + up + offset, at + up + offset, at + up + down)

    @Test
    fun noSamplesMeansNoEstimate() {
        assertNull(ClockSync().estimate(0))
    }

    @Test
    fun recoversOffsetExactlyWithSymmetricDelay() {
        val sync = ClockSync()
        val offset = -987_654_321_000L
        for (i in 0 until 6) sync.exchange(i * 50 * ms, offset, 2 * ms, 2 * ms)
        val estimate = sync.estimate(300 * ms)!!
        assertEquals(offset, estimate.offsetNs)
        assertEquals(4 * ms, estimate.rttNs)
        assertEquals(ClockSync.State.SYNCHRONIZED, estimate.state)
    }

    @Test
    fun staysAccurateWhenMostExchangesAreDelayedOneWay() {
        val random = Random(7)
        val sync = ClockSync()
        val offset = 5_000_000 * ms
        for (i in 0 until 30) {
            val queued = if (i % 5 == 0) 0L else random.nextInt(80) * ms
            sync.exchange(i * 200 * ms, offset, 2 * ms, 2 * ms + queued)
        }
        val error = abs(sync.estimate(6_000 * ms)!!.offsetNs - offset)
        assertTrue("error was ${error / 1e6} ms", error < ms)
    }

    @Test
    fun rejectsImpossibleExchanges() {
        val sync = ClockSync()
        assertFalse(sync.addSample(100, 50, 60, 90))
        assertFalse(sync.addSample(100, 60, 50, 200))
        assertFalse(sync.addSample(0, 0, 0, 5_000 * ms))
    }

    @Test
    fun samplesExpire() {
        val sync = ClockSync()
        sync.exchange(0, 0, ms, ms)
        assertNull(sync.estimate(60_000 * ms))
    }

    @Test
    fun measuresHostOverRealSockets() {
        val offset = 123_456_789_000L
        val port = 38765
        val server = ClockSyncServer { System.nanoTime() + offset }
        val sync = ClockSync()
        val client = ClockSyncClient(sync, { System.nanoTime() })
        server.start(port)
        try {
            client.start(InetAddress.getLoopbackAddress(), port)
            val deadline = System.nanoTime() + 5_000 * ms
            while ((sync.estimate(System.nanoTime())?.sampleCount ?: 0) < 6 && System.nanoTime() < deadline) {
                Thread.sleep(20)
            }
            val error = abs(sync.estimate(System.nanoTime())!!.offsetNs - offset)
            assertTrue("error was ${error / 1e6} ms", error < 2 * ms)
        } finally {
            client.stop()
            server.stop()
        }
    }
}
