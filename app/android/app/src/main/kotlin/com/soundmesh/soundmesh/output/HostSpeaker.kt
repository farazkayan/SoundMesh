package com.soundmesh.soundmesh.output

import android.app.Activity
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.util.Log
import com.soundmesh.soundmesh.playback.JitterBuffer
import com.soundmesh.soundmesh.transport.AudioPacket
import com.soundmesh.soundmesh.transport.AudioReceiveEngine

/**
 * Makes the host's own speaker play in time with the participants.
 *
 * The music app on the host plays immediately, while everyone else hears it one
 * playout delay later. So while sharing, media volume is turned down to zero
 * (capture happens before volume is applied) and the captured audio is played
 * back on the shared timeline through the alarm channel, whose volume is
 * separate. Both volumes are put back afterwards.
 */
class HostSpeaker(
    private val activity: Activity,
    private val output: AudioOutputEngine,
) {
    private val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val buffer = JitterBuffer()
    @Volatile private var active = false
    private var heardAudio = false
    private var silentSincePackets = 0

    @Synchronized
    fun start(sampleRate: Int, channelCount: Int, playoutDelayMs: Long) {
        stop()
        if (!swapVolumes()) return
        buffer.clear()
        heardAudio = false
        silentSincePackets = 0
        output.start(
            AudioOutputEngine.Config(sampleRate, channelCount, playoutDelayMs, AudioAttributes.USAGE_ALARM) { 0L },
            buffer,
        )
        active = true
        activity.runOnUiThread { activity.volumeControlStream = AudioManager.STREAM_ALARM }
    }

    /** Called on the capture thread. */
    fun onPacket(packet: AudioPacket) {
        if (!active) return
        if (AudioReceiveEngine.peakOf(packet.payload) >= AudioReceiveEngine.SILENCE_PEAK) {
            heardAudio = true
            silentSincePackets = 0
        } else if (++silentSincePackets >= SILENT_PACKETS_BEFORE_FALLBACK) {
            silentSincePackets = 0
            // Music is playing but arrives silent: either this phone applies
            // volume before capture or the app blocks capture. Let the host
            // hear its music rather than nothing.
            if (!heardAudio && audio.isMusicActive) {
                Log.w(TAG, "Captured audio is silent while media volume is zero; using direct playback")
                stop()
                return
            }
        }
        buffer.offer(packet)
    }

    @Synchronized
    fun stop() {
        if (!active) return
        active = false
        output.stop()
        buffer.clear()
        restoreVolumes(activity)
        activity.runOnUiThread { activity.volumeControlStream = AudioManager.USE_DEFAULT_STREAM_TYPE }
    }

    private fun swapVolumes(): Boolean {
        val music = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val alarm = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val saved = prefs(activity).edit().putInt(KEY_MUSIC, music).putInt(KEY_ALARM, alarm).commit()
        if (!saved) return false
        return try {
            val level = music.toDouble() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = Math.round(level * audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)).toInt()
            audio.setStreamVolume(AudioManager.STREAM_ALARM, maxOf(target, 1), 0)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Volume cannot be changed right now; host keeps direct playback", e)
            restoreVolumes(activity)
            false
        }
    }

    companion object {
        private const val TAG = "HostSpeaker"
        private const val KEY_MUSIC = "music"
        private const val KEY_ALARM = "alarm"

        /** 3 seconds of 20 ms packets. */
        private const val SILENT_PACKETS_BEFORE_FALLBACK = 150

        private fun prefs(context: Context) =
            context.getSharedPreferences("soundmesh_host_volume", Context.MODE_PRIVATE)

        /** Also called at launch, in case the app was killed while sharing. */
        fun restoreVolumes(context: Context) {
            val prefs = prefs(context)
            if (!prefs.contains(KEY_MUSIC)) return
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            runCatching {
                // If the user has turned media up themselves, leave it alone.
                if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, prefs.getInt(KEY_MUSIC, 0), 0)
                }
                audio.setStreamVolume(AudioManager.STREAM_ALARM, prefs.getInt(KEY_ALARM, 1), 0)
            }.onSuccess { prefs.edit().clear().apply() }
        }
    }
}
