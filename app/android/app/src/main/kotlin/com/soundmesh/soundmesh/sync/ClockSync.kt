package com.soundmesh.soundmesh.sync

/**
 * Estimates the offset between this device's monotonic clock and the host's
 * from NTP-style request/response exchanges.
 *
 * offset = hostClock - localClock, so hostTime = localTime + offset.
 *
 * Network delay is only ever added, never removed, so the exchanges with the
 * shortest round trip carry the least error. Estimates therefore weight samples
 * by round trip plus an ageing penalty that accounts for the two crystals
 * running at slightly different rates.
 */
class ClockSync(
    private val maxSamples: Int = 40,
    private val maxAgeNs: Long = 30_000_000_000L,
) {
    enum class State { UNSYNCHRONIZED, SYNCHRONIZING, SYNCHRONIZED, DEGRADED }

    data class Estimate(
        val offsetNs: Long,
        val rttNs: Long,
        val uncertaintyNs: Long,
        val sampleCount: Int,
        val state: State,
    )

    private class Sample(val offsetNs: Long, val rttNs: Long, val atNs: Long)

    private val samples = ArrayDeque<Sample>()

    /**
     * @param t1 local clock when the request was sent
     * @param t2 host clock when it was received
     * @param t3 host clock when the reply was sent
     * @param t4 local clock when the reply was received
     * @return false if the exchange was unusable and ignored
     */
    @Synchronized
    fun addSample(t1: Long, t2: Long, t3: Long, t4: Long): Boolean {
        val rtt = (t4 - t1) - (t3 - t2)
        if (t4 < t1 || t3 < t2 || rtt < 0 || rtt > MAX_RTT_NS) return false
        samples.addLast(Sample(((t2 - t1) + (t3 - t4)) / 2, rtt, t4))
        while (samples.size > maxSamples) samples.removeFirst()
        return true
    }

    @Synchronized
    fun estimate(nowNs: Long): Estimate? {
        while (samples.isNotEmpty() && nowNs - samples.first().atNs > maxAgeNs) samples.removeFirst()
        if (samples.isEmpty()) return null

        fun score(s: Sample): Long = s.rttNs / 2 + (nowNs - s.atNs).coerceAtLeast(0) / DRIFT_DIVISOR

        val best = samples.minByOrNull { score(it) }!!
        val bestScore = score(best)
        // Averaging relative to the best offset keeps the arithmetic small and exact.
        var weightSum = 0.0
        var deltaSum = 0.0
        for (s in samples) {
            val excessMs = (score(s) - bestScore) / 1e6
            val weight = 1.0 / ((excessMs + 0.1) * (excessMs + 0.1))
            weightSum += weight
            deltaSum += weight * (s.offsetNs - best.offsetNs)
        }
        val state = when {
            samples.size < MIN_SAMPLES -> State.SYNCHRONIZING
            bestScore <= GOOD_UNCERTAINTY_NS -> State.SYNCHRONIZED
            else -> State.DEGRADED
        }
        return Estimate(
            offsetNs = best.offsetNs + (deltaSum / weightSum).toLong(),
            rttNs = best.rttNs,
            uncertaintyNs = bestScore,
            sampleCount = samples.size,
            state = state,
        )
    }

    @Synchronized
    fun reset() = samples.clear()

    companion object {
        const val MIN_SAMPLES = 5
        private const val MAX_RTT_NS = 1_000_000_000L
        private const val GOOD_UNCERTAINTY_NS = 10_000_000L

        /** Assume clocks diverge by up to 50 ppm: 1 ns of doubt per 20 000 ns of age. */
        private const val DRIFT_DIVISOR = 20_000L
    }
}
