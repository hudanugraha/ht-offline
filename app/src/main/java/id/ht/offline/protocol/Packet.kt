package id.ht.offline.protocol

import java.nio.ByteBuffer
import kotlin.random.Random

object PacketType {
    const val AUDIO: Byte = 1
    const val TALK_START: Byte = 2
    const val TALK_END: Byte = 3
    const val HELLO: Byte = 4
    /** Suara dari mode telepon (open mic): tidak ikut aturan giliran bicara. */
    const val AUDIO_OPEN: Byte = 5
    /** Pamit: dikirim saat pengguna keluar channel. */
    const val LEAVE: Byte = 6

    // Chat. Lihat chat/ChatManager.kt.
    /** Satu pesan chat (teks, atau keterangan gambar/video + pratinjau kecil). seq=1: kiriman salin-riwayat. */
    const val CHAT_MSG: Byte = 7
    /** Daftar pesan yang sudah dimiliki; penerima membalas dengan yang belum ada. */
    const val CHAT_SYNC: Byte = 8
    /** Pemberitahuan berapa pesan riwayat yang akan dikirim. */
    const val CHAT_SYNC_INFO: Byte = 9
    /** Potongan isi gambar/video. */
    const val MEDIA_CHUNK: Byte = 10
    /** Minta ulang potongan yang belum diterima. */
    const val MEDIA_REQ: Byte = 11

    fun isChat(t: Byte) = t in CHAT_MSG..MEDIA_REQ

    /** Foto avatar: [hash 4][JPEG]. Dikirim saat berganti, atau saat diminta. */
    const val AVATAR: Byte = 12
    /** Minta foto avatar seseorang: [id tujuan 4]. */
    const val AVATAR_REQ: Byte = 13
}

/**
 * Format paket (big-endian):
 * [tipe 1][msgId 8][ttl 1][origin 4][seq 2][payload ...]
 */
class Packet(
    val type: Byte,
    val msgId: Long,
    val ttl: Int,
    val origin: Int,
    val seq: Int,
    val payload: ByteArray,
) {
    fun encode(): ByteArray {
        val b = ByteBuffer.allocate(HEADER + payload.size)
        b.put(type)
        b.putLong(msgId)
        b.put(ttl.toByte())
        b.putInt(origin)
        b.putShort(seq.toShort())
        b.put(payload)
        return b.array()
    }

    companion object {
        const val HEADER = 16
        const val TTL_OFFSET = 9
        const val DEFAULT_TTL = 3

        /** @param ttl 1 = hanya untuk tetangga langsung, tidak diteruskan. */
        fun create(type: Byte, origin: Int, seq: Int = 0, payload: ByteArray = ByteArray(0), ttl: Int = DEFAULT_TTL) =
            Packet(type, Random.nextLong(), ttl, origin, seq, payload)

        fun decode(bytes: ByteArray): Packet? {
            if (bytes.size < HEADER) return null
            val b = ByteBuffer.wrap(bytes)
            val type = b.get()
            val id = b.long
            val ttl = b.get().toInt() and 0xff
            val origin = b.int
            val seq = b.short.toInt() and 0xffff
            val payload = ByteArray(bytes.size - HEADER)
            b.get(payload)
            return Packet(type, id, ttl, origin, seq, payload)
        }

        /** Gabungkan beberapa frame Opus: [panjang 2][data]... */
        fun packFrames(frames: List<ByteArray>): ByteArray {
            val b = ByteBuffer.allocate(frames.sumOf { it.size + 2 })
            for (f in frames) {
                b.putShort(f.size.toShort())
                b.put(f)
            }
            return b.array()
        }

        fun unpackFrames(data: ByteArray): List<ByteArray> {
            val out = ArrayList<ByteArray>(2)
            val b = ByteBuffer.wrap(data)
            while (b.remaining() >= 2) {
                val len = b.short.toInt() and 0xffff
                if (len > b.remaining()) break
                val f = ByteArray(len)
                b.get(f)
                out.add(f)
            }
            return out
        }
    }
}
