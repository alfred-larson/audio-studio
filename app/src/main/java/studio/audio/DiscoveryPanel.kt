package studio.audio

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay

private fun TasteSong.video() = YoutubeTrack(
    id, title, artist, seconds, "https://i.ytimg.com/vi/$id/mqdefault.jpg", "https://www.youtube.com/watch?v=$id"
)

@Composable
private fun DiscoveryItem(
    pick: TastePick,
    dates: YoutubeDates,
    liked: Boolean,
    pending: Boolean,
    selected: Boolean,
    playing: Boolean,
    enabled: Boolean,
    editable: Boolean,
    canSave: Boolean,
    listen: (YoutubeTrack) -> Unit,
    save: (YoutubeTrack) -> Unit,
    vote: () -> Unit,
    hide: (alreadyKnown: Boolean) -> Unit
) {
    val song = pick.song
    val video = remember(song) { song.video() }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val haptics = rememberPixelHaptics()
    YoutubeSongRow(video, selected, playing, pending, enabled, listen, dates) {
        IconToggleButton(checked = liked, onCheckedChange = { haptics.click(); vote() }, enabled = editable) {
            StudioIcon(if (liked) Glyph.Favorite else Glyph.Heart,
                if (liked) appText(R.string.ui_remove_like) else appText(R.string.ui_more_like_this),
                Modifier.size(21.dp), tint = if (liked) colors.primary else colors.onSurfaceVariant)
        }
        Box {
            IconButton(onClick = { menu = true }) { StudioIcon(Glyph.More, appText(R.string.ui_recommendation_options)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = colors.surface) {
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
                DropdownMenuItem(text = { Text("YouTube Music") }, leadingIcon = {
                    StudioIcon(Glyph.Video, null)
                }, onClick = {
                    menu = false
                    val link = Uri.parse("https://music.youtube.com/watch?v=${song.id}")
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, link))
                    } catch (_: Exception) {
                        Toast.makeText(context, appText(R.string.ui_couldnt_open_this_link), Toast.LENGTH_SHORT).show()
                    }
                })
                DropdownMenuItem(text = { Text(appText(R.string.ui_download_and_open)) },
                    leadingIcon = { StudioIcon(Glyph.Download, null) }, enabled = enabled && canSave,
                    onClick = { menu = false; save(video) })
            }
        }
    }
}

@Composable
private fun DiscoveryInfo(close: () -> Unit, clear: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(appText(R.string.ui_about_this_mix), style = MaterialTheme.typography.titleLarge) },
        text = {
            Text(appText(R.string.ui_suggestions_are_based_on_my_music_favorites) +
                appText(R.string.ui_music_on_this_device_is_included_with) +
                appText(R.string.ui_youtube_music_receives_the_titles_and_artists) +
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
    listen: (YoutubeTrack) -> Unit,
    stop: () -> Unit,
    addMusic: () -> Unit,
    browseDevice: () -> Unit,
    save: (YoutubeTrack) -> Unit
) {
    LifecycleStartEffect(shelf) {
        shelf.enter()
        onStopOrDispose { shelf.leave() }
    }
    val state = shelf.state
    val colors = MaterialTheme.colorScheme
    val picks = shelf.visiblePicks
    val list = rememberLazyListState()
    LaunchedEffect(state.round) { list.requestScrollToItem(0) }
    val loading = shelf.loading
    val generating = shelf.generating
    val message = shelf.message
    val canRefresh = !busy && !loading && !generating
    var info by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    fun refresh() { stop(); shelf.refresh() }

    if (info) DiscoveryInfo(close = { info = false }, clear =
        if (state.round == 0L && state.radios.isEmpty()) null
        else ({ info = false; reset = true }))
    if (reset) AlertDialog(
        onDismissRequest = { reset = false },
        title = { Text(appText(R.string.ui_reset_recommendations)) },
        text = { Text(appText(R.string.ui_this_removes_your_ratings_and_recommendations_your)) },
        confirmButton = { TextButton(onClick = { reset = false; stop(); shelf.clear() }) { Text(appText(R.string.ui_reset)) } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text(appText(R.string.ui_cancel)) } }
    )

    Column(Modifier.weight(1f).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("YouTube Music", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { info = true }) { StudioIcon(Glyph.Info, appText(R.string.ui_about_recommendations)) }
            if (generating) {
                IconButton(onClick = shelf::stop) { StudioIcon(Glyph.Close, appText(R.string.ui_stop_searching)) }
            } else if (picks.isNotEmpty()) {
                IconButton(enabled = canRefresh, onClick = ::refresh) { StudioIcon(Glyph.Refresh, appText(R.string.ui_refresh_mix)) }
            }
        }
        Box(Modifier.fillMaxWidth().height(4.dp)) {
            if (loading || generating) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        LazyColumn(state = list, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 14.dp)) {
            if (!loading) {
                if (generating && picks.isEmpty()) {
                    item(key = "working") {
                        Text(appText(R.string.ui_finding_similar_music), Modifier.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    }
                    return@LazyColumn
                }
                if (message != null && !generating) {
                    item(key = "notice") {
                        Text(message, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant)
                    }
                }
                if (shelf.needsMusic) {
                    item(key = "empty") {
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(appText(R.string.ui_add_a_few_tracks_with_a_title),
                                style = MaterialTheme.typography.bodyMedium)
                            StudioButton(onClick = addMusic, modifier = Modifier.fillMaxWidth()) {
                                Text(appText(R.string.ui_add_music))
                            }
                            TextButton(onClick = browseDevice, modifier = Modifier.fillMaxWidth()) {
                                StudioIcon(Glyph.Library, null, Modifier.size(19.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(appText(R.string.ui_music_on_device))
                            }
                        }
                    }
                } else if (picks.isEmpty()) {
                    item(key = "intro") {
                        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text(appText(R.string.ui_get_up_to_50_suggestions_based_on),
                                style = MaterialTheme.typography.bodyMedium)
                            Text(appText(R.string.ui_youtube_music_will_receive_the_titles_and) +
                                appText(R.string.ui_your_files_and_ratings_stay_on_this),
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            StudioButton(onClick = ::refresh, enabled = canRefresh, modifier = Modifier.fillMaxWidth()) {
                                Text(if (message == null) appText(R.string.ui_find_music_for_me) else appText(R.string.ui_discovery_panel_try_again))
                            }
                        }
                    }
                } else {
                    items(picks, key = { it.song.id }, contentType = { "suggestion" }) { pick ->
                        val song = pick.song
                        val current = active == song.id
                        DiscoveryItem(pick, dates, state.liked(song), preparing == song.id, current, current && playing,
                            enabled = !busy && !generating, editable = !generating, canSave = canSave, listen = listen, save = save,
                            vote = { shelf.like(song) }, hide = { alreadyKnown ->
                                if (current || preparing == song.id) stop()
                                shelf.hide(song, alreadyKnown)
                            })
                    }
                    item {
                        TextButton(onClick = ::refresh, enabled = canRefresh,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            StudioIcon(Glyph.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(appText(R.string.ui_next_mix))
                        }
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
