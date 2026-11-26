package sk.ps5preklad

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Preklad titulkov.
 *  - Bez kľúča: offline preklad Google ML Kit priamo v telefóne (zadarmo, rýchly).
 *  - S kľúčom Gemini: AI preklad, ktorý pozná predchádzajúce repliky a názov hry
 *    (prirodzenejšia čeština, správny rod, mená). Pri chybe sa použije offline preklad.
 */
class SubTranslator(private val prefs: Prefs) {
    private val TAG = "SubTranslator"
    private var mlkit: Translator? = null
    private var mlkitLang: String? = null
    private val history = ArrayDeque<Pair<String, String>>()
    private val cache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 300
    }

    /** Pripraví offline model (prvýkrát ho stiahne, cca 30 MB). Volať mimo hlavného vlákna. */
    @Synchronized
    fun prepare(): Boolean {
        val lang = prefs.lang
        if (mlkit != null && mlkitLang == lang) return true
        mlkit?.close()
        val target = if (lang == "sk") TranslateLanguage.SLOVAK else TranslateLanguage.CZECH
        val t = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH)
                .setTargetLanguage(target)
                .build()
        )
        return try {
            Tasks.await(t.downloadModelIfNeeded(DownloadConditions.Builder().build()), 5, TimeUnit.MINUTES)
            mlkit = t; mlkitLang = lang
            cache.clear()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Model sa nestiahol", e)
            t.close()
            false
        }
    }

    /** Preloží jednu repliku. Volať mimo hlavného vlákna. */
    @Synchronized
    fun translate(text: String): String {
        cache[text]?.let { return it }
        var result: String? = null
        if (prefs.geminiKey.isNotEmpty()) {
            result = try { gemini(text) } catch (e: Exception) {
                Log.w(TAG, "Gemini zlyhal, používam offline preklad: ${e.message}"); null
            }
        }
        if (result.isNullOrBlank()) {
            result = try {
                prepare()
                mlkit?.let { Tasks.await(it.translate(text), 4, TimeUnit.SECONDS) }
            } catch (e: Exception) {
                Log.e(TAG, "Offline preklad zlyhal", e); null
            }
        }
        val out = result?.trim().takeUnless { it.isNullOrEmpty() } ?: text
        cache[text] = out
        history.addLast(text to out)
        while (history.size > 8) history.removeFirst()
        return out
    }

    private fun gemini(text: String): String? {
        val langName = if (prefs.lang == "sk") "Slovak" else "Czech"
        val game = prefs.gameName
        val ctx = history.joinToString("\n") { "EN: ${it.first}\n${langName.take(2).uppercase()}: ${it.second}" }
        val prompt = buildString {
            append("You translate English video game subtitles into natural spoken $langName for on-screen subtitles and voice dubbing.\n")
            if (game.isNotEmpty()) append("The game is \"$game\". Keep character and place names as in the game.\n")
            append("Rules: translate meaning, not word by word; keep it short; keep a speaker label like \"NAME:\" if present; ")
            append("fix obvious OCR errors; use correct grammatical gender from context; output ONLY the translation of the new line, nothing else.\n")
            if (ctx.isNotEmpty()) append("\nPrevious lines for context:\n$ctx\n")
            append("\nNew line to translate:\n$text")
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 300)
                .put("thinkingConfig", JSONObject().put("thinkingBudget", 0)))
        val model = prefs.geminiModel.ifEmpty { "gemini-2.5-flash" }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val con = url.openConnection() as HttpURLConnection
        con.connectTimeout = 3000
        con.readTimeout = 5000
        con.requestMethod = "POST"
        con.doOutput = true
        con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        con.setRequestProperty("x-goog-api-key", prefs.geminiKey)
        con.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (con.responseCode != 200) {
            val err = con.errorStream?.bufferedReader()?.readText()
            throw RuntimeException("HTTP ${con.responseCode}: ${err?.take(200)}")
        }
        val resp = JSONObject(con.inputStream.bufferedReader(Charsets.UTF_8).readText())
        val parts = resp.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) sb.append(parts.getJSONObject(i).optString("text"))
        return sb.toString().trim().trim('"', '„', '“').trim()
    }

    fun resetContext() { history.clear() }
}
