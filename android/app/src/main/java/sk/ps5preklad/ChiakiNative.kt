package sk.ps5preklad

import android.view.Surface

/** Rozhranie k natívnej knižnici (Chiaki – Remote Play protokol). */
object ChiakiNative {
    init {
        System.loadLibrary("ps5bridge")
    }

    interface Listener {
        fun onConnected()
        fun onQuit(reason: Int, message: String?)
        fun onLoginPinRequest(incorrect: Boolean)
    }

    /** Spárovanie s PS5. Vráti "OK|kľúč|morning|názov" alebo "ERR|správa". Blokuje (až 40 s). */
    @JvmStatic external fun regist(host: String, accountId: ByteArray, pin: Int): String

    /** Spustí Remote Play na pozadí; obraz sa dekóduje do [surface]. Vráti handle, 0 = chyba. */
    @JvmStatic external fun sessionStart(
        host: String, registKeyHex: String, morningHex: String,
        resolution: Int, surface: Surface, listener: Listener
    ): Long

    @JvmStatic external fun sessionStop(handle: Long)

    /** Reštart zaseknutého dekodéra (spojenie s PS5 ostáva) + požiadavka na nový celý snímok. */
    @JvmStatic external fun resetDecoder(handle: Long, surface: Surface)
    /** Požiada PS5 o kľúčový snímok (force = hneď; inak len po poškodenom obraze). */
    @JvmStatic external fun requestIdr(handle: Long, force: Boolean)

    @JvmStatic external fun setLoginPin(handle: Long, pin: String)
}
