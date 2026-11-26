package sk.ps5preklad

import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Malý HTTP server v telefóne. Televízor sa naň pripojí a dostáva titulky
 * cez Server-Sent Events (/events) a zvuk dabingu ako WAV súbory (/audio/...).
 */
class SubtitleServer(private val audioDir: File) {
    companion object {
        const val PORT = 8765
        private const val TAG = "SubtitleServer"
    }

    private class Client(val socket: Socket, val out: OutputStream)

    private val clients = CopyOnWriteArrayList<Client>()
    private var serverSocket: ServerSocket? = null

    /** Volá sa, keď sa pripojí nový televízor – vráti úvodnú správu (nastavenia). */
    var onConnectMessage: (() -> JSONObject)? = null
    var onClientsChanged: ((Int) -> Unit)? = null

    val clientCount: Int get() = clients.size

    fun start() {
        if (serverSocket != null) return
        thread(name = "http-accept", isDaemon = true) {
            try {
                val ss = ServerSocket(PORT)
                ss.reuseAddress = true
                serverSocket = ss
                while (!ss.isClosed) {
                    val s = ss.accept()
                    thread(name = "http-client", isDaemon = true) { handle(s) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Server spadol", e)
                serverSocket = null
            }
        }
        // Udržiavanie spojenia, aby ho Wi-Fi/TV nezavreli.
        thread(name = "http-heartbeat", isDaemon = true) {
            while (true) {
                Thread.sleep(15000)
                sendRaw(": ping\n\n")
            }
        }
    }

    fun broadcast(msg: JSONObject) {
        sendRaw("data: " + msg.toString() + "\n\n")
    }

    private fun sendRaw(s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        for (c in clients) {
            try {
                synchronized(c) {
                    c.out.write(bytes)
                    c.out.flush()
                }
            } catch (e: Exception) {
                remove(c)
            }
        }
    }

    private fun remove(c: Client) {
        if (clients.remove(c)) {
            try { c.socket.close() } catch (_: Exception) {}
            onClientsChanged?.invoke(clients.size)
        }
    }

    private fun handle(s: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return s.close()
            while (true) {
                val h = reader.readLine() ?: break
                if (h.isEmpty()) break
            }
            val parts = requestLine.split(" ")
            val method = parts.getOrElse(0) { "GET" }
            val path = parts.getOrElse(1) { "/" }.substringBefore("?")
            val out = s.getOutputStream()

            if (method == "OPTIONS") {
                respond(out, 204, "text/plain", ByteArray(0)); s.close(); return
            }
            when {
                path == "/events" -> {
                    val head = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/event-stream; charset=utf-8\r\n" +
                        "Cache-Control: no-cache\r\n" +
                        "Connection: keep-alive\r\n" +
                        "Access-Control-Allow-Origin: *\r\n\r\n"
                    out.write(head.toByteArray()); out.flush()
                    val c = Client(s, out)
                    onConnectMessage?.invoke()?.let {
                        out.write(("retry: 2000\ndata: $it\n\n").toByteArray(Charsets.UTF_8)); out.flush()
                    }
                    clients.add(c)
                    onClientsChanged?.invoke(clients.size)
                    // Spojenie necháme otvorené; pri chybe zápisu sa klient odstráni.
                    // Čakáme, kým klient nezavrie spojenie.
                    try { while (s.getInputStream().read() != -1) { } } catch (_: Exception) {}
                    remove(c)
                }
                path.startsWith("/audio/") -> {
                    val name = path.removePrefix("/audio/")
                    val f = File(audioDir, name)
                    if (name.contains("/") || name.contains("..") || !f.exists()) {
                        respond(out, 404, "text/plain", "nenajdene".toByteArray())
                    } else {
                        respond(out, 200, "audio/wav", f.readBytes())
                    }
                    s.close()
                }
                else -> {
                    val html = "<html><meta charset='utf-8'><body style='font-family:sans-serif'>" +
                        "<h2>PS5 Preklad beží ✔</h2><p>Pripojené TV: ${clients.size}</p></body></html>"
                    respond(out, 200, "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                    s.close()
                }
            }
        } catch (e: Exception) {
            try { s.close() } catch (_: Exception) {}
        }
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val status = when (code) { 200 -> "OK"; 204 -> "No Content"; else -> "Not Found" }
        val head = "HTTP/1.1 $code $status\r\n" +
            "Content-Type: $type\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Access-Control-Allow-Headers: *\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(body)
        out.flush()
    }
}

/** IP adresa telefónu v domácej Wi-Fi sieti (tú treba zadať v TV). */
fun localIpAddress(): String? {
    val candidates = mutableListOf<Pair<String, String>>()
    try {
        for (ni in NetworkInterface.getNetworkInterfaces()) {
            if (!ni.isUp || ni.isLoopback) continue
            for (addr in ni.inetAddresses) {
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    candidates.add(ni.name to (addr.hostAddress ?: continue))
                }
            }
        }
    } catch (_: Exception) {}
    return candidates.firstOrNull { it.first.startsWith("wlan") }?.second
        ?: candidates.firstOrNull { it.second.startsWith("192.168.") || it.second.startsWith("10.") }?.second
        ?: candidates.firstOrNull()?.second
}
