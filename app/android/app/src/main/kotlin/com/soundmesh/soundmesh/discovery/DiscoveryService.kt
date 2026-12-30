package com.soundmesh.soundmesh.discovery

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.soundmesh.soundmesh.network.LocalNetwork
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Announces a room by UDP broadcast, and finds rooms by their 6-digit code. */
class DiscoveryService(private val context: Context) {

    data class RoomAnnouncement(
        val code: String,
        val hostIp: String,
        val hostPort: Int,
        val protocolVersion: Int,
        val roomId: String,
        val hostName: String?,
        val expiresAt: Long? = null,
    )

    private class Scan(val socket: DatagramSocket) {
        @Volatile var stopped = false
    }

    private var broadcaster: ScheduledExecutorService? = null
    private var broadcastSocket: DatagramSocket? = null
    private var scan: Scan? = null

    fun hasLocalNetworkPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(android.Manifest.permission.NEARBY_WIFI_DEVICES) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    @Synchronized
    fun startBroadcast(
        code: String,
        hostIp: String,
        hostPort: Int,
        roomId: String,
        hostName: String?,
        expiresAt: Long?,
        intervalSeconds: Int,
    ): Boolean {
        stopBroadcast()
        val socket = try {
            // Any free port: DISCOVERY_PORT must stay available for scanning.
            DatagramSocket().apply { broadcast = true }
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the announcement socket", e)
            return false
        }
        broadcastSocket = socket
        broadcaster = Executors.newSingleThreadScheduledExecutor().apply {
            scheduleWithFixedDelay({
                // Looked up each time so changing network keeps the room findable.
                val addresses = LocalNetwork.addresses()
                val targets = addresses.map {
                    it.ip.hostAddress to (it.broadcast ?: InetAddress.getByName(LIMITED_BROADCAST))
                }.ifEmpty { listOf(hostIp to InetAddress.getByName(LIMITED_BROADCAST)) }
                for ((ip, target) in targets) {
                    val data = encode(code, ip ?: hostIp, hostPort, roomId, hostName, expiresAt)
                    runCatching { socket.send(DatagramPacket(data, data.size, target, DISCOVERY_PORT)) }
                        .onFailure { if (!socket.isClosed) Log.w(TAG, "Announcement to $target failed: ${it.message}") }
                }
            }, 0, intervalSeconds.coerceAtLeast(1).toLong(), TimeUnit.SECONDS)
        }
        return true
    }

    @Synchronized
    fun stopBroadcast() {
        broadcaster?.shutdownNow()
        broadcaster = null
        broadcastSocket?.close()
        broadcastSocket = null
    }

    /**
     * Listen for [targetCode]. Exactly one callback is made, from a background
     * thread, unless the scan is stopped first.
     *
     * @return false if listening could not start
     */
    @Synchronized
    fun startScan(
        targetCode: String,
        timeoutSeconds: Int,
        onAnnouncement: (RoomAnnouncement) -> Unit,
        onTimeout: () -> Unit,
    ): Boolean {
        stopScan()
        val socket = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 500
                bind(InetSocketAddress(DISCOVERY_PORT))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not listen for rooms", e)
            return false
        }
        val current = Scan(socket)
        scan = current
        Thread({
            val found = listen(current, targetCode, timeoutSeconds * 1_000L)
            socket.close()
            if (!current.stopped) if (found != null) onAnnouncement(found) else onTimeout()
        }, "soundmesh-scan").apply { isDaemon = true }.start()
        return true
    }

    private fun listen(current: Scan, targetCode: String, timeoutMs: Long): RoomAnnouncement? {
        // Many phones discard broadcasts unless this is held.
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("soundmesh:scan").apply { setReferenceCounted(false) }
        runCatching { lock.acquire() }
        try {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            val data = ByteArray(MAX_PAYLOAD_SIZE)
            while (!current.stopped && SystemClock.elapsedRealtime() < deadline) {
                try {
                    val packet = DatagramPacket(data, data.size)
                    current.socket.receive(packet)
                    val announcement = decode(String(data, 0, packet.length, StandardCharsets.UTF_8)) ?: continue
                    // The address it came from is known to be reachable.
                    if (announcement.code == targetCode) {
                        return announcement.copy(hostIp = packet.address.hostAddress ?: announcement.hostIp)
                    }
                } catch (e: SocketTimeoutException) {
                    // Check the deadline and keep listening.
                } catch (e: Exception) {
                    if (current.stopped || current.socket.isClosed) return null
                }
            }
            return null
        } finally {
            runCatching { if (lock.isHeld) lock.release() }
        }
    }

    @Synchronized
    fun stopScan() {
        scan?.let {
            it.stopped = true
            it.socket.close()
        }
        scan = null
    }

    fun dispose() {
        stopBroadcast()
        stopScan()
    }

    companion object {
        private const val TAG = "SoundMeshDiscovery"
        private const val DISCOVERY_PORT = 54321
        private const val MAX_PAYLOAD_SIZE = 1024
        private const val PROTOCOL_VERSION = 1
        private const val LIMITED_BROADCAST = "255.255.255.255"
        private val CODE_FORMAT = Regex("^\\d{6}$")

        /** Field names match RoomAnnouncement.toJsonString in Dart. */
        internal fun encode(
            code: String, hostIp: String, hostPort: Int, roomId: String, hostName: String?, expiresAt: Long?,
        ): ByteArray = JSONObject().apply {
            put("type", "room_announcement")
            put("version", PROTOCOL_VERSION)
            put("code", code)
            put("host_ip", hostIp)
            put("host_port", hostPort)
            put("room_id", roomId)
            if (hostName != null) put("host_name", hostName)
            if (expiresAt != null) put("expires_at", expiresAt)
        }.toString().toByteArray(StandardCharsets.UTF_8)

        internal fun decode(raw: String): RoomAnnouncement? = runCatching {
            val json = JSONObject(raw)
            if (json.optString("type", "") != "room_announcement") return null
            if (json.optInt("version", 0) != PROTOCOL_VERSION) return null
            val code = json.optString("code", "")
            val ip = json.optString("host_ip", "")
            val port = json.optInt("host_port", 0)
            val roomId = json.optString("room_id", "")
            if (!CODE_FORMAT.matches(code) || ip.isEmpty() || port !in 1..65535 || roomId.isEmpty()) return null
            RoomAnnouncement(
                code, ip, port, PROTOCOL_VERSION, roomId,
                hostName = json.optString("host_name", "").ifEmpty { null },
                expiresAt = json.optLong("expires_at", 0L).takeIf { it > 0 },
            )
        }.getOrNull()
    }
}
