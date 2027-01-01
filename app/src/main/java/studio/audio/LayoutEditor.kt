package studio.audio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

@Composable
internal fun LayoutEntry(vm: StudioViewModel) {
    StudioCard {
        Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .clickable { vm.arranging = LayoutZone.EDITOR }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            StudioIcon(Glyph.Drag, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Text(appText(R.string.ui_customize_layout), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            StudioIcon(Glyph.Forward, null, Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun EmptyLayout(vm: StudioViewModel, zone: LayoutZone) {
    StudioCard {
        SectionTitle(zone.title, appText(R.string.ui_all_sections_are_hidden))
        Spacer(Modifier.height(12.dp))
        StudioButton({ vm.arranging = zone }, Modifier.fillMaxWidth()) { Text(appText(R.string.ui_choose_sections)) }
    }
}

private val layoutSaver = Saver<StudioLayout, String>(save = { it.encode() }, restore = { StudioLayout.decode(it) })

@Composable
internal fun LayoutEditor(vm: StudioViewModel, initial: LayoutZone) {
    var zone by rememberSaveable { mutableStateOf(initial) }
    var draft by rememberSaveable(stateSaver = layoutSaver) { mutableStateOf(vm.layout) }
    var chooseZone by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val landscape = LocalConfiguration.current.screenHeightDp < 510
    val compact = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 360
    fun cancel() { vm.arranging = null }
    BackHandler { cancel() }

    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 660.dp).fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = if (landscape) 48.dp else 62.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = ::cancel) { StudioIcon(Glyph.Close, appText(R.string.ui_cancel)) }
                Text(appText(R.string.ui_layout), Modifier.weight(1f), fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 14.sp else 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (compact) {
                    StudioActionButton(true, { vm.applyLayout(draft) }, Modifier.size(48.dp)) {
                        StudioIcon(Glyph.Check, appText(R.string.ui_done))
                    }
                } else {
                    StudioButton({ vm.applyLayout(draft) }) { Text(appText(R.string.ui_done)) }
                }
            }
            if (!landscape) Spacer(Modifier.height(6.dp))
            Surface(Modifier.fillMaxWidth().weight(1f, fill = false).studioGlass(), color = studioPanelColor,
                border = studioPanelBorder, contentColor = scheme.onSurface, shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(vertical = 8.dp, horizontal = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                                .clickable(onClickLabel = appText(R.string.ui_choose_section)) { chooseZone = true }
                                .heightIn(min = 50.dp).padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text(zone.title, Modifier.weight(1f, fill = false), fontWeight = FontWeight.Bold,
                                    fontSize = if (compact) 14.sp else 16.sp, color = scheme.primary)
                                Spacer(Modifier.width(6.dp))
                                StudioIcon(Glyph.ExpandMore, appText(R.string.ui_choose_section), tint = scheme.primary)
                            }
                            StudioMenu(chooseZone, { chooseZone = false }, containerColor = scheme.surface) {
                                for (option in LayoutZone.entries) {
                                    DropdownMenuItem(text = {
                                        Text(option.title, fontWeight = if (option == zone) FontWeight.Bold else FontWeight.Normal)
                                    }, onClick = {
                                        chooseZone = false
                                        zone = option
                                    }, trailingIcon = {
                                        if (option == zone) StudioIcon(Glyph.Check, null, Modifier.size(20.dp))
                                    })
                                }
                            }
                        }
                        Box {
                            IconButton(onClick = { resetting = true }, enabled = draft != StudioLayout.default) {
                                StudioIcon(Glyph.RestartAlt, appText(R.string.ui_reset_layout), tint = scheme.primary)
                            }
                            StudioMenu(resetting, { resetting = false }, containerColor = scheme.surface) {
                                ActionItem(appText(R.string.ui_reset_section), Glyph.RestartAlt, draft[zone] != zone.defaults) {
                                    draft = draft.reset(zone)
                                    resetting = false
                                }
                                ActionItem(appText(R.string.ui_reset_all), Glyph.Refresh) {
                                    draft = StudioLayout.default
                                    resetting = false
                                }
                            }
                        }
                    }
                    if (!landscape) {
                        Text(if (zone == LayoutZone.TOP) appText(R.string.ui_touch_and_hold_the_app_name_to)
                            else appText(R.string.ui_drag_an_item_by_the_dots_tap),
                            color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp))
                    }
                    if (!landscape && zone in listOf(LayoutZone.TRANSPORT, LayoutZone.DOCK, LayoutZone.ROOM_BUTTONS, LayoutZone.TOP)) {
                        ButtonOrderPreview(draft.visible(zone))
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = scheme.outlineVariant)
                    key(zone) { LayoutRows(draft, zone) { draft = it } }
                }
            }
        }
    }
}

@Composable
private fun ButtonOrderPreview(visible: List<String>) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 9.dp).padding(bottom = 9.dp)
        .clip(MaterialTheme.shapes.medium).background(scheme.primary.copy(.08f))) {
        val width = maxWidth
        Row(Modifier.horizontalScroll(rememberScrollState()).widthIn(min = width).height(50.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
            for (id in visible) {
                val glyph = when (id) {
                    "play" -> Glyph.PlayArrow
                    "start", "previous" -> Glyph.SkipPrevious
                    "next" -> Glyph.SkipNext
                    "rewind" -> Glyph.Replay5
                    "forward" -> Glyph.Forward5
                    "repeat" -> Glyph.Repeat
                    "library" -> Glyph.QueueMusic
                    "like" -> Glyph.Heart
                    "open" -> Glyph.FolderOpen
                    "listen" -> Glyph.Lyrics
                    "cues" -> Glyph.Bookmark
                    "project" -> Glyph.Save
                    "undo" -> Glyph.Undo
                    "redo" -> Glyph.Redo
                    "bypass" -> Glyph.Tune
                    "theme" -> if (LocalAppearance.current.dark) Glyph.LightMode else Glyph.DarkMode
                    "palette" -> Glyph.Palette
                    "search" -> Glyph.Search
                    else -> null
                }
                val main = id == "play"
                val highlight = if (main) Modifier.background(scheme.primary, studioButtonShape) else Modifier
                Box(Modifier.size(36.dp).then(highlight), contentAlignment = Alignment.Center) {
                    if (glyph != null) StudioIcon(glyph, null, Modifier.size(21.dp),
                        if (main) scheme.onPrimary else scheme.primary)
                    else Text("A/B", fontSize = 12.sp, color = scheme.primary)
                }
            }
            if (visible.isEmpty()) Text(appText(R.string.ui_all_buttons_hidden), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LayoutRows(layout: StudioLayout, zone: LayoutZone, update: (StudioLayout) -> Unit) {
    val haptics = rememberPixelHaptics()
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rowHeight = (58f * density.fontScale.coerceAtLeast(1f)).dp
    val step = with(density) { rowHeight.roundToPx().toFloat() }
    val scroll = rememberScrollState()
    val current by rememberUpdatedState(layout)
    var dragging by remember { mutableStateOf<String?>(null) }
    var top by remember { mutableFloatStateOf(0f) }
    var initial by remember { mutableStateOf<StudioLayout?>(null) }
    var menu by remember { mutableStateOf<String?>(null) }
    val duration = LocalAppearance.current.duration(150)
    val ids = layout[zone]

    fun move(id: String, destination: Int) {
        val changed = current.move(zone, id, destination)
        if (changed !== current) {
            haptics.frequentTick()
            update(changed)
        }
    }
    fun follow(id: String) = move(id, ((top + scroll.value) / step).roundToInt())
    fun endDrag(cancel: Boolean) {
        if (cancel) initial?.let(update)
        initial = null
        dragging = null
    }

    BoxWithConstraints(Modifier.fillMaxWidth().height(rowHeight * ids.size)) {
        val viewport = constraints.maxHeight.toFloat()
        LaunchedEffect(dragging, viewport) {
            val id = dragging ?: return@LaunchedEffect
            var last = withFrameNanos { it }
            while (dragging == id) {
                val now = withFrameNanos { it }
                val dt = ((now - last) / 1e9f).coerceIn(0f, .05f)
                last = now
                val edge = minOf(step, viewport * .24f)
                val center = top + step * .5f
                val amount = when {
                    center < edge -> center - edge
                    center > viewport - edge -> center + edge - viewport
                    else -> 0f
                }.coerceIn(-step, step)
                if (amount != 0f && scroll.scrollBy(amount * 12f * dt) != 0f && dragging == id) follow(id)
            }
        }
        // There are at most a few dozen rows. Keeping keys mounted lets the finger
        // travel from the very first to the last row without losing pointer capture.
        Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
            ids.forEachIndexed { index, slot ->
                val id = slot.id
                key(id) {
                    val label = zone.labels.getValue(id).text
                    val held = dragging == id
                    val position by animateFloatAsState(index.toFloat(),
                        tween(if (held) 0 else duration), label = "layout-index")
                    val ink = if (slot.shown) scheme.onSurface else scheme.onSurfaceVariant
                    val actions = buildList {
                        if (index > 0) add(CustomAccessibilityAction(appText(R.string.ui_move_up)) { move(id, index - 1); true })
                        if (index < ids.lastIndex) add(CustomAccessibilityAction(appText(R.string.ui_move_down)) { move(id, index + 1); true })
                    }
                    Row(Modifier.fillMaxWidth().height(rowHeight).zIndex(if (held) 2f else 0f)
                        .graphicsLayer {
                            translationY = if (held) top + scroll.value - index * step else (position - index) * step
                        }
                        .then(if (LocalAppearance.current.expressive) {
                            Modifier.trackSurface(index == 0, index == ids.lastIndex, held)
                        } else Modifier.clip(MaterialTheme.shapes.medium)
                            .then(if (held) Modifier.background(scheme.primaryContainer) else Modifier)),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(48.dp).fillMaxHeight().clip(MaterialTheme.shapes.medium)
                            .pointerInput(zone, id, step) {
                                detectDragGestures(
                                    onDragStart = {
                                        initial = current
                                        top = current[zone].indexOfFirst { it.id == id } * step - scroll.value
                                        dragging = id
                                        haptics.click()
                                    },
                                    onDragEnd = { endDrag(false) }, onDragCancel = { endDrag(true) }
                                ) { change, delta ->
                                    change.consume()
                                    top += delta.y
                                    follow(id)
                                }
                            }
                            .clickable { menu = id },
                            contentAlignment = Alignment.Center) {
                            StudioIcon(Glyph.Drag, appText(R.string.ui_move, label), tint = scheme.primary)
                            if (menu == id) StudioMenu(true, { menu = null }, containerColor = scheme.surface) {
                                for ((title, destination) in listOf(
                                    appText(R.string.ui_go_to_start) to 0, appText(R.string.ui_move_up) to index - 1,
                                    appText(R.string.ui_move_down) to index + 1, appText(R.string.ui_move_to_end) to ids.lastIndex
                                )) DropdownMenuItem(text = { Text(title) },
                                    enabled = destination in ids.indices && destination != index,
                                    onClick = { menu = null; move(id, destination) })
                            }
                        }
                        Row(Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.medium)
                            .semantics { customActions = actions }
                            .toggleable(slot.shown, role = Role.Switch) {
                                haptics.click()
                                update(layout.toggle(zone, id))
                            }.padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = ink, fontSize = 13.sp,
                                fontWeight = if (slot.shown) FontWeight.Medium else FontWeight.Normal)
                            Spacer(Modifier.width(8.dp))
                            StudioIcon(if (slot.shown) Glyph.Visible else Glyph.Hidden,
                                if (slot.shown) appText(R.string.ui_hide) else appText(R.string.ui_show), Modifier.size(21.dp),
                                tint = if (slot.shown) scheme.primary else scheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
