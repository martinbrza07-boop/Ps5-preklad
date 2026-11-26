package sk.ps5preklad

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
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
    private val REQ_CAPTURE = 10
    private lateinit var status: TextView
    private lateinit var ipInfo: TextView
    private lateinit var startBtn: Button
    private lateinit var preview: ImageView
    private lateinit var ocrText: TextView
    private lateinit var lastSub: TextView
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

        header("Náhľad oblasti titulkov")
        note("Spusti preklad, prepni sa do Remote Play a nechaj bežať titulky. Potom sa sem vráť – uvidíš, čo aplikácia číta.")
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

        header("Oblasť titulkov (% obrazovky na ležato)")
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
        note("Pri dabingu z televízora stíš v telefóne hlasitosť médií (zvuk Remote Play). Pri dabingu z telefónu stíš televízor – zvuk hry aj dabing pôjdu z telefónu a hra sa počas reči sama stíši.")
        slider(root, "Rýchlosť reči", 70, 200, prefs.rate, suffix = " %") { prefs.rate = it }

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
            hint = "Model (predvolený gemini-2.5-flash)"; setText(prefs.geminiModel); setSingleLine()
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
    }

    private fun toggle() {
        if (CaptureService.running) {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
            startBtn.postDelayed({ refresh() }, 400)
        } else {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            onStatus("Bez povolenia snímania obrazovky to nepôjde.")
            return
        }
        val i = Intent(this, CaptureService::class.java)
            .putExtra(CaptureService.EXTRA_CODE, resultCode)
            .putExtra(CaptureService.EXTRA_DATA, data)
        startForegroundService(i)
        startBtn.postDelayed({ refresh() }, 600)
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

    override fun onClients(count: Int) {
        clients = count
        refresh()
    }
}
