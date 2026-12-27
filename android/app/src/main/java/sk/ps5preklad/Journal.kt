package sk.ps5preklad

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Trvalý denník výpadkov spojenia s PS5 (prežije reštart aplikácie) – na hľadanie príčiny odpájania. */
object Journal {
    private const val MAX = 40
    private fun file(ctx: Context) = File(ctx.filesDir, "vypadky.txt")

    @Synchronized
    fun add(ctx: Context, what: String) {
        val time = SimpleDateFormat("dd.MM. HH:mm:ss", Locale.US).format(Date())
        val wifi = try {
            @Suppress("DEPRECATION")
            val info = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo
            @Suppress("DEPRECATION")
            "Wi‑Fi ${info.rssi} dBm, ${info.linkSpeed} Mb/s, ${if (info.frequency > 4900) "5 GHz" else "2,4 GHz"}"
        } catch (_: Exception) { "Wi‑Fi ?" }
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
        val extra = buildList {
            if (!pm.isInteractive) add("displej vypnutý")
            if (pm.isPowerSaveMode) add("úspora batérie ZAPNUTÁ")
            if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) add("aplikácia je obmedzovaná batériou")
        }.joinToString(", ")
        val line = "$time  $what  [$wifi${if (extra.isNotEmpty()) ", $extra" else ""}]"
        val f = file(ctx)
        val lines = (if (f.exists()) f.readLines() else emptyList()) + line
        f.writeText(lines.takeLast(MAX).joinToString("\n") + "\n")
    }

    /** Pri výpadku uloží posledné správy zo spojenia (inak by sa v zázname časom stratili). */
    @Synchronized
    fun snapshot(ctx: Context) {
        try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "120", "-v", "time", "ChiakiBridge:V", "CaptureService:W", "*:S"))
            val text = p.inputStream.bufferedReader().readText()
            File(ctx.filesDir, "posledny_vypadok.txt").writeText(text)
        } catch (_: Exception) {}
    }

    fun lastSnapshot(ctx: Context): String {
        val f = File(ctx.filesDir, "posledny_vypadok.txt")
        return if (f.exists()) f.readText().trim() else "(nič)"
    }

    fun read(ctx: Context): String {
        val f = file(ctx)
        return if (f.exists()) f.readText().trim().ifEmpty { "(zatiaľ žiadne výpadky)" } else "(zatiaľ žiadne výpadky)"
    }
}
