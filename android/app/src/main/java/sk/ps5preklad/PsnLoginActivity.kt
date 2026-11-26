package sk.ps5preklad

import android.app.Activity
import android.os.Bundle
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Prihlásenie do PlayStation Network iba kvôli zisteniu „Account ID“,
 * ktoré PS5 vyžaduje pri spárovaní. Heslo zadávaš priamo na stránke Sony;
 * aplikácia si ho nevidí ani neukladá. Uloží sa len číselné ID účtu.
 */
class PsnLoginActivity : Activity() {
    companion object {
        // Rovnaké údaje používa oficiálny Remote Play klient pre Windows (a projekt Chiaki).
        private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
        private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
        private const val REDIRECT = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
        private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
        private val LOGIN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize" +
            "?service_entity=urn:service-entity:psn&response_type=code&client_id=$CLIENT_ID" +
            "&redirect_uri=$REDIRECT&scope=psn:clientapp&request_locale=en_US&ui=pr&service_logo=ps" +
            "&layout_type=popup&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal&"
    }

    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.init(this)
        CookieManager.getInstance().removeAllCookies(null)
        val web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                check(request.url.toString())

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                check(url)
            }
        }
        setContentView(web)
        web.loadUrl(LOGIN_URL)
    }

    private fun check(url: String): Boolean {
        if (!url.startsWith(REDIRECT)) return false
        if (handled) return true
        handled = true
        val code = android.net.Uri.parse(url).getQueryParameter("code")
        if (code.isNullOrEmpty()) {
            done(null, "Prihlásenie nevrátilo kód. Skús znova.")
            return true
        }
        Thread {
            try {
                done(fetchAccountId(code), null)
            } catch (e: Exception) {
                done(null, "Nepodarilo sa zistiť Account ID: ${e.message}")
            }
        }.start()
        return true
    }

    private fun basicAuth() = "Basic " + Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)

    private fun fetchAccountId(code: String): String {
        val body = "grant_type=authorization_code&code=" + URLEncoder.encode(code, "UTF-8") +
            "&redirect_uri=" + URLEncoder.encode(REDIRECT, "UTF-8")
        val c1 = URL(TOKEN_URL).openConnection() as HttpURLConnection
        c1.requestMethod = "POST"
        c1.doOutput = true
        c1.setRequestProperty("Authorization", basicAuth())
        c1.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        c1.outputStream.use { it.write(body.toByteArray()) }
        if (c1.responseCode != 200) throw RuntimeException("token HTTP ${c1.responseCode}")
        val token = JSONObject(c1.inputStream.bufferedReader().readText()).getString("access_token")

        val c2 = URL("$TOKEN_URL/" + URLEncoder.encode(token, "UTF-8")).openConnection() as HttpURLConnection
        c2.setRequestProperty("Authorization", basicAuth())
        if (c2.responseCode != 200) throw RuntimeException("account HTTP ${c2.responseCode}")
        val userId = JSONObject(c2.inputStream.bufferedReader().readText()).getString("user_id").toBigInteger().toLong()
        val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(userId).array()
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun done(accountId: String?, error: String?) {
        runOnUiThread {
            if (accountId != null) {
                Engine.prefs.accountId = accountId
                Toast.makeText(this, "PSN účet prepojený ✔", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, error ?: "Chyba", Toast.LENGTH_LONG).show()
            }
            finish()
        }
    }
}
