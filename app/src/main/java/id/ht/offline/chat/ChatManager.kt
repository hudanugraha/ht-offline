package id.ht.offline.chat

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import id.ht.offline.protocol.Packet
import id.ht.offline.protocol.PacketType
import id.ht.offline.transport.NearbyTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.BitSet
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Jembatan chat ke UI. */
object ChatRuntime {
    val state = MutableStateFlow(ChatUiState())
    /** true selama jendela chat terbuka (pesan baru tidak dihitung "belum dibaca"). */
    @Volatile var open = false
}

/**
 * Chat sementara per channel.
 *
 * - Setiap HP menyimpan salinan semua pesan selama ia ada di channel, jadi riwayat tetap ada
 *   walau pengirim aslinya sudah keluar. Semua dihapus saat keluar channel.
 * - Saat tersambung dengan tetangga baru, kedua HP saling bertukar daftar pesan (CHAT_SYNC)
 *   dan mengirim yang belum dimiliki lawannya. Inilah cara pengguna baru mendapat riwayat.
 * - Gambar/video dikirim dalam potongan 30 KB dengan jeda, dan diperlambat saat ada yang
 *   bicara, supaya suara HT tetap lancar.
 */
class ChatManager(
    context: Context,
    channel: Int,
    private val myId: Int,
    private val myName: String,
    private val transport: NearbyTransport,
    private val audioBusy: () -> Boolean,
    private val directPeers: () -> List<String>,
) {
    private val app = context.applicationContext
    private val dir = File(app.cacheDir, "chat/ch$channel").apply { deleteRecursively(); mkdirs() }

    private class Media(val file: File, val total: Int) {
        val received = BitSet(total)
        var complete = false
        var gone = false
        var lastProgress = SystemClock.elapsedRealtime()
    }

    // Semua data di bawah hanya disentuh dari thread [work].
    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "ht-chat") }
    private val messages = LinkedHashMap<Long, ChatMessage>()
    private val media = HashMap<Long, Media>()
    private val local = LinkedHashMap<Long, ChatItem>() // pesan sendiri yang sedang diolah / gagal
    private var unread = 0
    private var sync: ChatSync? = null
    private var syncLast = 0L
    private var toast: ChatItem? = null
    private var reqTurn = 0

    // Antrean kirim: pesan & permintaan didahulukan, potongan file diberi jeda.
    private class Out(val packet: Packet, val to: String?)
    private val high = LinkedBlockingDeque<Out>()
    private val low = LinkedBlockingDeque<Out>()
    @Volatile private var running = true
    private val sender = Thread({ sendLoop() }, "ht-chat-tx").apply { start() }

    init {
        ChatRuntime.state.value = ChatUiState()
        work.scheduleWithFixedDelay({ safe { checkStalled() } }, 5, 5, TimeUnit.SECONDS)
    }

    fun stop() {
        running = false
        sender.interrupt()
        work.shutdownNow()
        dir.deleteRecursively()
        ChatRuntime.state.value = ChatUiState()
    }

    // ---------------------------------------------------------------- kirim dari UI

    fun sendText(text: String) = work.execute {
        val t = text.trim().take(MAX_TEXT)
        if (t.isEmpty()) return@execute
        val msg = ChatMessage(newId(), myId, myName, System.currentTimeMillis(), ChatKind.TEXT, t)
        addMessage(msg, fromSync = false)
        high.add(Out(Packet.create(PacketType.CHAT_MSG, myId, payload = msg.encode()), null))
    }

    /** Gambar atau video: dikompres dulu (di latar), lalu dikirim. */
    fun sendMedia(uri: Uri, kind: ChatKind) {
        val id = newId()
        val out = File(dir, "$id.${if (kind == ChatKind.VIDEO) "mp4" else "jpg"}")
        val placeholder = ChatItem(
            id, myId, myName, System.currentTimeMillis(), kind, "", mine = true, thumb = null, file = null,
            progress = 0f, durationMs = 0, width = 0, height = 0, size = 0, preparing = true,
        )
        work.execute { local[id] = placeholder; publish() }
        val done = { result: Result<MediaPrep.Prepared> ->
            work.execute {
                result.onSuccess { p -> publishOwnMedia(id, kind, p) }
                    .onFailure { e ->
                        Log.w(TAG, "olah media gagal", e)
                        out.delete()
                        local[id] = placeholder.copy(preparing = false, error = e.message ?: "gagal diolah")
                        publish()
                    }
            }
        }
        if (kind == ChatKind.VIDEO) MediaPrep.video(app, uri, out, done)
        else Thread({ done(runCatching { MediaPrep.image(app, uri, out) }) }, "ht-img").start()
    }

    fun dismissFailed(id: Long) = work.execute { local.remove(id); publish() }

    private fun publishOwnMedia(id: Long, kind: ChatKind, p: MediaPrep.Prepared) {
        local.remove(id)
        val size = p.file.length().toInt()
        val chunks = (size + CHUNK - 1) / CHUNK
        val msg = ChatMessage(
            id, myId, myName, System.currentTimeMillis(), kind, "", size, chunks, p.durationMs, p.width, p.height, p.thumb,
        )
        val m = Media(p.file, chunks).apply { received.set(0, chunks); complete = true }
        media[id] = m
        addMessage(msg, fromSync = false)
        high.add(Out(Packet.create(PacketType.CHAT_MSG, myId, payload = msg.encode()), null))
        for (i in 0 until chunks) low.add(Out(chunkPacket(msg, m, i, ttl = Packet.DEFAULT_TTL) ?: continue, null))
        enforceLimit(keep = id)
    }

    fun markRead() = work.execute {
        unread = 0
        publish()
    }

    fun clearToast() = work.execute {
        toast = null
        publish()
    }

    // ---------------------------------------------------------------- jaringan

    fun onPacket(packet: Packet, from: String) = work.execute { safe { handle(packet, from) } }

    /** Tetangga baru tersambung: tukar daftar pesan. */
    fun onPeerConnected(endpoint: String) = work.execute {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { o ->
            o.writeInt(messages.size)
            for (m in messages.values) {
                o.writeLong(m.id)
                o.writeBoolean(m.kind == ChatKind.TEXT || media[m.id]?.complete == true)
            }
        }
        high.add(Out(Packet.create(PacketType.CHAT_SYNC, myId, payload = bos.toByteArray(), ttl = 1), endpoint))
    }

    private fun handle(p: Packet, from: String) {
        when (p.type) {
            PacketType.CHAT_MSG -> {
                val msg = ChatMessage.decode(p.payload) ?: return
                if (messages.containsKey(msg.id)) return
                if (msg.kind != ChatKind.TEXT && msg.chunks > 0) {
                    media[msg.id] = Media(File(dir, "${msg.id}.${if (msg.kind == ChatKind.VIDEO) "mp4" else "jpg"}"), msg.chunks)
                }
                val fromSync = p.seq == 1
                addMessage(msg, fromSync)
                if (fromSync) sync?.let {
                    sync = it.copy(received = it.received + 1, done = it.received + 1 >= it.total)
                    syncLast = SystemClock.elapsedRealtime()
                    publish()
                }
            }
            PacketType.CHAT_SYNC -> answerSync(p.payload, from)
            PacketType.CHAT_SYNC_INFO -> {
                val b = ByteBuffer.wrap(p.payload)
                val total = b.int
                val name = String(p.payload, 4, p.payload.size - 4, Charsets.UTF_8)
                // Banner hanya untuk yang baru masuk (riwayatnya masih kosong).
                if (total > 0 && sync == null && messages.isEmpty()) {
                    sync = ChatSync(name, 0, total, done = false)
                    syncLast = SystemClock.elapsedRealtime()
                    publish()
                }
            }
            PacketType.MEDIA_CHUNK -> receiveChunk(p.payload)
            PacketType.MEDIA_REQ -> {
                val b = ByteBuffer.wrap(p.payload)
                val id = b.long
                val msg = messages[id] ?: return
                val m = media[id] ?: return
                val n = b.short.toInt() and 0xffff
                repeat(n) {
                    val i = b.short.toInt() and 0xffff
                    if (m.received[i]) chunkPacket(msg, m, i, ttl = 1)?.let { low.add(Out(it, from)) }
                }
            }
        }
    }

    private fun answerSync(payload: ByteArray, to: String) {
        val b = ByteBuffer.wrap(payload)
        val theirs = HashMap<Long, Boolean>()
        repeat(b.int) { theirs[b.long] = b.get() != 0.toByte() }
        val missing = messages.values.filter { it.id !in theirs }
        val info = ByteBuffer.allocate(4).putInt(missing.size).array() + myName.toByteArray(Charsets.UTF_8)
        high.add(Out(Packet.create(PacketType.CHAT_SYNC_INFO, myId, payload = info, ttl = 1), to))
        for (m in missing) high.add(Out(Packet.create(PacketType.CHAT_MSG, myId, seq = 1, payload = m.encode(), ttl = 1), to))
        // Isi file: yang belum mereka punya lengkap dan kita punya lengkap.
        for (msg in messages.values) {
            val m = media[msg.id] ?: continue
            if (!m.complete || theirs[msg.id] == true) continue
            for (i in 0 until m.total) chunkPacket(msg, m, i, ttl = 1)?.let { low.add(Out(it, to)) }
        }
    }

    private fun receiveChunk(payload: ByteArray) {
        val b = ByteBuffer.wrap(payload)
        val id = b.long
        val index = b.int
        val m = media[id] ?: return
        if (m.complete || m.gone || index !in 0 until m.total || m.received[index]) return
        val data = ByteArray(b.remaining()).also { b.get(it) }
        RandomAccessFile(m.file, "rw").use { f ->
            f.seek(index.toLong() * CHUNK)
            f.write(data)
        }
        m.received.set(index)
        m.lastProgress = SystemClock.elapsedRealtime()
        if (m.received.cardinality() == m.total) {
            m.complete = true
            enforceLimit(keep = id)
        }
        publish()
    }

    /** Potongan yang macet > 10 detik: minta ulang ke tetangga langsung secara bergiliran. */
    private fun checkStalled() {
        val now = SystemClock.elapsedRealtime()
        if (sync?.done == false && now - syncLast > 10_000) {
            sync = sync?.copy(done = true)
            publish()
        }
        val peers = directPeers()
        if (peers.isEmpty()) return
        for ((id, m) in media) {
            if (m.complete || m.gone || now - m.lastProgress < 10_000) continue
            val missing = (0 until m.total).filter { !m.received[it] }.take(64)
            val b = ByteBuffer.allocate(8 + 2 + missing.size * 2).putLong(id).putShort(missing.size.toShort())
            missing.forEach { b.putShort(it.toShort()) }
            val to = peers[reqTurn++ % peers.size]
            high.add(Out(Packet.create(PacketType.MEDIA_REQ, myId, payload = b.array(), ttl = 1), to))
            m.lastProgress = now
        }
    }

    private fun chunkPacket(msg: ChatMessage, m: Media, index: Int, ttl: Int): Packet? {
        if (m.gone || !m.file.exists()) return null
        val start = index.toLong() * CHUNK
        val len = minOf(CHUNK.toLong(), msg.size - start).toInt()
        if (len <= 0) return null
        val data = ByteArray(len)
        RandomAccessFile(m.file, "r").use { f ->
            f.seek(start)
            f.readFully(data)
        }
        val payload = ByteBuffer.allocate(12 + len).putLong(msg.id).putInt(index).put(data).array()
        return Packet.create(PacketType.MEDIA_CHUNK, myId, payload = payload, ttl = ttl)
    }

    // ---------------------------------------------------------------- penyimpanan

    private fun addMessage(msg: ChatMessage, fromSync: Boolean) {
        messages[msg.id] = msg
        if (msg.origin != myId && !fromSync) {
            if (!ChatRuntime.open) {
                unread++
                toast = toItem(msg)
            }
        }
        publish()
    }

    /** Batas memori: bila file chat > [MAX_BYTES], buang file paling lama (teks tidak pernah dibuang). */
    private fun enforceLimit(keep: Long) {
        var total = media.values.filter { !it.gone }.sumOf { it.file.length() }
        if (total <= MAX_BYTES) return
        val oldest = messages.values.filter { media[it.id]?.gone == false && it.id != keep }.sortedBy { it.time }
        for (msg in oldest) {
            if (total <= MAX_BYTES) break
            val m = media[msg.id] ?: continue
            total -= m.file.length()
            m.file.delete()
            m.gone = true
            m.complete = false
        }
    }

    private fun toItem(msg: ChatMessage): ChatItem {
        val m = media[msg.id]
        return ChatItem(
            id = msg.id, origin = msg.origin, name = msg.name, time = msg.time, kind = msg.kind, text = msg.text,
            mine = msg.origin == myId, thumb = msg.thumb,
            file = if (m?.complete == true) m.file.absolutePath else null,
            progress = when {
                msg.kind == ChatKind.TEXT -> 1f
                m == null || m.total == 0 -> 0f
                else -> m.received.cardinality().toFloat() / m.total
            },
            durationMs = msg.durationMs, width = msg.width, height = msg.height, size = msg.size,
            gone = m?.gone == true,
        )
    }

    private fun publish() {
        val items = (messages.values.map { toItem(it) } + local.values).sortedWith(compareBy({ it.time }, { it.id }))
        ChatRuntime.state.value = ChatUiState(items, unread, sync, toast)
    }

    // ---------------------------------------------------------------- pengiriman berjeda

    private fun sendLoop() {
        while (running) {
            try {
                val next = high.pollFirst() ?: low.poll(200, TimeUnit.MILLISECONDS) ?: continue
                if (next.packet.type != PacketType.MEDIA_CHUNK) {
                    if (next.to == null) transport.send(next.packet) else transport.sendTo(next.to, next.packet)
                    continue
                }
                // Potongan file: kirim secepat jalur sanggup, tapi jangan menumpuk antrean di Nearby.
                // Sepi: boleh beberapa potongan sekaligus di jalan. Ada yang bicara: satu per satu dan diberi
                // jeda, supaya paket suara tidak tertahan di belakang potongan file.
                val busy = audioBusy()
                waitWindow(if (busy) 1 else WINDOW)
                inFlight.incrementAndGet()
                transport.sendTracked(next.packet, next.to) {
                    inFlight.updateAndGet { maxOf(0, it - 1) }
                    synchronized(flight) { flight.notifyAll() }
                }
                if (busy) Thread.sleep(250)
            } catch (_: InterruptedException) {
                return
            } catch (e: Exception) {
                Log.w(TAG, "kirim chat gagal", e)
            }
        }
    }

    private val inFlight = AtomicInteger(0)
    private val flight = Object()

    /** Tunggu sampai potongan yang masih di jalan kurang dari [max]. Maks 4 detik, jaga-jaga konfirmasi hilang. */
    private fun waitWindow(max: Int) {
        val deadline = SystemClock.elapsedRealtime() + 4000
        synchronized(flight) {
            while (inFlight.get() >= max) {
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) {
                    inFlight.set(0)
                    return
                }
                flight.wait(minOf(left, 100))
            }
        }
    }

    private fun newId() = (myId.toLong() shl 32) or (Random.nextInt().toLong() and 0xffffffffL)

    private inline fun safe(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "chat", e)
        }
    }

    companion object {
        private const val TAG = "HtChat"
        const val CHUNK = 30_000
        /** Potongan file yang boleh sekaligus di jalan saat tidak ada yang bicara. */
        private const val WINDOW = 3
        const val MAX_TEXT = 2000
        const val MAX_BYTES = 200L * 1024 * 1024
    }
}
