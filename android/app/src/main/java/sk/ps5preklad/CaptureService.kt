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
        /** Požiadavka na preklad celej obrazovky (spracuje sa na vlákne snímania). */
        @Volatile var scanRequested = false
        fun requestScan() { scanRequested = true }
        /** Požiadavka na automatické nájdenie titulkov. */
        @Volatile var calibrateRequested = false
        fun requestCalibration() { calibrateRequested = true }
        private const val CHANNEL = "preklad"
        private const val NOTIF_ID = 1
        private const val TAG = "CaptureService"
        private const val INTERVAL_MS = 200L
        private const val RETRY_MS = 8000L
    }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    private var gl: GlFrameReader? = null
    private var session = 0L
    private var connectedAt = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private var lastSig: IntArray? = null
    private var lastOcr = ""
    private var candidate: String? = null
    /** Kedy sa aktuálny titulok prvýkrát objavil (na meranie hlasu len z tejto repliky). */
    private var candidateSince = 0L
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
            try {
                val (w, h) = if (Engine.prefs.resolution >= 1080) 1920 to 1080 else 1280 to 720
                gl = GlFrameReader(w, h).also { it.init(hd) }
            } catch (e: Exception) {
                Log.e(TAG, "OpenGL sa nepodarilo pripraviť", e)
                Engine.status("Chyba grafiky: ${e.message}")
                return@post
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
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Zastaviť", stopPi).build())
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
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
        val g = gl ?: return
        Engine.status("Pripájam sa k PS5 (${p.ps5Host})…")
        g.resetFrameCount()
        connectedAt = 0L
        lastFrameAt = 0L
        val handle = try {
            ChiakiNative.sessionStart(p.ps5Host, p.registKey, p.morning, p.resolution, g.surface, listener)
        } catch (e: Throwable) {
            Log.e(TAG, "sessionStart zlyhal", e); 0L
        }
        if (handle == 0L) {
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
    }

    // ---------------- Čítanie titulkov ----------------

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            if (calibrateRequested) { calibrateRequested = false; startCalibration() }
            if (calibrating) {
                try { calibrateStep() } catch (e: Exception) { Log.e(TAG, "Hľadanie titulkov zlyhalo", e) }
            } else {
                try { processFrame() } catch (e: Exception) { Log.e(TAG, "Chyba pri spracovaní", e) }
            }
            if (scanRequested) {
                scanRequested = false
                try { scanScreen() } catch (e: Exception) { Log.e(TAG, "Preklad obrazovky zlyhal", e) }
            }
            watchdog()
            handler?.postDelayed(this, INTERVAL_MS)
        }
    }

    /** Ak po pripojení dlho neprichádza obraz, spojenie sa obnoví. */
    // ---- Diagnostika: štatistika každých 5 s do záznamu ----
    private var lastFrameAt = 0L
    private var statAt = 0L
    private var statFrames = 0
    private var statOcr = 0
    private var rejCenter = 0
    private var rejWords = 0
    private var rejBright = 0
    private var lastRejected = ""

    private fun stats() {
        val now = System.currentTimeMillis()
        if (statAt == 0L) statAt = now
        if (now - statAt < 5000) return
        Log.i(TAG, "Stav: snímky=$statFrames/5s, OCR=$statOcr, odmietnuté stred=$rejCenter slová=$rejWords jas=$rejBright" +
            (if (lastRejected.isNotEmpty()) ", naposledy odmietnuté: \"$lastRejected\"" else "") +
            ", posledný obraz pred ${if (lastFrameAt == 0L) "-" else ((now - lastFrameAt) / 1000).toString() + " s"}")
        statAt = now; statFrames = 0; statOcr = 0; rejCenter = 0; rejWords = 0; rejBright = 0; lastRejected = ""
    }

    private fun watchdog() {
        stats()
        val g = gl ?: return
        val now = System.currentTimeMillis()
        // Obraz zamrzol (po výpadku Wi‑Fi dekodér čaká na nový celý snímok) → hneď obnoviť spojenie.
        if (session != 0L && connectedAt != 0L && lastFrameAt != 0L && now - lastFrameAt > 5000) {
            Log.w(TAG, "Obraz z PS5 zamrzol na ${(now - lastFrameAt) / 1000} s, obnovujem spojenie")
            lastFrameAt = 0L
            closeSession()
            Engine.status("Obraz z PS5 zamrzol – obnovujem spojenie…")
            handler?.postDelayed({ connect() }, 500)
            return
        }
        if (session == 0L || connectedAt == 0L || g.frames > 0) return
        if (now - connectedAt > 15000) {
            Log.w(TAG, "Neprichádza obraz, obnovujem spojenie")
            closeSession()
            Engine.status("Nedostávam obraz z PS5, skúšam znova…")
            handler?.postDelayed({ connect() }, 1500)
        }
    }

    private fun processFrame() {
        val g = gl ?: return
        if (!g.update()) return
        val now = System.currentTimeMillis()
        lastFrameAt = now
        statFrames++
        val wantPreview = Engine.ui != null && now - lastPreviewAt > 700

        val p = Engine.prefs
        val iw = g.width; val ih = g.height
        val x0 = (iw * p.left / 100).coerceIn(0, iw - 16)
        val x1 = (iw * p.right / 100).coerceIn(x0 + 16, iw)
        val y0 = (ih * p.top / 100).coerceIn(0, ih - 16)
        val y1 = (ih * p.bottom / 100).coerceIn(y0 + 16, ih)
        val (px, size) = g.read(x0, y0, x1 - x0, y1 - y0)
        val crop = Bitmap.createBitmap(px, size[0], size[1], Bitmap.Config.ARGB_8888)

        val sig = signature(crop)
        val prev = lastSig
        val same = prev != null && sigDiff(prev, sig) < 3
        lastSig = sig
        val text = if (same) lastOcr else ocr(crop, x0, iw).also { lastOcr = it }

        if (wantPreview) {
            lastPreviewAt = now
            Engine.preview(fullPreview(g), text)
        }
        handleText(text)
    }

    /**
     * Preklad celej obrazovky: prečíta všetok text na obraze (napr. telefón alebo list v hre)
     * a pošle do TV preklady s polohou, aby sa zobrazili priamo cez pôvodný text.
     */
    private fun scanScreen() {
        val g = gl
        if (g == null || !g.hasImage) {
            Engine.scanFailed("Zatiaľ nemám obraz z PS5.")
            return
        }
        g.update()
        val (px, size) = g.read(0, 0, g.width, g.height)
        val bmp = Bitmap.createBitmap(px, size[0], size[1], Bitmap.Config.ARGB_8888)
        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0)), 5, TimeUnit.SECONDS)
        val items = ArrayList<Engine.ScanItem>()
        for (block in result.textBlocks) {
            val box = block.boundingBox ?: continue
            val lines = block.lines.map { it.text.trim() }.filter { it.isNotEmpty() }
            val text = lines.joinToString(" ").replace(Regex("\\s+"), " ").trim()
            val letters = text.count { it.isLetter() }
            if (letters < 3 || letters < text.length * 0.4) continue
            items.add(Engine.ScanItem(
                text,
                box.left / g.width.toFloat(), box.top / g.height.toFloat(),
                box.width() / g.width.toFloat(), box.height() / g.height.toFloat(),
                lines.size.coerceAtLeast(1)
            ))
        }
        Log.i(TAG, "Preklad obrazovky: ${items.size} blokov textu")
        Engine.publishScan(items)
    }

    /** Zmenšený celý obraz z PS5 pre náhľad v aplikácii. */
    private fun fullPreview(g: GlFrameReader): Bitmap {
        val step = g.width / 640
        val (px, size) = g.read(0, 0, g.width, g.height, step)
        val pw = size[0]; val ph = size[1]
        val bmp = Bitmap.createBitmap(px, pw, ph, Bitmap.Config.ARGB_8888)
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

    /**
     * Prečíta text z výrezu a nechá len riadky, ktoré vyzerajú ako titulky:
     * sú v strede obrazovky, majú svetlé písmo a skladajú sa zo zmysluplných slov.
     * Tak sa ignorujú nálepky, značky, mapa a iný text v hre.
     * [cropLeft] a [frameW] = poloha výrezu v celom obraze (na kontrolu stredu).
     */
    private fun ocr(b: Bitmap, cropLeft: Int, frameW: Int): String {
        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(b, 0)), 3, TimeUnit.SECONDS)
        statOcr++
        val p = Engine.prefs
        val lines = result.textBlocks
            .sortedBy { it.boundingBox?.top ?: 0 }
            .flatMap { block -> block.lines.sortedBy { it.boundingBox?.top ?: 0 } }
            .filter { line ->
                val t = line.text.trim()
                val letters = t.count { it.isLetter() }
                if (letters < 2 || letters < t.length * 0.5) return@filter false
                val box = line.boundingBox ?: return@filter false
                // 1) v strede obrazovky (titulky bývajú vycentrované)
                if (p.centerOnly) {
                    val cx = cropLeft + box.exactCenterX()
                    val off = kotlin.math.abs(cx - frameW / 2f) / frameW
                    if (off > 0.14f) { rejCenter++; lastRejected = t; return@filter false }
                }
                // 2) zmysluplné slová
                if (!looksLikeWords(t)) { rejWords++; lastRejected = t; return@filter false }
                // 3) svetlé písmo
                if (p.brightOnly && brightRatio(b, box) < 0.05f) { rejBright++; lastRejected = t; return@filter false }
                true
            }
            .map { it.text.trim() }
        return lines.joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(" | ", " I ")
            .replace(Regex("^\\| "), "I ")
            .trim()
    }

    // ---------------- Automatické nájdenie titulkov ----------------

    private class CalEntry(val text: String, val l: Float, val t: Float, val r: Float, val b: Float)

    private var calibrating = false
    private var calStart = 0L
    private var calLastScan = 0L
    private val calEntries = ArrayList<CalEntry>()

    private fun startCalibration() {
        calibrating = true
        calStart = System.currentTimeMillis()
        calLastScan = 0L
        calEntries.clear()
        Log.i(TAG, "Hľadám titulky…")
        Engine.status("🔎 Hľadám titulky – pusti v hre scénu s rozhovorom…")
    }

    /** Každých ~0,6 s prečíta celý obraz a zapamätá si riadky, ktoré vyzerajú ako titulky. */
    private fun calibrateStep() {
        val g = gl ?: return
        val updated = g.update()
        if (updated) { lastFrameAt = System.currentTimeMillis(); statFrames++ }
        val now = System.currentTimeMillis()
        if (!g.hasImage || now - calLastScan < 600) return
        calLastScan = now
        val (px, size) = g.read(0, 0, g.width, g.height)
        val bmp = Bitmap.createBitmap(px, size[0], size[1], Bitmap.Config.ARGB_8888)
        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(bmp, 0)), 3, TimeUnit.SECONDS)
        val W = g.width.toFloat(); val H = g.height.toFloat()
        for (block in result.textBlocks) for (line in block.lines) {
            val t = line.text.trim()
            val box = line.boundingBox ?: continue
            if (t.count { it.isLetter() } < 4 || !looksLikeWords(t)) continue
            val cx = box.exactCenterX() / W
            if (kotlin.math.abs(cx - 0.5f) > 0.22f) continue           // titulky sú vycentrované
            if (brightRatio(bmp, box) < 0.05f) continue                // svetlé písmo
            calEntries.add(CalEntry(t, box.left / W, box.top / H, box.right / W, box.bottom / H))
        }
        val best = bestBand()
        val elapsed = (now - calStart) / 1000
        Engine.status("🔎 Hľadám titulky… $elapsed s, nájdené repliky: ${best?.second ?: 0}")
        if ((best != null && best.second >= 5) || elapsed >= 35) finishCalibration()
    }

    /** Pás obrazu, v ktorom sa vystriedalo najviac rôznych textov (titulky sa menia, nápisy nie). */
    private fun bestBand(): Pair<List<CalEntry>, Int>? {
        if (calEntries.isEmpty()) return null
        var bestList: List<CalEntry> = emptyList(); var bestScore = 0
        for (step in 0..48) {
            val center = 0.04f + step * 0.02f
            val inBand = calEntries.filter { kotlin.math.abs((it.t + it.b) / 2 - center) <= 0.07f }
            val distinct = inBand.map { e -> e.text.lowercase().filter { it.isLetter() } }.toSet().size
            if (distinct > bestScore) { bestScore = distinct; bestList = inBand }
        }
        return if (bestScore == 0) null else bestList to bestScore
    }

    private fun finishCalibration() {
        calibrating = false
        val best = bestBand()
        if (best == null || best.second < 2) {
            Log.w(TAG, "Titulky sa nenašli")
            Engine.status("Titulky sa nenašli. Zapni v hre titulky, pusti scénu s rozhovorom a skús znova.")
            Engine.calibrationDone(false)
            return
        }
        val list = best.first
        val avgH = list.map { it.b - it.t }.average().toFloat()
        val top = (list.minOf { it.t } - maxOf(0.03f, avgH * 1.3f)).coerceIn(0f, 0.95f)
        val bottom = (list.maxOf { it.b } + 0.025f).coerceIn(top + 0.05f, 1f)
        val half = (maxOf(0.5f - list.minOf { it.l }, list.maxOf { it.r } - 0.5f) + 0.05f).coerceIn(0.2f, 0.5f)
        val p = Engine.prefs
        p.top = (top * 100).toInt()
        p.bottom = kotlin.math.ceil(bottom * 100).toInt().coerceAtMost(100)
        p.left = ((0.5f - half) * 100).toInt().coerceAtLeast(0)
        p.right = kotlin.math.ceil((0.5f + half) * 100).toInt().coerceAtMost(100)
        Log.i(TAG, "Titulky nájdené: ${best.second} replík, oblasť ${p.top}-${p.bottom} % zhora, ${p.left}-${p.right} % zľava")
        Engine.status("✔ Titulky nájdené (${best.second} replík) – rámček je nastavený")
        lastSig = null; lastOcr = ""
        Engine.calibrationDone(true)
    }

    /** Podiel svetlých (biele/žltkasté) pixelov v oblasti riadku. */
    private fun brightRatio(b: Bitmap, box: android.graphics.Rect): Float {
        val l = box.left.coerceIn(0, b.width - 1); val r = box.right.coerceIn(l + 1, b.width)
        val t = box.top.coerceIn(0, b.height - 1); val bt = box.bottom.coerceIn(t + 1, b.height)
        val stepX = maxOf(1, (r - l) / 80); val stepY = maxOf(1, (bt - t) / 16)
        var bright = 0; var total = 0
        var y = t
        while (y < bt) {
            var x = l
            while (x < r) {
                val c = b.getPixel(x, y)
                val rr = (c shr 16) and 0xff; val gg = (c shr 8) and 0xff; val bb = c and 0xff
                if (minOf(rr, gg) > 185 && (bb > 150 || (rr > 200 && gg > 180))) bright++
                total++
                x += stepX
            }
            y += stepY
        }
        return if (total == 0) 0f else bright.toFloat() / total
    }

    /** Vyzerá riadok ako bežná veta (nie ako „KL UCRL“ z nálepky)? */
    private fun looksLikeWords(t: String): Boolean {
        val words = t.split(Regex("[^\\p{L}']+")).filter { it.length >= 2 }
        if (words.isEmpty()) return false
        val vowels = "aeiouyAEIOUY"
        val withVowel = words.count { w -> w.any { it in vowels } }
        // skratky veľkými písmenami bez samohlások (KL, UCRL) a slová bez samohlások
        val caps = words.count { w -> w.length >= 2 && w.all { it.isUpperCase() } }
        if (withVowel < words.size * 0.75) return false
        // veľa slov veľkými písmenami = nápis/nálepka; pri titulku s menom je to max. 1–2 slová
        if (words.size >= 3 && caps > words.size / 2) return false
        return true
    }

    /** Replika sa pošle, až keď je rovnaká v dvoch po sebe idúcich snímkach (odfiltruje prechody). */
    /** Nedávno odoslané repliky (text, čas) – aby sa tá istá veta neposlala dvakrát. */
    private val recent = ArrayDeque<Pair<String, Long>>()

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
        if (candCount != 2) return
        val best = candidate ?: text
        val now = System.currentTimeMillis()
        while (recent.isNotEmpty() && now - recent.first().second > 10_000) recent.removeFirst()

        val le = lastEmitted
        // Titulok sa dopisuje (pribúdajú písmená/slová) → len aktualizujeme tú istú repliku.
        if (le != null && isContinuation(le, best)) {
            lastEmitted = best
            recent.addLast(best to now)
            Engine.publish(best, replace = true)
            return
        }
        // Tá istá veta, ktorá na chvíľu zmizla alebo sa mierne zmenila → neposielať znova.
        if (le != null && similarity(le, best) >= 0.8) return
        if (recent.any { similarity(it.first, best) >= 0.8 || isContinuation(best, it.first) }) {
            Log.i(TAG, "Preskočené (opakovanie): \"$best\"")
            lastEmitted = best
            return
        }
        Log.i(TAG, "Titulok: \"$best\"")
        lastEmitted = best
        recent.addLast(best to now)
        while (recent.size > 6) recent.removeFirst()
        Engine.publish(best)
    }

    /** true, ak [now] je pokračovaním [before] (začína ním a je dlhší). */
    private fun isContinuation(before: String, now: String): Boolean {
        val a = norm(before); val b = norm(now)
        if (a.length < 6 || b.length <= a.length + 2) return false
        return b.startsWith(a) || similarity(a, b.take(a.length)) > 0.9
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
            hd.post { closeSession(); gl?.release(); gl = null }
            t.quitSafely()
        }
        try { wakeLock?.release() } catch (_: Exception) {}
        try { wifiLock?.release() } catch (_: Exception) {}
        try { Engine.clear(); Engine.status("Zastavené") } catch (_: Exception) {}
        super.onDestroy()
    }
}
