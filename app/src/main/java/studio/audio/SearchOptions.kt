package studio.audio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
internal fun SearchOptions(vm: StudioViewModel, close: () -> Unit) {
    val network = vm.catalog.network
    val phones = vm.device
    val accounts = network.sources
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var device by remember { mutableStateOf(phones.inSearch) }
    var sites by remember { mutableStateOf(network.sites) }
    var servers by remember(accounts) {
        mutableStateOf(accounts.orEmpty().filter { it.enabled }.map { it.kind }.toSet())
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    StudioDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(appText(R.string.ui_where_to_search)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(appText(R.string.ui_when_you_tap_search), color = colors.primary, style = MaterialTheme.typography.titleSmall)
                Text(appText(R.string.ui_only_the_sources_you_select_receive_your), style = MaterialTheme.typography.bodyMedium)
                for (site in SearchSite.entries) {
                    SourceCheck(site.label, site in sites, site.icon,
                        first = site == SearchSite.entries.first(), last = site == SearchSite.entries.last()) { enabled ->
                        sites = if (enabled) sites + site else sites - site
                    }
                }
                when {
                    network.error != null -> {
                        Text(network.error.orEmpty(), color = colors.error)
                        TextButton(onClick = network::prepare) { Text(appText(R.string.ui_check_connections)) }
                    }
                    accounts == null -> StudioProgress(Modifier.fillMaxWidth())
                    accounts.isEmpty() -> Text(
                        appText(R.string.ui_connected_opensubsonic_and_jellyfin_servers_will_appear),
                        Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant)
                    else -> for (account in accounts) {
                        val kind = account.kind
                        SourceCheck(kind.label, kind in servers, Glyph.Cloud) { enabled ->
                            servers = if (enabled) servers + kind else servers - kind
                        }
                        Text(account.target.host, color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                error?.let { Text(it, color = colors.error, fontSize = 14.sp) }
                HorizontalDivider(Modifier.padding(vertical = 14.dp))
                Text(appText(R.string.ui_as_you_type), color = colors.primary, style = MaterialTheme.typography.titleSmall)
                Text(appText(R.string.ui_search_your_library_projects_and_mixes_youve), style = MaterialTheme.typography.bodyMedium)
                ToggleRow(appText(R.string.ui_device_music), device, Glyph.Library) { device = it }
                Text(appText(R.string.ui_requires_audio_access_turning_this_on_wont),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical = 14.dp))
                Text(appText(R.string.ui_open_a_source), color = colors.primary, style = MaterialTheme.typography.titleSmall)
                CatalogSources(vm, vm.catalog.query.text, close)
            }
        },
        confirmButton = {
            StudioButton(onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        network.configure(sites, servers)
                        vm.discoveryTasks.retain(sites)
                        if (vm.youtubeSearching) vm.cancelYoutubeSearch()
                        vm.clearOnlineDownloadError()
                        if (phones.inSearch != device) phones.toggleSearch()
                        vm.catalog.resetProviders()
                        close()
                    } catch (e: Exception) {
                        error = catalogError(e)
                        busy = false
                    }
                }
            }, enabled = !busy && (accounts != null || network.error != null)) { Text(appText(R.string.ui_apply)) }
        },
        dismissButton = { TextButton(onClick = close, enabled = !busy) { Text(appText(R.string.ui_cancel)) } }
    )
}

internal val SearchSite.icon get() = when (this) {
    SearchSite.YOUTUBE -> Glyph.Video
    SearchSite.SOUNDCLOUD -> Glyph.Waves
    SearchSite.BANDCAMP -> Glyph.Album
}

@Composable
private fun SourceCheck(
    name: String, checked: Boolean, glyph: Glyph, first: Boolean = true, last: Boolean = true, change: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth().trackSurface(first, last, checked)
        .toggleable(checked, role = Role.Checkbox, onValueChange = change)
        .trackInset().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionIcon(glyph)
        Text(name, Modifier.weight(1f), fontSize = 14.sp)
        StudioChoiceMark(checked, modifier = Modifier.padding(horizontal = 14.dp))
    }
}

@Composable
internal fun ServerMatchGroup(
    vm: StudioViewModel, attempt: ServerLookup.Attempt, play: (PlayRequest) -> Unit
) {
    val response by attempt.result.collectAsState()
    val songs = response.page?.tracks.orEmpty()
    val source = attempt.source
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    Row(Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        TrackLabels(Modifier.weight(1f), source.kind.label, source.target.host)
        if (response.page != null && (songs.isNotEmpty() || response.page?.next != null)) {
            TextButton(onClick = {
                keyboard?.hide()
                if (attempt in vm.catalog.network.results) {
                    vm.leaveSources()
                    val server = if (source.kind == ServerKind.JELLY) vm.jelly else vm.server
                    server.showMatches(attempt)
                }
            }) { Text(appText(R.string.ui_all_results)) }
        }
    }
    when {
        response.loading -> StudioProgress(Modifier.fillMaxWidth())
        response.error != null -> {
            Text(response.error.orEmpty(), color = colors.error, fontSize = 14.sp)
            TextButton(onClick = attempt::load) { Text(appText(R.string.ui_try_again)) }
        }
        songs.isEmpty() -> Text(appText(R.string.ui_device_library_no_matches), color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
        else -> for (i in 0 until minOf(3, songs.size)) {
            key(songs[i].uri) {
                PlayableSong(vm, songs, i, { keyboard?.hide(); play(it) }, discovery = true)
            }
        }
    }
}
