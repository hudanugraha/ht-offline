package id.ht.offline

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.core.content.ContextCompat
import id.ht.offline.data.Prefs
import id.ht.offline.data.TalkMode
import id.ht.offline.service.HtRuntime
import id.ht.offline.service.PttService
import id.ht.offline.ui.HtApp

class MainActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private var pendingChannel = 0

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val coarseOk = isGranted(Manifest.permission.ACCESS_COARSE_LOCATION)
            val denied = result.filterValues { !it }.keys
                .filter { it != Manifest.permission.POST_NOTIFICATIONS }
                // Lokasi "perkiraan" sudah cukup untuk Nearby.
                .filter { !(it == Manifest.permission.ACCESS_FINE_LOCATION && coarseOk) }
            if (denied.isEmpty()) {
                PttService.start(this, pendingChannel)
            } else {
                Toast.makeText(
                    this,
                    "Izin mic, perangkat sekitar, dan lokasi wajib untuk HT. Aktifkan di halaman izin aplikasi.",
                    Toast.LENGTH_LONG,
                ).show()
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        prefs = Prefs(this)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                HtApp(
                    prefs = prefs,
                    onJoin = ::join,
                    onChannelStep = ::stepChannel,
                    onLeave = { PttService.stop(this) },
                    onBatteryExemption = ::requestBatteryExemption,
                )
            }
        }
        // Setelah pertama kali diatur, langsung masuk ke channel terakhir setiap kali aplikasi dibuka.
        if (savedInstanceState == null && prefs.name.isNotBlank() && HtRuntime.engine == null) {
            join(prefs.channel)
        }
    }

    /** CH ▲ / CH ▼: pindah channel 1..16 (berputar). Service pamit dari channel lama lalu masuk yang baru. */
    private fun stepChannel(delta: Int) {
        val current = HtRuntime.state.value.channel.takeIf { it > 0 } ?: prefs.channel
        val next = (current - 1 + delta + 16) % 16 + 1
        prefs.channel = next
        join(next)
    }

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun join(channel: Int) {
        pendingChannel = channel
        // Android 11 ke bawah: pencarian Bluetooth hanya jalan bila Lokasi (GPS) menyala.
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R &&
            !getSystemService(LocationManager::class.java).isLocationEnabled
        ) {
            Toast.makeText(this, "Nyalakan Lokasi (GPS) dulu, lalu masuk channel lagi", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            return
        }
        val missing = requiredPermissions().filter { !isGranted(it) }
            .filter { !(it == Manifest.permission.ACCESS_FINE_LOCATION && isGranted(Manifest.permission.ACCESS_COARSE_LOCATION)) }
        if (missing.isEmpty()) PttService.start(this, channel)
        else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun requiredPermissions(): List<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        // Nearby Connections tetap memeriksa izin lokasi di semua versi Android (error 8034 bila tidak ada).
        add(Manifest.permission.ACCESS_COARSE_LOCATION)
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.NEARBY_WIFI_DEVICES)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Sudah diizinkan berjalan di latar belakang", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        )
    }

    // Tombol volume sebagai PTT, selama aplikasi terbuka di layar.
    private fun isPttKey(keyCode: Int) =
        (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) &&
            prefs.volumePtt && HtRuntime.engine != null &&
            HtRuntime.state.value.mode == TalkMode.PTT

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (isPttKey(keyCode)) {
            if (event.repeatCount == 0) HtRuntime.engine?.pttDown()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (isPttKey(keyCode)) {
            HtRuntime.engine?.pttUp()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
