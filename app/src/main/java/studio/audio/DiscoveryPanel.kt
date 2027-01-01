package studio.audio

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay

@Composable
private fun DiscoveryItem(
    pick: TastePick,
    position: Int,
    count: Int,
    dates: YoutubeDates,
    liked: Boolean,
    pending: Boolean,
    selected: Boolean,
    playing: Boolean,
    enabled: Boolean,
    editable: Boolean,
    canSave: Boolean,
    listen: (OnlineTrack) -> Unit,
    save: (OnlineTrack) -> Unit,
    vote: () -> Unit,
    hide: (alreadyKnown: Boolean) -> Unit
) {
    val song = pick.song
    val track = remember(song) { song.online() }
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val haptics = rememberPixelHaptics()
    OnlineSongRow(track, position, count, selected, playing, pending, enabled, listen, dates) {
        IconToggleButton(checked = liked, onCheckedChange = { haptics.click(); vote() }, enabled = editable) {
            StudioIcon(if (liked) Glyph.Favorite else Glyph.Heart,
                if (liked) appText(R.string.ui_remove_like) else appText(R.string.ui_more_like_this),
                Modifier.size(21.dp), tint = if (liked) colors.primary else colors.onSurfaceVariant)
        }
        IconButton(onClick = { save(track) }, enabled = enabled && canSave) {
            StudioIcon(Glyph.Download, appText(R.string.ui_download_and_open), Modifier.size(21.dp))
        }
        Box {
            IconButton(onClick = { menu = true }) { StudioIcon(Glyph.More, appText(R.string.ui_recommendation_options)) }
            StudioMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = colors.surface) {
                Column(Modifier.widthIn(max = 265.dp).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(appText(R.string.ui_similar_to), color = colors.primary, fontSize = 12.sp)
                    Text("${pick.reason.artist} — ${pick.reason.title}", style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider()
                DropdownMenuItem(text = { Text(appText(R.string.ui_already_know_it)) }, enabled = editable, leadingIcon = {
                    StudioIcon(Glyph.Check, null)
                }, onClick = { menu = false; hide(true) })
                DropdownMenuItem(text = { Text(appText(R.string.ui_not_for_me)) }, enabled = editable, leadingIcon = {
                    StudioIcon(Glyph.Hidden, null)
                }, onClick = { menu = false; hide(false) })
            }
        }
    }
}

@Composable
private fun DiscoveryInfo(close: () -> Unit, clear: (() -> Unit)?) {
    StudioDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_about_this_mix), style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(appText(R.string.ui_suggestions_are_based_on_my_music_favorites) +
                appText(R.string.ui_music_on_this_device_is_included_with) +
                appText(R.string.ui_mix_privacy) +
                appText(R.string.ui_your_files_ratings_and_listening_history_stay) +
                appText(R.string.ui_tap_the_heart_for_more_like_this) +
                appText(R.string.ui_already_know_it_hides_a_song_without),
                modifier = Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onClick = close) { Text(appText(R.string.ui_got_it)) } },
        dismissButton = if (clear == null) null else ({
            TextButton(onClick = clear) { Text(appText(R.string.ui_discovery_panel_reset_recommendations), color = MaterialTheme.colorScheme.error) }
        })
    )
}

@Composable
internal fun ColumnScope.DiscoveryPanel(
    shelf: DiscoveryShelf,
    dates: YoutubeDates,
    active: String?,
    preparing: String?,
    playing: Boolean,
    busy: Boolean,
    canSave: Boolean,
    listen: (OnlineTrack) -> Unit,
    stop: () -> Unit,
    addMusic: () -> Unit,
    browseDevice: () -> Unit,
    save: (OnlineTrack) -> Unit
) {
    LifecycleStartEffect(shelf) {
        shelf.enter()
        onStopOrDispose { shelf.leave() }
    }
    val colors = MaterialTheme.colorScheme
    val feeds = shelf.sections
    var focus by rememberSaveable { mutableStateOf<SearchSite?>(null) }
    val focused = focus?.takeIf { feeds.size > 1 && feeds.any { feed -> feed.site == it } }
    val shown = feeds.filter { focused == null || it.site == focused }
    val overview = shown.size > 1
    val list = rememberLazyListState()
    fun focusSite(site: SearchSite?) {
        stop()
        focus = site
        list.requestScrollToItem(0)
    }
    BackHandler(enabled = focused != null) { focusSite(null) }
    val loading = shelf.loading
    val generating = shelf.generating
    val canRefresh = !busy && !loading && !generating
    val hasPicks = shown.any { it.picks.isNotEmpty() }
    val hasAccess = shown.any { shelf.authorized(it.site) }
    val initial = !hasAccess && !generating
    var info by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }

    fun request(site: SearchSite?, first: Boolean) {
        stop()
        if (site == null || !overview) list.requestScrollToItem(0)
        if (first) shelf.findMusic(site) else shelf.refresh(site)
    }

    if (info) DiscoveryInfo(close = { info = false }, clear =
        if (feeds.none { shelf.authorized(it.site) || it.state != TasteState() }) null
        else ({ info = false; reset = true }))
    if (reset) StudioDialog(
        onDismissRequest = { reset = false },
        title = { Text(appText(R.string.ui_reset_recommendations)) },
        text = { Text(appText(R.string.ui_this_removes_your_ratings_and_recommendations_your)) },
        confirmButton = { TextButton(onClick = { reset = false; focusSite(null); shelf.clear() }) { Text(appText(R.string.ui_reset)) } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text(appText(R.string.ui_cancel)) } }
    )

    Column(Modifier.weight(1f).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (focused != null) {
                TextButton(onClick = { focusSite(null) }) {
                    StudioIcon(Glyph.Back, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(appText(R.string.ui_all_sources))
                }
                Spacer(Modifier.weight(1f))
            } else {
                val caption = shown.singleOrNull()?.site?.mixTitle ?: appText(R.string.ui_mix_sources)
                Text(caption, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            }
            IconButton(onClick = { info = true }) { StudioIcon(Glyph.Info, appText(R.string.ui_about_recommendations)) }
            if (generating) {
                IconButton(onClick = shelf::stop) { StudioIcon(Glyph.Close, appText(R.string.ui_stop_searching)) }
            } else if (hasPicks && hasAccess) {
                IconButton(enabled = canRefresh, onClick = { request(focused, false) }) {
                    StudioIcon(Glyph.Refresh, appText(R.string.ui_refresh_mix))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (loading || generating) StudioProgress(Modifier.fillMaxWidth())
        }
        LazyColumn(state = list, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 14.dp)) {
            if (loading) return@LazyColumn
            if (focused != null) item("source") { SiteTitle(focused.mixTitle) }
            if (initial) {
                item("start") {
                    DiscoveryStart(shown, shelf.background, canRefresh, intro = !hasPicks) { request(focused, true) }
                }
                if (!hasPicks) return@LazyColumn
            }
            if (shown.isNotEmpty() && shown.all { it.needsMusic } && !generating) {
                item("library") {
                    DiscoveryAddMusic(addMusic, browseDevice)
                }
                return@LazyColumn
            }
            val previewed = hashSetOf<String>()
            for (feed in shown) {
                val site = feed.site
                val picks = feed.picks
                val more = overview && picks.size > SITE_PREVIEW_COUNT
                val authorized = shelf.authorized(site)
                if (overview) item("title/$site") {
                    SiteTitle(site.mixTitle, if (more) ({ focusSite(site) }) else null)
                }
                if (feed.generating || feed.message != null || feed.needsMusic) item("notice/$site") {
                    val message = when {
                        feed.generating && feed.retrying -> soundCloudRetryLabel
                        feed.generating -> appText(R.string.ui_finding_similar_music)
                        feed.needsMusic -> appText(R.string.ui_add_a_few_tracks_with_a_title)
                        else -> feed.message
                    }
                    if (message != null) Text(message, Modifier.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
                val visible = if (more) previewPicks(picks, previewed, SITE_PREVIEW_COUNT) else picks
                if (overview) visible.mapTo(previewed) { it.song.key }
                itemsIndexed(visible, key = { _, pick -> pick.song.id },
                    contentType = { _, _ -> "suggestion" }) { i, pick ->
                    val song = pick.song
                    val current = active == song.id
                    DiscoveryItem(pick, i, visible.size, dates, feed.state.liked(song), preparing == song.id, current, current && playing,
                        enabled = !busy, editable = !feed.generating, canSave = canSave, listen = listen, save = save,
                        vote = { shelf.like(song) }, hide = { alreadyKnown ->
                            if (current || preparing == song.id) stop()
                            shelf.hide(song, alreadyKnown)
                        })
                }
                if (!authorized && !initial) item("access/$site") {
                    DiscoveryStart(listOf(feed), shelf.background, canRefresh, intro = false) { request(site, true) }
                } else if (authorized && !feed.generating && !more) item("next/$site") {
                    TextButton(onClick = { request(site, false) }, enabled = canRefresh,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        StudioIcon(Glyph.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(appText(if (picks.isEmpty()) R.string.ui_discovery_panel_try_again else R.string.ui_next_mix))
                    }
                }
            }
        }
        shelf.undo?.let { hidden ->
            val accessibility = LocalAccessibilityManager.current
            LaunchedEffect(hidden.id) {
                delay(accessibility?.calculateRecommendedTimeoutMillis(7500, containsText = true, containsControls = true) ?: 7500L)
                shelf.dismissUndo()
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SongTitle(appText(R.string.ui_hidden, hidden.title), Modifier.weight(1f), fontSize = 13.sp)
                TextButton(onClick = {
                    // Reinserting the first item otherwise anchors the next row at
                    // the top, leaving the restored track just outside the viewport.
                    list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                    shelf.restore()
                }) { Text(appText(R.string.ui_undo)) }
            }
        }
    }
}

@Composable
private fun DiscoveryStart(
    feeds: List<DiscoveryFeed>, background: Boolean, enabled: Boolean, intro: Boolean, start: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (intro && LocalAppearance.current.expressive) MaterialEmblem(Glyph.AutoAwesome)
        if (feeds.size > 1) Text(feeds.joinToString(" · ") { it.site.mixTitle },
            color = colors.primary, style = MaterialTheme.typography.labelLarge)
        if (intro) Text(appText(R.string.ui_get_up_to_50_suggestions_based_on),
            style = MaterialTheme.typography.bodyMedium)
        Text(appText(R.string.ui_mix_privacy) + appText(R.string.ui_your_files_and_ratings_stay_on_this),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        if (background) Text(appText(R.string.ui_mix_background_consent),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        StudioButton(onClick = start, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(appText(R.string.ui_find_music_for_me))
        }
    }
}

@Composable
private fun DiscoveryAddMusic(addMusic: () -> Unit, browseDevice: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (LocalAppearance.current.expressive) MaterialEmblem(Glyph.Library)
        Text(appText(R.string.ui_add_a_few_tracks_with_a_title), style = MaterialTheme.typography.bodyMedium)
        StudioButton(onClick = addMusic, modifier = Modifier.fillMaxWidth()) { Text(appText(R.string.ui_add_music)) }
        TextButton(onClick = browseDevice, modifier = Modifier.fillMaxWidth()) {
            StudioIcon(Glyph.Library, null, Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(appText(R.string.ui_music_on_device))
        }
    }
}
