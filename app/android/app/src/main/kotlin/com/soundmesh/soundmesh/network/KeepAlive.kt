package com.soundmesh.soundmesh.network

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager

/**
 * Holds the CPU and Wi-Fi awake while in a room. Wi-Fi power saving otherwise
 * delays packets by 100 ms or more, which ruins both audio and clock measurement.
 */
class KeepAlive(context: Context) {
    private val wake = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "soundmesh:room")
        .apply { setReferenceCounted(false) }

    @Suppress("DEPRECATION")
    private val wifi = (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
        .createWifiLock(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else WifiManager.WIFI_MODE_FULL_HIGH_PERF,
            "soundmesh:room",
        )
        .apply { setReferenceCounted(false) }

    fun acquire() {
        wake.acquire(MAX_SESSION_MS)
        wifi.acquire()
    }

    fun release() {
        if (wake.isHeld) wake.release()
        if (wifi.isHeld) wifi.release()
    }

    private companion object {
        /** Backstop so a bug can never drain a battery indefinitely. */
        const val MAX_SESSION_MS = 12 * 60 * 60 * 1_000L
    }
}
