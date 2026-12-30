package com.soundmesh.soundmesh.playback

import kotlin.math.abs

/**
 * Turns jittery "this read just finished" times into evenly spaced timestamps
 * for the first frame of each captured chunk.
 */
class StreamTimeline(private val sampleRate: Int) {
    private var nextNs = 0L
    private var started = false

    fun stamp(readCompletedNs: Long, frames: Int): Long {
        val durationNs = frames * 1_000_000_000L / sampleRate
        val observed = readCompletedNs - durationNs
        if (!started || abs(observed - nextNs) > REANCHOR_NS) {
            nextNs = observed
            started = true
        } else {
            nextNs += (observed - nextNs) / SMOOTHING
        }
        val stamp = nextNs
        nextNs += durationNs
        return stamp
    }

    private companion object {
        const val REANCHOR_NS = 80_000_000L
        const val SMOOTHING = 64
    }
}
