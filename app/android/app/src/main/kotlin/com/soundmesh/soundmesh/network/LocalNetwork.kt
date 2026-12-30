package com.soundmesh.soundmesh.network

import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Finds the addresses other phones in the room can actually reach. */
object LocalNetwork {
    data class Address(val interfaceName: String, val ip: Inet4Address, val broadcast: InetAddress?)

    /** Local-network addresses, best first. Mobile data and VPN tunnels are excluded. */
    fun addresses(): List<Address> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && rank(it.name) < EXCLUDED }
            .flatMap { nic ->
                nic.interfaceAddresses.mapNotNull { address ->
                    (address.address as? Inet4Address)?.let { Address(nic.name, it, address.broadcast) }
                }
            }
            .sortedWith(compareBy({ rank(it.interfaceName) }, { !it.ip.isSiteLocalAddress }))
    }.getOrDefault(emptyList())

    fun bestIp(): String? = addresses().firstOrNull()?.ip?.hostAddress

    internal fun rank(name: String): Int {
        val n = name.lowercase()
        return when {
            n.startsWith("wlan") -> 0
            n.startsWith("ap") || n.startsWith("swlan") || n.startsWith("softap") -> 1
            n.startsWith("eth") -> 2
            EXCLUDED_PREFIXES.any { n.startsWith(it) } -> EXCLUDED
            else -> 3
        }
    }

    private const val EXCLUDED = 100
    private val EXCLUDED_PREFIXES =
        listOf("rmnet", "ccmni", "pdp", "ppp", "tun", "tap", "ipsec", "dummy", "v4-", "clat", "wwan", "seth_")
}
