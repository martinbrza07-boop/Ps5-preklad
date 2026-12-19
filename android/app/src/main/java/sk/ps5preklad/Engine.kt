package sk.ps5preklad

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Spoločné jadro: server pre TV a preklad titulkov. Žije, kým beží aplikácia. */
object Engine {
    lateinit var prefs: Prefs
        private set
    lateinit var server: SubtitleServer
        private set
    lateinit var translator: SubTranslator
        private set

    private val main = Handler(Looper.getMainLooper())
    private val counter = AtomicLong(System.currentTimeMillis() / 1000 * 100)
    /** Rýchly offline preklad – samostatné vlákno, aby nebrzdil čítanie titulkov. */
    private val worker = Executors.newSingleThreadExecutor()
    /** Presnejší AI preklad – beží zvlášť, aby nezdržiaval okamžité titulky. */
    private val aiWorker = Executors.newFixedThreadPool(3)
    /** Rozbehnuté AI preklady (aj tie spustené vopred), aby sa ten istý text neprekladal dvakrát. */
    private val aiPending = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<String?>>()

    private fun splitSpeaker(orig: String): Pair<String?, String> {
        val m = speakerRe.find(orig)
        val rawName = m?.groupValues?.get(1)?.trim()
        val speaker = rawName?.takeIf { it.split(" ").size <= 3 && it.any { c -> c.isLetter() } }
        return speaker to (if (speaker != null) m!!.groupValues[2].trim() else orig)
    }

    /** Spustí AI preklad (alebo vráti už bežiaci) – volá sa hneď, ako sa text objaví. */
    private fun aiFuture(line: String, speaker: String?): java.util.concurrent.Future<String?> {
        val k = (speaker ?: "") + "|" + line
        if (aiPending.size > 30) aiPending.clear()
        return aiPending.getOrPut(k) {
            aiWorker.submit<String?> {
                try { translator.ai(line, speaker) } finally { aiPending.remove(k) }
            }
        }
    }

    /** Titulok sa práve objavil (ešte nepotvrdený) – AI preklad sa môže rozbehnúť vopred. */
    fun prefetch(orig: String) {
        if (!translator.geminiActive || prefs.aiMode != 1) return
        val (speaker, line) = splitSpeaker(orig)
        if (translator.cachedAi(line, speaker) != null) return
        aiFuture(line, speaker)
    }
    @Volatile private var currentId = 0L

    /** Udalosti pre obrazovku aplikácie (volané na hlavnom vlákne). */
    interface Ui {
        fun onStatus(text: String) {}
        fun onSubtitle(orig: String, translated: String) {}
        fun onPreview(bmp: Bitmap, ocr: String) {}
        fun onClients(count: Int) {}
    }
    @Volatile var ui: Ui? = null

    @Synchronized
    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        val app = ctx.applicationContext
        prefs = Prefs(app)
        server = SubtitleServer(app.assets)
        translator = SubTranslator(prefs)
        server.onConnectMessage = { configMessage() }
        server.onScanRequest = { requestScan() }
        server.onOverlayClosed = { overlayShown = false }
        server.onClientsChanged = { n -> main.post { ui?.onClients(n) } }
        server.start()
        worker.execute { translator.prepare() }
    }

    fun configMessage(): JSONObject = JSONObject()
        .put("type", "config")
        .put("fontSize", prefs.fontSize)
        .put("pos", prefs.subPos)
        .put("bg", prefs.subBg)
        .put("orig", prefs.showOrig)
        .put("width", prefs.subWidth)
        .put("readPct", prefs.readPct)
        .put("minShow", prefs.minShow)
        .put("stack", prefs.stack)

    fun pushConfig() = server.broadcast(configMessage())

    fun status(text: String) = main.post { ui?.onStatus(text) }

    /** Posledná snímka z PS5 – ostane v náhľade aj po zastavení. */
    @Volatile var lastFrame: Bitmap? = null
    fun preview(bmp: Bitmap, ocr: String) { lastFrame = bmp; main.post { ui?.onPreview(bmp, ocr) } }

    /** Meno hovoriaceho na začiatku titulku, napr. „JOEL: Poď sem.“ */
    private val speakerRe = Regex("^([A-Za-z][A-Za-z0-9 .'\\-]{0,23}?)\\s*[:：]\\s+(.+)$")

    private fun send(id: Long, text: String, orig: String) {
        server.broadcast(JSONObject().put("type", "sub").put("id", id).put("text", text).put("orig", orig))
        main.post { ui?.onSubtitle(orig, text) }
    }

    /**
     * Nová anglická replika. Hneď sa pošle offline preklad (rýchly), a ak je zapnutý
     * Gemini, o chvíľu ho nahradí presnejší AI preklad tej istej repliky.
     */
    fun publish(orig: String, replace: Boolean = false) {
        val t0 = System.currentTimeMillis()
        // AI preklad sa rozbehne hneď – nečaká, kým sa v rade dokončí predošlý titulok.
        val early = if (translator.geminiActive && prefs.aiMode == 1) {
            val (sp, ln) = splitSpeaker(orig)
            if (translator.cachedAi(ln, sp) == null) aiFuture(ln, sp) else null
        } else null
        worker.execute {
            val waited = System.currentTimeMillis() - t0
            if (waited > 1500) android.util.Log.w("Engine", "Preklad čakal v rade ${waited} ms")
            // replace = titulok sa len dopísal → tá istá replika (rovnaké id), TV ju prepíše na mieste
            val id = if (replace && currentId != 0L) currentId else counter.incrementAndGet()
            currentId = id
            val (speaker, line) = splitSpeaker(orig)
            fun shown(t: String) = if (speaker != null) "$speaker: $t" else t

            val cached = translator.cachedAi(line, speaker)
            if (cached != null) { send(id, shown(cached), orig); return@execute }

            if (!translator.geminiActive) {
                val off = translator.offline(line)
                // Prekladač text nepoznal (vrátil ho nezmenený) → pravdepodobne nejde o vetu, nezobrazíme.
                if (line.length > 8 && off.equals(line, ignoreCase = true)) return@execute
                send(id, shown(off), orig)
                return@execute
            }
            if (prefs.aiMode == 1) {
                // Počkať na AI: titulok sa ukáže raz, bez preskakovania. Ak AI neodpovie včas, použije sa offline.
                val future = early ?: aiFuture(line, speaker)
                // limit sa počíta od objavenia titulku, nie od chvíle, keď naň prišiel rad
                val limit = if (prefs.geminiModel.contains("lite")) 2500 else 4000
                val left = (limit - (System.currentTimeMillis() - t0)).coerceAtLeast(600)
                val better = try { future.get(left, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) { null }
                android.util.Log.i("Engine", "AI preklad ${if (better != null) "za ${System.currentTimeMillis() - t0} ms" else "neprišiel včas – offline"}")
                send(id, shown(better ?: translator.offline(line)), orig)
                return@execute
            }
            // Hneď offline, potom vylepšiť AI prekladom tej istej repliky.
            val quick = translator.offline(line)
            send(id, shown(quick), orig)
            aiWorker.execute {
                // Ak medzitým prišla novšia replika, AI preklad už nemá zmysel zobrazovať.
                val better = translator.ai(line, speaker) ?: return@execute
                if (currentId == id && better != quick) send(id, shown(better), orig)
            }
        }
    }

    // ---------------- Preklad celej obrazovky ----------------

    /** Blok textu na obraze: poloha a veľkosť v pomere k obrazu (0..1). */
    data class ScanItem(val text: String, val x: Float, val y: Float, val w: Float, val h: Float, val lines: Int)

    fun requestScan() {
        if (!CaptureService.running) {
            server.broadcast(JSONObject().put("type", "overlayError").put("text", "Preklad nebeží – v telefóne stlač Spustiť."))
            return
        }
        server.broadcast(JSONObject().put("type", "overlayBusy"))
        status("Prekladám obrazovku…")
        CaptureService.requestScan()
    }

    /** Je na TV práve otvorený preklad celej obrazovky? */
    @Volatile var overlayShown = false

    /** Tlačidlo (hlasitosť / spúšť): otvorí alebo zavrie preklad obrazovky. */
    fun toggleScan() {
        if (overlayShown) closeOverlay() else requestScan()
    }

    fun closeOverlay() {
        overlayShown = false
        server.broadcast(JSONObject().put("type", "overlayClose"))
        status("Preklad obrazovky zavretý")
    }

    fun scanFailed(msg: String) {
        server.broadcast(JSONObject().put("type", "overlayError").put("text", msg))
    }

    fun publishScan(items: List<ScanItem>, auto: Boolean = false) {
        aiWorker.execute {
            if (items.isEmpty()) {
                if (auto) return@execute
                scanFailed("Na obrazovke som nenašiel text na preklad.")
                return@execute
            }
            val texts = items.map { it.text }
            val translated = translator.aiBatch(texts) ?: texts.map { translator.offline(it) }
            val arr = org.json.JSONArray()
            items.forEachIndexed { i, item ->
                arr.put(JSONObject().put("t", translated.getOrNull(i) ?: item.text).put("o", item.text)
                    .put("x", item.x.toDouble()).put("y", item.y.toDouble()).put("w", item.w.toDouble()).put("h", item.h.toDouble())
                    .put("lines", item.lines))
            }
            overlayShown = true
            server.broadcast(JSONObject().put("type", "overlay").put("items", arr))
            status("Obrazovka preložená (${items.size} blokov) ✔")
        }
    }

    /** Titulky z obrazovky zmizli. */
    fun clear() {
        worker.execute { server.broadcast(JSONObject().put("type", "clear")) }
    }

    /** Skúšobný titulok bez PS5 – overí spojenie s TV a vzhľad titulkov. */
    fun test() {
        worker.execute {
            val id = counter.incrementAndGet()
            currentId = id
            val tr = if (prefs.lang == "sk") "Ahoj! Toto je skúška titulkov na televízore." else "Ahoj! Tohle je zkouška titulků na televizi."
            send(id, tr, "Hello! This is a subtitle test.")
        }
    }
}
