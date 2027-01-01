package studio.audio

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog

private data class GroupChoice(val id: String, val name: String, val count: Int, val icon: Glyph)

@Composable
internal fun GroupPicker(
    shelf: LibraryShelf,
    select: (String) -> Unit,
    dismiss: () -> Unit
) {
    val book = shelf.book
    val current = shelf.visible
    val colors = MaterialTheme.colorScheme
    val groups = remember(book) {
        buildList {
            add(GroupChoice(ALL_MUSIC, book.groupName(ALL_MUSIC), book.tracks.size, Glyph.Library))
            add(GroupChoice(FAVORITES, book.groupName(FAVORITES), book.likes.size, Glyph.Favorite))
            add(GroupChoice(UP_NEXT, book.groupName(UP_NEXT), book.lineup.size, Glyph.QueueMusic))
            for (list in book.lists) add(GroupChoice(list.id, list.name, list.ids.size, Glyph.Album))
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val choices = remember(groups, query) {
        val key = searchKey(query)
        if (key.isEmpty()) groups else groups.filter { key in searchKey(it.name) }
    }
    val a = LocalAppearance.current
    val blur = overlayBlur()
    Dialog(onDismissRequest = dismiss) {
        OverlayWindow(blur)
        Surface(modifier = Modifier.fillMaxWidth().insetGlass(overlayTint(blur), a.radius.dp),
            color = if (a.liquidGlass) Color.Transparent else colors.surface,
            contentColor = colors.onSurface,
            shape = if (a.liquidGlass) MaterialTheme.shapes.large else MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(appText(R.string.ui_playlists), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = dismiss) { StudioIcon(Glyph.Close, appText(R.string.ui_close_list)) }
                }
                if (groups.size > 3) {
                    LibraryQuery(query, { query = it }, appText(R.string.ui_find_playlist))
                    Spacer(Modifier.height(6.dp))
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 386.dp).selectableGroup(),
                    state = key(query) { rememberLazyListState() },
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (choices.isEmpty()) item {
                        Text(appText(R.string.ui_no_playlists_with_this_name), Modifier.padding(12.dp),
                            color = colors.onSurfaceVariant)
                    }
                    items(choices, key = { it.id }) { choice ->
                        val active = current == choice.id
                        Row(
                            Modifier.fillMaxWidth().then(if (LocalAppearance.current.expressive) {
                                Modifier.trackSurface(choice == choices.first(), choice == choices.last(), active)
                            } else Modifier.clip(MaterialTheme.shapes.medium)
                                .then(if (active) Modifier.studioFill(colors.primaryContainer, colors.primary.copy(.18f))
                                    else Modifier))
                                .selectable(active, role = Role.RadioButton) { select(choice.id) }
                                .heightIn(min = 60.dp).padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioIcon(choice.icon, null, Modifier.size(21.dp), colors.primary)
                            Column(Modifier.weight(1f)) {
                                Text(choice.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text(trackCountText(choice.count), fontSize = 12.sp, color = colors.onSurfaceVariant)
                            }
                            if (active) StudioIcon(Glyph.Check, appText(R.string.ui_group_picker_selected), Modifier.size(20.dp), colors.primary)
                        }
                    }
                }
            }
        }
    }
}
