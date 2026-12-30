package com.soundmesh.soundmesh.playback

import com.soundmesh.soundmesh.transport.AudioPacket
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Where audio is rendered. Implemented by AudioTrack on a device and by a simulation in tests. */
interface AudioSink {
    /** Blocks until written. Returns bytes written, or a negative value on failure. */
    fun write(data: ByteArray, offset: Int, length: Int): Int

    /**
     * Local clock time at which the next frame written will leave the speaker,
     * or null while that is not known yet.
     */
    fun nextFramePresentationNs(): Long?
}

/**
 * Plays every packet at `captureTime + playoutDelay` on the host's clock.
 *
 * Because each device compares when sound will actually leave its speaker with
 * that shared target, differences in network delay, buffering and audio latency
 * all cancel out. Large errors are fixed by inserting silence or skipping
 * frames; small ones (clock drift) by stretching packets by a few frames, which
 * is inaudible.
 */
class PlayoutEngine(
    private val buffer: JitterBuffer,
    private val sink: AudioSink,
    private val sampleRate: Int,
    channelCount: Int,
    private val playoutDelayNs: Long,
    /** Host clock minus local clock, or null until known. The host itself uses 0. */
    private val clockOffsetNs: () -> Long?,
) {
    private val bytesPerFrame = channelCount * 2
    private val channels = channelCount
    private val silence = ByteArray(sampleRate / 1000 * SILENCE_CHUNK_MS * bytesPerFrame)
    private var scratch = ByteArray(0)
    private var expectedSequence = -1
    private var smoothedErrorNs = 0.0

    /** True while output is aligned to the shared timeline. */
    @Volatile var locked = false
        private set

    /** Smoothed alignment error; positive means late. Meaningful only while [locked]. */
    @Volatile var errorNs = 0L
        private set

    @Volatile var underruns = 0L
        private set

    @Volatile var lateDrops = 0L
        private set

    /** Do one unit of work. Returns false if the sink failed and playback should end. */
    fun step(): Boolean {
        val offset = clockOffsetNs()
        val presentationNs = sink.nextFramePresentationNs()
        // Silence keeps the output running so its timing becomes and stays measurable.
        if (offset == null || presentationNs == null) return writeSilence(silenceFrames())

        val packet = buffer.peek()
        if (packet == null) {
            if (locked) {
                underruns++
                locked = false
            }
            return writeSilence(silenceFrames() / 2)
        }

        val frames = packet.payload.size / bytesPerFrame
        val error = presentationNs - (packet.captureTimestampNanos + playoutDelayNs - offset)

        if (frames == 0 || error >= framesToNs(frames)) {
            // Entirely in the past.
            buffer.poll()
            lateDrops++
            locked = false
            return true
        }

        if (locked) {
            smoothedErrorNs += (error - smoothedErrorNs) * ERROR_SMOOTHING
            val lostSequence = packet.sequenceNumber != expectedSequence
            if (lostSequence || abs(smoothedErrorNs) > RELOCK_SMOOTHED_NS || abs(error) > RELOCK_INSTANT_NS) {
                locked = false
            }
        }

        if (!locked) return align(packet, frames, error)

        buffer.poll()
        expectedSequence = packet.sequenceNumber + 1
        errorNs = smoothedErrorNs.roundToLong()
        val trim = (nsToFrames(smoothedErrorNs) * CORRECTION_GAIN)
            .roundToInt().coerceIn(-MAX_STRETCH_FRAMES, MAX_STRETCH_FRAMES)
        return if (trim == 0) {
            writeFully(packet.payload, 0, frames * bytesPerFrame)
        } else {
            writeStretched(packet.payload, frames, frames - trim)
        }
    }

    /** Get exactly onto the timeline by waiting or by skipping into the packet. */
    private fun align(packet: AudioPacket, frames: Int, errorNs: Long): Boolean {
        val errorFrames = nsToFrames(errorNs.toDouble()).roundToInt()
        if (errorFrames < 0) {
            val wait = minOf(-errorFrames, silenceFrames())
            if (!writeSilence(wait)) return false
            if (wait < -errorFrames) return true
        }
        val skip = errorFrames.coerceIn(0, frames - 1)
        buffer.poll()
        locked = true
        smoothedErrorNs = 0.0
        this.errorNs = 0
        expectedSequence = packet.sequenceNumber + 1
        val faded = packet.payload.copyOfRange(skip * bytesPerFrame, frames * bytesPerFrame)
        fadeIn(faded)
        return writeFully(faded, 0, faded.size)
    }

    private fun writeStretched(source: ByteArray, inFrames: Int, outFrames: Int): Boolean {
        if (inFrames < 2 || outFrames < 2) return writeFully(source, 0, inFrames * bytesPerFrame)
        val size = outFrames * bytesPerFrame
        if (scratch.size < size) scratch = ByteArray(size)
        val ratio = (inFrames - 1).toDouble() / (outFrames - 1)
        for (i in 0 until outFrames) {
            val position = i * ratio
            val index = position.toInt().coerceAtMost(inFrames - 2)
            val fraction = position - index
            for (c in 0 until channels) {
                val a = sampleAt(source, index * channels + c)
                val b = sampleAt(source, (index + 1) * channels + c)
                putSample(scratch, i * channels + c, (a + (b - a) * fraction).roundToInt())
            }
        }
        return writeFully(scratch, 0, size)
    }

    private fun fadeIn(data: ByteArray) {
        val total = data.size / bytesPerFrame
        val length = minOf(total, sampleRate * FADE_MS / 1000)
        for (i in 0 until length) {
            for (c in 0 until channels) {
                val at = i * channels + c
                putSample(data, at, sampleAt(data, at) * i / length)
            }
        }
    }

    private fun writeSilence(frames: Int) = writeFully(silence, 0, frames * bytesPerFrame)

    private fun writeFully(data: ByteArray, offset: Int, length: Int): Boolean {
        var done = 0
        while (done < length) {
            val written = sink.write(data, offset + done, length - done)
            if (written <= 0) return false
            done += written
        }
        return true
    }

    private fun silenceFrames() = silence.size / bytesPerFrame
    private fun framesToNs(frames: Int) = frames * 1_000_000_000L / sampleRate
    private fun nsToFrames(ns: Double) = ns * sampleRate / 1e9

    private fun sampleAt(data: ByteArray, index: Int): Int =
        (data[index * 2 + 1].toInt() shl 8) or (data[index * 2].toInt() and 0xFF)

    private fun putSample(data: ByteArray, index: Int, value: Int) {
        data[index * 2] = value.toByte()
        data[index * 2 + 1] = (value shr 8).toByte()
    }

    private companion object {
        const val SILENCE_CHUNK_MS = 10
        const val FADE_MS = 3
        const val ERROR_SMOOTHING = 0.1
        const val CORRECTION_GAIN = 0.03

        /** At most 4 frames in an 882-frame packet: under 0.5 % speed change. */
        const val MAX_STRETCH_FRAMES = 4
        const val RELOCK_SMOOTHED_NS = 12_000_000.0
        const val RELOCK_INSTANT_NS = 60_000_000L
    }
}
