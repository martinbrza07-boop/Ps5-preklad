package sk.ps5preklad

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/** Vyhľadanie PS5 v domácej sieti (rovnaký spôsob ako oficiálna Remote Play aplikácia). */
object Ps5Discovery {
    data class Found(val ip: String, val name: String, val awake: Boolean)

    private const val PORT = 9302
    private const val QUERY = "SRCH * HTTP/1.1\ndevice-discovery-protocol-version:00030010\n"

    /** Volať mimo hlavného vlákna. */
    fun search(timeoutMs: Int = 2500): List<Found> {
        val result = linkedMapOf<String, Found>()
        DatagramSocket().use { sock ->
            sock.broadcast = true
            sock.soTimeout = 400
            val data = QUERY.toByteArray()
            val targets = listOf("255.255.255.255") + subnetBroadcast()
            val end = System.currentTimeMillis() + timeoutMs
            var nextSend = 0L
            val buf = ByteArray(2048)
            while (System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() >= nextSend) {
                    for (t in targets) {
                        try { sock.send(DatagramPacket(data, data.size, InetAddress.getByName(t), PORT)) } catch (_: Exception) {}
                    }
                    nextSend = System.currentTimeMillis() + 800
                }
                try {
                    val p = DatagramPacket(buf, buf.size)
                    sock.receive(p)
                    val text = String(p.data, 0, p.length)
                    val ip = p.address.hostAddress ?: continue
                    val fields = text.lines().mapNotNull {
                        val i = it.indexOf(':'); if (i > 0) it.substring(0, i).trim().lowercase() to it.substring(i + 1).trim() else null
                    }.toMap()
                    val type = fields["host-type"] ?: ""
                    if (type.isNotEmpty() && !type.contains("PS5", ignoreCase = true)) continue
                    val awake = text.startsWith("HTTP/1.1 200")
                    result[ip] = Found(ip, fields["host-name"] ?: "PS5", awake)
                } catch (_: SocketTimeoutException) {
                } catch (_: Exception) {
                }
            }
        }
        return result.values.toList()
    }

    private fun subnetBroadcast(): List<String> {
        val ip = localIpAddress() ?: return emptyList()
        val parts = ip.split(".")
        return if (parts.size == 4) listOf("${parts[0]}.${parts[1]}.${parts[2]}.255") else emptyList()
    }
}
