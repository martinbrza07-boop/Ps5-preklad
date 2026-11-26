package sk.ps5preklad

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Sníma obrazovku telefónu (na ktorej beží Remote Play), číta anglické titulky
 * z nastavenej oblasti a posiela ich na preklad.
 */
class CaptureService : Service() {
    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val ACTION_STOP = "sk.ps5preklad.STOP"
        @Volatile var running = false
            private set
        private const val CHANNEL = "preklad"
        private const val NOTIF_ID = 1
        private const val TAG = "CaptureService"
        private const val INTERVAL_MS = 250L
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private var copyBuf: ByteBuffer? = null
    private var frameBmp: Bitmap? = null
    private var lastSig: IntArray? = null
    private var lastOcr = ""
    private var candidate: String? = null
    private var candCount = 0
    private var lastEmitted: String? = null
    private var emptyCount = 0
    private var lastPreviewAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        Engine.init(this)
        startForegroundNow()
        if (projection != null) return START_NOT_STICKY

        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (data == null) { stopSelf(); return START_NOT_STICKY }

        try {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            projection = mpm.getMediaProjection(code, data)
            startCapture()
        } catch (e: Exception) {
            Log.e(TAG, "Snímanie sa nepodarilo spustiť", e)
            Engine.status("Snímanie obrazovky sa nepodarilo spustiť: ${e.message}")
            stopSelf()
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
            .setContentText("Číta titulky a posiela preklad do TV")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Zastaviť", stopPi).build())
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun startCapture() {
        val proj = projection ?: return
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm)
        // Remote Play beží na ležato – snímame v ležatom formáte, dlhšia strana max. 1920 px.
        val long = max(dm.widthPixels, dm.heightPixels)
        val short = min(dm.widthPixels, dm.heightPixels)
        val scale = min(1f, 1920f / long)
        val w = (long * scale).toInt() / 2 * 2
        val h = (short * scale).toInt() / 2 * 2

        val t = HandlerThread("ocr").apply { start() }
        thread = t
        val hd = Handler(t.looper)
        handler = hd

        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, hd)

        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        virtualDisplay = proj.createVirtualDisplay(
            "ps5-preklad", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, hd
        )
        running = true

        hd.post {
            Engine.status("Pripravujem prekladač (prvýkrát sa sťahuje asi 30 MB)…")
            if (Engine.translator.prepare()) {
                Engine.status("Prekladám ✔ Prepni sa do Remote Play.")
            } else {
                Engine.status("Prekladový model sa nepodarilo stiahnuť – skontroluj internet.")
            }
            hd.post(tick)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            try { processFrame() } catch (e: Exception) { Log.e(TAG, "Chyba pri spracovaní", e) }
            handler?.postDelayed(this, INTERVAL_MS)
        }
    }

    private fun processFrame() {
        val img = reader?.acquireLatestImage() ?: return
        val crop: Bitmap
        try {
            val plane = img.planes[0]
            val rowPx = plane.rowStride / plane.pixelStride
            val need = plane.rowStride * img.height
            var buf = copyBuf
            if (buf == null || buf.capacity() != need) { buf = ByteBuffer.allocateDirect(need); copyBuf = buf }
            buf!!.clear()
            val src = plane.buffer
            src.rewind()
            if (src.remaining() > need) src.limit(src.position() + need)
            buf.put(src)
            buf.rewind()
            var fb = frameBmp
            if (fb == null || fb.width != rowPx || fb.height != img.height) {
                fb = Bitmap.createBitmap(rowPx, img.height, Bitmap.Config.ARGB_8888)
                frameBmp = fb
            }
            fb!!.copyPixelsFromBuffer(buf)

            val p = Engine.prefs
            val iw = img.width; val ih = img.height
            val x0 = (iw * p.left / 100).coerceIn(0, iw - 16)
            val x1 = (iw * p.right / 100).coerceIn(x0 + 16, iw)
            val y0 = (ih * p.top / 100).coerceIn(0, ih - 16)
            val y1 = (ih * p.bottom / 100).coerceIn(y0 + 16, ih)
            crop = Bitmap.createBitmap(fb, x0, y0, x1 - x0, y1 - y0)
        } finally {
            img.close()
        }

        val sig = signature(crop)
        val prev = lastSig
        val same = prev != null && sigDiff(prev, sig) < 3
        lastSig = sig
        val text = if (same) lastOcr else ocr(crop).also { lastOcr = it }

        val now = System.currentTimeMillis()
        if (Engine.ui != null && now - lastPreviewAt > 700) {
            lastPreviewAt = now
            Engine.preview(crop, text)
        }
        handleText(text)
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

    /** Replika sa pošle, až keď je rovnaká v dvoch po sebe idúcich snímkach (odfiltruje rozmazané prechody). */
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
        handler?.removeCallbacksAndMessages(null)
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { reader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        thread?.quitSafely()
        projection = null
        try { Engine.clear(); Engine.status("Zastavené") } catch (_: Exception) {}
        super.onDestroy()
    }
}
