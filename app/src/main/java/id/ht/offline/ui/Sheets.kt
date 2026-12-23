package id.ht.offline.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.ht.offline.R
import id.ht.offline.audio.AudioRoute
import id.ht.offline.data.TalkMode
import id.ht.offline.service.HtRuntime
import id.ht.offline.service.HtUiState
import id.ht.offline.service.MemberUi

internal enum class Sheet { AUDIO, MEMBERS }

private val SheetBg = Color(0xFF202226)
private val Card = Color(0xFF2B2E33)
private val TextMain = Color(0xFFE4E6EA)
private val TextDim = Color(0xFF9AA0A8)
private val Green = Color(0xFF4FC27A)
private val GreenBg = Color(0xFF24392D)
private val DotDirect = Color(0xFF3CCF5A)
private val DotRelay = Color(0xFFF2B51D)

internal fun routeIcon(route: AudioRoute) = when (route) {
    AudioRoute.SPEAKER -> R.drawable.ic_speaker
    AudioRoute.EARPIECE -> R.drawable.ic_earpiece
    AudioRoute.WIRED -> R.drawable.ic_headset
    AudioRoute.BLUETOOTH -> R.drawable.ic_bluetooth
}

private fun routeName(route: AudioRoute, state: HtUiState) =
    if (route == AudioRoute.BLUETOOTH) state.btName ?: route.label else route.label

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HtSheet(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SheetBg,
        contentColor = TextMain,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 12.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .background(Color(0xFF5A5D63), RoundedCornerShape(2.dp))
            )
        },
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            content()
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        color = TextDim, fontSize = 12.sp, letterSpacing = 0.6.sp,
        modifier = Modifier.padding(top = 14.dp, bottom = 8.dp),
    )
}

// ---------------------------------------------------------------- panel suara

@Composable
internal fun AudioSheet(state: HtUiState, onDismiss: () -> Unit) {
    HtSheet(onDismiss) { AudioSheetContent(state) }
}

@Composable
internal fun AudioSheetContent(state: HtUiState) {
    // Bisa digulir: di HP layar pendek isinya lebih tinggi dari layar.
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Text("Suara", fontSize = 17.sp, fontWeight = FontWeight.Bold)

        SectionLabel("OUTPUT · DENGAR LEWAT")
        for (route in AudioRoute.entries) {
            val available = route in state.routes
            val selected = route == state.route
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Color(0xFF2D4A3A) else Card)
                    .then(if (selected) Modifier.border(1.5.dp, Green, RoundedCornerShape(10.dp)) else Modifier)
                    .clickable(enabled = available && !selected) { HtRuntime.engine?.setRoute(route) }
                    .alpha(if (available) 1f else 0.4f)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(painterResource(routeIcon(route)), null, tint = TextMain, modifier = Modifier.size(20.dp))
                Text(
                    routeName(route, state),
                    fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when {
                    selected -> Text("dipakai", color = Color(0xFF7EE2A0), fontSize = 13.sp)
                    !available -> Text("tidak ada", color = TextDim, fontSize = 13.sp)
                }
            }
        }

        SectionLabel("MIC · BICARA LEWAT")
        // Android hanya bisa memakai mic TWS/headset bila suaranya juga keluar lewat perangkat itu.
        val external = state.route == AudioRoute.BLUETOOTH || state.route == AudioRoute.WIRED
        val extLabel = if (state.route == AudioRoute.BLUETOOTH) "Mic TWS" else "Mic headset"
        val usePhone = state.phoneMic || !external
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Card)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Segment(extLabel, selected = !usePhone, enabled = external, Modifier.weight(1f)) {
                HtRuntime.engine?.setPhoneMic(false)
            }
            Segment("Mic HP", selected = usePhone, enabled = external, Modifier.weight(1f)) {
                HtRuntime.engine?.setPhoneMic(true)
            }
        }
        if (!external) {
            Text(
                "${state.route.label} selalu memakai mic HP. Pilih TWS atau headset untuk memakai mic-nya.",
                color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
            )
        }

        // Pengaturan khusus TWS: hanya muncul saat suara lewat TWS.
        if (state.route == AudioRoute.BLUETOOTH) {
            SectionLabel("TOMBOL TWS")
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Card),
            ) {
                SheetSwitch(
                    title = "Pause = ganti mode",
                    subtitle = "Tekan play/pause di TWS untuk pindah PTT ↔ Open Mic",
                    checked = state.twsModeButton,
                ) { HtRuntime.engine?.setTwsModeButton(it) }
                Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(Color(0xFF3A3D42)))
                SheetSwitch(
                    title = "Umumkan mode",
                    subtitle = "Suara \"Push To Talk aktif\" / \"Open Mic aktif\" saat mode berganti",
                    checked = state.modeVoice,
                ) { HtRuntime.engine?.setModeVoice(it) }
            }
        }
    }
}

@Composable
private fun SheetSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = TextMain)
            Text(subtitle, fontSize = 12.sp, color = TextDim)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0C2A17),
                checkedTrackColor = Green,
                uncheckedThumbColor = Color(0xFF9AA0A8),
                uncheckedTrackColor = Color(0xFF3A3D42),
                uncheckedBorderColor = Color(0xFF5A5D63),
            ),
        )
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Green else Color.Transparent)
            .clickable(enabled = enabled && !selected, onClick = onClick)
            .alpha(if (enabled || selected) 1f else 0.4f)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF0C2A17) else Color(0xFFB9BCC2),
            fontSize = 14.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

// ---------------------------------------------------------------- daftar anggota

/** Pasangan warna avatar; dipilih dari ID supaya warna seseorang sama di semua HP. */
private val AvatarColors = listOf(
    Color(0xFFF2C14E) to Color(0xFF3D2C00),
    Color(0xFF7FB5FF) to Color(0xFF0B2A55),
    Color(0xFFE48AB0) to Color(0xFF4A0F28),
    Color(0xFF8FD6A4) to Color(0xFF0E3A1E),
    Color(0xFFC3A6FF) to Color(0xFF2A1458),
    Color(0xFFFFA27A) to Color(0xFF4A1A06),
    Color(0xFF7FDCE0) to Color(0xFF07383A),
    Color(0xFFE0D27F) to Color(0xFF3A3307),
)

internal fun initialsOf(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].take(2)
        else -> "${parts[0].first()}${parts[1].first()}"
    }.uppercase()
}

internal fun avatarColors(id: Int) = AvatarColors[Math.floorMod(id, AvatarColors.size)]

@Composable
internal fun MembersSheet(state: HtUiState, onDismiss: () -> Unit) {
    HtSheet(onDismiss) { MembersSheetContent(state) }
}

@Composable
internal fun MembersSheetContent(state: HtUiState) {
    // Yang sedang bicara di atas, lalu urut nama.
    val list = state.members.sortedWith(compareBy<MemberUi>({ !it.speaking }, { it.name.lowercase() }))
    Column {
        Text(
            "Channel %02d · %d orang".format(state.channel, state.members.size + 1),
            fontSize = 17.sp, fontWeight = FontWeight.Bold,
        )
        SectionLabel("SEDANG DI CHANNEL")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (list.isEmpty()) {
                item {
                    Text(
                        "Belum ada orang lain. Pastikan HP lain membuka channel yang sama.",
                        color = TextDim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
            items(list, key = { it.id }) { m -> MemberRow(m) }
            item { SelfRow(state) }
        }
    }
}

@Composable
private fun MemberRow(m: MemberUi) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (m.speaking) GreenBg else Card)
            .then(if (m.speaking) Modifier.border(1.5.dp, Green, shape) else Modifier)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val (bg, fg) = avatarColors(m.id)
        Avatar(m.avatar, m.name, bg to fg, status = if (m.direct) DotDirect else DotRelay)
        Column(Modifier.weight(1f)) {
            Text(
                m.name, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (m.direct) "langsung" else "lewat relay",
                color = TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        // Badge di kanan selalu dapat tempat; teks di kiri yang dipotong.
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                m.speaking -> TalkBars()
                m.muted -> Badge(Color(0xFF1B3A5A)) {
                    Icon(painterResource(R.drawable.ic_mic_off), "mic mati", tint = Color(0xFF9FD0FF), modifier = Modifier.size(14.dp))
                }
            }
            when (m.mode) {
                TalkMode.PTT -> Badge(Color(0xFF4A3A14)) { BadgeText("PTT", Color(0xFFFFD666)) }
                TalkMode.OPEN_MIC -> Badge(Color(0xFF1B3A5A)) { BadgeText("TEL", Color(0xFF9FD0FF)) }
                null -> {}
            }
        }
    }
}

@Composable
private fun SelfRow(state: HtUiState) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .border(1.dp, Color(0xFF4A4D52), shape)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Ketuk foto sendiri untuk menggantinya.
        val pick = rememberAvatarPicker()
        Box(Modifier.clickable(onClick = pick)) {
            Avatar(state.myAvatar, state.myName, SelfAvatarColors, status = null)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Green),
                contentAlignment = Alignment.Center,
            ) { Text("✎", color = Color(0xFF0C2A17), fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        }
        Column(Modifier.weight(1f)) {
            Text(
                "Kamu (${state.myName})", fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${routeName(state.route, state)} · mode ${state.mode.label}",
                color = TextDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (state.mode == TalkMode.OPEN_MIC && state.muted) {
            Badge(Color(0xFF1B3A5A)) {
                Icon(painterResource(R.drawable.ic_mic_off), "mic mati", tint = Color(0xFF9FD0FF), modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun Avatar(image: ByteArray?, name: String, colors: Pair<Color, Color>, status: Color?) {
    Box(Modifier.size(40.dp)) {
        AvatarCircle(image, name, colors, 40.dp, fontSize = 14.sp)
        if (status != null) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(13.dp)
                    .clip(CircleShape)
                    .background(Card)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(status)
            )
        }
    }
}

@Composable
private fun Badge(bg: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 6.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun BadgeText(text: String, color: Color) =
    Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)

/** Lima bilah kecil yang naik-turun, penanda orang ini sedang bicara. */
@Composable
private fun TalkBars() {
    val t = rememberInfiniteTransition(label = "talk")
    Row(
        Modifier.height(18.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        for (i in 0 until 5) {
            val h by t.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(260 + i * 70), RepeatMode.Reverse),
                label = "bar$i",
            )
            Box(
                Modifier
                    .width(3.dp)
                    .height(18.dp * h)
                    .background(Green, RoundedCornerShape(1.dp))
            )
        }
    }
}
