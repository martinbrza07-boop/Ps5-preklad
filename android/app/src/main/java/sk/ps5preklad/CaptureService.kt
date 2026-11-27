package sk.ps5preklad

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * Pripojí sa k PS5 cez Remote Play na pozadí (knižnica Chiaki), z prijatého obrazu
 * číta anglické titulky v nastavenej oblasti a posiela ich na preklad.
 * Telefón môže byť pritom zhasnutý; hráš normálne na TV s ovládačom.
 */
class CaptureService : Service() {
    companion object {
        const val ACTION_STOP = "sk.ps5preklad.STOP"
        @Volatile var running = false
            private set
        private const val CHANNEL = "preklad"
        private const val NOTIF_ID = 1
        private const val TAG = "CaptureService"
        private const val INTERVAL_MS = 250L
        private const val RETRY_MS = 8000L
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private var reader: ImageReader? = null
    private var session = 0L
    private var useRgba = false
    private var connectedAt = 0L
    private var framesThisSession = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private var lastSig: IntArray? = null
    private var lastOcr = ""
    private var candidate: String? = null
    private var candCount = 0
    private var lastEmitted: String? = null
    private var emptyCount = 0
    private var lastPreviewAt = 0L
    private var pixels = IntArray(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        Engine.init(this)
        startForegroundNow()
        if (running) return START_NOT_STICKY
        if (!Engine.prefs.paired) {
            Engine.status("Najprv spáruj telefón s PS5.")
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        acquireLocks()
        val t = HandlerThread("ps5").apply { start() }
        thread = t
        val hd = Handler(t.looper)
        handler = hd
        hd.post {
            Engine.status("Pripravujem prekladač (prvýkrát sa sťahuje asi 30 MB)…")
            if (!Engine.translator.prepare()) {
                Engine.status("Prekladový model sa nepodarilo stiahnuť – skontroluj internet.")
            }
            connect()
            hd.post(tick)
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNow() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Preklad titulkov", NotificationManager.IMPORTANCE_LOW))
        val stopPi = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("PS5 Preklad beží")
            .setContentText("Číta titulky z PS5 a posiela preklad do TV")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Zastaviť", stopPi).build())
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
    }

    private fun acquireLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ps5preklad:stream").apply {
                setReferenceCounted(false); acquire()
            }
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ps5preklad:wifi").apply {
                setReferenceCounted(false); acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Zámky sa nepodarilo získať", e)
        }
    }

    // ---------------- Spojenie s PS5 ----------------

    private val listener = object : ChiakiNative.Listener {
        override fun onConnected() {
            connectedAt = System.currentTimeMillis()
            Engine.status("Pripojené k PS5 ✔ Môžeš hrať – telefón môžeš odložiť.")
        }

        override fun onQuit(reason: Int, message: String?) {
            Log.w(TAG, "Relácia skončila: $reason $message")
            handler?.post {
                closeSession()
                if (running) {
                    Engine.status("Spojenie s PS5 sa prerušilo (${message ?: reason}). Skúšam znova…")
                    handler?.postDelayed({ if (running && session == 0L) connect() }, RETRY_MS)
                }
            }
        }

        override fun onLoginPinRequest(incorrect: Boolean) {
            val code = Engine.prefs.ps5Passcode
            if (code.isNotEmpty() && !incorrect) {
                handler?.post { if (session != 0L) ChiakiNative.setLoginPin(session, code) }
            } else {
                Engine.status(
                    if (incorrect) "Prístupový kód PS5 je nesprávny – oprav ho v aplikácii."
                    else "PS5 žiada prístupový kód používateľa – zadaj ho v aplikácii."
                )
            }
        }
    }

    private fun connect() {
        if (!running || session != 0L) return
        val p = Engine.prefs
        val (w, h) = if (p.resolution >= 1080) 1920 to 1080 else 1280 to 720
        val format = if (useRgba) PixelFormat.RGBA_8888 else ImageFormat.YUV_420_888
        val r = try {
            ImageReader.newInstance(w, h, format, 3)
        } catch (e: Exception) {
            Log.e(TAG, "ImageReader zlyhal", e)
            useRgba = !useRgba
            handler?.postDelayed({ connect() }, 1000)
            return
        }
        reader = r
        Engine.status("Pripájam sa k PS5 (${p.ps5Host})…")
        framesThisSession = 0
        connectedAt = 0L
        val handle = try {
            ChiakiNative.sessionStart(p.ps5Host, p.registKey, p.morning, p.resolution, r.surface, listener)
        } catch (e: Throwable) {
            Log.e(TAG, "sessionStart zlyhal", e); 0L
        }
        if (handle == 0L) {
            r.close(); reader = null
            Engine.status("Nepodarilo sa pripojiť k PS5. Je zapnuté a na rovnakej Wi-Fi? Skúšam znova…")
            handler?.postDelayed({ connect() }, RETRY_MS)
            return
        }
        session = handle
    }

    private fun closeSession() {
        val s = session
        session = 0L
        if (s != 0L) {
            try { ChiakiNative.sessionStop(s) } catch (e: Throwable) { Log.e(TAG, "sessionStop", e) }
        }
        try { reader?.close() } catch (_: Exception) {}
        reader = null
    }

    // ---------------- Čítanie titulkov ----------------

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try { processFrame() } catch (e: Exception) { Log.e(TAG, "Chyba pri spracovaní", e) }
            watchdog()
            handler?.postDelayed(this, INTERVAL_MS)
        }
    }

    /** Ak po pripojení neprichádza obraz, skúsi iný formát obrazu. */
    private fun watchdog() {
        if (session == 0L || connectedAt == 0L || framesThisSession > 0) return
        if (System.currentTimeMillis() - connectedAt > 10000) {
            Log.w(TAG, "Neprichádza obraz, skúšam iný formát (rgba=${!useRgba})")
            useRgba = !useRgba
            closeSession()
            Engine.status("Nedostávam obraz z PS5, skúšam iné nastavenie…")
            handler?.postDelayed({ connect() }, 1500)
        }
    }

    private fun processFrame() {
        val img = reader?.acquireLatestImage() ?: return
        framesThisSession++
        val crop: Bitmap
        var full: Bitmap? = null
        val now = System.currentTimeMillis()
        val wantPreview = Engine.ui != null && now - lastPreviewAt > 700
        try {
            crop = cropToBitmap(img)
            if (wantPreview) full = fullPreview(img)
        } finally {
            img.close()
        }

        val sig = signature(crop)
        val prev = lastSig
        val same = prev != null && sigDiff(prev, sig) < 3
        lastSig = sig
        val text = if (same) lastOcr else ocr(crop).also { lastOcr = it }

        if (wantPreview && full != null) {
            lastPreviewAt = now
            Engine.preview(full, text)
        }
        handleText(text)
    }

    /** Vyreže oblasť titulkov. Z YUV berie len jas (čiernobielo) – na čítanie textu to stačí. */
    private fun cropToBitmap(img: Image): Bitmap {
        val p = Engine.prefs
        val iw = img.width; val ih = img.height
        val x0 = (iw * p.left / 100).coerceIn(0, iw - 16)
        val x1 = (iw * p.right / 100).coerceIn(x0 + 16, iw)
        val y0 = (ih * p.top / 100).coerceIn(0, ih - 16)
        val y1 = (ih * p.bottom / 100).coerceIn(y0 + 16, ih)
        val cw = x1 - x0; val ch = y1 - y0
        if (pixels.size != cw * ch) pixels = IntArray(cw * ch)
        val plane = img.planes[0]
        val buf = plane.buffer
        val rs = plane.rowStride
        val ps = plane.pixelStride
        if (img.format == ImageFormat.YUV_420_888) {
            for (y in 0 until ch) {
                val row = (y0 + y) * rs
                val out = y * cw
                for (x in 0 until cw) {
                    val v = buf.get(row + (x0 + x) * ps).toInt() and 0xff
                    pixels[out + x] = (0xff shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
        } else {
            for (y in 0 until ch) {
                val row = (y0 + y) * rs
                val out = y * cw
                for (x in 0 until cw) {
                    val i = row + (x0 + x) * ps
                    val r = buf.get(i).toInt() and 0xff
                    val g = buf.get(i + 1).toInt() and 0xff
                    val b = buf.get(i + 2).toInt() and 0xff
                    pixels[out + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
        return Bitmap.createBitmap(pixels, cw, ch, Bitmap.Config.ARGB_8888)
    }

    /** Zmenšený celý obraz z PS5 s červeným rámčekom oblasti titulkov – na nastavenie oblasti. */
    private fun fullPreview(img: Image): Bitmap {
        val pw = 640; val ph = 360
        val iw = img.width; val ih = img.height
        val plane = img.planes[0]
        val buf = plane.buffer
        val rs = plane.rowStride; val ps = plane.pixelStride
        val yuv = img.format == ImageFormat.YUV_420_888
        val px = IntArray(pw * ph)
        for (y in 0 until ph) {
            val sy = y * ih / ph
            for (x in 0 until pw) {
                val sx = x * iw / pw
                val i = sy * rs + sx * ps
                px[y * pw + x] = if (yuv) {
                    val v = buf.get(i).toInt() and 0xff
                    (0xff shl 24) or (v shl 16) or (v shl 8) or v
                } else {
                    (0xff shl 24) or ((buf.get(i).toInt() and 0xff) shl 16) or
                        ((buf.get(i + 1).toInt() and 0xff) shl 8) or (buf.get(i + 2).toInt() and 0xff)
                }
            }
        }
        val bmp = Bitmap.createBitmap(px, pw, ph, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true)
        val p = Engine.prefs
        val paint = android.graphics.Paint().apply {
            color = android.graphics.Color.RED; style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f
        }
        android.graphics.Canvas(bmp).drawRect(
            pw * p.left / 100f, ph * p.top / 100f, pw * p.right / 100f, ph * p.bottom / 100f, paint
        )
        return bmp
    }

    /** Zmenšený odtlačok výrezu – ak sa obraz nezmenil, OCR netreba spúšťať znova. */
    private fun signature(b: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(b, 64, 16, true)
        val px = IntArray(64 * 16)
        small.getPixels(px, 0, 64, 0, 0, 64, 16)
        small.recycle()
        for (i in px.indices) {
            val c = px[i]
            px[i] = (((c shr 16) and 0xff) * 3 + ((c shr 8) and 0xff) * 6 + (c and 0xff)) / 10
        }
        return px
    }

    private fun sigDiff(a: IntArray, b: IntArray): Int {
        var s = 0L
        for (i in a.indices) s += abs(a[i] - b[i])
        return (s / a.size).toInt()
    }

    private fun ocr(b: Bitmap): String {
        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(b, 0)), 3, TimeUnit.SECONDS)
        val lines = result.textBlocks
            .sortedBy { it.boundingBox?.top ?: 0 }
            .flatMap { block -> block.lines.sortedBy { it.boundingBox?.top ?: 0 } }
            .map { it.text.trim() }
            .filter { line ->
                val letters = line.count { it.isLetter() }
                letters >= 2 && letters >= line.length * 0.5
            }
        return lines.joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(" | ", " I ")
            .replace(Regex("^\\| "), "I ")
            .trim()
    }

    /** Replika sa pošle, až keď je rovnaká v dvoch po sebe idúcich snímkach (odfiltruje prechody). */
    private fun handleText(text: String) {
        if (text.length < 3) {
            candidate = null; candCount = 0
            emptyCount++
            if (emptyCount == 3 && lastEmitted != null) {
                lastEmitted = null
                Engine.clear()
            }
            return
        }
        emptyCount = 0
        val c = candidate
        if (c != null && similarity(c, text) > 0.85) {
            candCount++
            if (text.length > c.length) candidate = text
        } else {
            candidate = text; candCount = 1
        }
        if (candCount == 2) {
            val best = candidate ?: text
            val le = lastEmitted
            if (le == null || similarity(le, best) < 0.8) {
                lastEmitted = best
                Engine.publish(best)
            }
        }
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun similarity(a0: String, b0: String): Double {
        val a = norm(a0); val b = norm(b0)
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            }
            val tmp = prev; prev = cur; cur = tmp
        }
        return 1.0 - prev[b.length].toDouble() / max(a.length, b.length)
    }

    override fun onDestroy() {
        running = false
        val hd = handler
        val t = thread
        if (hd != null && t != null) {
            hd.removeCallbacksAndMessages(null)
            hd.post { closeSession() }
            t.quitSafely()
        }
        try { wakeLock?.release() } catch (_: Exception) {}
        try { wifiLock?.release() } catch (_: Exception) {}
        try { Engine.clear(); Engine.status("Zastavené") } catch (_: Exception) {}
        super.onDestroy()
    }
}
