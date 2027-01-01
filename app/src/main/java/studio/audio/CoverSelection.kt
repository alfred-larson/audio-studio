package studio.audio

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun exportPicture(vm: StudioViewModel, id: String?): Bitmap? {
    if (id == null) return vm.sourceArtwork.bitmap
    return key(id) {
        val picture by produceState<Bitmap?>(null) { value = vm.coverImages.preview(id) }
        picture
    }
}

@Composable
internal fun CoverSelection(
    vm: StudioViewModel,
    enabled: Boolean,
    selected: String?,
    onSelect: (String?) -> Unit,
    onEnable: (Boolean) -> Unit,
    onBusy: (Boolean) -> Unit
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val image = exportPicture(vm, selected)
    val choose = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null && !loading) {
            scope.launch {
                error = null
                loading = true
                onBusy(true)
                try {
                    val key = vm.coverImages.importPhoto(uri)
                    onSelect(key)
                    onEnable(true)
                } catch (_: Exception) {
                    ensureActive()
                    error = appText(R.string.ui_couldnt_open_this_photo_choose_an_image)
                } finally {
                    loading = false
                    onBusy(false)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shape = MaterialTheme.shapes.medium
            val preview = Modifier.size(64.dp).clip(shape)
            if (enabled && image != null) {
                Image(image.asImageBitmap(), appText(R.string.ui_export_artwork), preview, contentScale = ContentScale.Fit)
            } else {
                Surface(preview.insetGlass(), color = if (LocalAppearance.current.liquidGlass) Color.Transparent
                    else MaterialTheme.colorScheme.surfaceVariant, shape = shape) {
                    Box(contentAlignment = Alignment.Center) {
                        StudioIcon(Glyph.Album, null, Modifier.size(28.dp))
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                TextButton(onClick = {
                    try {
                        choose.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                    } catch (_: android.content.ActivityNotFoundException) {
                        error = appText(R.string.ui_the_system_photo_picker_is_unavailable)
                    } catch (_: SecurityException) {
                        error = appText(R.string.ui_android_restricted_access_to_the_photo_picker)
                    }
                }, enabled = !loading) {
                    Text(if (selected == null) appText(R.string.ui_choose_artwork) else appText(R.string.ui_replace_photo))
                }
                if (selected != null) TextButton(
                    onClick = { error = null; onSelect(null); onEnable(true) },
                    enabled = !loading
                ) { Text(appText(R.string.ui_restore_original)) }
            }
        }
        if (loading) StudioProgress(Modifier.fillMaxWidth())
        if (selected != null || vm.sourceArtwork.bitmap != null) {
            ToggleRow(appText(R.string.ui_save_artwork), enabled, Glyph.Album, onEnable)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}
