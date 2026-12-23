package id.ht.offline.chat

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

enum class ChatKind { TEXT, IMAGE, VIDEO }

/**
 * Satu pesan chat seperti yang dikirim lewat jaringan.
 * Untuk gambar/video, isi file-nya dikirim terpisah dalam [chunks] potongan (MEDIA_CHUNK).
 */
class ChatMessage(
    val id: Long,
    val origin: Int,
    val name: String,
    /** Jam HP pengirim (milidetik epoch). */
    val time: Long,
    val kind: ChatKind,
    val text: String,
    val size: Int = 0,
    val chunks: Int = 0,
    val durationMs: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    /** Pratinjau kecil (JPEG), supaya gambar/video langsung terlihat sebelum file aslinya sampai. */
    val thumb: ByteArray? = null,
) {
    fun encode(): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { o ->
            o.writeLong(id)
            o.writeInt(origin)
            o.writeUTF(name)
            o.writeLong(time)
            o.writeByte(kind.ordinal)
            o.writeUTF(text)
            o.writeInt(size)
            o.writeInt(chunks)
            o.writeInt(durationMs)
            o.writeShort(width)
            o.writeShort(height)
            o.writeInt(thumb?.size ?: 0)
            thumb?.let { o.write(it) }
        }
        return bos.toByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): ChatMessage? = runCatching {
            DataInputStream(ByteArrayInputStream(bytes)).use { i ->
                val id = i.readLong()
                val origin = i.readInt()
                val name = i.readUTF()
                val time = i.readLong()
                val kind = ChatKind.entries[i.readUnsignedByte()]
                val text = i.readUTF()
                val size = i.readInt()
                val chunks = i.readInt()
                val duration = i.readInt()
                val w = i.readUnsignedShort()
                val h = i.readUnsignedShort()
                val tl = i.readInt()
                val thumb = if (tl > 0) ByteArray(tl).also { i.readFully(it) } else null
                ChatMessage(id, origin, name, time, kind, text, size, chunks, duration, w, h, thumb)
            }
        }.getOrNull()
    }
}

/** Satu baris chat untuk tampilan. */
data class ChatItem(
    val id: Long,
    val origin: Int,
    val name: String,
    val time: Long,
    val kind: ChatKind,
    val text: String,
    val mine: Boolean,
    val thumb: ByteArray?,
    /** Path file gambar/video, bila sudah lengkap. */
    val file: String?,
    /** 0..1: bagian file yang sudah diterima. */
    val progress: Float,
    val durationMs: Int,
    val width: Int,
    val height: Int,
    /** Ukuran file asli (byte). */
    val size: Int,
    /** File dibuang karena memori chat penuh. */
    val gone: Boolean = false,
    /** Pesan sendiri yang masih diolah (kompres gambar/video) sebelum dikirim. */
    val preparing: Boolean = false,
    /** Pesan sendiri gagal diolah. */
    val error: String? = null,
)

/** Status salin riwayat untuk pengguna yang baru masuk. */
data class ChatSync(val fromName: String, val received: Int, val total: Int, val done: Boolean)

data class ChatUiState(
    val items: List<ChatItem> = emptyList(),
    val unread: Int = 0,
    val sync: ChatSync? = null,
    /** Pesan masuk terakhir, untuk pemberitahuan singkat di layar HT. */
    val toast: ChatItem? = null,
)
