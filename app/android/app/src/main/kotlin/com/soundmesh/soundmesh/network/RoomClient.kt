package com.soundmesh.soundmesh.network

import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Participant's connection to the host, including heartbeats and reconnection. */
class RoomClient(
    private val listener: Listener,
    private val heartbeatIntervalMs: () -> Long = { 5_000L },
    private val heartbeatTimeoutMs: () -> Long = { 15_000L },
    private val retryDelayMs: (attempt: Int) -> Long = { minOf(500L shl (it - 1), 5_000L) },
) {
    /** Called from background threads. */
    interface Listener {
        fun onConnecting()
        fun onConnected()
        fun onReconnecting()
        /** The connection dropped; audio should stop until reconnected. */
        fun onConnectionLost()
        /** Gave up, or never connected. */
        fun onFailed(code: String, message: String)
        /** The host ended the room. */
        fun onRoomClosed()
        fun onMessage(raw: String, type: String, json: org.json.JSONObject)
    }

    private inner class Session(val ip: String, val port: Int) {
        val cancelled = CountDownLatch(1)
        @Volatile var connection: FramedConnection? = null
        @Volatile var roomClosed = false
        val active get() = cancelled.count > 0 && session === this
    }

    @Volatile private var session: Session? = null

    val isActive get() = session != null

    @Synchronized
    fun connect(ip: String, port: Int) {
        disconnect()
        val current = Session(ip, port)
        session = current
        Thread({ run(current) }, "soundmesh-client").apply { isDaemon = true }.start()
    }

    private fun run(current: Session) {
        listener.onConnecting()
        var attempt = 0
        var everConnected = false
        while (current.active) {
            val ended = CountDownLatch(1)
            val failure = open(current, ended)
            if (failure == null) {
                everConnected = true
                val connectedAt = System.nanoTime()
                watch(current, ended)
                if (!current.active) return
                listener.onConnectionLost()
                if (current.roomClosed) {
                    if (retire(current)) listener.onRoomClosed()
                    return
                }
                // A connection that drops straight away must still use up attempts.
                if (System.nanoTime() - connectedAt > STABLE_NS) attempt = 0
            } else if (!everConnected) {
                if (retire(current)) listener.onFailed(codeFor(failure), "${failure.javaClass.simpleName}: ${failure.message}")
                return
            }
            if (++attempt > MAX_RECONNECT_ATTEMPTS) {
                if (retire(current)) listener.onFailed("RECONNECTION_FAILED", "Lost connection to the host")
                return
            }
            if (!current.active) return
            listener.onReconnecting()
            if (current.cancelled.await(retryDelayMs(attempt), TimeUnit.MILLISECONDS)) return
        }
    }

    private fun open(current: Session, ended: CountDownLatch): Exception? {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(current.ip, current.port), CONNECT_TIMEOUT_MS)
        } catch (e: Exception) {
            runCatching { socket.close() }
            return e
        }
        val connection = FramedConnection(
            socket, "soundmesh-host",
            onMessage = { from, raw -> receive(current, from, raw) },
            onClosed = { ended.countDown() },
        )
        current.connection = connection
        if (!current.active) {
            connection.close()
            return null
        }
        // Announced before reading starts so replies cannot overtake it.
        listener.onConnected()
        connection.start()
        return null
    }

    private fun receive(current: Session, from: FramedConnection, raw: String) {
        if (!current.active) return
        val json = parseMessage(raw) ?: return
        when (val type = json.optString("messageType", "")) {
            "PING" -> from.send(protocolMessage("PONG", "participant"))
            "PONG" -> Unit
            else -> {
                if (type == "ROOM_CLOSED") current.roomClosed = true
                listener.onMessage(raw, type, json)
                if (type == "ROOM_CLOSED") from.close()
            }
        }
    }

    private fun watch(current: Session, ended: CountDownLatch) {
        val connection = current.connection ?: return
        while (!ended.await(heartbeatIntervalMs(), TimeUnit.MILLISECONDS)) {
            if (System.nanoTime() - connection.lastReceivedNs > heartbeatTimeoutMs() * 1_000_000) {
                connection.close()
                return
            }
            connection.send(protocolMessage("PING", "participant"))
        }
    }

    fun send(raw: String): Boolean = session?.connection?.send(raw) ?: false

    @Synchronized
    fun disconnect() {
        val current = session ?: return
        session = null
        current.cancelled.countDown()
        current.connection?.finish()
        // finish() lets queued messages out; make sure a dead link cannot linger.
        val connection = current.connection ?: return
        Thread({
            Thread.sleep(CLOSE_GRACE_MS)
            connection.close()
        }, "soundmesh-client-close").apply { isDaemon = true }.start()
    }

    @Synchronized
    private fun retire(current: Session): Boolean {
        if (session !== current) return false
        session = null
        return true
    }

    private fun codeFor(e: Exception): String = when (e) {
        is SocketTimeoutException -> "CONNECTION_TIMEOUT"
        is NoRouteToHostException -> "NETWORK_UNREACHABLE"
        is ConnectException ->
            if (e.message?.contains("unreachable", ignoreCase = true) == true) "NETWORK_UNREACHABLE"
            else "CONNECTION_REFUSED"
        is UnknownHostException -> "UNKNOWN_HOST"
        else -> "SOCKET_ERROR"
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val MAX_RECONNECT_ATTEMPTS = 8
        const val STABLE_NS = 10_000_000_000L
        const val CLOSE_GRACE_MS = 1_000L
    }
}
