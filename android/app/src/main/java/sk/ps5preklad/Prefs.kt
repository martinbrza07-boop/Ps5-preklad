package sk.ps5preklad

import android.content.Context

/** Nastavenia aplikácie uložené v telefóne. */
class Prefs(ctx: Context) {
    companion object {
        /** Rýchly a lacný model s vyšším bezplatným limitom. */
        const val DEFAULT_MODEL = "gemini-flash-lite-latest"
        const val PRECISE_MODEL = "gemini-flash-latest"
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

    /** Výška písma titulkov na TV v pixeloch (pri 1080p). */
    var fontSize: Int
        get() = int("fontSize", 46)
        set(v) = setInt("fontSize", v)

    /** Čítať len text v strede obrazovky (titulky bývajú vycentrované). */
    var centerOnly: Boolean
        get() = int("centerOnly", 1) == 1
        set(v) = setInt("centerOnly", if (v) 1 else 0)

    /** Čítať len text so svetlým písmom (biele/žlté titulky). */
    var brightOnly: Boolean
        get() = int("brightOnly", 1) == 1
        set(v) = setInt("brightOnly", if (v) 1 else 0)

    /** Tmavosť pozadia titulkov na TV v % (0 = bez pozadia). */
    var subBg: Int
        get() = int("subBg", 72)
        set(v) = setInt("subBg", v)

    /** Automaticky preložiť obrazovku, keď sa v strede objaví veľa textu (telefón, list…). */
    var autoScreen: Boolean
        get() = int("autoScreen", 0) == 1
        set(v) = setInt("autoScreen", if (v) 1 else 0)

    /** Udržiavať LG TV bez šetriča (cez sieťové ovládanie LG). */
    var tvKeepAwake: Boolean
        get() = int("tvKeepAwake", 1) == 1
        set(v) = setInt("tvKeepAwake", if (v) 1 else 0)

    /** Kľúč od TV po spárovaní sieťového ovládania. */
    var tvClientKey: String
        get() = str("tvClientKey", "")
        set(v) = setStr("tvClientKey", v)

    /** Záložný prekladač DeepL (keď sa minie limit Gemini). */
    var deeplKey: String
        get() = str("deeplKey", "")
        set(v) = setStr("deeplKey", v.trim())

    /** Zobraziť pod prekladom aj anglický originál. */
    var showOrig: Boolean
        get() = int("showOrig", 0) == 1
        set(v) = setInt("showOrig", if (v) 1 else 0)

    /** Šírka oblasti titulkov na TV v % šírky obrazovky. */
    var subWidth: Int
        get() = int("subWidth", 90)
        set(v) = setInt("subWidth", v)

    /** Čas na prečítanie titulku v % (100 = ~15 znakov za sekundu). */
    var readPct: Int
        get() = int("readPct", 120)
        set(v) = setInt("readPct", v)

    /** Najkratší čas zobrazenia titulku v sekundách. */
    var minShow: Int
        get() = int("minShow", 3)
        set(v) = setInt("minShow", v)

    /** Predchádzajúci titulok ostane nad novým, kým sa nedočíta. */
    var stack: Boolean
        get() = int("stack", 1) == 1
        set(v) = setInt("stack", if (v) 1 else 0)

    /** Poloha titulkov na TV: vzdialenosť od spodného okraja v % výšky. */
    var subPos: Int
        get() = int("subPos", 7)
        set(v) = setInt("subPos", v)

    /** Voliteľný kľúč pre AI preklad (Google Gemini). Prázdny = offline preklad. */
    var geminiKey: String
        get() = str("geminiKey", "")
        set(v) = setStr("geminiKey", v.trim())
    var geminiModel: String
        get() = str("geminiModel", DEFAULT_MODEL).let { if (it == "gemini-2.5-flash" || it == PRECISE_MODEL) DEFAULT_MODEL else it }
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

    /** S kľúčom Gemini: 1 = počkať na AI preklad (bez preskakovania), 0 = hneď offline a potom vylepšiť. */
    var aiMode: Int
        get() = int("aiMode", 1)
        set(v) = setInt("aiMode", v)

    /** Názov hry – pomáha AI prekladu s menami a kontextom. */
    var gameName: String
        get() = str("gameName", "")
        set(v) = setStr("gameName", v.trim())
}
