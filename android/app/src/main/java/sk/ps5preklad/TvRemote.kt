package sk.ps5preklad

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Udržiava LG TV „hore“: cez sieťové ovládanie LG (rovnaké ako aplikácia LG ThinQ)
 * raz za čas stlačí žlté tlačidlo, ktoré naša TV aplikácia ignoruje. TV tak vidí
 * aktivitu ovládača a nezapne šetrič obrazovky. Prvýkrát treba na TV potvrdiť spárovanie.
 */
object TvRemote {
    private const val TAG = "TvRemote"
    private const val INTERVAL_MS = 90_000L

    private val trustAll = object : X509TrustManager {
        override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
        override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }
    private val http: OkHttpClient by lazy {
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), SecureRandom()) }
        OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trustAll)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(5, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()
    }

    @Volatile private var host: String? = null
    @Volatile private var main: WebSocket? = null
    @Volatile private var pointer: WebSocket? = null
    @Volatile private var registered = false
    @Volatile private var lastAttempt = 0L
    @Volatile private var lastPress = 0L
    @Volatile var state = "vypnuté"
        private set

    /** Volať pravidelne (napr. každé 2 s) – sama si stráži intervaly. */
    @Synchronized
    fun tick(tvIp: String?) {
        if (!Engine.prefs.tvKeepAwake || tvIp == null) { stop(); return }
        val now = System.currentTimeMillis()
        if (tvIp != host) { stop(); host = tvIp }
        if (main == null) {
            if (now - lastAttempt < 30_000) return
            lastAttempt = now
            connect(tvIp, secure = true)
            return
        }
        val p = pointer
        if (registered && p != null && now - lastPress > INTERVAL_MS) {
            lastPress = now
            p.send("type:button\nname:YELLOW\n\n")
            Log.i(TAG, "Aktivita pre TV odoslaná")
        }
    }

    @Synchronized
    fun stop() {
        main?.close(1000, null); pointer?.close(1000, null)
        main = null; pointer = null; registered = false
    }

    private fun connect(ip: String, secure: Boolean) {
        val url = if (secure) "wss://$ip:3001/" else "ws://$ip:3000/"
        state = "pripájam sa k TV…"
        main = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                val reg = JSONObject(MANIFEST)
                val key = Engine.prefs.tvClientKey
                if (key.isNotEmpty()) reg.put("client-key", key)
                ws.send(JSONObject().put("type", "register").put("id", "reg0").put("payload", reg).toString())
            }

            override fun onMessage(ws: WebSocket, text: String) {
                val m = try { JSONObject(text) } catch (_: Exception) { return }
                val payload = m.optJSONObject("payload")
                when {
                    m.optString("type") == "registered" -> {
                        payload?.optString("client-key")?.takeIf { it.isNotEmpty() }?.let { Engine.prefs.tvClientKey = it }
                        registered = true
                        state = "aktívne – TV nezaspí"
                        Log.i(TAG, "Spárované s TV")
                        ws.send(JSONObject().put("type", "request").put("id", "ptr")
                            .put("uri", "ssap://com.webos.service.networkinput/getPointerInputSocket").toString())
                    }
                    payload?.optString("pairingType") == "PROMPT" -> {
                        state = "potvrď na TV"
                        Engine.status("📺 Na TV potvrď ovládačom pripojenie telefónu (aby TV nezapínala šetrič).")
                    }
                    m.optString("id") == "ptr" -> {
                        var path = payload?.optString("socketPath")?.takeIf { it.isNotEmpty() } ?: return
                        if (secure && path.startsWith("ws://")) path = path.replace("ws://", "wss://").replace(":3000", ":3001")
                        pointer = http.newWebSocket(Request.Builder().url(path).build(), object : WebSocketListener() {
                            override fun onFailure(w: WebSocket, t: Throwable, r: Response?) {
                                Log.w(TAG, "Ovládací kanál zlyhal: ${t.message}")
                                synchronized(this@TvRemote) { stop() }
                            }
                        })
                    }
                    m.optString("type") == "error" -> {
                        Log.w(TAG, "TV odmietla: $text")
                        state = "TV odmietla: ${m.optString("error")}"
                        if (m.optString("id") == "reg0") synchronized(this@TvRemote) { stop() }
                    }
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "Pripojenie k TV ($url) zlyhalo: ${t.message}")
                synchronized(this@TvRemote) {
                    if (main === ws) {
                        main = null; registered = false
                        if (secure) { connect(ip, secure = false); return }
                        state = "TV nedostupná (${t.message})"
                    }
                }
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                synchronized(this@TvRemote) { if (main === ws) { main = null; registered = false } }
            }
        })
    }

    private const val MANIFEST = """{"forcePairing": false, "manifest": {"appVersion": "1.1", "manifestVersion": 1, "permissions": ["LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CLOSE", "TEST_OPEN", "TEST_PROTECTED", "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_RECORDING", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_POWER", "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE", "READ_RUNNING_APPS", "READ_TV_CHANNEL_LIST", "WRITE_NOTIFICATION_TOAST", "READ_POWER_STATE", "READ_COUNTRY_INFO", "READ_SETTINGS", "CONTROL_TV_SCREEN", "CONTROL_TV_STANBY", "CONTROL_FAVORITE_GROUP", "CONTROL_USER_INFO", "CHECK_BLUETOOTH_DEVICE", "CONTROL_BLUETOOTH", "CONTROL_TIMER_INFO", "STB_INTERNAL_CONNECTION", "CONTROL_RECORDING", "READ_RECORDING_STATE", "WRITE_RECORDING_LIST", "READ_RECORDING_LIST", "READ_RECORDING_SCHEDULE", "WRITE_RECORDING_SCHEDULE", "READ_STORAGE_DEVICE_LIST", "READ_TV_PROGRAM_INFO", "CONTROL_BOX_CHANNEL", "READ_TV_ACR_AUTH_TOKEN", "READ_TV_CONTENT_STATE", "READ_TV_CURRENT_TIME", "ADD_LAUNCHER_CHANNEL", "SET_CHANNEL_SKIP", "RELEASE_CHANNEL_SKIP", "CONTROL_CHANNEL_BLOCK", "DELETE_SELECT_CHANNEL", "CONTROL_CHANNEL_GROUP", "SCAN_TV_CHANNELS", "CONTROL_TV_POWER", "CONTROL_WOL"], "signatures": [{"signature": "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOSpDZ58hR+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQojoa7NQnAtw==", "signatureVersion": 1}], "signed": {"appId": "com.lge.test", "created": "20140509", "localizedAppNames": {"": "LG Remote App", "ko-KR": "\ub9ac\ubaa8\ucee8 \uc571", "zxx-XX": "\u041b\u0413 R\u044d\u043cot\u044d A\u041f\u041f"}, "localizedVendorNames": {"": "LG Electronics"}, "permissions": ["TEST_SECURE", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD", "READ_INSTALLED_APPS", "READ_LGE_SDX", "READ_NOTIFICATIONS", "SEARCH", "WRITE_SETTINGS", "WRITE_NOTIFICATION_ALERT", "CONTROL_POWER", "READ_CURRENT_CHANNEL", "READ_RUNNING_APPS", "READ_UPDATE_INFO", "UPDATE_FROM_REMOTE_APP", "READ_LGE_TV_INPUT_EVENTS", "READ_TV_CURRENT_TIME"], "serial": "2f930e2d2cfe083771f68e4fe7bb07", "vendorId": "com.lge"}}, "pairingType": "PROMPT"}"""
}
