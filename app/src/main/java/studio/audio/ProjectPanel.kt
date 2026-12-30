package studio.audio

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

@Composable
private fun ProjectWave(item: StudioProject, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val bars = item.preview
    val left = item.session.start.toFloat() / item.frames
    val right = item.session.end.toFloat() / item.frames
    Canvas(modifier.clip(MaterialTheme.shapes.small).background(colors.primaryContainer).padding(7.dp)) {
        if (bars.isEmpty()) return@Canvas
        val step = size.width / bars.size
        val stroke = (step * .56f).coerceIn(1f, 4.dp.toPx())
        for ((i, volume) in bars.withIndex()) {
            val position = (i + .5f) / bars.size
            val color = colors.onPrimaryContainer.copy(alpha = if (position in left..right) .86f else .24f)
            val h = maxOf(1f, volume * .0049f * size.height)
            val x = (i + .5f) * step
            drawLine(color, Offset(x, center.y - h), Offset(x, center.y + h), stroke, StrokeCap.Round)
        }
    }
}

@Composable
private fun ProjectSubtitle(item: StudioProject, modifier: Modifier = Modifier) {
    val s = item.session
    val date = remember(item.modified) { DateFormat.getDateInstance(DateFormat.SHORT).format(Date(item.modified)) }
    val selection = formatTime(item.listeningFrames).substringBeforeLast('.')
    Text(listOfNotNull(selection, date, "A/B".takeIf { s.notes.alternate != null }).joinToString(" · "),
        modifier = modifier, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun HomeProjects(vm: StudioViewModel) {
    val shelf = vm.projects
    val items = shelf.index.projects
    if (items.isEmpty() && shelf.index.broken == 0 && shelf.error == null) return
    StudioCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(appText(R.string.ui_my_projects), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { shelf.show(ProjectPage.LIST) }) { Text(appText(R.string.ui_project_panel_all) + items.size) }
        }
        val width = 186.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.4f)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items.take(8), key = { it.id }) { item ->
                Column(Modifier.width(width).clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(.7f))
                    .clickable(enabled = !vm.busy && !shelf.busy, onClickLabel = appText(R.string.ui_open_project)) {
                        shelf.choose(item)
                    }.padding(10.dp)) {
                    ProjectWave(item, Modifier.fillMaxWidth().height(62.dp))
                    Spacer(Modifier.height(9.dp))
                    SongTitle(item.title, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    ProjectSubtitle(item)
                }
            }
        }
        if (shelf.index.broken > 0) Text(appText(R.string.ui_some_projects_are_unavailable), color = MaterialTheme.colorScheme.error)
        shelf.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun Projects(vm: StudioViewModel, open: (StudioProject) -> Unit) {
    val shelf = vm.projects
    fun close() { shelf.show(null) }
    when (shelf.page) {
        ProjectPage.LIST -> ProjectList(vm, ::close)
        ProjectPage.SAVE -> SaveProject(vm, ::close)
        null -> Unit
    }
    val chosen = shelf.chosen ?: return
    fun proceed() {
        shelf.choose(null)
        close()
        open(chosen)
    }
    if (vm.projectChanged()) {
        AlertDialog(
            onDismissRequest = { shelf.choose(null) },
            title = { Text(appText(R.string.ui_unsaved_changes)) },
            text = { Text(appText(R.string.ui_open_youll_lose_your_changes_to, chosen.title, vm.project?.title)) },
            confirmButton = { TextButton(onClick = ::proceed, enabled = !vm.busy) { Text(appText(R.string.ui_open_without_saving)) } },
            dismissButton = { TextButton(onClick = { shelf.choose(null) }) { Text(appText(R.string.ui_back)) } }
        )
    } else LaunchedEffect(chosen) { proceed() }
}

@Composable
private fun SaveProject(vm: StudioViewModel, close: () -> Unit) {
    val shelf = vm.projects
    val audio = vm.source
    val source = rememberSaveable { audio?.pcm?.name.orEmpty() }
    if (audio == null || audio.pcm.name != source) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val active = vm.project
    var copy by rememberSaveable { mutableStateOf(false) }
    val item = active.takeUnless { copy }
    var name by rememberSaveable(copy, source, item?.id) {
        mutableStateOf(item?.title ?: shelf.suggestedName(active?.title ?: audio.name.withoutAudioExtension()))
    }
    var add by rememberSaveable(copy, source, item?.id) { mutableStateOf(false) }
    val linked = item != null && item.libraryUri in vm.music.book.byId
    val label = projectTitle(name)
    val duplicate = shelf.index.projects.any { it.id != item?.id && it.title.equals(label, true) }
    val enabled = !vm.busy && !vm.streaming && shelf.ready && !shelf.busy && label.isNotBlank() && !duplicate
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (item == null) appText(R.string.ui_new_project) else appText(R.string.ui_save_project)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(72) }, enabled = !shelf.busy,
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(appText(R.string.ui_project_name)) }, isError = duplicate, shape = MaterialTheme.shapes.medium
                )
                if (duplicate) Text(appText(R.string.ui_this_name_is_taken), color = MaterialTheme.colorScheme.error)
                Text(appText(R.string.ui_this_device_will_keep_the_original_recording),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (linked) {
                    Text(appText(R.string.ui_playlists_will_use_this_version), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary)
                } else if (vm.music.initialized) {
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                        .toggleable(add, !shelf.busy, Role.Checkbox) { add = it }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(add, onCheckedChange = null)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(appText(R.string.ui_project_panel_add_to_my_music))
                            Text(appText(R.string.ui_play_with_effects_without_exporting), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (shelf.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                shelf.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (item != null) TextButton(onClick = { copy = true }, enabled = !shelf.busy) { Text(appText(R.string.ui_make_a_copy)) }
                TextButton(onClick = { shelf.show(ProjectPage.LIST) }, enabled = !shelf.busy) { Text(appText(R.string.ui_my_projects)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.saveProject(label, item, add && !linked) }, enabled = enabled) {
                Text(if (item == null) appText(R.string.ui_save) else appText(R.string.ui_update_project))
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(if (shelf.busy) appText(R.string.ui_hide) else appText(R.string.ui_cancel)) } }
    )
}

@Composable
internal fun RestoreProjectButton(vm: StudioViewModel, compact: Boolean = false) {
    val shelf = vm.projects
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) shelf.importArchive(uri)
    }
    TextButton(onClick = {
        vm.pickDocument {
            picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
    }, enabled = !shelf.busy && shelf.ready) {
        StudioIcon(Glyph.FolderOpen, null, Modifier.size(19.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (compact) appText(R.string.ui_from_zip) else appText(R.string.ui_restore_project_from_zip))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectList(vm: StudioViewModel, close: () -> Unit) {
    val shelf = vm.projects
    val index = shelf.index
    val colors = MaterialTheme.colorScheme
    val space = Formatter.formatShortFileSize(LocalContext.current, index.bytes)
    var adding by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var copying by rememberSaveable { mutableStateOf<String?>(null) }
    var outputId by rememberSaveable { mutableStateOf<String?>(null) }
    val writer = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = outputId
        outputId = null
        if (uri != null && id != null) shelf.exportArchive(id, uri)
    }
    var query by rememberSaveable { mutableStateOf("") }
    val items = remember(index, query) {
        val term = searchKey(query)
        if (term.isEmpty()) index.projects else index.projects.filter {
            term in searchKey(it.title + " " + it.session.name)
        }
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ListeningSheetBars()
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).navigationBarsPadding().imePadding().padding(horizontal = 18.dp),
            contentPadding = PaddingValues(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            item("title") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(appText(R.string.ui_my_projects), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    RestoreProjectButton(vm, compact = true)
                    IconButton(onClick = close) { StudioIcon(Glyph.Close, appText(R.string.ui_close_projects)) }
                }
                Text(countText(index.projects.size, appText(R.string.ui_project), appText(R.string.ui_project_panel_projects), appText(R.string.ui_projects)) + " · $space",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (vm.source != null) TextButton(
                    onClick = { shelf.show(ProjectPage.SAVE) },
                    enabled = !shelf.busy && !vm.streaming && !vm.busy
                ) {
                    StudioIcon(Glyph.Save, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.ui_save_current_project))
                }
                if (shelf.progress >= 0) {
                    LinearProgressIndicator(progress = { shelf.progress.coerceAtLeast(0) * .01f },
                        modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val label = if (shelf.progress >= 99) appText(R.string.ui_checking_project) else appText(R.string.ui_project_archive, shelf.progress)
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        if (shelf.progress < 99) TextButton(onClick = shelf::cancelTransfer) { Text(appText(R.string.ui_cancel)) }
                    }
                } else if (shelf.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                shelf.notice?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.bodyMedium) }
                shelf.error?.let { Text(it, color = colors.error) }
                if (index.broken > 0 || !shelf.ready) {
                    if (index.broken > 0) Text(appText(R.string.ui_couldnt_read_all_entries_your_files_are), color = colors.error)
                    TextButton(onClick = shelf::refresh, enabled = !shelf.busy) { Text(appText(R.string.ui_check_again)) }
                }
            }
            if (index.projects.size > 5 || query.isNotBlank()) item("query") {
                LibraryQuery(query, { query = it }, appText(R.string.ui_search_projects))
            }
            if (items.isEmpty()) item {
                Text(if (query.isBlank()) appText(R.string.ui_no_saved_projects_yet) else appText(R.string.ui_nothing_found),
                    color = colors.onSurfaceVariant)
            }
            items(items, key = { it.id }) { item ->
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .clickable(enabled = !vm.busy && !shelf.busy) { shelf.choose(item) }
                        .padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    ProjectWave(item, Modifier.width(78.dp).height(57.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        SongTitle(item.title, color = if (vm.activeProject == item.id) colors.primary else colors.onSurface,
                            fontWeight = FontWeight.SemiBold)
                        ProjectSubtitle(item)
                    }
                    IconButton(onClick = { adding = item.id }, enabled = !shelf.busy && vm.music.initialized) {
                        StudioIcon(Glyph.NextInQueue, appText(R.string.ui_add_project_to_playlist) + item.title, Modifier.size(21.dp),
                            if (item.libraryUri in vm.music.book.byId) colors.primary else colors.onSurfaceVariant)
                    }
                    Box {
                        var menu by remember(item.id) { mutableStateOf(false) }
                        IconButton(onClick = { menu = true }, enabled = !shelf.busy) {
                            StudioIcon(Glyph.More, appText(R.string.ui_project_options_for) + item.title)
                        }
                        DropdownMenu(menu, { menu = false }) {
                            ActionItem(appText(R.string.ui_save_zip), Glyph.Download, !shelf.busy) {
                                menu = false
                                copying = item.id
                            }
                            ActionItem(appText(R.string.ui_delete_project), Glyph.Delete, !shelf.busy && !vm.busy) {
                                menu = false
                                deleting = item.id
                            }
                        }
                    }
                }
            }
        }
        PlaylistNotice(vm.music)
        shelf.lookup(adding)?.let { item ->
            val songs = remember(item) { listOf(item.song()) }
            ChoosePlaylistDialog(vm.music, songs) { adding = null }
        }
        shelf.lookup(copying)?.let { item ->
            val length = Formatter.formatShortFileSize(LocalContext.current, item.bytes)
            AlertDialog(
                onDismissRequest = { copying = null },
                title = { Text(appText(R.string.ui_copy_of, item.title)) },
                text = {
                    Text(appText(R.string.ui_the_zip_includes_the_entire_original_recording, length) +
                        appText(R.string.ui_on_the_other_device_open_my_projects))
                },
                confirmButton = {
                    TextButton(onClick = {
                        copying = null
                        outputId = item.id
                        vm.pickDocument({ outputId = null }) {
                            writer.launch(item.title.trim('.', ' ').ifBlank { "Audio Studio" } + ".studio.zip")
                        }
                    }, enabled = !shelf.busy) { Text(appText(R.string.ui_choose_folder)) }
                },
                dismissButton = { TextButton(onClick = { copying = null }) { Text(appText(R.string.ui_cancel)) } }
            )
        }
        shelf.lookup(deleting)?.let { item ->
            AlertDialog(
                onDismissRequest = { deleting = null }, title = { Text(appText(R.string.ui_project_panel_delete, item.title)) },
                text = {
                    val linked = item.libraryUri in vm.music.book.byId
                    Text(if (linked) appText(R.string.ui_the_project_will_be_removed_from_my)
                    else appText(R.string.ui_this_deletes_the_saved_edits_and_the))
                },
                confirmButton = { TextButton(onClick = { deleting = null; vm.deleteProject(item) }) {
                    Text(appText(R.string.ui_delete), color = colors.error)
                } },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text(appText(R.string.ui_cancel)) } }
            )
        }
    }
}
