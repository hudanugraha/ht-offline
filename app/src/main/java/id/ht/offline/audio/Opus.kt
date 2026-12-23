package id.ht.offline.audio

import android.media.MediaCodec
import android.media.MediaFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Encoder Opus memakai MediaCodec bawaan Android (API 29+). Satu output = satu frame 20 ms. */
class OpusEncoder(private val sampleRate: Int, bitrate: Int) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()
    private var ptsUs = 0L

    init {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, 1)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    fun encode(pcm: ShortArray, count: Int, out: MutableList<ByteArray>) {
        val ii = codec.dequeueInputBuffer(10_000)
        if (ii >= 0) {
            val buf = codec.getInputBuffer(ii)!!
            buf.clear()
            buf.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, 0, count)
            codec.queueInputBuffer(ii, 0, count * 2, ptsUs, 0)
            ptsUs += count * 1_000_000L / sampleRate
        }
        while (true) {
            val oi = codec.dequeueOutputBuffer(info, 0)
            if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (oi < 0) break
            val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (!isConfig && info.size > 0) {
                val ob = codec.getOutputBuffer(oi)!!
                ob.position(info.offset)
                ob.limit(info.offset + info.size)
                val frame = ByteArray(info.size)
                ob.get(frame)
                out.add(frame)
            }
            codec.releaseOutputBuffer(oi, false)
        }
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
    }
}

/** Decoder Opus memakai MediaCodec. Keluaran PCM 16-bit mono; [outRate] biasanya 48 kHz. */
class OpusDecoder {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
    private val info = MediaCodec.BufferInfo()
    private var ptsUs = 0L
    private var outChannels = 1

    var outRate = 48000
        private set

    init {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48000, 1)
        f.setByteBuffer("csd-0", opusHead())
        f.setByteBuffer("csd-1", nanos(0))
        f.setByteBuffer("csd-2", nanos(80_000_000L))
        codec.configure(f, null, null, 0)
        codec.start()
    }

    fun decode(packet: ByteArray, out: MutableList<ShortArray>) {
        val ii = codec.dequeueInputBuffer(5_000)
        if (ii >= 0) {
            val buf = codec.getInputBuffer(ii)!!
            buf.clear()
            buf.put(packet)
            codec.queueInputBuffer(ii, 0, packet.size, ptsUs, 0)
            ptsUs += 20_000
        }
        var waitUs = 5_000L
        while (true) {
            val oi = codec.dequeueOutputBuffer(info, waitUs)
            when {
                oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val fmt = codec.outputFormat
                    outRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    outChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                oi >= 0 -> {
                    if (info.size > 0) {
                        val ob = codec.getOutputBuffer(oi)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        val sb = ob.order(ByteOrder.nativeOrder()).asShortBuffer()
                        val raw = ShortArray(sb.remaining())
                        sb.get(raw)
                        out.add(if (outChannels == 2) downmix(raw) else raw)
                    }
                    codec.releaseOutputBuffer(oi, false)
                    waitUs = 0
                }
                else -> return
            }
        }
    }

    fun release() {
        runCatching { codec.stop() }
        codec.release()
    }

    private fun downmix(s: ShortArray) = ShortArray(s.size / 2) { i ->
        ((s[2 * i] + s[2 * i + 1]) / 2).toShort()
    }

    private fun opusHead(): ByteBuffer = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("OpusHead".toByteArray(Charsets.US_ASCII))
        put(1)                    // versi
        put(1)                    // jumlah channel
        putShort(0)               // pre-skip
        putInt(AudioEngine.IN_RATE)
        putShort(0)               // output gain
        put(0)                    // channel mapping family
        flip()
    }

    private fun nanos(v: Long): ByteBuffer = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply {
        putLong(v)
        flip()
    }
}
