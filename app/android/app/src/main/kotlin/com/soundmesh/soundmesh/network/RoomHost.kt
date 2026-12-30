package com.soundmesh.soundmesh.network

import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

/** Accepts participants and routes messages to and from them. */
class RoomHost(
    private val listener: Listener,
    private val clock: () -> Long,
    private val heartbeatIntervalMs: () -> Long = { 5_000L },
    private val heartbeatTimeoutMs: () -> Long = { 15_000L },
) {
    /** Called from background threads. */
    interface Listener {
        fun onHosting()
        fun onHostingFailed(message: String)
        fun onParticipantConnected(participantId: String)
        fun onParticipantLeft(participantId: String)
        fun onMessage(raw: String)
    }

    private class Session(val server: ServerSocket) {
        val connections: MutableSet<FramedConnection> = ConcurrentHashMap.newKeySet()
        val participants = ConcurrentHashMap<String, FramedConnection>()
        @Volatile var stopped = false

        /**
         * Safe while connections come and go. Kotlin's toList() is not: it reads
         * the size first and throws if the only connection leaves in between.
         */
        fun snapshot(): List<FramedConnection> = ArrayList(connections)
    }

    @Volatile private var session: Session? = null

    val isHosting get() = session != null

    @Synchronized
    fun start(port: Int) {
        if (session != null) return
        val current = Session(ServerSocket())
        session = current
        thread("soundmesh-accept") { accept(current, port) }
    }

    private fun accept(current: Session, port: Int) {
        try {
            current.server.reuseAddress = true
            current.server.bind(InetSocketAddress(port))
        } catch (e: Exception) {
            if (retire(current)) listener.onHostingFailed(e.message ?: "Could not open port $port")
            return
        }
        listener.onHosting()
        thread("soundmesh-heartbeat") { heartbeat(current) }
        while (!current.stopped) {
            try {
                val socket = current.server.accept()
                val connection = FramedConnection(
                    socket, "soundmesh-participant",
                    onMessage = { from, raw -> receive(current, from, raw) },
                    onClosed = { closed(current, it) },
                )
                current.connections.add(connection)
                if (current.stopped) connection.close() else connection.start()
            } catch (e: Exception) {
                if (current.stopped || current.server.isClosed) break
            }
        }
        if (retire(current)) listener.onHostingFailed("The room's network connection was closed")
    }

    private fun receive(current: Session, from: FramedConnection, raw: String) {
        val json = parseMessage(raw) ?: return
        when (json.optString("messageType", "")) {
            "PING" -> from.send(
                protocolMessage(
                    "PONG", HOST_SENDER,
                    JSONObject().put("originalMessageId", json.optString("messageId", "")),
                ),
            )
            "PONG" -> Unit
            "TIME_SYNC_REQUEST" -> {
                val t2 = clock()
                val t1 = json.optJSONObject("payload")?.optLong("t1", 0L) ?: 0L
                from.send(
                    protocolMessage(
                        "TIME_SYNC_RESPONSE", HOST_SENDER,
                        JSONObject().put("t1", t1).put("t2", t2).put("t3", clock()),
                    ),
                )
            }
            // Only this device may announce departures or end the room.
            "INTERNAL_PARTICIPANT_LEFT", "ROOM_CLOSED" -> Unit
            "HELLO" -> {
                val id = json.optString("senderId", "")
                if (id.isEmpty()) return
                from.participantId = id
                // A returning participant replaces its dead connection quietly.
                val previous = current.participants.put(id, from)
                if (previous != null && previous !== from) previous.close()
                listener.onParticipantConnected(id)
                listener.onMessage(raw)
            }
            else -> if (from.participantId != null) listener.onMessage(raw)
        }
    }

    private fun closed(current: Session, connection: FramedConnection) {
        current.connections.remove(connection)
        val id = connection.participantId ?: return
        if (current.participants.remove(id, connection) && !current.stopped) listener.onParticipantLeft(id)
    }

    private fun heartbeat(current: Session) {
        while (!current.stopped) {
            val now = System.nanoTime()
            for (connection in current.connections) {
                if (now - connection.lastReceivedNs > heartbeatTimeoutMs() * 1_000_000) {
                    connection.close()
                } else if (connection.participantId != null) {
                    connection.send(protocolMessage("PING", HOST_SENDER))
                }
            }
            Thread.sleep(heartbeatIntervalMs())
        }
    }

    /**
     * Send to every participant, or only to the one named by the payload's
     * `targetParticipantId`.
     */
    fun send(raw: String): Boolean {
        val current = session ?: return false
        val target = parseMessage(raw)?.optJSONObject("payload")?.optString("targetParticipantId", "")
        if (!target.isNullOrEmpty()) return current.participants[target]?.send(raw) ?: false
        val frame = FramedConnection.frame(raw)
        return current.participants.values.fold(true) { all, connection -> connection.sendFrame(frame) && all }
    }

    fun sendTo(participantId: String, raw: String): Boolean =
        session?.participants?.get(participantId)?.send(raw) ?: false

    fun broadcastAudio(raw: String) {
        val current = session ?: return
        if (current.participants.isEmpty()) return
        val frame = FramedConnection.frame(raw)
        for (connection in current.participants.values) connection.sendFrame(frame, droppable = true)
    }

    /** Stop hosting. Messages already queued, such as ROOM_CLOSED, are still delivered. */
    fun stop() {
        val current = synchronized(this) { session.also { session = null } } ?: return
        current.stopped = true
        runCatching { current.server.close() }
        val open = current.snapshot()
        open.forEach { it.finish() }
        thread("soundmesh-host-close") {
            Thread.sleep(CLOSE_GRACE_MS)
            open.forEach { it.close() }
        }
    }

    @Synchronized
    private fun retire(current: Session): Boolean {
        if (session !== current) return false
        session = null
        current.stopped = true
        runCatching { current.server.close() }
        current.snapshot().forEach { it.close() }
        return true
    }

    private fun thread(name: String, body: () -> Unit) {
        Thread(body, name).apply { isDaemon = true }.start()
    }

    private companion object {
        const val HOST_SENDER = "host"
        const val CLOSE_GRACE_MS = 1_000L
    }
}
