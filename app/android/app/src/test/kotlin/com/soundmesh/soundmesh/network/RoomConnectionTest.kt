package com.soundmesh.soundmesh.network

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/** Runs the real host and participants against each other over loopback sockets. */
class RoomConnectionTest {
    private val port = ServerSocket(0).use { it.localPort }

    private class HostEvents : RoomHost.Listener {
        val events = CopyOnWriteArrayList<String>()
        override fun onHosting() { events += "hosting" }
        override fun onHostingFailed(message: String) { events += "failed" }
        override fun onParticipantConnected(participantId: String) { events += "in:$participantId" }
        override fun onParticipantLeft(participantId: String) { events += "out:$participantId" }
        override fun onMessage(raw: String) { events += "msg:" + JSONObject(raw).optString("messageType", "") }
    }

    private class Guest(id: String, timeoutMs: Long = 2_000) : RoomClient.Listener {
        val events = CopyOnWriteArrayList<String>()
        val hello = protocolMessage("HELLO", id)
        val client: RoomClient = RoomClient(this, { 100L }, { timeoutMs }, { 50L })
        override fun onConnecting() { events += "connecting" }
        override fun onConnected() { events += "connected"; client.send(hello) }
        override fun onReconnecting() { events += "reconnecting" }
        override fun onConnectionLost() { events += "lost" }
        override fun onFailed(code: String, message: String) { events += "failed:$code" }
        override fun onRoomClosed() { events += "closed" }
        override fun onMessage(raw: String, type: String, json: JSONObject) { events += type }
    }

    private val hostEvents = HostEvents()
    private fun newHost(events: HostEvents = hostEvents, timeoutMs: Long = 2_000) =
        RoomHost(events, { System.nanoTime() }, { 100L }, { timeoutMs })

    private val host = newHost()
    private val guests = mutableListOf<Guest>()
    private fun guest(id: String) = Guest(id).also { guests += it; it.client.connect("127.0.0.1", port) }

    private fun eventually(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 8_000_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) {
                throw AssertionError("$what never happened; host=${hostEvents.events} guests=${guests.map { it.events }}")
            }
            Thread.sleep(5)
        }
    }

    @After
    fun tearDown() {
        guests.forEach { it.client.disconnect() }
        host.stop()
    }

    private fun startHost() {
        host.start(port)
        eventually("hosting") { "hosting" in hostEvents.events }
    }

    @Test
    fun targetedMessagesReachOnlyTheirParticipant() {
        startHost()
        val a = guest("a")
        val b = guest("b")
        eventually("both joining") { "in:a" in hostEvents.events && "in:b" in hostEvents.events }
        assertTrue(host.send(protocolMessage("WELCOME", "host", JSONObject().put("targetParticipantId", "b"))))
        assertTrue(host.send(protocolMessage("ROOM_STATE", "host", JSONObject())))
        eventually("broadcast") { "ROOM_STATE" in a.events && "ROOM_STATE" in b.events }
        assertTrue("WELCOME" in b.events)
        assertFalse("WELCOME" in a.events)
    }

    @Test
    fun roomClosedIsDeliveredEvenWhenTheHostStopsImmediately() {
        startHost()
        val a = guest("a")
        eventually("joining") { "in:a" in hostEvents.events }
        host.send(protocolMessage("ROOM_CLOSED", "host", JSONObject()))
        host.stop()
        eventually("close") { "closed" in a.events }
        assertTrue("ROOM_CLOSED" in a.events)
        assertFalse("must not try to rejoin a closed room", "reconnecting" in a.events)
    }

    @Test
    fun hostingWorksAgainRightAfterClosing() {
        for (round in 1..3) {
            val events = HostEvents()
            val again = newHost(events)
            again.start(port)
            eventually("round $round hosting") { "hosting" in events.events }
            val a = Guest("a").also { it.client.connect("127.0.0.1", port) }
            eventually("round $round joining") { "in:a" in events.events }
            again.send(protocolMessage("ROOM_CLOSED", "host", JSONObject()))
            again.stop()
            eventually("round $round close") { "closed" in a.events }
        }
    }

    @Test
    fun participantReconnectsAndKeepsItsIdentity() {
        startHost()
        val a = guest("a")
        eventually("joining") { "in:a" in hostEvents.events }
        // The host's network drops without a goodbye.
        host.stop()
        eventually("loss") { "lost" in a.events }
        val secondEvents = HostEvents()
        val second = newHost(secondEvents)
        try {
            Thread.sleep(100)
            second.start(port)
            eventually("rejoining") { "in:a" in secondEvents.events }
            assertEquals(2, a.events.count { it == "connected" })
            assertEquals(1, secondEvents.events.count { it == "msg:HELLO" })
        } finally {
            a.client.disconnect()
            second.stop()
        }
    }

    @Test
    fun givesUpAfterRepeatedFailures() {
        startHost()
        val a = guest("a")
        eventually("joining") { "in:a" in hostEvents.events }
        host.stop()
        // Loopback refusal takes about two seconds per attempt on Windows.
        val deadline = System.nanoTime() + 40_000_000_000L
        while ("failed:RECONNECTION_FAILED" !in a.events && System.nanoTime() < deadline) Thread.sleep(20)
        assertTrue("events: ${a.events}", "failed:RECONNECTION_FAILED" in a.events)
        assertFalse(a.client.isActive)
    }

    @Test
    fun leavingIsReportedOnce() {
        startHost()
        val a = guest("a")
        eventually("joining") { "in:a" in hostEvents.events }
        a.client.disconnect()
        eventually("leaving") { "out:a" in hostEvents.events }
        Thread.sleep(200)
        assertEquals(1, hostEvents.events.count { it == "out:a" })
        assertFalse("lost" in a.events)
    }

    @Test
    fun aReturningParticipantReplacesItsOldConnectionQuietly() {
        startHost()
        guest("a")
        eventually("joining") { "in:a" in hostEvents.events }
        guest("a")
        eventually("second connection") { hostEvents.events.count { it == "in:a" } >= 2 }
        assertFalse("out:a" in hostEvents.events)
    }

    @Test
    fun silentPeersAreDropped() {
        val events = HostEvents()
        val strict = newHost(events, timeoutMs = 400)
        strict.start(port)
        eventually("hosting") { "hosting" in events.events }
        Socket("127.0.0.1", port).use { mute ->
            mute.getOutputStream().write(FramedConnection.frame(protocolMessage("HELLO", "mute")))
            eventually("joining") { "in:mute" in events.events }
            eventually("being dropped") { "out:mute" in events.events }
        }
        strict.stop()
    }

    @Test
    fun healthyIdlePeersAreNotDropped() {
        val events = HostEvents()
        val strict = newHost(events, timeoutMs = 600)
        strict.start(port)
        eventually("hosting") { "hosting" in events.events }
        val a = Guest("a", timeoutMs = 600).also { it.client.connect("127.0.0.1", port) }
        eventually("joining") { "in:a" in events.events }
        Thread.sleep(1_500)
        assertFalse("out:a" in events.events)
        assertFalse("lost" in a.events)
        a.client.disconnect()
        strict.stop()
    }

    @Test
    fun endingTheRoomWhileSomeoneLeavesIsSafe() {
        repeat(150) {
            val events = HostEvents()
            val racing = newHost(events)
            racing.start(port)
            eventually("hosting") { "hosting" in events.events }
            val socket = Socket("127.0.0.1", port)
            socket.getOutputStream().write(FramedConnection.frame(protocolMessage("HELLO", "a")))
            eventually("joining") { "in:a" in events.events }
            val leaving = Thread { socket.close() }.apply { start() }
            // Spread the two events across each other from round to round.
            val until = System.nanoTime() + it * 2_000L
            while (System.nanoTime() < until) Unit
            racing.stop()
            leaving.join()
        }
    }

    @Test
    fun participantsCannotCloseTheRoomForOthers() {
        startHost()
        val a = guest("a")
        eventually("joining") { "in:a" in hostEvents.events }
        a.client.send(protocolMessage("ROOM_CLOSED", "a"))
        a.client.send(protocolMessage("INTERNAL_PARTICIPANT_LEFT", "a"))
        a.client.send(protocolMessage("CHAT", "a"))
        eventually("chat") { "msg:CHAT" in hostEvents.events }
        assertFalse("msg:ROOM_CLOSED" in hostEvents.events)
        assertFalse("msg:INTERNAL_PARTICIPANT_LEFT" in hostEvents.events)
    }
}
