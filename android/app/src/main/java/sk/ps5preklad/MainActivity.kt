package sk.ps5preklad

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Outline
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import sk.ps5preklad.Kit.Companion.ACCENT2
import sk.ps5preklad.Kit.Companion.AMBER
import sk.ps5preklad.Kit.Companion.BG
import sk.ps5preklad.Kit.Companion.CARD2
import sk.ps5preklad.Kit.Companion.GREEN
import sk.ps5preklad.Kit.Companion.RED
import sk.ps5preklad.Kit.Companion.SUB
import sk.ps5preklad.Kit.Companion.TEXT

class MainActivity : Activity(), Engine.Ui {
    private lateinit var k: Kit
    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var pillPs5: TextView
    private lateinit var pillTv: TextView
    private lateinit var pillVoice: TextView
    private lateinit var startBtn: TextView
    private lateinit var tvAddress: TextView
    private lateinit var preview: ImageView
    private lateinit var ocrText: TextView
    private lateinit var lastSub: TextView
    private lateinit var pairState: TextView
    private lateinit var pairBody: LinearLayout
    private lateinit var accountEdit: EditText
    private lateinit var hostEdit: EditText
    private lateinit var speakerList: LinearLayout
    private lateinit var aiState: TextView
    private lateinit var maleState: TextView
    private lateinit var maleBtn: TextView
    private var clients = 0
    private var connected = false

    private val prefs get() = Engine.prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        k = Kit(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        Engine.ui = this
        Engine.dubber.initMale()
        clients = Engine.server.clientCount
        accountEdit.setText(prefs.accountId)
        if (!CaptureService.running) connected = false
        onStatus(
            when {
                CaptureService.running -> if (connected) "Pripojené k PS5 – prekladám" else "Beží…"
                !prefs.paired -> "Najprv spáruj telefón s PS5 (dole)."
                Engine.dubber.ready -> "Pripravené. Stlač Spustiť."
                else -> Engine.dubber.status
            }
        )
    }

    override fun onDestroy() {
        if (Engine.ui === this) Engine.ui = null
        super.onDestroy()
    }

    // ================= Rozloženie =================

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(k.dp(18), k.dp(22), k.dp(18), k.dp(40))
        }

        // Hlavička
        root.addView(k.text("PS5 Preklad", 30f, TEXT, true))
        root.addView(k.text("České titulky a dabing k hrám", 14f, SUB), k.lp(bottom = 18))

        buildHero(root)
        buildLive(root)
        buildVoice(root)
        buildAi(root)
        buildPairing(root)

        root.addView(k.text("verzia ${packageManager.getPackageInfo(packageName, 0).versionName}", 12f, SUB).apply {
            gravity = Gravity.CENTER
        }, k.lp(top = 6))

        return ScrollView(this).apply {
            setBackgroundColor(BG)
            isVerticalScrollBarEnabled = false
            addView(root)
        }
    }

    private fun buildHero(root: LinearLayout) {
        val c = k.card(root)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusDot = k.dot(SUB)
        row.addView(statusDot, LinearLayout.LayoutParams(k.dp(10), k.dp(10)).apply { marginEnd = k.dp(10) })
        statusText = k.text("", 15.5f, TEXT, true)
        row.addView(statusText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(row)

        val pills = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        pillPs5 = k.pill("PS5", SUB)
        pillTv = k.pill("TV", SUB)
        pillVoice = k.pill("Hlas", SUB)
        for (p in listOf(pillPs5, pillTv, pillVoice)) {
            pills.addView(p, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = k.dp(8) })
        }
        c.addView(pills, k.lp(top = 12, bottom = 16))

        startBtn = k.primaryButton("▶  Spustiť") { toggle() }
        c.addView(startBtn)

        val two = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        two.addView(k.secondaryButton("🔊  Test do TV") { Engine.test() }, k.weight(top = 10, end = 5))
        two.addView(k.secondaryButton("🧾  Záznam") { showLog() }, k.weight(top = 10, start = 5))
        c.addView(two)

        tvAddress = k.text("", 13f, SUB)
        c.addView(tvAddress, k.lp(top = 12))
    }

    private fun buildLive(root: LinearLayout) {
        val c = k.card(root)
        k.cardTitle(c, "🎬", "Naživo")
        preview = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = k.rounded(CARD2, 14)
            minimumHeight = k.dp(120)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, k.dpf(14f))
                }
            }
        }
        c.addView(preview, k.lp(top = 6))
        val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        legend.addView(k.pill("▭ odtiaľto číta", RED), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = k.dp(8) })
        legend.addView(k.pill("▭ tu ukáže preklad na TV", GREEN))
        c.addView(legend, k.lp(top = 8))

        k.label(c, "Prečítané (anglicky)")
        ocrText = k.text("–", 14f, SUB)
        c.addView(ocrText)
        k.label(c, "Preklad")
        lastSub = k.text("–", 16f, TEXT, true)
        c.addView(lastSub)

        k.label(c, "Odkiaľ čítať titulky (červený rámček)")
        k.slider(c, "Horný okraj", 0, 95, prefs.top, " %") { prefs.top = it; redrawPreview() }
        k.slider(c, "Dolný okraj", 5, 100, prefs.bottom, " %") { prefs.bottom = it; redrawPreview() }
        k.slider(c, "Ľavý okraj", 0, 90, prefs.left, " %") { prefs.left = it; redrawPreview() }
        k.slider(c, "Pravý okraj", 10, 100, prefs.right, " %") { prefs.right = it; redrawPreview() }

        k.label(c, "Kde zobraziť preklad na TV (zelený rámček)")
        k.slider(c, "Výška od spodku", 0, 85, prefs.subPos, " %") {
            prefs.subPos = it; Engine.pushConfig(); redrawPreview()
        }
        k.slider(c, "Veľkosť písma", 24, 90, prefs.fontSize, " px") {
            prefs.fontSize = it; Engine.pushConfig(); redrawPreview()
        }
        redrawPreview()
    }

    /** Nakreslí na poslednú snímku z PS5 oblasť čítania a miesto, kde sa ukáže preklad. */
    private fun redrawPreview() {
        val src = Engine.lastFrame
        val w = src?.width ?: 640
        val h = src?.height ?: 360
        val bmp = if (src != null) src.copy(Bitmap.Config.ARGB_8888, true)
        else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF1D2533.toInt()) }
        val cv = android.graphics.Canvas(bmp)
        val p = prefs
        val s = w / 640f
        if (src == null) {
            cv.drawText("Obraz z PS5 sa ukáže po spustení", w / 2f, h * 0.45f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = SUB; textSize = 20f * s; textAlign = android.graphics.Paint.Align.CENTER
            })
        }
        // Oblasť čítania
        cv.drawRect(w * p.left / 100f, h * p.top / 100f, w * p.right / 100f, h * p.bottom / 100f,
            android.graphics.Paint().apply { color = RED; style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f * s })
        // Ukážka prekladu na TV (TV má 1080 px na výšku)
        val scale = h / 1080f
        val fontPx = p.fontSize * scale
        val sample = "Ukážka českého titulku na TV"
        val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = fontPx
            typeface = android.graphics.Typeface.DEFAULT_BOLD; textAlign = android.graphics.Paint.Align.CENTER
        }
        val tw = tp.measureText(sample)
        val padX = 26f * scale; val padY = 10f * scale
        val boxH = fontPx * 1.25f + padY * 2
        val bottom = h - h * p.subPos / 100f - h * 0.0f
        val top = bottom - boxH
        val l = w / 2f - tw / 2 - padX; val r = w / 2f + tw / 2 + padX
        val rr = 10f * scale
        cv.drawRoundRect(l, top, r, bottom, rr, rr, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8000000.toInt() })
        cv.drawRoundRect(l, top, r, bottom, rr, rr, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = GREEN; style = android.graphics.Paint.Style.STROKE; strokeWidth = 2.5f * s
        })
        cv.drawText(sample, w / 2f, bottom - padY - fontPx * 0.25f, tp)
        preview.setImageBitmap(bmp)
    }

    private fun buildVoice(root: LinearLayout) {
        val c = k.card(root)
        k.cardTitle(c, "🎙️", "Preklad a dabing")
        k.label(c, "Jazyk")
        k.segmented(c, listOf("Čeština", "Slovenčina"), if (prefs.lang == "sk") 1 else 0) { i ->
            prefs.lang = if (i == 1) "sk" else "cs"
            Thread { Engine.translator.prepare() }.start()
            Engine.dubber.applyLanguage()
            Engine.translator.resetContext()
        }
        k.label(c, "Dabing")
        k.segmented(c, listOf("Vypnutý", "Telefón", "Televízor"), prefs.dub) { i ->
            prefs.dub = i
            if (i != 1) Engine.dubber.stop()
            Engine.pushConfig()
        }
        k.note(c, "Televízor: hlas ide z reproduktorov TV. Telefón: napríklad do Bluetooth slúchadiel.")
        k.slider(c, "Hlasitosť dabingu", 0, 500, prefs.dubVolume, " %") { prefs.dubVolume = it }
        k.slider(c, "Rýchlosť reči", 70, 200, prefs.rate, " %") { prefs.rate = it }

        k.label(c, "Hlas postáv")
        k.segmented(c, listOf("Automaticky", "Muž", "Žena"), prefs.voiceMode) { i -> prefs.voiceMode = i }
        k.note(c, "Automaticky: aplikácia počúva hlas v hre a podľa jeho výšky pozná, či hovorí muž alebo žena. Keď hlas nie je počuť (hudba, šepot), pomôže meno postavy v titulku alebo Gemini.")
        k.label(c, "Mužský hlas")
        k.segmented(c, listOf("Prehĺbený (pôvodný)", "Jirka (doplnok)"), prefs.maleVoice) { i -> prefs.maleVoice = i; refresh() }
        val mrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        mrow.addView(k.text("Doplnok Jirka", 14f, SUB), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        maleState = k.pill("", SUB)
        mrow.addView(maleState)
        c.addView(mrow, k.lp(top = 8))
        maleBtn = k.secondaryButton("⬇  Stiahnuť hlas Jirka (83 MB)") {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Dubber.MALE_ENGINE_URL)))
            Toast.makeText(this, "Po stiahnutí súbor otvor a nainštaluj, potom ho raz spusti.", Toast.LENGTH_LONG).show()
        }
        c.addView(maleBtn, k.lp(top = 8))

        k.label(c, "Kontrola rozpoznávania")
        c.addView(k.secondaryButton("🎧  Prehrať, čo počuje aplikácia (5 s)") { playCaptured() }, k.lp(top = 2))
        k.note(c, "Stlač počas rozhovoru v hre. Mal by si počuť zvuk hry (hlasy). Ak je tam ticho alebo šum, napíš mi.")
        c.addView(k.secondaryButton("↺  Naučiť hlasy nanovo (nová hra)") {
            VoiceAnalyzer.resetLearning(); prefs.setSpeakers(emptyMap()); rebuildSpeakers()
            Toast.makeText(this, "Hranica hlasov sa naučí znova počas hrania.", Toast.LENGTH_SHORT).show()
        }, k.lp(top = 8))
        speakerList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(speakerList)
        rebuildSpeakers()
    }

    private fun buildAi(root: LinearLayout) {
        val c = k.card(root)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(k.text("✨  AI preklad (Gemini)", 18f, TEXT, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        aiState = k.pill("", SUB)
        head.addView(aiState)
        c.addView(head, k.lp(bottom = 6))
        k.note(c, "Nepovinné. Prirodzenejší preklad, pozná mená a rod postáv. Bezplatný kľúč: aistudio.google.com/apikey. Bez kľúča sa prekladá offline v telefóne.")
        val game = k.input("Názov hry (napr. The Last of Us)", prefs.gameName)
        c.addView(game, k.lp(top = 6))
        val key = k.input("Gemini API kľúč", prefs.geminiKey, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        c.addView(key, k.lp(top = 8))
        val model = k.input("Model (predvolený ${Prefs.DEFAULT_MODEL})", prefs.geminiModel)
        c.addView(model, k.lp(top = 8))
        c.addView(k.secondaryButton("Uložiť") {
            prefs.gameName = game.text.toString()
            prefs.geminiKey = key.text.toString()
            prefs.geminiModel = model.text.toString()
            Engine.translator.resetContext()
            refresh()
            Toast.makeText(this, "Uložené", Toast.LENGTH_SHORT).show()
        }, k.lp(top = 10))
    }

    private fun buildPairing(root: LinearLayout) {
        val c = k.card(root)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            isClickable = true
        }
        head.addView(k.text("🎮  Spárovanie s PS5", 18f, TEXT, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pairState = k.pill("", SUB)
        head.addView(pairState)
        c.addView(head)

        pairBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(pairBody, k.lp(top = 8))
        head.setOnClickListener { pairBody.visibility = if (pairBody.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        pairBody.visibility = if (prefs.paired) View.GONE else View.VISIBLE
        val b = pairBody

        k.note(b, "Stačí raz. Použi druhý PSN účet – hráš na svojom, telefón sa pripája ako druhý používateľ, takže ti neodpojí ovládač.")

        step(b, "1", "Prihlás sa do PSN druhým účtom")
        b.addView(k.secondaryButton("Prihlásiť sa do PSN") {
            startActivity(Intent(this, PsnLoginActivity::class.java))
        }, k.lp(top = 4))
        accountEdit = k.input("PSN Account ID (vyplní sa samo)", prefs.accountId)
        b.addView(accountEdit, k.lp(top = 8))

        step(b, "2", "Nájdi PS5 v sieti")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hostEdit = k.input("IP adresa PS5", prefs.ps5Host)
        row.addView(hostEdit, k.weight(end = 8))
        row.addView(k.secondaryButton("  Nájsť  ") { findPs5() })
        b.addView(row, k.lp(top = 4))

        step(b, "3", "Na PS5 (druhý účet): Nastavenia → Systém → Remote Play → Prepojiť zariadenie")
        val pin = k.input("Kód z PS5 (8 číslic)", "", InputType.TYPE_CLASS_NUMBER)
        b.addView(pin, k.lp(top = 4))
        b.addView(k.primaryButton("Spárovať") { pair(pin.text.toString()) }, k.lp(top = 10))

        k.label(b, "Prístupový kód PS5 (ak ho druhý účet má)")
        val pass = k.input("Nepovinné", prefs.ps5Passcode, InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        pass.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { prefs.ps5Passcode = e?.toString() ?: "" }
        })
        b.addView(pass)

        k.label(b, "Kvalita obrazu z PS5")
        k.segmented(b, listOf("1080p (ostrejšie)", "720p (menej dát)"), if (prefs.resolution >= 1080) 0 else 1) { i ->
            prefs.resolution = if (i == 0) 1080 else 720
        }
    }

    private fun step(parent: LinearLayout, n: String, t: String) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(k.stepBadge(n), LinearLayout.LayoutParams(k.dp(24), k.dp(24)).apply { marginEnd = k.dp(10) })
        row.addView(k.text(t, 14.5f, TEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(row, k.lp(top = 14, bottom = 4))
    }

    // ================= Stav =================

    private fun refresh() {
        val running = CaptureService.running
        startBtn.text = if (running) "■  Zastaviť" else "▶  Spustiť"
        startBtn.background = k.ripple(
            if (running) k.gradient(0xFFE5484D.toInt(), 0xFFF76B15.toInt(), 18) else k.gradient(Kit.ACCENT, ACCENT2, 18), 18
        )
        val dotColor = when {
            running && connected -> GREEN
            running -> AMBER
            else -> SUB
        }
        (statusDot.background as? android.graphics.drawable.GradientDrawable)?.setColor(dotColor)

        k.setPill(pillPs5, if (running && connected) "● PS5" else "○ PS5", if (running && connected) GREEN else SUB)
        k.setPill(pillTv, if (clients > 0) "● TV" else "○ TV", if (clients > 0) GREEN else SUB)
        k.setPill(pillVoice, if (Engine.dubber.ready) "● Hlas" else "○ Hlas", if (Engine.dubber.ready) GREEN else AMBER)

        val ip = localIpAddress()
        tvAddress.text = if (ip != null) "📺  Adresa pre aplikáciu v TV:  $ip" else "Telefón nie je pripojený k Wi-Fi."

        if (::pairState.isInitialized) {
            if (prefs.paired) k.setPill(pairState, "✓ ${prefs.ps5Name}", GREEN)
            else k.setPill(pairState, "Nespárované", AMBER)
        }
        if (::maleState.isInitialized) {
            val d = Engine.dubber
            if (d.maleReady) { k.setPill(maleState, "Nainštalovaný", GREEN); maleBtn.visibility = View.GONE }
            else { k.setPill(maleState, "Nenainštalovaný", SUB); maleBtn.visibility = if (prefs.maleVoice == 1) View.VISIBLE else View.GONE }
        }
        if (::aiState.isInitialized) {
            if (prefs.geminiKey.isNotEmpty()) k.setPill(aiState, "Zapnuté", GREEN) else k.setPill(aiState, "Vypnuté", SUB)
        }
    }

    private fun toggle() {
        if (CaptureService.running) {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
            connected = false
        } else {
            if (!prefs.paired) {
                Toast.makeText(this, "Najprv spáruj telefón s PS5 (dole).", Toast.LENGTH_LONG).show()
                pairBody.visibility = View.VISIBLE
                return
            }
            startForegroundService(Intent(this, CaptureService::class.java))
        }
        startBtn.postDelayed({ refresh() }, 600)
    }

    private fun rebuildSpeakers() {
        speakerList.removeAllViews()
        val map = prefs.speakers()
        if (map.isEmpty()) {
            speakerList.addView(k.text("Zatiaľ žiadne zapamätané postavy.", 13f, SUB), k.lp(top = 4))
            return
        }
        for ((name, g) in map) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = k.ripple(k.rounded(CARD2, 14, Kit.LINE), 14)
                setPadding(k.dp(14), k.dp(10), k.dp(10), k.dp(10))
                isClickable = true
                setOnClickListener {
                    val m = prefs.speakers()
                    m[name] = if (m[name] == 'm') 'f' else 'm'
                    prefs.setSpeakers(m)
                    rebuildSpeakers()
                }
            }
            row.addView(k.text(name, 15f, TEXT, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(if (g == 'm') k.pill("♂ muž", ACCENT2) else k.pill("♀ žena", 0xFFFF6FB5.toInt()))
            speakerList.addView(row, k.lp(top = 6))
        }
        speakerList.addView(k.secondaryButton("Zabudnúť všetky postavy") {
            prefs.setSpeakers(emptyMap()); rebuildSpeakers()
        }, k.lp(top = 10))
    }

    // ================= Akcie =================

    private fun showLog() {
        val text = try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-v", "time",
                "ChiakiBridge:V", "CaptureService:V", "SubTranslator:V", "Dubber:V", "VoiceAnalyzer:V", "Engine:V", "AndroidRuntime:E", "libc:F", "DEBUG:F", "*:S"))
            p.inputStream.bufferedReader().readText().ifBlank { "(záznam je prázdny)" }
        } catch (e: Exception) { "Záznam sa nepodarilo načítať: ${e.message}" }
        val tv = TextView(this).apply {
            this.text = text; textSize = 11f; setTextIsSelectable(true); setPadding(k.dp(12), k.dp(12), k.dp(12), k.dp(12))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Záznam udalostí")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Kopírovať") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("ps5preklad-log", text))
                Toast.makeText(this, "Skopírované", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("Zavrieť", null)
            .show()
    }

    private var capturedPlayer: android.media.MediaPlayer? = null

    private fun playCaptured() {
        if (!VoiceAnalyzer.receiving) {
            Toast.makeText(this, "Zo PS5 zatiaľ neprichádza žiadny zvuk. Je spustený preklad?", Toast.LENGTH_LONG).show()
            return
        }
        val f = VoiceAnalyzer.dump(cacheDir) ?: run {
            Toast.makeText(this, "Ešte nie je zachytených 5 sekúnd zvuku.", Toast.LENGTH_SHORT).show(); return
        }
        val e = VoiceAnalyzer.estimate(3000)
        Toast.makeText(this, if (e.hz > 0) "Nameraná výška hlasu: ${e.hz} Hz (hranica muž/žena: ${VoiceAnalyzer.threshold.toInt()} Hz)" else "Hlas sa nepodarilo zmerať (${e.voicedFrames} rámcov)", Toast.LENGTH_LONG).show()
        try {
            capturedPlayer?.release()
            capturedPlayer = android.media.MediaPlayer().apply {
                setDataSource(f.absolutePath); prepare(); start()
            }
        } catch (ex: Exception) {
            Toast.makeText(this, "Prehrávanie zlyhalo: ${ex.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun findPs5() {
        onStatus("Hľadám PS5…")
        Thread {
            val found = try { Ps5Discovery.search() } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (found.isEmpty()) {
                    onStatus("PS5 sa nenašlo. Je zapnuté a na rovnakej sieti?")
                } else {
                    val f = found.first()
                    hostEdit.setText(f.ip)
                    prefs.ps5Host = f.ip
                    onStatus("Nájdené: ${f.name} (${f.ip})" + if (f.awake) "" else " – je v pokojovom režime, zapni ho.")
                }
            }
        }.start()
    }

    private fun pair(pinText: String) {
        val host = hostEdit.text.toString().trim()
        val acc = accountEdit.text.toString().trim()
        val pin = pinText.filter { it.isDigit() }
        val accBytes = try { android.util.Base64.decode(acc, android.util.Base64.DEFAULT) } catch (e: Exception) { null }
        if (accBytes == null || accBytes.size != 8) { onStatus("Chýba PSN Account ID – najprv sa prihlás do PSN."); return }
        if (host.isEmpty()) { onStatus("Zadaj IP adresu PS5 alebo stlač Nájsť."); return }
        if (pin.length != 8) { onStatus("Kód z PS5 musí mať 8 číslic."); return }
        prefs.accountId = acc
        prefs.ps5Host = host
        onStatus("Párujem s PS5…")
        Thread {
            val r = try { ChiakiNative.regist(host, accBytes, pin.toInt()) } catch (e: Throwable) { "ERR|${e.message}" }
            val parts = r.split("|")
            runOnUiThread {
                if (parts[0] == "OK" && parts.size >= 3) {
                    prefs.registKey = parts[1]
                    prefs.morning = parts[2]
                    prefs.ps5Name = parts.getOrElse(3) { "PS5" }.trim().ifEmpty { "PS5" }
                    pairBody.visibility = View.GONE
                    onStatus("Spárované ✔ Teraz stlač Spustiť.")
                } else {
                    onStatus(parts.getOrElse(1) { r })
                }
            }
        }.start()
    }

    // ================= Engine.Ui =================

    override fun onStatus(text: String) {
        when {
            text.startsWith("Pripojené") -> connected = true
            text.contains("prerušilo") || text.contains("Nepodarilo") || text.startsWith("Zastavené") ||
                text.contains("Pripájam") || text.contains("Nedostávam") -> connected = false
        }
        statusText.text = text
        statusText.setTextColor(if (text.contains("✖") || text.contains("Chyba") || text.contains("Nepodarilo")) RED else TEXT)
        refresh()
    }

    override fun onSubtitle(orig: String, translated: String) {
        lastSub.text = translated
    }

    override fun onPreview(bmp: Bitmap, ocr: String) {
        redrawPreview()
        ocrText.text = ocr.ifEmpty { "(nič)" }
    }

    override fun onSpeakersChanged() = rebuildSpeakers()

    override fun onClients(count: Int) {
        clients = count
        refresh()
    }
}
