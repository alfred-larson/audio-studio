package studio.audio

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun PlaylistNameDialog(
    shelf: LibraryShelf,
    editing: UserPlaylist? = null,
    incoming: List<LibraryTrack> = emptyList(),
    close: () -> Unit
) {
    var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    val valid = shelf.initialized && shelf.book.validName(name, editing?.id)
    val duplicate = name.isNotBlank() && !valid
    fun finish() {
        if (!valid) return
        if (editing == null) shelf.create(name, incoming) else shelf.rename(editing.id, name)
        close()
    }
    StudioDialog(
        onDismissRequest = close,
        title = { Text(if (editing == null) appText(R.string.ui_new_playlist) else appText(R.string.ui_edit_name)) },
        text = {
            StudioTextField(
                value = name, onValueChange = { name = it.take(PLAYLIST_NAME_LIMIT) },
                singleLine = true, label = { Text(appText(R.string.ui_name)) }, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() }),
                isError = duplicate,
                supportingText = {
                    when {
                        duplicate -> Text(appText(R.string.ui_a_playlist_with_this_name_already_exists))
                        incoming.isNotEmpty() -> Text(trackCountText(incoming.size))
                        else -> Text("${name.length} / $PLAYLIST_NAME_LIMIT")
                    }
                }
            )
        },
        confirmButton = {
            TextButton(onClick = ::finish, enabled = valid) { Text(if (editing == null) appText(R.string.ui_create) else appText(R.string.ui_save)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_cancel)) } }
    )
}

@Composable
internal fun ChoosePlaylistDialog(shelf: LibraryShelf, tracks: List<LibraryTrack>, close: () -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val project = tracks.singleOrNull()?.takeIf { it.projectKey != null }
    if (creating || (project == null && shelf.book.lists.isEmpty())) {
        PlaylistNameDialog(shelf, incoming = tracks, close = close)
        return
    }
    StudioDialog(
        onDismissRequest = close,
        title = { Text(if (project != null) appText(R.string.ui_play_project) else appText(R.string.ui_catalog_panel_add_to_playlist)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp)) {
                if (project != null) item {
                    Text(appText(R.string.ui_the_player_will_use_the_last_saved)+project.title+appText(R.string.ui_no_export_needed),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    val linked = project.uri in shelf.book.byId
                    TextButton(onClick = { shelf.addTo(ALL_MUSIC, tracks); close() }, enabled = !linked) {
                        StudioIcon(if (linked) Glyph.Check else Glyph.Library, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (linked) appText(R.string.ui_already_in_my_music) else appText(R.string.ui_add_to_my_music))
                    }
                    val liked = project.uri in shelf.book.liked
                    TextButton(onClick = { shelf.addTo(FAVORITES, tracks); close() }, enabled = !liked) {
                        StudioIcon(if (liked) Glyph.Check else Glyph.Favorite, null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (liked) appText(R.string.ui_already_in_favorites) else appText(R.string.ui_add_to_favorites))
                    }
                }
                item {
                    TextButton(onClick = { creating = true }) {
                        StudioIcon(Glyph.Add, null)
                        Spacer(Modifier.width(6.dp))
                        Text(appText(R.string.ui_new_playlist))
                    }
                }
                items(shelf.book.lists, key = { it.id }) { list ->
                    val hasAll = remember(tracks, list) {
                        val included = list.ids.toHashSet()
                        tracks.all { it.uri in included }
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .clickable(enabled = !hasAll) { shelf.addTo(list.id, tracks); close() }
                            .heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TrackLabels(Modifier.weight(1f), list.name, trackCountText(list.ids.size), scrollTitle = true)
                        StudioIcon(if (hasAll) Glyph.Check else Glyph.Add, if (hasAll) appText(R.string.ui_already_added) else appText(R.string.ui_add))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(appText(R.string.ui_close)) } }
    )
}

@Composable
internal fun FillPlaylistDialog(shelf: LibraryShelf, id: String, close: () -> Unit) {
    val book = shelf.book
    var query by rememberSaveable { mutableStateOf("") }
    val available = remember(book, id) {
        val existing = book.group(id).mapTo(HashSet()) { it.uri }
        book.tracks.filterNot { it.uri in existing }
    }
    val matching = matchingTracks(available, query)
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val all = matching.isNotEmpty() && matching.all { it.uri in selected }
    StudioDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_add_tracks)) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (available.isEmpty()) {
                    Text(if (book.tracks.isEmpty()) appText(R.string.ui_add_music_to_all_tracks_first) else appText(R.string.ui_all_tracks_are_already_added))
                } else {
                    LibraryQuery(query, { query = it }, appText(R.string.ui_find_a_track))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(trackCountText(selected.size), modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(enabled = matching.isNotEmpty(), onClick = {
                            val ids = matching.map { it.uri }
                            selected = if (all) selected - ids.toSet() else selected + ids
                        }) { Text(if (all) appText(R.string.ui_deselect) else appText(R.string.ui_select_all)) }
                    }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 330.dp)) {
                        if (matching.isEmpty()) item { Text(appText(R.string.ui_nothing_found)) }
                        items(matching, key = { it.uri }) { track ->
                            val checked = track.uri in selected
                            Row(
                                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                                    .toggleable(checked, role = Role.Checkbox) {
                                        selected = if (it) selected + track.uri else selected - track.uri
                                    }.heightIn(min = 54.dp).padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StudioChoiceMark(checked)
                                Spacer(Modifier.width(12.dp))
                                TrackLabels(Modifier.weight(1f), track.title, track.detail, scrollTitle = true)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (available.isNotEmpty()) TextButton(
                enabled = selected.isNotEmpty(),
                onClick = { shelf.addTo(id, available.filter { it.uri in selected }); close() }
            ) { Text(appText(R.string.ui_add)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(appText(R.string.ui_close)) } }
    )
}
