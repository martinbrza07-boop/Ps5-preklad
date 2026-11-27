package sk.ps5preklad

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity(), Engine.Ui {
    private lateinit var status: TextView
    private lateinit var ipInfo: TextView
    private lateinit var startBtn: Button
    private lateinit var preview: ImageView
    private lateinit var ocrText: TextView
    private lateinit var lastSub: TextView
    private lateinit var pairInfo: TextView
    private lateinit var accountEdit: EditText
    private lateinit var hostEdit: EditText
    private lateinit var speakerList: LinearLayout
    private var clients = 0

    private val prefs get() = Engine.prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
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
        refresh()
        onStatus(if (CaptureService.running) "Prekladám ✔" else Engine.dubber.status.let {
            if (Engine.dubber.ready) "Pripravené. Stlač ŠTART." else it
        })
    }

    override fun onDestroy() {
        if (Engine.ui === this) Engine.ui = null
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        fun header(t: String) = TextView(this).apply {
            text = t; textSize = 18f; setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(20), 0, dp(6))
        }.also { root.addView(it) }
        fun note(t: String) = TextView(this).apply {
            text = t; textSize = 13f; alpha = 0.75f
        }.also { root.addView(it) }

        TextView(this).apply {
            text = "PS5 Preklad"; textSize = 26f; setTypeface(typeface, Typeface.BOLD)
        }.also { root.addView(it) }

        ipInfo = TextView(this).apply { textSize = 16f; setPadding(0, dp(8), 0, dp(8)) }
        root.addView(ipInfo)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startBtn = Button(this).apply { setOnClickListener { toggle() } }
        row.addView(startBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Button(this).apply {
            text = "Test do TV"
            setOnClickListener { Engine.test() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(row)

        status = TextView(this).apply { textSize = 14f; setPadding(0, dp(8), 0, dp(8)) }
        root.addView(status)
        root.addView(Button(this).apply {
            text = "Záznam udalostí (pre opravu chýb)"
            setOnClickListener { showLog() }
        })

        buildPairing(root, ::header, ::note)

        header("Náhľad oblasti titulkov")
        note("Keď preklad beží, tu vidíš obraz z PS5. Červený rámček je oblasť, z ktorej sa čítajú titulky – posuvníkmi nižšie ho nastav tak, aby titulky boli vnútri.")
        preview = ImageView(this).apply {
            adjustViewBounds = true
            setBackgroundColor(Color.DKGRAY)
            minimumHeight = dp(60)
        }
        root.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        ocrText = TextView(this).apply { textSize = 13f; text = "Prečítané: –" }
        root.addView(ocrText)
        lastSub = TextView(this).apply { textSize = 15f; text = "Preklad: –"; setPadding(0, dp(4), 0, 0) }
        root.addView(lastSub)

        header("Oblasť titulkov (% obrazu z PS5)")
        slider(root, "Horný okraj", 0, 95, prefs.top) { prefs.top = it }
        slider(root, "Dolný okraj", 5, 100, prefs.bottom) { prefs.bottom = it }
        slider(root, "Ľavý okraj", 0, 90, prefs.left) { prefs.left = it }
        slider(root, "Pravý okraj", 10, 100, prefs.right) { prefs.right = it }

        header("Jazyk prekladu")
        radio(root, listOf("Čeština", "Slovenčina"), if (prefs.lang == "sk") 1 else 0) { i ->
            prefs.lang = if (i == 1) "sk" else "cs"
            Thread { Engine.translator.prepare() }.start()
            Engine.dubber.applyLanguage()
            Engine.translator.resetContext()
        }

        header("Dabing")
        radio(root, listOf("Vypnutý (len titulky)", "Z telefónu (slúchadlá)", "Z televízora"), prefs.dub) { i ->
            prefs.dub = i
            if (i != 1) Engine.dubber.stop()
            Engine.pushConfig()
        }
        note("Z televízora: český hlas ide z reproduktorov TV. Z telefónu: napríklad do Bluetooth slúchadiel.")
        slider(root, "Rýchlosť reči", 70, 200, prefs.rate, suffix = " %") { prefs.rate = it }

        header("Hlasy postáv (muž / žena)")
        note("Automaticky: rod sa určí podľa mena v titulku (napr. „JOEL: …“) a s kľúčom Gemini aj podľa obsahu repliky. Mužský hlas je nižší tón českého hlasu telefónu.")
        radio(root, listOf("Automaticky", "Vždy mužský hlas", "Vždy ženský hlas"), prefs.voiceMode) { i -> prefs.voiceMode = i }
        note("Zapamätané postavy – ťuknutím prepneš muž/žena:")
        speakerList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(speakerList)
        root.addView(Button(this).apply {
            text = "Zabudnúť všetky postavy"
            setOnClickListener { prefs.setSpeakers(emptyMap()); rebuildSpeakers() }
        })
        rebuildSpeakers()

        header("Titulky na TV")
        slider(root, "Veľkosť písma", 24, 90, prefs.fontSize, suffix = " px") {
            prefs.fontSize = it; Engine.pushConfig()
        }

        header("Lepší AI preklad (nepovinné)")
        note("Bez kľúča prekladá offline Google prekladač priamo v telefóne. S bezplatným kľúčom Google Gemini (aistudio.google.com → Get API key) je preklad prirodzenejší – pozná predchádzajúce repliky, mená a rod.")
        val game = EditText(this).apply {
            hint = "Názov hry (napr. The Last of Us)"; setText(prefs.gameName); setSingleLine()
        }
        root.addView(game)
        val key = EditText(this).apply {
            hint = "Gemini API kľúč"; setText(prefs.geminiKey); setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(key)
        val model = EditText(this).apply {
            hint = "Model (predvolený ${Prefs.DEFAULT_MODEL})"; setText(prefs.geminiModel); setSingleLine()
        }
        root.addView(model)
        root.addView(Button(this).apply {
            text = "Uložiť"
            setOnClickListener {
                prefs.gameName = game.text.toString()
                prefs.geminiKey = key.text.toString()
                prefs.geminiModel = model.text.toString()
                Engine.translator.resetContext()
                Toast.makeText(this@MainActivity, "Uložené", Toast.LENGTH_SHORT).show()
            }
        })

        return ScrollView(this).apply { addView(root) }
    }

    private fun slider(
        root: LinearLayout, label: String, min: Int, max: Int, value: Int,
        suffix: String = " %", onChange: (Int) -> Unit
    ) {
        val tv = TextView(this).apply { text = "$label: $value$suffix"; setPadding(0, dp(6), 0, 0) }
        root.addView(tv)
        root.addView(SeekBar(this).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + min
                    tv.text = "$label: $v$suffix"
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
    }

    private fun radio(root: LinearLayout, labels: List<String>, selected: Int, onChange: (Int) -> Unit) {
        val g = RadioGroup(this)
        labels.forEachIndexed { i, l ->
            g.addView(RadioButton(this).apply { id = 1000 + i; text = l })
        }
        g.check(1000 + selected)
        g.setOnCheckedChangeListener { _, id -> onChange(id - 1000) }
        root.addView(g)
    }

    private fun refresh() {
        val ip = localIpAddress()
        ipInfo.text = if (ip != null) {
            "📺 V aplikácii na TV zadaj adresu:\n$ip\nPripojené TV: $clients"
        } else {
            "Telefón nie je pripojený k Wi-Fi."
        }
        startBtn.text = if (CaptureService.running) "■ STOP" else "▶ ŠTART"
        if (::pairInfo.isInitialized) {
            pairInfo.text = if (prefs.paired) "✔ Spárované s ${prefs.ps5Name} (${prefs.ps5Host})"
            else "✖ Zatiaľ nespárované" + if (prefs.accountId.isNotEmpty()) " (PSN účet prepojený ✔)" else ""
        }
    }

    private fun toggle() {
        if (CaptureService.running) {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
        } else {
            if (!prefs.paired) {
                Toast.makeText(this, "Najprv spáruj telefón s PS5 (časť Spárovanie).", Toast.LENGTH_LONG).show()
                return
            }
            startForegroundService(Intent(this, CaptureService::class.java))
        }
        startBtn.postDelayed({ refresh() }, 600)
    }

    private fun buildPairing(root: LinearLayout, header: (String) -> TextView, note: (String) -> TextView) {
        header("Spárovanie s PS5 (iba raz)")
        pairInfo = TextView(this).apply { textSize = 15f }
        root.addView(pairInfo)

        note("1) Prihlás sa do PlayStation Network – aplikácia si zistí ID tvojho účtu (heslo zadávaš priamo na stránke Sony).")
        root.addView(Button(this).apply {
            text = "Prihlásiť sa do PSN"
            setOnClickListener { startActivity(Intent(this@MainActivity, PsnLoginActivity::class.java)) }
        })
        accountEdit = EditText(this).apply {
            hint = "PSN Account ID (vyplní sa samo)"; setText(prefs.accountId); setSingleLine()
        }
        root.addView(accountEdit)

        note("2) Adresa PS5 – stlač Nájsť (PS5 musí byť zapnuté).")
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        hostEdit = EditText(this).apply { hint = "IP adresa PS5"; setText(prefs.ps5Host); setSingleLine() }
        row.addView(hostEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Button(this).apply {
            text = "Nájsť"
            setOnClickListener { findPs5() }
        })
        root.addView(row)

        note("3) Na PS5: Nastavenia → Systém → Remote Play → Prepojiť zariadenie. Zadaj 8-miestny kód a stlač Spárovať.")
        val pin = EditText(this).apply {
            hint = "Kód z PS5 (8 číslic)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        root.addView(pin)
        root.addView(Button(this).apply {
            text = "Spárovať"
            setOnClickListener { pair(pin.text.toString()) }
        })

        note("Ak máš na PS5 nastavený prístupový kód pri prihlásení používateľa, zadaj ho sem:")
        val pass = EditText(this).apply {
            hint = "Prístupový kód PS5 (nepovinné)"; setText(prefs.ps5Passcode); setSingleLine()
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        pass.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { prefs.ps5Passcode = e?.toString() ?: "" }
        })
        root.addView(pass)

        note("Kvalita obrazu z PS5 (na čítanie titulkov):")
        radio(root, listOf("1080p (ostrejšie, odporúčané)", "720p (menej dát)"), if (prefs.resolution >= 1080) 0 else 1) { i ->
            prefs.resolution = if (i == 0) 1080 else 720
        }
    }

    private fun showLog() {
        val text = try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-v", "time",
                "ChiakiBridge:V", "CaptureService:V", "SubTranslator:V", "Dubber:V", "AndroidRuntime:E", "libc:F", "DEBUG:F", "*:S"))
            p.inputStream.bufferedReader().readText().ifBlank { "(záznam je prázdny)" }
        } catch (e: Exception) { "Záznam sa nepodarilo načítať: ${e.message}" }
        val tv = TextView(this).apply {
            this.text = text; textSize = 11f; setTextIsSelectable(true); setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Záznam udalostí")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Kopírovať") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("ps5preklad-log", text))
                Toast.makeText(this, "Skopírované – vlož ho do správy pre Claude", Toast.LENGTH_LONG).show()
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
                    onStatus("PS5 sa nenašlo. Je zapnuté a na rovnakej sieti? IP nájdeš na PS5 v Nastavenia → Sieť → Stav pripojenia.")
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
                    onStatus("Spárované ✔ Teraz stlač ŠTART.")
                } else {
                    onStatus(parts.getOrElse(1) { r })
                }
            }
        }.start()
    }

    // ---------- Engine.Ui ----------

    override fun onStatus(text: String) {
        status.text = text
        refresh()
    }

    override fun onSubtitle(orig: String, translated: String) {
        lastSub.text = "Preklad: $translated"
    }

    override fun onPreview(bmp: Bitmap, ocr: String) {
        preview.setImageBitmap(bmp)
        ocrText.text = "Prečítané: " + ocr.ifEmpty { "(nič)" }
    }

    override fun onSpeakersChanged() = rebuildSpeakers()

    private fun rebuildSpeakers() {
        speakerList.removeAllViews()
        val map = prefs.speakers()
        if (map.isEmpty()) {
            speakerList.addView(TextView(this).apply { text = "(zatiaľ žiadne)"; alpha = 0.6f })
            return
        }
        for ((name, g) in map) {
            speakerList.addView(Button(this).apply {
                text = (if (g == 'm') "♂ " else "♀ ") + name + (if (g == 'm') "  (muž)" else "  (žena)")
                isAllCaps = false
                setOnClickListener {
                    val m = prefs.speakers()
                    m[name] = if (m[name] == 'm') 'f' else 'm'
                    prefs.setSpeakers(m)
                    rebuildSpeakers()
                }
            })
        }
    }

    override fun onClients(count: Int) {
        clients = count
        refresh()
    }
}
