package id.ht.offline.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.ht.offline.data.Avatar
import id.ht.offline.data.Prefs
import id.ht.offline.service.HtRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lingkaran avatar: foto bila ada, kalau tidak inisial nama dengan warna tetap per orang. */
@Composable
internal fun AvatarCircle(
    image: ByteArray?,
    name: String,
    colors: Pair<Color, Color>,
    size: Dp,
    fontSize: TextUnit = (size.value * 0.36f).sp,
    modifier: Modifier = Modifier,
) {
    val bmp = remember(image) { image?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } }
    Box(
        modifier.size(size).clip(CircleShape).background(colors.first),
        contentAlignment = Alignment.Center,
    ) {
        if (bmp != null) {
            Image(bmp, null, Modifier.size(size), contentScale = ContentScale.Crop)
        } else {
            Text(initialsOf(name), color = colors.second, fontSize = fontSize, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * Pemilih foto avatar dari galeri. Foto dipotong persegi, dikecilkan, disimpan seperti nama,
 * dan (bila sedang di channel) langsung dikirim ke semua orang.
 * @return fungsi untuk membuka galeri.
 */
@Composable
internal fun rememberAvatarPicker(onChanged: (ByteArray?) -> Unit = {}): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { Avatar.fromUri(context, uri) }.getOrNull() }
            if (bytes == null) {
                Toast.makeText(context, "Foto tidak bisa dibuka", Toast.LENGTH_SHORT).show()
                return@launch
            }
            setAvatar(Prefs(context), bytes)
            onChanged(bytes)
        }
    }
    return { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

internal fun setAvatar(prefs: Prefs, bytes: ByteArray?) {
    prefs.avatar = bytes
    HtRuntime.engine?.setAvatar(bytes)
}

internal val SelfAvatarColors = Color(0xFF3D4046) to Color(0xFFE4E6EA)
