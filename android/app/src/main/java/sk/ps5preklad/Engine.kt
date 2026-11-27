package sk.ps5preklad

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Spoločné jadro: server pre TV, preklad a dabing. Žije, kým beží aplikácia. */
object Engine {
    lateinit var prefs: Prefs
        private set
    lateinit var server: SubtitleServer
        private set
    lateinit var translator: SubTranslator
        private set
    lateinit var dubber: Dubber
        private set

    private val main = Handler(Looper.getMainLooper())
    private val counter = AtomicLong(System.currentTimeMillis() / 1000 * 100)
    /** Preklad a odoslanie bežia v samostatnom vlákne, aby nebrzdili čítanie titulkov. */
    private val worker = Executors.newSingleThreadExecutor()

    /** Udalosti pre obrazovku aplikácie (volané na hlavnom vlákne). */
    interface Ui {
        fun onStatus(text: String) {}
        fun onSubtitle(orig: String, translated: String) {}
        fun onPreview(bmp: Bitmap, ocr: String) {}
        fun onClients(count: Int) {}
        fun onSpeakersChanged() {}
    }
    @Volatile var ui: Ui? = null

    @Synchronized
    fun init(ctx: Context) {
        if (::prefs.isInitialized) return
        val app = ctx.applicationContext
        prefs = Prefs(app)
        val audioDir = File(app.cacheDir, "audio").apply { mkdirs() }
        audioDir.listFiles()?.forEach { it.delete() }
        server = SubtitleServer(audioDir)
        translator = SubTranslator(prefs)
        dubber = Dubber(app, prefs, audioDir)
        dubber.onStatus = { st -> if (!CaptureService.running) status(st) }
        dubber.init()
        dubber.onTvAudioReady = { id, name ->
            server.broadcast(JSONObject().put("type", "audio").put("id", id).put("url", "/audio/$name"))
        }
        server.onConnectMessage = { configMessage() }
        server.onClientsChanged = { n -> main.post { ui?.onClients(n) } }
        server.start()
    }

    fun configMessage(): JSONObject = JSONObject()
        .put("type", "config")
        .put("fontSize", prefs.fontSize)
        .put("pos", prefs.subPos)
        .put("dub", prefs.dub == 2)

    fun pushConfig() = server.broadcast(configMessage())

    fun status(text: String) = main.post { ui?.onStatus(text) }
    /** Posledná snímka z PS5 – ostane v náhľade aj po zastavení. */
    @Volatile var lastFrame: Bitmap? = null
    fun preview(bmp: Bitmap, ocr: String) { lastFrame = bmp; main.post { ui?.onPreview(bmp, ocr) } }

    /** Nová anglická replika – preloží ju, pošle do TV a nadabuje. */
    /** Meno hovoriaceho na začiatku titulku, napr. „JOEL: Poď sem.“ */
    private val speakerRe = Regex("^([A-Za-z][A-Za-z0-9 .'\\-]{0,23}?)\\s*[:：]\\s+(.+)$")

    /** Posledný známy rod (pre repliky bez mena a bez AI). */
    @Volatile private var lastGender: Char? = null

    fun publish(orig: String, appearedAt: Long = System.currentTimeMillis()) {
        worker.execute {
            val id = counter.incrementAndGet()
            val m = speakerRe.find(orig)
            val rawName = m?.groupValues?.get(1)?.trim()
            val speaker = rawName?.takeIf { it.split(" ").size <= 3 && it.any { c -> c.isLetter() } }
            val line = if (speaker != null) m!!.groupValues[2].trim() else orig
            val res = translator.translate(line, speaker)

            // Hlas v hre: počkáme, kým zaznie aspoň kúsok repliky, a zmeriame jeho výšku.
            // Meriame len zvuk od objavenia titulku (nie predchádzajúcu repliku inej postavy).
            // Počkáme, kým replika znie aspoň ~0,9 s.
            val auto = prefs.voiceMode == 0 && VoiceAnalyzer.receiving
            if (auto) {
                val wait = appearedAt + 900 - System.currentTimeMillis()
                if (wait > 0) Thread.sleep(wait)
            }
            val since = (System.currentTimeMillis() - appearedAt + 100).toInt().coerceIn(700, 2500)
            val voice = if (auto) VoiceAnalyzer.estimate(since) else null
            if (voice != null) android.util.Log.i("Engine", "Hlas: ${voice.hz} Hz, ${voice.voicedFrames} rámcov → ${voice.gender}")

            // Rod: ručné nastavenie > výška hlasu v hre > zapamätaná postava > odhad AI > posledný známy.
            val known = speakers()
            val nameKey = speaker?.let { normName(it) }
            val learned = voice?.gender ?: res.gender
            if (nameKey != null && learned != null && !known.containsKey(nameKey)) {
                known[nameKey] = learned
                prefs.setSpeakers(known)
                main.post { ui?.onSpeakersChanged() }
            }
            val gender = when (prefs.voiceMode) {
                1 -> 'm'
                2 -> 'f'
                else -> voice?.gender ?: (nameKey?.let { known[it] }) ?: res.gender
            }
            if (gender != null) lastGender = gender

            val shown = if (speaker != null) "$speaker: ${res.text}" else res.text
            server.broadcast(JSONObject().put("type", "sub").put("id", id).put("text", shown).put("orig", orig))
            when (prefs.dub) {
                1 -> dubber.speakOnPhone(id, res.text, gender)
                2 -> dubber.synthForTv(id, res.text, gender)
            }
            val hz = when {
                voice == null -> ""
                voice.hz > 0 -> " (${voice.hz} Hz, hranica ${VoiceAnalyzer.threshold.toInt()})"
                !VoiceAnalyzer.receiving -> " (zvuk nejde)"
                else -> " (hlas nerozpoznaný)"
            }
            val g = when (gender) { 'm' -> "♂$hz "; 'f' -> "♀$hz "; else -> "?$hz " }
            main.post { ui?.onSubtitle(orig, g + shown) }
        }
    }

    fun normName(n: String) = n.trim().lowercase().replaceFirstChar { it.uppercase() }

    fun speakers(): MutableMap<String, Char> = prefs.speakers()

    /** Titulky z obrazovky zmizli. */
    fun clear() {
        worker.execute { server.broadcast(JSONObject().put("type", "clear")) }
    }

    /** Pri teste sa použije hlas podľa prepínača (Muž/Žena), pri „Automaticky“ sa striedajú. */
    private var testToggle = false
    private fun testGender(): Char = when (prefs.voiceMode) {
        1 -> 'm'; 2 -> 'f'; else -> { testToggle = !testToggle; if (testToggle) 'm' else 'f' }
    }

    /** Skúšobná replika bez PS5 – overí spojenie s TV a hlas. */
    fun test() {
        worker.execute {
            val id = counter.incrementAndGet()
            val tr = if (prefs.lang == "sk") "Ahoj! Toto je skúška titulkov a dabingu." else "Ahoj! Tohle je zkouška titulků a dabingu."
            server.broadcast(JSONObject().put("type", "sub").put("id", id).put("text", tr).put("orig", "Hello! This is a subtitle and dubbing test."))
            when (prefs.dub) {
                1 -> dubber.speakOnPhone(id, tr, testGender())
                2 -> dubber.synthForTv(id, tr, testGender())
            }
            main.post { ui?.onSubtitle("(test)", tr) }
        }
    }
}
