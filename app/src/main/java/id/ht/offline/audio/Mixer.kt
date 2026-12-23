package id.ht.offline.audio

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Ring buffer sampel PCM sederhana. Tidak thread-safe; dibungkus oleh [Source]. */
class SampleFifo(capacity: Int) {
    private val buf = ShortArray(capacity)
    private var r = 0
    private var w = 0
    var available = 0
        private set

    fun write(src: ShortArray) {
        for (s in src) {
            if (available == buf.size) {
                r = (r + 1) % buf.size
                available--
            }
            buf[w] = s
            w = (w + 1) % buf.size
            available++
        }
    }

    fun read(dst: ShortArray, n: Int): Int {
        val c = min(n, available)
        for (i in 0 until c) {
            dst[i] = buf[r]
            r = (r + 1) % buf.size
        }
        available -= c
        return c
    }

    fun skip(n: Int) {
        val c = min(n, available)
        r = (r + c) % buf.size
        available -= c
    }
}

/**
 * Satu sumber suara (satu pengirim) di mixer, sekaligus jitter buffer-nya:
 * mulai diputar setelah terkumpul [prebuffer] sampel, dan dipangkas bila antrean
 * terlalu panjang supaya latensi tidak menumpuk.
 */
class Source(private val prebuffer: Int = AudioEngine.OUT_RATE * 60 / 1000) {
    private val fifo = SampleFifo(AudioEngine.OUT_RATE)
    private val maxQueued = AudioEngine.OUT_RATE * 200 / 1000
    private var active = false
    private var emptyTicks = 0

    @Synchronized
    fun write(pcm: ShortArray) {
        fifo.write(pcm)
        if (fifo.available > maxQueued) fifo.skip(fifo.available - prebuffer)
        emptyTicks = 0
    }

    /** @return true bila ada suara yang ikut dicampur di detak ini. */
    @Synchronized
    fun mixInto(mix: IntArray, tmp: ShortArray): Boolean {
        if (!active) {
            if (fifo.available >= maxOf(prebuffer, 1)) active = true
            else {
                emptyTicks++
                return false
            }
        }
        val n = fifo.read(tmp, tmp.size)
        for (i in 0 until n) mix[i] += tmp[i]
        if (n < tmp.size) {
            active = false
            emptyTicks++
        } else {
            emptyTicks = 0
        }
        return n > 0
    }

    /** Tidak ada suara selama ±1 detik. */
    @Synchronized
    fun expired() = emptyTicks > 50
}

object Resample {
    fun to48k(src: ShortArray, rate: Int): ShortArray {
        if (rate == AudioEngine.OUT_RATE || src.isEmpty()) return src
        val outLen = (src.size.toLong() * AudioEngine.OUT_RATE / rate).toInt()
        val step = rate.toDouble() / AudioEngine.OUT_RATE
        return ShortArray(outLen) { i ->
            val pos = i * step
            val a = pos.toInt().coerceAtMost(src.size - 1)
            val b = (a + 1).coerceAtMost(src.size - 1)
            val t = pos - a
            (src[a] * (1 - t) + src[b] * t).toInt().toShort()
        }
    }
}

object Tones {
    private const val RATE = AudioEngine.OUT_RATE

    private fun tone(freq: Double, ms: Int, volume: Double = 0.3): ShortArray {
        val n = RATE * ms / 1000
        val fade = RATE * 5 / 1000
        return ShortArray(n) { i ->
            val env = min(1.0, min(i, n - i).toDouble() / fade)
            (sin(2 * PI * freq * i / RATE) * volume * env * Short.MAX_VALUE).toInt().toShort()
        }
    }

    private fun silence(ms: Int) = ShortArray(RATE * ms / 1000)

    private fun concat(vararg parts: ShortArray): ShortArray {
        val out = ShortArray(parts.sumOf { it.size })
        var p = 0
        for (s in parts) {
            s.copyInto(out, p)
            p += s.size
        }
        return out
    }

    /** Roger beep yang didengar penerima saat pengirim selesai bicara. */
    fun roger() = concat(silence(40), tone(1000.0, 80), silence(20), tone(1400.0, 80))

    /** Bunyi pendek untuk pengirim saat melepas PTT. */
    fun release() = tone(1400.0, 50, 0.15)

    /** Ada yang masuk channel: dua nada naik. */
    fun join() = concat(tone(880.0, 70, 0.2), silence(40), tone(1320.0, 90, 0.2))

    /** Ada yang keluar channel: dua nada turun. */
    fun leave() = concat(tone(1320.0, 70, 0.2), silence(40), tone(880.0, 90, 0.2))

    /** Ada yang terputus tanpa pamit: satu nada rendah. */
    fun lost() = tone(500.0, 160, 0.2)

    /** Channel sedang dipakai orang lain. */
    fun busy() = concat(tone(420.0, 100), silence(70), tone(420.0, 100), silence(70), tone(420.0, 100))
}
