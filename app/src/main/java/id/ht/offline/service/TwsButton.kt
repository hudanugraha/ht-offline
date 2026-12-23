package id.ht.offline.service

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent

/**
 * Menangkap tombol play/pause TWS lewat MediaSession.
 *
 * Android mengirim tombol media ke aplikasi yang terakhir memutar media. Karena itu, saat aktif,
 * kita memutar hening sesaat sebagai "media" supaya tombolnya diarahkan ke sini.
 *
 * Catatan: sebagian TWS, saat sedang dalam mode panggilan (HFP), mengirim tekanan sebagai
 * perintah angkat/tutup telepon, bukan play/pause. Tekanan seperti itu tidak bisa ditangkap.
 */
class TwsButton(context: Context, private val onToggle: () -> Unit) {
    private val session = MediaSession(context, "HtDiJalan")
    private var active = false
    private var lastPress = 0L

    init {
        session.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(intent: Intent): Boolean {
                @Suppress("DEPRECATION") // versi bertipe baru ada mulai Android 13
                val ev = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return false
                if (ev.action != KeyEvent.ACTION_DOWN || ev.repeatCount > 0) return true
                when (ev.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_HEADSETHOOK -> press()
                    else -> return false
                }
                return true
            }

            // Sebagian perangkat langsung memanggil ini, tanpa onMediaButtonEvent.
            override fun onPlay() = press()
            override fun onPause() = press()
        })
    }

    /** Satu tekanan = satu kali ganti mode; tekanan dobel dalam 600 ms diabaikan. */
    private fun press() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastPress < 600) return
        lastPress = now
        onToggle()
    }

    fun setActive(value: Boolean) {
        if (value == active) return
        active = value
        if (value) {
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE
                    )
                    .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                    .build()
            )
            session.isActive = true
            claimMediaButtons()
        } else {
            session.isActive = false
        }
    }

    fun release() {
        active = false
        session.release()
    }

    /** Putar 300 ms hening sebagai media, supaya Android menganggap kita pemutar media terakhir. */
    private fun claimMediaButtons() {
        Thread({
            runCatching {
                val rate = 48000
                val samples = rate * 3 / 10
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(samples * 2)
                    .build()
                track.write(ShortArray(samples), 0, samples)
                track.play()
                Thread.sleep(400)
                track.stop()
                track.release()
            }
        }, "ht-claim-media").start()
    }
}
