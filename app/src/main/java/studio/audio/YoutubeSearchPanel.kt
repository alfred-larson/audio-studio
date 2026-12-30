package studio.audio

import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.material3.*

import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect

import coil.compose.AsyncImage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun ColumnScope.SearchPanel(
    vm: StudioViewModel, list: LazyListState, save: (String) -> Unit,
    openLink: (String) -> Unit, play: (PlayRequest) -> Unit, discover: Boolean,
    addMusic: () -> Unit, browseDevice: () -> Unit
) {
    if (!discover && vm.device.visible) {
        DeviceLibrary(vm, play)
        return
    }
    if (!discover && vm.web.visible) {
        WebLibrary(vm, play)
        return
    }
    if (!discover && (vm.server.visible || vm.jelly.visible)) {
        PersonalLibrary(vm, play, if (vm.jelly.visible) vm.jelly else vm.server)
        return
    }
    val browser = vm.catalog
    val network = browser.network
    if (!discover) LaunchedEffect(network) { network.prepare() }
    var options by rememberSaveable { mutableStateOf(false) }
    if (options) SearchOptions(vm) { options = false }
    var link by remember { mutableStateOf<String?>(null) }
    link?.let { url ->
        AudioLinkDialog(close = { link = null }, file = null, initial = url,
            open = { link = null; openLink(it) },
            add = { text, title, linked -> link = null; vm.imports.addUrl(text, title, linked) })
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    val query = browser.query
    val submitted = query.submitted != null
    val mixed = !discover && submitted && network.sites.size > 1
    var selectedSite by rememberSaveable(query.submitted, network.sites) { mutableStateOf<SearchSite?>(null) }
    val focused = selectedSite?.takeIf { mixed && it in network.sites }
    val overview = mixed && focused == null
    val resultList = if (focused == null) list else key(focused) { rememberLazyListState() }
    val youtubeVisible = focused == null || focused == SearchSite.YOUTUBE
    val local = if (discover) null else catalogMatches(vm, query.text)
    val matches = local?.items.orEmpty()
    val results = if (!discover && youtubeVisible && vm.currentYoutubeSearch) vm.youtubeResults else emptyList()
    var expanded by rememberSaveable(query.term) { mutableStateOf(false) }
    val shown = if (expanded) matches else matches.take(if (submitted) 3 else 6)
    val colors = MaterialTheme.colorScheme
    val searching = vm.youtubeSearching
    val download = vm.onlineDownload
    val busy = searching || download != null
    var preparing by remember { mutableStateOf<String?>(null) }
    var active by remember { mutableStateOf<OnlineTrack?>(null) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var previewStatus by remember { mutableStateOf<String?>(null) }
    var previewErrorVideo by remember { mutableStateOf<String?>(null) }
    val downloadError = vm.onlineDownloadError?.takeIf { it.site in network.sites && (!discover || it.site == SearchSite.YOUTUBE) }
    val errorVideo = if (previewStatus != null) previewErrorVideo else downloadError?.videoId
    val status = previewStatus ?: downloadError?.message ?: vm.youtubeStatus.takeIf {
        (!discover && vm.currentYoutubeSearch) || searching || download != null
    }.orEmpty()

    val preview = remember {
        OnlinePreview(
            context = context,
            onPrepared = { preparing = null },
            onState = { vm.previewPlaying = it },
            onError = {
                val track = active
                previewErrorVideo = (track as? YoutubeTrack)?.id?.takeIf { _ -> youtubeIssue(it)?.openVideo == true }
                previewStatus = mediaErrorText(track?.site ?: SearchSite.YOUTUBE, it, appText(R.string.ui_preview_unavailable))
                active = null
                preparing = null
            }
        )
    }

    fun stopPreview() {
        previewJob?.cancel()
        preview.release()
        active = null
        preparing = null
        previewStatus = null
        previewErrorVideo = null
    }

    LifecycleStartEffect(preview) {
        onStopOrDispose { stopPreview() }
    }

    // Resolution and playback use different network clients. Bound the
    // wait for the first decoded audio even when a playlist never starts.
    LaunchedEffect(active?.key, preparing) {
        val track = active ?: return@LaunchedEffect
        if (preparing != track.key) return@LaunchedEffect
        delay(25_000L)
        if (active?.key == track.key && preparing == track.key) {
            stopPreview()
            previewStatus = mediaErrorText(track.site, "timeout", appText(R.string.ui_preview_unavailable))
        }
    }

    LifecycleResumeEffect(download?.saveAs) {
        vm.onlineDownload?.saveAs?.let(save)
        onPauseOrDispose {}
    }

    fun search() {
        if (busy || !query.canSubmit) return

        keyboard?.hide()
        stopPreview()
        selectedSite = null
        list.requestScrollToItem(0)
        if (browser.submit()) vm.searchYoutube()
    }

    fun preparePreview(track: OnlineTrack, retry: Boolean) {
        preparing = track.key
        previewStatus = appText(if (retry) R.string.ui_refreshing_link else R.string.ui_preparing_audio)

        previewJob = scope.launch {
            try {
                if (retry) delay(850L)
                val stream = vm.youtube.stream(track)

                if (preparing == track.key && previewJob === coroutineContext[Job]) {
                    active = track
                    val renew: (() -> Unit)? = if (retry) null else ({
                        if (active?.key == track.key) {
                            active = null
                            preparePreview(track, true)
                        }
                    })
                    previewStatus = if (stream.excerpt) localText("Только фрагмент", "Preview only", "Лише уривок") +
                        " · " + track.title else track.title
                    preview.start(stream, renew)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (previewJob !== coroutineContext[Job]) return@launch
                preview.release()
                active = null
                preparing = null
                val message = error.message.orEmpty()
                previewErrorVideo = (track as? YoutubeTrack)?.id?.takeIf { youtubeIssue(message)?.openVideo == true }
                previewStatus = mediaErrorText(track.site, message, appText(R.string.ui_preview_unavailable))
            }
        }
    }

    fun listen(track: OnlineTrack) {
        if (download != null || track.site !in network.sites) return
        if (active?.key == track.key) {
            preview.toggle()
            return
        }
        stopPreview()
        vm.clearOnlineDownloadError()
        vm.pause()
        preparePreview(track, false)
    }

    fun edit(value: String) {
        if (query.text == value) return
        vm.clearOnlineDownloadError()
        if (searching) vm.cancelYoutubeSearch()
        if (active != null || preparing != null || previewStatus != null) stopPreview()
        list.requestScrollToItem(0)
        if ("://" in value) {
            // Keep signed URLs out of both search providers and saved instance state.
            keyboard?.hide()
            link = value.trim().take(8193)
            browser.clear()
        } else {
            browser.edit(value)
        }
    }

    val site = network.onlySite
    val placeholder = when (site) {
        null -> appText(R.string.ui_track_or_artist)
        SearchSite.YOUTUBE -> appText(R.string.ui_youtube_search_panel_search_youtube)
        else -> appText(R.string.ui_site_prompt, site.label)
    }
    if (!discover) {
        LibraryQuery(query.text, ::edit, placeholder, filters = {
            stopPreview()
            options = true
        }, focusOnOpen = query.text.isBlank() && download == null && !options, maxLength = 8193,
            submit = if (network.remoteEnabled && !busy) ::search else null)
        Spacer(Modifier.height(8.dp))
    }
    val separateStatus = !mixed || focused == SearchSite.YOUTUBE
    if (download != null || (searching && separateStatus) || preparing != null) {
        val percent = download?.percent
        if (percent == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            val label = download?.label ?: status
            var seconds by remember(label, download?.track?.key, preparing) { mutableIntStateOf(0) }
            if (percent == null) LaunchedEffect(label, download?.track?.key, preparing) {
                while (true) {
                    delay(1_000L)
                    seconds++
                }
            }
            val time = if (seconds >= 2 && percent == null) appText(R.string.ui_youtube_search_panel_s, seconds) else ""
            if (download != null) {
                SongTitle("$label$time · ${download.track.title}", Modifier.weight(1f), fontSize = 12.sp)
            } else {
                Text("$label$time", Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 12.sp)
            }
            TextButton(onClick = {
                when {
                    download != null -> vm.cancelOnlineDownload()
                    preparing != null -> stopPreview()
                    else -> vm.cancelYoutubeSearch()
                }
            }) {
                Text(appText(R.string.ui_cancel))
            }
        }
    } else if (status.isNotBlank() && (previewStatus != null || downloadError != null ||
            (separateStatus && (results.isEmpty() || vm.youtubeSearchFailed)))) {
        Text(
            text = status,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            fontSize = 12.sp,
            color = if (downloadError != null || (previewStatus != null && active == null) ||
                (previewStatus == null && vm.youtubeSearchFailed)) colors.error else colors.onSurfaceVariant
        )

        if (errorVideo != null && discoveryVideoId.matches(errorVideo)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val uri = Uri.parse("https://www.youtube.com/watch?v=$errorVideo")
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                    } catch (_: Exception) {
                        Toast.makeText(context, appText(R.string.ui_couldnt_open_youtube), Toast.LENGTH_SHORT).show()
                    }
                }) {
                    StudioIcon(Glyph.Video, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.ui_open_in_youtube), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { stopPreview(); vm.clearOnlineDownloadError() }) {
                    StudioIcon(Glyph.Close, appText(R.string.ui_youtube_search_panel_dismiss_message))
                }
            }
        } else if (vm.networkBlocked && previewStatus == null && network.youtube) {
            TextButton(
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}")
                    )

                    context.startActivity(intent)
                }
            ) {
                Text(appText(R.string.ui_open_app_settings))
            }
        }
    }

    if (discover) {
        DiscoveryPanel(vm.discovery, vm.youtube.dates, active?.key, preparing, vm.previewPlaying, busy, !vm.busy,
            addMusic = addMusic, browseDevice = browseDevice,
            listen = ::listen, stop = ::stopPreview, save = { track ->
                stopPreview()
                vm.downloadOnline(track)
            })
        return
    }

    fun focusSite(next: SearchSite?) {
        stopPreview()
        keyboard?.hide()
        selectedSite = next
    }

    if (focused != null) {
        BackHandler(enabled = !options && link == null) { focusSite(null) }
        TextButton(onClick = { focusSite(null) }) {
            StudioIcon(Glyph.Back, null, Modifier.size(19.dp))
            Spacer(Modifier.width(6.dp))
            Text(appText(R.string.ui_all_sources))
        }
    } else Spacer(Modifier.height(10.dp))

    val nearEnd by remember(resultList, results) {
        val tail = results.takeLast(4).map { "video/" + it.id }.toSet()
        derivedStateOf {
            resultList.layoutInfo.visibleItemsInfo.any { it.key in tail }
        }
    }
    val canPage = youtubeVisible && !overview && vm.canPageYoutube && !busy
    LaunchedEffect(canPage, resultList, results.size, vm.youtubePageError) {
        if (!canPage || vm.youtubePageError) return@LaunchedEffect
        snapshotFlow { nearEnd }.first { it }
        vm.loadMoreYoutube()
    }
    val attempts = network.siteResults.filter { submitted && (focused == null || focused == it.site) }
    if (!overview) for (attempt in attempts) key(attempt) { SitePaging(attempt, resultList) }

    fun playMatch(request: PlayRequest) {
        stopPreview()
        keyboard?.hide()
        play(request)
    }
    val resultRow: @Composable (OnlineTrack) -> Unit = { track ->
        val selected = active?.key == track.key
        val playing = selected && vm.previewPlaying
        val pending = preparing == track.key
        val enabled = download == null && (track is SiteTrack || !searching)
        OnlineSongRow(track, selected, playing, pending, enabled, ::listen, vm.youtube.dates) {
            if (pending) {
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            } else {
                IconButton(enabled = enabled, onClick = { listen(track) }) {
                    StudioIcon(if (playing) Glyph.Pause else Glyph.PlayArrow,
                        appText(if (playing) R.string.ui_pause else R.string.ui_preview))
                }
            }
            IconButton(enabled = enabled && !vm.busy, onClick = {
                keyboard?.hide()
                stopPreview()
                vm.downloadOnline(track)
            }) {
                StudioIcon(Glyph.Download, appText(R.string.ui_download_and_open_in_editor))
            }
        }
    }

    LazyColumn(state = resultList, modifier = Modifier.weight(1f).clipToBounds(),
        contentPadding = PaddingValues(bottom = 16.dp)) {
        if (query.term.isEmpty()) {
            val shelf = vm.music
            val recent = shelf.recent.ids.mapNotNull(shelf.book.byId::get).take(6)
            if (recent.isNotEmpty()) {
                item("recent") { SectionTitle(appText(R.string.ui_recently_played)) }
                itemsIndexed(recent, key = { _, track -> "recent/" + track.uri }) { i, _ ->
                    PlayableSong(vm, recent, i, ::playMatch, useLibrary = true)
                }
            }
            item("sources") {
                TextButton(onClick = { keyboard?.hide(); options = true }) {
                    StudioIcon(Glyph.Tune, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(appText(R.string.ui_where_to_search))
                }
            }
        } else if (!submitted && network.remoteEnabled) {
            item("submit") {
                TextButton(onClick = ::search, enabled = !busy && query.canSubmit) {
                    StudioIcon(site?.icon ?: Glyph.Search, null)
                    Spacer(Modifier.width(10.dp))
                    Text(when {
                        site == SearchSite.YOUTUBE -> appText(R.string.ui_search_youtube)
                        site != null -> appText(R.string.ui_site_search, site.label)
                        network.sites.isNotEmpty() -> appText(R.string.ui_search_everywhere)
                        else -> appText(R.string.ui_search_my_servers)
                    })
                }
            }
        }

        if (focused == null && matches.isNotEmpty()) {
            item("local") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (local?.approximate == true) appText(R.string.ui_similar_tracks) else appText(R.string.ui_my_music),
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (matches.size > (if (submitted) 3 else 6)) TextButton(onClick = {
                        keyboard?.hide()
                        if (expanded) list.requestScrollToItem(0)
                        expanded = !expanded
                    }) { Text(if (expanded) appText(R.string.ui_collapse) else appText(R.string.ui_project_panel_all) + matches.size) }
                }
                if (expanded && matches.size > 1) TrackSetControls(vm, matches, ::playMatch)
            }
            itemsIndexed(shown, key = { _, track -> "local/" + track.uri }) { i, _ ->
                PlayableSong(vm, matches, i, ::playMatch, discovery = true, useLibrary = !expanded)
            }
        } else if (local != null && !network.remoteEnabled) {
            item("none") { Text(appText(R.string.ui_no_matches_in_my_music), color = colors.onSurfaceVariant) }
        }
        if (submitted && focused == null) {
            items(network.results, key = { "server/" + it.source.kind.name }) { attempt ->
                ServerMatchGroup(vm, attempt, ::playMatch)
            }
            network.error?.let { message ->
                item("source-error") {
                    Text(message, color = colors.error, fontSize = 14.sp)
                    TextButton(onClick = { options = true }) { Text(appText(R.string.ui_check_sources)) }
                }
            }
        }
        if (results.isNotEmpty() || (overview && network.youtube)) item("video") {
            val more = overview && (results.size > SITE_PREVIEW_COUNT || vm.canPageYoutube)
            Column {
                SiteTitle(if (vm.youtubeMusicSearch) "YouTube Music" else "YouTube",
                    if (more) ({ focusSite(SearchSite.YOUTUBE) }) else null)
                if (overview && searching) {
                    SiteProgress(vm::cancelYoutubeSearch)
                } else if (overview && results.isEmpty()) {
                    val retry = !busy && (vm.youtubeSearchFailed || vm.youtubeStatus.isEmpty())
                    SiteNotice(vm.youtubeStatus.ifEmpty { appText(R.string.ui_operation_canceled) },
                        vm.youtubeSearchFailed, if (retry) vm::searchYoutube else null)
                }
            }
        }
        items(items = if (overview) results.take(SITE_PREVIEW_COUNT) else results,
            key = { "video/" + it.id }, contentType = { "youtube-result" }) { track ->
            resultRow(track)
        }
        if (canPage && (vm.youtubePaging || vm.youtubePageError)) {
            item(key = "youtube-pagination") {
                Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                    if (vm.youtubePageError) {
                        TextButton(onClick = vm::retryYoutubePage) { Text(appText(R.string.ui_couldnt_load_more_retry)) }
                    } else {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
        for (attempt in attempts) {
            siteGroup(attempt, overview, ::focusSite, resultRow)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun <T : OnlineTrack> OnlineSongRow(
    track: T,
    selected: Boolean,
    playing: Boolean,
    pending: Boolean,
    enabled: Boolean,
    listen: (T) -> Unit,
    dates: YoutubeDates,
    actions: @Composable RowScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val published = (track as? YoutubeTrack)?.published
    var date by rememberSaveable(track.key, published) { mutableStateOf(published) }
    var fetching by remember(track.key) { mutableStateOf(false) }
    // Never generate extra YouTube requests when rendering or scrolling through a list.
    fun more() {
        if (track is SiteTrack) {
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText(track.title, track.page))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context,
                appText(R.string.ui_track_link_copied), Toast.LENGTH_SHORT).show()
            return
        }
        if (track !is YoutubeTrack || fetching) return
        fetching = true
        scope.launch {
            try {
                if (date == null) dates.visible(listOf(track.id)) { _, value -> date = value }
                val message = date?.let { appText(R.string.ui_published_on_youtube_on, it) } ?: appText(R.string.ui_publication_date_unavailable)
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } finally {
                fetching = false
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(MaterialTheme.shapes.small)
            .combinedClickable(enabled = enabled && !pending, role = Role.Button,
                onLongClickLabel = appText(if (track is SiteTrack) R.string.ui_copy_track_link
                    else R.string.ui_show_publication_date), onLongClick = ::more,
                onClickLabel = if (playing) appText(R.string.ui_pause) else appText(R.string.ui_preview)) { listen(track) }
            .heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            MusicCover(46.dp, selected, playing, pending) {
                GeneratedCover(track.key, Modifier.fillMaxSize())
                AsyncImage(track.thumbnail, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(10.dp))
            val colors = MaterialTheme.colorScheme
            val length = track.duration.takeIf { it > 0 }?.let(::durationLabel)
            Column(Modifier.weight(1f).padding(vertical = 5.dp)) {
                SongTitle(track.title, fontSize = 14.sp, lineHeight = 18.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (selected) colors.primary else colors.onSurface)
                if (track.artist.isNotBlank()) Text(track.artist, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val info = (track as? SiteTrack)?.detail
                    ?: listOfNotNull(length, if (fetching) "…" else date).joinToString("  ·  ")
                if (info.isNotEmpty()) Text(info, fontSize = 11.sp, lineHeight = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant, modifier = Modifier.semantics {
                        if (date != null) contentDescription =
                            listOfNotNull(length, appText(R.string.ui_published_on_youtube_on, date)).joinToString(", ")
                    })
            }
        }
        actions()
    }
}
