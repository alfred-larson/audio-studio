package studio.audio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@Composable
internal fun TranslatedLyrics(
    session: TranslationSession, text: TimedText, active: Int, lyrics: @Composable (Map<Int, String>) -> Unit
) {
    val lines = remember(text) { text.translatable() }
    LaunchedEffect(lines) { session.open(lines) }
    if (lines.isEmpty()) { lyrics(emptyMap()); return }
    val language = session.language
    var picking by remember { mutableStateOf(false) }
    if (picking) LanguagePicker(language, { picking = false }) {
        session.select(it)
        picking = false
    }

    val checked = session.ready && session.lines == lines
    val values = if (checked) session.values else emptyMap()
    val busy = checked && session.busy
    val visible = checked && session.visible
    val complete = values.size == lines.size
    val error = session.error
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = maxWidth.value / LocalDensity.current.fontScale
            val narrow = available < 350
            val compact = available < 290
            val inset = if (compact) 6.dp else 12.dp
            Row(Modifier.fillMaxWidth().padding(start = inset, end = inset + 4.dp, top = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                    .clickable(enabled = checked) { session.toggle(active) }
                    .heightIn(min = 48.dp).padding(horizontal = if (compact) 6.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (busy) Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { values.size.toFloat() / lines.size },
                            modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        StudioIcon(Glyph.Close, appText(R.string.ui_cancel_translation), Modifier.size(14.dp))
                    } else StudioIcon(Glyph.Translate, if (narrow) appText(R.string.ui_translation_controls_translation) else null,
                        Modifier.size(if (compact) 19.dp else 22.dp), colors.primary)
                    Spacer(Modifier.width(9.dp))
                    Column {
                        val label = when {
                            busy && narrow -> "${values.size} / ${lines.size}"
                            busy -> appText(R.string.ui_translation, values.size, lines.size)
                            complete && narrow -> if (visible) appText(R.string.ui_hide) else appText(R.string.ui_show)
                            complete && visible -> appText(R.string.ui_hide_translation)
                            complete -> appText(R.string.ui_show_translation)
                            error.isNotEmpty() -> appText(R.string.ui_try_again)
                            values.isNotEmpty() -> appText(R.string.ui_continue)
                            else -> appText(R.string.ui_translate)
                        }
                        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp,
                            color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!busy && !complete && error.isBlank())
                            Text(appText(R.string.ui_bilibili_will_receive_the_lyrics), fontSize = 11.sp, lineHeight = 14.sp,
                                color = colors.onSurface.copy(.73f))
                    }
                }
                Surface(onClick = { picking = true }, modifier = Modifier.widthIn(max = 146.dp)
                    .insetGlass(radius = 32.dp), shape = CircleShape,
                    color = if (LocalAppearance.current.liquidGlass) Color.Transparent else colors.onSurface.copy(.09f),
                    contentColor = colors.onSurface) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 7.dp, bottom = 7.dp)) {
                        Text(if (compact) language.uppercase(Locale.ROOT) else languageLabel(language), Modifier.weight(1f, fill = false),
                            fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        StudioIcon(Glyph.ExpandMore, appText(R.string.ui_translate_to), Modifier.size(18.dp))
                    }
                }
            }
        }
        if (error.isNotBlank()) Text(error, Modifier.padding(horizontal = 22.dp),
            style = MaterialTheme.typography.bodySmall, color = colors.error)
        Box(Modifier.fillMaxWidth().weight(1f)) { lyrics(if (visible) values else emptyMap()) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguagePicker(current: String, close: () -> Unit, select: (String) -> Unit) {
    val codes = remember(current) {
        (listOf(current, "ru", "en", "uk") + translationLanguages.sortedBy(::languageLabel)).distinct()
    }
    val nativeNames = remember(codes) { codes.associateWith { code ->
        val locale = Locale.forLanguageTag(code)
        locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
    } }
    var search by remember { mutableStateOf("") }
    val matches = remember(codes, search) {
        codes.filter {
            languageLabel(it).contains(search.trim(), true) ||
                nativeNames.getValue(it).contains(search.trim(), true) || it.equals(search.trim(), true)
        }
    }
    StudioSheet(onDismissRequest = close) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 22.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(appText(R.string.ui_translate_to), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close)) }
            }
            Text(appText(R.string.ui_when_you_tap_translate_only_the_lyrics) +
                appText(R.string.ui_the_translation_is_stored_on_this_device), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            StudioTextField(search, { search = it.take(50) }, singleLine = true,
                leadingIcon = { StudioIcon(Glyph.Search, null) }, placeholder = { Text(appText(R.string.ui_find_language)) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
            LazyColumn(Modifier.weight(1f, fill = false)) {
                if (matches.isEmpty()) item {
                    Text(appText(R.string.ui_language_not_found), Modifier.padding(vertical = 18.dp))
                }
                items(matches, key = { it }) { code ->
                    Row(Modifier.fillMaxWidth().clickable { select(code) }.heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            val label = languageLabel(code)
                            Text(label, fontWeight = if (current == code) FontWeight.Bold else FontWeight.Medium)
                            val native = nativeNames.getValue(code)
                            if (!native.equals(label, true)) Text(native, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (current == code) StudioIcon(Glyph.Check, appText(R.string.ui_group_picker_selected), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
