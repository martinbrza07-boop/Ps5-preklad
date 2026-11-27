package sk.ps5preklad

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Rozpoznanie muž/žena podľa skutočného hlasu v hre.
 * Zvuk z PS5 (Opus) sa dekóduje, prevedie na mono 16 kHz a drží sa posledných ~8 s.
 * Pri novej replike sa z posledného úseku zmeria základná frekvencia hlasu (metóda YIN):
 * muži ~85–155 Hz, ženy ~165–255 Hz.
 */
object VoiceAnalyzer {
    private const val TAG = "VoiceAnalyzer"
    private const val SR = 16000
    private const val BUF = SR * 8

    data class Estimate(val gender: Char?, val hz: Int, val voicedFrames: Int)

    private val ring = ShortArray(BUF)
    private var writePos = 0L               // počet zapísaných vzoriek celkovo
    private var lastWriteAt = 0L            // čas posledného zápisu (ms)
    private val lock = Object()

    private val packets = LinkedBlockingQueue<ByteArray>(400)
    @Volatile private var codec: MediaCodec? = null
    @Volatile private var channels = 2
    @Volatile private var started = false
    @Volatile var receiving = false
        private set

    fun onHeader(ch: Int, rate: Int, frameSize: Int) {
        Log.i(TAG, "Zvuk z PS5: $ch kan., $rate Hz, rámec $frameSize")
        channels = ch.coerceIn(1, 2)
        packets.clear()
        synchronized(this) {
            try { codec?.stop(); codec?.release() } catch (_: Exception) {}
            codec = null
            codec = createDecoder(channels)
        }
        if (!started) {
            started = true
            thread(name = "voice-decode", isDaemon = true) { decodeLoop() }
        }
    }

    fun onFrame(data: ByteArray) {
        if (!packets.offer(data)) { packets.poll(); packets.offer(data) }
    }

    fun reset() {
        packets.clear()
        synchronized(lock) { writePos = 0; lastWriteAt = 0 }
        receiving = false
    }

    private fun createDecoder(ch: Int): MediaCodec? = try {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48000, ch)
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusHead".toByteArray()); put(1); put(ch.toByte()); putShort(0)
            putInt(48000); putShort(0); put(0)
        }.array()
        fmt.setByteBuffer("csd-0", ByteBuffer.wrap(head))
        fmt.setByteBuffer("csd-1", ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(0).flip() as ByteBuffer)
        fmt.setByteBuffer("csd-2", ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(80_000_000L).flip() as ByteBuffer)
        MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
            configure(fmt, null, null, 0)
            start()
        }
    } catch (e: Exception) {
        Log.e(TAG, "Opus dekodér sa nepodarilo spustiť", e); null
    }

    private fun decodeLoop() {
        val info = MediaCodec.BufferInfo()
        var resample = 0
        var acc = 0
        while (true) {
            val pkt = try { packets.take() } catch (e: InterruptedException) { return }
            synchronized(this) {
                val c = codec ?: return@synchronized
                try {
                    val inIdx = c.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val ib = c.getInputBuffer(inIdx)!!
                        ib.clear(); ib.put(pkt)
                        c.queueInputBuffer(inIdx, 0, pkt.size, System.nanoTime() / 1000, 0)
                    }
                    while (true) {
                        val outIdx = c.dequeueOutputBuffer(info, 0)
                        if (outIdx < 0) break
                        val ob = c.getOutputBuffer(outIdx)!!
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val ch = channels
                        val n = sb.remaining() / ch
                        // mono + 48 kHz → 16 kHz (priemer 3 vzoriek)
                        synchronized(lock) {
                            for (i in 0 until n) {
                                var v = 0
                                for (k in 0 until ch) v += sb.get(i * ch + k).toInt()
                                acc += v / ch
                                resample++
                                if (resample == 3) {
                                    ring[(writePos % BUF).toInt()] = (acc / 3).toShort()
                                    writePos++
                                    resample = 0; acc = 0
                                }
                            }
                            lastWriteAt = System.currentTimeMillis()
                        }
                        receiving = true
                        c.releaseOutputBuffer(outIdx, false)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Dekódovanie zlyhalo: ${e.message}")
                }
            }
        }
    }

    /** Uloží posledných [seconds] s zachyteného zvuku ako WAV (na vypočutie – diagnostika). */
    fun dump(dir: java.io.File, seconds: Int = 5): java.io.File? {
        val n = SR * seconds
        val pcm = ShortArray(n)
        synchronized(lock) {
            if (writePos < n) return null
            val start = writePos - n
            for (i in 0 until n) pcm[i] = ring[((start + i) % BUF).toInt()]
        }
        val f = java.io.File(dir, "zachyteny-zvuk.wav")
        val bb = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + n * 2); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(SR); bb.putInt(SR * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(n * 2)
        for (v in pcm) bb.putShort(v)
        f.writeBytes(bb.array())
        return f
    }

    /** Pásmový filter 80–900 Hz (potlačí basy hudby a vysoké zvuky, ostane hlas). */
    private fun bandpass(x: FloatArray) {
        fun biquad(b0: Float, b1: Float, b2: Float, a1: Float, a2: Float) {
            var x1 = 0f; var x2 = 0f; var y1 = 0f; var y2 = 0f
            for (i in x.indices) {
                val y = b0 * x[i] + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
                x2 = x1; x1 = x[i]; y2 = y1; y1 = y; x[i] = y
            }
        }
        fun coeffs(hp: Boolean, f0: Float) {
            val w = (2 * Math.PI * f0 / SR).toFloat()
            val cosw = kotlin.math.cos(w); val alpha = kotlin.math.sin(w) / (2 * 0.707f)
            val a0 = 1 + alpha
            if (hp) biquad((1 + cosw) / 2 / a0, -(1 + cosw) / a0, (1 + cosw) / 2 / a0, -2 * cosw / a0, (1 - alpha) / a0)
            else biquad((1 - cosw) / 2 / a0, (1 - cosw) / a0, (1 - cosw) / 2 / a0, -2 * cosw / a0, (1 - alpha) / a0)
        }
        coeffs(true, 80f); coeffs(true, 80f)
        coeffs(false, 900f); coeffs(false, 900f)
    }

    /** Odhad rodu z posledných [windowMs] ms zvuku. */
    fun estimate(windowMs: Int = 1500): Estimate {
        val n = SR * windowMs / 1000
        val x = FloatArray(n)
        synchronized(lock) {
            if (writePos < n || System.currentTimeMillis() - lastWriteAt > 1500) return Estimate(null, 0, 0)
            val start = writePos - n
            for (i in 0 until n) x[i] = ring[((start + i) % BUF).toInt()] / 32768f
        }
        bandpass(x)
        val frame = 640          // 40 ms
        val hop = 320            // 20 ms
        val minLag = SR / 400    // 400 Hz
        val maxLag = SR / 70     // 70 Hz
        val energies = ArrayList<Float>()
        var pos = 0
        while (pos + frame + maxLag <= n) {
            var e = 0f
            for (i in pos until pos + frame) e += x[i] * x[i]
            energies.add(sqrt(e / frame)); pos += hop
        }
        if (energies.isEmpty()) return Estimate(null, 0, 0)
        val sorted = energies.sorted()
        val loud = sorted[(sorted.size * 0.9).toInt().coerceAtMost(sorted.size - 1)]
        val thr = maxOf(loud * 0.25f, 0.0015f)
        val pitches = ArrayList<Float>()
        val d = FloatArray(maxLag + 2)
        pos = 0
        var fi = 0
        var checked = 0
        while (pos + frame + maxLag <= n) {
            if (energies[fi] >= thr) {
                checked++
                d[0] = 1f
                var running = 0f
                for (tau in 1..maxLag) {
                    var sum = 0f
                    for (i in pos until pos + frame) { val df = x[i] - x[i + tau]; sum += df * df }
                    running += sum
                    d[tau] = if (running > 0f) sum * tau / running else 1f
                }
                // YIN: prvé minimum pod prahom, inak globálne minimum, ak je dosť výrazné
                var tauFound = -1
                var tau = minLag
                while (tau < maxLag) {
                    if (d[tau] < 0.2f) {
                        while (tau + 1 < maxLag && d[tau + 1] < d[tau]) tau++
                        tauFound = tau; break
                    }
                    tau++
                }
                if (tauFound < 0) {
                    var best = minLag
                    for (t in minLag until maxLag) if (d[t] < d[best]) best = t
                    if (d[best] < 0.45f) tauFound = best
                }
                if (tauFound < 0) {
                    // Záloha: normalizovaná autokorelácia – tolerantnejšia k šumu a hudbe.
                    var e0 = 0f
                    for (i in pos until pos + frame) e0 += x[i] * x[i]
                    var bestR = 0f
                    val r = FloatArray(maxLag + 1)
                    for (t in minLag..maxLag) {
                        var num = 0f; var et = 0f
                        for (i in pos until pos + frame) { num += x[i] * x[i + t]; et += x[i + t] * x[i + t] }
                        val den = kotlin.math.sqrt(e0 * et)
                        r[t] = if (den > 0f) num / den else 0f
                        if (r[t] > bestR) bestR = r[t]
                    }
                    if (bestR > 0.3f) {
                        // najkratšia perióda s takmer najlepšou zhodou (chráni pred chybou o oktávu nižšie)
                        for (t in minLag + 1 until maxLag) {
                            if (r[t] >= bestR * 0.85f && r[t] >= r[t - 1] && r[t] >= r[t + 1]) {
                                d[t - 1] = 1f - r[t - 1]; d[t] = 1f - r[t]; d[t + 1] = 1f - r[t + 1]
                                tauFound = t; break
                            }
                        }
                    }
                }
                // Ochrana pred chybou o oktávu nižšie: ak sedí aj polovičná perióda
                // (dvakrát vyšší tón), je to skutočná výška hlasu.
                if (tauFound > 0) {
                    repeat(2) {
                        val half = tauFound / 2
                        if (half - 2 >= minLag) {
                            var hm = half
                            for (t in half - 2..half + 2) if (d[t] < d[hm]) hm = t
                            if (d[hm] < d[tauFound] + 0.15f && d[hm] < 0.5f) tauFound = hm
                        }
                    }
                }
                if (tauFound in (minLag + 1) until maxLag) {
                    val a = d[tauFound - 1]; val b = d[tauFound]; val c = d[tauFound + 1]
                    val den = a + c - 2 * b
                    val t = if (den != 0f) tauFound + (a - c) / (2 * den) else tauFound.toFloat()
                    pitches.add(SR / t)
                }
            }
            pos += hop; fi++
        }
        Log.i(TAG, "Odhad: hlasité rámce=$checked, s výškou=${pitches.size}, max hlasitosť=${"%.3f".format(loud)}")
        if (pitches.size < 3) return Estimate(null, 0, pitches.size)
        pitches.sort()
        val med = pitches[pitches.size / 2]
        return Estimate(classify(med), med.toInt(), pitches.size)
    }

    // ---- Prispôsobivá hranica muž/žena ----
    private val history = ArrayDeque<Float>()
    @Volatile var threshold = 165f
        private set

    /**
     * Hlasy v hrách bývajú upravené, takže pevná hranica nesedí. Z posledných replík
     * sa hľadajú dve skupiny (nižšie a vyššie hlasy) a hranica je medzi nimi.
     */
    @Synchronized
    private fun classify(hz: Float): Char? {
        history.addLast(hz)
        while (history.size > 40) history.removeFirst()
        if (history.size >= 6) {
            val logs = history.map { kotlin.math.ln(it) }.sorted()
            var lo = logs.first(); var hi = logs.last()
            repeat(15) {
                val mid = (lo + hi) / 2
                val a = logs.filter { it <= mid }; val b = logs.filter { it > mid }
                if (a.isNotEmpty()) lo = a.average().toFloat()
                if (b.isNotEmpty()) hi = b.average().toFloat()
            }
            val ratio = kotlin.math.exp(hi - lo)
            // dve zreteľne odlišné skupiny (aspoň o ~20 %) → hranica medzi nimi
            threshold = if (ratio > 1.2f) kotlin.math.exp((lo + hi) / 2) else 165f
        }
        val t = threshold
        Log.i(TAG, "Výška ${hz.toInt()} Hz, hranica ${t.toInt()} Hz")
        return when {
            hz < t * 0.96f -> 'm'
            hz > t * 1.04f -> 'f'
            else -> null
        }
    }

    @Synchronized
    fun resetLearning() { history.clear(); threshold = 165f }
}
