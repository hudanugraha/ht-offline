package id.ht.offline.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Mesin suara:
 * - Kirim: AudioRecord 16 kHz → Opus 16 kbps → callback per 2 frame (40 ms).
 * - Terima: decoder Opus per pengirim → jitter buffer per pengirim → mixer → AudioTrack 48 kHz.
 *
 * Mixer per pengirim dibuat dari awal supaya mode open mic nanti tinggal ditambahkan.
 */
class AudioEngine {
    companion object {
        const val IN_RATE = 16000
        const val IN_FRAME = IN_RATE / 50          // 20 ms
        const val OUT_RATE = 48000
        const val OUT_FRAME = OUT_RATE / 50        // 20 ms
        const val BITRATE = 16000
        const val FRAMES_PER_PACKET = 2
        private const val TAG = "HtAudio"

        /** RMS 16-bit → 0..1, rentang -60 dBFS sampai 0 dBFS. */
        fun levelOf(rms: Double): Float {
            if (rms < 1.0) return 0f
            val db = 20 * log10(rms / 32768.0)
            return ((db + 60) / 60).toFloat().coerceIn(0f, 1f)
        }
    }

    private val sources = HashMap<Int, Source>()
    private val decoders = HashMap<Int, OpusDecoder>()
    private val toneSource = Source(prebuffer = 0)

    /** Kapan terakhir suara orang lain diputar; dipakai peredam gema di loudspeaker. */
    @Volatile var lastPlaybackMs = 0L
        private set

    /** Level suara 0..1 (skala desibel) untuk meter di LCD. */
    @Volatile var micLevel = 0f
        private set
    @Volatile var rxLevel = 0f
        private set
    /** Batas deteksi suara mode telepon, skala yang sama dengan [micLevel]; 0 bila tidak dipakai. */
    @Volatile var micThreshold = 0f
        private set

    @Volatile private var playing = false
    private var playThread: Thread? = null

    @Volatile private var txRunning = false
    private var txThread: Thread? = null

    fun start() {
        if (playing) return
        playing = true
        playThread = Thread(::playLoop, "ht-play").also { it.start() }
    }

    fun stop() {
        stopTx()
        playing = false
        playThread?.join(500)
        playThread = null
        synchronized(sources) { sources.clear() }
        synchronized(decoders) {
            decoders.values.forEach { it.release() }
            decoders.clear()
        }
    }

    // ---------------------------------------------------------------- terima

    fun receive(origin: Int, frames: List<ByteArray>) {
        val pcm = ArrayList<ShortArray>(frames.size)
        val rate: Int
        synchronized(decoders) {
            val dec = decoders[origin] ?: try {
                OpusDecoder().also { decoders[origin] = it }
            } catch (e: Exception) {
                Log.e(TAG, "Decoder Opus tidak tersedia", e)
                return
            }
            for (f in frames) dec.decode(f, pcm)
            rate = dec.outRate
        }
        val src = synchronized(sources) { sources.getOrPut(origin) { Source() } }
        for (p in pcm) src.write(Resample.to48k(p, rate))
    }

    /** Taruh nada di antrean pengirim, jadi terdengar setelah suaranya habis. */
    fun appendTone(origin: Int, tone: ShortArray) {
        val src = synchronized(sources) { sources[origin] } ?: toneSource
        src.write(tone)
    }

    fun playTone(tone: ShortArray) = toneSource.write(tone)

    private fun playLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioTrack.getMinBufferSize(OUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUT_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, OUT_FRAME * 2 * 3))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        track.play()

        val mix = IntArray(OUT_FRAME)
        val tmp = ShortArray(OUT_FRAME)
        val out = ShortArray(OUT_FRAME)
        try {
            while (playing) {
                mix.fill(0)
                var heard = false
                synchronized(sources) {
                    val it = sources.values.iterator()
                    while (it.hasNext()) {
                        val s = it.next()
                        if (s.mixInto(mix, tmp)) heard = true
                        if (s.expired()) it.remove()
                    }
                }
                if (heard) {
                    lastPlaybackMs = SystemClock.elapsedRealtime()
                    var sum = 0.0
                    for (v in mix) {
                        val c = v.coerceIn(-32768, 32767).toDouble()
                        sum += c * c
                    }
                    rxLevel = levelOf(sqrt(sum / OUT_FRAME))
                } else {
                    rxLevel = 0f
                }
                toneSource.mixInto(mix, tmp) // nada tidak ikut meter RX
                for (i in 0 until OUT_FRAME) out[i] = mix[i].coerceIn(-32768, 32767).toShort()
                track.write(out, 0, OUT_FRAME) // blocking: sekaligus jadi detak 20 ms
            }
        } finally {
            track.stop()
            track.release()
        }
    }

    // ---------------------------------------------------------------- kirim

    val isTransmitting get() = txRunning

    /**
     * Mulai merekam dan mengirim.
     * @param vad true untuk mode telepon: hanya kirim saat terdeteksi suara (hemat bandwidth),
     *   dan hanya bila [canSend] mengizinkan (peredam gema saat memakai loudspeaker).
     * @param onVoice dipanggil saat status "sedang bicara" berubah (hanya mode vad).
     */
    fun startTx(
        router: AudioRouter,
        phoneMic: Boolean,
        onFrames: (List<ByteArray>) -> Unit,
        onError: (String) -> Unit,
        vad: Boolean = false,
        canSend: () -> Boolean = { true },
        onVoice: (Boolean) -> Unit = {},
    ) {
        if (txRunning) return
        txRunning = true
        val gate = if (vad) VoiceGate(canSend, onVoice) else null
        txThread = Thread({ txLoop(router, phoneMic, onFrames, onError, gate) }, "ht-tx").also { it.start() }
    }

    /**
     * Pendeteksi suara sederhana berbasis energi, dengan ambang yang mengikuti tingkat bising
     * sekitar. Saat gerbang terbuka, 3 frame terakhir ikut dikirim supaya awal kata tidak terpotong.
     */
    private class VoiceGate(val canSend: () -> Boolean, val onVoice: (Boolean) -> Unit) {
        private var noise = 200.0
        private var hang = 0
        private val preroll = ArrayDeque<ByteArray>()
        var open = false
            private set

        /** Ambang saat ini (RMS); suara di atasnya dianggap bicara. */
        var thresholdRms = MIN_VOICE_RMS
            private set

        /** @return frame yang perlu dikirim. */
        fun process(rms: Double, encoded: List<ByteArray>): List<ByteArray> {
            // Turun cepat saat sepi, naik sangat pelan saat ramai.
            noise = if (rms < noise) noise * 0.9 + rms * 0.1 else noise * 1.001 + 0.2
            thresholdRms = maxOf(MIN_VOICE_RMS, noise * 3)

            val allowed = canSend()
            if (allowed && rms > thresholdRms) hang = HANG_FRAMES
            else if (hang > 0) hang--
            val nowOpen = allowed && hang > 0

            val out = ArrayList<ByteArray>()
            if (nowOpen && !open) {
                out.addAll(preroll)
                preroll.clear()
                onVoice(true)
            } else if (!nowOpen && open) {
                onVoice(false)
            }
            open = nowOpen
            if (nowOpen) out.addAll(encoded)
            else {
                preroll.addAll(encoded)
                while (preroll.size > 3) preroll.removeFirst()
            }
            return out
        }

        companion object {
            const val MIN_VOICE_RMS = 350.0
            const val HANG_FRAMES = 25 // 500 ms setelah suara terakhir
        }
    }

    fun stopTx() {
        txRunning = false
        txThread?.join(500)
        txThread = null
    }

    @SuppressLint("MissingPermission")
    private fun txLoop(
        router: AudioRouter,
        phoneMic: Boolean,
        onFrames: (List<ByteArray>) -> Unit,
        onError: (String) -> Unit,
        gate: VoiceGate?,
    ) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioRecord.getMinBufferSize(IN_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                IN_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, IN_FRAME * 2 * 4),
            )
        } catch (e: Exception) {
            txRunning = false
            onError("Mic tidak bisa dibuka: ${e.message}")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            txRunning = false
            onError("Mic tidak bisa dibuka")
            return
        }
        if (phoneMic) router.builtinMic()?.let { rec.preferredDevice = it }

        val effects = mutableListOf<AudioEffect>()
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.let(effects::add)
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.let(effects::add)
        if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(rec.audioSessionId)?.let(effects::add)
        effects.forEach { runCatching { it.enabled = true } }

        val encoder = try {
            OpusEncoder(IN_RATE, BITRATE)
        } catch (e: Exception) {
            rec.release()
            effects.forEach { it.release() }
            txRunning = false
            onError("Encoder Opus tidak tersedia di HP ini")
            return
        }

        val pcm = ShortArray(IN_FRAME)
        val encoded = ArrayList<ByteArray>()
        val pending = ArrayList<ByteArray>()
        fun flush() {
            if (pending.isNotEmpty()) {
                onFrames(ArrayList(pending))
                pending.clear()
            }
        }
        try {
            rec.startRecording()
            while (txRunning) {
                var got = 0
                while (got < IN_FRAME && txRunning) {
                    val n = rec.read(pcm, got, IN_FRAME - got)
                    if (n <= 0) break
                    got += n
                }
                if (got != IN_FRAME) continue
                var sum = 0.0
                for (s in pcm) sum += s.toDouble() * s
                val rms = sqrt(sum / IN_FRAME)
                micLevel = levelOf(rms)
                encoded.clear()
                encoder.encode(pcm, got, encoded)
                if (gate == null) {
                    pending.addAll(encoded)
                } else {
                    val wasOpen = gate.open
                    pending.addAll(gate.process(rms, encoded))
                    micThreshold = levelOf(gate.thresholdRms)
                    if (wasOpen && !gate.open) flush() // kirim sisa ujung kalimat
                }
                if (pending.size >= FRAMES_PER_PACKET) flush()
            }
            flush()
        } catch (e: Exception) {
            onError("Rekaman berhenti: ${e.message}")
        } finally {
            if (gate?.open == true) gate.onVoice(false)
            micLevel = 0f
            micThreshold = 0f
            runCatching { rec.stop() }
            rec.release()
            effects.forEach { it.release() }
            encoder.release()
            txRunning = false
        }
    }
}
