package com.pulsedeck.hud.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

object WakeOnLan {
    fun normalizeMac(mac: String): String {
        return mac.trim().replace(":", "").replace("-", "").replace(".", "").uppercase()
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

    suspend fun sendMagicPacket(mac: String, hostIp: String = ""): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val macBytes = parseMacBytes(mac)
            val payload = buildMagicPacket(macBytes)

            val targets = buildList {
                add("255.255.255.255")
                subnetBroadcastForIp(hostIp)?.let { add(it) }
            }.distinct()

            DatagramSocket().use { socket ->
                socket.broadcast = true
                for (addrStr in targets) {
                    val address = InetAddress.getByName(addrStr)
                    for (port in intArrayOf(9, 7)) {
                        val packet = DatagramPacket(payload, payload.size, address, port)
                        socket.send(packet)
                    }
                }
            }
        }
    }
}
