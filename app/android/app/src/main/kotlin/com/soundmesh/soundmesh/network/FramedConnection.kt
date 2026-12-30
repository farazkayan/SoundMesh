package com.soundmesh.soundmesh.network

import com.soundmesh.soundmesh.FrameDecoder
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One TCP connection carrying length-prefixed JSON messages. All writes go
 * through a single writer thread so frames never interleave.
 */
class FramedConnection(
    private val socket: Socket,
    name: String,
    private val onMessage: (FramedConnection, String) -> Unit,
    /** Called exactly once, from a background thread, however the connection ends. */
    private val onClosed: (FramedConnection) -> Unit,
) {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val closed = AtomicBoolean(false)
    @Volatile private var finishing = false

    /** Identity announced by the peer in HELLO (host side only). */
    @Volatile var participantId: String? = null

    /** Any traffic proves the peer is alive, not only heartbeat replies. */
    @Volatile var lastReceivedNs = System.nanoTime()
        private set

    val isClosed get() = closed.get()

    private val reader = Thread(::readLoop, "$name-reader").apply { isDaemon = true }
    private val writer = Thread(::writeLoop, "$name-writer").apply { isDaemon = true }

    fun start() {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        reader.start()
        writer.start()
    }

    fun send(json: String): Boolean = sendFrame(frame(json))

    /**
     * @param droppable audio is refused once a slow link has built up a backlog:
     *   it would arrive after its play time, and would delay control messages.
     */
    fun sendFrame(frame: ByteArray, droppable: Boolean = false): Boolean {
        if (closed.get() || finishing) return false
        if (droppable && queue.size > MAX_AUDIO_BACKLOG) return false
        return queue.offer(frame)
    }

    /** Deliver everything already queued, then close. */
    fun finish() {
        finishing = true
        queue.offer(END)
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
        queue.clear()
        queue.offer(END)
        onClosed(this)
    }

    private fun readLoop() {
        try {
            val input = socket.getInputStream()
            val data = ByteArray(16 * 1024)
            val decoder = FrameDecoder()
            while (!closed.get()) {
                val count = input.read(data)
                if (count < 0) break
                lastReceivedNs = System.nanoTime()
                for (message in decoder.accept(data, 0, count)) onMessage(this, message)
            }
        } catch (e: Exception) {
            // The socket failed or was closed; both end the connection below.
        }
        close()
    }

    private fun writeLoop() {
        try {
            val output = socket.getOutputStream()
            while (true) {
                val frame = queue.take()
                if (frame === END) break
                output.write(frame)
            }
            output.flush()
        } catch (e: Exception) {
            // Same as above.
        }
        close()
    }

    companion object {
        private val END = ByteArray(0)

        /** About 1.2 seconds of 20 ms packets. */
        private const val MAX_AUDIO_BACKLOG = 60

        fun frame(json: String): ByteArray {
            val payload = json.toByteArray(StandardCharsets.UTF_8)
            val size = payload.size
            val frame = ByteArray(4 + size)
            frame[0] = (size shr 24).toByte()
            frame[1] = (size shr 16).toByte()
            frame[2] = (size shr 8).toByte()
            frame[3] = size.toByte()
            System.arraycopy(payload, 0, frame, 4, size)
            return frame
        }
    }
}
