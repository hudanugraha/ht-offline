package id.ht.offline.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.math.min
import kotlin.math.roundToInt

object Avatar {
    /** Sisi foto avatar (px). Kecil supaya cepat terkirim (±5 KB). */
    private const val SIZE = 128

    /** Ambil foto dari galeri, potong persegi di tengah, kecilkan. Panggil di thread latar. */
    fun fromUri(context: Context, uri: Uri): ByteArray {
        val src = ImageDecoder.createSource(context.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val s = info.size
            // Sisi pendek kira-kira 2x ukuran akhir, cukup tajam dan hemat memori.
            val scale = min(1f, SIZE * 2f / min(s.width, s.height))
            decoder.setTargetSize((s.width * scale).roundToInt().coerceAtLeast(1), (s.height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val side = min(bmp.width, bmp.height)
        val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val small = Bitmap.createScaledBitmap(square, SIZE, SIZE, true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
    }

    /** Sidik foto; 0 = tanpa foto. */
    fun hash(bytes: ByteArray?): Int {
        if (bytes == null) return 0
        val crc = CRC32().apply { update(bytes) }.value.toInt()
        return if (crc == 0) 1 else crc
    }
}
