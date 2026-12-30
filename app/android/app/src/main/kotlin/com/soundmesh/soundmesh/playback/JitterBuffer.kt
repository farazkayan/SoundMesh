package com.soundmesh.soundmesh.playback

import com.soundmesh.soundmesh.transport.AudioPacket
import java.util.TreeMap

/** Holds received audio, in sequence order, until its play time. Thread-safe. */
class JitterBuffer(private val capacity: Int = DEFAULT_CAPACITY) {
    private val packets = TreeMap<Int, AudioPacket>()
    private var lastTaken = -1

    var overflowed = 0L
        @Synchronized get
        private set

    /** @return false if the packet is a duplicate or its turn has already passed. */
    @Synchronized
    fun offer(packet: AudioPacket): Boolean {
        if (packet.sequenceNumber <= lastTaken || packets.containsKey(packet.sequenceNumber)) return false
        packets[packet.sequenceNumber] = packet
        if (packets.size > capacity) {
            lastTaken = packets.pollFirstEntry()!!.key
            overflowed++
        }
        return true
    }

    @Synchronized
    fun peek(): AudioPacket? = packets.firstEntry()?.value

    @Synchronized
    fun poll(): AudioPacket? = packets.pollFirstEntry()?.also { lastTaken = it.key }?.value

    @Synchronized
    fun size(): Int = packets.size

    @Synchronized
    fun clear() {
        packets.clear()
        lastTaken = -1
        overflowed = 0
    }

    companion object {
        /** 2 seconds of 20 ms packets, well above the playout delay. */
        const val DEFAULT_CAPACITY = 100
    }
}
