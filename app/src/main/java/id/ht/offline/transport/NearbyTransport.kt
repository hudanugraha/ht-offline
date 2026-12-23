package id.ht.offline.transport

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import id.ht.offline.protocol.Packet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Mesh lewat Google Nearby Connections (P2P_CLUSTER).
 * Setiap HP mengiklankan diri dan mencari HP lain sekaligus, menyambung ke semua
 * HP di channel yang sama, dan meneruskan (relay) paket yang belum pernah dilihat.
 */
class NearbyTransport(
    context: Context,
    private val myId: Int,
    myName: String,
    private val channel: Int,
    private val listener: Listener,
) {
    interface Listener {
        /** Dipanggil di thread worker. */
        fun onPacket(packet: Packet, fromEndpoint: String)
        fun onPeersChanged(direct: Map<String, PeerInfo>)
        fun onStatus(message: String)
    }

    data class PeerInfo(val channel: Int, val id: Int, val name: String)

    private val client = Nearby.getConnectionsClient(context)
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "ht-net") }
    private val localInfo = encodeInfo(PeerInfo(channel, myId, myName))

    private val discovered = ConcurrentHashMap<String, PeerInfo>()
    private val incoming = ConcurrentHashMap<String, PeerInfo>()
    private val pending = ConcurrentHashMap.newKeySet<String>()
    private val connected = ConcurrentHashMap<String, PeerInfo>()

    private val seen = object : LinkedHashMap<Long, Boolean>(4096, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Boolean>?) = size > 4096
    }

    @Volatile private var running = false
    private var advertising = false
    private var discovering = false
    private var advFails = 0
    private var discFails = 0

    fun start() {
        running = true
        // Bersihkan sisa sesi sebelumnya; sisa iklan/pencarian yang masih jalan bisa memicu radio error.
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        // Mulai berurutan (iklan dulu, lalu cari): di sebagian HP, keduanya sekaligus membuat radio bentrok.
        main.postDelayed({ startAdvertising() }, 500)
    }

    fun stop() {
        running = false
        advertising = false
        discovering = false
        main.removeCallbacksAndMessages(null)
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        connected.clear()
        pending.clear()
        tracked.clear()
        discovered.clear()
        worker.shutdownNow()
    }

    /** Kirim paket buatan sendiri ke semua tetangga langsung. */
    fun send(packet: Packet) {
        synchronized(seen) { seen[packet.msgId] = true }
        sendRaw(packet.encode(), exclude = null)
    }

    /** Kirim ke satu tetangga langsung saja. */
    fun sendTo(endpointId: String, packet: Packet) {
        synchronized(seen) { seen[packet.msgId] = true }
        if (!connected.containsKey(endpointId)) return
        client.sendPayload(endpointId, Payload.fromBytes(packet.encode()))
            .addOnFailureListener { Log.w(TAG, "sendPayload gagal: ${it.message}") }
    }

    /** Paket yang sedang dikirim dan ditunggu konfirmasinya: payloadId → (sisa tujuan, selesai). */
    private class Tracked(var remaining: Int, val done: () -> Unit)
    private val tracked = ConcurrentHashMap<Long, Tracked>()

    /**
     * Kirim lalu panggil [done] setelah Nearby selesai mengirim ke semua tujuan (berhasil atau gagal).
     * Dipakai untuk potongan file, supaya kecepatan kirim mengikuti kecepatan jalur yang sebenarnya.
     */
    fun sendTracked(packet: Packet, to: String?, done: () -> Unit) {
        synchronized(seen) { seen[packet.msgId] = true }
        val targets = if (to != null) listOf(to).filter { connected.containsKey(it) } else connected.keys.toList()
        if (targets.isEmpty()) {
            done()
            return
        }
        val payload = Payload.fromBytes(packet.encode())
        tracked[payload.id] = Tracked(targets.size, done)
        client.sendPayload(targets, payload)
            .addOnFailureListener {
                Log.w(TAG, "sendPayload gagal: ${it.message}")
                tracked.remove(payload.id)?.done?.invoke()
            }
    }

    private fun sendRaw(bytes: ByteArray, exclude: String?) {
        val targets = connected.keys.filter { it != exclude }
        if (targets.isEmpty()) return
        client.sendPayload(targets, Payload.fromBytes(bytes))
            .addOnFailureListener { Log.w(TAG, "sendPayload gagal: ${it.message}") }
    }

    // ---------------------------------------------------------------- advertise / discover

    private fun startAdvertising() {
        if (!running || advertising) return
        val opts = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startAdvertising(localInfo, SERVICE_ID, lifecycle, opts)
            .addOnSuccessListener {
                advertising = true
                if (advFails > 0) listener.onStatus("")
                advFails = 0
                main.postDelayed({ startDiscovery() }, 300)
            }
            .addOnFailureListener { e ->
                val code = statusCode(e)
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING) {
                    advertising = true
                    startDiscovery()
                    return@addOnFailureListener
                }
                advFails++
                Log.w(TAG, "startAdvertising gagal ($advFails): ${e.message}")
                listener.onStatus(explain("mengiklankan diri", code, e))
                // Tetap cari HP lain walau gagal mengiklankan diri.
                main.postDelayed({ startDiscovery() }, 300)
                if (isPermissionError(code, e)) return@addOnFailureListener
                if (code == ConnectionsStatusCodes.STATUS_RADIO_ERROR && advFails % 3 == 0) resetRadio()
                main.postDelayed({ startAdvertising() }, backoff(advFails))
            }
    }

    private fun startDiscovery() {
        if (!running || discovering) return
        val opts = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        client.startDiscovery(SERVICE_ID, discovery, opts)
            .addOnSuccessListener {
                discovering = true
                if (discFails > 0) listener.onStatus("")
                discFails = 0
            }
            .addOnFailureListener { e ->
                val code = statusCode(e)
                if (code == ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) {
                    discovering = true
                    return@addOnFailureListener
                }
                discFails++
                Log.w(TAG, "startDiscovery gagal ($discFails): ${e.message}")
                listener.onStatus(explain("mencari HP lain", code, e))
                if (isPermissionError(code, e)) return@addOnFailureListener
                if (code == ConnectionsStatusCodes.STATUS_RADIO_ERROR && discFails % 3 == 0) resetRadio()
                main.postDelayed({ startDiscovery() }, backoff(discFails))
            }
    }

    /** Hentikan iklan dan pencarian supaya Nearby melepas radio, lalu biarkan retry memulai lagi. */
    private fun resetRadio() {
        Log.w(TAG, "Reset radio Nearby")
        client.stopAdvertising()
        client.stopDiscovery()
        advertising = false
        discovering = false
    }

    private fun backoff(fails: Int) = minOf(30_000L, 2_000L * fails)

    private fun statusCode(e: Exception) = (e as? ApiException)?.statusCode ?: -1

    private fun isPermissionError(code: Int, e: Exception) =
        code in 8030..8039 || e.message?.contains("MISSING_PERMISSION") == true

    private fun explain(action: String, code: Int, e: Exception): String = when {
        isPermissionError(code, e) ->
            "Izin belum lengkap ($code). Keluar channel lalu masuk lagi untuk memberi izin, " +
                "atau buka Pengaturan > Aplikasi > HT Di jalan > Izin, lalu izinkan Lokasi dan Perangkat sekitar."
        code == ConnectionsStatusCodes.STATUS_RADIO_ERROR ->
            "Radio Bluetooth/Wi-Fi bermasalah saat $action (8007). Mencoba ulang… " +
                "Bila terus muncul: matikan hotspot, lalu matikan dan nyalakan lagi Bluetooth."
        else -> "Gagal $action: ${e.message}"
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            val peer = decodeInfo(info.endpointInfo) ?: return
            if (peer.channel != channel || peer.id == myId) return
            discovered[endpointId] = peer
            // Hanya HP dengan ID lebih kecil yang memulai, supaya tidak ada koneksi ganda.
            // HP lain tetap mencoba setelah jeda, jaga-jaga kalau lawannya tidak melihat kita.
            if (myId < peer.id) connectTo(endpointId)
            else main.postDelayed({ connectTo(endpointId) }, 6000)
        }

        override fun onEndpointLost(endpointId: String) {
            discovered.remove(endpointId)
        }
    }

    private fun connectTo(endpointId: String) {
        if (!running || !discovered.containsKey(endpointId)) return
        if (connected.containsKey(endpointId) || !pending.add(endpointId)) return
        client.requestConnection(localInfo, endpointId, lifecycle)
            .addOnFailureListener {
                pending.remove(endpointId)
                Log.d(TAG, "requestConnection $endpointId gagal: ${it.message}")
                scheduleRetry(endpointId)
            }
    }

    private fun scheduleRetry(endpointId: String) {
        main.postDelayed({ connectTo(endpointId) }, 3000L + (0..2000).random())
    }

    // ---------------------------------------------------------------- koneksi

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            val peer = decodeInfo(info.endpointInfo)
            if (peer == null || peer.channel != channel) {
                client.rejectConnection(endpointId)
                return
            }
            pending.add(endpointId)
            incoming[endpointId] = peer
            // Prototipe: terima otomatis tanpa dialog.
            client.acceptConnection(endpointId, payloads)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            pending.remove(endpointId)
            val peer = incoming.remove(endpointId) ?: discovered[endpointId]
            if (result.status.isSuccess && peer != null) {
                connected[endpointId] = peer
                notifyPeers()
            } else {
                scheduleRetry(endpointId)
            }
        }

        override fun onDisconnected(endpointId: String) {
            connected.remove(endpointId)
            notifyPeers()
            scheduleRetry(endpointId)
        }
    }

    private fun notifyPeers() = listener.onPeersChanged(HashMap(connected))

    // ---------------------------------------------------------------- data + relay

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            if (!running) return
            worker.execute { handleIncoming(bytes, endpointId) }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            if (update.status == PayloadTransferUpdate.Status.IN_PROGRESS) return
            val t = tracked[update.payloadId] ?: return
            val finished = synchronized(t) { --t.remaining <= 0 }
            if (finished && tracked.remove(update.payloadId) != null) t.done()
        }
    }

    private fun handleIncoming(bytes: ByteArray, from: String) {
        val packet = Packet.decode(bytes) ?: return
        if (packet.origin == myId) return
        synchronized(seen) {
            if (seen.containsKey(packet.msgId)) return
            seen[packet.msgId] = true
        }
        listener.onPacket(packet, from)
        if (packet.ttl > 1) {
            val copy = bytes.copyOf()
            copy[Packet.TTL_OFFSET] = (packet.ttl - 1).toByte()
            sendRaw(copy, exclude = from)
        }
    }

    companion object {
        private const val TAG = "HtNearby"
        private const val SERVICE_ID = "id.ht.offline"

        fun encodeInfo(p: PeerInfo): ByteArray =
            "HT1|${p.channel}|${p.id}|${p.name.replace("|", "")}".toByteArray(Charsets.UTF_8)

        fun decodeInfo(bytes: ByteArray?): PeerInfo? {
            val parts = bytes?.toString(Charsets.UTF_8)?.split('|', limit = 4) ?: return null
            if (parts.size != 4 || parts[0] != "HT1") return null
            val ch = parts[1].toIntOrNull() ?: return null
            val id = parts[2].toIntOrNull() ?: return null
            return PeerInfo(ch, id, parts[3])
        }
    }
}
