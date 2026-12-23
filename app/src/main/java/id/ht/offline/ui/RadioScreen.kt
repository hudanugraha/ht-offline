package id.ht.offline.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import id.ht.offline.chat.ChatItem
import id.ht.offline.chat.ChatKind
import id.ht.offline.chat.ChatRuntime
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import id.ht.offline.R
import id.ht.offline.audio.AudioRoute
import id.ht.offline.data.TalkMode
import id.ht.offline.service.HtRuntime
import id.ht.offline.service.HtUiState
import id.ht.offline.service.NoticeKind
import kotlinx.coroutines.delay

// Warna badan HT (tetap gelap, tidak ikut tema terang/gelap sistem).
private val Surround = Color(0xFF15171A)
private val BodyColor = Color(0xFF2B2E33)
private val BodyEdge = Color(0xFF1D1F22)
private val ButtonFace = Color(0xFF3D4046)
private val ButtonText = Color(0xFFE4E6EA)
private val Grill = Color(0xFF1C1E21)
private val LedOff = Color(0xFF4A4D52)
private val LabelText = Color(0xFFC9CCD1)
private val LockGold = Color(0xFFF2B51D)

private data class LcdColors(val bg: Color, val fg: Color)

private val LcdIdle = LcdColors(Color(0xFFA9C88A), Color(0xFF1F3312))
private val LcdTx = LcdColors(Color(0xFFE8B48C), Color(0xFF4A1F08))
private val LcdTel = LcdColors(Color(0xFF8FC3D6), Color(0xFF0F2E3A))

private val Segment = FontFamily(Font(R.font.dseg7_bold))

@Composable
fun RadioScreen(
    state: HtUiState,
    locked: Boolean,
    onLockChange: (Boolean) -> Unit,
    onChannelStep: (Int) -> Unit,
    onMenu: () -> Unit,
    onChat: () -> Unit = {},
) {
    val chat by ChatRuntime.state.collectAsState()
    val haptic = LocalHapticFeedback.current
    val unlockProgress = remember { Animatable(0f) }
    val unlocking = unlockProgress.value > 0f

    // Kapan layar terakhir disentuh saat terkunci: untuk petunjuk buka kunci dan peredupan.
    var lastTouch by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var showHint by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    // Panel ditutup saat mengunci.
    LaunchedEffect(locked) { if (locked) sheet = null }
    when (sheet) {
        Sheet.AUDIO -> AudioSheet(state, onDismiss = { sheet = null })
        Sheet.MEMBERS -> MembersSheet(state, onDismiss = { sheet = null })
        null -> {}
    }
    LockEffects(locked, lastTouch)
    // Kosongkan bilah buka kunci setiap kali status kunci berubah.
    LaunchedEffect(locked) { unlockProgress.snapTo(0f) }
    LaunchedEffect(lastTouch, locked) {
        showHint = locked && SystemClock.elapsedRealtime() - lastTouch < 2500
        if (showHint) {
            delay(2500)
            showHint = false
        }
    }
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = locked) { lastTouch = SystemClock.elapsedRealtime() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Surround)
            .pointerInput(locked) {
                if (!locked) return@pointerInput
                // Hanya mengamati sentuhan (tidak memakannya), supaya tombol LOCK tetap bisa ditahan.
                awaitPointerEventScope {
                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        if (ev.type == PointerEventType.Press) lastTouch = SystemClock.elapsedRealtime()
                    }
                }
            }
            .systemBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            // Antena dan kenop di atas badan.
            Box(Modifier.fillMaxWidth().height(30.dp)) {
                Box(
                    Modifier
                        .padding(start = 28.dp)
                        .width(22.dp)
                        .height(40.dp)
                        .background(Color(0xFF26282C), RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                )
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 34.dp)
                        .width(40.dp)
                        .height(18.dp)
                        .background(Color(0xFF3A3D42), RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(28.dp))
                    .background(BodyColor)
                    .border(3.dp, BodyEdge, RoundedCornerShape(28.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Lcd(state, locked, unlocking, onMembers = { sheet = Sheet.MEMBERS })

                if (locked && (showHint || unlocking)) {
                    Text(
                        "Tahan LOCK 2 detik untuk membuka",
                        color = Color(0xFFFFD666), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                    )
                } else if (state.status.isNotBlank() && !state.status.startsWith("Mencari")) {
                    Text(state.status, color = Color(0xFFF2C14E), fontSize = 12.sp, lineHeight = 15.sp)
                } else if (state.mode == TalkMode.OPEN_MIC && state.route == AudioRoute.SPEAKER) {
                    Text(
                        "Loudspeaker: mic dijeda saat ada suara masuk. Pakai headset/TWS untuk bicara bersamaan.",
                        color = LabelText, fontSize = 11.sp, lineHeight = 14.sp,
                    )
                }

                LedRow(state, enabled = !locked, onAudio = { sheet = Sheet.AUDIO }, chatUnread = chat.unread, onChat = onChat)

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HwButton("CH ▲", Modifier.weight(1f), enabled = !locked) { onChannelStep(+1) }
                    HwButton("CH ▼", Modifier.weight(1f), enabled = !locked) { onChannelStep(-1) }
                    HwButton("MODE", Modifier.weight(1f), enabled = !locked) {
                        HtRuntime.engine?.setMode(
                            if (state.mode == TalkMode.PTT) TalkMode.OPEN_MIC else TalkMode.PTT
                        )
                    }
                    LockButton(
                        locked = locked,
                        progress = unlockProgress,
                        modifier = Modifier.weight(1.15f),
                        onLock = { onLockChange(true) },
                        onUnlock = { onLockChange(false) },
                    )
                    HwButton("MENU", Modifier.weight(1f), enabled = !locked, onClick = onMenu)
                }
                if (locked) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(ButtonFace)
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(unlockProgress.value)
                                .height(6.dp)
                                .background(LockGold)
                        )
                    }
                }

                // Kisi speaker (hiasan), mengisi ruang yang tersisa.
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(horizontal = 28.dp)) {
                        repeat(5) {
                            Box(Modifier.fillMaxWidth().height(5.dp).background(Grill, RoundedCornerShape(3.dp)))
                        }
                    }
                }

                if (state.mode == TalkMode.PTT) {
                    val busy = state.talker != null && !state.transmitting
                    BigButton(
                        title = when {
                            state.transmitting -> "BICARA…"
                            busy -> "CHANNEL SIBUK"
                            else -> "PTT"
                        },
                        subtitle = when {
                            state.transmitting -> "lepas untuk selesai"
                            locked -> "terkunci · pakai tombol volume"
                            busy -> "tunggu giliran"
                            else -> "tahan untuk bicara"
                        },
                        color = when {
                            state.transmitting -> Color(0xFFD8432F)
                            busy -> Color(0xFF55585E)
                            else -> Color(0xFFE07A1F)
                        },
                        textColor = if (busy) Color(0xFFB9BCC2) else Color.White,
                        modifier = Modifier.alpha(if (locked) 0.4f else 1f).pointerInput(locked) {
                            if (locked) return@pointerInput
                            detectTapGestures(onPress = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                HtRuntime.engine?.pttDown()
                                try {
                                    awaitRelease()
                                } finally {
                                    HtRuntime.engine?.pttUp()
                                }
                            })
                        },
                    )
                } else {
                    BigButton(
                        title = when {
                            state.muted -> "MIC MATI"
                            state.selfSpeaking -> "MENGIRIM…"
                            else -> "MIC AKTIF"
                        },
                        subtitle = when {
                            locked -> "terkunci"
                            state.muted -> "ketuk untuk nyalakan"
                            else -> "ketuk untuk mute"
                        },
                        color = when {
                            state.muted -> Color(0xFF55585E)
                            state.selfSpeaking -> Color(0xFF247A40)
                            else -> Color(0xFF2F8F4E)
                        },
                        textColor = if (state.muted) Color(0xFFB9BCC2) else Color.White,
                        modifier = Modifier.alpha(if (locked) 0.4f else 1f).pointerInput(locked) {
                            if (locked) return@pointerInput
                            detectTapGestures {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                HtRuntime.engine?.toggleMute()
                            }
                        },
                    )
                }
            }
        }

        // Pesan chat baru tampil 4 detik di atas tombol besar.
        var shownToast by remember { mutableStateOf<ChatItem?>(null) }
        LaunchedEffect(chat.toast?.id) {
            val t = chat.toast ?: return@LaunchedEffect
            shownToast = t
            delay(4000)
            shownToast = null
            HtRuntime.engine?.chat?.clearToast()
        }
        shownToast?.let {
            ChatToast(
                it,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 140.dp, start = 8.dp, end = 8.dp)
                    .clickable(enabled = !locked, onClick = onChat),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Lcd(state: HtUiState, locked: Boolean, unlocking: Boolean, onMembers: () -> Unit) {
    val colors = when {
        state.transmitting -> LcdTx
        state.mode == TalkMode.OPEN_MIC -> LcdTel
        else -> LcdIdle
    }
    val fg = colors.fg
    val battery = rememberBatteryLevel()

    // Detak untuk penghitung waktu bicara.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(state.transmitting) {
        while (state.transmitting) {
            now = SystemClock.elapsedRealtime()
            delay(250)
        }
    }

    val tag = when {
        state.transmitting || state.selfSpeaking -> "TX"
        state.speakers.isNotEmpty() -> "RX"
        state.mode == TalkMode.OPEN_MIC && state.muted -> "MUTE"
        state.mode == TalkMode.OPEN_MIC -> "MIC"
        else -> "--"
    }

    // ▲ = suara keluar (kita), ▼ = suara masuk (orang lain).
    val incoming = state.speakers.joinToString(" · ").uppercase()
    var inverted = false
    val message = when {
        state.transmitting -> {
            val s = LocalPreviewLevels.current?.txSeconds ?: ((now - state.txSince) / 1000).coerceAtLeast(0)
            "▲ KAMU %02d:%02d".format(s / 60, s % 60) + if (incoming.isNotEmpty()) "  ▼ $incoming" else ""
        }
        state.selfSpeaking && incoming.isNotEmpty() -> "▲ KAMU  ▼ $incoming"
        state.speakers.isNotEmpty() -> "▼ $incoming"
        state.selfSpeaking -> "▲ KAMU"
        unlocking -> {
            inverted = true
            "🔓 MEMBUKA…"
        }
        locked -> {
            inverted = true
            "🔒 TERKUNCI"
        }
        state.notice != null -> {
            inverted = true
            val n = state.notice
            when (n.kind) {
                NoticeKind.JOIN -> "+ ${n.name.uppercase()} MASUK"
                NoticeKind.LEAVE -> "– ${n.name.uppercase()} KELUAR"
                NoticeKind.LOST -> "! ${n.name.uppercase()} TERPUTUS"
            }
        }
        state.members.isEmpty() -> "MENCARI HP LAIN…"
        state.mode == TalkMode.OPEN_MIC && state.muted -> "MIC MATI"
        else -> "SIAGA"
    }

    val mono = TextStyle(fontFamily = FontFamily.Monospace, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bg)
            .border(3.dp, Color(0xFF1B1D20), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        // Tiga kolom: kiri dan kanan sama lebar supaya tag mode selalu di tengah dan tidak tertabrak.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .dashedBorder(fg, enabled = !locked)
                        .clickable(enabled = !locked, onClick = onMembers)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_group), null, tint = fg, modifier = Modifier.size(16.dp))
                    Text("${state.members.size} ▾", style = mono, maxLines = 1, softWrap = false)
                }
            }
            Tag(if (state.mode == TalkMode.PTT) "PTT" else "TEL", fg)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (battery >= 0) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        BatteryIcon(battery, fg)
                        Text("$battery%", style = mono, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("CH", style = mono)
            Box {
                // Segmen "88" samar di belakang, seperti LCD asli.
                Text("88", fontFamily = Segment, fontSize = 56.sp, color = fg.copy(alpha = 0.10f))
                Text("%02d".format(state.channel), fontFamily = Segment, fontSize = 56.sp, color = fg)
            }
            Tag(tag, fg)
        }
        Meters(fg, showThreshold = state.mode == TalkMode.OPEN_MIC && !state.muted)
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .background(if (inverted) fg else Color.Transparent)
                .padding(horizontal = 6.dp, vertical = 5.dp),
        ) {
            Text(
                message,
                style = mono.copy(color = if (inverted) colors.bg else fg, fontSize = 14.sp),
                maxLines = 1,
                modifier = Modifier.basicMarquee(),
            )
        }
    }
}

private const val SEGMENTS = 14

/** Level tetap untuk pratinjau/screenshot (tanpa mesin suara). */
internal data class PreviewLevels(val mic: Float, val rx: Float, val threshold: Float = 0f, val txSeconds: Long? = null)
internal val LocalPreviewLevels = staticCompositionLocalOf<PreviewLevels?> { null }

/** Meter MIC dan RX: dibaca dari mesin suara ±20 kali per detik, naik cepat lalu turun perlahan. */
@Composable
private fun Meters(fg: Color, showThreshold: Boolean) {
    val preview = LocalPreviewLevels.current
    var mic by remember { mutableIntStateOf(((preview?.mic ?: 0f) * SEGMENTS).toInt()) }
    var rx by remember { mutableIntStateOf(((preview?.rx ?: 0f) * SEGMENTS).toInt()) }
    var thr by remember { mutableIntStateOf(((preview?.threshold ?: 0f) * SEGMENTS).toInt()) }
    LaunchedEffect(preview) {
        while (preview == null) {
            val e = HtRuntime.engine
            val m = ((e?.micLevel ?: 0f) * SEGMENTS).toInt()
            val r = ((e?.rxLevel ?: 0f) * SEGMENTS).toInt()
            mic = if (m >= mic) m else maxOf(m, mic - 1)
            rx = if (r >= rx) r else maxOf(r, rx - 1)
            thr = ((e?.micThreshold ?: 0f) * SEGMENTS).toInt()
            delay(50)
        }
    }
    Column(Modifier.padding(top = 2.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        MeterRow("MIC", mic, if (showThreshold && thr > 0) thr else null, fg)
        MeterRow("RX", rx, null, fg)
    }
}

@Composable
private fun MeterRow(label: String, lit: Int, threshold: Int?, fg: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(34.dp),
        )
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (i in 0 until SEGMENTS) {
                Box(Modifier.weight(1f).height(16.dp), contentAlignment = Alignment.CenterStart) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .background(fg.copy(alpha = if (i < lit) 1f else 0.13f), RoundedCornerShape(1.dp))
                    )
                    // Garis batas deteksi suara (mode telepon).
                    if (threshold == i) {
                        Box(Modifier.width(2.dp).height(16.dp).background(fg))
                    }
                }
            }
        }
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace,
        modifier = Modifier
            .border(1.5.dp, color, RoundedCornerShape(3.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
private fun LedRow(state: HtUiState, enabled: Boolean, onAudio: () -> Unit, chatUnread: Int, onChat: () -> Unit) {
    val rx = state.speakers.isNotEmpty()
    val tx = state.transmitting || state.selfSpeaking
    val third = if (state.mode == TalkMode.OPEN_MIC) {
        "MIC" to if (state.muted) LedOff else Color(0xFFF5B400)
    } else null
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Led("RX", if (rx) Color(0xFF3CCF5A) else LedOff)
        Led("TX", if (tx) Color(0xFFFF4B3E) else LedOff)
        if (third != null) Led(third.first, third.second)
        ChatChip(chatUnread, enabled, onChat)
        // Ketuk untuk memilih output dan mic.
        Row(
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(ButtonFace)
                .dashedBorder(Color(0xFF9AA0A8), enabled)
                .clickable(enabled = enabled, onClick = onAudio)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(painterResource(routeIcon(state.route)), null, tint = LabelText, modifier = Modifier.size(14.dp))
            Text(
                when (state.route) {
                    AudioRoute.SPEAKER -> "SPK"
                    AudioRoute.EARPIECE -> "EAR"
                    AudioRoute.WIRED -> "HDS"
                    AudioRoute.BLUETOOTH -> "TWS"
                } + if (enabled) " ▾" else "",
                color = LabelText, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
            )
        }
    }
}

/** Tombol CHAT dengan jumlah pesan belum dibaca. */
@Composable
private fun ChatChip(unread: Int, enabled: Boolean, onClick: () -> Unit) {
    Box {
        Row(
            Modifier
                .padding(top = 6.dp, end = 6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1F3550))
                .dashedBorder(Color(0xFF7FB5FF), enabled)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("CHAT", color = Color(0xFFCFE3FF), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        if (unread > 0) {
            Text(
                if (unread > 99) "99+" else "$unread",
                color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFFE5484D))
                    .padding(horizontal = 5.dp),
            )
        }
    }
}

/** Pesan chat masuk tampil sekilas di layar HT. */
@Composable
private fun ChatToast(item: ChatItem, modifier: Modifier) {
    val preview = when (item.kind) {
        ChatKind.TEXT -> item.text
        ChatKind.IMAGE -> "mengirim gambar"
        ChatKind.VIDEO -> "mengirim video"
    }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1F3550))
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(item.name + ": ") }
                append(preview)
            },
            color = Color(0xFFE4EEFF), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Led(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(color)
                .border(2.dp, Color(0xFF1B1D20), CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Text(label, color = LabelText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * Tombol LOCK. Belum terkunci: ketuk untuk mengunci.
 * Terkunci: tahan 2 detik (bilah [progress] terisi) untuk membuka; dilepas sebelum penuh = tetap terkunci.
 */
@Composable
private fun LockButton(
    locked: Boolean,
    progress: Animatable<Float, AnimationVector1D>,
    modifier: Modifier,
    onLock: () -> Unit,
    onUnlock: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (locked) Color(0xFF8A6200) else BodyEdge)
            .pointerInput(locked) {
                detectTapGestures(onPress = {
                    pressed = true
                    try {
                        if (!locked) {
                            if (tryAwaitRelease()) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLock()
                            }
                        } else {
                            coroutineScope {
                                val hold = launch {
                                    progress.animateTo(1f, tween(durationMillis = 2000, easing = LinearEasing))
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onUnlock()
                                }
                                tryAwaitRelease()
                                hold.cancel()
                            }
                            progress.snapTo(0f)
                        }
                    } finally {
                        pressed = false
                    }
                })
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .offset(y = if (pressed) 3.dp else 0.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (locked) LockGold else Color(0xFF5A4A1E)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                if (locked) "🔒 LOCK" else "LOCK",
                color = if (locked) Color(0xFF3D2C00) else Color(0xFFFFD666),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

/**
 * Efek saat terkunci: layar tetap menyala, aplikasi disematkan (panel notifikasi, Home, dan
 * Recent apps terkunci; Android meminta konfirmasi), dan layar diredupkan 10 detik setelah
 * sentuhan terakhir.
 */
@Composable
private fun LockEffects(locked: Boolean, lastTouch: Long) {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(locked) {
        if (locked) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            runCatching { activity.startLockTask() }
        }
        onDispose {
            if (locked) {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                setBrightness(activity, null)
                val am = activity.getSystemService(ActivityManager::class.java)
                if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
                    runCatching { activity.stopLockTask() }
                }
            }
        }
    }
    LaunchedEffect(locked, lastTouch) {
        if (!locked) return@LaunchedEffect
        setBrightness(activity, null)
        delay(10_000)
        setBrightness(activity, 0.05f)
    }
}

/** null = kecerahan bawaan sistem. */
private fun setBrightness(activity: Activity, value: Float?) {
    val lp = activity.window.attributes
    lp.screenBrightness = value ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    activity.window.attributes = lp
}

/** Tombol fisik: bergeser ke bawah sedikit saat ditekan. */
@Composable
private fun HwButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.35f)
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(BodyEdge)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(40.dp)
                .offset(y = if (pressed) 3.dp else 0.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ButtonFace),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = ButtonText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun BigButton(title: String, subtitle: String, color: Color, textColor: Color, modifier: Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(120.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.Black.copy(alpha = 0.35f)),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(114.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(color),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = textColor, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = textColor.copy(alpha = 0.85f), fontSize = 13.sp, textAlign = TextAlign.Center)
        }
    }
}

/** Ikon baterai kecil: kotak berisi sesuai persen, dengan kutub di kanan. */
@Composable
private fun BatteryIcon(level: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 22.dp, height = 11.dp)
                .border(1.5.dp, color, RoundedCornerShape(2.dp))
                .padding(2.dp),
        ) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0, 100) / 100f).background(color))
        }
        Box(Modifier.size(width = 2.dp, height = 5.dp).background(color))
    }
}

/** Garis putus-putus: penanda bagian LCD yang bisa diketuk. */
private fun Modifier.dashedBorder(color: Color, enabled: Boolean): Modifier =
    if (!enabled) this else drawBehind {
        val stroke = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
        drawRoundRect(color, style = stroke, cornerRadius = CornerRadius(4.dp.toPx()))
    }

@Composable
private fun rememberBatteryLevel(): Int {
    if (LocalInspectionMode.current) return 76 // pratinjau/screenshot
    val context = LocalContext.current
    var level by remember { mutableIntStateOf(-1) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val l = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0 && s > 0) level = l * 100 / s
            }
        }
        val sticky = ContextCompat.registerReceiver(
            context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sticky?.let { receiver.onReceive(context, it) }
        onDispose { context.unregisterReceiver(receiver) }
    }
    return level
}
