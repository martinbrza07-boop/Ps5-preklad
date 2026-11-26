package sk.ps5preklad

import android.content.Context

/** Nastavenia aplikácie uložené v telefóne. */
class Prefs(ctx: Context) {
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

    /** Výška písma titulkov na TV v pixeloch (pri 1080p). */
    var fontSize: Int
        get() = int("fontSize", 46)
        set(v) = setInt("fontSize", v)

    /** Voliteľný kľúč pre AI preklad (Google Gemini). Prázdny = offline preklad. */
    var geminiKey: String
        get() = str("geminiKey", "")
        set(v) = setStr("geminiKey", v.trim())
    var geminiModel: String
        get() = str("geminiModel", "gemini-2.5-flash")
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

    /** Názov hry – pomáha AI prekladu s menami a kontextom. */
    var gameName: String
        get() = str("gameName", "")
        set(v) = setStr("gameName", v.trim())
}
