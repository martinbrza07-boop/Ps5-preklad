package sk.ps5preklad

import android.content.Context

/** Nastavenia aplikácie uložené v telefóne. */
class Prefs(ctx: Context) {
    companion object {
        /** Rýchly a lacný model s vyšším bezplatným limitom. */
        const val DEFAULT_MODEL = "gemini-flash-lite-latest"
    }

    private val p = ctx.getSharedPreferences("nastavenia", Context.MODE_PRIVATE)

    private fun int(key: String, def: Int) = p.getInt(key, def)
    private fun setInt(key: String, v: Int) = p.edit().putInt(key, v).apply()
    private fun str(key: String, def: String) = p.getString(key, def) ?: def
    private fun setStr(key: String, v: String) = p.edit().putString(key, v).apply()

    /** Oblasť titulkov v percentách obrazovky (na ležato). */
    var top: Int
        get() = int("top", 74)
        set(v) = setInt("top", v)
    var bottom: Int
        get() = int("bottom", 96)
        set(v) = setInt("bottom", v)
    var left: Int
        get() = int("left", 10)
        set(v) = setInt("left", v)
    var right: Int
        get() = int("right", 90)
        set(v) = setInt("right", v)

    /** "cs" alebo "sk" */
    var lang: String
        get() = str("lang", "cs")
        set(v) = setStr("lang", v)

    /** 0 = bez dabingu, 1 = dabing v telefóne, 2 = dabing v TV */
    var dub: Int
        get() = int("dub", 2)
        set(v) = setInt("dub", v)

    /** Rýchlosť reči v percentách (100 = normálna). */
    var rate: Int
        get() = int("rate", 115)
        set(v) = setInt("rate", v)

    /** Mužský hlas: 0 = prehĺbený hlas telefónu, 1 = doplnkový hlas „Jirka“. */
    var maleVoice: Int
        get() = int("maleVoice", 0)
        set(v) = setInt("maleVoice", v)

    /** Hlasitosť dabingu v % (100 = pôvodná, až 500 = zosilnený). */
    var dubVolume: Int
        get() = int("dubVolume", 100)
        set(v) = setInt("dubVolume", v)

    /** Výška písma titulkov na TV v pixeloch (pri 1080p). */
    var fontSize: Int
        get() = int("fontSize", 46)
        set(v) = setInt("fontSize", v)

    /** Poloha titulkov na TV: vzdialenosť od spodného okraja v % výšky. */
    var subPos: Int
        get() = int("subPos", 7)
        set(v) = setInt("subPos", v)

    /** Voliteľný kľúč pre AI preklad (Google Gemini). Prázdny = offline preklad. */
    var geminiKey: String
        get() = str("geminiKey", "")
        set(v) = setStr("geminiKey", v.trim())
    var geminiModel: String
        get() = str("geminiModel", DEFAULT_MODEL).let { if (it == "gemini-2.5-flash") DEFAULT_MODEL else it }
        set(v) = setStr("geminiModel", v.trim())

    // ---- Spojenie s PS5 ----
    /** PSN Account ID (base64, 8 bajtov). */
    var accountId: String
        get() = str("accountId", "")
        set(v) = setStr("accountId", v.trim())
    var ps5Host: String
        get() = str("ps5Host", "")
        set(v) = setStr("ps5Host", v.trim())
    var ps5Name: String
        get() = str("ps5Name", "")
        set(v) = setStr("ps5Name", v)
    var registKey: String
        get() = str("registKey", "")
        set(v) = setStr("registKey", v)
    var morning: String
        get() = str("morning", "")
        set(v) = setStr("morning", v)
    /** Prístupový kód používateľa na PS5 (ak ho máš nastavený). */
    var ps5Passcode: String
        get() = str("ps5Passcode", "")
        set(v) = setStr("ps5Passcode", v.trim())
    /** Rozlíšenie prijímaného obrazu: 720 alebo 1080. */
    var resolution: Int
        get() = int("resolution", 1080)
        set(v) = setInt("resolution", v)

    val paired: Boolean get() = registKey.isNotEmpty() && morning.isNotEmpty() && ps5Host.isNotEmpty()

    // ---- Hlasy postáv ----
    /** 0 = automaticky, 1 = vždy muž, 2 = vždy žena */
    var voiceMode: Int
        get() = int("voiceMode", 0)
        set(v) = setInt("voiceMode", v)

    /** Zapamätané postavy: meno → 'm' alebo 'f'. */
    fun speakers(): MutableMap<String, Char> {
        val out = linkedMapOf<String, Char>()
        try {
            val o = org.json.JSONObject(str("speakers", "{}"))
            for (k in o.keys()) o.optString(k).firstOrNull()?.let { out[k] = it }
        } catch (_: Exception) {}
        return out
    }
    fun setSpeakers(m: Map<String, Char>) {
        val o = org.json.JSONObject()
        for ((k, v) in m) o.put(k, v.toString())
        setStr("speakers", o.toString())
    }

    /** Názov hry – pomáha AI prekladu s menami a kontextom. */
    var gameName: String
        get() = str("gameName", "")
        set(v) = setStr("gameName", v.trim())
}
