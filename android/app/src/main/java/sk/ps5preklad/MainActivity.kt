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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import sk.ps5preklad.Kit.Companion.ACCENT
import sk.ps5preklad.Kit.Companion.ACCENT2
import sk.ps5preklad.Kit.Companion.AMBER
import sk.ps5preklad.Kit.Companion.BG
import sk.ps5preklad.Kit.Companion.CARD2
import sk.ps5preklad.Kit.Companion.GREEN
import sk.ps5preklad.Kit.Companion.LINE
import sk.ps5preklad.Kit.Companion.RED
import sk.ps5preklad.Kit.Companion.SUB
import sk.ps5preklad.Kit.Companion.TEXT

/**
 * Hlavná obrazovka s tromi záložkami:
 *  Domov – spustenie, stav, živý obraz a preklad,
 *  Titulky – odkiaľ čítať, vzhľad na TV, jazyk, AI preklad,
 *  Nastavenia – spárovanie s PS5, kvalita obrazu, pomoc.
 */
class MainActivity : Activity(), Engine.Ui {
    private lateinit var k: Kit

    // Domov
    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var tilePs5: TextView
    private lateinit var tileTv: TextView
    private lateinit var tileAi: TextView
    private lateinit var startBtn: TextView
    private lateinit var tvAddress: TextView
    private lateinit var pairBanner: LinearLayout
    private lateinit var updateBanner: LinearLayout
    private lateinit var updateText: TextView
    private lateinit var previewHome: ImageView
    private lateinit var ocrText: TextView
    private lateinit var lastSub: TextView

    // Titulky
    private lateinit var previewSubs: ImageView
    private lateinit var aiState: TextView
    private lateinit var glossaryList: LinearLayout
    private var lastOrig = ""
    private var lastTr = ""

    // Nastavenia
    private lateinit var pairState: TextView
    private lateinit var pairInfo: TextView
    private lateinit var pairBody: LinearLayout
    private lateinit var pairToggle: TextView
    private lateinit var accountEdit: EditText
    private lateinit var hostEdit: EditText

    private val pages = mutableListOf<View>()
    private lateinit var selectTab: (Int) -> Unit
    private var clients = 0
    private var connected = false

    private val prefs get() = Engine.prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        k = Kit(this)
        window.statusBarColor = BG
        window.navigationBarColor = Kit.CARD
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
        clients = Engine.server.clientCount
        accountEdit.setText(prefs.accountId)
        if (!CaptureService.running) connected = false
        onStatus(
            when {
                CaptureService.running -> if (connected) "Pripojené k PS5 – prekladám" else "Pripájam sa…"
                !prefs.paired -> "Najprv spáruj telefón s PS5"
                else -> "Pripravené na hranie"
            }
        )
        redrawPreview()
        checkUpdate(false)
    }

    private fun checkUpdate(force: Boolean) {
        Thread {
            val info = Updater.check(this, force)
            runOnUiThread {
                if (info != null) {
                    updateText.text = "✨ Nová verzia ${info.versionName} je dostupná"
                    updateBanner.visibility = View.VISIBLE
                } else {
                    updateBanner.visibility = View.GONE
                }
                if (force) Toast.makeText(this,
                    if (info != null) "Dostupná je verzia ${info.versionName} – nájdeš ju na Domov." else "Máš najnovšiu verziu.",
                    Toast.LENGTH_LONG).show()
                if (force && info != null) selectTab(0)
            }
        }.start()
    }

    override fun onDestroy() {
        if (Engine.ui === this) Engine.ui = null
        super.onDestroy()
    }

    // ================= Kostra: stránky + spodná lišta =================

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }
        val frame = FrameLayout(this)
        root.addView(frame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        pages.add(page(frame) { buildHome(it) })
        pages.add(page(frame) { buildSubtitles(it) })
        pages.add(page(frame) { buildSettings(it) })

        val (bar, select) = k.navBar(listOf("🎮" to "Domov", "💬" to "Titulky", "⚙️" to "Nastavenia")) { showPage(it) }
        selectTab = { i -> select(i); showPage(i) }
        root.addView(bar)
        selectTab(0)
        return root
    }

    private fun page(frame: FrameLayout, build: (LinearLayout) -> Unit): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(k.dp(18), k.dp(20), k.dp(18), k.dp(24))
        }
        build(col)
        val sv = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            addView(col)
        }
        frame.addView(sv)
        return sv
    }

    private fun showPage(i: Int) {
        pages.forEachIndexed { idx, v -> v.visibility = if (idx == i) View.VISIBLE else View.GONE }
        if (i == 1) redrawPreview()
    }

    private fun pageHeader(col: LinearLayout, title: String, subtitle: String) {
        col.addView(k.text(title, 28f, TEXT, true))
        col.addView(k.text(subtitle, 14f, SUB), k.lp(top = 2, bottom = 18))
    }

    private fun previewView(): ImageView = ImageView(this).apply {
        adjustViewBounds = true
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = k.rounded(CARD2, 16)
        minimumHeight = k.dp(120)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, k.dpf(16f))
            }
        }
    }

    // ================= Domov =================

    private fun buildHome(col: LinearLayout) {
        // Hlavička s logom
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, k.dpf(14f))
                }
            }
        }
        head.addView(logo, LinearLayout.LayoutParams(k.dp(52), k.dp(52)).apply { marginEnd = k.dp(12) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(k.text("PS5 Preklad", 24f, TEXT, true))
        titles.addView(k.text("České titulky k hrám", 13.5f, SUB))
        head.addView(titles)
        col.addView(head, k.lp(bottom = 18))

        // Dostupná aktualizácia
        updateBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = k.gradient(ACCENT, Kit.PURPLE, 18)
            setPadding(k.dp(16), k.dp(14), k.dp(16), k.dp(14))
            visibility = View.GONE
        }
        updateText = k.text("", 15f, android.graphics.Color.WHITE, true)
        updateBanner.addView(updateText)
        updateBanner.addView(k.secondaryButton("⬆  Aktualizovať teraz") {
            Updater.install(this) { msg -> updateText.text = msg }
        }, k.lp(top = 10))
        col.addView(updateBanner, k.lp(bottom = 14))

        // Upozornenie, ak ešte nie je spárované
        pairBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = k.ripple(k.rounded((AMBER and 0x00FFFFFF) or 0x22000000, 18, (AMBER and 0x00FFFFFF) or 0x66000000), 18)
            setPadding(k.dp(16), k.dp(14), k.dp(16), k.dp(14))
            isClickable = true
            setOnClickListener { selectTab(2) }
        }
        pairBanner.addView(k.text("⚠️  Telefón ešte nie je spárovaný s PS5", 14.5f, TEXT, true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pairBanner.addView(k.text("Spárovať ›", 14f, AMBER, true))
        col.addView(pairBanner, k.lp(bottom = 14))

        // Hlavná karta: stav + štart
        val c = k.card(col)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        statusDot = k.dot(SUB)
        row.addView(statusDot, LinearLayout.LayoutParams(k.dp(10), k.dp(10)).apply { marginEnd = k.dp(10) })
        statusText = k.text("", 15.5f, TEXT, true)
        row.addView(statusText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(row)

        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (t1, s1) = k.statTile("🎮", "PS5"); tilePs5 = s1
        val (t2, s2) = k.statTile("📺", "Televízor"); tileTv = s2
        val (t3, s3) = k.statTile("🌍", "Preklad"); tileAi = s3
        tiles.addView(t1, k.weight(end = 5))
        tiles.addView(t2, k.weight(start = 5, end = 5))
        tiles.addView(t3, k.weight(start = 5))
        c.addView(tiles, k.lp(top = 14, bottom = 16))

        startBtn = k.primaryButton("▶  Spustiť preklad") { toggle() }
        c.addView(startBtn)

        val two = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        two.addView(k.secondaryButton("📺  Test do TV") { Engine.test() }, k.weight(top = 10, end = 5))
        two.addView(k.secondaryButton("🔍  Preložiť obrazovku") { Engine.requestScan() }, k.weight(top = 10, start = 5))
        c.addView(two)

        // Naživo
        val live = k.card(col)
        k.cardTitle(live, "🎬", "Naživo")
        previewHome = previewView()
        live.addView(previewHome, k.lp(top = 6))
        k.label(live, "Prečítané z hry")
        ocrText = k.text("–", 14f, SUB)
        live.addView(ocrText)
        k.label(live, "Preklad")
        lastSub = k.text("–", 17f, TEXT, true)
        live.addView(lastSub)
        live.addView(k.secondaryButton("✏️  Opraviť tento preklad") { fixLast() }, k.lp(top = 10))

        // Adresa pre TV
        val tv = k.card(col)
        k.cardTitle(tv, "📡", "Adresa pre aplikáciu v TV")
        tvAddress = k.text("", 26f, ACCENT2, true).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        tv.addView(tvAddress, k.lp(top = 2))
        k.note(tv, "Zadaj ju v TV aplikácii PS5 Preklad (tlačidlo Späť → nastavenia). Na ovládači TV: OK = preložiť celú obrazovku.")
        tv.addView(k.secondaryButton("📖  Návod") { openGuide() }, k.lp(top = 8))
    }

    // ================= Titulky =================

    private fun buildSubtitles(col: LinearLayout) {
        pageHeader(col, "Titulky", "Odkiaľ ich čítať a ako vyzerajú na TV")

        val area = k.card(col)
        k.cardTitle(area, "🔲", "Odkiaľ čítať titulky")
        k.note(area, "Červený rámček musí obklopovať anglické titulky hry. Každá hra ich má trochu inde.")
        previewSubs = previewView()
        area.addView(previewSubs, k.lp(top = 4))
        val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        legend.addView(k.pill("▭ číta odtiaľto", RED), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = k.dp(8) })
        legend.addView(k.pill("▭ preklad na TV", GREEN))
        area.addView(legend, k.lp(top = 10))
        k.slider(area, "Horný okraj", 0, 95, prefs.top, " %") { prefs.top = it; redrawPreview() }
        k.slider(area, "Dolný okraj", 5, 100, prefs.bottom, " %") { prefs.bottom = it; redrawPreview() }
        k.slider(area, "Ľavý okraj", 0, 90, prefs.left, " %") { prefs.left = it; redrawPreview() }
        k.slider(area, "Pravý okraj", 10, 100, prefs.right, " %") { prefs.right = it; redrawPreview() }
        k.label(area, "Ignorovať iný text v hre (nálepky, značky…)")
        k.segmented(area, listOf("Len text v strede", "Celý rámček"), if (prefs.centerOnly) 0 else 1) { i -> prefs.centerOnly = i == 0 }
        k.segmented(area, listOf("Len svetlé písmo", "Akékoľvek písmo"), if (prefs.brightOnly) 0 else 1) { i -> prefs.brightOnly = i == 0 }
        k.note(area, "Titulky bývajú v strede a bielym písmom. Ak má hra titulky inde alebo farebné, prepni na „Celý rámček“ alebo „Akékoľvek písmo“.")

        val look = k.card(col)
        k.cardTitle(look, "📺", "Vzhľad na TV")
        k.note(look, "Zmeny sa na TV prejavia hneď – zelený rámček v náhľade ukazuje výsledok.")
        k.slider(look, "Výška od spodku", 0, 85, prefs.subPos, " %") { prefs.subPos = it; Engine.pushConfig(); redrawPreview() }
        k.slider(look, "Šírka titulkov", 40, 100, prefs.subWidth, " %") { prefs.subWidth = it; Engine.pushConfig(); redrawPreview() }
        k.slider(look, "Veľkosť písma", 24, 90, prefs.fontSize, " px") { prefs.fontSize = it; Engine.pushConfig(); redrawPreview() }
        k.slider(look, "Tmavosť pozadia", 0, 100, prefs.subBg, " %") { prefs.subBg = it; Engine.pushConfig(); redrawPreview() }
        k.label(look, "Anglický originál pod prekladom")
        k.segmented(look, listOf("Skryť", "Zobraziť"), if (prefs.showOrig) 1 else 0) { i ->
            prefs.showOrig = i == 1; Engine.pushConfig()
        }

        val time = k.card(col)
        k.cardTitle(time, "⏱️", "Čas na prečítanie")
        k.note(time, "Dlhší titulok ostane na TV dlhšie. Ak príde ďalšia replika skôr, predchádzajúca sa posunie vyššie a ostane, kým ju nedočítaš.")
        k.slider(time, "Čas na prečítanie", 50, 300, prefs.readPct, " %") { prefs.readPct = it; Engine.pushConfig() }
        k.slider(time, "Najkratšie zobrazenie", 1, 10, prefs.minShow, " s") { prefs.minShow = it; Engine.pushConfig() }
        k.label(time, "Predchádzajúci titulok nechať na dočítanie")
        k.segmented(time, listOf("Áno", "Nie"), if (prefs.stack) 0 else 1) { i -> prefs.stack = i == 0; Engine.pushConfig() }

        val gl = k.card(col)
        k.cardTitle(gl, "📖", "Môj slovník")
        k.note(gl, "Výrazy, ktoré prekladač prekladá zle (mená, slang, miesta). Tvoj preklad sa použije vždy – offline aj s AI. Celé vety pridáš tlačidlom „Opraviť tento preklad“ na Domov.")
        glossaryList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gl.addView(glossaryList)
        gl.addView(k.secondaryButton("➕  Pridať výraz") { editGlossary(null, null) }, k.lp(top = 10))
        rebuildGlossary()

        val lang = k.card(col)
        k.cardTitle(lang, "🌍", "Jazyk prekladu")
        k.segmented(lang, listOf("🇨🇿  Čeština", "🇸🇰  Slovenčina"), if (prefs.lang == "sk") 1 else 0) { i ->
            prefs.lang = if (i == 1) "sk" else "cs"
            Thread { Engine.translator.prepare() }.start()
            Engine.translator.resetContext()
            rebuildGlossary()
        }

        val ai = k.card(col)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(k.text("✨  AI preklad (Gemini)", 18f, TEXT, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        aiState = k.pill("", SUB)
        head.addView(aiState)
        ai.addView(head, k.lp(bottom = 6))
        k.note(ai, "Nepovinné. Prirodzenejší preklad, pozná mená a rod postáv. Bezplatný kľúč: aistudio.google.com/apikey")
        k.label(ai, "Kedy ukázať titulok")
        k.segmented(ai, listOf("Počkať na AI", "Hneď + vylepšiť"), if (prefs.aiMode == 1) 0 else 1) { i -> prefs.aiMode = if (i == 0) 1 else 0 }
        k.note(ai, "Počkať na AI: titulok sa ukáže raz, asi o pol sekundy neskôr. Hneď + vylepšiť: ukáže sa okamžite a o chvíľu sa nahradí presnejším prekladom.")
        val game = k.input("Názov hry (napr. The Last of Us)", prefs.gameName)
        ai.addView(game, k.lp(top = 6))
        val key = k.input("Gemini API kľúč", prefs.geminiKey, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        ai.addView(key, k.lp(top = 8))
        val model = k.input("Model (predvolený ${Prefs.DEFAULT_MODEL})", prefs.geminiModel)
        ai.addView(model, k.lp(top = 8))
        ai.addView(k.secondaryButton("💾  Uložiť") {
            prefs.gameName = game.text.toString()
            prefs.geminiKey = key.text.toString()
            prefs.geminiModel = model.text.toString()
            Engine.translator.resetContext()
            refresh()
            Toast.makeText(this, "Uložené", Toast.LENGTH_SHORT).show()
        }, k.lp(top = 10))
    }

    // ================= Nastavenia =================

    private fun buildSettings(col: LinearLayout) {
        pageHeader(col, "Nastavenia", "Spárovanie s PS5 a pomoc")

        // PS5
        val c = k.card(col)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(k.text("🎮  PlayStation 5", 18f, TEXT, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pairState = k.pill("", SUB)
        head.addView(pairState)
        c.addView(head)
        pairInfo = k.text("", 14f, SUB)
        c.addView(pairInfo, k.lp(top = 6))
        pairToggle = k.secondaryButton("") {
            pairBody.visibility = if (pairBody.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            refresh()
        }
        c.addView(pairToggle, k.lp(top = 12))

        pairBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(pairBody, k.lp(top = 6))
        pairBody.visibility = if (prefs.paired) View.GONE else View.VISIBLE
        val b = pairBody

        k.note(b, "Stačí raz. Použi druhý PSN účet – hráš na svojom a telefón sa pripája ako druhý používateľ, takže ti neodpojí ovládač.")
        b.addView(k.secondaryButton("📖  Podrobný návod") { openGuide() }, k.lp(top = 4))

        step(b, "1", "Prihlás sa do PSN druhým účtom")
        b.addView(k.secondaryButton("Prihlásiť sa do PSN") {
            startActivity(Intent(this, PsnLoginActivity::class.java))
        }, k.lp(top = 4))
        accountEdit = k.input("PSN Account ID (vyplní sa samo)", prefs.accountId)
        b.addView(accountEdit, k.lp(top = 8))

        step(b, "2", "Nájdi PS5 v sieti (musí byť zapnutá)")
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

        // Kvalita
        val q = k.card(col)
        k.cardTitle(q, "🖼️", "Kvalita obrazu z PS5")
        k.note(q, "1080p číta drobné titulky lepšie. 720p pomôže pri slabšej Wi‑Fi alebo pomalšom telefóne.")
        k.segmented(q, listOf("1080p", "720p"), if (prefs.resolution >= 1080) 0 else 1) { i ->
            prefs.resolution = if (i == 0) 1080 else 720
        }

        // Pomoc
        val h = k.card(col)
        k.cardTitle(h, "🛟", "Pomoc")
        h.addView(k.primaryButton("📖  Návod na inštaláciu a nastavenie") { openGuide() }, k.lp(top = 6))
        h.addView(k.secondaryButton("⬆  Skontrolovať aktualizácie") { checkUpdate(true) }, k.lp(top = 10))
        h.addView(k.secondaryButton("🧾  Záznam udalostí (pre opravu chýb)") { showLog() }, k.lp(top = 10))
        k.note(h, "Tipy: PS5 pripoj k routeru káblom. Na Xiaomi/Samsung nastav pre PS5 Preklad batériu „Bez obmedzení“, inak sa pri zhasnutom displeji vypne.")
        h.addView(k.text("Verzia ${packageManager.getPackageInfo(packageName, 0).versionName}", 12.5f, SUB), k.lp(top = 8))
    }

    private fun step(parent: LinearLayout, n: String, t: String) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(k.stepBadge(n), LinearLayout.LayoutParams(k.dp(24), k.dp(24)).apply { marginEnd = k.dp(10) })
        row.addView(k.text(t, 14.5f, TEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(row, k.lp(top = 14, bottom = 4))
    }

    // ================= Náhľad =================

    /** Nakreslí na poslednú snímku z PS5 oblasť čítania a miesto, kde sa ukáže preklad. */
    private fun redrawPreview() {
        if (!::previewHome.isInitialized || !::previewSubs.isInitialized) return
        val src = Engine.lastFrame
        val w = src?.width ?: 640
        val h = src?.height ?: 360
        val bmp = if (src != null) src.copy(Bitmap.Config.ARGB_8888, true)
        else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(CARD2) }
        val cv = android.graphics.Canvas(bmp)
        val p = prefs
        val s = w / 640f
        if (src == null) {
            cv.drawText("Obraz z PS5 sa ukáže po spustení", w / 2f, h * 0.42f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = SUB; textSize = 20f * s; textAlign = android.graphics.Paint.Align.CENTER
            })
        }
        cv.drawRect(w * p.left / 100f, h * p.top / 100f, w * p.right / 100f, h * p.bottom / 100f,
            android.graphics.Paint().apply { color = RED; style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f * s })
        // Ukážka prekladu na TV (TV má 1080 px na výšku): dlhší titulok zalomený podľa šírky
        val scale = h / 1080f
        val fontPx = p.fontSize * scale
        val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = fontPx
            typeface = android.graphics.Typeface.DEFAULT_BOLD; textAlign = android.graphics.Paint.Align.CENTER
        }
        val padX = 26f * scale; val padY = 10f * scale
        val areaW = w * p.subWidth / 100f
        val maxText = areaW - 2 * padX
        val sample = "Toto je ukážka dlhšieho českého titulku, aby si videl, ako široko sa zobrazí na televízore."
        val lines = mutableListOf<String>()
        var cur = ""
        for (word in sample.split(" ")) {
            val t = if (cur.isEmpty()) word else "$cur $word"
            if (tp.measureText(t) <= maxText || cur.isEmpty()) cur = t else { lines.add(cur); cur = word }
        }
        if (cur.isNotEmpty()) lines.add(cur)
        val lineH = fontPx * 1.25f
        val tw = lines.maxOf { tp.measureText(it) }
        val boxH = lineH * lines.size + padY * 2
        val bottom = h - h * p.subPos / 100f
        val top = bottom - boxH
        val l = w / 2f - tw / 2 - padX; val r = w / 2f + tw / 2 + padX
        val rr = 10f * scale
        // prerušovaný rámček = najväčšia povolená šírka titulkov
        cv.drawRect(w / 2f - areaW / 2, top - 6f * s, w / 2f + areaW / 2, bottom + 6f * s,
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = GREEN; alpha = 170; style = android.graphics.Paint.Style.STROKE; strokeWidth = 1.5f * s
                pathEffect = android.graphics.DashPathEffect(floatArrayOf(8f * s, 6f * s), 0f)
            })
        cv.drawRoundRect(l, top, r, bottom, rr, rr, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = ((p.subBg * 255 / 100) shl 24) })
        cv.drawRoundRect(l, top, r, bottom, rr, rr, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = GREEN; style = android.graphics.Paint.Style.STROKE; strokeWidth = 2.5f * s
        })
        lines.forEachIndexed { i, line ->
            cv.drawText(line, w / 2f, top + padY + lineH * (i + 1) - fontPx * 0.3f, tp)
        }
        previewSubs.setImageBitmap(bmp)
        previewHome.setImageBitmap(src ?: bmp)
    }

    // ================= Stav =================

    private fun refresh() {
        val running = CaptureService.running
        startBtn.text = if (running) "■  Zastaviť preklad" else "▶  Spustiť preklad"
        startBtn.background = k.ripple(
            if (running) k.gradient(0xFFE5484D.toInt(), 0xFFF76B15.toInt(), 18) else k.gradient(ACCENT, ACCENT2, 18), 18
        )
        val dotColor = when {
            running && connected -> GREEN
            running -> AMBER
            else -> SUB
        }
        (statusDot.background as? android.graphics.drawable.GradientDrawable)?.setColor(dotColor)

        fun tile(v: TextView, t: String, color: Int) { v.text = t; v.setTextColor(color) }
        tile(tilePs5, when { running && connected -> "Pripojené"; running -> "Pripája sa"; prefs.paired -> "Spárované"; else -> "Nespárované" },
            when { running && connected -> GREEN; running -> AMBER; prefs.paired -> SUB; else -> AMBER })
        tile(tileTv, if (clients > 0) "Pripojený" else "Čaká", if (clients > 0) GREEN else SUB)
        val ai = Engine.translator.geminiActive
        tile(tileAi, if (ai) "AI" else "Offline", if (ai) Kit.PURPLE else ACCENT2)

        pairBanner.visibility = if (prefs.paired) View.GONE else View.VISIBLE

        val ip = localIpAddress()
        tvAddress.text = ip ?: "bez Wi‑Fi"

        if (::pairState.isInitialized) {
            if (prefs.paired) k.setPill(pairState, "✓ Spárované", GREEN) else k.setPill(pairState, "Nespárované", AMBER)
            pairInfo.text = if (prefs.paired) "${prefs.ps5Name} · ${prefs.ps5Host}" else "Postup nižšie trvá asi 2 minúty."
            pairToggle.text = if (pairBody.visibility == View.VISIBLE) "Skryť postup" else if (prefs.paired) "Spárovať znova" else "Spárovať"
            pairToggle.visibility = if (prefs.paired) View.VISIBLE else View.GONE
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
                Toast.makeText(this, "Najprv spáruj telefón s PS5.", Toast.LENGTH_LONG).show()
                selectTab(2)
                return
            }
            startForegroundService(Intent(this, CaptureService::class.java))
        }
        startBtn.postDelayed({ refresh() }, 600)
    }

    // ================= Akcie =================

    // ---------------- Slovník a opravy ----------------

    private val speakerPrefix = Regex("^[A-Za-z][A-Za-z0-9 .'\\-]{0,23}?\\s*[:：]\\s+")
    private val speakerPrefixAny = Regex("^[\\p{L}][\\p{L}0-9 .'\\-]{0,23}?\\s*[:：]\\s+")

    private fun rebuildGlossary() {
        if (!::glossaryList.isInitialized) return
        glossaryList.removeAllViews()
        val map = prefs.glossary()
        if (map.isEmpty()) {
            glossaryList.addView(k.text("Zatiaľ prázdny.", 13.5f, SUB), k.lp(top = 4))
            return
        }
        for ((en, mine) in map) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = k.ripple(k.rounded(CARD2, 14, LINE), 14)
                setPadding(k.dp(14), k.dp(10), k.dp(14), k.dp(10))
                isClickable = true
                setOnClickListener { editGlossary(en, mine) }
            }
            row.addView(k.text(en, 13.5f, SUB))
            row.addView(k.text("→ $mine", 15f, TEXT, true))
            glossaryList.addView(row, k.lp(top = 6))
        }
    }

    private fun saveGlossary(oldKey: String?, en: String, mine: String) {
        val m = prefs.glossary()
        if (oldKey != null) m.remove(oldKey)
        if (en.isNotBlank() && mine.isNotBlank()) m[en.trim()] = mine.trim()
        prefs.setGlossary(m)
        Engine.translator.glossaryChanged()
        rebuildGlossary()
    }

    /** Pridanie alebo úprava výrazu v slovníku. */
    private fun editGlossary(en: String?, mine: String?) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(k.dp(20), k.dp(8), k.dp(20), 0) }
        val enEdit = k.input("Anglicky (napr. dude)", en ?: "")
        val myEdit = k.input("Môj preklad (napr. kámo)", mine ?: "")
        box.addView(enEdit); box.addView(myEdit, k.lp(top = 8))
        val d = android.app.AlertDialog.Builder(this)
            .setTitle(if (en == null) "Pridať do slovníka" else "Upraviť výraz")
            .setView(box)
            .setPositiveButton("Uložiť") { _, _ -> saveGlossary(en, enEdit.text.toString(), myEdit.text.toString()) }
            .setNegativeButton("Zrušiť", null)
        if (en != null) d.setNeutralButton("Zmazať") { _, _ -> saveGlossary(en, "", "") }
        d.show()
    }

    /** Oprava posledného prekladu – uloží sa pre celú vetu a použije sa vždy, keď sa veta zopakuje. */
    private fun fixLast() {
        if (lastOrig.isBlank()) {
            Toast.makeText(this, "Zatiaľ nie je čo opraviť – počkaj na titulok z hry.", Toast.LENGTH_LONG).show()
            return
        }
        val en = lastOrig.replace(speakerPrefix, "").trim()
        val tr = lastTr.replace(speakerPrefixAny, "").trim()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(k.dp(20), k.dp(8), k.dp(20), 0) }
        box.addView(k.text(en, 14f, SUB))
        val myEdit = k.input("Správny preklad", tr)
        box.addView(myEdit, k.lp(top = 10))
        box.addView(k.text("Chceš opraviť len jedno slovo? Pridaj ho do slovníka v záložke Titulky.", 12.5f, SUB), k.lp(top = 8))
        android.app.AlertDialog.Builder(this)
            .setTitle("Opraviť preklad")
            .setView(box)
            .setPositiveButton("Uložiť") { _, _ ->
                saveGlossary(null, en, myEdit.text.toString())
                lastSub.text = myEdit.text.toString()
                Toast.makeText(this, "Uložené – táto veta sa odteraz preloží takto.", Toast.LENGTH_LONG).show()
            }
            .setNeutralButton("Pridať slovo…") { _, _ -> editGlossary(null, null) }
            .setNegativeButton("Zrušiť", null)
            .show()
    }

    private fun openGuide() = startActivity(Intent(this, GuideActivity::class.java))

    private fun showLog() {
        val text = try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-v", "time",
                "ChiakiBridge:V", "CaptureService:V", "SubTranslator:V", "AndroidRuntime:E", "libc:F", "DEBUG:F", "*:S"))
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

    private fun findPs5() {
        onStatus("Hľadám PS5…")
        Thread {
            val found = try { Ps5Discovery.search() } catch (e: Exception) { emptyList() }
            runOnUiThread {
                if (found.isEmpty()) {
                    onStatus("PS5 sa nenašlo. Je zapnuté a na rovnakej sieti?")
                    Toast.makeText(this, "PS5 sa nenašlo. IP nájdeš na PS5: Nastavenia → Sieť → Stav pripojenia.", Toast.LENGTH_LONG).show()
                } else {
                    val f = found.first()
                    hostEdit.setText(f.ip)
                    prefs.ps5Host = f.ip
                    onStatus("Nájdené: ${f.name} (${f.ip})" + if (f.awake) "" else " – zapni ho")
                }
            }
        }.start()
    }

    private fun pair(pinText: String) {
        val host = hostEdit.text.toString().trim()
        val acc = accountEdit.text.toString().trim()
        val pin = pinText.filter { it.isDigit() }
        val accBytes = try { android.util.Base64.decode(acc, android.util.Base64.DEFAULT) } catch (e: Exception) { null }
        val err = when {
            accBytes == null || accBytes.size != 8 -> "Chýba PSN Account ID – najprv sa prihlás do PSN."
            host.isEmpty() -> "Zadaj IP adresu PS5 alebo stlač Nájsť."
            pin.length != 8 -> "Kód z PS5 musí mať 8 číslic."
            else -> null
        }
        if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); onStatus(err); return }
        prefs.accountId = acc
        prefs.ps5Host = host
        onStatus("Párujem s PS5…")
        Thread {
            val r = try { ChiakiNative.regist(host, accBytes!!, pin.toInt()) } catch (e: Throwable) { "ERR|${e.message}" }
            val parts = r.split("|")
            runOnUiThread {
                if (parts[0] == "OK" && parts.size >= 3) {
                    prefs.registKey = parts[1]
                    prefs.morning = parts[2]
                    prefs.ps5Name = parts.getOrElse(3) { "PS5" }.trim().ifEmpty { "PS5" }
                    pairBody.visibility = View.GONE
                    Toast.makeText(this, "Spárované ✔", Toast.LENGTH_LONG).show()
                    onStatus("Spárované ✔ Môžeš spustiť preklad.")
                    selectTab(0)
                } else {
                    val msg = parts.getOrElse(1) { r }
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    onStatus(msg)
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
        statusText.setTextColor(if (text.contains("Chyba") || text.contains("Nepodarilo") || text.contains("zlyhal")) RED else TEXT)
        refresh()
    }

    override fun onSubtitle(orig: String, translated: String) {
        lastSub.text = translated
        if (orig != "Hello! This is a subtitle test.") { lastOrig = orig; lastTr = translated }
    }

    override fun onPreview(bmp: Bitmap, ocr: String) {
        ocrText.text = ocr.ifEmpty { "(nič)" }
        redrawPreview()
    }

    override fun onClients(count: Int) {
        clients = count
        refresh()
    }
}
