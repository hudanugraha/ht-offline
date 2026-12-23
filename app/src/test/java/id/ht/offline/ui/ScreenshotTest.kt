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
import app.cash.paparazzi.DeviceConfig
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
        MemberUi(101, "Andi", direct = true, mode = TalkMode.PTT),
        MemberUi(202, "Citra", direct = true, mode = TalkMode.OPEN_MIC),
        MemberUi(303, "Dodi", direct = false, mode = TalkMode.OPEN_MIC, muted = true),
    )

    private val base = HtUiState(
        running = true,
        channel = 3,
        myName = "Budi",
        members = members,
        routes = listOf(AudioRoute.SPEAKER, AudioRoute.EARPIECE, AudioRoute.BLUETOOTH),
        btName = "Galaxy Buds2",
    )

    private fun shot(state: HtUiState, levels: PreviewLevels, locked: Boolean = false, sheet: (@Composable () -> Unit)? = null) {
        paparazzi.snapshot {
            CompositionLocalProvider(LocalPreviewLevels provides levels) {
                Box(Modifier.fillMaxSize()) {
                    RadioScreen(state, locked = locked, onLockChange = {}, onChannelStep = {}, onMenu = {})
                    if (sheet != null) SheetFrame(sheet)
                }
            }
        }
    }

    @Test
    fun ptt_receive() = shot(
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
