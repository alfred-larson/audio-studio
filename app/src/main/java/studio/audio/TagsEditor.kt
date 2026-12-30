package studio.audio

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun TagsAction(vm: StudioViewModel) {
    val audio = vm.source ?: return
    if (vm.loadProgress != null) return
    val plan = vm.exportPlan()
    val scheme = MaterialTheme.colorScheme
    if (!plan.hasTags) {
        if (vm.exportTags != null) {
            Text(appText(R.string.ui_to_save_tags_choose_wav_mp3_m4a),
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        return
    }
    val supportsArt = plan.format.canEmbedCover
    val title = if (supportsArt) appText(R.string.ui_tags_and_artwork) else appText(R.string.ui_track_tags)
    var edit by rememberSaveable(audio.pcm.name) { mutableStateOf(false) }
    var ready by remember(audio.pcm) { mutableStateOf(false) }
    LaunchedEffect(audio.pcm) {
        vm.awaitArtwork()
        ready = true
    }
    val tags = vm.exportTags
    val detail = when {
        !ready -> appText(R.string.ui_reading_tags)
        tags == null -> appText(R.string.ui_from_original)
        else -> listOf(tags.artist, tags.title).filter(String::isNotEmpty).joinToString(" — ")
            .ifBlank { appText(R.string.ui_custom) }
    }
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .clickable(enabled = ready && !vm.busy, role = Role.Button, onClickLabel = appText(R.string.ui_edit_tags)) {
                edit = true
            }.padding(vertical = 9.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        val bitmap = if (supportsArt) exportPicture(vm, tags?.coverKey) else null
        if (supportsArt && bitmap != null && tags?.includeCover != false) {
            Image(bitmap.asImageBitmap(), null, Modifier.size(44.dp).clip(MaterialTheme.shapes.small),
                contentScale = ContentScale.Crop)
        } else {
            StudioIcon(Glyph.Album, null, Modifier.size(28.dp), scheme.primary)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        StudioIcon(Glyph.Edit, null, Modifier.size(18.dp), scheme.primary)
    }
    if (edit && ready && !vm.busy) key(audio.pcm.name) {
        TagsDialog(vm, supportsArt) { edit = false }
    }
}

@Composable
private fun TagsDialog(vm: StudioViewModel, supportsArt: Boolean, close: () -> Unit) {
    val original = vm.sourceTags()
    val initial = vm.exportTags ?: original
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var artist by rememberSaveable { mutableStateOf(initial.artist) }
    var album by rememberSaveable { mutableStateOf(initial.album) }
    var year by rememberSaveable { mutableStateOf(initial.year) }
    var number by rememberSaveable { mutableStateOf(initial.number) }
    var cover by rememberSaveable { mutableStateOf(initial.includeCover) }
    var image by rememberSaveable { mutableStateOf(initial.coverKey) }
    var loading by remember { mutableStateOf(false) }
    val yearOk = TrackTags.validYear(year)
    val numberOk = TrackTags.validNumber(number)
    val next = TrackTags(title, artist, album, year, number, cover, image)
    fun fill(tags: TrackTags) {
        title = tags.title
        artist = tags.artist
        album = tags.album
        year = tags.year
        number = tags.number
        cover = tags.includeCover
        image = tags.coverKey
    }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_tags_editor_track_info)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(appText(R.string.ui_changes_apply_to_your_export_and_project),
                    style = MaterialTheme.typography.bodySmall)
                TagInput(appText(R.string.ui_name), title) { title = it }
                TagInput(appText(R.string.ui_artist), artist) { artist = it }
                TagInput(appText(R.string.ui_album), album) { album = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TagInput(appText(R.string.ui_year), year, Modifier.weight(.9f), yearOk, 4, KeyboardType.Number) {
                        year = it.filter { c -> c in '0'..'9' }
                    }
                    TagInput(appText(R.string.ui_track_no), number, Modifier.weight(1.1f), numberOk, 11) { number = it }
                }
                if (!yearOk || !numberOk) Text(
                    if (!yearOk) appText(R.string.ui_enter_a_four_digit_year_or_leave)
                    else appText(R.string.ui_enter_a_track_number_like_3_or),
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall
                )
                if (supportsArt) {
                    CoverSelection(vm, cover, image, { image = it }, { cover = it }, { loading = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(enabled = !loading, onClick = { fill(original) }) { Text(appText(R.string.ui_from_original)) }
                    TextButton(enabled = !loading, onClick = { fill(TrackTags(includeCover = false)) }) { Text(appText(R.string.ui_clear)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !loading && yearOk && numberOk,
                onClick = { vm.changeTags(next); close() }
            ) { Text(appText(R.string.ui_apply)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_cancel)) } }
    )
}

@Composable
private fun TagInput(
    label: String, value: String, modifier: Modifier = Modifier,
    valid: Boolean = true, limit: Int = TrackTags.MAX_TEXT,
    keyboard: KeyboardType = KeyboardType.Text,
    onValue: (String) -> Unit
) {
    OutlinedTextField(
        value, { onValue(it.take(limit).trimEnd { c -> c.isHighSurrogate() }) },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier.fillMaxWidth(),
        singleLine = true, isError = !valid,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard,
            imeAction = if (limit == 11) ImeAction.Done else ImeAction.Next
        )
    )
}
