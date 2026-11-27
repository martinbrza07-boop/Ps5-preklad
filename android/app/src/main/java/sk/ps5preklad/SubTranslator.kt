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
 *    a navyše odhadne, či hovorí muž alebo žena. Pri chybe alebo prekročení
 *    bezplatného limitu sa na chvíľu použije offline preklad.
 */
class SubTranslator(private val prefs: Prefs) {
    /** gender: 'm' = muž, 'f' = žena, null = nevie sa. */
    data class Result(val text: String, val gender: Char?)

    private val TAG = "SubTranslator"
    private var mlkit: Translator? = null
    private var mlkitLang: String? = null
    private val history = ArrayDeque<Pair<String, String>>()
    private val cache = object : LinkedHashMap<String, Result>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Result>?) = size > 300
    }
    /** Po chybe/limite Gemini sa do tohto času používa offline preklad. */
    private var geminiPausedUntil = 0L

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

    val geminiActive: Boolean get() = prefs.geminiKey.isNotEmpty() && System.currentTimeMillis() >= geminiPausedUntil

    /** Preloží jednu repliku (bez mena hovoriaceho). Volať mimo hlavného vlákna. */
    @Synchronized
    fun translate(text: String, speaker: String? = null): Result {
        val key = (speaker ?: "") + "|" + text
        cache[key]?.let { return it }
        var result: Result? = null
        if (geminiActive) {
            result = try { gemini(text, speaker) } catch (e: Exception) {
                val msg = e.message ?: ""
                Log.w(TAG, "Gemini zlyhal, používam offline preklad: $msg")
                // Pri limite (429) alebo chybe kľúča počkáme, aby sme nespomaľovali každú repliku.
                geminiPausedUntil = System.currentTimeMillis() + if (msg.contains("429")) 60_000 else 20_000
                if (msg.contains("429")) Engine.status("Bezplatný limit Gemini je na chvíľu vyčerpaný – prekladám offline.")
                null
            }
        }
        if (result == null || result.text.isBlank()) {
            val t = try {
                prepare()
                mlkit?.let { Tasks.await(it.translate(text), 4, TimeUnit.SECONDS) }
            } catch (e: Exception) {
                Log.e(TAG, "Offline preklad zlyhal", e); null
            }
            result = Result(t?.trim().takeUnless { it.isNullOrEmpty() } ?: text, null)
        }
        cache[key] = result
        history.addLast((if (speaker != null) "$speaker: $text" else text) to result.text)
        while (history.size > 8) history.removeFirst()
        return result
    }

    private fun gemini(text: String, speaker: String?): Result {
        val langName = if (prefs.lang == "sk") "Slovak" else "Czech"
        val game = prefs.gameName
        val ctx = history.joinToString("\n") { "EN: ${it.first}\n${langName.take(2).uppercase()}: ${it.second}" }
        val prompt = buildString {
            append("You translate English video game subtitles into natural spoken $langName for on-screen subtitles and voice dubbing.\n")
            if (game.isNotEmpty()) append("The game is \"$game\". Keep character and place names as in the game.\n")
            append("Rules: translate meaning, not word by word; keep it short; fix obvious OCR errors; ")
            append("use correct grammatical gender of the speaker and addressee.\n")
            append("Also decide the gender of the person SPEAKING this line from the speaker name, the game and the context: ")
            append("\"m\" for male, \"f\" for female, \"u\" if unknown.\n")
            append("Answer ONLY with JSON: {\"t\": \"<translation>\", \"g\": \"m|f|u\"}\n")
            if (ctx.isNotEmpty()) append("\nPrevious lines for context:\n$ctx\n")
            append("\nNew line")
            if (speaker != null) append(" (spoken by $speaker)")
            append(":\n$text")
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("temperature", 0.2)
                .put("maxOutputTokens", 400)
                .put("responseMimeType", "application/json"))
        val model = prefs.geminiModel.ifEmpty { Prefs.DEFAULT_MODEL }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val con = url.openConnection() as HttpURLConnection
        con.connectTimeout = 3000
        con.readTimeout = 6000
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
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (!p.optBoolean("thought", false)) sb.append(p.optString("text"))
        }
        val raw = sb.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val json = JSONObject(raw)
        val t = json.optString("t").trim().trim('"', '„', '“').trim()
        val g = json.optString("g").lowercase().firstOrNull()
        return Result(t, if (g == 'm' || g == 'f') g else null)
    }

    fun resetContext() { history.clear() }
}
