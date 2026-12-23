package id.ht.offline.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.app.ActivityOptionsCompat
import app.cash.paparazzi.DeviceConfig
import id.ht.offline.chat.ChatItem
import id.ht.offline.chat.ChatKind
import id.ht.offline.chat.ChatRuntime
import id.ht.offline.chat.ChatSync
import id.ht.offline.chat.ChatUiState
import app.cash.paparazzi.Paparazzi
import id.ht.offline.audio.AudioRoute
import id.ht.offline.data.TalkMode
import id.ht.offline.service.HtUiState
import id.ht.offline.service.MemberUi
import org.junit.Rule
import org.junit.Test

/**
 * Screenshot untuk README, dirender langsung dari layar aplikasi di komputer.
 * Jalankan: gradlew recordPaparazziDebug, hasilnya di app/src/test/snapshots/images.
 */
class ScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, showSystemUi = false, maxPercentDifference = 0.1)

    private val members = listOf(
        MemberUi(101, "Andi", direct = true, mode = TalkMode.PTT, avatar = res("avatar_andi.jpg")),
        MemberUi(202, "Citra", direct = true, mode = TalkMode.OPEN_MIC, avatar = res("avatar_citra.jpg")),
        MemberUi(303, "Dodi", direct = false, mode = TalkMode.OPEN_MIC, muted = true),
    )

    private val base = HtUiState(
        running = true,
        channel = 3,
        myName = "Budi",
        members = members,
        routes = listOf(AudioRoute.SPEAKER, AudioRoute.EARPIECE, AudioRoute.BLUETOOTH),
        btName = "Galaxy Buds2",
        myAvatar = res("avatar_budi.jpg"),
    )

    private fun shot(state: HtUiState, levels: PreviewLevels, locked: Boolean = false, sheet: (@Composable () -> Unit)? = null) {
        paparazzi.snapshot {
            CompositionLocalProvider(LocalPreviewLevels provides levels) {
                WithResultRegistry {
                    Box(Modifier.fillMaxSize()) {
                        RadioScreen(state, locked = locked, onLockChange = {}, onChannelStep = {}, onMenu = {})
                        if (sheet != null) SheetFrame(sheet)
                    }
                }
            }
        }
    }

    @Test
    fun ptt_receive() {
        ChatRuntime.state.value = ChatUiState(unread = 3)
        try {
            shotReceive()
        } finally {
            ChatRuntime.state.value = ChatUiState()
        }
    }

    private fun shotReceive() = shot(
        base.copy(talker = "Andi", speakers = listOf("Andi"), members = members.map { it.copy(speaking = it.id == 101) }),
        PreviewLevels(mic = 0f, rx = 0.72f),
    )

    @Test
    fun ptt_talk() = shot(
        base.copy(transmitting = true),
        PreviewLevels(mic = 0.8f, rx = 0f, txSeconds = 7),
    )

    @Test
    fun telepon() = shot(
        base.copy(
            mode = TalkMode.OPEN_MIC,
            route = AudioRoute.BLUETOOTH,
            selfSpeaking = true,
            speakers = listOf("Citra"),
            members = members.map { it.copy(speaking = it.id == 202) },
        ),
        PreviewLevels(mic = 0.62f, rx = 0.55f, threshold = 0.36f),
    )

    @Test
    fun lock() = shot(base, PreviewLevels(0f, 0f), locked = true)

    @Test
    fun panel_suara() {
        val s = base.copy(mode = TalkMode.OPEN_MIC, route = AudioRoute.BLUETOOTH)
        shot(s, PreviewLevels(0.2f, 0f, 0.36f)) { AudioSheetContent(s) }
    }

    @Test
    fun daftar_anggota() {
        val s = base.copy(
            mode = TalkMode.OPEN_MIC,
            route = AudioRoute.BLUETOOTH,
            speakers = listOf("Citra"),
            members = members.map { it.copy(speaking = it.id == 202) },
        )
        shot(s, PreviewLevels(0.1f, 0.5f, 0.36f)) { MembersSheetContent(s) }
    }

    private fun chatItem(
        id: Long, origin: Int, name: String, minute: Int, kind: ChatKind = ChatKind.TEXT, text: String = "",
        mine: Boolean = false, thumb: ByteArray? = null, file: String? = null, progress: Float = 1f,
        duration: Int = 0, w: Int = 0, h: Int = 0, size: Int = 0,
    ) = ChatItem(
        id, origin, name, 1_766_540_000_000L + minute * 60_000L, kind, text, mine, thumb, file, progress,
        duration, w, h, size,
    )

    private val chatItems = listOf(
        chatItem(1, 101, "Andi", 12, text = "Rute lewat jalur utara, kumpul di pos 2 ya"),
        chatItem(2, 202, "Citra", 14, ChatKind.IMAGE, thumb = res("thumb_photo.jpg"), file = "x", w = 1280, h = 860),
        chatItem(3, 202, "Citra", 14, text = "Ini titik kumpulnya"),
        chatItem(
            4, 303, "Dodi", 16, ChatKind.VIDEO, thumb = res("thumb_video.jpg"),
            progress = 0.42f, duration = 18_000, w = 640, h = 360, size = 2_100_000,
        ),
        chatItem(5, 77, "Budi", 17, text = "Siap, otw ke sana", mine = true),
    )

    @Test
    fun chat() = paparazzi.snapshot {
        WithResultRegistry { ChatContent(
            base.copy(speakers = listOf("Andi")),
            ChatUiState(chatItems, sync = ChatSync("Andi", 18, 18, done = true)),
            onBack = {},
        ) }
    }

    @Test
    fun chat_sync() = paparazzi.snapshot {
        WithResultRegistry { ChatContent(
            base,
            ChatUiState(
                listOf(chatItems[0], chatItems[1].copy(file = null, progress = 0.1f, size = 210_000)),
                sync = ChatSync("Andi", 12, 18, done = false),
            ),
            onBack = {},
        ) }
    }
}

private fun res(name: String): ByteArray? = ScreenshotTest::class.java.classLoader?.getResourceAsStream(name)?.use { it.readBytes() }

/** Layar chat memakai pemilih foto; di screenshot cukup registry kosong. */
@Composable
private fun WithResultRegistry(content: @Composable () -> Unit) {
    val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) = Unit
        }
    }
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner, content = content)
}

/** Tiruan bottom sheet (ModalBottomSheet terbuka di jendela terpisah yang tidak ikut dirender). */
@Composable
private fun SheetFrame(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xFF202226), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 12.dp)
                    .size(width = 40.dp, height = 4.dp)
                    .background(Color(0xFF5A5D63), RoundedCornerShape(2.dp))
            )
            CompositionLocalProvider(LocalContentColor provides Color(0xFFE4E6EA)) {
                Box(Modifier.fillMaxWidth()) { content() }
            }
        }
    }
}
