package studio.audio

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
private fun ColumnScope.AudioPermission(browser: DeviceBrowser) {
    val context = LocalContext.current
    var denied by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        denied = !allowed
        browser.checkPermission()
    }
    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StudioIcon(Glyph.Library, null, Modifier.size(44.dp), MaterialTheme.colorScheme.primary)
        Text(appText(R.string.ui_music_on_device), style = MaterialTheme.typography.titleLarge)
        Text(if (Build.VERSION.SDK_INT >= 33)
            appText(R.string.ui_allow_audio_access_to_search_tracks_albums)
            else appText(R.string.ui_this_android_version_needs_storage_access_to),
            style = MaterialTheme.typography.bodyMedium)
        Text(appText(R.string.ui_search_runs_on_your_device_only_the),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StudioButton(onClick = { permission.launch(browser.permission) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(appText(R.string.ui_allow_audio_access))
        }
        if (denied) {
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)))
            }) { Text(appText(R.string.ui_open_app_permissions)) }
        }
    }
}

@Composable
private fun DeviceMenu(browser: DeviceBrowser) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { StudioIcon(Glyph.Tune, appText(R.string.ui_sort_and_refresh)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (browser.tab != DeviceTab.ALBUMS || browser.selection == null) {
                for (choice in DeviceSort.entries) {
                    DropdownMenuItem(
                        text = { Text(choice.label) },
                        trailingIcon = if (choice == browser.sort) ({ StudioIcon(Glyph.Check, null) }) else null,
                        onClick = { browser.sort = choice; menu = false }
                    )
                }
                HorizontalDivider()
            }
            DropdownMenuItem(
                text = { Text(appText(R.string.ui_include_device_music_in_search)) },
                trailingIcon = { Checkbox(checked = browser.inSearch, onCheckedChange = null) },
                onClick = { browser.toggleSearch(); menu = false }
            )
            if (browser.index?.hasOther == true) {
                DropdownMenuItem(
                    text = { Text(appText(R.string.ui_include_other_audio)) },
                    trailingIcon = { Checkbox(checked = browser.includeOther, onCheckedChange = null) },
                    onClick = { browser.showOther(!browser.includeOther); menu = false }
                )
            }
            DropdownMenuItem(
                text = { Text(appText(R.string.ui_refresh_list)) },
                leadingIcon = { StudioIcon(Glyph.RestartAlt, null) },
                onClick = { browser.refresh(); menu = false }
            )
        }
    }
}

@Composable
internal fun ColumnScope.DeviceLibrary(vm: StudioViewModel, play: (PlayRequest) -> Unit) {
    val browser = vm.device
    val owner = LocalLifecycleOwner.current
    val keyboard = LocalSoftwareKeyboardController.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) browser.checkPermission()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    fun back() {
        keyboard?.hide()
        browser.back()
    }
    BackHandler(onBack = ::back)
    val selection = browser.selection
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::back) { StudioIcon(Glyph.Back, appText(R.string.ui_back_to_music)) }
        Text(selection?.title ?: appText(R.string.ui_on_device), modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (browser.granted) DeviceMenu(browser)
    }
    if (!browser.granted) {
        AudioPermission(browser)
        return
    }

    val index = browser.index
    if (browser.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (index == null) {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            if (browser.error) {
                Text(appText(R.string.ui_couldnt_read_the_audio_list))
                TextButton(onClick = browser::refresh) { Text(appText(R.string.ui_try_again)) }
            }
        }
        return
    }

    val tab = browser.tab
    val other = browser.includeOther
    val sort = browser.sort
    val query = browser.query
    val root = rememberLazyListState()
    val list = if (selection != null) rememberLazyListState() else root
    val results by produceState<DevicePage?>(null, index, query, tab, other, sort, selection) {
        value = null
        if (query.isNotBlank()) delay(85)
        value = withContext(Dispatchers.Default) { index.view(tab, other, query, sort, selection?.id) }
    }
    val page = results
    LibraryQuery(query, { browser.query = it; list.requestScrollToItem(0) }, appText(R.string.ui_search_device))
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        if (selection == null) item("tabs") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (choice in DeviceTab.entries) {
                    FilterChip(
                        selected = tab == choice,
                        onClick = { keyboard?.hide(); browser.select(choice); list.requestScrollToItem(0) },
                        label = { Text(choice.label, maxLines = 1) }
                    )
                }
            }
        }
        if (page == null) {
            item("loading") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 14.dp)) }
        } else if (page.tracks.isEmpty() && page.groups.isEmpty()) {
            item("empty") {
                Text(if (query.isNotBlank()) appText(R.string.ui_device_library_no_matches) else appText(R.string.ui_android_couldnt_find_any_music),
                    style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 8.dp))
                if (index.hasOther && !other) {
                    TextButton(onClick = { browser.showOther(true) }) { Text(appText(R.string.ui_show_all_audio_files)) }
                }
            }
        } else {
            if (page.tracks.isNotEmpty()) item("actions") {
                Text(trackCountText(page.tracks.size) + if (other) appText(R.string.ui_all_audio) else "",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp))
                TrackSetControls(vm, page.tracks, play)
            }
            items(page.groups, key = { "group/" + it.id }, contentType = { "group" }) { group ->
                Row(
                    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                        .clickable { keyboard?.hide(); browser.group(group) }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LibraryCover(vm, group.cover, false)
                    TrackLabels(Modifier.weight(1f), group.title, group.detail)
                    StudioIcon(Glyph.Forward, null, Modifier.size(20.dp))
                }
            }
            itemsIndexed(page.tracks, key = { _, track -> track.uri }, contentType = { _, _ -> "song" }) { i, _ ->
                PlayableSong(vm, page.tracks, i, play)
            }
        }
    }
}
