package sk.ps5preklad

import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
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
 * cez Server-Sent Events (/events).
 */
class SubtitleServer(private val assets: android.content.res.AssetManager) {
    companion object {
        const val PORT = 8765
        private const val TAG = "SubtitleServer"
    }

    private class Client(val socket: Socket, val out: OutputStream)

    private val clients = CopyOnWriteArrayList<Client>()
    private var serverSocket: ServerSocket? = null

    /** Volá sa, keď sa pripojí nový televízor – vráti úvodnú správu (nastavenia). */
    var onConnectMessage: (() -> JSONObject)? = null
    /** TV žiada preklad celej obrazovky (tlačidlo OK). */
    var onScanRequest: (() -> Unit)? = null
    var onOverlayClosed: (() -> Unit)? = null
    var onClientsChanged: ((Int) -> Unit)? = null

    val clientCount: Int get() = clients.size
    /** IP adresa pripojenej TV (prvý klient). */
    val clientIp: String? get() = clients.firstOrNull()?.socket?.inetAddress?.hostAddress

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

    /** Odosielanie beží vo vlastnom vlákne – zápis do siete nesmie byť na hlavnom vlákne. */
    private val sender = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun sendRaw(s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        sender.execute { write(bytes) }
    }

    private fun write(bytes: ByteArray) {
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
                path.startsWith("/tv/") -> {
                    // Najnovšia verzia TV aplikácie, pribalená v telefóne.
                    val name = path.removePrefix("/tv/").ifEmpty { "index.html" }
                    val bytes = if (name.contains("..") || name.contains("/")) null
                        else try { assets.open(name).use { it.readBytes() } } catch (_: Exception) { null }
                    if (bytes == null) {
                        respond(out, 404, "text/plain", "nenajdene".toByteArray())
                    } else {
                        val type = when (name.substringAfterLast('.')) {
                            "html" -> "text/html; charset=utf-8"
                            "js" -> "application/javascript; charset=utf-8"
                            "css" -> "text/css; charset=utf-8"
                            "json" -> "application/json; charset=utf-8"
                            "png" -> "image/png"
                            else -> "application/octet-stream"
                        }
                        respond(out, 200, type, bytes)
                    }
                    s.close()
                }
                path == "/scan" -> {
                    onScanRequest?.invoke()
                    respond(out, 200, "text/plain", "ok".toByteArray())
                    s.close()
                }
                path == "/overlay-closed" -> {
                    onOverlayClosed?.invoke()
                    respond(out, 200, "text/plain", "ok".toByteArray())
                    s.close()
                }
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
