package id.ht.offline.data

import android.content.Context
import id.ht.offline.audio.AudioRoute
import java.io.File
import kotlin.random.Random

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("ht", Context.MODE_PRIVATE)
    private val avatarFile = File(context.filesDir, "avatar.jpg")

    /** Foto avatar (JPEG persegi kecil), disimpan seperti nama. null = tanpa foto. */
    var avatar: ByteArray?
        get() = avatarFile.takeIf { it.exists() }?.readBytes()
        set(v) {
            if (v == null) avatarFile.delete() else avatarFile.writeBytes(v)
        }

    /** ID acak per instalasi, dipakai untuk identitas di jaringan. */
    val myId: Int
        get() {
            var id = sp.getInt("id", 0)
            if (id == 0) {
                id = Random.nextInt(1, Int.MAX_VALUE)
                sp.edit().putInt("id", id).apply()
            }
            return id
        }

    var name: String
        get() = sp.getString("name", "") ?: ""
        set(v) = sp.edit().putString("name", v.trim().take(20)).apply()

    var channel: Int
        get() = sp.getInt("channel", 1)
        set(v) = sp.edit().putInt("channel", v).apply()

    var route: AudioRoute
        get() = runCatching { AudioRoute.valueOf(sp.getString("route", null)!!) }
            .getOrDefault(AudioRoute.SPEAKER)
        set(v) = sp.edit().putString("route", v.name).apply()

    var phoneMic: Boolean
        get() = sp.getBoolean("phoneMic", false)
        set(v) = sp.edit().putBoolean("phoneMic", v).apply()

    var volumePtt: Boolean
        get() = sp.getBoolean("volumePtt", true)
        set(v) = sp.edit().putBoolean("volumePtt", v).apply()

    /** Tombol play/pause di TWS mengganti mode PTT ↔ Telepon. */
    var twsModeButton: Boolean
        get() = sp.getBoolean("twsModeButton", true)
        set(v) = sp.edit().putBoolean("twsModeButton", v).apply()

    /** Suara "Push To Talk aktif" / "Open Mic aktif" saat mode berganti ketika memakai TWS. */
    var modeVoice: Boolean
        get() = sp.getBoolean("modeVoice", true)
        set(v) = sp.edit().putBoolean("modeVoice", v).apply()

    var rogerBeep: Boolean
        get() = sp.getBoolean("rogerBeep", true)
        set(v) = sp.edit().putBoolean("rogerBeep", v).apply()

    var mode: TalkMode
        get() = runCatching { TalkMode.valueOf(sp.getString("mode", null)!!) }
            .getOrDefault(TalkMode.PTT)
        set(v) = sp.edit().putString("mode", v.name).apply()
}

enum class TalkMode(val label: String) {
    PTT("PTT"),
    OPEN_MIC("Telepon"),
}
