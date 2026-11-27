package sk.ps5preklad

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Český/slovenský dabing cez hlasový syntetizátor telefónu.
 *  - režim „telefón“: hovorí priamo z telefónu (napr. do Bluetooth slúchadiel)
 *    a počas reči automaticky stíši zvuk hry z Remote Play,
 *  - režim „TV“: vytvorí WAV súbor, ktorý si stiahne a prehrá televízor.
 */
class Dubber(private val ctx: Context, private val prefs: Prefs, private val audioDir: File) {
    private val TAG = "Dubber"
    private var tts: TextToSpeech? = null
    @Volatile var ready = false
        private set
    @Volatile var status = "Hlas sa pripravuje…"
        private set
    private var currentLang: String? = null
    private val pending = AtomicInteger(0)
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { }
        .build()

    /** Zmena stavu hlasu (na zobrazenie v aplikácii). */
    var onStatus: ((String) -> Unit)? = null

    /** Zavolá sa, keď je WAV pre TV hotový: (id, názov súboru). */
    var onTvAudioReady: ((Long, String) -> Unit)? = null

    fun init() {
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) {
                applyLanguage()
            } else {
                status = "Hlasový syntetizátor sa nepodarilo spustiť"
                onStatus?.invoke(status)
            }
        }.also { t ->
            t.setAudioAttributes(attrs)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {
                    if (id?.startsWith("ph-") == true) am.requestAudioFocus(focus)
                }
                override fun onDone(id: String?) {
                    if (id == null) return
                    if (id.startsWith("ph-")) {
                        if (pending.decrementAndGet() <= 0) { pending.set(0); am.abandonAudioFocusRequest(focus) }
                    } else if (id.startsWith("tv-")) {
                        val num = id.removePrefix("tv-").toLongOrNull() ?: return
                        onTvAudioReady?.invoke(num, "$num.wav")
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { onDone(id) }
                override fun onError(id: String?, errorCode: Int) { onDone(id) }
                override fun onStop(id: String?, interrupted: Boolean) {
                    if (id?.startsWith("ph-") == true) { pending.set(0); am.abandonAudioFocusRequest(focus) }
                }
            })
        }
    }

    fun applyLanguage() {
        val t = tts ?: return
        val lang = prefs.lang
        if (currentLang == lang && ready) return
        val locale = if (lang == "sk") Locale("sk", "SK") else Locale("cs", "CZ")
        val r = t.setLanguage(locale)
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            ready = false
            status = "V telefóne chýba ${if (lang == "sk") "slovenský" else "český"} hlas – " +
                "nainštaluj „Speech Services by Google“ a v nastaveniach prevodu textu na reč stiahni jazyk."
        } else {
            // Vyber najkvalitnejší dostupný hlas pre jazyk (sieťové/neurónové hlasy majú vyššiu kvalitu).
            try {
                val best = t.voices
                    ?.filter { it.locale.language == locale.language && !it.features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
                    ?.maxByOrNull { it.quality }
                if (best != null) t.voice = best
            } catch (_: Exception) {}
            ready = true
            currentLang = lang
            status = "Hlas pripravený ✔"
        }
        onStatus?.invoke(status)
    }

    /** Dlhšie repliky sa čítajú o niečo rýchlejšie, aby dabing nezaostával. */
    private fun rate(text: String): Float {
        val boost = ((text.length - 60).coerceAtLeast(0) / 250f).coerceAtMost(0.25f)
        return prefs.rate / 100f * (1f + boost)
    }

    /** Mužský hlas = nižší tón, ženský = mierne vyšší. */
    private fun pitch(gender: Char?) = if (gender == 'm') 0.68f else 1.05f

    /** Prečíta text v telefóne. Ak sa hromadia repliky, staršie preskočí, aby dabing nezaostával. */
    fun speakOnPhone(id: Long, text: String, gender: Char? = null) {
        val t = tts ?: return
        if (!ready) return
        t.setSpeechRate(rate(text))
        t.setPitch(pitch(gender))
        val queued = pending.incrementAndGet()
        val mode = if (queued > 2) { pending.set(1); TextToSpeech.QUEUE_FLUSH } else TextToSpeech.QUEUE_ADD
        t.speak(text, mode, Bundle(), "ph-$id")
    }

    /** Vytvorí WAV súbor pre televízor. */
    fun synthForTv(id: Long, text: String, gender: Char? = null) {
        val t = tts ?: return
        if (!ready) return
        t.setSpeechRate(rate(text))
        t.setPitch(pitch(gender))
        cleanup()
        val f = File(audioDir, "$id.wav")
        t.synthesizeToFile(text, Bundle(), f, "tv-$id")
    }

    private fun cleanup() {
        val files = audioDir.listFiles() ?: return
        if (files.size <= 30) return
        files.sortedBy { it.lastModified() }.take(files.size - 30).forEach { it.delete() }
    }

    fun stop() {
        tts?.stop()
        pending.set(0)
        am.abandonAudioFocusRequest(focus)
    }
}
