package sk.ps5preklad

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Režim hrania: displej ostane zapnutý, ale úplne čierny a na minimálnom jase.
 * Zapnutý displej bráni úspornému režimu Wi‑Fi, ktorý pri zhasnutom telefóne
 * spôsobuje výpadky obrazu z PS5. Ťuknutím sa režim ukončí.
 */
class GameModeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var hint: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.attributes = window.attributes.apply { screenBrightness = 0.01f }
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)

        hint = TextView(this).apply {
            text = "🎮  Režim hrania\nPreklad beží, Wi‑Fi je v plnom výkone.\nTlačidlo hlasitosti = preložiť obrazovku na TV.\nŤukni dvakrát pre ukončenie."
            setTextColor(0xFF3A4458.toInt())
            textSize = 15f
            gravity = Gravity.CENTER
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(hint, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        var lastTap = 0L
        root.setOnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastTap < 600) finish()
            lastTap = now
            showHint()
        }
        setContentView(root)
        showHint()
    }

    /** Text sa na chvíľu ukáže a potom zmizne (aby displej svietil čo najmenej). */
    private fun showHint() {
        hint.alpha = 1f
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ hint.animate().alpha(0f).setDuration(800).start() }, 4000)
    }

    private var lastKey = 0L

    /** Tlačidlá hlasitosti alebo Bluetooth spúšť (selfie tlačidlo) → preklad obrazovky na TV. */
    private fun isTrigger(code: Int) = code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN ||
        code == KeyEvent.KEYCODE_CAMERA || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER ||
        code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == KeyEvent.KEYCODE_HEADSETHOOK || code == KeyEvent.KEYCODE_FOCUS

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!isTrigger(keyCode)) return super.onKeyDown(keyCode, event)
        val now = System.currentTimeMillis()
        if (event.repeatCount == 0 && now - lastKey > 600) {
            lastKey = now
            val closing = Engine.overlayShown
            Engine.toggleScan()
            hint.text = if (closing) "✖  Preklad obrazovky zavretý" else "🔍  Prekladám obrazovku na TV…"
            showHint()
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (isTrigger(keyCode)) true else super.onKeyUp(keyCode, event)

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
