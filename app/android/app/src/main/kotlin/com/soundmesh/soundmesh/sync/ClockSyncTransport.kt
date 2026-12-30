package com.soundmesh.soundmesh.sync

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Clock exchanges use UDP on the room's port number. Sharing the TCP connection
 * would leave them queued behind audio, which skews the measured offset.
 */
internal object ClockPacket {
    const val SIZE = 29
    private const val MAGIC = 0x534D4331 // "SMC1"
    const val REQUEST: Byte = 1
    const val RESPONSE: Byte = 2

    class Fields(val type: Byte, val t1: Long, val t2: Long, val t3: Long)

    fun write(target: ByteArray, type: Byte, t1: Long, t2: Long, t3: Long) {
        ByteBuffer.wrap(target).putInt(MAGIC).put(type).putLong(t1).putLong(t2).putLong(t3)
    }

    fun read(data: ByteArray, length: Int): Fields? {
        if (length != SIZE) return null
        val buffer = ByteBuffer.wrap(data)
        if (buffer.getInt() != MAGIC) return null
        return Fields(buffer.get(), buffer.getLong(), buffer.getLong(), buffer.getLong())
    }
}

/** Host side: answers clock requests. */
class ClockSyncServer(private val clock: () -> Long) {
    @Volatile private var socket: DatagramSocket? = null

    /** Throws if the port cannot be bound. */
    fun start(port: Int) {
        stop()
        val bound = DatagramSocket(null)
        bound.reuseAddress = true
        bound.bind(InetSocketAddress(port))
        socket = bound
        Thread({ serve(bound) }, "soundmesh-clock-server").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun serve(bound: DatagramSocket) {
        val data = ByteArray(64)
        while (!bound.isClosed) {
            try {
                val packet = DatagramPacket(data, data.size)
                bound.receive(packet)
                val t2 = clock()
                val request = ClockPacket.read(data, packet.length) ?: continue
                if (request.type != ClockPacket.REQUEST) continue
                ClockPacket.write(data, ClockPacket.RESPONSE, request.t1, t2, clock())
                packet.setData(data, 0, ClockPacket.SIZE)
                bound.send(packet)
            } catch (e: Exception) {
                if (bound.isClosed) return
            }
        }
    }

    fun stop() {
        socket?.close()
        socket = null
    }
}

/**
 * Participant side: measures quickly at first so playback can start promptly,
 * then keeps measuring to follow drift.
 */
class ClockSyncClient(
    private val clockSync: ClockSync,
    private val clock: () -> Long,
    /** Called with t1 when UDP gets no answers, to ask over the room connection instead. */
    private val requestOverRoomConnection: (t1: Long) -> Unit = {},
) {
    private var running: AtomicBoolean? = null
    private var socket: DatagramSocket? = null

    @Synchronized
    fun start(host: InetAddress, port: Int) {
        stop()
        clockSync.reset()
        val active = AtomicBoolean(true)
        val udp = DatagramSocket()
        running = active
        socket = udp
        Thread({ measure(udp, host, port, active) }, "soundmesh-clock-client").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun measure(udp: DatagramSocket, host: InetAddress, port: Int, active: AtomicBoolean) {
        val out = ByteArray(ClockPacket.SIZE)
        val incoming = ByteArray(64)
        var answered = 0
        var missedInARow = 0
        udp.soTimeout = REPLY_TIMEOUT_MS
        while (active.get()) {
            val t1 = clock()
            var ok = false
            try {
                ClockPacket.write(out, ClockPacket.REQUEST, t1, 0, 0)
                udp.send(DatagramPacket(out, out.size, host, port))
                while (!ok) {
                    val packet = DatagramPacket(incoming, incoming.size)
                    udp.receive(packet)
                    val t4 = clock()
                    val reply = ClockPacket.read(incoming, packet.length) ?: continue
                    // A reply to an earlier, timed-out request must not be paired with this one.
                    if (reply.type != ClockPacket.RESPONSE || reply.t1 != t1) continue
                    if (active.get()) clockSync.addSample(t1, reply.t2, reply.t3, t4)
                    ok = true
                }
            } catch (e: SocketTimeoutException) {
                // Lost or late; try again below.
            } catch (e: Exception) {
                if (!active.get()) return
            }
            if (ok) {
                answered++
                missedInARow = 0
            } else if (++missedInARow >= MISSES_BEFORE_FALLBACK && active.get()) {
                requestOverRoomConnection(clock())
            }
            try {
                Thread.sleep(if (answered < BURST_COUNT) BURST_INTERVAL_MS else STEADY_INTERVAL_MS)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    @Synchronized
    fun stop() {
        running?.set(false)
        running = null
        socket?.close()
        socket = null
    }

    private companion object {
        const val REPLY_TIMEOUT_MS = 300
        const val MISSES_BEFORE_FALLBACK = 3
        const val BURST_COUNT = 12
        const val BURST_INTERVAL_MS = 40L
        const val STEADY_INTERVAL_MS = 500L
    }
}
