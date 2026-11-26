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
        .put("dub", prefs.dub == 2)

    fun pushConfig() = server.broadcast(configMessage())

    fun status(text: String) = main.post { ui?.onStatus(text) }
    fun preview(bmp: Bitmap, ocr: String) = main.post { ui?.onPreview(bmp, ocr) }

    /** Nová anglická replika – preloží ju, pošle do TV a nadabuje. */
    fun publish(orig: String) {
        worker.execute {
            val id = counter.incrementAndGet()
            val tr = translator.translate(orig)
            server.broadcast(JSONObject().put("type", "sub").put("id", id).put("text", tr).put("orig", orig))
            when (prefs.dub) {
                1 -> dubber.speakOnPhone(id, tr)
                2 -> dubber.synthForTv(id, tr)
            }
            main.post { ui?.onSubtitle(orig, tr) }
        }
    }

    /** Titulky z obrazovky zmizli. */
    fun clear() {
        worker.execute { server.broadcast(JSONObject().put("type", "clear")) }
    }

    /** Skúšobná replika bez PS5 – overí spojenie s TV a hlas. */
    fun test() {
        worker.execute {
            val id = counter.incrementAndGet()
            val tr = if (prefs.lang == "sk") "Ahoj! Toto je skúška titulkov a dabingu." else "Ahoj! Tohle je zkouška titulků a dabingu."
            server.broadcast(JSONObject().put("type", "sub").put("id", id).put("text", tr).put("orig", "Hello! This is a subtitle and dubbing test."))
            when (prefs.dub) {
                1 -> dubber.speakOnPhone(id, tr)
                2 -> dubber.synthForTv(id, tr)
            }
            main.post { ui?.onSubtitle("(test)", tr) }
        }
    }
}
