package com.pulsedeck.hud.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

object WakeOnLan {
    fun normalizeMac(mac: String): String {
        return mac.trim()
            .replace(":", "")
            .replace("-", "")
            .replace(".", "")
            .replace(" ", "")
            .uppercase()
    }

    fun formatMac(mac: String): String {
        val hex = normalizeMac(mac)
        if (hex.length != 12) return mac.trim().uppercase()
        return hex.chunked(2).joinToString(":")
    }

    fun isValidMac(mac: String): Boolean {
        val hex = normalizeMac(mac)
        return hex.length == 12 && hex.all { it in '0'..'9' || it in 'A'..'F' }
    }

    private fun parseMacBytes(mac: String): ByteArray {
        val hex = normalizeMac(mac)
        require(hex.length == 12) { "Invalid MAC address" }
        return ByteArray(6) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun buildMagicPacket(macBytes: ByteArray): ByteArray {
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) {
            packet[i] = 0xFF.toByte()
        }
        for (i in 0 until 16) {
            System.arraycopy(macBytes, 0, packet, 6 + i * 6, 6)
        }
        return packet
    }

    private fun subnetBroadcastForIp(hostIp: String): String? {
        val parts = hostIp.trim().split(".")
        if (parts.size != 4) return null
        val octets = parts.mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return null
        return "${octets[0]}.${octets[1]}.${octets[2]}.255"
    }

    private fun isVpnOrCellular(name: String): Boolean {
        val low = name.lowercase()
        return low.startsWith("tun") ||
            low.startsWith("tap") ||
            low.startsWith("ppp") ||
            low.startsWith("wg") ||
            low.contains("tailscale") ||
            low.startsWith("rmnet") ||
            low.startsWith("ccmni")
    }

    suspend fun sendMagicPacket(mac: String, hostIp: String = ""): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val macBytes = parseMacBytes(mac)
            val payload = buildMagicPacket(macBytes)

            val staticTargets = buildList {
                add("255.255.255.255")
                subnetBroadcastForIp(hostIp)?.let { add(it) }
                if (hostIp.isNotBlank()) add(hostIp.trim())
            }.distinct()

            val lanBindings = mutableListOf<Pair<InetAddress, List<InetAddress>>>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                for (iface in ifaces) {
                    if (!iface.isUp || iface.isLoopback || isVpnOrCellular(iface.name)) continue
                    for (ifAddr in iface.interfaceAddresses) {
                        val localAddr = ifAddr.address
                        if (localAddr is Inet4Address && !localAddr.isLoopbackAddress) {
                            val targets = buildList {
                                ifAddr.broadcast?.let { add(it) }
                                for (t in staticTargets) {
                                    runCatching { InetAddress.getByName(t) }.getOrNull()?.let { add(it) }
                                }
                            }.distinct()
                            lanBindings.add(localAddr to targets)
                        }
                    }
                }
            } catch (_: Exception) {
                // Fall back to unbound socket below
            }

            var sentCount = 0
            for (burst in 0 until 3) {
                for ((localAddr, targets) in lanBindings) {
                    runCatching {
                        DatagramSocket(0, localAddr).use { socket ->
                            socket.broadcast = true
                            for (dest in targets) {
                                for (port in intArrayOf(9, 7)) {
                                    socket.send(DatagramPacket(payload, payload.size, dest, port))
                                    sentCount++
                                }
                            }
                        }
                    }
                }

                // Also send via default/unbound socket as fallback
                runCatching {
                    DatagramSocket().use { socket ->
                        socket.broadcast = true
                        for (t in staticTargets) {
                            val dest = InetAddress.getByName(t)
                            for (port in intArrayOf(9, 7)) {
                                socket.send(DatagramPacket(payload, payload.size, dest, port))
                                sentCount++
                            }
                        }
                    }
                }

                if (burst < 2) delay(150L)
            }

            require(sentCount > 0) { "Failed to transmit WOL packet on any network interface" }
        }
    }
}
