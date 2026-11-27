package sk.ps5preklad

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Český/slovenský dabing cez hlasový syntetizátor telefónu.
 * Každá replika sa najprv vytvorí ako WAV súbor:
 *  - režim „TV“: súbor si stiahne a prehrá televízor,
 *  - režim „telefón“: prehrá ho telefón (napr. do Bluetooth slúchadiel).
 * Mužský hlas: replika sa vytvorí rýchlejšie a prehrá pomalšie (zmenou vzorkovacej
 * frekvencie vo WAV hlavičke) – hlas je tak hlbší, ale tempo ostane normálne.
 * Funguje to s každým hlasom, aj keď telefón má len ženský.
 */
class Dubber(private val ctx: Context, private val prefs: Prefs, private val audioDir: File) {
    companion object {
        private const val TAG = "Dubber"
        /** O koľko sa mužský hlas spomalí (= prehĺbi). 0.80 ≈ o 4 poltóny nižšie. */
        private const val MALE_FACTOR = 0.80f
        /** Bezplatný offline český mužský hlas (Piper „Jirka“ cez sherpa-onnx). */
        const val MALE_ENGINE = "com.k2fsa.sherpa.onnx.tts.engine"
        const val MALE_ENGINE_URL = "https://github.com/martinbrza07-boop/Ps5-preklad/releases/download/latest/ps5-preklad-muzsky-hlas.apk"
    }

    private var maleTts: TextToSpeech? = null
    /** true = je nainštalovaný a pripravený skutočný mužský hlas. */
    @Volatile var maleReady = false
        private set

    private var tts: TextToSpeech? = null
    @Volatile var ready = false
        private set
    @Volatile var status = "Hlas sa pripravuje…"
        private set
    private var currentLang: String? = null
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener { }
        .build()
    private val main = Handler(Looper.getMainLooper())

    /** id repliky → (rod, kam ide) */
    private val jobs = ConcurrentHashMap<Long, Pair<Char?, Boolean>>()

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
            t.setOnUtteranceProgressListener(progress)
        }
        initMale()
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(id: String?) {}
        override fun onDone(id: String?) { finished(id, true) }
        @Deprecated("Deprecated in Java")
        override fun onError(id: String?) { finished(id, false) }
        override fun onError(id: String?, errorCode: Int) { finished(id, false) }
    }

    /** Ak je nainštalovaný mužský hlasový modul, pripraví ho. Dá sa volať opakovane. */
    fun initMale() {
        if (maleTts != null) return
        val installed = try {
            ctx.packageManager.getPackageInfo(MALE_ENGINE, 0); true
        } catch (_: Exception) { false }
        if (!installed) { maleReady = false; return }
        maleTts = TextToSpeech(ctx.applicationContext, { st ->
            maleReady = st == TextToSpeech.SUCCESS
            if (maleReady) {
                try { maleTts?.setLanguage(Locale("cs", "CZ")) } catch (_: Exception) {}
            }
            Log.i(TAG, "Mužský hlas: ${if (maleReady) "pripravený" else "nepodarilo sa spustiť"}")
            onStatus?.invoke(if (maleReady) "Mužský hlas pripravený ✔" else status)
        }, MALE_ENGINE).also { t ->
            t.setAudioAttributes(attrs)
            t.setOnUtteranceProgressListener(progress)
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
    private fun rate(text: String, male: Boolean): Float {
        val boost = ((text.length - 60).coerceAtLeast(0) / 250f).coerceAtMost(0.25f)
        var r = prefs.rate / 100f * (1f + boost)
        // Mužský hlas sa potom prehrá pomalšie – vopred ho zrýchlime, aby tempo sedelo.
        if (male) r /= MALE_FACTOR
        return r
    }

    fun speakOnPhone(id: Long, text: String, gender: Char? = null) = synth(id, text, gender, toTv = false)

    fun synthForTv(id: Long, text: String, gender: Char? = null) = synth(id, text, gender, toTv = true)

    private fun synth(id: Long, text: String, gender: Char?, toTv: Boolean) {
        val t = tts ?: return
        if (!ready) return
        val male = gender == 'm'
        val real = male && maleReady && prefs.maleVoice == 1 && prefs.lang == "cs"
        val engine = if (real) maleTts!! else t
        // Skutočný mužský hlas netreba prehlbovať.
        engine.setSpeechRate(rate(text, male && !real))
        engine.setPitch(1.0f)
        cleanup()
        jobs[id] = (if (male && !real) 'm' else if (male) 'M' else gender) to toTv
        engine.synthesizeToFile(text, Bundle(), File(audioDir, "$id.wav"), "u-$id")
    }

    private fun finished(utt: String?, ok: Boolean) {
        val id = utt?.removePrefix("u-")?.toLongOrNull() ?: return
        val (gender, toTv) = jobs.remove(id) ?: return
        if (!ok) return
        val f = File(audioDir, "$id.wav")
        if (gender == 'm') deepen(f)
        applyGain(f, prefs.dubVolume / 100f)
        if (toTv) onTvAudioReady?.invoke(id, f.name) else main.post { playOnPhone(f) }
    }

    /** Zníži vzorkovaciu frekvenciu vo WAV hlavičke → prehrá sa pomalšie a hlbšie. */
    private fun deepen(f: File) {
        try {
            RandomAccessFile(f, "rw").use { raf ->
                val hdr = ByteArray(12)
                raf.readFully(hdr)
                if (String(hdr, 0, 4) != "RIFF" || String(hdr, 8, 4) != "WAVE") return
                var pos = 12L
                while (pos + 8 <= raf.length()) {
                    raf.seek(pos)
                    val idb = ByteArray(4); raf.readFully(idb)
                    val size = Integer.reverseBytes(raf.readInt()).toLong() and 0xffffffffL
                    if (String(idb) == "fmt ") {
                        raf.seek(pos + 8 + 4)
                        val rate = Integer.reverseBytes(raf.readInt())
                        val byteRate = Integer.reverseBytes(raf.readInt())
                        val newRate = (rate * MALE_FACTOR).toInt()
                        val newByteRate = (byteRate.toLong() * newRate / rate).toInt()
                        raf.seek(pos + 8 + 4)
                        raf.writeInt(Integer.reverseBytes(newRate))
                        raf.writeInt(Integer.reverseBytes(newByteRate))
                        return
                    }
                    pos += 8 + size + (size and 1)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "WAV sa nepodarilo upraviť", e)
        }
    }

    /** Zosilní/zoslabí 16-bitové vzorky vo WAV. Pri zosilnení mäkko obmedzí špičky, aby nepraskalo. */
    private fun applyGain(f: File, gain: Float) {
        try {
            val bytes = f.readBytes()
            if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF") return
            var pos = 12
            var bits = 16
            var dataStart = -1
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4)
                val size = (bytes[pos + 4].toInt() and 0xff) or ((bytes[pos + 5].toInt() and 0xff) shl 8) or
                    ((bytes[pos + 6].toInt() and 0xff) shl 16) or ((bytes[pos + 7].toInt() and 0xff) shl 24)
                if (id == "fmt ") bits = (bytes[pos + 22].toInt() and 0xff) or ((bytes[pos + 23].toInt() and 0xff) shl 8)
                if (id == "data") { dataStart = pos + 8; break }
                if (size < 0) return
                pos += 8 + size + (size and 1)
            }
            if (dataStart < 0 || bits != 16) return
            // Načítame vzorky (len samotné audio, bez prípadných chunkov za ním).
            val count = (bytes.size - dataStart) / 2
            val x = FloatArray(count)
            for (k in 0 until count) {
                val i = dataStart + k * 2
                x[k] = ((bytes[i].toInt() and 0xff) or (bytes[i + 1].toInt() shl 8)).toShort() / 32768f
            }
            // 1) normalizácia na rovnakú úroveň, 2) zosilnenie, 3) plynulý obmedzovač (bez orezávania vĺn)
            var peak = 0f
            for (v in x) { val a2 = kotlin.math.abs(v); if (a2 > peak) peak = a2 }
            if (peak < 1e-4f) return
            val g = gain * (0.5f / peak).coerceAtMost(4f)
            val ceiling = 0.92f
            val attack = 0.5f                       // rýchle stíšenie špičky
            val release = 1f - 1f / (0.08f * 24000) // pomalý návrat (~80 ms)
            var env = 0f
            // obmedzovač s krátkym „pohľadom dopredu“, aby stíšenie prišlo pred špičkou
            val look = 48
            val out = FloatArray(count)
            for (k in 0 until count) {
                var ahead = 0f
                val end = minOf(count - 1, k + look)
                if (k == 0) { for (j in 0..end) ahead = maxOf(ahead, kotlin.math.abs(x[j]) * g) }
                else ahead = kotlin.math.abs(x[end]) * g
                env = if (ahead > env) env + (ahead - env) * attack else env * release + ahead * (1 - release)
                val red = if (env > ceiling) ceiling / env else 1f
                out[k] = (x[k] * g * red).coerceIn(-1f, 1f)
            }
            for (k in 0 until count) {
                val v = (out[k] * 32767f).toInt()
                val i = dataStart + k * 2
                bytes[i] = (v and 0xff).toByte(); bytes[i + 1] = ((v shr 8) and 0xff).toByte()
            }
            f.writeBytes(bytes)
        } catch (e: Exception) {
            Log.w(TAG, "Hlasitosť sa nepodarilo upraviť", e)
        }
    }

    // ---------- Prehrávanie v telefóne ----------

    private val phoneQueue = ArrayDeque<File>()
    private var player: MediaPlayer? = null

    private fun playOnPhone(f: File) {
        phoneQueue.addLast(f)
        while (phoneQueue.size > 1) phoneQueue.removeFirst()
        if (player == null) playNextOnPhone()
    }

    private fun playNextOnPhone() {
        val f = phoneQueue.removeFirstOrNull()
        if (f == null) {
            am.abandonAudioFocusRequest(focus)
            return
        }
        am.requestAudioFocus(focus)
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(attrs)
            mp.setDataSource(f.absolutePath)
            mp.setOnCompletionListener { it.release(); player = null; playNextOnPhone() }
            mp.setOnErrorListener { p, _, _ -> p.release(); player = null; playNextOnPhone(); true }
            mp.prepare()
            mp.start()
            player = mp
        } catch (e: Exception) {
            Log.w(TAG, "Prehrávanie zlyhalo", e)
            player = null
            playNextOnPhone()
        }
    }

    private fun cleanup() {
        val files = audioDir.listFiles() ?: return
        if (files.size <= 30) return
        files.sortedBy { it.lastModified() }.take(files.size - 30).forEach { it.delete() }
    }

    fun stop() {
        tts?.stop()
        main.post {
            phoneQueue.clear()
            try { player?.stop(); player?.release() } catch (_: Exception) {}
            player = null
            am.abandonAudioFocusRequest(focus)
        }
    }
}
