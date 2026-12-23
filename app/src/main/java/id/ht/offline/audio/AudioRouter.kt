package id.ht.offline.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

enum class AudioRoute(val label: String) {
    SPEAKER("Loudspeaker"),
    EARPIECE("Earpiece"),
    WIRED("Headset kabel"),
    BLUETOOTH("Bluetooth / TWS"),
}

/** Mengatur ke mana suara keluar (dan mic mana yang dipakai) dalam mode komunikasi. */
class AudioRouter(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private var callback: AudioDeviceCallback? = null

    fun begin() {
        am.mode = AudioManager.MODE_IN_COMMUNICATION
    }

    fun listen(onChange: () -> Unit) {
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = onChange()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = onChange()
        }
        am.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper()))
        callback = cb
    }

    fun available(): List<AudioRoute> {
        val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.map { it.type }
        } else {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type } +
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
        }
        val routes = types.mapNotNull { routeOf(it) }.toSet() + AudioRoute.SPEAKER
        return AudioRoute.entries.filter { it in routes }
    }

    /** @return false bila perangkat itu sedang tidak tersedia. */
    fun apply(route: AudioRoute): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dev = am.availableCommunicationDevices.firstOrNull { routeOf(it.type) == route }
                ?: return false
            return am.setCommunicationDevice(dev)
        }
        @Suppress("DEPRECATION")
        when (route) {
            AudioRoute.SPEAKER -> {
                am.stopBluetoothSco()
                am.isBluetoothScoOn = false
                am.isSpeakerphoneOn = true
            }
            AudioRoute.BLUETOOTH -> {
                if (AudioRoute.BLUETOOTH !in available()) return false
                am.isSpeakerphoneOn = false
                am.startBluetoothSco()
                am.isBluetoothScoOn = true
            }
            AudioRoute.EARPIECE, AudioRoute.WIRED -> {
                am.stopBluetoothSco()
                am.isBluetoothScoOn = false
                am.isSpeakerphoneOn = false
            }
        }
        return true
    }

    /** Nama TWS/headset Bluetooth yang tersambung, bila ada. */
    fun bluetoothName(): String? {
        val devices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices
        } else {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        }
        return devices.firstOrNull { routeOf(it.type) == AudioRoute.BLUETOOTH }
            ?.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun builtinMic(): AudioDeviceInfo? =
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }

    fun end() {
        callback?.let { am.unregisterAudioDeviceCallback(it) }
        callback = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            run {
                am.stopBluetoothSco()
                am.isBluetoothScoOn = false
                am.isSpeakerphoneOn = false
            }
        }
        am.mode = AudioManager.MODE_NORMAL
    }

    private fun routeOf(type: Int): AudioRoute? = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioRoute.SPEAKER
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> AudioRoute.EARPIECE
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET -> AudioRoute.WIRED
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET -> AudioRoute.BLUETOOTH
        else -> null
    }
}
