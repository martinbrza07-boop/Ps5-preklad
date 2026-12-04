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
 * Preklad titulkov v dvoch krokoch:
 *  - [offline]: Google ML Kit priamo v telefóne – okamžitý, bez internetu,
 *  - [ai]: Google Gemini (ak je zadaný kľúč) – prirodzenejší, pozná predchádzajúce
 *    repliky, mená a rod. Pri chybe alebo vyčerpanom limite sa na chvíľu vypne.
 */
class SubTranslator(private val prefs: Prefs) {
    private val TAG = "SubTranslator"
    private var mlkit: Translator? = null
    private var mlkitLang: String? = null
    private val history = ArrayDeque<Pair<String, String>>()
    private val offlineCache = lru()
    private val aiCache = lru()
    private var geminiPausedUntil = 0L

    private fun lru() = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 400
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
            offlineCache.clear(); aiCache.clear()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Model sa nestiahol", e)
            t.close()
            false
        }
    }

    val geminiActive: Boolean get() = prefs.geminiKey.isNotEmpty() && System.currentTimeMillis() >= geminiPausedUntil

    // ---------------- Vlastný slovník ----------------

    private fun normLine(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim().trimEnd('.', '!', '?', '…', ',')

    /** Celá veta, ktorú si používateľ opravil → jeho preklad. */
    @Synchronized
    fun override(text: String): String? {
        val n = normLine(text)
        for ((k, v) in prefs.glossary()) if (normLine(k) == n) return v
        return null
    }

    /** Slovník po zmene: zahodiť uložené preklady, aby sa použil nový. */
    @Synchronized
    fun glossaryChanged() { offlineCache.clear(); aiCache.clear() }

    private fun termRegex(term: String) = Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(term.trim()) + "(?![\\p{L}\\p{N}])")

    /** Okamžitý offline preklad. Volať mimo hlavného vlákna. */
    @Synchronized
    fun offline(text: String): String {
        override(text)?.let { return it }
        offlineCache[text]?.let { return it }
        // Výrazy zo slovníka nahradíme číslami, ktoré prekladač nechá tak, a po preklade vrátime môj preklad.
        var src = text
        val replacements = mutableListOf<String>()
        for ((term, mine) in prefs.glossary().entries.sortedByDescending { it.key.length }) {
            if (term.isBlank()) continue
            val re = termRegex(term)
            if (re.containsMatchIn(src)) {
                val token = (73901 + replacements.size).toString()
                replacements.add(mine)
                src = re.replace(src, token)
            }
        }
        val t = try {
            prepare()
            mlkit?.let { Tasks.await(it.translate(src), 4, TimeUnit.SECONDS) }
        } catch (e: Exception) {
            Log.e(TAG, "Offline preklad zlyhal", e); null
        }
        var out = t?.trim().takeUnless { it.isNullOrEmpty() } ?: src
        replacements.forEachIndexed { i, mine -> out = out.replace((73901 + i).toString(), mine) }
        offlineCache[text] = out
        return out
    }

    private fun key(text: String, speaker: String?) = (speaker ?: "") + "|" + prefs.lang + "|" + text

    @Synchronized
    fun cachedAi(text: String, speaker: String?): String? = aiCache[key(text, speaker)]

    /** Presnejší AI preklad (Gemini). Vráti null, ak nie je dostupný. Volať mimo hlavného vlákna. */
    fun ai(text: String, speaker: String?): String? {
        override(text)?.let { return it }
        if (!geminiActive) return null
        val k = key(text, speaker)
        synchronized(this) { aiCache[k]?.let { return it } }
        val result = try {
            gemini(text, speaker)
        } catch (e: Exception) {
            val msg = e.message ?: ""
            Log.w(TAG, "Gemini zlyhal: $msg")
            geminiPausedUntil = System.currentTimeMillis() + if (msg.contains("429")) 60_000 else 20_000
            if (msg.contains("429")) Engine.status("Bezplatný limit Gemini je na chvíľu vyčerpaný – prekladám offline.")
            null
        }?.takeIf { it.isNotBlank() } ?: return null
        synchronized(this) {
            aiCache[k] = result
            history.addLast((if (speaker != null) "$speaker: $text" else text) to result)
            while (history.size > 10) history.removeFirst()
        }
        return result
    }

    /** Preloží viac textov naraz (celá obrazovka) – AI vidí súvislosti. Null, ak AI nie je dostupná. */
    fun aiBatch(texts: List<String>): List<String>? {
        if (!geminiActive || texts.isEmpty()) return null
        val langName = if (prefs.lang == "sk") "Slovak" else "Czech"
        val prompt = buildString {
            append("These are text blocks read by OCR from one video game screen (for example a phone screen, letter, note or menu")
            if (prefs.gameName.isNotEmpty()) append(" in the game \"${prefs.gameName}\"")
            append("). Translate each block into natural $langName. They belong together – use the context. ")
            append("Fix obvious OCR errors. Keep names, numbers, times and usernames unchanged. ")
            append("Answer ONLY with JSON: {\"t\": [\"<translation 1>\", \"<translation 2>\", ...]} with exactly ${texts.size} items in the same order.\n\n")
            texts.forEachIndexed { i, t -> append("${i + 1}. $t\n") }
        }
        return try {
            val raw = geminiRaw(prompt, 2000)
            val arr = JSONObject(raw).getJSONArray("t")
            val out = (0 until arr.length()).map { arr.optString(it).trim() }
            if (out.size == texts.size) out else null
        } catch (e: Exception) {
            Log.w(TAG, "Gemini (obrazovka) zlyhal: ${e.message}")
            if ((e.message ?: "").contains("429")) geminiPausedUntil = System.currentTimeMillis() + 60_000
            null
        }
    }

    private fun gemini(text: String, speaker: String?): String {
        val langName = if (prefs.lang == "sk") "Slovak" else "Czech"
        val game = prefs.gameName
        val ctx = synchronized(this) {
            history.joinToString("\n") { "EN: ${it.first}\n${langName.take(2).uppercase()}: ${it.second}" }
        }
        val prompt = buildString {
            append("You translate English video game subtitles into natural $langName for on-screen subtitles.\n")
            if (game.isNotEmpty()) append("The game is \"$game\". Keep character, place and item names as in the game.\n")
            append("Rules: translate meaning, not word by word; keep it concise so it can be read quickly; ")
            append("fix obvious OCR errors; use correct grammatical gender of speaker and addressee from context; ")
            append("keep the tone (swearing, humor, formality).\n")
            append("Answer ONLY with JSON: {\"t\": \"<translation>\"}\n")
            val gl = prefs.glossary().filter { (k, _) -> termRegex(k).containsMatchIn(text) }
            if (gl.isNotEmpty()) {
                append("Always use these translations chosen by the user:\n")
                for ((k, v) in gl) append("- \"$k\" → \"$v\"\n")
            }
            if (ctx.isNotEmpty()) append("\nPrevious lines for context:\n$ctx\n")
            append("\nNew line")
            if (speaker != null) append(" (spoken by $speaker)")
            append(":\n$text")
        }
        val raw = geminiRaw(prompt, 400)
        return try {
            JSONObject(raw).optString("t")
        } catch (_: Exception) {
            raw
        }.trim().trim('"', '„', '“').trim()
    }

    /** Pošle požiadavku do Gemini a vráti text odpovede (bez prípadného ```json obalu). */
    private fun geminiRaw(prompt: String, maxTokens: Int): String {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("temperature", 0.2)
                .put("maxOutputTokens", maxTokens)
                .put("responseMimeType", "application/json"))
        val model = prefs.geminiModel.ifEmpty { Prefs.DEFAULT_MODEL }
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val con = url.openConnection() as HttpURLConnection
        con.connectTimeout = 3000
        con.readTimeout = if (maxTokens > 500) 15000 else 6000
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
        return sb.toString().trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    }

    @Synchronized
    fun resetContext() { history.clear() }
}
