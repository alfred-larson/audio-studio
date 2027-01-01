package studio.audio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun CatalogSources(vm: StudioViewModel, text: String, show: () -> Unit = {}) {
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val entries = listOf(
        appText(R.string.ui_on_device) to Glyph.Library,
        (vm.server.access?.host ?: appText(R.string.ui_my_server)) to Glyph.Cloud,
        "WebDAV" to Glyph.FolderOpen,
        "Jellyfin" to Glyph.Album
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxWidth.value / LocalDensity.current.fontScale
        val expressive = LocalAppearance.current.expressive
        val gap = if (expressive) ListItemDefaults.SegmentedGap else 7.dp
        val columns = when {
            width >= 744f -> 4
            width >= 368f || (expressive && width >= 312f) -> 2
            else -> 1
        }
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
            for (start in entries.indices step columns) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (i in start until start + columns) {
                        val (title, icon) = entries[i]
                        val outer = MaterialTheme.shapes.medium
                        val shape = if (expressive) {
                            val inner = CornerSize(minOf(4, LocalAppearance.current.radius).dp)
                            RoundedCornerShape(
                                if (i == 0) outer.topStart else inner,
                                if (i == columns - 1) outer.topEnd else inner,
                                if (i == entries.lastIndex) outer.bottomEnd else inner,
                                if (i == entries.size - columns) outer.bottomStart else inner
                            )
                        } else outer
                        Row(
                            Modifier.weight(1f).fillMaxHeight().heightIn(min = if (expressive) 56.dp else 50.dp).clip(shape)
                                .studioFill(if (expressive) colors.surfaceContainerHigh else colors.secondaryContainer.copy(alpha = .64f))
                                .clickable {
                                    keyboard?.hide()
                                    vm.leaveSources()
                                    when (i) {
                                        0 -> vm.device.enter(text)
                                        1 -> vm.server.enter(text)
                                        2 -> vm.web.enter(text)
                                        3 -> vm.jelly.enter(text)
                                    }
                                    show()
                                }
                                .padding(horizontal = if (expressive) 10.dp else 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.spacedBy(if (expressive) 6.dp else 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StudioIcon(icon, null, Modifier.size(21.dp), colors.primary)
                            if (expressive && columns > 1 && (i != 1 || vm.server.access == null)) {
                                FittedLabel(title, Modifier.weight(1f), maximum = 14.sp, minimum = 12.sp)
                            } else Text(title, modifier = Modifier.weight(1f), fontSize = 14.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ServerSettings(server: ServerBrowser) {
    val access = server.access
    // Do not save an API key in the activity's saved state or prefill the old key.
    var address by remember(access) { mutableStateOf(access?.address.orEmpty()) }
    var key by remember(access) { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val busy = server.connecting
    val valid = !busy && address.isNotBlank() && key.isNotBlank()
    fun connect() {
        if (valid) {
            keyboard?.hide()
            server.connect(address, key)
        }
    }
    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (access != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TrackLabels(Modifier.weight(1f), access.host, appText(R.string.ui_connected))
                TextButton(onClick = { key = ""; server.disconnect() }, enabled = !busy) {
                    Text(appText(R.string.ui_disconnect), color = colors.error)
                }
            }
            Text(appText(R.string.ui_disconnecting_removes_the_key_from_this_device),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        Text(if (access == null) appText(R.string.ui_your_music_in_the_cloud) else appText(R.string.ui_edit_connection),
            style = MaterialTheme.typography.titleMedium)
        Text(appText(R.string.ui_for_navidrome_and_other_opensubsonic_servers_with),
            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        StudioTextField(
            value = address, onValueChange = { address = it.take(1024) },
            label = { Text(appText(R.string.ui_server_address)) }, singleLine = true,
            placeholder = { Text("https://music.example") }, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()
        )
        StudioTextField(
            value = key, onValueChange = { if (it.length <= 512) key = it },
            label = { Text(appText(R.string.ui_api_key)) }, singleLine = true, enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { connect() }),
            visualTransformation = PasswordVisualTransformation(),
            trailingIcon = if (key.isEmpty()) null else ({
                IconButton(onClick = { key = "" }, enabled = !busy) {
                    StudioIcon(Glyph.Close, appText(R.string.ui_clear_key), Modifier.size(19.dp))
                }
            }),
            shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()
        )
        Text(appText(R.string.ui_check_the_address_before_connecting_the_key),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        server.connectionError?.let { Text(it, color = colors.error, fontSize = 14.sp) }
        if (busy) StudioProgress(Modifier.fillMaxWidth())
        StudioButton(onClick = ::connect, enabled = valid, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (access == null) appText(R.string.ui_connect) else appText(R.string.ui_update_connection))
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun ColumnScope.JellySettings(server: ServerBrowser) {
    val access = server.access
    val challenge = server.challenge
    var address by remember(access) { mutableStateOf(access?.address.orEmpty()) }
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val busy = server.connecting
    val valid = !busy && address.isNotBlank()
    fun begin() {
        if (valid) {
            keyboard?.hide()
            server.initiate(address)
        }
    }

    Column(
        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        when {
            access != null -> {
                TrackLabels(Modifier.fillMaxWidth(), access.host, appText(R.string.ui_connected_via_quick_connect))
                Text(appText(R.string.ui_disconnecting_ends_your_jellyfin_session_and_removes),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                TextButton(onClick = server::disconnect, enabled = !busy) {
                    Text(appText(R.string.ui_disconnect), color = colors.error)
                }
            }
            challenge != null -> {
                Text(appText(R.string.ui_enter_the_code_on, challenge.host), style = MaterialTheme.typography.titleMedium)
                Text(challenge.code,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                        .clip(MaterialTheme.shapes.large).studioFill(colors.secondaryContainer,
                            radius = LocalAppearance.current.radius.dp)
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    fontSize = 30.sp, letterSpacing = 4.sp, color = colors.onSecondaryContainer,
                    maxLines = 1)
                Text(appText(R.string.ui_sign_in_to_jellyfin_in_a_browser),
                    style = MaterialTheme.typography.bodyMedium)
                Text(appText(R.string.ui_return_here_once_you_confirm_dont_share),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            else -> {
                Text(appText(R.string.ui_your_jellyfin_library), style = MaterialTheme.typography.titleMedium)
                Text(appText(R.string.ui_sign_in_with_quick_connect_listening_and),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                StudioTextField(
                    value = address, onValueChange = { address = it.take(1024) },
                    label = { Text(appText(R.string.ui_jellyfin_address)) }, singleLine = true,
                    placeholder = { Text("https://music.example") }, enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { begin() }),
                    shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()
                )
                Text(appText(R.string.ui_check_the_server_address_the_session_key),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        server.connectionError?.let { Text(it, color = colors.error, fontSize = 14.sp) }
        if (busy) StudioProgress(Modifier.fillMaxWidth())
        if (access == null) {
            StudioButton(
                onClick = { if (challenge == null) begin() else server.authorize() },
                enabled = !busy && (challenge != null || valid),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text(if (challenge == null) appText(R.string.ui_get_code) else appText(R.string.ui_code_confirmed)) }
            if (challenge != null) {
                TextButton(onClick = server::cancelChallenge, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(appText(R.string.ui_loudness_panel_cancel))
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
internal fun ColumnScope.PersonalLibrary(
    vm: StudioViewModel, play: (PlayRequest) -> Unit, server: ServerBrowser
) {
    val access = server.access
    val editing = server.editing || access == null
    val opened = server.collection
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    fun back() {
        keyboard?.hide()
        server.back()
    }
    BackHandler(onBack = ::back)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = ::back) { StudioIcon(Glyph.Back, appText(R.string.ui_back_to_music)) }
        Text(when {
            editing -> if (server.jellyfin) "Jellyfin" else appText(R.string.ui_my_server)
            opened != null -> opened.name
            else -> access?.host.orEmpty()
        }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!editing && opened == null) {
            IconButton(onClick = { keyboard?.hide(); server.settings() }) {
                StudioIcon(Glyph.Tune, appText(R.string.ui_server_connection))
            }
        }
    }
    if (editing) {
        if (server.jellyfin) JellySettings(server) else ServerSettings(server)
        return
    }

    val details = opened != null
    val result = if (details) server.detail ?: ServerPage() else server.page
    val songs = result.tracks
    val loading = if (details) server.loadingDetails else server.busy
    fun more() { if (details) server.moreDetails() else server.more() }
    val error = if (details) server.detailError else server.error
    val position = if (details) rememberLazyListState() else list
    val section = server.query.section

    if (!details) {
        LibraryQuery(server.input, server::edit, appText(R.string.ui_in_my_library), submit = server::submit)
    }
    LaunchedEffect(server.revision) {
        if (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset > 0) list.scrollToItem(0)
    }
    LazyColumn(
        state = position,
        modifier = Modifier.fillMaxWidth().weight(1f).clipToBounds(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        if (opened == null) {
            item("sections") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (tab in ServerSection.entries) {
                        StudioChip(
                            selected = section == tab,
                            onClick = { keyboard?.hide(); server.select(tab) },
                            label = { Text(tab.title, maxLines = 1) },
                            leadingIcon = if (tab == ServerSection.MIX) ({
                                StudioIcon(Glyph.Shuffle, null, Modifier.size(16.dp))
                            }) else null
                        )
                    }
                }
            }
            if (section == ServerSection.MIX) item("remix") {
                TextButton(onClick = { server.select(ServerSection.MIX) }, enabled = !loading) {
                    StudioIcon(Glyph.RestartAlt, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.ui_create_a_new_mix))
                }
            }
            if (server.query.term.isNotBlank()) item("term") {
                Text(appText(R.string.ui_results_for, server.query.term), style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(vertical = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else item("collection") {
            Text(opened.description, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp))
        }
        items(result.collections, key = { "collection/" + it.id }, contentType = { "set" }) { group ->
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .clickable { keyboard?.hide(); server.open(group) }.padding(vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                GeneratedCover(group.name, Modifier.size(52.dp).clip(MaterialTheme.shapes.small))
                TrackLabels(Modifier.weight(1f), group.name, group.description)
                StudioIcon(if (group.playlist) Glyph.QueueMusic else Glyph.Album, null,
                    Modifier.size(24.dp), colors.onSurfaceVariant)
            }
        }
        if (songs.isNotEmpty()) {
            item("actions") { TrackSetControls(vm, songs, play) }
            itemsIndexed(songs, key = { _, track -> track.uri }, contentType = { _, _ -> "song" }) { i, _ ->
                PlayableSong(vm, songs, i, play)
            }
        }
        when {
            loading -> item("busy") { StudioProgress(Modifier.fillMaxWidth().padding(vertical = 12.dp)) }
            error != null -> item("error") {
                Text(error, style = MaterialTheme.typography.bodyMedium, color = colors.error)
                TextButton(onClick = ::more) { Text(appText(R.string.ui_try_again)) }
            }
            result.next != null -> item("next-${result.next}") {
                if (songs.isNotEmpty() || result.collections.isNotEmpty()) LaunchedEffect(result.next) { more() }
                TextButton(onClick = ::more, modifier = Modifier.fillMaxWidth()) { Text(appText(R.string.ui_show_more)) }
            }
            songs.isEmpty() && result.collections.isEmpty() -> item("empty") {
                Text(when {
                    server.jellyfin && (details || section == ServerSection.TRACKS || section == ServerSection.MIX) ->
                        appText(R.string.ui_no_playable_tracks_check_access_to_original)
                    opened != null -> appText(R.string.ui_no_audio_here)
                    else -> appText(R.string.ui_nothing_found)
                },
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}
