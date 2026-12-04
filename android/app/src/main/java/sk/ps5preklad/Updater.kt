package sk.ps5preklad

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Automatické aktualizácie z GitHubu (verejný repozitár, stránka Releases).
 * Aplikácia zistí, či je k dispozícii novšia verzia, a na jedno ťuknutie ju stiahne
 * a otvorí systémovú inštaláciu (Android vyžaduje potvrdenie používateľom).
 */
object Updater {
    private const val TAG = "Updater"
    private const val BASE = "https://github.com/martinbrza07-boop/Ps5-preklad/releases/download/latest/"
    private const val ACTION = "sk.ps5preklad.INSTALL_STATUS"

    data class Info(val versionCode: Int, val versionName: String, val notes: String)

    @Volatile var available: Info? = null
        private set
    @Volatile private var lastCheck = 0L

    fun currentCode(ctx: Context): Int = try {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
    } catch (_: Exception) { 0 }

    /** Skontroluje novú verziu (najviac raz za 10 min, ak [force] nie je true). Volať mimo hlavného vlákna. */
    fun check(ctx: Context, force: Boolean = false): Info? {
        if (!force && System.currentTimeMillis() - lastCheck < 10 * 60_000) return available
        lastCheck = System.currentTimeMillis()
        return try {
            val con = URL(BASE + "version.json").openConnection() as HttpURLConnection
            con.connectTimeout = 5000; con.readTimeout = 8000
            con.instanceFollowRedirects = true
            if (con.responseCode != 200) return null
            val o = JSONObject(con.inputStream.bufferedReader().readText())
            val info = Info(o.getInt("versionCode"), o.optString("versionName"), o.optString("notes"))
            available = if (info.versionCode > currentCode(ctx)) info else null
            available
        } catch (e: Exception) {
            Log.w(TAG, "Kontrola aktualizácie zlyhala: ${e.message}")
            null
        }
    }

    /** Stiahne a nainštaluje novú verziu. [progress] sa volá na hlavnom vlákne. */
    fun install(activity: Activity, progress: (String) -> Unit) {
        val pm = activity.packageManager
        if (!pm.canRequestPackageInstalls()) {
            Toast.makeText(activity, "Povoľ aplikácii PS5 Preklad inštaláciu aplikácií a potom ťukni na Aktualizovať znova.", Toast.LENGTH_LONG).show()
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            return
        }
        progress("Sťahujem aktualizáciu…")
        Thread {
            try {
                val con = URL(BASE + "ps5-preklad-telefon.apk").openConnection() as HttpURLConnection
                con.connectTimeout = 10000; con.readTimeout = 30000
                con.instanceFollowRedirects = true
                if (con.responseCode != 200) throw RuntimeException("HTTP ${con.responseCode}")
                val total = con.contentLengthLong
                val installer = pm.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (total > 0) params.setSize(total)
                val sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    session.openWrite("ps5preklad.apk", 0, if (total > 0) total else -1).use { out ->
                        con.inputStream.use { inp ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val pct = (done * 100 / total).toInt()
                                    if (pct != lastPct && pct % 5 == 0) {
                                        lastPct = pct
                                        activity.runOnUiThread { progress("Sťahujem aktualizáciu… $pct %") }
                                    }
                                }
                            }
                            session.fsync(out)
                        }
                    }
                    registerReceiver(activity)
                    val intent = Intent(ACTION).setPackage(activity.packageName)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pi = PendingIntent.getBroadcast(activity, sessionId, intent, flags)
                    session.commit(pi.intentSender)
                }
                activity.runOnUiThread { progress("Potvrď inštaláciu…") }
            } catch (e: Exception) {
                Log.e(TAG, "Aktualizácia zlyhala", e)
                activity.runOnUiThread { progress("Aktualizácia zlyhala: ${e.message}") }
            }
        }.start()
    }

    private var receiverRegistered = false

    private fun registerReceiver(ctx: Context) {
        if (receiverRegistered) return
        receiverRegistered = true
        val app = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val confirm: Intent? = if (Build.VERSION.SDK_INT >= 33)
                            i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                        else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_INTENT)
                        confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (confirm != null) c.startActivity(confirm)
                    }
                    PackageInstaller.STATUS_SUCCESS -> Log.i(TAG, "Aktualizácia nainštalovaná")
                    else -> {
                        val msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                        Log.w(TAG, "Inštalácia neprebehla: $msg")
                        Toast.makeText(c, "Inštalácia neprebehla${if (msg != null) ": $msg" else ""}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        val filter = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        else app.registerReceiver(r, filter)
    }
}
