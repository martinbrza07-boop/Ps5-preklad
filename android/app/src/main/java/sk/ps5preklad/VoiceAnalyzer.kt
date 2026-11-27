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

    /** Odhad rodu z posledných [windowMs] ms zvuku. */
    fun estimate(windowMs: Int = 1300): Estimate {
        val n = SR * windowMs / 1000
        val x = FloatArray(n)
        synchronized(lock) {
            if (writePos < n || System.currentTimeMillis() - lastWriteAt > 1500) return Estimate(null, 0, 0)
            val start = writePos - n
            for (i in 0 until n) x[i] = ring[((start + i) % BUF).toInt()] / 32768f
        }
        val frame = 640          // 40 ms
        val hop = 320            // 20 ms
        val minLag = SR / 400    // 400 Hz
        val maxLag = SR / 70     // 70 Hz
        // energia rámcov – berieme len tie hlasnejšie (reč, nie ticho)
        val energies = ArrayList<Float>()
        var pos = 0
        while (pos + frame + maxLag <= n) {
            var e = 0f
            for (i in pos until pos + frame) e += x[i] * x[i]
            energies.add(sqrt(e / frame)); pos += hop
        }
        if (energies.isEmpty()) return Estimate(null, 0, 0)
        val sorted = energies.sorted()
        val thr = maxOf(sorted[sorted.size / 2], 0.01f)
        val pitches = ArrayList<Float>()
        val d = FloatArray(maxLag + 1)
        pos = 0
        var fi = 0
        while (pos + frame + maxLag <= n) {
            if (energies[fi] >= thr) {
                // YIN: rozdielová funkcia + kumulatívna normalizácia
                d[0] = 1f
                var running = 0f
                var tauFound = -1
                for (tau in 1..maxLag) {
                    var s = 0f
                    for (i in pos until pos + frame) { val df = x[i] - x[i + tau]; s += df * df }
                    running += s
                    d[tau] = if (running > 0f) s * tau / running else 1f
                }
                var tau = minLag
                while (tau < maxLag) {
                    if (d[tau] < 0.15f) {
                        while (tau + 1 < maxLag && d[tau + 1] < d[tau]) tau++
                        tauFound = tau; break
                    }
                    tau++
                }
                if (tauFound > 0) {
                    // parabolické spresnenie
                    val a = d[tauFound - 1]; val b = d[tauFound]; val c = d[tauFound + 1]
                    val den = a + c - 2 * b
                    val t = if (den != 0f) tauFound + (a - c) / (2 * den) else tauFound.toFloat()
                    pitches.add(SR / t)
                }
            }
            pos += hop; fi++
        }
        if (pitches.size < 6) return Estimate(null, 0, pitches.size)
        pitches.sort()
        val med = pitches[pitches.size / 2]
        val g = when {
            med < 158f -> 'm'
            med > 178f -> 'f'
            else -> null
        }
        return Estimate(g, med.toInt(), pitches.size)
    }
}
