package id.ht.offline.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import id.ht.offline.MainActivity
import id.ht.offline.R
import id.ht.offline.data.TalkMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Foreground Service dengan notifikasi tetap, supaya HT terus aktif saat layar mati
 * atau aplikasi ditinggal.
 */
class PttService : Service() {
    private var engine: HtEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var notifJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_MUTE) {
            engine?.toggleMute()
            return START_NOT_STICKY
        }
        val channel = intent?.getIntExtra(EXTRA_CHANNEL, 1) ?: 1
        createNotificationChannel()
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            buildNotification(NotifInfo(channel, 0, TalkMode.PTT, false)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )

        if (engine?.channel != channel) {
            engine?.stop()
            val e = HtEngine(this, channel)
            engine = e
            HtRuntime.engine = e
            e.start()
        }
        acquireLocks()
        notifJob?.cancel()
        notifJob = scope.launch {
            HtRuntime.state
                .map { NotifInfo(it.channel, it.members.size, it.mode, it.muted) }
                .distinctUntilChanged()
                .collect { info ->
                    if (info.channel > 0) getSystemService(NotificationManager::class.java)
                        .notify(NOTIF_ID, buildNotification(info))
                }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        HtRuntime.engine = null
        engine?.stop()
        engine = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wifiLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HtOffline:ptt")
                .apply { acquire() }
        }
        if (wifiLock == null) {
            wifiLock = getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "HtOffline:ptt")
                .apply { acquire() }
        }
    }

    private fun createNotificationChannel() {
        val ch = NotificationChannel(NOTIF_CHANNEL, "HT aktif", NotificationManager.IMPORTANCE_LOW)
        ch.setShowBadge(false)
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private data class NotifInfo(val channel: Int, val members: Int, val mode: TalkMode, val muted: Boolean)

    private fun buildNotification(info: NotifInfo): Notification {
        val (channel, members, mode, muted) = info
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val leave = PendingIntent.getService(
            this, 1,
            Intent(this, PttService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val people = if (members == 0) "Mencari HP lain…" else "$members terhubung"
        val text = if (mode == TalkMode.OPEN_MIC) {
            "Telepon · ${if (muted) "mic mati" else "mic aktif"} · $people"
        } else "PTT · $people"
        val builder = NotificationCompat.Builder(this, NOTIF_CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("HT · Channel $channel")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (mode == TalkMode.OPEN_MIC) {
            val mute = PendingIntent.getService(
                this, 2,
                Intent(this, PttService::class.java).setAction(ACTION_MUTE),
                PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, if (muted) "Nyalakan mic" else "Mute", mute)
        }
        return builder.addAction(0, "Keluar channel", leave).build()
    }

    companion object {
        private const val NOTIF_ID = 1
        private const val NOTIF_CHANNEL = "ht_active"
        private const val ACTION_STOP = "id.ht.offline.STOP"
        private const val ACTION_MUTE = "id.ht.offline.MUTE"
        private const val EXTRA_CHANNEL = "channel"

        fun start(context: Context, channel: Int) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PttService::class.java).putExtra(EXTRA_CHANNEL, channel),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PttService::class.java))
        }
    }
}
