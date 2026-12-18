package com.qdm.downloadmanager.android.stream

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

data class NetworkEndpoint(
    val ip: String,
    val isHotspot: Boolean,
    val interfaceName: String
)

object NetworkHelper {

    fun findBestEndpoint(preferHotspot: Boolean = false): NetworkEndpoint? {
        val candidates = mutableListOf<NetworkEndpoint>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase(Locale.US)
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val isHotspotIface = name.startsWith("ap") ||
                            name.startsWith("swlan") ||
                            name.startsWith("softap") ||
                            name.contains("tether") ||
                            ip.startsWith("192.168.43.") ||
                            ip.startsWith("192.168.248.") ||
                            ip.startsWith("172.20.10.")
                        candidates += NetworkEndpoint(ip, isHotspotIface, name)
                    }
                }
            }
        }
        if (candidates.isEmpty()) return null
        return if (preferHotspot) {
            candidates.firstOrNull { it.isHotspot } ?: candidates.first()
        } else {
            candidates.firstOrNull { !it.isHotspot && it.interfaceName.startsWith("wlan") }
                ?: candidates.firstOrNull { !it.isHotspot }
                ?: candidates.first()
        }
    }
}
