package id.ht.offline.ui

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import id.ht.offline.R
import id.ht.offline.chat.ChatItem
import id.ht.offline.chat.ChatKind
import id.ht.offline.chat.ChatRuntime
import id.ht.offline.chat.ChatUiState
import id.ht.offline.service.HtRuntime
import id.ht.offline.service.HtUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Bg = Color(0xFF17191C)
private val BarBg = Color(0xFF202226)
private val Bubble = Color(0xFF2B2E33)
private val BubbleMine = Color(0xFF2D4A3A)
private val TextMain = Color(0xFFE4E6EA)
private val TextDim = Color(0xFF9AA0A8)
private val Blue = Color(0xFF7FB5FF)
private val BlueBg = Color(0xFF1B2C40)

@Composable
fun ChatScreen(state: HtUiState, onBack: () -> Unit) {
    val chat by ChatRuntime.state.collectAsState()
    // Selama jendela ini terbuka, pesan baru langsung dianggap terbaca.
    DisposableEffect(Unit) {
        ChatRuntime.open = true
        HtRuntime.engine?.chat?.clearToast()
        onDispose { ChatRuntime.open = false }
    }
    LaunchedEffect(chat.unread) { if (chat.unread > 0) HtRuntime.engine?.chat?.markRead() }
    BackHandler(onBack = onBack)
    ChatContent(state, chat, onBack)
}

@Composable
internal fun ChatContent(state: HtUiState, chat: ChatUiState, onBack: () -> Unit) {
    var viewing by remember { mutableStateOf<ChatItem?>(null) }
    viewing?.let { MediaViewer(it) { viewing = null } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .systemBarsPadding()
            .imePadding(),
    ) {
        TopBar(state, onBack)

        val list = rememberLazyListState()
        LaunchedEffect(chat.items.size) { if (chat.items.isNotEmpty()) list.animateScrollToItem(chat.items.size) }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = list,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "sync") { SyncBanner(chat) }
            if (chat.items.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "Belum ada pesan. Pesan, gambar, dan video tersimpan selama kamu di channel ini, " +
                            "dan ikut disalin ke orang yang baru masuk.",
                        color = TextDim, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                    )
                }
            }
            items(chat.items, key = { it.id }) { MessageRow(it, onOpen = { m -> viewing = m }) }
        }

        InputBar()
    }
}

@Composable
private fun TopBar(state: HtUiState, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(BarBg).padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) { Text("←", color = TextMain, fontSize = 22.sp) }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text("Chat · Channel %02d".format(state.channel), color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "${state.members.size + 1} orang · tersimpan selama di channel",
                color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        // Status HT ringkas: tetap tahu siapa yang sedang bicara walau sedang chat.
        val speaking = state.speakers.firstOrNull()
        val label = when {
            state.transmitting || state.selfSpeaking -> "▲ KAMU"
            speaking != null -> "▼ ${speaking.uppercase()}"
            else -> "SIAGA"
        }
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(Bubble).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            val on = speaking != null || state.transmitting || state.selfSpeaking
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(if (state.transmitting || state.selfSpeaking) Color(0xFFFF4B3E) else if (on) Color(0xFF3CCF5A) else Color(0xFF4A4D52))
            )
            Text(label, color = Color(0xFFC9CCD1), fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
    }
}

@Composable
private fun SyncBanner(chat: ChatUiState) {
    val s = chat.sync ?: return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.clip(RoundedCornerShape(12.dp)).background(BlueBg).padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (s.done) {
                Text("Riwayat dimuat dari ${s.fromName} · ${s.received} pesan", color = Color(0xFFA9CDF5), fontSize = 12.sp)
            } else {
                Text("Menyalin riwayat chat dari ${s.fromName}…", color = Color(0xFFCFE3FF), fontSize = 13.sp)
                LinearProgressIndicator(
                    progress = { if (s.total > 0) s.received.toFloat() / s.total else 0f },
                    modifier = Modifier.width(200.dp).padding(vertical = 6.dp),
                    color = Blue, trackColor = Color(0xFF2D3F56),
                )
                Text("${s.received} dari ${s.total} pesan · gambar & video menyusul", color = Color(0xFFA9CDF5), fontSize = 11.sp)
            }
        }
    }
}

private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

@Composable
private fun MessageRow(m: ChatItem, onOpen: (ChatItem) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!m.mine) {
            val (bg, fg) = avatarColors(m.origin)
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(bg),
                contentAlignment = Alignment.Center,
            ) { Text(initialsOf(m.name), color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(6.dp))
        }
        Column(
            Modifier
                .widthIn(max = 260.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 14.dp, topEnd = 14.dp,
                        bottomStart = if (m.mine) 14.dp else 4.dp, bottomEnd = if (m.mine) 4.dp else 14.dp,
                    )
                )
                .background(if (m.mine) BubbleMine else Bubble)
                .padding(horizontal = 10.dp, vertical = 7.dp),
        ) {
            if (!m.mine) {
                Text(m.name, color = avatarColors(m.origin).first, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            when (m.kind) {
                ChatKind.TEXT -> Text(m.text, color = TextMain, fontSize = 15.sp)
                ChatKind.IMAGE, ChatKind.VIDEO -> MediaBox(m, onOpen)
            }
            Text(
                timeFmt.format(Date(m.time)) + if (m.mine && !m.preparing && m.error == null) " ✓" else "",
                color = Color(0xFF8D939B), fontSize = 10.sp,
                modifier = Modifier.align(Alignment.End).padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun MediaBox(m: ChatItem, onOpen: (ChatItem) -> Unit) {
    val ratio = if (m.width > 0 && m.height > 0) (m.width.toFloat() / m.height).coerceIn(0.6f, 1.8f) else 1.4f
    val full = rememberFileBitmap(if (m.kind == ChatKind.IMAGE) m.file else null)
    val thumb = remember(m.thumb) { m.thumb?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    Box(
        Modifier
            .padding(top = 3.dp)
            .width(220.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0E1013))
            .clickable(enabled = m.file != null) { onOpen(m) },
        contentAlignment = Alignment.Center,
    ) {
        val img = full ?: thumb
        if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        when {
            m.preparing -> Overlay {
                CircularProgressIndicator(color = Blue, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                Text(if (m.kind == ChatKind.VIDEO) "mengompres video…" else "menyiapkan…", color = TextMain, fontSize = 11.sp)
            }
            m.error != null -> Overlay {
                Text("Gagal: ${m.error}", color = Color(0xFFFFB4AB), fontSize = 12.sp, maxLines = 3)
                Text(
                    "Tutup", color = Blue, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { HtRuntime.engine?.chat?.dismissFailed(m.id) }.padding(4.dp),
                )
            }
            m.gone -> Overlay { Text("Dihapus karena memori chat penuh", color = TextDim, fontSize = 11.sp) }
            m.file == null -> Overlay {
                CircularProgressIndicator(
                    progress = { m.progress }, color = Blue, trackColor = Color.White.copy(alpha = 0.2f),
                    strokeWidth = 3.dp, modifier = Modifier.size(32.dp),
                )
                Text("%d%% · %s".format((m.progress * 100).toInt(), sizeText(m.size)), color = Color(0xFFCFE3FF), fontSize = 11.sp)
            }
            m.kind == ChatKind.VIDEO -> Box(
                Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) { Text("▶", color = Color.White, fontSize = 20.sp) }
        }
        if (m.kind == ChatKind.VIDEO && m.durationMs > 0) {
            val s = m.durationMs / 1000
            Text(
                "%d:%02d".format(s / 60, s % 60),
                color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun Overlay(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun InputBar() {
    var text by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri?.let { HtRuntime.engine?.chat?.sendMedia(it, ChatKind.IMAGE) }
    }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri?.let { HtRuntime.engine?.chat?.sendMedia(it, ChatKind.VIDEO) }
    }
    Row(
        Modifier.fillMaxWidth().background(BarBg).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            // Lampirkan gambar/video.
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Bubble).clickable { menu = true },
                contentAlignment = Alignment.Center,
            ) { Text("+", color = TextMain, fontSize = 24.sp) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Gambar") }, onClick = {
                    menu = false
                    pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                })
                DropdownMenuItem(text = { Text("Video (maks 30 detik)") }, onClick = {
                    menu = false
                    pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                })
            }
        }
        BasicTextField(
            value = text,
            onValueChange = { if (it.length <= 2000) text = it },
            textStyle = TextStyle(color = TextMain, fontSize = 15.sp),
            cursorBrush = SolidColor(Blue),
            maxLines = 4,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(Bubble)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            decorationBox = { inner ->
                if (text.isEmpty()) Text("Tulis pesan…", color = Color(0xFF8D939B), fontSize = 15.sp)
                inner()
            },
        )
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (text.isBlank()) Color(0xFF3A3D42) else Color(0xFF4FC27A))
                .clickable(enabled = text.isNotBlank()) {
                    HtRuntime.engine?.chat?.sendText(text)
                    text = ""
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("➤", color = if (text.isBlank()) TextDim else Color(0xFF0C2A17), fontSize = 18.sp)
        }
    }
}

/** Gambar atau video layar penuh. */
@Composable
private fun MediaViewer(m: ChatItem, onClose: () -> Unit) {
    val path = m.file ?: return
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            if (m.kind == ChatKind.IMAGE) {
                rememberFileBitmap(path, maxSide = 2048)?.let {
                    Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                }
            } else {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoPath(path)
                            setMediaController(MediaController(ctx).also { it.setAnchorView(this) })
                            setOnPreparedListener { start() }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Text(
                "✕", color = Color.White, fontSize = 22.sp,
                modifier = Modifier.align(Alignment.TopEnd).systemBarsPadding().padding(16.dp).clickable(onClick = onClose),
            )
        }
    }
}

/** Baca file gambar di latar, dikecilkan agar hemat memori. */
@Composable
private fun rememberFileBitmap(path: String?, maxSide: Int = 720): ImageBitmap? {
    val bmp by produceState<ImageBitmap?>(null, path) {
        value = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    return bmp
}

private fun sizeText(bytes: Int) = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000f)
    else -> "${bytes / 1000} KB"
}
