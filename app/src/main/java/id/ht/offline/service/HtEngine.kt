package id.ht.offline.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import id.ht.offline.R
import id.ht.offline.audio.AudioEngine
import id.ht.offline.chat.ChatManager
import id.ht.offline.audio.AudioRoute
import id.ht.offline.audio.AudioRouter
import id.ht.offline.audio.Tones
import id.ht.offline.data.Avatar
import id.ht.offline.data.Prefs
import id.ht.offline.data.TalkMode
import id.ht.offline.protocol.Packet
import id.ht.offline.protocol.PacketType
import id.ht.offline.transport.NearbyTransport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

data class MemberUi(
    val id: Int,
    val name: String,
    val direct: Boolean,
    val speaking: Boolean = false,
    /** null = belum diketahui (HP lama atau HELLO belum sampai). */
    val mode: TalkMode? = null,
    val muted: Boolean = false,
    /** Foto avatar (JPEG), bila sudah diterima. */
    val avatar: ByteArray? = null,
)

enum class NoticeKind { JOIN, LEAVE, LOST }

/** Pemberitahuan singkat masuk/keluar channel. [id] unik per kejadian. */
data class Notice(val kind: NoticeKind, val name: String, val id: Long)

data class HtUiState(
    val running: Boolean = false,
    val channel: Int = 0,
    val myName: String = "",
    val members: List<MemberUi> = emptyList(),
    /** Pemegang giliran PTT (untuk status "channel sibuk"). */
    val talker: String? = null,
    /** Semua yang sedang terdengar bicara (PTT maupun telepon). */
    val speakers: List<String> = emptyList(),
    val transmitting: Boolean = false,
    /** elapsedRealtime saat PTT mulai ditekan, untuk penghitung waktu bicara. */
    val txSince: Long = 0L,
    val notice: Notice? = null,
    val mode: TalkMode = TalkMode.PTT,
    val muted: Boolean = false,
    val selfSpeaking: Boolean = false,
    val status: String = "",
    val route: AudioRoute = AudioRoute.SPEAKER,
    val routes: List<AudioRoute> = listOf(AudioRoute.SPEAKER),
    /** Nama perangkat Bluetooth yang tersambung, misalnya "Galaxy Buds2". */
    val btName: String? = null,
    /** true = selalu pakai mic HP walau output-nya TWS/headset. */
    val phoneMic: Boolean = false,
    /** Pengaturan khusus TWS. */
    val twsModeButton: Boolean = true,
    val modeVoice: Boolean = true,
    val myAvatar: ByteArray? = null,
)

/** Jembatan sederhana antara service dan UI. */
object HtRuntime {
    val state = MutableStateFlow(HtUiState())
    @Volatile var engine: HtEngine? = null
}

/**
 * Koordinator: menghubungkan transport, audio, dan aturan bicara.
 *
 * Mode PTT, aturan giliran tanpa jam yang tersinkron:
 * - PTT ditolak (nada busy) bila pengguna PTT lain terdengar < 1,5 detik lalu.
 * - Bila dua orang mulai bersamaan, ID yang lebih kecil menang; yang lain berhenti otomatis.
 *
 * Mode telepon: mic terus aktif, suara hanya dikirim saat terdeteksi bicara, semua orang
 * bisa bicara bersamaan (dicampur di penerima), tidak ikut aturan giliran.
 */
class HtEngine(private val context: Context, val channel: Int) : NearbyTransport.Listener {
    private val prefs = Prefs(context)
    private val myId = prefs.myId
    private val myName = prefs.name.ifBlank { "HP-${myId % 1000}" }
    private val router = AudioRouter(context)
    private val audio = AudioEngine()
    private val transport = NearbyTransport(context, myId, myName, channel, this)
    private val main = Handler(Looper.getMainLooper())
    private val twsButton = TwsButton(context) { main.post { toggleModeFromTws() } }
    // Foto avatar: punya sendiri, dan milik orang lain (disimpan per ID, tetap ada walau mereka keluar-masuk).
    @Volatile private var myAvatar: ByteArray? = prefs.avatar
    @Volatile private var myAvatarHash = Avatar.hash(myAvatar)
    private val avatars = HashMap<Int, Pair<Int, ByteArray>>()
    private val avatarAsked = HashMap<Int, Long>()
    @Volatile private var avatarSentAt = 0L
    private val voicePtt by lazy { loadPcm(R.raw.voice_ptt) }
    private val voiceOpenMic by lazy { loadPcm(R.raw.voice_open_mic) }
    /** Chat sementara channel ini. */
    val chat = ChatManager(
        context, channel, myId, myName, transport,
        audioBusy = {
            transmitting || HtRuntime.state.value.selfSpeaking ||
                synchronized(lock) { talker != null || openSpeakers.isNotEmpty() }
        },
        directPeers = { synchronized(lock) { direct.keys.toList() } },
    )

    private class Member(
        var name: String,
        var lastSeen: Long,
        var announced: Boolean = false,
        var mode: TalkMode? = null,
        var muted: Boolean = false,
    )

    private val lock = Any()
    private val members = HashMap<Int, Member>()
    private val openSpeakers = HashMap<Int, Long>()
    private val departed = HashMap<Int, Long>()
    private val notices = ArrayDeque<Notice>()
    private var notice: Notice? = null
    private var noticeShownAt = 0L
    private var noticeSeq = 0L
    private val startedAt = SystemClock.elapsedRealtime()
    private var direct: Map<String, NearbyTransport.PeerInfo> = emptyMap()
    private var talker: Int? = null
    private var talkerLast = 0L

    @Volatile private var transmitting = false // PTT sedang ditekan
    private var txSeq = 0
    private var mode = prefs.mode
    private var muted = false

    fun start() {
        router.begin()
        router.listen { main.post { refreshRoutes() } }
        // TWS yang sudah tersambung langsung dipakai, seperti panggilan telepon.
        val wanted = if (AudioRoute.BLUETOOTH in router.available()) AudioRoute.BLUETOOTH else prefs.route
        val route = if (router.apply(wanted)) wanted else {
            router.apply(AudioRoute.SPEAKER)
            AudioRoute.SPEAKER
        }
        knownRoutes = router.available()
        audio.start()
        transport.start()
        HtRuntime.state.value = HtUiState(
            running = true,
            channel = channel,
            myName = myName,
            mode = mode,
            status = "Mencari HP lain di channel $channel…",
            route = route,
            routes = knownRoutes,
            btName = router.bluetoothName(),
            phoneMic = prefs.phoneMic,
            twsModeButton = prefs.twsModeButton,
            modeVoice = prefs.modeVoice,
            myAvatar = myAvatar,
        )
        updateTwsButton()
        if (mode == TalkMode.OPEN_MIC) startOpenMic()
        main.post(tick)
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        twsButton.release()
        chat.stop()
        if (transmitting) {
            transmitting = false
            audio.stopTx()
            transport.send(Packet.create(PacketType.TALK_END, myId))
        }
        audio.stopTx()
        // Pamit dulu, beri waktu paketnya terkirim sebelum koneksi diputus.
        transport.send(Packet.create(PacketType.LEAVE, myId))
        Thread.sleep(300)
        transport.stop()
        audio.stop()
        router.end()
        HtRuntime.state.value = HtUiState()
    }

    // ---------------------------------------------------------------- mode

    fun setMode(newMode: TalkMode) {
        if (newMode == mode) return
        if (mode == TalkMode.PTT) stopTx(sendEnd = true, beep = false) else stopOpenMic()
        mode = newMode
        prefs.mode = newMode
        if (newMode == TalkMode.OPEN_MIC) startOpenMic()
        HtRuntime.state.update { it.copy(mode = newMode) }
        sendHello() // kabari yang lain soal mode baru
        // Pengumuman suara: berguna saat memakai TWS dan layar tidak dilihat.
        if (prefs.modeVoice && HtRuntime.state.value.route == AudioRoute.BLUETOOTH) {
            audio.playTone(if (newMode == TalkMode.PTT) voicePtt else voiceOpenMic)
        }
    }

    // ---------------------------------------------------------------- pengaturan TWS

    private fun toggleModeFromTws() {
        if (!prefs.twsModeButton || HtRuntime.state.value.route != AudioRoute.BLUETOOTH) return
        setMode(if (mode == TalkMode.PTT) TalkMode.OPEN_MIC else TalkMode.PTT)
    }

    fun setTwsModeButton(value: Boolean) {
        prefs.twsModeButton = value
        HtRuntime.state.update { it.copy(twsModeButton = value) }
        updateTwsButton()
    }

    fun setModeVoice(value: Boolean) {
        prefs.modeVoice = value
        HtRuntime.state.update { it.copy(modeVoice = value) }
    }

    /** Tombol TWS hanya ditangkap saat TWS dipakai dan fiturnya menyala. */
    private fun updateTwsButton() {
        twsButton.setActive(prefs.twsModeButton && HtRuntime.state.value.route == AudioRoute.BLUETOOTH)
    }

    /** Klip suara mentah: PCM 16-bit little-endian, 48 kHz mono. */
    private fun loadPcm(res: Int): ShortArray {
        val bytes = context.resources.openRawResource(res).use { it.readBytes() }
        val out = ShortArray(bytes.size / 2)
        java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out)
        return out
    }

    fun toggleMute() {
        muted = !muted
        if (mode == TalkMode.OPEN_MIC) {
            if (muted) stopOpenMic() else startOpenMic()
        }
        HtRuntime.state.update { it.copy(muted = muted) }
        sendHello()
    }

    /** Ganti foto avatar (null = hapus) dan kabari semua orang. */
    fun setAvatar(bytes: ByteArray?) {
        myAvatar = bytes
        myAvatarHash = Avatar.hash(bytes)
        HtRuntime.state.update { it.copy(myAvatar = bytes) }
        sendAvatar(force = true)
        sendHello()
    }

    private fun sendAvatar(force: Boolean = false) {
        val bytes = myAvatar ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - avatarSentAt < 3000) return // banyak yang minta sekaligus: kirim sekali saja
        avatarSentAt = now
        val payload = java.nio.ByteBuffer.allocate(4 + bytes.size).putInt(myAvatarHash).put(bytes).array()
        transport.send(Packet.create(PacketType.AVATAR, myId, payload = payload))
    }

    /** Pilih mic: true = mic HP, false = mic TWS/headset (ikut output). */
    fun setPhoneMic(value: Boolean) {
        prefs.phoneMic = value
        HtRuntime.state.update { it.copy(phoneMic = value) }
        restartOpenMicIfRunning()
    }

    /** Mic perlu dibuka ulang supaya pindah ke perangkat yang baru. */
    private fun restartOpenMicIfRunning() {
        if (mode == TalkMode.OPEN_MIC && !muted) {
            stopOpenMic()
            startOpenMic()
        }
    }

    private fun startOpenMic() {
        if (muted) return
        txSeq = 0
        audio.startTx(
            router,
            prefs.phoneMic,
            onFrames = { frames ->
                transport.send(Packet.create(PacketType.AUDIO_OPEN, myId, txSeq, Packet.packFrames(frames)))
                txSeq = (txSeq + frames.size) and 0xffff
            },
            onError = { msg ->
                main.post {
                    stopOpenMic()
                    setStatus(msg)
                }
            },
            vad = true,
            canSend = ::canSendOpenMic,
            onVoice = { speaking -> HtRuntime.state.update { it.copy(selfSpeaking = speaking) } },
        )
    }

    private fun stopOpenMic() {
        audio.stopTx()
        HtRuntime.state.update { it.copy(selfSpeaking = false) }
    }

    /**
     * Peredam gema di loudspeaker: selama suara orang lain sedang diputar, mic tidak mengirim,
     * supaya suara mereka tidak terkirim balik. Dengan headset/TWS semua bisa bicara bersamaan.
     */
    private fun canSendOpenMic(): Boolean {
        if (HtRuntime.state.value.route != AudioRoute.SPEAKER) return true
        return SystemClock.elapsedRealtime() - audio.lastPlaybackMs > ECHO_GUARD_MS
    }

    /** Level untuk meter LCD (0..1): mic, suara masuk, dan batas deteksi mode telepon. */
    val micLevel get() = audio.micLevel
    val rxLevel get() = audio.rxLevel
    val micThreshold get() = audio.micThreshold

    // ---------------------------------------------------------------- PTT

    fun pttDown() {
        if (mode != TalkMode.PTT || transmitting) return
        val now = SystemClock.elapsedRealtime()
        val busy = synchronized(lock) { talker != null && now - talkerLast < BUSY_MS }
        if (busy) {
            audio.playTone(Tones.busy())
            return
        }
        transmitting = true
        txSeq = 0
        transport.send(Packet.create(PacketType.TALK_START, myId))
        audio.startTx(
            router,
            prefs.phoneMic,
            onFrames = { frames ->
                transport.send(Packet.create(PacketType.AUDIO, myId, txSeq, Packet.packFrames(frames)))
                txSeq = (txSeq + frames.size) and 0xffff
            },
            onError = { msg ->
                main.post {
                    stopTx(sendEnd = true, beep = false)
                    setStatus(msg)
                }
            },
        )
        HtRuntime.state.update { it.copy(transmitting = true, txSince = SystemClock.elapsedRealtime()) }
    }

    fun pttUp() {
        if (!transmitting) return
        stopTx(sendEnd = true, beep = prefs.rogerBeep)
    }

    private fun stopTx(sendEnd: Boolean, beep: Boolean) {
        if (!transmitting) return
        transmitting = false
        audio.stopTx()
        if (sendEnd) transport.send(Packet.create(PacketType.TALK_END, myId))
        if (beep) audio.playTone(Tones.release())
        HtRuntime.state.update { it.copy(transmitting = false) }
    }

    // ---------------------------------------------------------------- jaringan

    override fun onPacket(packet: Packet, fromEndpoint: String) {
        val now = SystemClock.elapsedRealtime()
        val ignore = synchronized(lock) {
            if (packet.type == PacketType.LEAVE) {
                departed[packet.origin] = now
                openSpeakers.remove(packet.origin)
                if (talker == packet.origin) talker = null
                members.remove(packet.origin)?.let { if (it.announced) enqueue(NoticeKind.LEAVE, it.name) }
                true
            } else if (isDeparted(packet.origin, now)) {
                true // sisa paket dari yang baru pamit
            } else {
                val m = members.getOrPut(packet.origin) { Member("…", now) }
                m.lastSeen = now
                if (packet.type == PacketType.HELLO) parseHello(packet.origin, m, packet.payload)
                else if (packet.type == PacketType.AUDIO_OPEN) m.mode = TalkMode.OPEN_MIC
                else if (packet.type == PacketType.TALK_START || packet.type == PacketType.AUDIO) m.mode = TalkMode.PTT
                announceIfNeeded(m, now)
                false
            }
        }
        if (ignore) {
            publishMembers()
            return
        }
        if (PacketType.isChat(packet.type)) {
            chat.onPacket(packet, fromEndpoint)
            return
        }
        if (packet.type == PacketType.AVATAR && packet.payload.size > 4) {
            val hash = java.nio.ByteBuffer.wrap(packet.payload).int
            val jpeg = packet.payload.copyOfRange(4, packet.payload.size)
            synchronized(lock) { avatars[packet.origin] = hash to jpeg }
            publishMembers()
            return
        }
        if (packet.type == PacketType.AVATAR_REQ && packet.payload.size >= 4) {
            if (java.nio.ByteBuffer.wrap(packet.payload).int == myId) sendAvatar()
            return
        }
        when (packet.type) {
            PacketType.TALK_START -> onRemoteTalk(packet.origin, now)
            PacketType.AUDIO -> {
                if (onRemoteTalk(packet.origin, now)) {
                    audio.receive(packet.origin, Packet.unpackFrames(packet.payload))
                }
            }
            PacketType.AUDIO_OPEN -> {
                synchronized(lock) { openSpeakers[packet.origin] = now }
                // Saat kita sedang menekan PTT, suara telepon tetap terdengar (dicampur).
                audio.receive(packet.origin, Packet.unpackFrames(packet.payload))
            }
            PacketType.TALK_END -> {
                val ended = synchronized(lock) {
                    if (talker == packet.origin) {
                        talker = null
                        true
                    } else false
                }
                if (ended && prefs.rogerBeep) audio.appendTone(packet.origin, Tones.roger())
            }
        }
        publishMembers()
    }

    /** @return true bila suara PTT orang ini boleh diputar. */
    private fun onRemoteTalk(origin: Int, now: Long): Boolean {
        var yieldToThem = false
        val accept = synchronized(lock) {
            if (transmitting) {
                if (origin < myId) {
                    yieldToThem = true
                    talker = origin
                    talkerLast = now
                    true
                } else false // kita yang menang, abaikan suara mereka
            } else {
                talker = origin
                talkerLast = now
                true
            }
        }
        if (yieldToThem) {
            main.post {
                stopTx(sendEnd = true, beep = false)
                audio.playTone(Tones.busy())
            }
        }
        return accept
    }

    override fun onPeersChanged(direct: Map<String, NearbyTransport.PeerInfo>) {
        val now = SystemClock.elapsedRealtime()
        val added = synchronized(lock) { direct.keys - this.direct.keys }
        added.forEach { chat.onPeerConnected(it) } // tukar riwayat chat dengan tetangga baru
        synchronized(lock) {
            this.direct = direct
            for (p in direct.values) {
                if (isDeparted(p.id, now)) continue
                val m = members.getOrPut(p.id) { Member(p.name, now) }
                m.name = p.name
                m.lastSeen = now
                announceIfNeeded(m, now)
            }
        }
        if (direct.isNotEmpty()) sendHello()
        setStatus(if (direct.isEmpty()) "Mencari HP lain di channel $channel…" else "")
        publishMembers()
    }

    override fun onStatus(message: String) = setStatus(
        message.ifEmpty { if (direct.isEmpty()) "Mencari HP lain di channel $channel…" else "" }
    )

    /** HELLO: [nama UTF-8][0][flag]; flag bit0 = mode telepon, bit1 = mic mati. */
    private fun sendHello() {
        val name = myName.toByteArray(Charsets.UTF_8)
        val flags = (if (mode == TalkMode.OPEN_MIC) 1 else 0) or (if (muted) 2 else 0)
        val hash = java.nio.ByteBuffer.allocate(4).putInt(myAvatarHash).array()
        transport.send(Packet.create(PacketType.HELLO, myId, payload = name + byteArrayOf(0, flags.toByte()) + hash))
    }

    private fun parseHello(id: Int, m: Member, payload: ByteArray) {
        val zero = payload.indexOf(0.toByte())
        if (zero < 0) { // format lama: hanya nama
            m.name = payload.toString(Charsets.UTF_8)
            return
        }
        m.name = String(payload, 0, zero, Charsets.UTF_8)
        if (zero + 1 < payload.size) {
            val flags = payload[zero + 1].toInt()
            m.mode = if (flags and 1 != 0) TalkMode.OPEN_MIC else TalkMode.PTT
            m.muted = flags and 2 != 0
        }
        if (zero + 6 <= payload.size) {
            val hash = java.nio.ByteBuffer.wrap(payload, zero + 2, 4).int
            when {
                hash == 0 -> avatars.remove(id)
                avatars[id]?.first != hash -> askAvatar(id)
            }
        }
    }

    /** Dipanggil di dalam synchronized(lock). Minta ulang paling cepat tiap 10 detik per orang. */
    private fun askAvatar(id: Int) {
        val now = SystemClock.elapsedRealtime()
        if (now - (avatarAsked[id] ?: 0L) < 10_000) return
        avatarAsked[id] = now
        val payload = java.nio.ByteBuffer.allocate(4).putInt(id).array()
        transport.send(Packet.create(PacketType.AVATAR_REQ, myId, payload = payload))
    }

    private val tick = object : Runnable {
        private var n = 0
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (n % 16 == 0) sendHello() // tiap 4 detik
            n++
            var tone: ShortArray? = null
            synchronized(lock) {
                if (talker != null && now - talkerLast > BUSY_MS) talker = null
                openSpeakers.entries.removeAll { now - it.value > SPEAKING_MS }
                departed.entries.removeAll { now - it.value > DEPARTED_MS }
                val directIds = direct.values.map { it.id }.toSet()
                val it = members.entries.iterator()
                while (it.hasNext()) {
                    val (id, m) = it.next()
                    if (id !in directIds && now - m.lastSeen > LOST_MS) {
                        it.remove()
                        if (m.announced) enqueue(NoticeKind.LOST, m.name)
                    }
                }
                tone = advanceNotice(now)
            }
            tone?.let { audio.playTone(it) }
            publishMembers()
            main.postDelayed(this, 250)
        }
    }

    private fun publishMembers() {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            val directIds = direct.values.map { it.id }.toSet()
            val speakingIds = openSpeakers.filterValues { now - it <= SPEAKING_MS }.keys +
                listOfNotNull(talker)
            val list = members.map { (id, m) ->
                MemberUi(id, m.name, id in directIds, id in speakingIds, m.mode, m.muted, avatars[id]?.second)
            }
                .sortedBy { it.name.lowercase() }
            val speakers = list.filter { it.speaking }.map { it.name }
            val talkerName = talker?.let { members[it]?.name ?: "…" }
            val current = notice
            HtRuntime.state.update {
                it.copy(members = list, talker = talkerName, speakers = speakers, notice = current)
            }
        }
    }

    // ---------------------------------------------------------------- pemberitahuan masuk/keluar
    // Semua fungsi di bagian ini dipanggil di dalam synchronized(lock).

    private fun isDeparted(id: Int, now: Long) = departed[id]?.let { now - it < DEPARTED_MS } == true

    private fun announceIfNeeded(m: Member, now: Long) {
        if (m.announced || m.name == "…") return
        m.announced = true
        // Yang sudah ada saat kita baru masuk tidak diumumkan satu per satu.
        if (now - startedAt > GRACE_MS) enqueue(NoticeKind.JOIN, m.name)
    }

    private fun enqueue(kind: NoticeKind, name: String) {
        notices.addLast(Notice(kind, name, ++noticeSeq))
        while (notices.size > 5) notices.removeFirst()
    }

    /**
     * Tampilkan pemberitahuan satu per satu selama [NOTICE_MS]. Selama ada yang bicara,
     * pemberitahuan ditahan supaya tidak menimpa nama pembicara.
     * @return nada yang perlu diputar untuk pemberitahuan yang baru tampil.
     */
    private fun advanceNotice(now: Long): ShortArray? {
        val speaking = transmitting || talker != null || openSpeakers.isNotEmpty()
        if (speaking) {
            if (notice != null) noticeShownAt = now
            return null
        }
        if (notice != null && now - noticeShownAt > NOTICE_MS) notice = null
        if (notice == null && notices.isNotEmpty()) {
            val n = notices.removeFirst()
            notice = n
            noticeShownAt = now
            return when (n.kind) {
                NoticeKind.JOIN -> Tones.join()
                NoticeKind.LEAVE -> Tones.leave()
                NoticeKind.LOST -> Tones.lost()
            }
        }
        return null
    }

    private fun setStatus(msg: String) = HtRuntime.state.update { it.copy(status = msg) }

    // ---------------------------------------------------------------- audio routing

    private var knownRoutes: List<AudioRoute> = emptyList()

    fun setRoute(route: AudioRoute) {
        if (route == HtRuntime.state.value.route) return
        if (router.apply(route)) {
            prefs.route = route
            HtRuntime.state.update { it.copy(route = route) }
            restartOpenMicIfRunning()
            updateTwsButton()
        } else {
            setStatus("${route.label} tidak tersedia")
        }
    }

    /** Dipanggil saat perangkat suara dicolok/dicabut atau TWS tersambung/terputus. */
    private fun refreshRoutes() {
        val routes = router.available()
        val added = routes - knownRoutes.toSet()
        knownRoutes = routes
        val current = HtRuntime.state.value.route
        val btName = router.bluetoothName()
        val next = when {
            // TWS baru tersambung: langsung dipakai.
            AudioRoute.BLUETOOTH in added && router.apply(AudioRoute.BLUETOOTH) -> {
                flashStatus("${btName ?: "TWS"} tersambung, otomatis dipakai")
                AudioRoute.BLUETOOTH
            }
            current !in routes -> {
                // Kembali ke pilihan terakhir pengguna selain perangkat yang hilang, atau loudspeaker.
                val back = prefs.route.takeIf { it != current && it in routes && router.apply(it) }
                    ?: AudioRoute.SPEAKER.also { router.apply(it) }
                flashStatus("${current.label} terputus, pindah ke ${back.label}")
                back
            }
            else -> current
        }
        HtRuntime.state.update { it.copy(route = next, routes = routes, btName = btName) }
        if (next != current) restartOpenMicIfRunning()
        updateTwsButton()
    }

    /** Pesan singkat di bawah LCD, hilang sendiri setelah 3 detik. */
    private fun flashStatus(msg: String) {
        setStatus(msg)
        main.postDelayed({ if (HtRuntime.state.value.status == msg) setStatus("") }, 3000)
    }

    companion object {
        private const val BUSY_MS = 1500L
        private const val SPEAKING_MS = 600L
        private const val ECHO_GUARD_MS = 300L
        private const val LOST_MS = 15_000L
        private const val DEPARTED_MS = 5_000L
        private const val GRACE_MS = 6_000L
        private const val NOTICE_MS = 3_000L
    }
}
