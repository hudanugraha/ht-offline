package id.ht.offline.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.ht.offline.R
import id.ht.offline.audio.AudioRoute
import id.ht.offline.data.Prefs
import id.ht.offline.service.HtRuntime
import id.ht.offline.service.HtUiState

private enum class Page { MAIN, MENU, SETTINGS, CHAT }

@Composable
fun HtApp(
    prefs: Prefs,
    onJoin: (Int) -> Unit,
    onChannelStep: (Int) -> Unit,
    onLeave: () -> Unit,
    onBatteryExemption: () -> Unit,
) {
    val state by HtRuntime.state.collectAsState()
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    var locked by rememberSaveable { mutableStateOf(false) }
    // Kunci otomatis lepas bila keluar channel.
    LaunchedEffect(state.running) { if (!state.running) locked = false }

    when (page) {
        Page.SETTINGS -> {
            BackHandler { page = if (state.running) Page.MENU else Page.MAIN }
            SettingsScreen(state, prefs, onBatteryExemption, onBack = { page = if (state.running) Page.MENU else Page.MAIN })
        }
        Page.CHAT -> {
            LaunchedEffect(state.running) { if (!state.running) page = Page.MAIN }
            ChatScreen(state, onBack = { page = Page.MAIN })
        }
        Page.MENU -> {
            LaunchedEffect(state.running) { if (!state.running) page = Page.MAIN }
            BackHandler { page = Page.MAIN }
            MenuScreen(
                state,
                onBack = { page = Page.MAIN },
                onSettings = { page = Page.SETTINGS },
                onLeave = {
                    page = Page.MAIN
                    onLeave()
                },
            )
        }
        Page.MAIN ->
            if (state.running) {
                RadioScreen(
                    state,
                    locked = locked,
                    onLockChange = { locked = it },
                    onChannelStep = onChannelStep,
                    onMenu = { page = Page.MENU },
                    onChat = { page = Page.CHAT },
                )
            } else {
                HomeScreen(prefs, onJoin, onSettings = { page = Page.SETTINGS })
            }
    }
}

// -------------------------------------------------------------------- beranda (pertama kali / setelah keluar)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(prefs: Prefs, onJoin: (Int) -> Unit, onSettings: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(prefs.name) }
    var channel by rememberSaveable { mutableIntStateOf(prefs.channel) }
    var avatar by remember { mutableStateOf(prefs.avatar) }
    val pickAvatar = rememberAvatarPicker { avatar = it }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    androidx.compose.material3.TextButton(onClick = onSettings) { Text("Pengaturan") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .padding(16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Foto avatar: dipilih dari galeri, terlihat oleh semua orang di channel.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.clickable(onClick = pickAvatar)) {
                    AvatarCircle(
                        avatar, name.ifBlank { "?" },
                        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
                        72.dp,
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) { Text("✎", color = MaterialTheme.colorScheme.onPrimary, fontSize = 13.sp) }
                }
                Column {
                    Text("Foto avatar", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Terlihat oleh semua orang di channel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        androidx.compose.material3.TextButton(onClick = pickAvatar) {
                            Text(if (avatar == null) "Pilih dari galeri" else "Ganti")
                        }
                        if (avatar != null) {
                            androidx.compose.material3.TextButton(onClick = { setAvatar(prefs, null); avatar = null }) {
                                Text("Hapus")
                            }
                        }
                    }
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(20) },
                label = { Text("Nama kamu") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Pilih channel", style = MaterialTheme.typography.labelLarge)
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(16) { i ->
                    val ch = i + 1
                    val selected = ch == channel
                    Surface(
                        onClick = { channel = ch },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.aspectRatio(1.4f),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("$ch", fontSize = 18.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
            Text(
                "Semua HP harus memilih channel yang sama. Bluetooth dan Wi-Fi harus menyala; internet tidak diperlukan. " +
                    "Setelah ini aplikasi langsung masuk ke channel terakhir setiap kali dibuka.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = {
                    prefs.name = name
                    prefs.channel = channel
                    onJoin(channel)
                },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) { Text(if (name.isBlank()) "Isi nama dulu" else "Masuk channel $channel") }
        }
    }
}

// -------------------------------------------------------------------- menu

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuScreen(state: HtUiState, onBack: () -> Unit, onSettings: () -> Unit, onLeave: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Menu · Channel ${state.channel}") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .padding(16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            var showMembers by remember { mutableStateOf(false) }
            if (showMembers) MembersSheet(state, onDismiss = { showMembers = false })
            val relay = state.members.count { !it.direct }
            Text(
                "Kamu: ${state.myName} · ${state.members.size} terhubung" + if (relay > 0) " ($relay lewat relay)" else "",
                style = MaterialTheme.typography.titleSmall,
            )
            OutlinedButton(onClick = { showMembers = true }, modifier = Modifier.fillMaxWidth()) { Text("Daftar anggota") }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) { Text("Pengaturan") }
            Button(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text("Keluar channel") }
        }
    }
}

// -------------------------------------------------------------------- pengaturan

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    state: HtUiState,
    prefs: Prefs,
    onBatteryExemption: () -> Unit,
    onBack: () -> Unit,
) {
    var volumePtt by remember { mutableStateOf(prefs.volumePtt) }
    var roger by remember { mutableStateOf(prefs.rogerBeep) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Pengaturan") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Suara", style = MaterialTheme.typography.titleSmall)
            Text(
                "Output dan mic (termasuk TWS) dipilih dari layar utama: ketuk label SPK/TWS di sebelah lampu. " +
                    "TWS yang tersambung otomatis dipakai.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            SwitchRow("PTT pakai tombol volume", "Berlaku saat aplikasi terbuka di layar", volumePtt) {
                volumePtt = it; prefs.volumePtt = it
            }
            SwitchRow("Roger beep", "Bunyi saat lawan bicara selesai", roger) {
                roger = it; prefs.rogerBeep = it
            }

            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("Tetap aktif di latar belakang", style = MaterialTheme.typography.titleSmall)
            Text(
                "Di HP Xiaomi, Oppo, Vivo, dan realme, aktifkan juga Autostart / izinkan aktivitas latar belakang " +
                    "di pengaturan aplikasi, lalu kunci aplikasi di menu recent apps.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onBatteryExemption, modifier = Modifier.fillMaxWidth()) {
                Text("Matikan optimasi baterai")
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
