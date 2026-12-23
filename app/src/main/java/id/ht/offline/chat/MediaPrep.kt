package id.ht.offline.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Mengecilkan gambar/video sebelum dikirim, karena jaringan tanpa internet ini lambat
 * (sering setara Bluetooth). Gambar: sisi panjang 1280 px. Video: maks 30 detik, 360p.
 */
object MediaPrep {
    class Prepared(val file: File, val thumb: ByteArray, val width: Int, val height: Int, val durationMs: Int = 0)

    private const val IMAGE_MAX = 1280
    private const val THUMB_MAX = 160
    const val VIDEO_MAX_MS = 30_000L
    private const val VIDEO_SHORT_SIDE = 360
    private const val VIDEO_BITRATE = 700_000
    private const val VIDEO_MAX_BYTES = 8L * 1024 * 1024

    /** Dipanggil di thread latar. */
    fun image(context: Context, uri: Uri, out: File): Prepared {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val s = info.size
            val scale = minOf(1f, IMAGE_MAX.toFloat() / max(s.width, s.height))
            decoder.setTargetSize((s.width * scale).roundToInt().coerceAtLeast(1), (s.height * scale).roundToInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // EXIF/rotasi sudah ditangani ImageDecoder
        }
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        val prepared = Prepared(out, thumbOf(bmp), bmp.width, bmp.height)
        bmp.recycle()
        return prepared
    }

    /** Video diolah Media3 Transformer di thread utama; [done] dipanggil di thread utama. */
    fun video(context: Context, uri: Uri, out: File, done: (Result<Prepared>) -> Unit) {
        val info = runCatching { probe(context, uri) }.getOrElse { done(Result.failure(it)); return }
        Handler(Looper.getMainLooper()).post {
            try {
                val item = MediaItem.Builder()
                    .setUri(uri)
                    .setClippingConfiguration(
                        MediaItem.ClippingConfiguration.Builder().setEndPositionMs(VIDEO_MAX_MS).build()
                    )
                    .build()
                val edited = EditedMediaItem.Builder(item)
                    .setEffects(Effects(listOf(), listOf(Presentation.createForShortSide(VIDEO_SHORT_SIDE))))
                    .build()
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(
                        DefaultEncoderFactory.Builder(context)
                            .setRequestedVideoEncoderSettings(
                                VideoEncoderSettings.Builder().setBitrate(VIDEO_BITRATE).build()
                            )
                            .build()
                    )
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (out.length() > VIDEO_MAX_BYTES) {
                                done(Result.failure(IllegalStateException("Video terlalu besar setelah dikompres")))
                            } else {
                                done(Result.success(info.copyWith(out)))
                            }
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) = done(Result.failure(exportException))
                    })
                    .build()
                transformer.start(edited, out.absolutePath)
            } catch (e: Exception) {
                done(Result.failure(e))
            }
        }
    }

    private class Probe(val thumb: ByteArray, val width: Int, val height: Int, val durationMs: Int) {
        fun copyWith(file: File) = Prepared(file, thumb, width, height, durationMs)
    }

    private fun probe(context: Context, uri: Uri): Probe {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(context, uri)
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rot == 90 || rot == 270) w = h.also { h = w }
            val frame = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: throw IllegalStateException("Video tidak bisa dibaca")
            val thumb = thumbOf(frame)
            frame.recycle()
            return Probe(thumb, w, h, minOf(duration, VIDEO_MAX_MS).toInt())
        } finally {
            r.release()
        }
    }

    /** Pratinjau kecil, sekitar 3–8 KB, ikut di paket pesan. */
    private fun thumbOf(bmp: Bitmap): ByteArray {
        val scale = minOf(1f, THUMB_MAX.toFloat() / max(bmp.width, bmp.height))
        val small = Bitmap.createScaledBitmap(
            bmp, (bmp.width * scale).roundToInt().coerceAtLeast(1), (bmp.height * scale).roundToInt().coerceAtLeast(1), true,
        )
        val bos = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 60, bos)
        if (small !== bmp) small.recycle()
        return bos.toByteArray()
    }
}
