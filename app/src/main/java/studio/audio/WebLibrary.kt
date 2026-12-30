package studio.audio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

@Composable
private fun ColumnScope.WebSettings(browser: WebBrowser) {
    val access = browser.access
    var address by remember(access) { mutableStateOf(access?.address.orEmpty()) }
    var login by remember(access) { mutableStateOf(access?.user.orEmpty()) }
    var key by remember(access) { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val busy = browser.connecting
    val valid = !busy && address.isNotBlank() && login.isBlank() == key.isEmpty()
    fun connect() {
        if (valid) {
            keyboard?.hide()
            browser.connect(address, login, key)
        }
    }
    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (access != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TrackLabels(Modifier.weight(1f), access.host, appText(R.string.ui_web_library_connected))
                TextButton(onClick = { key = ""; browser.disconnect() }, enabled = !busy) {
                    Text(appText(R.string.ui_disconnect), color = colors.error)
                }
            }
            Text(appText(R.string.ui_disconnecting_removes_your_sign_in_details_from),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Text(if (access == null) appText(R.string.ui_cloud_music) else appText(R.string.ui_edit_connection),
            style = MaterialTheme.typography.titleMedium)
        Text(appText(R.string.ui_paste_a_webdav_folder_address_for_example),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        OutlinedTextField(
            value = address, onValueChange = { address = it.take(4096) },
            label = { Text(appText(R.string.ui_folder_address)) }, singleLine = true,
            placeholder = { Text("https://cloud.example/Music/") }, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = login, onValueChange = { login = it.take(255) }, label = { Text(appText(R.string.ui_username)) },
            singleLine = true, enabled = !busy,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = key, onValueChange = { if (it.length <= 2048) key = it },
            label = { Text(appText(R.string.ui_app_password)) }, singleLine = true, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { connect() }),
            visualTransformation = PasswordVisualTransformation(),
            trailingIcon = if (key.isEmpty()) null else ({
                IconButton(onClick = { key = "" }, enabled = !busy) {
                    StudioIcon(Glyph.Close, appText(R.string.ui_clear_password), Modifier.size(19.dp))
                }
            }),
            shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()
        )
        Text(appText(R.string.ui_for_public_folders_leave_the_username_and),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        browser.connectionError?.let { Text(it, color = colors.error) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        StudioButton(onClick = ::connect, enabled = valid, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (access == null) appText(R.string.ui_connect) else appText(R.string.ui_save))
        }
    }
}

@Composable
internal fun ColumnScope.WebLibrary(vm: StudioViewModel, play: (PlayRequest) -> Unit) {
    val browser = vm.web
    val access = browser.access
    val editing = browser.editing || access == null
    val path = browser.path
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    fun back() {
        keyboard?.hide()
        browser.back()
    }
    BackHandler(onBack = ::back)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::back) { StudioIcon(Glyph.Back, appText(R.string.ui_up_one_level)) }
        Text(when {
            editing -> "WebDAV"
            path.isNotEmpty() -> path.last().mediaLabel()
            else -> access?.host.orEmpty()
        }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!editing) {
            IconButton(onClick = browser::refresh, enabled = !browser.busy && !browser.readingChildren) {
                StudioIcon(Glyph.Refresh, appText(R.string.ui_refresh_folder))
            }
            IconButton(onClick = { keyboard?.hide(); browser.settings() }) {
                StudioIcon(Glyph.Tune, appText(R.string.ui_webdav_connection))
            }
        }
    }
    if (editing) {
        WebSettings(browser)
        return
    }
    val nested = browser.includeChildren
    val current = if (nested) browser.collection?.page ?: browser.page else browser.page
    val input = browser.input
    LibraryQuery(input, browser::edit, if (nested) appText(R.string.ui_this_folder_and_subfolders) else appText(R.string.ui_this_folder))
    LaunchedEffect(path, input, nested) { list.scrollToItem(0) }
    if (browser.page?.folders?.isNotEmpty() == true || nested) {
        FolderScope(browser) { keyboard?.hide() }
    }
    val result = if (current != null && input.isNotBlank()) {
        // A fresh input invalidates older rows immediately. Appended folder
        // results can arrive without clearing the visible list between pages.
        val filtered = remember(input, path, nested) { mutableStateOf<WebPage?>(null) }
        LaunchedEffect(filtered, current) {
            if (filtered.value == null) delay(85)
            filtered.value = withContext(Dispatchers.Default) {
                if (nested) WebPage(path, emptyList(), current.tracks.ranked(input) { ensureActive() }.items)
                else current.filter(input)
            }
        }
        filtered.value
    } else current
    val songs = result?.tracks.orEmpty()
    val folders = if (nested) emptyList() else result?.folders.orEmpty()
    val error = browser.error
    when {
        error != null -> Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(error, style = MaterialTheme.typography.bodyMedium, color = colors.error)
            TextButton(onClick = browser::refresh) { Text(appText(R.string.ui_try_again)) }
        }
        result == null -> {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Spacer(Modifier.weight(1f))
        }
        else -> LazyColumn(
            state = list,
            modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)
        ) {
            if (songs.isNotEmpty()) item("actions") { TrackSetControls(vm, songs, play) }
            items(folders, key = { "folder:" + it.segment }, contentType = { "folder" }) { folder ->
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                        .clickable { keyboard?.hide(); browser.enter(folder) }
                        .heightIn(min = 56.dp).padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StudioIcon(Glyph.FolderOpen, null, Modifier.size(24.dp), colors.primary)
                    Text(folder.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall)
                    StudioIcon(Glyph.Forward, appText(R.string.ui_open_folder), Modifier.size(17.dp), colors.onSurfaceVariant)
                }
            }
            items(songs.size, key = { songs[it].uri }, contentType = { "song" }) { i ->
                PlayableSong(vm, songs, i, play)
            }
            if (nested && !browser.readingChildren && browser.collection?.hasMore == true &&
                songs.size >= 7) item("more") {
                TextButton(onClick = browser::moreChildren, modifier = Modifier.fillMaxWidth()) {
                    Text(appText(R.string.ui_check_more_subfolders))
                }
            }
            if (songs.isEmpty() && folders.isEmpty() && !browser.readingChildren) item("empty") {
                Text(if (nested) appText(R.string.ui_no_matches_in_the_folders_checked)
                    else if (input.isBlank()) appText(R.string.ui_no_audio_in_this_folder) else appText(R.string.ui_no_matches_in_this_folder),
                    modifier = Modifier.padding(vertical = 16.dp), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun FolderScope(browser: WebBrowser, hideKeyboard: () -> Unit) {
    val index = browser.collection
    val colors = MaterialTheme.colorScheme
    val nested = browser.includeChildren
    val reading = browser.readingChildren
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilterChip(selected = nested, onClick = {
            hideKeyboard()
            if (nested) browser.currentOnly() else browser.browseChildren()
        }, label = { Text(appText(R.string.ui_include_subfolders)) }, leadingIcon = if (nested) ({
            StudioIcon(Glyph.Check, null, Modifier.size(17.dp))
        }) else null)
        Spacer(Modifier.width(10.dp))
        if (nested) {
            val label = when {
                index == null -> appText(R.string.ui_reading_folders)
                else -> appText(R.string.ui_folders) + (index.visited + 1 - index.skipped)
            }
            Text(label, Modifier.weight(1f), color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
            if (reading) IconButton(onClick = browser::stopReading) {
                StudioIcon(Glyph.Close, appText(R.string.ui_stop_searching_subfolders))
            } else if (index?.hasMore != false) {
                TextButton(onClick = { hideKeyboard(); browser.moreChildren() }) {
                    Text(if (browser.childError == null) appText(R.string.ui_web_library_more) else appText(R.string.ui_try_again))
                }
            }
        } else {
            Text(if (index != null) appText(R.string.ui_cached) + trackCountText(index.tracks.size)
                else appText(R.string.ui_up_to_folders_at_a_time, WEB_BATCH),
                Modifier.weight(1f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
    if (!nested) return
    if (reading) LinearProgressIndicator(Modifier.fillMaxWidth())
    browser.childError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error) }
    if (index != null && (index.limited || index.skipped > 0)) {
        Text(buildString {
            if (index.skipped > 0) append(appText(R.string.ui_unavailable_folders) + index.skipped)
            if (index.limited) {
                if (isNotEmpty()) append(". ")
                append(appText(R.string.ui_showing_part_of_the_collection_open_a))
            }
        }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}
